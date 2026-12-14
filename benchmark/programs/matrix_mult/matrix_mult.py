import json
import math
import os
import sys
import time

N = 300
seed = 42


def next_random():
    global seed
    seed = seed * 48271 % 2147483647
    return seed / 2147483647


def random_matrix():
    m = []
    for i in range(N):
        row = []
        for j in range(N):
            row.append(next_random())
        m.append(row)
    return m


def multiply(a, b):
    c = []
    for i in range(N):
        row = []
        for j in range(N):
            s = 0.0
            for k in range(N):
                s += a[i][k] * b[k][j]
            row.append(s)
        c.append(row)
    return c


def run():
    global seed
    seed = 42
    a = random_matrix()
    b = random_matrix()
    c = multiply(a, b)
    total = 0.0
    for i in range(N):
        for j in range(N):
            total += c[i][j]
    return math.floor(total * 1e6)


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
