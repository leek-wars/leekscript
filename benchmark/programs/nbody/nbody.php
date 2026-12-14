<?php
const PI = 3.141592653589793;
const SOLAR_MASS = 4 * PI * PI;
const DAYS_PER_YEAR = 365.24;
const N = 5;

function offsetMomentum() {
	global $vxs, $vys, $vzs, $masses;
	$px = 0.0; $py = 0.0; $pz = 0.0;
	for ($i = 0; $i < N; $i++) {
		$px += $vxs[$i] * $masses[$i];
		$py += $vys[$i] * $masses[$i];
		$pz += $vzs[$i] * $masses[$i];
	}
	$vxs[0] = -$px / SOLAR_MASS;
	$vys[0] = -$py / SOLAR_MASS;
	$vzs[0] = -$pz / SOLAR_MASS;
}

function energy() {
	global $xs, $ys, $zs, $vxs, $vys, $vzs, $masses;
	$e = 0.0;
	for ($i = 0; $i < N; $i++) {
		$e += 0.5 * $masses[$i] * ($vxs[$i] * $vxs[$i] + $vys[$i] * $vys[$i] + $vzs[$i] * $vzs[$i]);
		for ($j = $i + 1; $j < N; $j++) {
			$dx = $xs[$i] - $xs[$j];
			$dy = $ys[$i] - $ys[$j];
			$dz = $zs[$i] - $zs[$j];
			$e -= $masses[$i] * $masses[$j] / sqrt($dx * $dx + $dy * $dy + $dz * $dz);
		}
	}
	return $e;
}

function advance($dt) {
	global $xs, $ys, $zs, $vxs, $vys, $vzs, $masses;
	for ($i = 0; $i < N; $i++) {
		for ($j = $i + 1; $j < N; $j++) {
			$dx = $xs[$i] - $xs[$j];
			$dy = $ys[$i] - $ys[$j];
			$dz = $zs[$i] - $zs[$j];
			$d2 = $dx * $dx + $dy * $dy + $dz * $dz;
			$mag = $dt / ($d2 * sqrt($d2));
			$mi = $masses[$i] * $mag;
			$mj = $masses[$j] * $mag;
			$vxs[$i] -= $dx * $mj;
			$vys[$i] -= $dy * $mj;
			$vzs[$i] -= $dz * $mj;
			$vxs[$j] += $dx * $mi;
			$vys[$j] += $dy * $mi;
			$vzs[$j] += $dz * $mi;
		}
	}
	for ($i = 0; $i < N; $i++) {
		$xs[$i] += $dt * $vxs[$i];
		$ys[$i] += $dt * $vys[$i];
		$zs[$i] += $dt * $vzs[$i];
	}
}

function run() {
	global $xs, $ys, $zs, $vxs, $vys, $vzs, $masses;
	$xs = [0.0, 4.84143144246472090e+00, 8.34336671824457987e+00, 1.28943695621391310e+01, 1.53796971148509165e+01];
	$ys = [0.0, -1.16032004402742839e+00, 4.12479856412430479e+00, -1.51111514016986312e+01, -2.59193146099879641e+01];
	$zs = [0.0, -1.03622044471123109e-01, -4.03523417114321381e-01, -2.23307578892655734e-01, 1.79258772950371181e-01];
	$vxs = [0.0, 1.66007664274403694e-03 * DAYS_PER_YEAR, -2.76742510726862411e-03 * DAYS_PER_YEAR, 2.96460137564761618e-03 * DAYS_PER_YEAR, 2.68067772490389322e-03 * DAYS_PER_YEAR];
	$vys = [0.0, 7.69901118419740425e-03 * DAYS_PER_YEAR, 4.99852801234917238e-03 * DAYS_PER_YEAR, 2.37847173959480950e-03 * DAYS_PER_YEAR, 1.62824170038242295e-03 * DAYS_PER_YEAR];
	$vzs = [0.0, -6.90460016972063023e-05 * DAYS_PER_YEAR, 2.30417297573763929e-05 * DAYS_PER_YEAR, -2.96589568540237556e-05 * DAYS_PER_YEAR, -9.51592254519715870e-05 * DAYS_PER_YEAR];
	$masses = [SOLAR_MASS, 9.54791938424326609e-04 * SOLAR_MASS, 2.85885980666130812e-04 * SOLAR_MASS, 4.36624404335156298e-05 * SOLAR_MASS, 5.15138902046611451e-05 * SOLAR_MASS];
	offsetMomentum();
	for ($s = 0; $s < 500000; $s++) {
		advance(0.01);
	}
	$e1 = energy();
	return (int) floor(-$e1 * 1e12);
}

// Lanceur du banc : LSBENCH_RUNS appels de run() dans le même processus, chacun chronométré (temps en ns sur stderr)
$runs = max(1, (int) (getenv('LSBENCH_RUNS') ?: 1));
$times = [];
$first = null;
for ($k = 0; $k < $runs; $k++) {
	$t = hrtime(true);
	$r = run();
	$times[] = hrtime(true) - $t;
	if ($k == 0) {
		$first = $r;
	} elseif ($r !== $first) {
		fwrite(STDERR, "résultat différent à l'appel " . ($k + 1) . " : $r au lieu de $first\n");
		exit(1);
	}
}
echo $first, "\n";
fwrite(STDERR, json_encode(['times_ns' => $times]) . "\n");
