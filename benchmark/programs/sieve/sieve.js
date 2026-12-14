function sieve(n) {
	const isPrime = new Array(n + 1).fill(true);
	isPrime[0] = false;
	isPrime[1] = false;
	for (let i = 2; i * i <= n; i++) {
		if (isPrime[i]) {
			for (let j = i * i; j <= n; j += i) {
				isPrime[j] = false;
			}
		}
	}
	let count = 0;
	for (let k = 0; k <= n; k++) {
		if (isPrime[k]) count++;
	}
	return count;
}

function run() {
	return sieve(10000000);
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
