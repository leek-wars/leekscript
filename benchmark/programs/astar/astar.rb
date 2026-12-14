W = 50
H = 50
PAIRS = 8000
INF = 1000000000

def heap_push(heap, size, key)
  i = size
  heap[i] = key
  while i > 0
    parent = (i - 1) / 2
    break if heap[parent] <= heap[i]
    tmp = heap[parent]
    heap[parent] = heap[i]
    heap[i] = tmp
    i = parent
  end
  size + 1
end

# Retire la racine : le dernier élément remonte à sa place et redescend. Rend la nouvelle taille.
def heap_pop(heap, size)
  size -= 1
  heap[0] = heap[size]
  i = 0
  while true
    left = 2 * i + 1
    right = left + 1
    smallest = i
    smallest = left if left < size && heap[left] < heap[smallest]
    smallest = right if right < size && heap[right] < heap[smallest]
    break if smallest == i
    tmp = heap[smallest]
    heap[smallest] = heap[i]
    heap[i] = tmp
    i = smallest
  end
  size
end

def heuristic(c, goal)
  (c % W - goal % W).abs + (c / W - goal / W).abs
end

def astar(grid, g, closed, heap, start, goal)
  (W * H).times do |i|
    g[i] = INF
    closed[i] = 0
  end
  size = 0
  g[start] = 0
  size = heap_push(heap, size, heuristic(start, goal) * 4096 + start)
  while size > 0
    key = heap[0]
    size = heap_pop(heap, size)
    c = key % 4096
    return g[c] if c == goal
    next if closed[c] == 1
    closed[c] = 1
    x = c % W
    y = c / W
    ng = g[c] + 1
    if x > 0
      n = c - 1
      if grid[n] == 0 && closed[n] == 0 && ng < g[n]
        g[n] = ng
        size = heap_push(heap, size, (ng + heuristic(n, goal)) * 4096 + n)
      end
    end
    if x < W - 1
      n = c + 1
      if grid[n] == 0 && closed[n] == 0 && ng < g[n]
        g[n] = ng
        size = heap_push(heap, size, (ng + heuristic(n, goal)) * 4096 + n)
      end
    end
    if y > 0
      n = c - W
      if grid[n] == 0 && closed[n] == 0 && ng < g[n]
        g[n] = ng
        size = heap_push(heap, size, (ng + heuristic(n, goal)) * 4096 + n)
      end
    end
    if y < H - 1
      n = c + W
      if grid[n] == 0 && closed[n] == 0 && ng < g[n]
        g[n] = ng
        size = heap_push(heap, size, (ng + heuristic(n, goal)) * 4096 + n)
      end
    end
  end
  -1
end

def run
  seed = 42
  grid = []
  g = []
  closed = []
  heap = []
  (W * H).times do
    seed = seed * 48271 % 2147483647
    grid << (seed % 100 < 20 ? 1 : 0)
    g << INF
    closed << 0
  end
  (4 * W * H).times { heap << 0 }

  total = 0
  PAIRS.times do
    seed = seed * 48271 % 2147483647
    start = seed % (W * H)
    seed = seed * 48271 % 2147483647
    goal = seed % (W * H)
    total += astar(grid, g, closed, heap, start, goal) if grid[start] == 0 && grid[goal] == 0
  end
  total
end

# Lanceur du banc : LSBENCH_RUNS appels de run dans le même processus, chacun chronométré (temps en ns sur stderr)
runs = [(ENV['LSBENCH_RUNS'] || '1').to_i, 1].max
times = []
result = nil
runs.times do
  t = Process.clock_gettime(Process::CLOCK_MONOTONIC, :nanosecond)
  r = run
  times << Process.clock_gettime(Process::CLOCK_MONOTONIC, :nanosecond) - t
  if result.nil?
    result = r
  elsif r != result
    warn "LSBENCH_RUNS : résultat différent (#{r} au lieu de #{result})"
    exit 1
  end
end
puts result
$stderr.puts "{\"times_ns\":[#{times.join(',')}]}"
