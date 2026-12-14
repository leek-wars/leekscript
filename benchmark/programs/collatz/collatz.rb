def collatz(limit)
  best_start = 0
  best_length = 0
  (1...limit).each do |start|
    n = start
    length = 1
    while n != 1
      if n % 2 == 0
        n = n / 2
      else
        n = 3 * n + 1
      end
      length += 1
    end
    if length > best_length
      best_length = length
      best_start = start
    end
  end
  best_start * 1000 + best_length
end

def run
  collatz(300000)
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
