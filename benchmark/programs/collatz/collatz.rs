fn collatz(limit: i64) -> i64 {
	let mut best_start = 0;
	let mut best_length = 0;
	for start in 1..limit {
		let mut n = start;
		let mut length: i64 = 1;
		while n != 1 {
			if n % 2 == 0 {
				n = n / 2;
			} else {
				n = 3 * n + 1;
			}
			length += 1;
		}
		if length > best_length {
			best_length = length;
			best_start = start;
		}
	}
	best_start * 1000 + best_length
}

fn main() {
	println!("{}", collatz(300000));
}
