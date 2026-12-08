<?php
const N = 500;

function a($i, $j) {
	return 1.0 / (intdiv(($i + $j) * ($i + $j + 1), 2) + $i + 1);
}

// A * v
function multAv($v) {
	$out = [];
	for ($i = 0; $i < N; $i++) {
		$s = 0.0;
		for ($j = 0; $j < N; $j++) {
			$s += a($i, $j) * $v[$j];
		}
		$out[] = $s;
	}
	return $out;
}

// transposée(A) * v
function multAtv($v) {
	$out = [];
	for ($i = 0; $i < N; $i++) {
		$s = 0.0;
		for ($j = 0; $j < N; $j++) {
			$s += a($j, $i) * $v[$j];
		}
		$out[] = $s;
	}
	return $out;
}

function multAtAv($v) {
	return multAtv(multAv($v));
}

$u = [];
for ($i = 0; $i < N; $i++) {
	$u[] = 1.0;
}
$v = [];
for ($k = 0; $k < 10; $k++) {
	$v = multAtAv($u);
	$u = multAtAv($v);
}
$vBv = 0.0;
$vv = 0.0;
for ($i = 0; $i < N; $i++) {
	$vBv += $u[$i] * $v[$i];
	$vv += $v[$i] * $v[$i];
}
echo (int) floor(sqrt($vBv / $vv) * 1e12), "\n";
