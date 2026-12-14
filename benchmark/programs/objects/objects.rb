class Vec2
  attr_reader :x, :y

  def initialize(x, y)
    @x = x
    @y = y
  end

  def add(o)
    Vec2.new(@x + o.x, @y + o.y)
  end

  def scale(k)
    Vec2.new(@x * k, @y * k)
  end

  def length
    Math.sqrt(@x * @x + @y * @y)
  end
end

def run
  n, steps = 1000, 3000
  seed = 42
  positions, velocities = [], []
  n.times do |i|
    positions << Vec2.new(i % 10, i / 10)
    seed = seed * 48271 % 2147483647
    vx = (seed % 2001 - 1000) / 1000.0
    seed = seed * 48271 % 2147483647
    vy = (seed % 2001 - 1000) / 1000.0
    velocities << Vec2.new(vx, vy)
  end
  steps.times do
    n.times do |i|
      positions[i] = positions[i].add(velocities[i].scale(0.5))
      velocities[i] = velocities[i].scale(-1) if positions[i].length > 100
    end
  end
  total = 0.0
  n.times { |i| total += positions[i].length }
  (total * 1000).floor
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
