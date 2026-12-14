N = 500

def a(i, j)
  1.0 / ((i + j) * (i + j + 1) / 2 + i + 1)
end

# A * v
def mult_av(v)
  out = []
  N.times do |i|
    s = 0.0
    N.times { |j| s += a(i, j) * v[j] }
    out << s
  end
  out
end

# transposée(A) * v
def mult_atv(v)
  out = []
  N.times do |i|
    s = 0.0
    N.times { |j| s += a(j, i) * v[j] }
    out << s
  end
  out
end

def mult_atav(v)
  mult_atv(mult_av(v))
end

def run
  u = []
  N.times { u << 1.0 }
  v = []
  10.times do
    v = mult_atav(u)
    u = mult_atav(v)
  end
  vbv = vv = 0.0
  N.times do |i|
    vbv += u[i] * v[i]
    vv += v[i] * v[i]
  end
  (Math.sqrt(vbv / vv) * 1e12).floor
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
