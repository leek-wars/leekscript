#[derive(Clone, Copy)]
struct Vec2 {
	x: f64,
	y: f64,
}

impl Vec2 {
	fn new(x: f64, y: f64) -> Vec2 {
		Vec2 { x, y }
	}

	fn add(&self, o: &Vec2) -> Vec2 {
		Vec2::new(self.x + o.x, self.y + o.y)
	}

	fn scale(&self, k: f64) -> Vec2 {
		Vec2::new(self.x * k, self.y * k)
	}

	fn length(&self) -> f64 {
		(self.x * self.x + self.y * self.y).sqrt()
	}
}

fn run() -> i64 {
	let n = 1000;
	let steps = 3000;
	let mut seed: i64 = 42;
	let mut positions: Vec<Vec2> = Vec::new();
	let mut velocities: Vec<Vec2> = Vec::new();
	for i in 0..n {
		positions.push(Vec2::new((i % 10) as f64, (i / 10) as f64));
		seed = seed * 48271 % 2147483647;
		let vx = (seed % 2001 - 1000) as f64 / 1000.0;
		seed = seed * 48271 % 2147483647;
		let vy = (seed % 2001 - 1000) as f64 / 1000.0;
		velocities.push(Vec2::new(vx, vy));
	}
	for _ in 0..steps {
		for i in 0..n {
			positions[i] = positions[i].add(&velocities[i].scale(0.5));
			if positions[i].length() > 100.0 {
				velocities[i] = velocities[i].scale(-1.0);
			}
		}
	}
	let mut total = 0.0;
	for i in 0..n {
		total += positions[i].length();
	}
	(total * 1000.0).floor() as i64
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
