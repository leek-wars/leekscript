fn main() {
	const W: i32 = 600;
	const H: i32 = 600;
	const MAX_ITER: i32 = 50;
	let mut inside: i64 = 0;
	let mut total: i64 = 0;
	for y in 0..H {
		let ci = 2.0 * y as f64 / H as f64 - 1.0;
		for x in 0..W {
			let cr = 2.0 * x as f64 / W as f64 - 1.5;
			let (mut zr, mut zi, mut tr, mut ti) = (0.0, 0.0, 0.0, 0.0);
			let mut i = 0;
			while i < MAX_ITER && tr + ti <= 4.0 {
				zi = 2.0 * zr * zi + ci;
				zr = tr - ti + cr;
				tr = zr * zr;
				ti = zi * zi;
				i += 1;
			}
			total += i as i64;
			if i == MAX_ITER {
				inside += 1;
			}
		}
	}
	println!("{}", inside * 100000000 + total);
}
