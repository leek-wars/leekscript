struct Node {
	left: Option<Box<Node>>,
	right: Option<Box<Node>>,
}

fn make(d: i32) -> Box<Node> {
	if d > 0 {
		Box::new(Node { left: Some(make(d - 1)), right: Some(make(d - 1)) })
	} else {
		Box::new(Node { left: None, right: None })
	}
}

fn check(n: &Node) -> i64 {
	match (&n.left, &n.right) {
		(Some(left), Some(right)) => 1 + check(left) + check(right),
		_ => 1,
	}
}

fn run() -> i64 {
	let min_depth = 4;
	let max_depth = 16;
	let mut total = check(&make(max_depth + 1));
	let long_lived = make(max_depth);
	let mut d = min_depth;
	while d <= max_depth {
		let iterations = 1 << (max_depth - d + min_depth);
		let mut c: i64 = 0;
		for _ in 0..iterations {
			c += check(&make(d));
		}
		total += c;
		d += 2;
	}
	total += check(&long_lived);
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
