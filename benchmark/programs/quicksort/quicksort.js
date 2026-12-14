function quicksort(a, lo, hi) {
	let i = lo;
	let j = hi;
	const p = a[Math.floor((lo + hi) / 2)];
	while (i <= j) {
		while (a[i] < p) i++;
		while (a[j] > p) j--;
		if (i <= j) {
			const t = a[i];
			a[i] = a[j];
			a[j] = t;
			i++;
			j--;
		}
	}
	if (lo < j) quicksort(a, lo, j);
	if (i < hi) quicksort(a, i, hi);
}

function run() {
	const n = 1000000;
	const a = [];
	let seed = 42;
	for (let k = 0; k < n; k++) {
		seed = seed * 48271 % 2147483647;
		a.push(seed);
	}
	quicksort(a, 0, n - 1);
	let s = 0;
	for (let k = 0; k < n; k++) {
		s = (s * 31 + a[k]) % 1000000007;
	}
	return s;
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
