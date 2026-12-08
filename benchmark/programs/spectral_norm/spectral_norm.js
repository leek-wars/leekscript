const N = 500;

function a(i, j) {
	return 1.0 / (Math.floor((i + j) * (i + j + 1) / 2) + i + 1);
}

// A * v
function multAv(v) {
	const out = [];
	for (let i = 0; i < N; i++) {
		let s = 0.0;
		for (let j = 0; j < N; j++) {
			s += a(i, j) * v[j];
		}
		out.push(s);
	}
	return out;
}

// transposée(A) * v
function multAtv(v) {
	const out = [];
	for (let i = 0; i < N; i++) {
		let s = 0.0;
		for (let j = 0; j < N; j++) {
			s += a(j, i) * v[j];
		}
		out.push(s);
	}
	return out;
}

function multAtAv(v) {
	return multAtv(multAv(v));
}

let u = [];
for (let i = 0; i < N; i++) {
	u.push(1.0);
}
let v = [];
for (let k = 0; k < 10; k++) {
	v = multAtAv(u);
	u = multAtAv(v);
}
let vBv = 0.0, vv = 0.0;
for (let i = 0; i < N; i++) {
	vBv += u[i] * v[i];
	vv += v[i] * v[i];
}
console.log(Math.floor(Math.sqrt(vBv / vv) * 1e12));
