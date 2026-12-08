<?php
const W = 60;
const H = 60;

function bfs(array $grid, array &$dist, array &$queue, int $start): int {
	for ($i = 0; $i < W * H; $i++) {
		$dist[$i] = -1;
	}
	$head = 0;
	$tail = 0;
	$queue[$tail] = $start;
	$tail++;
	$dist[$start] = 0;
	$total = 0;
	while ($head < $tail) {
		$c = $queue[$head];
		$head++;
		$d = $dist[$c];
		$total += $d;
		$x = $c % W;
		$y = intdiv($c, W);
		if ($x > 0) {
			$n = $c - 1;
			if ($grid[$n] == 0 && $dist[$n] == -1) {
				$dist[$n] = $d + 1;
				$queue[$tail] = $n;
				$tail++;
			}
		}
		if ($x < W - 1) {
			$n = $c + 1;
			if ($grid[$n] == 0 && $dist[$n] == -1) {
				$dist[$n] = $d + 1;
				$queue[$tail] = $n;
				$tail++;
			}
		}
		if ($y > 0) {
			$n = $c - W;
			if ($grid[$n] == 0 && $dist[$n] == -1) {
				$dist[$n] = $d + 1;
				$queue[$tail] = $n;
				$tail++;
			}
		}
		if ($y < H - 1) {
			$n = $c + W;
			if ($grid[$n] == 0 && $dist[$n] == -1) {
				$dist[$n] = $d + 1;
				$queue[$tail] = $n;
				$tail++;
			}
		}
	}
	return $total;
}

$seed = 42;
$grid = [];
$dist = [];
$queue = [];
for ($i = 0; $i < W * H; $i++) {
	$seed = $seed * 48271 % 2147483647;
	$grid[] = $seed % 100 < 20 ? 1 : 0;
	$dist[] = -1;
	$queue[] = 0;
}
$total = 0;
for ($s = 0; $s < W * H; $s += 2) {
	if ($grid[$s] == 0) {
		$total += bfs($grid, $dist, $queue, $s);
	}
}
echo $total, "\n";
