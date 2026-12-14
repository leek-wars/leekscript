def sieve(n)
  is_prime = Array.new(n + 1, true)
  is_prime[0] = false
  is_prime[1] = false
  i = 2
  while i * i <= n
    if is_prime[i]
      j = i * i
      while j <= n
        is_prime[j] = false
        j += i
      end
    end
    i += 1
  end
  count = 0
  (0..n).each do |k|
    count += 1 if is_prime[k]
  end
  count
end

def run
  sieve(10000000)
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
