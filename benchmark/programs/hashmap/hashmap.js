const n = 1500000;
let seed = 42;
const ints = new Map();
for (let i = 0; i < n; i++) {
	seed = seed * 48271 % 2147483647;
	ints.set(seed, i);
}
let sum = 0;
seed = 42;
for (let i = 0; i < n; i++) {
	seed = seed * 48271 % 2147483647;
	sum += ints.get(seed);
	if (ints.has(i)) sum += 1;
}

const words = new Map();
let distinct = 0;
for (let i = 0; i < n; i++) {
	seed = seed * 48271 % 2147483647;
	const w = "w" + (seed % 20000);
	const c = words.get(w);
	if (c === undefined) {
		words.set(w, 1);
		distinct++;
	} else {
		words.set(w, c + 1);
	}
}
for (let i = 0; i < 1000; i++) {
	const c = words.get("w" + i);
	if (c !== undefined) sum += c * i;
}
console.log(sum + distinct);
