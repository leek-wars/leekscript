<?php
function sieve($n) {
	$isPrime = array_fill(0, $n + 1, true);
	$isPrime[0] = false;
	$isPrime[1] = false;
	for ($i = 2; $i * $i <= $n; $i++) {
		if ($isPrime[$i]) {
			for ($j = $i * $i; $j <= $n; $j += $i) {
				$isPrime[$j] = false;
			}
		}
	}
	$count = 0;
	for ($k = 0; $k <= $n; $k++) {
		if ($isPrime[$k]) $count++;
	}
	return $count;
}

function run() {
	return sieve(10000000);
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
