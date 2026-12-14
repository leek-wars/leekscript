import json
import os
import sys
import time


def run():
    n = 2000000
    seed = 42
    values = []
    for i in range(n):
        seed = seed * 48271 % 2147483647
        values.append(seed % 1000000)
    values.sort()
    checksum = 0
    for i in range(n):
        checksum += values[i] * (i % 1000)
    return checksum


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
