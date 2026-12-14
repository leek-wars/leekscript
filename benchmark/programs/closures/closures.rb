def make_adder(k)
  ->(x) { x + k }
end

def run
  n, iterations = 10000, 1500
  seed = 42
  data = []
  n.times do
    seed = seed * 48271 % 2147483647
    data << seed % 1000
  end
  total = 0
  iterations.times do |it|
    add = make_adder(it)
    mapped = data.map { |x| add.(x) * 3 }
    filtered = mapped.select { |x| x % 2 == 0 }
    total += filtered.reduce(0) { |acc, x| acc + x }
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
