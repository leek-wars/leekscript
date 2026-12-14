<?php
function collatz($limit) {
	$bestStart = 0;
	$bestLength = 0;
	for ($start = 1; $start < $limit; $start++) {
		$n = $start;
		$length = 1;
		while ($n != 1) {
			if ($n % 2 == 0) {
				$n = intdiv($n, 2);
			} else {
				$n = 3 * $n + 1;
			}
			$length++;
		}
		if ($length > $bestLength) {
			$bestLength = $length;
			$bestStart = $start;
		}
	}
	return $bestStart * 1000 + $bestLength;
}

function run() {
	return collatz(300000);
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
