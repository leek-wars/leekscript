import json
import os
import sys
import time

ROUNDS = 15000


def run():
    seed = 42
    total = 0
    for r in range(ROUNDS):
        parts = []
        for i in range(200):
            seed = seed * 48271 % 2147483647
            parts.append("w" + str(seed % 1000))
        s = ",".join(parts)
        total += len(s)
        s2 = s.replace("w1", "X")
        total += len(s2)
        pieces = s2.split(",")
        total += len(pieces)
        total += s2.find("X5")
        acc = ""
        for p in pieces:
            if len(p) > 2:
                acc += p
        total += len(acc)
        nines = 0
        length = len(acc)
        for j in range(length):
            if acc[j] == "9":
                nines += 1
        total += nines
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
