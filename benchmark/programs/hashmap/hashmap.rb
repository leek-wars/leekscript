def run
  n = 1500000
  seed = 42
  ints = {}
  n.times do |i|
    seed = seed * 48271 % 2147483647
    ints[seed] = i
  end
  total = 0
  seed = 42
  n.times do |i|
    seed = seed * 48271 % 2147483647
    total += ints[seed]
    total += 1 if ints.key?(i)
  end

  words = {}
  distinct = 0
  n.times do
    seed = seed * 48271 % 2147483647
    w = "w" + (seed % 20000).to_s
    if words.key?(w)
      words[w] += 1
    else
      words[w] = 1
      distinct += 1
    end
  end
  1000.times do |i|
    c = words["w" + i.to_s]
    total += c * i unless c.nil?
  end
  total + distinct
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
