<?php
const N = 300;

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

function run() {
	global $seed;
	$seed = 42;
	$a = randomMatrix();
	$b = randomMatrix();
	$c = multiply($a, $b);
	$sum = 0.0;
	for ($i = 0; $i < N; $i++) {
		for ($j = 0; $j < N; $j++) {
			$sum += $c[$i][$j];
		}
	}
	return (int) floor($sum * 1e6);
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
