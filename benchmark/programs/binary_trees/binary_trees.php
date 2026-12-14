<?php
function make($d) {
	if ($d == 0) return [null, null];
	return [make($d - 1), make($d - 1)];
}

function check($n) {
	if ($n[0] === null) return 1;
	return 1 + check($n[0]) + check($n[1]);
}

function run() {
	$minDepth = 4;
	$maxDepth = 16;
	$total = check(make($maxDepth + 1));
	$longLived = make($maxDepth);
	for ($d = $minDepth; $d <= $maxDepth; $d += 2) {
		$iterations = 1 << ($maxDepth - $d + $minDepth);
		$c = 0;
		for ($i = 0; $i < $iterations; $i++) {
			$c += check(make($d));
		}
		$total += $c;
	}
	$total += check($longLived);
	return $total;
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
