const N = 300;
let seed;

function nextRandom() {
	seed = seed * 48271 % 2147483647;
	return seed / 2147483647;
}

function randomMatrix() {
	const m = [];
	for (let i = 0; i < N; i++) {
		const row = [];
		for (let j = 0; j < N; j++) {
			row.push(nextRandom());
		}
		m.push(row);
	}
	return m;
}

function multiply(a, b) {
	const c = [];
	for (let i = 0; i < N; i++) {
		const row = [];
		for (let j = 0; j < N; j++) {
			let s = 0.0;
			for (let k = 0; k < N; k++) {
				s += a[i][k] * b[k][j];
			}
			row.push(s);
		}
		c.push(row);
	}
	return c;
}

function run() {
	seed = 42;
	const a = randomMatrix();
	const b = randomMatrix();
	const c = multiply(a, b);
	let sum = 0.0;
	for (let i = 0; i < N; i++) {
		for (let j = 0; j < N; j++) {
			sum += c[i][j];
		}
	}
	return Math.floor(sum * 1e6);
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
