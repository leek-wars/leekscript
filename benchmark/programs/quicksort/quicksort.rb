def quicksort(a, lo, hi)
  i = lo
  j = hi
  p = a[(lo + hi) / 2]
  while i <= j
    i += 1 while a[i] < p
    j -= 1 while a[j] > p
    if i <= j
      t = a[i]
      a[i] = a[j]
      a[j] = t
      i += 1
      j -= 1
    end
  end
  quicksort(a, lo, j) if lo < j
  quicksort(a, i, hi) if i < hi
end

def run(n = 1000000)
  a = []
  seed = 42
  n.times do
    seed = seed * 48271 % 2147483647
    a << seed
  end
  quicksort(a, 0, n - 1)
  s = 0
  n.times { |k| s = (s * 31 + a[k]) % 1000000007 }
  s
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
