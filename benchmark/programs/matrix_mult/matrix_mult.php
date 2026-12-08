<?php
const N = 300;
$seed = 42;

function nextRandom() {
	global $seed;
	$seed = $seed * 48271 % 2147483647;
	return $seed / 2147483647;
}

function randomMatrix() {
	$m = [];
	for ($i = 0; $i < N; $i++) {
		$row = [];
		for ($j = 0; $j < N; $j++) {
			$row[] = nextRandom();
		}
		$m[] = $row;
	}
	return $m;
}

function multiply($a, $b) {
	$c = [];
	for ($i = 0; $i < N; $i++) {
		$row = [];
		for ($j = 0; $j < N; $j++) {
			$s = 0.0;
			for ($k = 0; $k < N; $k++) {
				$s += $a[$i][$k] * $b[$k][$j];
			}
			$row[] = $s;
		}
		$c[] = $row;
	}
	return $c;
}

$a = randomMatrix();
$b = randomMatrix();
$c = multiply($a, $b);
$sum = 0.0;
for ($i = 0; $i < N; $i++) {
	for ($j = 0; $j < N; $j++) {
		$sum += $c[$i][$j];
	}
}
echo (int) floor($sum * 1e6), "\n";
