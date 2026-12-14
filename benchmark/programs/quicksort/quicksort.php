<?php
function quicksort(array &$a, $lo, $hi) {
	$i = $lo;
	$j = $hi;
	$p = $a[intdiv($lo + $hi, 2)];
	while ($i <= $j) {
		while ($a[$i] < $p) $i++;
		while ($a[$j] > $p) $j--;
		if ($i <= $j) {
			$t = $a[$i];
			$a[$i] = $a[$j];
			$a[$j] = $t;
			$i++;
			$j--;
		}
	}
	if ($lo < $j) quicksort($a, $lo, $j);
	if ($i < $hi) quicksort($a, $i, $hi);
}

function sortChecksum($n) {
	$a = [];
	$seed = 42;
	for ($k = 0; $k < $n; $k++) {
		$seed = $seed * 48271 % 2147483647;
		$a[] = $seed;
	}
	quicksort($a, 0, $n - 1);
	$s = 0;
	for ($k = 0; $k < $n; $k++) {
		$s = ($s * 31 + $a[$k]) % 1000000007;
	}
	return $s;
}

function run() {
	return sortChecksum(1000000);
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
