<?php
function run() {
	$n = 2000000;
	$seed = 42;
	$values = [];
	for ($i = 0; $i < $n; $i++) {
		$seed = $seed * 48271 % 2147483647;
		$values[] = $seed % 1000000;
	}
	sort($values);
	$checksum = 0;
	for ($i = 0; $i < $n; $i++) {
		$checksum += $values[$i] * ($i % 1000);
	}
	return $checksum;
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
