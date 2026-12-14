fn fannkuch(n: usize) -> i64 {
	let mut perm = vec![0usize; n];
	let mut perm1: Vec<usize> = (0..n).collect();
	let mut count = vec![0usize; n];
	let mut max_flips: i64 = 0;
	let mut perm_count: i64 = 0;
	let mut checksum: i64 = 0;
	let mut r = n;
	loop {
		while r != 1 {
			count[r - 1] = r;
			r -= 1;
		}
		for i in 0..n {
			perm[i] = perm1[i];
		}
		let mut flips: i64 = 0;
		let mut k = perm[0];
		while k != 0 {
			let mut i = 0;
			let mut j = k;
			while i < j {
				perm.swap(i, j);
				i += 1;
				j -= 1;
			}
			flips += 1;
			k = perm[0];
		}
		if flips > max_flips {
			max_flips = flips;
		}
		if perm_count % 2 == 0 {
			checksum += flips;
		} else {
			checksum -= flips;
		}
		// permutation suivante
		loop {
			if r == n {
				return checksum * 1000 + max_flips;
			}
			let perm0 = perm1[0];
			for i in 0..r {
				perm1[i] = perm1[i + 1];
			}
			perm1[r] = perm0;
			count[r] -= 1;
			if count[r] > 0 {
				break;
			}
			r += 1;
		}
		perm_count += 1;
	}
}

fn run() -> i64 {
	fannkuch(10)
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
