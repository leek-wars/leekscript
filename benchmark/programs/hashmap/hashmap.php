<?php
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
echo $sum + $distinct, "\n";
