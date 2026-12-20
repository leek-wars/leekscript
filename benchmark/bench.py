#!/usr/bin/env python3
"""
Banc de performance LeekScript contre d'autres langages.

    python3 benchmark/bench.py                 # tout : construit, vérifie, mesure
    python3 benchmark/bench.py fib nbody       # quelques programmes
    python3 benchmark/bench.py --check         # vérifie seulement les résultats
    python3 benchmark/bench.py --runs 10       # nombre de mesures par programme (défaut 5)
    python3 benchmark/bench.py --lang strict   # seulement les langages dont le nom contient « strict »

Chaque dossier de benchmark/programs/<nom>/ contient le même algorithme écrit dans chaque langage
(<nom>.leek, .cpp, .rs, .go, Main.java, .kt, Program.cs, .js, .py, .php, .lua, .rb) et expected.txt, le résultat
attendu. Un langage dont l'outil manque sur la machine est sauté.

Trois mesures :
- « processus » : temps réel du lancement à la fin, démarrage de l'interpréteur ou de la JVM compris.
  On mesure aussi un programme vide (benchmark/empty/) pour connaître ce coût de démarrage.
- compilation : la construction du programme pour C++, Rust, Go, Java, Kotlin, C# et LeekScript (g++, rustc,
  go build, javac, kotlinc, csc, et LSBench --compile-only vers un cache disque) ; les langages interprétés compilent au lancement, leur
  temps est dans celui du processus. Le compilateur LeekScript est aussi mesuré à part (LSCompileBench).
- LeekScript et Java : le lanceur LSBench charge l'IA compilée et sépare le premier passage (ce que voit
  une IA au premier tour d'un combat) et les passages suivants, JIT de la JVM chaud ; il relève aussi les
  opérations comptées et les octets alloués. JavaBench fait de même pour le Java (premier appel de
  `main`, puis appels suivants) : soustraire une JVM vide mesurée à part fausserait ses programmes courts.
  Il lance aussi le Kotlin, compilé pour la même JVM.
  CSBench fait de même pour le C#, dont le JIT démarre comme celui de la JVM.
- JavaScript et Python de Leek Wars : avec LEEKWARS_GENERATOR, les mêmes programmes .js et .py tournent comme
  des IA de joueur (lanceur test.ProgramBench du générateur) : premier passage sur du code neuf, à chaud sur
  le même code de combat en combat, opérations comptées comme en combat.

Les résultats bruts sont écrits dans benchmark/results/<machine>-<date>.json.
"""

import argparse
import collections
import datetime
import glob
import json
import os
import platform
import re
import shutil
import socket
import statistics
import signal
import subprocess
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
PROGRAMS = os.path.join(HERE, 'programs')
BUILD = os.environ.get('LSBENCH_BUILD') or os.path.join(os.environ.get('TMPDIR', '/tmp'), 'lsbench-build')
JAR = os.environ.get('LEEKSCRIPT_JAR') or os.path.join(ROOT, 'leekscript.jar')
RUNNER = os.path.join(BUILD, 'runner')
# Toutes les JVM (Java et LeekScript) : tas maximal fixé (LSBENCH_XMX, 10 Go par défaut), pour que les mesures ne
# dépendent pas de la mémoire de la machine, et fichiers temporaires dans le dossier de construction
JVM = [f"-Xmx{os.environ.get('LSBENCH_XMX', '10g')}", f'-Djava.io.tmpdir={BUILD}']
# Réglages de la JVM pour le LeekScript : bytecode écrit directement (sans javac), en-têtes d'objet
# compacts (8 octets au lieu de 12 par objet) et accès aux tableaux natifs (AI.array_*, AIModule.array_*) inlinés
# par C2, même dans une boucle sans profil (après une boucle compilée en OSR). Les autres langages gardent
# leurs réglages par défaut.
LS_JVM = JVM + ['-XX:+UseCompactObjectHeaders', '-Dleekscript.bytecode=true',
	'-XX:CompileCommand=quiet', '-XX:CompileCommand=inline,leekscript.runner.AI*::array_*']
PEAK_RSS = os.path.join(RUNNER, 'peak_rss')


def java_release():
	"""Version de Java de la JVM qui lance les programmes (« 25 »), ou None. kotlinc vise Java 8 par défaut, javac
	la version de son JDK : Kotlin vise la même, pour profiter des mêmes instructions (concaténation de chaînes)."""
	try:
		out = subprocess.run([TOOLS['java'], '-XshowSettings:properties', '-version'], capture_output=True, text=True, timeout=30).stderr
		return re.search(r'java\.specification\.version = (?:1\.)?(\d+)', out).group(1)  # 1.8 : Java 8
	except Exception:
		return None


# Générateur de combats de Leek Wars (LEEKWARS_GENERATOR : sa racine, après `gradle benchClasspath`) : son
# lanceur test.ProgramBench exécute les programmes JavaScript et Python comme des IA de joueur, dans le bac à
# sable du jeu (GraalJS, GraalPy) avec ses compteurs d'opérations
GENERATOR = os.environ.get('LEEKWARS_GENERATOR')
GENERATOR_CLASSPATH_FILE = GENERATOR and os.path.join(GENERATOR, 'build', 'bench-classpath.txt')
GENERATOR_CLASSPATH = None
if GENERATOR_CLASSPATH_FILE and os.path.exists(GENERATOR_CLASSPATH_FILE):
	with open(GENERATOR_CLASSPATH_FILE) as f:
		GENERATOR_CLASSPATH = f.read().strip()


DOTNET_HOME = os.path.expanduser('~/.dotnet/dotnet')  # installation par dotnet-install.sh


def tool(name, env):
	return os.environ.get(env) or shutil.which(name)


TOOLS = {
	'cpp': tool('g++', 'CXX'),
	'java': tool('java', 'JAVA'),
	'javac': tool('javac', 'JAVAC'),
	'kotlinc': tool('kotlinc', 'KOTLINC'),
	'node': tool('node', 'NODE'),
	'bun': tool('bun', 'BUN'),
	'python': tool('python3', 'PYTHON'),
	'pypy': tool('pypy3', 'PYPY'),
	'php': tool('php', 'PHP'),
	'lua': tool('lua5.4', 'LUA') or shutil.which('lua'),
	'rust': tool('rustc', 'RUSTC'),
	'go': tool('go', 'GO'),
	'dotnet': tool('dotnet', 'DOTNET') or (os.path.exists(DOTNET_HOME) and DOTNET_HOME) or None,
	'luajit': tool('luajit', 'LUAJIT'),
	'ruby': tool('ruby', 'RUBY'),
}
VERSION_ARGS = {'lua': ['-v'], 'luajit': ['-v'], 'go': ['version'], 'kotlinc': ['-version']}
# Cache de construction de Go qui ne contient que la bibliothèque standard (rempli par build_runner) : chaque
# programme part d'une copie, pour compiler le programme sans recompiler la bibliothèque standard, comme
# g++ ou javac qui ne la recompilent pas non plus
GO_STD_CACHE = os.path.join(BUILD, 'go-std-cache')


def ruby_yjit():
	"""Vrai si le Ruby installé a le compilateur à la volée YJIT (Ruby 3.1 et plus, s'il a été construit avec)."""
	try:
		return subprocess.run([TOOLS['ruby'], '--yjit', '-e', 'exit(RubyVM::YJIT.enabled? ? 0 : 1)'], capture_output=True, timeout=30).returncode == 0
	except Exception:
		return False


# Options de PHP pour son compilateur à la volée : en ligne de commande, l'opcache (et donc le JIT) est
# éteint par défaut (opcache.enable_cli=0)
PHP_JIT_ARGS = ['-d', 'opcache.enable_cli=1', '-d', 'opcache.jit=tracing', '-d', 'opcache.jit_buffer_size=128M']


def php_jit():
	"""Vrai si le PHP installé a l'opcache, dont le JIT s'allume avec PHP_JIT_ARGS (PHP 8.0 et plus)."""
	try:
		return subprocess.run([TOOLS['php'], *PHP_JIT_ARGS, '-r', 'exit((opcache_get_status()["jit"]["on"] ?? false) ? 0 : 1);'], capture_output=True, timeout=30).returncode == 0
	except Exception:
		return False


JAVA_RELEASE = TOOLS['java'] and TOOLS['kotlinc'] and java_release()
# Bibliothèque standard de Kotlin, livrée avec le compilateur (lib/ à côté de bin/kotlinc)
KOTLIN_STDLIB = TOOLS['kotlinc'] and os.path.join(os.path.dirname(os.path.dirname(os.path.realpath(TOOLS['kotlinc']))), 'lib', 'kotlin-stdlib.jar')
if KOTLIN_STDLIB and not os.path.exists(KOTLIN_STDLIB):
	KOTLIN_STDLIB = None
# Ruby est lancé avec YJIT quand il l'a (noté dans les méta-données des résultats)
RUBY_YJIT = bool(TOOLS['ruby']) and ruby_yjit()
# PHP de même avec son JIT
PHP_JIT = bool(TOOLS['php']) and php_jit()
# Compilateur C# (csc du SDK .NET, lancé dans un processus neuf comme javac) et ses références, ou None ;
# version du runtime .NET qui exécute les programmes
CSC = None
DOTNET_RUNTIME = None


def git_rev(path):
	return subprocess.run(['git', '-C', path, 'rev-parse', '--short', 'HEAD'], capture_output=True, text=True).stdout.strip()


def version_of(cmd):
	try:
		out = subprocess.run(cmd, capture_output=True, text=True, timeout=30)
		return (out.stdout or out.stderr).strip().splitlines()[0]
	except Exception:
		return None


# Un langage pour un programme : fichier source, commande de construction (ou None), commande
# d'exécution, dossier à vider avant la construction (le cache d'IA du LeekScript, le dossier de Go) et
# dossier à recopier ensuite (source, destination : le cache de Go réduit à la bibliothèque standard)
# dossier à recopier ensuite (source, destination : le cache de Go réduit à la bibliothèque standard).
# `launcher` : la commande est un lanceur de mesure (LSBench, JavaBench, CSBench, ProgramBench), qui prend --runs
# et écrit ses mesures sur stderr ; sinon le programme fait lui-même LSBENCH_RUNS appels de run()
Lang = collections.namedtuple('Lang', 'src build cmd clean template launcher', defaults=(None, None, False))


def variant(d, name, *suffixes, ext='.leek'):
	"""Le premier <nom><suffixe><ext> qui existe (ex. variant(d, n, '.v5.strict', '.v5', '') : la version
	stricte v5, sinon la v5, sinon le programme commun)."""
	return next(f'{name}{suffix}{ext}' for suffix in suffixes if suffix == '' or os.path.exists(os.path.join(d, f'{name}{suffix}{ext}')))


def languages(name, d):
	b = os.path.join(BUILD, name)
	langs = {}
	if TOOLS['cpp']:
		langs['C++'] = Lang(f'{name}.cpp', [TOOLS['cpp'], '-O2', '-std=c++20', '-o', f'{b}/{name}', f'{d}/{name}.cpp'], [f'{b}/{name}'])
	if TOOLS['rust']:
		langs['Rust'] = Lang(f'{name}.rs', [TOOLS['rust'], '-C', 'opt-level=2', '-o', f'{b}/{name}_rs', f'{d}/{name}.rs'], [f'{b}/{name}_rs'])
	if TOOLS['go']:
		# L'exécutable est dans le dossier vidé avant la construction : go build ne refait rien quand il le
		# trouve déjà à jour
		go, cache = f'{b}/go', f'{b}/go/cache'
		langs['Go'] = Lang(f'{name}.go', ['env', f'GOCACHE={cache}', 'GOTOOLCHAIN=local', TOOLS['go'], 'build', '-o', f'{go}/{name}', f'{d}/{name}.go'], [f'{go}/{name}'], go, (GO_STD_CACHE, cache))
	if TOOLS['java'] and TOOLS['javac']:
		langs['Java'] = Lang('Main.java', [TOOLS['javac'], '-d', f'{b}/java', f'{d}/Main.java'], [TOOLS['java'], *JVM, '-cp', f'{RUNNER}:{b}/java', 'JavaBench', 'Main', '--json'], launcher=True)
	if JAVA_RELEASE and KOTLIN_STDLIB:
		# Kotlin : compilé par kotlinc (dans un processus neuf, comme javac) en une classe `Main` (@file:JvmName),
		# lancée par JavaBench avec la bibliothèque standard de Kotlin livrée avec le compilateur
		langs['Kotlin'] = Lang(f'{name}.kt', [TOOLS['kotlinc'], '-jvm-target', JAVA_RELEASE, '-d', f'{b}/kotlin', f'{d}/{name}.kt'],
			[TOOLS['java'], *JVM, '-cp', f'{RUNNER}:{b}/kotlin:{KOTLIN_STDLIB}', 'JavaBench', 'Main', '--json'], f'{b}/kotlin', launcher=True)
	if CSC:
		langs['C#'] = Lang('Program.cs', CSC + [f'-out:{b}/{name}_cs.dll', f'{d}/Program.cs'], [TOOLS['dotnet'], os.path.join(RUNNER, 'CSBench.dll'), f'{b}/{name}_cs.dll', '--json'], launcher=True)
	if TOOLS['node']:
		langs['JavaScript (Node)'] = Lang(f'{name}.js', None, [TOOLS['node'], f'{d}/{name}.js'])
	if TOOLS['bun']:
		# Bun : les mêmes programmes JavaScript, sur le moteur JavaScriptCore
		langs['JavaScript (Bun)'] = Lang(f'{name}.js', None, [TOOLS['bun'], f'{d}/{name}.js'])
	if TOOLS['python']:
		langs['Python (CPython)'] = Lang(f'{name}.py', None, [TOOLS['python'], f'{d}/{name}.py'])
	if TOOLS['pypy']:
		langs['Python (PyPy)'] = Lang(f'{name}.py', None, [TOOLS['pypy'], f'{d}/{name}.py'])
	if TOOLS['php']:
		langs['PHP'] = Lang(f'{name}.php', None, [TOOLS['php'], *(PHP_JIT_ARGS if PHP_JIT else []), f'{d}/{name}.php'])
	if TOOLS['lua']:
		langs['Lua'] = Lang(f'{name}.lua', None, [TOOLS['lua'], f'{d}/{name}.lua'])
	if TOOLS['ruby']:
		langs['Ruby'] = Lang(f'{name}.rb', None, [TOOLS['ruby'], *(['--yjit'] if RUBY_YJIT else []), f'{d}/{name}.rb'])
	if TOOLS['luajit']:
		# LuaJIT suit Lua 5.1 : <nom>.luajit.lua quand le programme Lua utilise ce que la 5.1 n'a pas (// et <<)
		src = variant(d, name, '.luajit', '', ext='.lua')
		langs['LuaJIT'] = Lang(src, None, [TOOLS['luajit'], f'{d}/{src}'])
	if TOOLS['java'] and GENERATOR_CLASSPATH:
		# Lancé depuis la racine du générateur (données du jeu), avec les réglages de JVM de ses tests
		program = ['env', '-C', GENERATOR, 'GLIBC_TUNABLES=glibc.pthread.stack_cache_size=0', TOOLS['java'], *JVM,
			'-XX:-OmitStackTraceInFastThrow', '--add-exports', 'java.base/jdk.internal.vm=ALL-UNNAMED',
			'-cp', GENERATOR_CLASSPATH, 'test.ProgramBench']
		langs['JavaScript (Leek Wars)'] = Lang(f'{name}.js', None, program + [f'{d}/{name}.js', '--json'], launcher=True)
		langs['Python (Leek Wars)'] = Lang(f'{name}.py', None, program + [f'{d}/{name}.py', '--json'], launcher=True)
	runner = [TOOLS['java'], *LS_JVM, '-cp', f'{JAR}:{RUNNER}', 'LSBench', '--json']

	def leekscript(src, *flags):
		# L'IA est compilée vers un cache disque (vidé avant) à l'étape de construction, comptée à part
		# comme javac ; chaque lancement la charge ensuite depuis ce cache, sans compiler
		cache = os.path.join(b, 'ls-cache' + ''.join(flags).replace('-', '_'))
		args = runner + [f'{d}/{src}', *flags, '--cache', cache]
		return Lang(src, args + ['--compile-only'], args, cache, launcher=True)

	# Mode strict : le même programme, sauf les conteneurs vides, que le mode strict veut typés
	v4_strict = variant(d, name, '.strict', '')
	langs['LeekScript v4'] = leekscript(f'{name}.leek', '--version', '4')
	langs['LeekScript v4 strict'] = leekscript(v4_strict, '--version', '4', '--strict')
	# Sans les compteurs d'opérations et de RAM des combats : le langage seul (option --no-counters)
	langs['LeekScript v4 sans comptage'] = leekscript(f'{name}.leek', '--version', '4', '--no-counters')
	langs['LeekScript v4 strict sans comptage'] = leekscript(v4_strict, '--version', '4', '--strict', '--no-counters')
	# LeekScript 5 : <nom>.v5.typed.leek, le programme comme l'écrit un joueur en mode normal (non strict), avec
	# ses types partout ; en strict, <nom>.v5.strict.leek, qui compte sur les règles du strict (une variable
	# `var` prend le type de sa première valeur)
	v5, v5_strict = variant(d, name, '.v5.typed', '.v5', ''), variant(d, name, '.v5.strict', '.v5', '')
	langs['LeekScript v5'] = leekscript(v5, '--version', '5')
	langs['LeekScript v5 strict'] = leekscript(v5_strict, '--version', '5', '--strict')
	langs['LeekScript v5 sans comptage'] = leekscript(v5, '--version', '5', '--no-counters')
	langs['LeekScript v5 strict sans comptage'] = leekscript(v5_strict, '--version', '5', '--strict', '--no-counters')
	if not os.path.exists(os.path.join(d, 'skip-v1')):
		langs['LeekScript v1'] = leekscript(f'{name}.leek', '--version', '1')
		langs['LeekScript v1 sans comptage'] = leekscript(f'{name}.leek', '--version', '1', '--no-counters')
	return langs


def build_runner(wanted):
	os.makedirs(RUNNER, exist_ok=True)
	runners = [os.path.join(HERE, 'runners', f) for f in ('LSBench.java', 'LSCompileBench.java', 'JavaBench.java')]
	subprocess.run([TOOLS['javac'], '-cp', JAR, '-d', RUNNER, *runners], check=True)
	# Sans compilateur C, les mesures se font sans pic de mémoire
	cc = os.environ.get('CC') or shutil.which('cc') or TOOLS['cpp']
	if cc:
		subprocess.run([cc, '-x', 'c', '-O2', '-o', PEAK_RSS, os.path.join(HERE, 'runners', 'peak_rss.c')], check=True)
	# Go et C# : préparés seulement s'ils sont mesurés ; un échec saute le langage, pas le banc
	if TOOLS['go'] and wanted('Go'):
		try:
			build_go_std_cache()
		except subprocess.CalledProcessError:
			print('Go : la bibliothèque standard ne se compile pas, sauté')
			TOOLS['go'] = None
	if TOOLS['dotnet'] and wanted('C#'):
		try:
			build_csharp_runner()
		except subprocess.CalledProcessError:
			print('C# : le lanceur CSBench ne se compile pas, sauté')
		if not CSC:
			TOOLS['dotnet'] = None


def build_go_std_cache():
	"""Remplit GO_STD_CACHE avec toute la bibliothèque standard compilée (quels que soient les imports des
	programmes), gardé tant que la version de Go ne change pas."""
	stamp = os.path.join(GO_STD_CACHE, 'lsbench-go-version')
	version = version_of([TOOLS['go'], 'version'])
	if os.path.exists(stamp) and open(stamp).read() == version:
		return
	shutil.rmtree(GO_STD_CACHE, ignore_errors=True)
	subprocess.run([TOOLS['go'], 'build', 'std'], env=dict(os.environ, GOCACHE=GO_STD_CACHE, GOTOOLCHAIN='local'), check=True)
	with open(stamp, 'w') as f:
		f.write(version)


def build_csharp_runner():
	"""Prépare csc, le compilateur C# du SDK .NET (CSC), et compile le lanceur CSBench."""
	global CSC, DOTNET_RUNTIME
	root = os.path.dirname(os.path.realpath(TOOLS['dotnet']))

	def releases(pattern):
		"""Les dossiers de version (x.y.z, préversions écartées), du plus récent au plus ancien."""
		paths = [p for p in glob.glob(os.path.join(root, pattern)) if re.fullmatch(r'\d+\.\d+\.\d+', os.path.basename(p))]
		return sorted(paths, key=lambda p: [int(x) for x in os.path.basename(p).split('.')], reverse=True)

	sdks, refs = releases('sdk/*'), releases('packs/Microsoft.NETCore.App.Ref/*')
	if not (sdks and refs and os.path.exists(os.path.join(sdks[0], 'Roslyn', 'bincore', 'csc.dll'))):
		print('C# : SDK .NET incomplet (csc ou assemblages de référence introuvables), sauté')
		return
	version = os.path.basename(refs[0])
	major_minor = version.rsplit('.', 1)[0]
	# Le runtime qui exécute les programmes : le plus récent de la version des assemblages de référence
	runtime = next((r for r in releases('shared/Microsoft.NETCore.App/*') if os.path.basename(r).startswith(major_minor + '.')), None)
	if not runtime:
		print(f'C# : pas de runtime .NET {major_minor}, sauté')
		return
	# Optimisé (l'équivalent d'une construction Release) ; les programmes sont des bibliothèques chargées par CSBench
	csc = [TOOLS['dotnet'], os.path.join(sdks[0], 'Roslyn', 'bincore', 'csc.dll'), '-nologo', '-optimize+', '-langversion:latest',
		*(f'-r:{p}' for p in sorted(glob.glob(os.path.join(refs[0], 'ref', 'net*', '*.dll'))))]
	subprocess.run(csc + [f'-out:{RUNNER}/CSBench.dll', os.path.join(HERE, 'runners', 'CSBench.cs')], check=True)
	with open(os.path.join(RUNNER, 'CSBench.runtimeconfig.json'), 'w') as f:
		json.dump({'runtimeOptions': {'tfm': f'net{major_minor}', 'framework': {'name': 'Microsoft.NETCore.App', 'version': version}}}, f)
	CSC = csc + ['-target:library']
	DOTNET_RUNTIME = os.path.basename(runtime)


def bench_compilation(names, results, timeout):
	"""Compilateur LeekScript 5 en régime établi (chargé et chauffé, bytecode direct) : compile_server_s du
	LeekScript v5 de chaque programme. La première compilation, dans une JVM neuve comme g++, rustc et
	javac, est l'étape de construction de « LeekScript v5 » (build_s, build_rss_mb)."""
	files = {name: os.path.join(PROGRAMS, name, variant(os.path.join(PROGRAMS, name), name, '.v5.typed', '.v5', '')) for name in names}
	cmd = [TOOLS['java'], *LS_JVM, '-cp', f'{JAR}:{RUNNER}', 'LSCompileBench', '--version', '5', *files.values()]
	try:
		_, out, _ = run(cmd, timeout)
	except subprocess.TimeoutExpired:
		print('compilation : trop long')
		return
	medians = ls_metrics(out.stdout)
	if out.returncode != 0 or medians is None:
		print('compilation : ÉCHEC', out.stderr.strip()[-500:])
		return
	print('compilation (LeekScript v5, régime établi)')
	for name, median in zip(files, medians):  # médianes en ns, dans l'ordre des fichiers
		r = results.get(name, {}).get('LeekScript v5')
		if r is not None and 'error' not in r:
			r['compile_server_s'] = median / 1e9
			print(f"  {name:32} {r['compile_server_s']*1000:5.1f} ms")


def selected(lang, only):
	"""Vrai si `lang` passe le filtre --lang (sous-chaîne, sans casse ; pas de filtre : tous)."""
	return not only or any(o.lower() in lang.lower() for o in only)


def checked(out, expected):
	"""Résultat de contrôle d'un lancement (dernière ligne de la sortie standard), et s'il est juste."""
	got = out.stdout.strip().splitlines()[-1] if out.stdout.strip() else ''
	return got, out.returncode == 0 and got == expected


def run(cmd, timeout, env=None):
	"""Lance `cmd` : (durée en s, sortie, pic de mémoire résidente en Mo). Le pic vient de wait4, par le
	lanceur peak_rss : celui du processus et des sous-processus qu'il a attendus (cc1plus et ld sous g++).
	`env` : variables d'environnement ajoutées à celles du banc."""
	t = time.perf_counter()
	wrapped = os.path.exists(PEAK_RSS)
	p = subprocess.Popen([PEAK_RSS, *cmd] if wrapped else cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, start_new_session=True,
		env=dict(os.environ, **env) if env else None)
	try:
		stdout, stderr = p.communicate(timeout=timeout)
	except subprocess.TimeoutExpired:
		os.killpg(p.pid, signal.SIGKILL)  # le lanceur et la commande
		p.communicate()
		raise
	dt = time.perf_counter() - t
	peak = None
	marker = '\n@peak_rss_kb '
	if wrapped and marker in stderr:
		stderr, _, value = stderr.rpartition(marker)
		peak = int(value) / 1024 if value.strip().isdigit() else None
	return dt, subprocess.CompletedProcess(cmd, p.returncode, stdout, stderr), peak


def ls_metrics(output):
	"""La dernière ligne JSON (objet ou tableau) d'une sortie, ou None."""
	for line in reversed(output.strip().splitlines()):
		if line.startswith(('{', '[')):
			return json.loads(line)
	return None


def warm_times(cmd, launcher, n, timeout, expected):
	"""Régime établi : n appels du calcul dans un même processus. Rend (médiane, minimum) des n - 1 derniers en s,
	ou la raison de l'échec (texte)."""
	try:
		if launcher:
			_, out, _ = run(cmd + ['--runs', str(n)], timeout * n)
		else:
			_, out, _ = run(cmd, timeout * n, {'LSBENCH_RUNS': str(n)})
	except subprocess.TimeoutExpired:
		return f'timeout {timeout * n}s'
	got, ok = checked(out, expected)
	w = ls_metrics(out.stderr)
	if not ok or not w:
		return f'code {out.returncode}, résultat {got!r} : ' + out.stderr.strip()[-300:]
	if 'times_ns' in w:
		warm = sorted(w['times_ns'][1:])
		return statistics.median(warm) / 1e9, warm[0] / 1e9
	return w['warm_median_ns'] / 1e9, w['warm_min_ns'] / 1e9


def bench_program(name, d, runs, check_only, timeout, ls_runs, only=None):
	expected = open(os.path.join(d, 'expected.txt')).read().strip()
	res = {}
	for lang, (src, build, cmd, clean, template, launcher) in languages(name, d).items():
		if not selected(lang, only):
			continue
		if not os.path.exists(os.path.join(d, src)):
			continue
		build_s = build_rss = None
		if build:
			os.makedirs(os.path.join(BUILD, name), exist_ok=True)
			if clean:
				shutil.rmtree(clean, ignore_errors=True)
			if template:  # (source, destination) ; copie complète (go build réécrit des fichiers du cache), hors du temps mesuré
				shutil.copytree(*template)
			try:
				build_s, b, build_rss = run(build, timeout)
			except subprocess.TimeoutExpired:
				res[lang] = {'error': f'build : timeout {timeout}s'}
				print(f'  {lang:32} construction trop longue (> {timeout} s)')
				continue
			if b.returncode != 0:
				res[lang] = {'error': 'build: ' + b.stderr[-500:]}
				print(f'  {lang:32} ÉCHEC de construction')
				continue
		# Sans lanceur, le programme fait lui-même LSBENCH_RUNS appels de son calcul, chacun chronométré
		times, rss, ls = [], [], []
		ok = True
		for i in range(1 if check_only else runs):
			try:
				dt, out, peak = run(cmd, timeout, None if launcher else {'LSBENCH_RUNS': '1'})
			except subprocess.TimeoutExpired:
				res[lang] = {'error': f'timeout {timeout}s'}
				ok = False
				print(f'  {lang:32} trop long (> {timeout} s)')
				break
			got, good = checked(out, expected)
			if not good:
				res[lang] = {'error': f'résultat {got!r} au lieu de {expected!r}', 'stderr': out.stderr[-800:]}
				ok = False
				print(f'  {lang:32} FAUX : {got!r} au lieu de {expected!r} {out.stderr.strip()[-200:]}')
				break
			times.append(dt)
			rss.append(peak)
			m = ls_metrics(out.stderr)
			if m and 'times_ns' in m:  # programme chronométré par lui-même : un seul appel
				m = {'first_ns': m['times_ns'][0]}
			if m:
				ls.append(m)
		if not ok:
			continue
		r = {'process_s': times, 'process_median_s': statistics.median(times), 'rss_mb': statistics.median(rss) if None not in rss else None}
		if build_s is not None:
			r['build_s'] = build_s  # compilation (g++, rustc, go build, javac, kotlinc, csc)
			r['build_rss_mb'] = build_rss
		if len(ls) != len(times):
			print(f'  {lang:32} mesures dans le processus absentes de {len(times) - len(ls)} lancement(s) : non retenues')
		else:
			# Mesures dans le processus : premier appel du calcul, sans le démarrage. LeekScript : IA déjà
			# compilée (étape de construction), chargée depuis le cache
			r['first_run_s'] = statistics.median(m['first_ns'] for m in ls) / 1e9
			if 'load_ns' in ls[0]:
				r['load_s'] = statistics.median(m['load_ns'] for m in ls) / 1e9
			if 'startup_ns' in ls[0]:  # démarrage d'un contexte d'IA (JavaScript et Python de Leek Wars)
				r['startup_s'] = statistics.median(m['startup_ns'] for m in ls) / 1e9
			if 'allocated_bytes' in ls[0]:
				# Octets alloués par le premier passage (déterministe à peu de chose près : la médiane suffit)
				r['allocated_mb'] = statistics.median(m['allocated_bytes'] for m in ls) / 2**20
			if 'operations' in ls[0]:
				r['operations'] = ls[0]['operations']
			if ls_runs > 1 and not check_only:
				warm = warm_times(cmd, launcher, ls_runs, timeout, expected)
				if isinstance(warm, tuple):
					r['warm_median_s'], r['warm_min_s'] = warm
				else:  # processus tué (mémoire), trop long ou faux : la mesure du premier passage reste
					r['warm_error'] = warm
					print(f'  {lang:32} à chaud impossible : {warm[:200]}')
		res[lang] = r
		extra = ''
		if 'first_run_s' in r:
			parts = [f"chargement {r['load_s']*1000:.0f} ms"] if 'load_s' in r else []
			if 'startup_s' in r:
				parts.append(f"contexte {r['startup_s']*1000:.0f} ms")
			parts.append(f"1er passage {r['first_run_s']*1000:.0f} ms")
			if 'allocated_mb' in r:
				parts.append(f"{r['allocated_mb']:,.0f} Mo alloués")
			if 'warm_median_s' in r:
				parts.append(f"à chaud {r['warm_median_s']*1000:.0f} ms")
			if 'operations' in r:
				parts.append(f"{r['operations']:,} ops")
			extra = '  (' + ', '.join(parts) + ')'
		print(f"  {lang:32} {r['process_median_s']*1000:9.1f} ms{extra}")
	return res


def main():
	p = argparse.ArgumentParser()
	p.add_argument('programs', nargs='*')
	p.add_argument('--runs', type=int, default=5)
	p.add_argument('--ls-runs', type=int, default=10, help='passages dans une même JVM pour la mesure à chaud')
	p.add_argument('--check', action='store_true')
	p.add_argument('--timeout', type=int, default=120)
	p.add_argument('--lang', action='append', help='ne mesurer que les langages dont le nom contient ce texte (répétable)')
	a = p.parse_args()

	if not os.path.exists(JAR):
		sys.exit(f'{JAR} manquant : construire le jar d\'abord (gradle jar)')
	build_runner(lambda lang: selected(lang, a.lang))

	names = a.programs or sorted(n for n in os.listdir(PROGRAMS) if os.path.isfile(os.path.join(PROGRAMS, n, 'expected.txt')))
	results = {}
	all_names = ['empty'] + names if not a.check else names
	for name in all_names:
		d = os.path.join(HERE, 'empty') if name == 'empty' else os.path.join(PROGRAMS, name)
		print(name)
		results[name] = bench_program(name, d, a.runs, a.check, a.timeout, a.ls_runs, a.lang)

	if not a.check and any(name != 'empty' and 'LeekScript v5' in results[name] for name in names):
		bench_compilation(names, results, a.timeout)

	if a.check:
		bad = [(n, l) for n, r in results.items() for l, v in r.items() if 'error' in v]
		sys.exit(1 if bad else 0)

	meta = {
		'date': datetime.datetime.now().isoformat(timespec='seconds'),
		'machine': socket.gethostname(),
		'cpu': next((l.split(':', 1)[1].strip() for l in open('/proc/cpuinfo') if l.startswith('model name')), platform.processor()),
		'cores': os.cpu_count(),
		'leekscript': os.environ.get('LEEKSCRIPT_REV') or git_rev(ROOT),
		# Générateur des lignes « Leek Wars » (JavaScript, Python)
		'generator': GENERATOR_CLASSPATH and git_rev(GENERATOR),
		'runs': a.runs,
		'ls_runs': a.ls_runs,
		'ls_jvm': LS_JVM,
		'versions': {k: version_of([v, *VERSION_ARGS.get(k, ['--version'])]) for k, v in TOOLS.items() if v and k != 'javac'},
		'dotnet_runtime': DOTNET_RUNTIME,
		'ruby_yjit': RUBY_YJIT,
		'php_jit': PHP_JIT,
	}
	os.makedirs(os.path.join(HERE, 'results'), exist_ok=True)
	path = os.path.join(HERE, 'results', f"{meta['machine']}-{meta['date'][:16].replace(':', '')}.json")
	with open(path, 'w') as f:
		json.dump({'meta': meta, 'results': results}, f, indent=1, ensure_ascii=False)
	print('→', path)


if __name__ == '__main__':
	main()
