function fannkuch(n) {
	const perm = new Array(n).fill(0);
	const perm1 = [];
	const count = new Array(n).fill(0);
	for (let i = 0; i < n; i++) perm1.push(i);
	let maxFlips = 0;
	let permCount = 0;
	let checksum = 0;
	let r = n;
	while (true) {
		while (r !== 1) {
			count[r - 1] = r;
			r--;
		}
		for (let i = 0; i < n; i++) perm[i] = perm1[i];
		let flips = 0;
		let k = perm[0];
		while (k !== 0) {
			let i = 0;
			let j = k;
			while (i < j) {
				const t = perm[i];
				perm[i] = perm[j];
				perm[j] = t;
				i++;
				j--;
			}
			flips++;
			k = perm[0];
		}
		if (flips > maxFlips) maxFlips = flips;
		if (permCount % 2 === 0) {
			checksum += flips;
		} else {
			checksum -= flips;
		}
		// permutation suivante
		while (true) {
			if (r === n) return checksum * 1000 + maxFlips;
			const perm0 = perm1[0];
			for (let i = 0; i < r; i++) perm1[i] = perm1[i + 1];
			perm1[r] = perm0;
			count[r]--;
			if (count[r] > 0) break;
			r++;
		}
		permCount++;
	}
}

console.log(fannkuch(10));
