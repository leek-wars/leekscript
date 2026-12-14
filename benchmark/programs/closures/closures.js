function makeAdder(k) {
	return x => x + k;
}

const n = 10000, iterations = 1500;
function run() {
	let seed = 42;
	const data = [];
	for (let i = 0; i < n; i++) {
		seed = seed * 48271 % 2147483647;
		data.push(seed % 1000);
	}
	let total = 0;
	for (let it = 0; it < iterations; it++) {
		const add = makeAdder(it);
		const mapped = data.map(x => add(x) * 3);
		const filtered = mapped.filter(x => x % 2 === 0);
		total += filtered.reduce((acc, x) => acc + x, 0);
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
