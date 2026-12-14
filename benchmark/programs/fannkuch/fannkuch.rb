def fannkuch(n)
  perm = Array.new(n, 0)
  perm1 = (0...n).to_a
  count = Array.new(n, 0)
  max_flips = 0
  perm_count = 0
  checksum = 0
  r = n
  while true
    while r != 1
      count[r - 1] = r
      r -= 1
    end
    n.times { |i| perm[i] = perm1[i] }
    flips = 0
    k = perm[0]
    while k != 0
      i = 0
      j = k
      while i < j
        t = perm[i]
        perm[i] = perm[j]
        perm[j] = t
        i += 1
        j -= 1
      end
      flips += 1
      k = perm[0]
    end
    max_flips = flips if flips > max_flips
    if perm_count % 2 == 0
      checksum += flips
    else
      checksum -= flips
    end
    # permutation suivante
    while true
      return checksum * 1000 + max_flips if r == n
      perm0 = perm1[0]
      r.times { |i| perm1[i] = perm1[i + 1] }
      perm1[r] = perm0
      count[r] -= 1
      break if count[r] > 0
      r += 1
    end
    perm_count += 1
  end
end

def run
  fannkuch(10)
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
