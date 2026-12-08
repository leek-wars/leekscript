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
print(total)
