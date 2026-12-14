<?php
function run() {
	$W = 600;
	$H = 600;
	$MAX_ITER = 50;
	$inside = 0;
	$total = 0;
	for ($y = 0; $y < $H; $y++) {
		$ci = 2.0 * $y / $H - 1.0;
		for ($x = 0; $x < $W; $x++) {
			$cr = 2.0 * $x / $W - 1.5;
			$zr = 0.0; $zi = 0.0; $tr = 0.0; $ti = 0.0;
			$i = 0;
			while ($i < $MAX_ITER && $tr + $ti <= 4.0) {
				$zi = 2.0 * $zr * $zi + $ci;
				$zr = $tr - $ti + $cr;
				$tr = $zr * $zr;
				$ti = $zi * $zi;
				$i++;
			}
			$total += $i;
			if ($i == $MAX_ITER) $inside++;
		}
	}
	return $inside * 100000000 + $total;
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
