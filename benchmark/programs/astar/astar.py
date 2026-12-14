import json
import os
import sys
import time

W = 50
H = 50
PAIRS = 8000
INF = 1000000000


def heap_push(heap, size, key):
    i = size
    heap[i] = key
    while i > 0:
        parent = (i - 1) // 2
        if heap[parent] <= heap[i]:
            break
        tmp = heap[parent]
        heap[parent] = heap[i]
        heap[i] = tmp
        i = parent
    return size + 1


def heap_pop(heap, size):
    # Retire la racine : le dernier élément remonte à sa place et redescend. Rend la nouvelle taille.
    size -= 1
    heap[0] = heap[size]
    i = 0
    while True:
        left = 2 * i + 1
        right = left + 1
        smallest = i
        if left < size and heap[left] < heap[smallest]:
            smallest = left
        if right < size and heap[right] < heap[smallest]:
            smallest = right
        if smallest == i:
            break
        tmp = heap[smallest]
        heap[smallest] = heap[i]
        heap[i] = tmp
        i = smallest
    return size


def heuristic(c, goal):
    return abs(c % W - goal % W) + abs(c // W - goal // W)


def astar(grid, g, closed, heap, start, goal):
    for i in range(W * H):
        g[i] = INF
        closed[i] = 0
    size = 0
    g[start] = 0
    size = heap_push(heap, size, heuristic(start, goal) * 4096 + start)
    while size > 0:
        key = heap[0]
        size = heap_pop(heap, size)
        c = key % 4096
        if c == goal:
            return g[c]
        if closed[c] == 1:
            continue
        closed[c] = 1
        x = c % W
        y = c // W
        ng = g[c] + 1
        if x > 0:
            n = c - 1
            if grid[n] == 0 and closed[n] == 0 and ng < g[n]:
                g[n] = ng
                size = heap_push(heap, size, (ng + heuristic(n, goal)) * 4096 + n)
        if x < W - 1:
            n = c + 1
            if grid[n] == 0 and closed[n] == 0 and ng < g[n]:
                g[n] = ng
                size = heap_push(heap, size, (ng + heuristic(n, goal)) * 4096 + n)
        if y > 0:
            n = c - W
            if grid[n] == 0 and closed[n] == 0 and ng < g[n]:
                g[n] = ng
                size = heap_push(heap, size, (ng + heuristic(n, goal)) * 4096 + n)
        if y < H - 1:
            n = c + W
            if grid[n] == 0 and closed[n] == 0 and ng < g[n]:
                g[n] = ng
                size = heap_push(heap, size, (ng + heuristic(n, goal)) * 4096 + n)
    return -1


def run():
    seed = 42
    grid = []
    g = []
    closed = []
    heap = []
    for i in range(W * H):
        seed = seed * 48271 % 2147483647
        grid.append(1 if seed % 100 < 20 else 0)
        g.append(INF)
        closed.append(0)
    for i in range(4 * W * H):
        heap.append(0)

    total = 0
    for p in range(PAIRS):
        seed = seed * 48271 % 2147483647
        start = seed % (W * H)
        seed = seed * 48271 % 2147483647
        goal = seed % (W * H)
        if grid[start] == 0 and grid[goal] == 0:
            total += astar(grid, g, closed, heap, start, goal)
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
