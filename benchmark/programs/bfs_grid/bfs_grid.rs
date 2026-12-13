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

fn main() {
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
	println!("{}", total);
}
