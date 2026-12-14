import json
import math
import os
import sys
import time


class Vec2:
    __slots__ = ('x', 'y')

    def __init__(self, x, y):
        self.x = x
        self.y = y

    def add(self, o):
        return Vec2(self.x + o.x, self.y + o.y)

    def scale(self, k):
        return Vec2(self.x * k, self.y * k)

    def length(self):
        return math.sqrt(self.x * self.x + self.y * self.y)


def run():
    n, steps = 1000, 3000
    seed = 42
    positions, velocities = [], []
    for i in range(n):
        positions.append(Vec2(i % 10, i // 10))
        seed = seed * 48271 % 2147483647
        vx = (seed % 2001 - 1000) / 1000
        seed = seed * 48271 % 2147483647
        vy = (seed % 2001 - 1000) / 1000
        velocities.append(Vec2(vx, vy))
    for s in range(steps):
        for i in range(n):
            positions[i] = positions[i].add(velocities[i].scale(0.5))
            if positions[i].length() > 100:
                velocities[i] = velocities[i].scale(-1)
    total = 0.0
    for i in range(n):
        total += positions[i].length()
    return math.floor(total * 1000)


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
