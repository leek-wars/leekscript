<?php
function fannkuch($n) {
	$perm = array_fill(0, $n, 0);
	$perm1 = range(0, $n - 1);
	$count = array_fill(0, $n, 0);
	$maxFlips = 0;
	$permCount = 0;
	$checksum = 0;
	$r = $n;
	while (true) {
		while ($r != 1) {
			$count[$r - 1] = $r;
			$r--;
		}
		for ($i = 0; $i < $n; $i++) $perm[$i] = $perm1[$i];
		$flips = 0;
		$k = $perm[0];
		while ($k != 0) {
			$i = 0;
			$j = $k;
			while ($i < $j) {
				$t = $perm[$i];
				$perm[$i] = $perm[$j];
				$perm[$j] = $t;
				$i++;
				$j--;
			}
			$flips++;
			$k = $perm[0];
		}
		if ($flips > $maxFlips) $maxFlips = $flips;
		if ($permCount % 2 == 0) {
			$checksum += $flips;
		} else {
			$checksum -= $flips;
		}
		// permutation suivante
		while (true) {
			if ($r == $n) return $checksum * 1000 + $maxFlips;
			$perm0 = $perm1[0];
			for ($i = 0; $i < $r; $i++) $perm1[$i] = $perm1[$i + 1];
			$perm1[$r] = $perm0;
			$count[$r]--;
			if ($count[$r] > 0) break;
			$r++;
		}
		$permCount++;
	}
}

function run() {
	return fannkuch(10);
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
