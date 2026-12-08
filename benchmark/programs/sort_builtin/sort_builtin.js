const n = 2000000;
let seed = 42;
const values = [];
for (let i = 0; i < n; i++) {
	seed = seed * 48271 % 2147483647;
	values.push(seed % 1000000);
}
values.sort((a, b) => a - b);
let checksum = 0;
for (let i = 0; i < n; i++) {
	checksum += values[i] * (i % 1000);
}
console.log(checksum);
