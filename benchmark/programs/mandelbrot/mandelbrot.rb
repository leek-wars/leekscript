W = 600
H = 600
MAX_ITER = 50
def run
  inside = 0
  total = 0
  H.times do |y|
    ci = 2.0 * y / H - 1.0
    W.times do |x|
      cr = 2.0 * x / W - 1.5
      zr = zi = tr = ti = 0.0
      i = 0
      while i < MAX_ITER && tr + ti <= 4.0
        zi = 2.0 * zr * zi + ci
        zr = tr - ti + cr
        tr = zr * zr
        ti = zi * zi
        i += 1
      end
      total += i
      inside += 1 if i == MAX_ITER
    end
  end
  inside * 100000000 + total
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
