W = 60
H = 60

def bfs(grid, dist, queue, start)
  (W * H).times { |i| dist[i] = -1 }
  head = 0
  tail = 0
  queue[tail] = start
  tail += 1
  dist[start] = 0
  total = 0
  while head < tail
    c = queue[head]
    head += 1
    d = dist[c]
    total += d
    x = c % W
    y = c / W
    if x > 0
      n = c - 1
      if grid[n] == 0 && dist[n] == -1
        dist[n] = d + 1
        queue[tail] = n
        tail += 1
      end
    end
    if x < W - 1
      n = c + 1
      if grid[n] == 0 && dist[n] == -1
        dist[n] = d + 1
        queue[tail] = n
        tail += 1
      end
    end
    if y > 0
      n = c - W
      if grid[n] == 0 && dist[n] == -1
        dist[n] = d + 1
        queue[tail] = n
        tail += 1
      end
    end
    if y < H - 1
      n = c + W
      if grid[n] == 0 && dist[n] == -1
        dist[n] = d + 1
        queue[tail] = n
        tail += 1
      end
    end
  end
  total
end

def run
  seed = 42
  grid = []
  dist = []
  queue = []
  (W * H).times do
    seed = seed * 48271 % 2147483647
    grid << (seed % 100 < 20 ? 1 : 0)
    dist << -1
    queue << 0
  end

  total = 0
  0.step(W * H - 1, 2) do |s|
    total += bfs(grid, dist, queue, s) if grid[s] == 0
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
