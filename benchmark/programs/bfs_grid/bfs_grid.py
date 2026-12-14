import json
import os
import sys
import time

W = 60
H = 60


def bfs(grid, dist, queue, start):
    for i in range(W * H):
        dist[i] = -1
    head = 0
    tail = 0
    queue[tail] = start
    tail += 1
    dist[start] = 0
    total = 0
    while head < tail:
        c = queue[head]
        head += 1
        d = dist[c]
        total += d
        x = c % W
        y = c // W
        if x > 0:
            n = c - 1
            if grid[n] == 0 and dist[n] == -1:
                dist[n] = d + 1
                queue[tail] = n
                tail += 1
        if x < W - 1:
            n = c + 1
            if grid[n] == 0 and dist[n] == -1:
                dist[n] = d + 1
                queue[tail] = n
                tail += 1
        if y > 0:
            n = c - W
            if grid[n] == 0 and dist[n] == -1:
                dist[n] = d + 1
                queue[tail] = n
                tail += 1
        if y < H - 1:
            n = c + W
            if grid[n] == 0 and dist[n] == -1:
                dist[n] = d + 1
                queue[tail] = n
                tail += 1
    return total


def run():
    seed = 42
    grid = []
    dist = []
    queue = []
    for i in range(W * H):
        seed = seed * 48271 % 2147483647
        grid.append(1 if seed % 100 < 20 else 0)
        dist.append(-1)
        queue.append(0)

    total = 0
    for s in range(0, W * H, 2):
        if grid[s] == 0:
            total += bfs(grid, dist, queue, s)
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
