fn make_adder(k: i64) -> impl Fn(i64) -> i64 {
	move |x| x + k
}

fn run() -> i64 {
	let n = 10000;
	let iterations = 1500;
	let mut seed: i64 = 42;
	let mut data: Vec<i64> = Vec::new();
	for _ in 0..n {
		seed = seed * 48271 % 2147483647;
		data.push(seed % 1000);
	}
	let mut total: i64 = 0;
	for it in 0..iterations {
		let add = make_adder(it);
		let mapped: Vec<i64> = data.iter().map(|&x| add(x) * 3).collect();
		let filtered: Vec<i64> = mapped.iter().copied().filter(|&x| x % 2 == 0).collect();
		total += filtered.iter().fold(0, |acc, &x| acc + x);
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
