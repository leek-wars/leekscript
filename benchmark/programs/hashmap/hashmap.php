<?php
function run() {
	$n = 1500000;
	$seed = 42;
	$ints = [];
	for ($i = 0; $i < $n; $i++) {
		$seed = $seed * 48271 % 2147483647;
		$ints[$seed] = $i;
	}
	$sum = 0;
	$seed = 42;
	for ($i = 0; $i < $n; $i++) {
		$seed = $seed * 48271 % 2147483647;
		$sum += $ints[$seed];
		if (isset($ints[$i])) $sum += 1;
	}

	$words = [];
	$distinct = 0;
	for ($i = 0; $i < $n; $i++) {
		$seed = $seed * 48271 % 2147483647;
		$w = "w" . ($seed % 20000);
		if (!isset($words[$w])) {
			$words[$w] = 1;
			$distinct++;
		} else {
			$words[$w] += 1;
		}
	}
	for ($i = 0; $i < 1000; $i++) {
		$w = "w" . $i;
		if (isset($words[$w])) $sum += $words[$w] * $i;
	}
	return $sum + $distinct;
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
