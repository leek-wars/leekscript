const W = 600;
const H = 600;
const MAX_ITER = 50;
let inside = 0;
let total = 0;
for (let y = 0; y < H; y++) {
	const ci = 2.0 * y / H - 1.0;
	for (let x = 0; x < W; x++) {
		const cr = 2.0 * x / W - 1.5;
		let zr = 0.0, zi = 0.0, tr = 0.0, ti = 0.0;
		let i = 0;
		while (i < MAX_ITER && tr + ti <= 4.0) {
			zi = 2.0 * zr * zi + ci;
			zr = tr - ti + cr;
			tr = zr * zr;
			ti = zi * zi;
			i++;
		}
		total += i;
		if (i === MAX_ITER) inside++;
	}
}
console.log(inside * 100000000 + total);
