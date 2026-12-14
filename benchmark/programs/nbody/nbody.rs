const PI: f64 = 3.141592653589793;
const SOLAR_MASS: f64 = 4.0 * PI * PI;
const DAYS_PER_YEAR: f64 = 365.24;
const N: usize = 5;

struct Bodies {
	xs: [f64; N],
	ys: [f64; N],
	zs: [f64; N],
	vxs: [f64; N],
	vys: [f64; N],
	vzs: [f64; N],
	masses: [f64; N],
}

impl Bodies {
	fn new() -> Bodies {
		Bodies {
			xs: [0.0, 4.84143144246472090e+00, 8.34336671824457987e+00, 1.28943695621391310e+01, 1.53796971148509165e+01],
			ys: [0.0, -1.16032004402742839e+00, 4.12479856412430479e+00, -1.51111514016986312e+01, -2.59193146099879641e+01],
			zs: [0.0, -1.03622044471123109e-01, -4.03523417114321381e-01, -2.23307578892655734e-01, 1.79258772950371181e-01],
			vxs: [0.0, 1.66007664274403694e-03 * DAYS_PER_YEAR, -2.76742510726862411e-03 * DAYS_PER_YEAR, 2.96460137564761618e-03 * DAYS_PER_YEAR, 2.68067772490389322e-03 * DAYS_PER_YEAR],
			vys: [0.0, 7.69901118419740425e-03 * DAYS_PER_YEAR, 4.99852801234917238e-03 * DAYS_PER_YEAR, 2.37847173959480950e-03 * DAYS_PER_YEAR, 1.62824170038242295e-03 * DAYS_PER_YEAR],
			vzs: [0.0, -6.90460016972063023e-05 * DAYS_PER_YEAR, 2.30417297573763929e-05 * DAYS_PER_YEAR, -2.96589568540237556e-05 * DAYS_PER_YEAR, -9.51592254519715870e-05 * DAYS_PER_YEAR],
			masses: [SOLAR_MASS, 9.54791938424326609e-04 * SOLAR_MASS, 2.85885980666130812e-04 * SOLAR_MASS, 4.36624404335156298e-05 * SOLAR_MASS, 5.15138902046611451e-05 * SOLAR_MASS],
		}
	}

	fn offset_momentum(&mut self) {
		let (mut px, mut py, mut pz) = (0.0, 0.0, 0.0);
		for i in 0..N {
			px += self.vxs[i] * self.masses[i];
			py += self.vys[i] * self.masses[i];
			pz += self.vzs[i] * self.masses[i];
		}
		self.vxs[0] = -px / SOLAR_MASS;
		self.vys[0] = -py / SOLAR_MASS;
		self.vzs[0] = -pz / SOLAR_MASS;
	}

	fn energy(&self) -> f64 {
		let mut e = 0.0;
		for i in 0..N {
			e += 0.5 * self.masses[i] * (self.vxs[i] * self.vxs[i] + self.vys[i] * self.vys[i] + self.vzs[i] * self.vzs[i]);
			for j in i + 1..N {
				let dx = self.xs[i] - self.xs[j];
				let dy = self.ys[i] - self.ys[j];
				let dz = self.zs[i] - self.zs[j];
				e -= self.masses[i] * self.masses[j] / (dx * dx + dy * dy + dz * dz).sqrt();
			}
		}
		e
	}

	fn advance(&mut self, dt: f64) {
		for i in 0..N {
			for j in i + 1..N {
				let dx = self.xs[i] - self.xs[j];
				let dy = self.ys[i] - self.ys[j];
				let dz = self.zs[i] - self.zs[j];
				let d2 = dx * dx + dy * dy + dz * dz;
				let mag = dt / (d2 * d2.sqrt());
				let mi = self.masses[i] * mag;
				let mj = self.masses[j] * mag;
				self.vxs[i] -= dx * mj;
				self.vys[i] -= dy * mj;
				self.vzs[i] -= dz * mj;
				self.vxs[j] += dx * mi;
				self.vys[j] += dy * mi;
				self.vzs[j] += dz * mi;
			}
		}
		for i in 0..N {
			self.xs[i] += dt * self.vxs[i];
			self.ys[i] += dt * self.vys[i];
			self.zs[i] += dt * self.vzs[i];
		}
	}
}

fn run() -> i64 {
	let mut bodies = Bodies::new();
	bodies.offset_momentum();
	for _ in 0..500000 {
		bodies.advance(0.01);
	}
	let e1 = bodies.energy();
	(-e1 * 1e12).floor() as i64
}

// Lanceur du banc : LSBENCH_RUNS appels de run() dans le même processus, chacun chronométré (temps en ns sur stderr).
// run est appelée à travers black_box : le compilateur ne peut pas réutiliser le résultat d'un appel précédent.
fn main() {
	let runs: usize = std::env::var("LSBENCH_RUNS").ok().and_then(|s| s.trim().parse().ok()).filter(|&n| n > 0).unwrap_or(1);
	let mut times: Vec<u128> = Vec::new();
	let mut first: i64 = 0;
	for k in 0..runs {
		let t0 = std::time::Instant::now();
		let r = std::hint::black_box(run as fn() -> i64)();
		times.push(t0.elapsed().as_nanos());
		if k == 0 {
			first = r;
		} else if r != first {
			eprintln!("résultat différent à l'appel {} : {} au lieu de {}", k + 1, r, first);
			std::process::exit(1);
		}
	}
	println!("{}", first);
	let list: Vec<String> = times.iter().map(|t| t.to_string()).collect();
	eprintln!("{{\"times_ns\":[{}]}}", list.join(","));
}
