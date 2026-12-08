<?php
$ROUNDS = 15000;
$seed = 42;
$total = 0;
for ($r = 0; $r < $ROUNDS; $r++) {
	$parts = [];
	for ($i = 0; $i < 200; $i++) {
		$seed = $seed * 48271 % 2147483647;
		$parts[] = "w" . ($seed % 1000);
	}
	$s = implode(",", $parts);
	$total += strlen($s);
	$s2 = str_replace("w1", "X", $s);
	$total += strlen($s2);
	$pieces = explode(",", $s2);
	$total += count($pieces);
	$k = strpos($s2, "X5");
	$total += $k === false ? -1 : $k;
	$acc = "";
	foreach ($pieces as $p) {
		if (strlen($p) > 2) {
			$acc .= $p;
		}
	}
	$total += strlen($acc);
	$nines = 0;
	$len = strlen($acc);
	for ($j = 0; $j < $len; $j++) {
		if ($acc[$j] === "9") {
			$nines++;
		}
	}
	$total += $nines;
}
echo $total, "\n";
