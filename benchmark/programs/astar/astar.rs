const W: i64 = 50;
const H: i64 = 50;
const PAIRS: i64 = 8000;
const INF: i64 = 1000000000;

fn heap_push(heap: &mut [i64], size: usize, key: i64) -> usize {
	let mut i = size;
	heap[i] = key;
	while i > 0 {
		let parent = (i - 1) / 2;
		if heap[parent] <= heap[i] {
			break;
		}
		heap.swap(parent, i);
		i = parent;
	}
	size + 1
}

// Retire la racine : le dernier élément remonte à sa place et redescend. Rend la nouvelle taille.
fn heap_pop(heap: &mut [i64], size: usize) -> usize {
	let size = size - 1;
	heap[0] = heap[size];
	let mut i = 0;
	loop {
		let left = 2 * i + 1;
		let right = left + 1;
		let mut smallest = i;
		if left < size && heap[left] < heap[smallest] {
			smallest = left;
		}
		if right < size && heap[right] < heap[smallest] {
			smallest = right;
		}
		if smallest == i {
			break;
		}
		heap.swap(smallest, i);
		i = smallest;
	}
	size
}

fn heuristic(c: i64, goal: i64) -> i64 {
	(c % W - goal % W).abs() + (c / W - goal / W).abs()
}

fn astar(grid: &[i64], g: &mut [i64], closed: &mut [i64], heap: &mut [i64], start: i64, goal: i64) -> i64 {
	for i in 0..(W * H) as usize {
		g[i] = INF;
		closed[i] = 0;
	}
	g[start as usize] = 0;
	let mut size = heap_push(heap, 0, heuristic(start, goal) * 4096 + start);
	while size > 0 {
		let key = heap[0];
		size = heap_pop(heap, size);
		let c = key % 4096;
		let cu = c as usize;
		if c == goal {
			return g[cu];
		}
		if closed[cu] == 1 {
			continue;
		}
		closed[cu] = 1;
		let x = c % W;
		let y = c / W;
		let ng = g[cu] + 1;
		if x > 0 {
			let n = c - 1;
			let nu = n as usize;
			if grid[nu] == 0 && closed[nu] == 0 && ng < g[nu] {
				g[nu] = ng;
				size = heap_push(heap, size, (ng + heuristic(n, goal)) * 4096 + n);
			}
		}
		if x < W - 1 {
			let n = c + 1;
			let nu = n as usize;
			if grid[nu] == 0 && closed[nu] == 0 && ng < g[nu] {
				g[nu] = ng;
				size = heap_push(heap, size, (ng + heuristic(n, goal)) * 4096 + n);
			}
		}
		if y > 0 {
			let n = c - W;
			let nu = n as usize;
			if grid[nu] == 0 && closed[nu] == 0 && ng < g[nu] {
				g[nu] = ng;
				size = heap_push(heap, size, (ng + heuristic(n, goal)) * 4096 + n);
			}
		}
		if y < H - 1 {
			let n = c + W;
			let nu = n as usize;
			if grid[nu] == 0 && closed[nu] == 0 && ng < g[nu] {
				g[nu] = ng;
				size = heap_push(heap, size, (ng + heuristic(n, goal)) * 4096 + n);
			}
		}
	}
	-1
}

fn run() -> i64 {
	let mut seed: i64 = 42;
	let mut grid: Vec<i64> = Vec::new();
	let mut g: Vec<i64> = Vec::new();
	let mut closed: Vec<i64> = Vec::new();
	let mut heap: Vec<i64> = Vec::new();
	for _ in 0..W * H {
		seed = seed * 48271 % 2147483647;
		grid.push(if seed % 100 < 20 { 1 } else { 0 });
		g.push(INF);
		closed.push(0);
	}
	for _ in 0..4 * W * H {
		heap.push(0);
	}
	let mut total: i64 = 0;
	for _ in 0..PAIRS {
		seed = seed * 48271 % 2147483647;
		let start = seed % (W * H);
		seed = seed * 48271 % 2147483647;
		let goal = seed % (W * H);
		if grid[start as usize] == 0 && grid[goal as usize] == 0 {
			total += astar(&grid, &mut g, &mut closed, &mut heap, start, goal);
		}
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
