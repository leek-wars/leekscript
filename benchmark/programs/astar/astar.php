<?php
const W = 50;
const H = 50;
const PAIRS = 8000;
const INF_COST = 1000000000;

function heapPush(array &$heap, int $size, int $key): int {
	$i = $size;
	$heap[$i] = $key;
	while ($i > 0) {
		$parent = intdiv($i - 1, 2);
		if ($heap[$parent] <= $heap[$i]) break;
		$tmp = $heap[$parent];
		$heap[$parent] = $heap[$i];
		$heap[$i] = $tmp;
		$i = $parent;
	}
	return $size + 1;
}

// Retire la racine : le dernier élément remonte à sa place et redescend. Rend la nouvelle taille.
function heapPop(array &$heap, int $size): int {
	$size--;
	$heap[0] = $heap[$size];
	$i = 0;
	while (true) {
		$left = 2 * $i + 1;
		$right = $left + 1;
		$smallest = $i;
		if ($left < $size && $heap[$left] < $heap[$smallest]) $smallest = $left;
		if ($right < $size && $heap[$right] < $heap[$smallest]) $smallest = $right;
		if ($smallest == $i) break;
		$tmp = $heap[$smallest];
		$heap[$smallest] = $heap[$i];
		$heap[$i] = $tmp;
		$i = $smallest;
	}
	return $size;
}

function heuristic(int $c, int $goal): int {
	return abs($c % W - $goal % W) + abs(intdiv($c, W) - intdiv($goal, W));
}

function astar(array $grid, array &$g, array &$closed, array &$heap, int $start, int $goal): int {
	for ($i = 0; $i < W * H; $i++) {
		$g[$i] = INF_COST;
		$closed[$i] = 0;
	}
	$size = 0;
	$g[$start] = 0;
	$size = heapPush($heap, $size, heuristic($start, $goal) * 4096 + $start);
	while ($size > 0) {
		$key = $heap[0];
		$size = heapPop($heap, $size);
		$c = $key % 4096;
		if ($c == $goal) return $g[$c];
		if ($closed[$c] == 1) continue;
		$closed[$c] = 1;
		$x = $c % W;
		$y = intdiv($c, W);
		$ng = $g[$c] + 1;
		if ($x > 0) {
			$n = $c - 1;
			if ($grid[$n] == 0 && $closed[$n] == 0 && $ng < $g[$n]) {
				$g[$n] = $ng;
				$size = heapPush($heap, $size, ($ng + heuristic($n, $goal)) * 4096 + $n);
			}
		}
		if ($x < W - 1) {
			$n = $c + 1;
			if ($grid[$n] == 0 && $closed[$n] == 0 && $ng < $g[$n]) {
				$g[$n] = $ng;
				$size = heapPush($heap, $size, ($ng + heuristic($n, $goal)) * 4096 + $n);
			}
		}
		if ($y > 0) {
			$n = $c - W;
			if ($grid[$n] == 0 && $closed[$n] == 0 && $ng < $g[$n]) {
				$g[$n] = $ng;
				$size = heapPush($heap, $size, ($ng + heuristic($n, $goal)) * 4096 + $n);
			}
		}
		if ($y < H - 1) {
			$n = $c + W;
			if ($grid[$n] == 0 && $closed[$n] == 0 && $ng < $g[$n]) {
				$g[$n] = $ng;
				$size = heapPush($heap, $size, ($ng + heuristic($n, $goal)) * 4096 + $n);
			}
		}
	}
	return -1;
}

function run() {
	$seed = 42;
	$grid = [];
	$g = [];
	$closed = [];
	$heap = [];
	for ($i = 0; $i < W * H; $i++) {
		$seed = $seed * 48271 % 2147483647;
		$grid[] = $seed % 100 < 20 ? 1 : 0;
		$g[] = INF_COST;
		$closed[] = 0;
	}
	for ($i = 0; $i < 4 * W * H; $i++) {
		$heap[] = 0;
	}
	$total = 0;
	for ($p = 0; $p < PAIRS; $p++) {
		$seed = $seed * 48271 % 2147483647;
		$start = $seed % (W * H);
		$seed = $seed * 48271 % 2147483647;
		$goal = $seed % (W * H);
		if ($grid[$start] == 0 && $grid[$goal] == 0) {
			$total += astar($grid, $g, $closed, $heap, $start, $goal);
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
