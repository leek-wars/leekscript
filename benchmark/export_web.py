#!/usr/bin/env python3
"""
Exporte un résultat de bench.py pour la page LeekScript du site :

    python3 benchmark/export_web.py benchmark/results/<machine>-<date>.json > leekscript-bench.json

Pour chaque langage publié : son identifiant, son nom, et deux mesures du temps d'exécution de chaque
programme en ms, prises dans le processus, sans le démarrage : `times`, à chaud (régime établi, médiane
des appels après le premier), et `times_first`, au premier appel. Pour chacune, le facteur par rapport au
C++ (moyenne géométrique des rapports, programme par programme : `factor`, `factor_first`). Langages
rangés du plus rapide au plus lent à chaud. Puis les médianes de compilation et de mémoire, et pour les langages
JavaScript et Python de Leek Wars, leurs opérations comptées par rapport au LeekScript 5.
"""

import json
import math
import statistics
import sys

# Langages publiés : identifiant stable, nom affiché, clé du résultat de bench.py ; une variante sans
# comptage (--no-counters, sans les compteurs d'opérations et de RAM des combats) donne sa version de base
LANGUAGES = [
	{'id': 'cpp', 'name': 'C++', 'key': 'C++'},
	{'id': 'rust', 'name': 'Rust', 'key': 'Rust'},
	{'id': 'go', 'name': 'Go', 'key': 'Go'},
	{'id': 'java', 'name': 'Java', 'key': 'Java'},
	{'id': 'kotlin', 'name': 'Kotlin', 'key': 'Kotlin'},
	{'id': 'csharp', 'name': 'C#', 'key': 'C#'},
	{'id': 'node', 'name': 'JavaScript (Node)', 'key': 'JavaScript (Node)'},
	{'id': 'bun', 'name': 'JavaScript (Bun)', 'key': 'JavaScript (Bun)'},
	{'id': 'pypy', 'name': 'Python (PyPy)', 'key': 'Python (PyPy)'},
	{'id': 'cpython', 'name': 'Python (CPython)', 'key': 'Python (CPython)'},
	{'id': 'php', 'name': 'PHP', 'key': 'PHP'},
	{'id': 'lua', 'name': 'Lua', 'key': 'Lua'},
	{'id': 'luajit', 'name': 'LuaJIT', 'key': 'LuaJIT'},
	{'id': 'ruby', 'name': 'Ruby', 'key': 'Ruby'},  # « Ruby (YJIT) » quand il a été lancé avec YJIT
	# Les programmes JavaScript et Python lancés comme des IA de joueur (bac à sable de Leek Wars, compteurs
	# d'opérations) : TypeScript y est transpilé en JavaScript. Leur processus est le lanceur de test du
	# générateur, sans rapport avec la mémoire d'une IA en combat : pas de mémoire publiée
	{'id': 'lw_js', 'name': 'JavaScript / TypeScript (Leek Wars)', 'key': 'JavaScript (Leek Wars)', 'game': True},
	{'id': 'lw_python', 'name': 'Python (Leek Wars)', 'key': 'Python (Leek Wars)', 'game': True},
	{'id': 'ls5', 'name': 'LeekScript 5', 'key': 'LeekScript v5', 'leekscript': True},
	{'id': 'ls5_strict', 'name': 'LeekScript 5 strict', 'key': 'LeekScript v5 strict', 'leekscript': True},
	{'id': 'ls4', 'name': 'LeekScript 4', 'key': 'LeekScript v4', 'leekscript': True},
	{'id': 'ls4_strict', 'name': 'LeekScript 4 strict', 'key': 'LeekScript v4 strict', 'leekscript': True},
	{'id': 'ls1', 'name': 'LeekScript 1', 'key': 'LeekScript v1', 'leekscript': True},
	{'id': 'ls5_nc', 'name': 'LeekScript 5', 'key': 'LeekScript v5 sans comptage', 'leekscript': True, 'base': 'ls5'},
	{'id': 'ls5_strict_nc', 'name': 'LeekScript 5 strict', 'key': 'LeekScript v5 strict sans comptage', 'leekscript': True, 'base': 'ls5_strict'},
	{'id': 'ls4_nc', 'name': 'LeekScript 4', 'key': 'LeekScript v4 sans comptage', 'leekscript': True, 'base': 'ls4'},
	{'id': 'ls4_strict_nc', 'name': 'LeekScript 4 strict', 'key': 'LeekScript v4 strict sans comptage', 'leekscript': True, 'base': 'ls4_strict'},
	{'id': 'ls1_nc', 'name': 'LeekScript 1', 'key': 'LeekScript v1 sans comptage', 'leekscript': True, 'base': 'ls1'},
]
# Compilateurs mesurés à part (un processus par compilation) : identifiant, nom affiché, clé du résultat
COMPILERS = [('cpp', 'C++ (g++ -O2)', 'C++'), ('rust', 'Rust (rustc -O2)', 'Rust'), ('go', 'Go (go build)', 'Go'), ('java', 'Java (javac)', 'Java'), ('kotlin', 'Kotlin (kotlinc)', 'Kotlin'), ('csharp', 'C# (csc)', 'C#')]


def median(values, scale=1, digits=0):
	"""Médiane (haute) des valeurs présentes, multipliée par `scale` et arrondie ; None si aucune."""
	values = [v for v in values if v is not None]
	return round(statistics.median_high(values) * scale, digits or None) if values else None


def main():
	data = json.load(open(sys.argv[1]))
	results = data['results']
	empty = results.pop('empty')
	programs = sorted(results)

	def field(key, name, *fallbacks):
		# Valeur `name` du langage `key` pour chaque programme (ou le premier champ de repli présent :
		# noms des résultats plus anciens)
		def value(r):
			return next((r[n] for n in (name, *fallbacks) if n in r), None)
		return [value(results[p].get(key, {})) for p in programs]

	def execution_ms(key, name):
		# Temps de chaque programme en ms ; None : pas mesuré, en échec, ou à chaud impossible
		return [None if t is None else t * 1000 for t in field(key, name)]

	def factor(times, reference):
		ratios = [t / r for t, r in zip(times, reference) if t and r]
		return round(math.exp(sum(map(math.log, ratios)) / len(ratios)), 1) if ratios else None

	def rounded(times):
		# Au dixième de ms sous 10 ms : un programme chaud de quelques ms garde un rapport juste
		return [None if t is None else round(t, 1) if t < 10 else round(t) for t in times]

	cpp_warm, cpp_first = execution_ms('C++', 'warm_median_s'), execution_ms('C++', 'first_run_s')
	ruby_yjit, php_jit = data['meta'].get('ruby_yjit'), data['meta'].get('php_jit')
	languages = []
	for l in LANGUAGES:
		warm, first = execution_ms(l['key'], 'warm_median_s'), execution_ms(l['key'], 'first_run_s')
		f, f_first = factor(warm, cpp_warm), factor(first, cpp_first)
		if f is None and f_first is None:  # pas mesuré
			continue
		entry = {
			'id': l['id'], 'name': 'Ruby (YJIT)' if l['id'] == 'ruby' and ruby_yjit else 'PHP (JIT)' if l['id'] == 'php' and php_jit else l['name'],
			'leekscript': l.get('leekscript', False), 'counters': 'base' not in l,
			'factor': f, 'factor_first': f_first, 'times': rounded(warm), 'times_first': rounded(first),
		}
		if 'base' in l:
			entry['base'] = l['base']
		languages.append(entry)
	languages.sort(key=lambda language: language['factor'] or math.inf)

	# Compilation, médiane sur les programmes, en ms : g++, rustc, go build, javac, kotlinc et csc, et LeekScript 5 en bytecode direct,
	# d'abord dans une JVM neuve (son étape de construction), puis avec un compilateur déjà chargé et chauffé
	# (des IA compilées à la chaîne). Chaque entrée porte son nom (`name`) ou la clé de traduction de la page.
	compilation = [{'id': id, 'name': name, 'ms': median(field(key, 'build_s'), 1000)} for id, name, key in COMPILERS] + [
		{'id': 'ls5_cold', 'nameKey': 'compile_ls5_cold', 'leekscript': True, 'ms': median(field('LeekScript v5', 'build_s', 'compile_cold_s'), 1000)},
		{'id': 'ls5', 'nameKey': 'compile_ls5', 'leekscript': True, 'ms': median(field('LeekScript v5', 'compile_server_s'), 1000)},
	]
	# Mémoire : pic de mémoire résidente du processus (runtime compris), médiane sur les programmes, en Mo,
	# à l'exécution pour chaque langage, à la compilation pour les compilateurs
	memory = sorted(({'id': l['id'], 'mb': median(field(l['key'], 'rss_mb'), digits=1)} for l in LANGUAGES if not l.get('game')), key=lambda m: m['mb'] or 0)
	compile_memory = [{'id': id, 'name': name, 'mb': median(field(key, 'build_rss_mb'), digits=1)} for id, name, key in COMPILERS] + [
		{'id': 'ls5', 'name': 'LeekScript 5', 'leekscript': True, 'mb': median(field('LeekScript v5', 'build_rss_mb', 'compile_rss_mb'), digits=1)},
	]
	# JavaScript et Python de Leek Wars : opérations comptées (la limite d'un tour de combat) par rapport au
	# LeekScript 5, moyenne géométrique des rapports, et démarrage du contexte d'une IA, médiane en ms
	ls5_ops = field('LeekScript v5', 'operations')
	game = []
	for l in LANGUAGES:
		if l.get('game') and any(field(l['key'], 'operations')):
			game.append({'id': l['id'], 'factor': factor(field(l['key'], 'operations'), ls5_ops), 'startup_ms': median(field(l['key'], 'startup_s'), 1000)})
	meta = data['meta']
	json.dump({
		'programs': programs,
		'languages': languages,
		'compilation': [c for c in compilation if c['ms'] is not None],
		'memory': [m for m in memory if m['mb'] is not None],
		'compile_memory': [m for m in compile_memory if m['mb'] is not None],
		'game': game,
		# Socle du processus LeekScript : le programme vide, chargé depuis le cache
		'memory_baseline': round(empty.get('LeekScript v5', {}).get('rss_mb') or 0) or None,
		'cpu': meta['cpu'],
		'runs': meta['runs'],
		'warm_runs': meta.get('ls_runs'),  # appels par processus pour la mesure à chaud
	}, sys.stdout, ensure_ascii=False, indent='\t')
	print()


if __name__ == '__main__':
	main()
