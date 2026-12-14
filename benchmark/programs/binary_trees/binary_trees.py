import json
import os
import sys
import time


def make(d):
    if d == 0:
        return (None, None)
    return (make(d - 1), make(d - 1))


def check(n):
    if n[0] is None:
        return 1
    return 1 + check(n[0]) + check(n[1])


def run():
    min_depth, max_depth = 4, 16
    total = check(make(max_depth + 1))
    long_lived = make(max_depth)
    for d in range(min_depth, max_depth + 1, 2):
        iterations = 1 << (max_depth - d + min_depth)
        c = 0
        for i in range(iterations):
            c += check(make(d))
        total += c
    total += check(long_lived)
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
