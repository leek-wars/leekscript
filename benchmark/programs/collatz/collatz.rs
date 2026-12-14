fn collatz(limit: i64) -> i64 {
	let mut best_start = 0;
	let mut best_length = 0;
	for start in 1..limit {
		let mut n = start;
		let mut length: i64 = 1;
		while n != 1 {
			if n % 2 == 0 {
				n = n / 2;
			} else {
				n = 3 * n + 1;
			}
			length += 1;
		}
		if length > best_length {
			best_length = length;
			best_start = start;
		}
	}
	best_start * 1000 + best_length
}

fn run() -> i64 {
	collatz(300000)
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
