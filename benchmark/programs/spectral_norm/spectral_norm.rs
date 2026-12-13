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

fn main() {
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
	println!("{}", ((vbv / vv).sqrt() * 1e12).floor() as i64);
}
