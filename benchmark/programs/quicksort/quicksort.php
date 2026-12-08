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

function run($n) {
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

echo run(1000000), "\n";
