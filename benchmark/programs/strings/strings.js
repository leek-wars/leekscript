const ROUNDS = 15000;
function run() {
	let seed = 42;
	let total = 0;
	for (let r = 0; r < ROUNDS; r++) {
		const parts = [];
		for (let i = 0; i < 200; i++) {
			seed = seed * 48271 % 2147483647;
			parts.push("w" + (seed % 1000));
		}
		const s = parts.join(",");
		total += s.length;
		const s2 = s.replaceAll("w1", "X");
		total += s2.length;
		const pieces = s2.split(",");
		total += pieces.length;
		total += s2.indexOf("X5");
		let acc = "";
		for (const p of pieces) {
			if (p.length > 2) {
				acc += p;
			}
		}
		total += acc.length;
		let nines = 0;
		const len = acc.length;
		for (let j = 0; j < len; j++) {
			if (acc[j] === "9") {
				nines++;
			}
		}
		total += nines;
	}
	return total;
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
