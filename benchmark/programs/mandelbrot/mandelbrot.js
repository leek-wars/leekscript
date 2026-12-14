const W = 600;
const H = 600;
const MAX_ITER = 50;
function run() {
	let inside = 0;
	let total = 0;
	for (let y = 0; y < H; y++) {
		const ci = 2.0 * y / H - 1.0;
		for (let x = 0; x < W; x++) {
			const cr = 2.0 * x / W - 1.5;
			let zr = 0.0, zi = 0.0, tr = 0.0, ti = 0.0;
			let i = 0;
			while (i < MAX_ITER && tr + ti <= 4.0) {
				zi = 2.0 * zr * zi + ci;
				zr = tr - ti + cr;
				tr = zr * zr;
				ti = zi * zi;
				i++;
			}
			total += i;
			if (i === MAX_ITER) inside++;
		}
	}
	return inside * 100000000 + total;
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
