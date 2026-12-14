function make(d) {
	if (d === 0) return [null, null];
	return [make(d - 1), make(d - 1)];
}

function check(n) {
	if (n[0] === null) return 1;
	return 1 + check(n[0]) + check(n[1]);
}

const minDepth = 4, maxDepth = 16;
function run() {
	let total = check(make(maxDepth + 1));
	const longLived = make(maxDepth);
	for (let d = minDepth; d <= maxDepth; d += 2) {
		const iterations = 1 << (maxDepth - d + minDepth);
		let c = 0;
		for (let i = 0; i < iterations; i++) {
			c += check(make(d));
		}
		total += c;
	}
	total += check(longLived);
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
