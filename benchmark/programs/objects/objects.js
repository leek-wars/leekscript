class Vec2 {
	constructor(x, y) {
		this.x = x;
		this.y = y;
	}
	add(o) { return new Vec2(this.x + o.x, this.y + o.y); }
	scale(k) { return new Vec2(this.x * k, this.y * k); }
	length() { return Math.sqrt(this.x * this.x + this.y * this.y); }
}

const n = 1000, steps = 3000;
let seed = 42;
const positions = [], velocities = [];
for (let i = 0; i < n; i++) {
	positions.push(new Vec2(i % 10, Math.floor(i / 10)));
	seed = seed * 48271 % 2147483647;
	const vx = (seed % 2001 - 1000) / 1000;
	seed = seed * 48271 % 2147483647;
	const vy = (seed % 2001 - 1000) / 1000;
	velocities.push(new Vec2(vx, vy));
}
for (let s = 0; s < steps; s++) {
	for (let i = 0; i < n; i++) {
		positions[i] = positions[i].add(velocities[i].scale(0.5));
		if (positions[i].length() > 100) {
			velocities[i] = velocities[i].scale(-1);
		}
	}
}
let total = 0;
for (let i = 0; i < n; i++) total += positions[i].length();
console.log(Math.floor(total * 1000));
