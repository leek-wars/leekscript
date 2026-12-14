fn run() -> i64 {
	const W: i32 = 600;
	const H: i32 = 600;
	const MAX_ITER: i32 = 50;
	let mut inside: i64 = 0;
	let mut total: i64 = 0;
	for y in 0..H {
		let ci = 2.0 * y as f64 / H as f64 - 1.0;
		for x in 0..W {
			let cr = 2.0 * x as f64 / W as f64 - 1.5;
			let (mut zr, mut zi, mut tr, mut ti) = (0.0, 0.0, 0.0, 0.0);
			let mut i = 0;
			while i < MAX_ITER && tr + ti <= 4.0 {
				zi = 2.0 * zr * zi + ci;
				zr = tr - ti + cr;
				tr = zr * zr;
				ti = zi * zi;
				i += 1;
			}
			total += i as i64;
			if i == MAX_ITER {
				inside += 1;
			}
		}
	}
	inside * 100000000 + total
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
