const N = 300;
let seed = 42;

function nextRandom() {
	seed = seed * 48271 % 2147483647;
	return seed / 2147483647;
}

function randomMatrix() {
	const m = [];
	for (let i = 0; i < N; i++) {
		const row = [];
		for (let j = 0; j < N; j++) {
			row.push(nextRandom());
		}
		m.push(row);
	}
	return m;
}

function multiply(a, b) {
	const c = [];
	for (let i = 0; i < N; i++) {
		const row = [];
		for (let j = 0; j < N; j++) {
			let s = 0.0;
			for (let k = 0; k < N; k++) {
				s += a[i][k] * b[k][j];
			}
			row.push(s);
		}
		c.push(row);
	}
	return c;
}

const a = randomMatrix();
const b = randomMatrix();
const c = multiply(a, b);
let sum = 0.0;
for (let i = 0; i < N; i++) {
	for (let j = 0; j < N; j++) {
		sum += c[i][j];
	}
}
console.log(Math.floor(sum * 1e6));
