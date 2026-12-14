import json
import os
import sys
import time

sys.setrecursionlimit(10000)


def quicksort(a, lo, hi):
    i = lo
    j = hi
    p = a[(lo + hi) // 2]
    while i <= j:
        while a[i] < p:
            i += 1
        while a[j] > p:
            j -= 1
        if i <= j:
            t = a[i]
            a[i] = a[j]
            a[j] = t
            i += 1
            j -= 1
    if lo < j:
        quicksort(a, lo, j)
    if i < hi:
        quicksort(a, i, hi)


def main(n):
    a = []
    seed = 42
    for _ in range(n):
        seed = seed * 48271 % 2147483647
        a.append(seed)
    quicksort(a, 0, n - 1)
    s = 0
    for k in range(n):
        s = (s * 31 + a[k]) % 1000000007
    return s


def run():
    return main(1000000)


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
