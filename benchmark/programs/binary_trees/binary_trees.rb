def make(d)
  return [nil, nil] if d == 0
  [make(d - 1), make(d - 1)]
end

def check(n)
  return 1 if n[0].nil?
  1 + check(n[0]) + check(n[1])
end

def run
  min_depth, max_depth = 4, 16
  total = check(make(max_depth + 1))
  long_lived = make(max_depth)
  min_depth.step(max_depth, 2) do |d|
    iterations = 1 << (max_depth - d + min_depth)
    c = 0
    iterations.times { c += check(make(d)) }
    total += c
  end
  total += check(long_lived)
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
