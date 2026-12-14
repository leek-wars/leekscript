<?php
const N = 500;

function a($i, $j) {
	return 1.0 / (intdiv(($i + $j) * ($i + $j + 1), 2) + $i + 1);
}

// A * v
function multAv($v) {
	$out = [];
	for ($i = 0; $i < N; $i++) {
		$s = 0.0;
		for ($j = 0; $j < N; $j++) {
			$s += a($i, $j) * $v[$j];
		}
		$out[] = $s;
	}
	return $out;
}

// transposée(A) * v
function multAtv($v) {
	$out = [];
	for ($i = 0; $i < N; $i++) {
		$s = 0.0;
		for ($j = 0; $j < N; $j++) {
			$s += a($j, $i) * $v[$j];
		}
		$out[] = $s;
	}
	return $out;
}

function multAtAv($v) {
	return multAtv(multAv($v));
}

function run() {
	$u = [];
	for ($i = 0; $i < N; $i++) {
		$u[] = 1.0;
	}
	$v = [];
	for ($k = 0; $k < 10; $k++) {
		$v = multAtAv($u);
		$u = multAtAv($v);
	}
	$vBv = 0.0;
	$vv = 0.0;
	for ($i = 0; $i < N; $i++) {
		$vBv += $u[$i] * $v[$i];
		$vv += $v[$i] * $v[$i];
	}
	return (int) floor(sqrt($vBv / $vv) * 1e12);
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
