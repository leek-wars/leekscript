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

Deux mesures :
- « processus » : temps réel du lancement à la fin, démarrage de l'interpréteur ou de la JVM compris.
  On mesure aussi un programme vide (benchmark/empty/) pour connaître ce coût de démarrage.
- LeekScript : le lanceur LSBench sépare la compilation du programme, le premier passage (ce que voit
  une IA au premier tour d'un combat) et les passages suivants, JIT de la JVM chaud.

Les résultats bruts sont écrits dans benchmark/results/<machine>-<date>.json.
"""

import argparse
import datetime
import json
import os
import platform
import shutil
import socket
import statistics
import subprocess
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
PROGRAMS = os.path.join(HERE, 'programs')
BUILD = os.path.join(os.environ.get('TMPDIR', '/tmp'), 'lsbench-build')
JAR = os.environ.get('LEEKSCRIPT_JAR') or os.path.join(ROOT, 'leekscript.jar')
RUNNER = os.path.join(BUILD, 'runner')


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
}


def version_of(cmd):
	try:
		out = subprocess.run(cmd, capture_output=True, text=True, timeout=30)
		return (out.stdout or out.stderr).strip().splitlines()[0]
	except Exception:
		return None


# Langage -> (fichier source, commande de construction ou None, commande d'exécution)
def languages(name, d):
	b = os.path.join(BUILD, name)
	langs = {}
	if TOOLS['cpp']:
		langs['C++'] = (f'{name}.cpp', [TOOLS['cpp'], '-O2', '-std=c++20', '-o', f'{b}/{name}', f'{d}/{name}.cpp'], [f'{b}/{name}'])
	if TOOLS['java'] and TOOLS['javac']:
		langs['Java'] = ('Main.java', [TOOLS['javac'], '-d', f'{b}/java', f'{d}/Main.java'], [TOOLS['java'], '-cp', f'{b}/java', 'Main'])
	if TOOLS['node']:
		langs['JavaScript (Node)'] = (f'{name}.js', None, [TOOLS['node'], f'{d}/{name}.js'])
	if TOOLS['python']:
		langs['Python (CPython)'] = (f'{name}.py', None, [TOOLS['python'], f'{d}/{name}.py'])
	if TOOLS['pypy']:
		langs['Python (PyPy)'] = (f'{name}.py', None, [TOOLS['pypy'], f'{d}/{name}.py'])
	if TOOLS['php']:
		langs['PHP'] = (f'{name}.php', None, [TOOLS['php'], f'{d}/{name}.php'])
	if TOOLS['lua']:
		langs['Lua'] = (f'{name}.lua', None, [TOOLS['lua'], f'{d}/{name}.lua'])
	runner = [TOOLS['java'], '-cp', f'{JAR}:{RUNNER}', 'LSBench', '--json']
	ls = runner + [f'{d}/{name}.leek']
	langs['LeekScript v4'] = (f'{name}.leek', None, ls + ['--version', '4'])
	langs['LeekScript v4 sans opérations'] = (f'{name}.leek', None, ls + ['--version', '4', '--no-ops'])
	# Mode strict : le même programme, sauf les conteneurs vides, que le mode strict veut typés
	# (<nom>.strict.leek quand il existe)
	strict = f'{name}.strict.leek' if os.path.exists(os.path.join(d, f'{name}.strict.leek')) else f'{name}.leek'
	langs['LeekScript v4 strict'] = (strict, None, runner + [f'{d}/{strict}', '--version', '4', '--strict'])
	if not os.path.exists(os.path.join(d, 'skip-v1')):
		langs['LeekScript v1'] = (f'{name}.leek', None, ls + ['--version', '1'])
	return langs


def build_runner():
	os.makedirs(RUNNER, exist_ok=True)
	subprocess.run([TOOLS['javac'], '-cp', JAR, '-d', RUNNER, os.path.join(HERE, 'runners', 'LSBench.java')], check=True)


def run(cmd, timeout):
	t = time.perf_counter()
	out = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout)
	dt = time.perf_counter() - t
	return dt, out


def ls_metrics(stderr):
	for line in reversed(stderr.strip().splitlines()):
		if line.startswith('{'):
			return json.loads(line)
	return None


def bench_program(name, d, runs, check_only, timeout, ls_runs, only=None):
	expected = open(os.path.join(d, 'expected.txt')).read().strip()
	res = {}
	for lang, (src, build, cmd) in languages(name, d).items():
		if only and not any(o.lower() in lang.lower() for o in only):
			continue
		if not os.path.exists(os.path.join(d, src)):
			continue
		if build:
			os.makedirs(os.path.join(BUILD, name), exist_ok=True)
			b = subprocess.run(build, capture_output=True, text=True)
			if b.returncode != 0:
				res[lang] = {'error': 'build: ' + b.stderr[-500:]}
				print(f'  {lang:32} ÉCHEC de construction')
				continue
		times, ls = [], []
		ok = True
		for i in range(1 if check_only else runs):
			try:
				dt, out = run(cmd, timeout)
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
			m = ls_metrics(out.stderr) if lang.startswith('LeekScript') else None
			if m:
				ls.append(m)
		if not ok:
			continue
		r = {'process_s': times, 'process_median_s': statistics.median(times)}
		if ls:
			r['compile_s'] = statistics.median(m['compile_ns'] for m in ls) / 1e9
			r['compile_warm_s'] = statistics.median(m['compile_warm_ns'] for m in ls) / 1e9
			r['first_run_s'] = statistics.median(m['first_ns'] for m in ls) / 1e9
			r['operations'] = ls[0]['operations']
			if ls_runs > 1 and not check_only:
				_, out = run(cmd + ['--runs', str(ls_runs)], timeout * ls_runs)
				w = ls_metrics(out.stderr)
				r['warm_median_s'] = w['warm_median_ns'] / 1e9
				r['warm_min_s'] = w['warm_min_ns'] / 1e9
		res[lang] = r
		extra = ''
		if 'first_run_s' in r:
			extra = f"  (compilation {r['compile_s']*1000:.0f} ms / {r['compile_warm_s']*1000:.0f} ms à chaud, exécution {r['first_run_s']*1000:.0f} ms"
			if 'warm_median_s' in r:
				extra += f", à chaud {r['warm_median_s']*1000:.0f} ms"
			extra += f", {r['operations']:,} ops)"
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
		'versions': {k: version_of([v, '--version']) for k, v in TOOLS.items() if v and k != 'javac'},
	}
	os.makedirs(os.path.join(HERE, 'results'), exist_ok=True)
	path = os.path.join(HERE, 'results', f"{meta['machine']}-{meta['date'][:16].replace(':', '')}.json")
	with open(path, 'w') as f:
		json.dump({'meta': meta, 'results': results}, f, indent=1, ensure_ascii=False)
	print('→', path)


if __name__ == '__main__':
	main()
