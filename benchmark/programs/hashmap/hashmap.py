import json
import os
import sys
import time


def run():
    n = 1500000
    seed = 42
    ints = {}
    for i in range(n):
        seed = seed * 48271 % 2147483647
        ints[seed] = i
    total = 0
    seed = 42
    for i in range(n):
        seed = seed * 48271 % 2147483647
        total += ints[seed]
        if i in ints:
            total += 1

    words = {}
    distinct = 0
    for i in range(n):
        seed = seed * 48271 % 2147483647
        w = "w" + str(seed % 20000)
        if w not in words:
            words[w] = 1
            distinct += 1
        else:
            words[w] += 1
    for i in range(1000):
        c = words.get("w" + str(i))
        if c is not None:
            total += c * i
    return total + distinct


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
