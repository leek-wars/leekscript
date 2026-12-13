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

fn main() {
	println!("{}", fannkuch(10));
}
