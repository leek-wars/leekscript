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

console.log(collatz(300000));
