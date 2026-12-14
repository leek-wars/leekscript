const W = 60;
const H = 60;

function bfs(grid, dist, queue, start) {
	for (let i = 0; i < W * H; i++) {
		dist[i] = -1;
	}
	let head = 0;
	let tail = 0;
	queue[tail] = start;
	tail++;
	dist[start] = 0;
	let total = 0;
	while (head < tail) {
		const c = queue[head];
		head++;
		const d = dist[c];
		total += d;
		const x = c % W;
		const y = Math.floor(c / W);
		if (x > 0) {
			const n = c - 1;
			if (grid[n] === 0 && dist[n] === -1) {
				dist[n] = d + 1;
				queue[tail] = n;
				tail++;
			}
		}
		if (x < W - 1) {
			const n = c + 1;
			if (grid[n] === 0 && dist[n] === -1) {
				dist[n] = d + 1;
				queue[tail] = n;
				tail++;
			}
		}
		if (y > 0) {
			const n = c - W;
			if (grid[n] === 0 && dist[n] === -1) {
				dist[n] = d + 1;
				queue[tail] = n;
				tail++;
			}
		}
		if (y < H - 1) {
			const n = c + W;
			if (grid[n] === 0 && dist[n] === -1) {
				dist[n] = d + 1;
				queue[tail] = n;
				tail++;
			}
		}
	}
	return total;
}

function run() {
	let seed = 42;
	const grid = [];
	const dist = [];
	const queue = [];
	for (let i = 0; i < W * H; i++) {
		seed = seed * 48271 % 2147483647;
		grid.push(seed % 100 < 20 ? 1 : 0);
		dist.push(-1);
		queue.push(0);
	}
	let total = 0;
	for (let s = 0; s < W * H; s += 2) {
		if (grid[s] === 0) {
			total += bfs(grid, dist, queue, s);
		}
	}
	return total;
}

// Lanceur du banc : LSBENCH_RUNS appels de run() dans le même processus, chacun chronométré (temps en ns sur stderr)
const runs = Number(process.env.LSBENCH_RUNS) || 1;
const times = [];
let result;
for (let k = 0; k < runs; k++) {
	const t = process.hrtime.bigint();
	const r = run();
	times.push(Number(process.hrtime.bigint() - t));
	if (k === 0) {
		result = r;
	} else if (r !== result) {
		console.error("run() a rendu " + r + " au lieu de " + result);
		process.exit(1);
	}
}
console.log(result);
console.error(JSON.stringify({ times_ns: times }));
