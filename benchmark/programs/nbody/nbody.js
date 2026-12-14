const PI = 3.141592653589793;
const SOLAR_MASS = 4 * PI * PI;
const DAYS_PER_YEAR = 365.24;
const N = 5;

const xs = [0.0, 4.84143144246472090e+00, 8.34336671824457987e+00, 1.28943695621391310e+01, 1.53796971148509165e+01];
const ys = [0.0, -1.16032004402742839e+00, 4.12479856412430479e+00, -1.51111514016986312e+01, -2.59193146099879641e+01];
const zs = [0.0, -1.03622044471123109e-01, -4.03523417114321381e-01, -2.23307578892655734e-01, 1.79258772950371181e-01];
const vxs = [0.0, 1.66007664274403694e-03 * DAYS_PER_YEAR, -2.76742510726862411e-03 * DAYS_PER_YEAR, 2.96460137564761618e-03 * DAYS_PER_YEAR, 2.68067772490389322e-03 * DAYS_PER_YEAR];
const vys = [0.0, 7.69901118419740425e-03 * DAYS_PER_YEAR, 4.99852801234917238e-03 * DAYS_PER_YEAR, 2.37847173959480950e-03 * DAYS_PER_YEAR, 1.62824170038242295e-03 * DAYS_PER_YEAR];
const vzs = [0.0, -6.90460016972063023e-05 * DAYS_PER_YEAR, 2.30417297573763929e-05 * DAYS_PER_YEAR, -2.96589568540237556e-05 * DAYS_PER_YEAR, -9.51592254519715870e-05 * DAYS_PER_YEAR];
const masses = [SOLAR_MASS, 9.54791938424326609e-04 * SOLAR_MASS, 2.85885980666130812e-04 * SOLAR_MASS, 4.36624404335156298e-05 * SOLAR_MASS, 5.15138902046611451e-05 * SOLAR_MASS];
// Valeurs de départ, recopiées au début de run() : la mesure à chaud l'appelle plusieurs fois
const START = [xs, ys, zs, vxs, vys, vzs].map(a => a.slice());

function offsetMomentum() {
	let px = 0.0, py = 0.0, pz = 0.0;
	for (let i = 0; i < N; i++) {
		px += vxs[i] * masses[i];
		py += vys[i] * masses[i];
		pz += vzs[i] * masses[i];
	}
	vxs[0] = -px / SOLAR_MASS;
	vys[0] = -py / SOLAR_MASS;
	vzs[0] = -pz / SOLAR_MASS;
}

function energy() {
	let e = 0.0;
	for (let i = 0; i < N; i++) {
		e += 0.5 * masses[i] * (vxs[i] * vxs[i] + vys[i] * vys[i] + vzs[i] * vzs[i]);
		for (let j = i + 1; j < N; j++) {
			const dx = xs[i] - xs[j];
			const dy = ys[i] - ys[j];
			const dz = zs[i] - zs[j];
			e -= masses[i] * masses[j] / Math.sqrt(dx * dx + dy * dy + dz * dz);
		}
	}
	return e;
}

function advance(dt) {
	for (let i = 0; i < N; i++) {
		for (let j = i + 1; j < N; j++) {
			const dx = xs[i] - xs[j];
			const dy = ys[i] - ys[j];
			const dz = zs[i] - zs[j];
			const d2 = dx * dx + dy * dy + dz * dz;
			const mag = dt / (d2 * Math.sqrt(d2));
			const mi = masses[i] * mag;
			const mj = masses[j] * mag;
			vxs[i] -= dx * mj;
			vys[i] -= dy * mj;
			vzs[i] -= dz * mj;
			vxs[j] += dx * mi;
			vys[j] += dy * mi;
			vzs[j] += dz * mi;
		}
	}
	for (let i = 0; i < N; i++) {
		xs[i] += dt * vxs[i];
		ys[i] += dt * vys[i];
		zs[i] += dt * vzs[i];
	}
}

function run() {
	[xs, ys, zs, vxs, vys, vzs].forEach((a, k) => { for (let i = 0; i < N; i++) a[i] = START[k][i]; });
	offsetMomentum();
	for (let s = 0; s < 500000; s++) {
		advance(0.01);
	}
	const e1 = energy();
	return Math.floor(-e1 * 1e12);
}

// Lanceur du banc : LSBENCH_RUNS appels de run() dans le même processus, chacun chronométré (temps en ns sur stderr)
const runs = Number(process.env.LSBENCH_RUNS) || 1;
const times = [];
let result;
for (let k = 0; k < runs; k++) {
	const t = process.hrtime.bigint();
	const r = run();
	times.push(Number(process.hrtime.bigint() - t));
	if (k === 0) {
		result = r;
	} else if (r !== result) {
		console.error("run() a rendu " + r + " au lieu de " + result);
		process.exit(1);
	}
}
console.log(result);
console.error(JSON.stringify({ times_ns: times }));
