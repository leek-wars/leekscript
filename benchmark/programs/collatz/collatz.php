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

echo collatz(300000), "\n";
