PI = 3.141592653589793
SOLAR_MASS = 4 * PI * PI
DAYS_PER_YEAR = 365.24
N = 5

XS = [0.0, 4.84143144246472090e+00, 8.34336671824457987e+00, 1.28943695621391310e+01, 1.53796971148509165e+01]
YS = [0.0, -1.16032004402742839e+00, 4.12479856412430479e+00, -1.51111514016986312e+01, -2.59193146099879641e+01]
ZS = [0.0, -1.03622044471123109e-01, -4.03523417114321381e-01, -2.23307578892655734e-01, 1.79258772950371181e-01]
VXS = [0.0, 1.66007664274403694e-03 * DAYS_PER_YEAR, -2.76742510726862411e-03 * DAYS_PER_YEAR, 2.96460137564761618e-03 * DAYS_PER_YEAR, 2.68067772490389322e-03 * DAYS_PER_YEAR]
VYS = [0.0, 7.69901118419740425e-03 * DAYS_PER_YEAR, 4.99852801234917238e-03 * DAYS_PER_YEAR, 2.37847173959480950e-03 * DAYS_PER_YEAR, 1.62824170038242295e-03 * DAYS_PER_YEAR]
VZS = [0.0, -6.90460016972063023e-05 * DAYS_PER_YEAR, 2.30417297573763929e-05 * DAYS_PER_YEAR, -2.96589568540237556e-05 * DAYS_PER_YEAR, -9.51592254519715870e-05 * DAYS_PER_YEAR]
MASSES = [SOLAR_MASS, 9.54791938424326609e-04 * SOLAR_MASS, 2.85885980666130812e-04 * SOLAR_MASS, 4.36624404335156298e-05 * SOLAR_MASS, 5.15138902046611451e-05 * SOLAR_MASS]
XS0, YS0, ZS0 = XS.dup, YS.dup, ZS.dup
VXS0, VYS0, VZS0 = VXS.dup, VYS.dup, VZS.dup

def offset_momentum
  px = py = pz = 0.0
  N.times do |i|
    px += VXS[i] * MASSES[i]
    py += VYS[i] * MASSES[i]
    pz += VZS[i] * MASSES[i]
  end
  VXS[0] = -px / SOLAR_MASS
  VYS[0] = -py / SOLAR_MASS
  VZS[0] = -pz / SOLAR_MASS
end

def energy
  e = 0.0
  N.times do |i|
    e += 0.5 * MASSES[i] * (VXS[i] * VXS[i] + VYS[i] * VYS[i] + VZS[i] * VZS[i])
    (i + 1...N).each do |j|
      dx = XS[i] - XS[j]
      dy = YS[i] - YS[j]
      dz = ZS[i] - ZS[j]
      e -= MASSES[i] * MASSES[j] / Math.sqrt(dx * dx + dy * dy + dz * dz)
    end
  end
  e
end

def advance(dt)
  N.times do |i|
    (i + 1...N).each do |j|
      dx = XS[i] - XS[j]
      dy = YS[i] - YS[j]
      dz = ZS[i] - ZS[j]
      d2 = dx * dx + dy * dy + dz * dz
      mag = dt / (d2 * Math.sqrt(d2))
      mi = MASSES[i] * mag
      mj = MASSES[j] * mag
      VXS[i] -= dx * mj
      VYS[i] -= dy * mj
      VZS[i] -= dz * mj
      VXS[j] += dx * mi
      VYS[j] += dy * mi
      VZS[j] += dz * mi
    end
  end
  N.times do |i|
    XS[i] += dt * VXS[i]
    YS[i] += dt * VYS[i]
    ZS[i] += dt * VZS[i]
  end
end

def run
  XS.replace(XS0)
  YS.replace(YS0)
  ZS.replace(ZS0)
  VXS.replace(VXS0)
  VYS.replace(VYS0)
  VZS.replace(VZS0)
  offset_momentum
  500000.times { advance(0.01) }
  e1 = energy
  (-e1 * 1e12).floor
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
