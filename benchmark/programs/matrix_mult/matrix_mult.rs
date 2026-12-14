type Matrix = Vec<Vec<f64>>;

const N: usize = 300;

fn next_random(seed: &mut i64) -> f64 {
	*seed = *seed * 48271 % 2147483647;
	*seed as f64 / 2147483647.0
}

fn random_matrix(seed: &mut i64) -> Matrix {
	let mut m = Vec::new();
	for _ in 0..N {
		let mut row = Vec::new();
		for _ in 0..N {
			row.push(next_random(seed));
		}
		m.push(row);
	}
	m
}

fn multiply(a: &Matrix, b: &Matrix) -> Matrix {
	let mut c = Vec::new();
	for i in 0..N {
		let mut row = Vec::new();
		for j in 0..N {
			let mut s = 0.0;
			for k in 0..N {
				s += a[i][k] * b[k][j];
			}
			row.push(s);
		}
		c.push(row);
	}
	c
}

fn run() -> i64 {
	let mut seed: i64 = 42;
	let a = random_matrix(&mut seed);
	let b = random_matrix(&mut seed);
	let c = multiply(&a, &b);
	let mut sum = 0.0;
	for i in 0..N {
		for j in 0..N {
			sum += c[i][j];
		}
	}
	(sum * 1e6).floor() as i64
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
