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

fn run(n: i64) -> i64 {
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

fn main() {
	println!("{}", run(1000000));
}
