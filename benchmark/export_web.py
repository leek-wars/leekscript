#!/usr/bin/env python3
"""
Exporte un résultat de bench.py pour la page LeekScript du site :

    python3 benchmark/export_web.py benchmark/results/<machine>-<date>.json > leekscript-bench.json

Pour chaque langage publié : son identifiant, son nom, son facteur par rapport au C++ (moyenne
géométrique des rapports, programme par programme), et pour chaque programme son temps
d'exécution en ms (sans le démarrage ; LeekScript et Java : premier passage, mesuré dans le processus). Langages rangés du plus
rapide au plus lent. Puis les médianes de compilation et de mémoire.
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
	{'id': 'java', 'name': 'Java', 'key': 'Java'},
	{'id': 'node', 'name': 'JavaScript (Node)', 'key': 'JavaScript (Node)'},
	{'id': 'pypy', 'name': 'Python (PyPy)', 'key': 'Python (PyPy)'},
	{'id': 'cpython', 'name': 'Python (CPython)', 'key': 'Python (CPython)'},
	{'id': 'php', 'name': 'PHP', 'key': 'PHP'},
	{'id': 'lua', 'name': 'Lua', 'key': 'Lua'},
	{'id': 'ls5', 'name': 'LeekScript 5', 'key': 'LeekScript v5', 'leekscript': True},
	{'id': 'ls5_strict', 'name': 'LeekScript 5 strict', 'key': 'LeekScript v5 strict', 'leekscript': True},
	{'id': 'ls1', 'name': 'LeekScript 1', 'key': 'LeekScript v1', 'leekscript': True},
	{'id': 'ls5_nc', 'name': 'LeekScript 5', 'key': 'LeekScript v5 sans comptage', 'leekscript': True, 'base': 'ls5'},
	{'id': 'ls5_strict_nc', 'name': 'LeekScript 5 strict', 'key': 'LeekScript v5 strict sans comptage', 'leekscript': True, 'base': 'ls5_strict'},
]
# Compilateurs mesurés à part (un processus par compilation) : identifiant, nom affiché, clé du résultat
COMPILERS = [('cpp', 'C++ (g++ -O2)', 'C++'), ('rust', 'Rust (rustc -O2)', 'Rust'), ('java', 'Java (javac)', 'Java')]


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

	def execution_ms(program, key):
		r = results[program].get(key)
		if 'process_median_s' not in empty.get(key, {}) or not r or 'error' in r:  # pas mesuré, ou en échec
			return None
		if 'first_run_s' in r:
			return r['first_run_s'] * 1000
		return max(r['process_median_s'] - empty[key]['process_median_s'], 0.001) * 1000

	times = {l['key']: [execution_ms(p, l['key']) for p in programs] for l in LANGUAGES}
	reference = times['C++']
	languages = []
	for l in LANGUAGES:
		ratios = [t / r for t, r in zip(times[l['key']], reference) if t and r]
		if not ratios:  # pas mesuré
			continue
		entry = {
			'id': l['id'], 'name': l['name'], 'leekscript': l.get('leekscript', False), 'counters': 'base' not in l,
			'factor': round(math.exp(sum(map(math.log, ratios)) / len(ratios)), 1),
			'times': [None if t is None else round(t) for t in times[l['key']]],
		}
		if 'base' in l:
			entry['base'] = l['base']
		languages.append(entry)
	languages.sort(key=lambda language: language['factor'])

	# Compilation, médiane sur les programmes, en ms : g++, rustc et javac, et LeekScript 5 en bytecode direct,
	# d'abord dans une JVM neuve (son étape de construction), puis avec un compilateur déjà chargé et chauffé
	# (des IA compilées à la chaîne). Chaque entrée porte son nom (`name`) ou la clé de traduction de la page.
	compilation = [{'id': id, 'name': name, 'ms': median(field(key, 'build_s'), 1000)} for id, name, key in COMPILERS] + [
		{'id': 'ls5_cold', 'nameKey': 'compile_ls5_cold', 'leekscript': True, 'ms': median(field('LeekScript v5', 'build_s', 'compile_cold_s'), 1000)},
		{'id': 'ls5', 'nameKey': 'compile_ls5', 'leekscript': True, 'ms': median(field('LeekScript v5', 'compile_server_s'), 1000)},
	]
	# Mémoire : pic de mémoire résidente du processus (runtime compris), médiane sur les programmes, en Mo,
	# à l'exécution pour chaque langage, à la compilation pour les compilateurs
	memory = sorted(({'id': l['id'], 'mb': median(field(l['key'], 'rss_mb'), digits=1)} for l in LANGUAGES), key=lambda m: m['mb'] or 0)
	compile_memory = [{'id': id, 'name': name, 'mb': median(field(key, 'build_rss_mb'), digits=1)} for id, name, key in COMPILERS] + [
		{'id': 'ls5', 'name': 'LeekScript 5', 'leekscript': True, 'mb': median(field('LeekScript v5', 'build_rss_mb', 'compile_rss_mb'), digits=1)},
	]
	meta = data['meta']
	json.dump({
		'programs': programs,
		'languages': languages,
		'compilation': [c for c in compilation if c['ms'] is not None],
		'memory': [m for m in memory if m['mb'] is not None],
		'compile_memory': [m for m in compile_memory if m['mb'] is not None],
		# Socle du processus LeekScript : le programme vide, chargé depuis le cache
		'memory_baseline': round(empty.get('LeekScript v5', {}).get('rss_mb') or 0) or None,
		'cpu': meta['cpu'],
		'runs': meta['runs'],
	}, sys.stdout, ensure_ascii=False, indent='\t')
	print()


if __name__ == '__main__':
	main()
