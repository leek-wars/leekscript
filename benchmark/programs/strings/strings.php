<?php
function run() {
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
