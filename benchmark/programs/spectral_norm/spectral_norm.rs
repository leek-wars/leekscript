const N: usize = 500;

fn a(i: i64, j: i64) -> f64 {
	1.0 / ((i + j) * (i + j + 1) / 2 + i + 1) as f64
}

// A * v
fn mult_av(v: &[f64]) -> Vec<f64> {
	let mut out = Vec::new();
	for i in 0..N {
		let mut s = 0.0;
		for j in 0..N {
			s += a(i as i64, j as i64) * v[j];
		}
		out.push(s);
	}
	out
}

// transposée(A) * v
fn mult_atv(v: &[f64]) -> Vec<f64> {
	let mut out = Vec::new();
	for i in 0..N {
		let mut s = 0.0;
		for j in 0..N {
			s += a(j as i64, i as i64) * v[j];
		}
		out.push(s);
	}
	out
}

fn mult_atav(v: &[f64]) -> Vec<f64> {
	mult_atv(&mult_av(v))
}

fn run() -> i64 {
	let mut u = vec![1.0; N];
	let mut v = Vec::new();
	for _ in 0..10 {
		v = mult_atav(&u);
		u = mult_atav(&v);
	}
	let (mut vbv, mut vv) = (0.0, 0.0);
	for i in 0..N {
		vbv += u[i] * v[i];
		vv += v[i] * v[i];
	}
	((vbv / vv).sqrt() * 1e12).floor() as i64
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
