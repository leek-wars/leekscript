fn run() -> i64 {
	const ROUNDS: i64 = 15000;
	let mut seed: i64 = 42;
	let mut total: i64 = 0;
	for _ in 0..ROUNDS {
		let mut parts: Vec<String> = Vec::new();
		for _ in 0..200 {
			seed = seed * 48271 % 2147483647;
			parts.push(format!("w{}", seed % 1000));
		}
		let s = parts.join(",");
		total += s.len() as i64;
		let s2 = s.replace("w1", "X");
		total += s2.len() as i64;
		let pieces: Vec<String> = s2.split(',').map(String::from).collect();
		total += pieces.len() as i64;
		total += match s2.find("X5") {
			Some(k) => k as i64,
			None => -1,
		};
		let mut acc = String::new();
		for p in &pieces {
			if p.len() > 2 {
				acc += p;
			}
		}
		total += acc.len() as i64;
		let mut nines: i64 = 0;
		let bytes = acc.as_bytes();
		for j in 0..bytes.len() {
			if bytes[j] == b'9' {
				nines += 1;
			}
		}
		total += nines;
	}
	total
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
