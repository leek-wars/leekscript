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

function run() {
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
	return $total;
}

// Lanceur du banc : LSBENCH_RUNS appels de run() dans le même processus, chacun chronométré (temps en ns sur stderr)
$runs = max(1, (int) (getenv('LSBENCH_RUNS') ?: 1));
$times = [];
$first = null;
for ($k = 0; $k < $runs; $k++) {
	$t = hrtime(true);
	$r = run();
	$times[] = hrtime(true) - $t;
	if ($k == 0) {
		$first = $r;
	} elseif ($r !== $first) {
		fwrite(STDERR, "résultat différent à l'appel " . ($k + 1) . " : $r au lieu de $first\n");
		exit(1);
	}
}
echo $first, "\n";
fwrite(STDERR, json_encode(['times_ns' => $times]) . "\n");
