<?php
function sieve($n) {
	$isPrime = array_fill(0, $n + 1, true);
	$isPrime[0] = false;
	$isPrime[1] = false;
	for ($i = 2; $i * $i <= $n; $i++) {
		if ($isPrime[$i]) {
			for ($j = $i * $i; $j <= $n; $j += $i) {
				$isPrime[$j] = false;
			}
		}
	}
	$count = 0;
	for ($k = 0; $k <= $n; $k++) {
		if ($isPrime[$k]) $count++;
	}
	return $count;
}

echo sieve(10000000), "\n";
