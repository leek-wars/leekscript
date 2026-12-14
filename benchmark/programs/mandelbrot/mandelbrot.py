import json
import os
import sys
import time

W = 600
H = 600
MAX_ITER = 50


def run():
    inside = 0
    total = 0
    for y in range(H):
        ci = 2.0 * y / H - 1.0
        for x in range(W):
            cr = 2.0 * x / W - 1.5
            zr = zi = tr = ti = 0.0
            i = 0
            while i < MAX_ITER and tr + ti <= 4.0:
                zi = 2.0 * zr * zi + ci
                zr = tr - ti + cr
                tr = zr * zr
                ti = zi * zi
                i += 1
            total += i
            if i == MAX_ITER:
                inside += 1
    return inside * 100000000 + total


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
