ROUNDS = 15000
def run
  seed = 42
  total = 0
  ROUNDS.times do
    parts = []
    200.times do
      seed = seed * 48271 % 2147483647
      parts << "w" + (seed % 1000).to_s
    end
    s = parts.join(",")
    total += s.length
    s2 = s.gsub("w1", "X")
    total += s2.length
    pieces = s2.split(",", -1)
    total += pieces.length
    total += s2.index("X5") || -1
    acc = ""
    pieces.each do |p|
      acc += p if p.length > 2
    end
    total += acc.length
    nines = 0
    length = acc.length
    length.times do |j|
      nines += 1 if acc[j] == "9"
    end
    total += nines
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
