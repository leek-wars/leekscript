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

function run(n) {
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

console.log(run(1000000));
