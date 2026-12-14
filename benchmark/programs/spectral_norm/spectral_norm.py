import json
import math
import os
import sys
import time

N = 500


def a(i, j):
    return 1.0 / ((i + j) * (i + j + 1) // 2 + i + 1)


# A * v
def mult_av(v):
    out = []
    for i in range(N):
        s = 0.0
        for j in range(N):
            s += a(i, j) * v[j]
        out.append(s)
    return out


# transposée(A) * v
def mult_atv(v):
    out = []
    for i in range(N):
        s = 0.0
        for j in range(N):
            s += a(j, i) * v[j]
        out.append(s)
    return out


def mult_atav(v):
    return mult_atv(mult_av(v))


def run():
    u = []
    for i in range(N):
        u.append(1.0)
    v = []
    for k in range(10):
        v = mult_atav(u)
        u = mult_atav(v)
    vBv = vv = 0.0
    for i in range(N):
        vBv += u[i] * v[i]
        vv += v[i] * v[i]
    return math.floor(math.sqrt(vBv / vv) * 1e12)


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
