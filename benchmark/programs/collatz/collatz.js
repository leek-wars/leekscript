function collatz(limit) {
	let bestStart = 0;
	let bestLength = 0;
	for (let start = 1; start < limit; start++) {
		let n = start;
		let length = 1;
		while (n !== 1) {
			if (n % 2 === 0) {
				n = n / 2;
			} else {
				n = 3 * n + 1;
			}
			length++;
		}
		if (length > bestLength) {
			bestLength = length;
			bestStart = start;
		}
	}
	return bestStart * 1000 + bestLength;
}

function run() {
	return collatz(300000);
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
