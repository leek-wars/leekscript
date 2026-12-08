<?php
function make($d) {
	if ($d == 0) return [null, null];
	return [make($d - 1), make($d - 1)];
}

function check($n) {
	if ($n[0] === null) return 1;
	return 1 + check($n[0]) + check($n[1]);
}

$minDepth = 4;
$maxDepth = 16;
$total = check(make($maxDepth + 1));
$longLived = make($maxDepth);
for ($d = $minDepth; $d <= $maxDepth; $d += 2) {
	$iterations = 1 << ($maxDepth - $d + $minDepth);
	$c = 0;
	for ($i = 0; $i < $iterations; $i++) {
		$c += check(make($d));
	}
	$total += $c;
}
$total += check($longLived);
echo $total, "\n";
