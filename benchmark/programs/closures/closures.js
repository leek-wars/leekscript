function makeAdder(k) {
	return x => x + k;
}

const n = 10000, iterations = 1500;
let seed = 42;
const data = [];
for (let i = 0; i < n; i++) {
	seed = seed * 48271 % 2147483647;
	data.push(seed % 1000);
}
let total = 0;
for (let it = 0; it < iterations; it++) {
	const add = makeAdder(it);
	const mapped = data.map(x => add(x) * 3);
	const filtered = mapped.filter(x => x % 2 === 0);
	total += filtered.reduce((acc, x) => acc + x, 0);
}
console.log(total);
