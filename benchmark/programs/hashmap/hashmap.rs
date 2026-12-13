use std::collections::HashMap;

fn main() {
	let n = 1500000;
	let mut seed: i64 = 42;
	let mut ints: HashMap<i64, i64> = HashMap::new();
	for i in 0..n {
		seed = seed * 48271 % 2147483647;
		ints.insert(seed, i);
	}
	let mut sum: i64 = 0;
	seed = 42;
	for i in 0..n {
		seed = seed * 48271 % 2147483647;
		sum += ints[&seed];
		if ints.contains_key(&i) {
			sum += 1;
		}
	}

	let mut words: HashMap<String, i64> = HashMap::new();
	let mut distinct: i64 = 0;
	for _ in 0..n {
		seed = seed * 48271 % 2147483647;
		let w = format!("w{}", seed % 20000);
		match words.get_mut(&w) {
			Some(c) => *c += 1,
			None => {
				words.insert(w, 1);
				distinct += 1;
			}
		}
	}
	for i in 0..1000 {
		if let Some(c) = words.get(&format!("w{}", i)) {
			sum += *c * i;
		}
	}
	println!("{}", sum + distinct);
}
