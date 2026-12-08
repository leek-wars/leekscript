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

console.log(sieve(10000000));
