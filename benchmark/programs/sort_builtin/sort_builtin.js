const n = 2000000;
function run() {
	let seed = 42;
	const values = [];
	for (let i = 0; i < n; i++) {
		seed = seed * 48271 % 2147483647;
		values.push(seed % 1000000);
	}
	values.sort((a, b) => a - b);
	let checksum = 0;
	for (let i = 0; i < n; i++) {
		checksum += values[i] * (i % 1000);
	}
	return checksum;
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
