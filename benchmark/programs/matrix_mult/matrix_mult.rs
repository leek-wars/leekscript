type Matrix = Vec<Vec<f64>>;

const N: usize = 300;

fn next_random(seed: &mut i64) -> f64 {
	*seed = *seed * 48271 % 2147483647;
	*seed as f64 / 2147483647.0
}

fn random_matrix(seed: &mut i64) -> Matrix {
	let mut m = Vec::new();
	for _ in 0..N {
		let mut row = Vec::new();
		for _ in 0..N {
			row.push(next_random(seed));
		}
		m.push(row);
	}
	m
}

fn multiply(a: &Matrix, b: &Matrix) -> Matrix {
	let mut c = Vec::new();
	for i in 0..N {
		let mut row = Vec::new();
		for j in 0..N {
			let mut s = 0.0;
			for k in 0..N {
				s += a[i][k] * b[k][j];
			}
			row.push(s);
		}
		c.push(row);
	}
	c
}

fn main() {
	let mut seed: i64 = 42;
	let a = random_matrix(&mut seed);
	let b = random_matrix(&mut seed);
	let c = multiply(&a, &b);
	let mut sum = 0.0;
	for i in 0..N {
		for j in 0..N {
			sum += c[i][j];
		}
	}
	println!("{}", (sum * 1e6).floor() as i64);
}
