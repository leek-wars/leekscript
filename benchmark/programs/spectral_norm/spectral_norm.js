const N = 500;

function a(i, j) {
	return 1.0 / (Math.floor((i + j) * (i + j + 1) / 2) + i + 1);
}

// A * v
function multAv(v) {
	const out = [];
	for (let i = 0; i < N; i++) {
		let s = 0.0;
		for (let j = 0; j < N; j++) {
			s += a(i, j) * v[j];
		}
		out.push(s);
	}
	return out;
}

// transposée(A) * v
function multAtv(v) {
	const out = [];
	for (let i = 0; i < N; i++) {
		let s = 0.0;
		for (let j = 0; j < N; j++) {
			s += a(j, i) * v[j];
		}
		out.push(s);
	}
	return out;
}

function multAtAv(v) {
	return multAtv(multAv(v));
}

function run() {
	let u = [];
	for (let i = 0; i < N; i++) {
		u.push(1.0);
	}
	let v = [];
	for (let k = 0; k < 10; k++) {
		v = multAtAv(u);
		u = multAtAv(v);
	}
	let vBv = 0.0, vv = 0.0;
	for (let i = 0; i < N; i++) {
		vBv += u[i] * v[i];
		vv += v[i] * v[i];
	}
	return Math.floor(Math.sqrt(vBv / vv) * 1e12);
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
