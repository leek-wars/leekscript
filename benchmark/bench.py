#!/usr/bin/env python3
"""
Banc de performance LeekScript contre d'autres langages.

    python3 benchmark/bench.py                 # tout : construit, vérifie, mesure
    python3 benchmark/bench.py fib nbody       # quelques programmes
    python3 benchmark/bench.py --check         # vérifie seulement les résultats
    python3 benchmark/bench.py --runs 10       # nombre de mesures par programme (défaut 5)
    python3 benchmark/bench.py --lang strict   # seulement les langages dont le nom contient « strict »

Chaque dossier de benchmark/programs/<nom>/ contient le même algorithme écrit dans chaque langage
(<nom>.leek, .cpp, Main.java, .js, .py, .php, .lua) et expected.txt, le résultat attendu. Un
langage dont l'outil manque sur la machine est sauté (PyPy et Lua sont optionnels).

Trois mesures :
- « processus » : temps réel du lancement à la fin, démarrage de l'interpréteur ou de la JVM compris.
  On mesure aussi un programme vide (benchmark/empty/) pour connaître ce coût de démarrage.
- compilation : la construction du programme pour C++, Rust, Java et LeekScript (g++, rustc, javac, et
  LSBench --compile-only vers un cache disque) ; les langages interprétés compilent au lancement, leur
  temps est dans celui du processus. Le compilateur LeekScript est aussi mesuré à part (LSCompileBench).
- LeekScript et Java : le lanceur LSBench charge l'IA compilée et sépare le premier passage (ce que voit
  une IA au premier tour d'un combat) et les passages suivants, JIT de la JVM chaud ; il relève aussi les
  opérations comptées et les octets alloués. JavaBench fait de même pour le Java (premier appel de
  `main`, puis appels suivants) : soustraire une JVM vide mesurée à part fausserait ses programmes courts.

Les résultats bruts sont écrits dans benchmark/results/<machine>-<date>.json.
"""

import argparse
import collections
import datetime
import json
import os
import platform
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
BUILD = os.path.join(os.environ.get('TMPDIR', '/tmp'), 'lsbench-build')
JAR = os.environ.get('LEEKSCRIPT_JAR') or os.path.join(ROOT, 'leekscript.jar')
RUNNER = os.path.join(BUILD, 'runner')
# Réglages de la JVM pour le LeekScript : bytecode écrit directement (sans javac), en-têtes d'objet
# compacts (8 octets au lieu de 12 par objet) et accès aux tableaux natifs (AI.array_*, AIModule.array_*) inlinés
# par C2, même dans une boucle sans profil (après une boucle compilée en OSR). Les autres langages gardent
# leurs réglages par défaut.
LS_JVM = ['-XX:+UseCompactObjectHeaders', '-Dleekscript.bytecode=true',
	'-XX:CompileCommand=quiet', '-XX:CompileCommand=inline,leekscript.runner.AI*::array_*']
PEAK_RSS = os.path.join(RUNNER, 'peak_rss')


def tool(name, env):
	return os.environ.get(env) or shutil.which(name)


TOOLS = {
	'cpp': tool('g++', 'CXX'),
	'java': tool('java', 'JAVA'),
	'javac': tool('javac', 'JAVAC'),
	'node': tool('node', 'NODE'),
	'python': tool('python3', 'PYTHON'),
	'pypy': tool('pypy3', 'PYPY'),
	'php': tool('php', 'PHP'),
	'lua': tool('lua5.4', 'LUA') or shutil.which('lua'),
	'rust': tool('rustc', 'RUSTC'),
}


def version_of(cmd):
	try:
		out = subprocess.run(cmd, capture_output=True, text=True, timeout=30)
		return (out.stdout or out.stderr).strip().splitlines()[0]
	except Exception:
		return None


# Un langage pour un programme : fichier source, commande de construction (ou None), commande
# d'exécution, et dossier à vider avant la construction (le cache d'IA du LeekScript)
Lang = collections.namedtuple('Lang', 'src build cmd clean', defaults=(None,))


def variant(d, name, *suffixes):
	"""Le premier <nom><suffixe>.leek qui existe (ex. variant(d, n, '.v5.strict', '.v5', '') : la version
	stricte v5, sinon la v5, sinon le programme commun)."""
	return next(f'{name}{suffix}.leek' for suffix in suffixes if suffix == '' or os.path.exists(os.path.join(d, f'{name}{suffix}.leek')))


def languages(name, d):
	b = os.path.join(BUILD, name)
	langs = {}
	if TOOLS['cpp']:
		langs['C++'] = Lang(f'{name}.cpp', [TOOLS['cpp'], '-O2', '-std=c++20', '-o', f'{b}/{name}', f'{d}/{name}.cpp'], [f'{b}/{name}'])
	if TOOLS['rust']:
		langs['Rust'] = Lang(f'{name}.rs', [TOOLS['rust'], '-C', 'opt-level=2', '-o', f'{b}/{name}_rs', f'{d}/{name}.rs'], [f'{b}/{name}_rs'])
	if TOOLS['java'] and TOOLS['javac']:
		langs['Java'] = Lang('Main.java', [TOOLS['javac'], '-d', f'{b}/java', f'{d}/Main.java'], [TOOLS['java'], '-cp', f'{RUNNER}:{b}/java', 'JavaBench', 'Main', '--json'])
	if TOOLS['node']:
		langs['JavaScript (Node)'] = Lang(f'{name}.js', None, [TOOLS['node'], f'{d}/{name}.js'])
	if TOOLS['python']:
		langs['Python (CPython)'] = Lang(f'{name}.py', None, [TOOLS['python'], f'{d}/{name}.py'])
	if TOOLS['pypy']:
		langs['Python (PyPy)'] = Lang(f'{name}.py', None, [TOOLS['pypy'], f'{d}/{name}.py'])
	if TOOLS['php']:
		langs['PHP'] = Lang(f'{name}.php', None, [TOOLS['php'], f'{d}/{name}.php'])
	if TOOLS['lua']:
		langs['Lua'] = Lang(f'{name}.lua', None, [TOOLS['lua'], f'{d}/{name}.lua'])
	runner = [TOOLS['java'], *LS_JVM, '-cp', f'{JAR}:{RUNNER}', 'LSBench', '--json']

	def leekscript(src, *flags):
		# L'IA est compilée vers un cache disque (vidé avant) à l'étape de construction, comptée à part
		# comme javac ; chaque lancement la charge ensuite depuis ce cache, sans compiler
		cache = os.path.join(b, 'ls-cache' + ''.join(flags).replace('-', '_'))
		args = runner + [f'{d}/{src}', *flags, '--cache', cache]
		return Lang(src, args + ['--compile-only'], args, cache)

	langs['LeekScript v4'] = leekscript(f'{name}.leek', '--version', '4')
	langs['LeekScript v4 sans opérations'] = leekscript(f'{name}.leek', '--version', '4', '--no-operation-counter')
	# Mode strict : le même programme, sauf les conteneurs vides, que le mode strict veut typés
	langs['LeekScript v4 strict'] = leekscript(variant(d, name, '.strict', ''), '--version', '4', '--strict')
	# LeekScript 5 : <nom>.v5.leek quand la v5 exige une autre écriture (fonctions libres retirées), et en
	# strict <nom>.v5.strict.leek, qui déclare aussi ses types
	v5, v5_strict = variant(d, name, '.v5', ''), variant(d, name, '.v5.strict', '.v5', '')
	langs['LeekScript v5'] = leekscript(v5, '--version', '5')
	langs['LeekScript v5 strict'] = leekscript(v5_strict, '--version', '5', '--strict')
	# Sans les compteurs d'opérations et de RAM des combats : le langage seul (option --no-counters)
	langs['LeekScript v5 sans comptage'] = leekscript(v5, '--version', '5', '--no-counters')
	langs['LeekScript v5 strict sans comptage'] = leekscript(v5_strict, '--version', '5', '--strict', '--no-counters')
	if not os.path.exists(os.path.join(d, 'skip-v1')):
		langs['LeekScript v1'] = leekscript(f'{name}.leek', '--version', '1')
	return langs


def build_runner():
	os.makedirs(RUNNER, exist_ok=True)
	runners = [os.path.join(HERE, 'runners', f) for f in ('LSBench.java', 'LSCompileBench.java', 'JavaBench.java')]
	subprocess.run([TOOLS['javac'], '-cp', JAR, '-d', RUNNER, *runners], check=True)
	# Sans compilateur C, les mesures se font sans pic de mémoire
	cc = os.environ.get('CC') or shutil.which('cc') or TOOLS['cpp']
	if cc:
		subprocess.run([cc, '-x', 'c', '-O2', '-o', PEAK_RSS, os.path.join(HERE, 'runners', 'peak_rss.c')], check=True)


def bench_compilation(names, results, timeout):
	"""Compilateur LeekScript 5 en régime établi (chargé et chauffé, bytecode direct) : compile_server_s du
	LeekScript v5 de chaque programme. La première compilation, dans une JVM neuve comme g++, rustc et
	javac, est l'étape de construction de « LeekScript v5 » (build_s, build_rss_mb)."""
	files = {name: os.path.join(PROGRAMS, name, variant(os.path.join(PROGRAMS, name), name, '.v5', '')) for name in names}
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


def run(cmd, timeout):
	"""Lance `cmd` : (durée en s, sortie, pic de mémoire résidente en Mo). Le pic vient de wait4, par le
	lanceur peak_rss : celui du processus et des sous-processus qu'il a attendus (cc1plus et ld sous g++)."""
	t = time.perf_counter()
	wrapped = os.path.exists(PEAK_RSS)
	p = subprocess.Popen([PEAK_RSS, *cmd] if wrapped else cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, start_new_session=True)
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


def bench_program(name, d, runs, check_only, timeout, ls_runs, only=None):
	expected = open(os.path.join(d, 'expected.txt')).read().strip()
	res = {}
	for lang, (src, build, cmd, clean) in languages(name, d).items():
		if only and not any(o.lower() in lang.lower() for o in only):
			continue
		if not os.path.exists(os.path.join(d, src)):
			continue
		build_s = build_rss = None
		if build:
			os.makedirs(os.path.join(BUILD, name), exist_ok=True)
			if clean:
				shutil.rmtree(clean, ignore_errors=True)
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
		times, rss, ls = [], [], []
		ok = True
		for i in range(1 if check_only else runs):
			try:
				dt, out, peak = run(cmd, timeout)
			except subprocess.TimeoutExpired:
				res[lang] = {'error': f'timeout {timeout}s'}
				ok = False
				print(f'  {lang:32} trop long (> {timeout} s)')
				break
			got = out.stdout.strip().splitlines()[-1] if out.stdout.strip() else ''
			if out.returncode != 0 or got != expected:
				res[lang] = {'error': f'résultat {got!r} au lieu de {expected!r}', 'stderr': out.stderr[-800:]}
				ok = False
				print(f'  {lang:32} FAUX : {got!r} au lieu de {expected!r} {out.stderr.strip()[-200:]}')
				break
			times.append(dt)
			rss.append(peak)
			m = ls_metrics(out.stderr) if lang == 'Java' or lang.startswith('LeekScript') else None
			if m:
				ls.append(m)
		if not ok:
			continue
		r = {'process_s': times, 'process_median_s': statistics.median(times), 'rss_mb': statistics.median(rss) if None not in rss else None}
		if build_s is not None:
			r['build_s'] = build_s  # compilation (g++, rustc, javac)
			r['build_rss_mb'] = build_rss
		if ls:
			# Mesures dans le processus (LSBench, JavaBench) ; IA déjà compilée (étape de construction) :
			# chargement depuis le cache
			r['load_s'] = statistics.median(m['load_ns'] for m in ls) / 1e9
			r['first_run_s'] = statistics.median(m['first_ns'] for m in ls) / 1e9
			# Octets alloués par le premier passage (déterministe à peu de chose près : la médiane suffit)
			r['allocated_mb'] = statistics.median(m['allocated_bytes'] for m in ls) / 2**20
			if 'operations' in ls[0]:
				r['operations'] = ls[0]['operations']
			if ls_runs > 1 and not check_only:
				try:
					_, out, _ = run(cmd + ['--runs', str(ls_runs)], timeout * ls_runs)
					w = ls_metrics(out.stderr)
				except subprocess.TimeoutExpired:
					w = None
				if w:
					r['warm_median_s'] = w['warm_median_ns'] / 1e9
					r['warm_min_s'] = w['warm_min_ns'] / 1e9
				else:  # processus tué (mémoire) ou trop long : la mesure à froid reste
					r['warm_error'] = True
		res[lang] = r
		extra = ''
		if 'first_run_s' in r:
			extra = f"  (chargement {r['load_s']*1000:.0f} ms, exécution {r['first_run_s']*1000:.0f} ms, {r['allocated_mb']:,.0f} Mo alloués"
			if 'warm_median_s' in r:
				extra += f", à chaud {r['warm_median_s']*1000:.0f} ms"
			extra += f", {r['operations']:,} ops)" if 'operations' in r else ')'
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
	build_runner()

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
		'leekscript': os.environ.get('LEEKSCRIPT_REV') or subprocess.run(['git', '-C', ROOT, 'rev-parse', '--short', 'HEAD'], capture_output=True, text=True).stdout.strip(),
		'runs': a.runs,
		'ls_runs': a.ls_runs,
		'ls_jvm': LS_JVM,
		'versions': {k: version_of([v, '-v' if k == 'lua' else '--version']) for k, v in TOOLS.items() if v and k != 'javac'},
	}
	os.makedirs(os.path.join(HERE, 'results'), exist_ok=True)
	path = os.path.join(HERE, 'results', f"{meta['machine']}-{meta['date'][:16].replace(':', '')}.json")
	with open(path, 'w') as f:
		json.dump({'meta': meta, 'results': results}, f, indent=1, ensure_ascii=False)
	print('→', path)


if __name__ == '__main__':
	main()
