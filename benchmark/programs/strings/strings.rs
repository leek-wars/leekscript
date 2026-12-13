fn main() {
	const ROUNDS: i64 = 15000;
	let mut seed: i64 = 42;
	let mut total: i64 = 0;
	for _ in 0..ROUNDS {
		let mut parts: Vec<String> = Vec::new();
		for _ in 0..200 {
			seed = seed * 48271 % 2147483647;
			parts.push(format!("w{}", seed % 1000));
		}
		let s = parts.join(",");
		total += s.len() as i64;
		let s2 = s.replace("w1", "X");
		total += s2.len() as i64;
		let pieces: Vec<String> = s2.split(',').map(String::from).collect();
		total += pieces.len() as i64;
		total += match s2.find("X5") {
			Some(k) => k as i64,
			None => -1,
		};
		let mut acc = String::new();
		for p in &pieces {
			if p.len() > 2 {
				acc += p;
			}
		}
		total += acc.len() as i64;
		let mut nines: i64 = 0;
		let bytes = acc.as_bytes();
		for j in 0..bytes.len() {
			if bytes[j] == b'9' {
				nines += 1;
			}
		}
		total += nines;
	}
	println!("{}", total);
}
