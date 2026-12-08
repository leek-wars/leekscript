<?php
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
echo $checksum, "\n";
