fn sieve(n: usize) -> i64 {
	let mut is_prime = vec![true; n + 1];
	is_prime[0] = false;
	is_prime[1] = false;
	let mut i = 2;
	while i * i <= n {
		if is_prime[i] {
			let mut j = i * i;
			while j <= n {
				is_prime[j] = false;
				j += i;
			}
		}
		i += 1;
	}
	let mut count: i64 = 0;
	for k in 0..=n {
		if is_prime[k] {
			count += 1;
		}
	}
	count
}

fn run() -> i64 {
	sieve(10000000)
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
