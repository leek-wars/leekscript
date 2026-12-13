fn main() {
	let n: i64 = 2000000;
	let mut seed: i64 = 42;
	let mut values: Vec<i64> = Vec::new();
	for _ in 0..n {
		seed = seed * 48271 % 2147483647;
		values.push(seed % 1000000);
	}
	values.sort_unstable();
	let mut checksum: i64 = 0;
	for i in 0..n {
		checksum += values[i as usize] * (i % 1000);
	}
	println!("{}", checksum);
}
