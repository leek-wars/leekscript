fn make_adder(k: i64) -> impl Fn(i64) -> i64 {
	move |x| x + k
}

fn main() {
	let n = 10000;
	let iterations = 1500;
	let mut seed: i64 = 42;
	let mut data: Vec<i64> = Vec::new();
	for _ in 0..n {
		seed = seed * 48271 % 2147483647;
		data.push(seed % 1000);
	}
	let mut total: i64 = 0;
	for it in 0..iterations {
		let add = make_adder(it);
		let mapped: Vec<i64> = data.iter().map(|&x| add(x) * 3).collect();
		let filtered: Vec<i64> = mapped.iter().copied().filter(|&x| x % 2 == 0).collect();
		total += filtered.iter().fold(0, |acc, &x| acc + x);
	}
	println!("{}", total);
}
