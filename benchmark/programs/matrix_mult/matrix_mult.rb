N = 300

def next_random
  $seed = $seed * 48271 % 2147483647
  $seed / 2147483647.0
end

def random_matrix
  m = []
  N.times do
    row = []
    N.times { row << next_random }
    m << row
  end
  m
end

def multiply(a, b)
  c = []
  N.times do |i|
    row = []
    N.times do |j|
      s = 0.0
      N.times { |k| s += a[i][k] * b[k][j] }
      row << s
    end
    c << row
  end
  c
end

def run
  $seed = 42
  a = random_matrix
  b = random_matrix
  c = multiply(a, b)
  total = 0.0
  N.times do |i|
    N.times { |j| total += c[i][j] }
  end
  (total * 1e6).floor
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
