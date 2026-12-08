<?php
function makeAdder($k) {
	return fn($x) => $x + $k;
}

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
echo $total, "\n";
