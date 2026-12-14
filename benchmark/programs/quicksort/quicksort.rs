fn quicksort(a: &mut [i64], lo: i64, hi: i64) {
	let mut i = lo;
	let mut j = hi;
	let p = a[((lo + hi) / 2) as usize];
	while i <= j {
		while a[i as usize] < p {
			i += 1;
		}
		while a[j as usize] > p {
			j -= 1;
		}
		if i <= j {
			let t = a[i as usize];
			a[i as usize] = a[j as usize];
			a[j as usize] = t;
			i += 1;
			j -= 1;
		}
	}
	if lo < j {
		quicksort(a, lo, j);
	}
	if i < hi {
		quicksort(a, i, hi);
	}
}

fn sort_checksum(n: i64) -> i64 {
	let mut a: Vec<i64> = Vec::new();
	let mut seed: i64 = 42;
	for _ in 0..n {
		seed = seed * 48271 % 2147483647;
		a.push(seed);
	}
	quicksort(&mut a, 0, n - 1);
	let mut s: i64 = 0;
	for k in 0..n as usize {
		s = (s * 31 + a[k]) % 1000000007;
	}
	s
}

fn run() -> i64 {
	sort_checksum(1000000)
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
