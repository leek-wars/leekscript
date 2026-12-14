const W = 50;
const H = 50;
const PAIRS = 8000;
const INF = 1000000000;

function heapPush(heap, size, key) {
	let i = size;
	heap[i] = key;
	while (i > 0) {
		const parent = (i - 1) >> 1;
		if (heap[parent] <= heap[i]) break;
		const tmp = heap[parent];
		heap[parent] = heap[i];
		heap[i] = tmp;
		i = parent;
	}
	return size + 1;
}

// Retire la racine : le dernier élément remonte à sa place et redescend. Rend la nouvelle taille.
function heapPop(heap, size) {
	size--;
	heap[0] = heap[size];
	let i = 0;
	while (true) {
		const left = 2 * i + 1;
		const right = left + 1;
		let smallest = i;
		if (left < size && heap[left] < heap[smallest]) smallest = left;
		if (right < size && heap[right] < heap[smallest]) smallest = right;
		if (smallest === i) break;
		const tmp = heap[smallest];
		heap[smallest] = heap[i];
		heap[i] = tmp;
		i = smallest;
	}
	return size;
}

function heuristic(c, goal) {
	return Math.abs(c % W - goal % W) + Math.abs(Math.floor(c / W) - Math.floor(goal / W));
}

function astar(grid, g, closed, heap, start, goal) {
	for (let i = 0; i < W * H; i++) {
		g[i] = INF;
		closed[i] = 0;
	}
	let size = 0;
	g[start] = 0;
	size = heapPush(heap, size, heuristic(start, goal) * 4096 + start);
	while (size > 0) {
		const key = heap[0];
		size = heapPop(heap, size);
		const c = key % 4096;
		if (c === goal) return g[c];
		if (closed[c] === 1) continue;
		closed[c] = 1;
		const x = c % W;
		const y = Math.floor(c / W);
		const ng = g[c] + 1;
		if (x > 0) {
			const n = c - 1;
			if (grid[n] === 0 && closed[n] === 0 && ng < g[n]) {
				g[n] = ng;
				size = heapPush(heap, size, (ng + heuristic(n, goal)) * 4096 + n);
			}
		}
		if (x < W - 1) {
			const n = c + 1;
			if (grid[n] === 0 && closed[n] === 0 && ng < g[n]) {
				g[n] = ng;
				size = heapPush(heap, size, (ng + heuristic(n, goal)) * 4096 + n);
			}
		}
		if (y > 0) {
			const n = c - W;
			if (grid[n] === 0 && closed[n] === 0 && ng < g[n]) {
				g[n] = ng;
				size = heapPush(heap, size, (ng + heuristic(n, goal)) * 4096 + n);
			}
		}
		if (y < H - 1) {
			const n = c + W;
			if (grid[n] === 0 && closed[n] === 0 && ng < g[n]) {
				g[n] = ng;
				size = heapPush(heap, size, (ng + heuristic(n, goal)) * 4096 + n);
			}
		}
	}
	return -1;
}

function run() {
	let seed = 42;
	const grid = [];
	const g = [];
	const closed = [];
	const heap = [];
	for (let i = 0; i < W * H; i++) {
		seed = seed * 48271 % 2147483647;
		grid.push(seed % 100 < 20 ? 1 : 0);
		g.push(INF);
		closed.push(0);
	}
	for (let i = 0; i < 4 * W * H; i++) {
		heap.push(0);
	}
	let total = 0;
	for (let p = 0; p < PAIRS; p++) {
		seed = seed * 48271 % 2147483647;
		const start = seed % (W * H);
		seed = seed * 48271 % 2147483647;
		const goal = seed % (W * H);
		if (grid[start] === 0 && grid[goal] === 0) {
			total += astar(grid, g, closed, heap, start, goal);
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
