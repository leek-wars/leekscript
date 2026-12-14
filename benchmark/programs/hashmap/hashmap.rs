use std::collections::HashMap;

fn run() -> i64 {
	let n = 1500000;
	let mut seed: i64 = 42;
	let mut ints: HashMap<i64, i64> = HashMap::new();
	for i in 0..n {
		seed = seed * 48271 % 2147483647;
		ints.insert(seed, i);
	}
	let mut sum: i64 = 0;
	seed = 42;
	for i in 0..n {
		seed = seed * 48271 % 2147483647;
		sum += ints[&seed];
		if ints.contains_key(&i) {
			sum += 1;
		}
	}

	let mut words: HashMap<String, i64> = HashMap::new();
	let mut distinct: i64 = 0;
	for _ in 0..n {
		seed = seed * 48271 % 2147483647;
		let w = format!("w{}", seed % 20000);
		match words.get_mut(&w) {
			Some(c) => *c += 1,
			None => {
				words.insert(w, 1);
				distinct += 1;
			}
		}
	}
	for i in 0..1000 {
		if let Some(c) = words.get(&format!("w{}", i)) {
			sum += *c * i;
		}
	}
	sum + distinct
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
