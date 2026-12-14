<?php
class Vec2 {
	public function __construct(public float $x, public float $y) {}
	public function add(Vec2 $o): Vec2 { return new Vec2($this->x + $o->x, $this->y + $o->y); }
	public function scale(float $k): Vec2 { return new Vec2($this->x * $k, $this->y * $k); }
	public function length(): float { return sqrt($this->x * $this->x + $this->y * $this->y); }
}

function run() {
	$n = 1000;
	$steps = 3000;
	$seed = 42;
	$positions = [];
	$velocities = [];
	for ($i = 0; $i < $n; $i++) {
		$positions[] = new Vec2($i % 10, intdiv($i, 10));
		$seed = $seed * 48271 % 2147483647;
		$vx = ($seed % 2001 - 1000) / 1000;
		$seed = $seed * 48271 % 2147483647;
		$vy = ($seed % 2001 - 1000) / 1000;
		$velocities[] = new Vec2($vx, $vy);
	}
	for ($s = 0; $s < $steps; $s++) {
		for ($i = 0; $i < $n; $i++) {
			$positions[$i] = $positions[$i]->add($velocities[$i]->scale(0.5));
			if ($positions[$i]->length() > 100) {
				$velocities[$i] = $velocities[$i]->scale(-1);
			}
		}
	}
	$total = 0.0;
	for ($i = 0; $i < $n; $i++) $total += $positions[$i]->length();
	return (int) floor($total * 1000);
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
