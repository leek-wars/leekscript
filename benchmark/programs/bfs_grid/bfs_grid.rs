const W: i64 = 60;
const H: i64 = 60;

fn bfs(grid: &[i64], dist: &mut [i64], queue: &mut [i64], start: i64) -> i64 {
	for i in 0..(W * H) as usize {
		dist[i] = -1;
	}
	let mut head = 0;
	let mut tail = 0;
	queue[tail] = start;
	tail += 1;
	dist[start as usize] = 0;
	let mut total: i64 = 0;
	while head < tail {
		let c = queue[head];
		head += 1;
		let d = dist[c as usize];
		total += d;
		let x = c % W;
		let y = c / W;
		if x > 0 {
			let n = (c - 1) as usize;
			if grid[n] == 0 && dist[n] == -1 {
				dist[n] = d + 1;
				queue[tail] = n as i64;
				tail += 1;
			}
		}
		if x < W - 1 {
			let n = (c + 1) as usize;
			if grid[n] == 0 && dist[n] == -1 {
				dist[n] = d + 1;
				queue[tail] = n as i64;
				tail += 1;
			}
		}
		if y > 0 {
			let n = (c - W) as usize;
			if grid[n] == 0 && dist[n] == -1 {
				dist[n] = d + 1;
				queue[tail] = n as i64;
				tail += 1;
			}
		}
		if y < H - 1 {
			let n = (c + W) as usize;
			if grid[n] == 0 && dist[n] == -1 {
				dist[n] = d + 1;
				queue[tail] = n as i64;
				tail += 1;
			}
		}
	}
	total
}

fn run() -> i64 {
	let mut seed: i64 = 42;
	let mut grid: Vec<i64> = Vec::new();
	let mut dist: Vec<i64> = Vec::new();
	let mut queue: Vec<i64> = Vec::new();
	for _ in 0..W * H {
		seed = seed * 48271 % 2147483647;
		grid.push(if seed % 100 < 20 { 1 } else { 0 });
		dist.push(-1);
		queue.push(0);
	}
	let mut total: i64 = 0;
	let mut s = 0;
	while s < W * H {
		if grid[s as usize] == 0 {
			total += bfs(&grid, &mut dist, &mut queue, s);
		}
		s += 2;
	}
	total
}

// Lanceur du banc : LSBENCH_RUNS appels de run() dans le même processus, chacun chronométré (temps en ns sur stderr).
// run est appelée à travers black_box : le compilateur ne peut pas réutiliser le résultat d'un appel précédent.
fn main() {
	let runs: usize = std::env::var("LSBENCH_RUNS").ok().and_then(|s| s.trim().parse().ok()).filter(|&n| n > 0).unwrap_or(1);
	let mut times: Vec<u128> = Vec::new();
	let mut first: i64 = 0;
	for k in 0..runs {
		let t0 = std::time::Instant::now();
		let r = std::hint::black_box(run as fn() -> i64)();
		times.push(t0.elapsed().as_nanos());
		if k == 0 {
			first = r;
		} else if r != first {
			eprintln!("résultat différent à l'appel {} : {} au lieu de {}", k + 1, r, first);
			std::process::exit(1);
		}
	}
	println!("{}", first);
	let list: Vec<String> = times.iter().map(|t| t.to_string()).collect();
	eprintln!("{{\"times_ns\":[{}]}}", list.join(","));
}
