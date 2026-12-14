<?php
function makeAdder($k) {
	return fn($x) => $x + $k;
}

function run() {
	$n = 10000;
	$iterations = 1500;
	$seed = 42;
	$data = [];
	for ($i = 0; $i < $n; $i++) {
		$seed = $seed * 48271 % 2147483647;
		$data[] = $seed % 1000;
	}
	$total = 0;
	for ($it = 0; $it < $iterations; $it++) {
		$add = makeAdder($it);
		$mapped = array_map(fn($x) => $add($x) * 3, $data);
		$filtered = array_filter($mapped, fn($x) => $x % 2 == 0);
		$total += array_reduce($filtered, fn($acc, $x) => $acc + $x, 0);
	}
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
