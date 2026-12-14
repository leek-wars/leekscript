import json
import os
import sys
import time
from functools import reduce


def make_adder(k):
    return lambda x: x + k


def run():
    n, iterations = 10000, 1500
    seed = 42
    data = []
    for i in range(n):
        seed = seed * 48271 % 2147483647
        data.append(seed % 1000)
    total = 0
    for it in range(iterations):
        add = make_adder(it)
        mapped = list(map(lambda x: add(x) * 3, data))
        filtered = list(filter(lambda x: x % 2 == 0, mapped))
        total += reduce(lambda acc, x: acc + x, filtered, 0)
    return total


# Lanceur du banc : LSBENCH_RUNS appels de run() dans le même processus, chacun chronométré (temps en ns sur stderr)
runs = int(os.environ.get('LSBENCH_RUNS') or 1)
times = []
result = None
for _ in range(runs):
    t = time.perf_counter_ns()
    r = run()
    times.append(time.perf_counter_ns() - t)
    if result is None:
        result = r
    elif r != result:
        print('run() a rendu ' + str(r) + ' au lieu de ' + str(result), file=sys.stderr)
        sys.exit(1)
print(result)
print(json.dumps({'times_ns': times}), file=sys.stderr)
