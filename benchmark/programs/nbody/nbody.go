package main

import (
	"fmt"
	"math"
	"os"
	"strconv"
	"strings"
	"time"
)

const PI = 3.141592653589793
const SOLAR_MASS = 4 * PI * PI
const DAYS_PER_YEAR = 365.24
const N = 5

var xs, ys, zs, vxs, vys, vzs []float64
var masses = []float64{SOLAR_MASS, 9.54791938424326609e-04 * SOLAR_MASS, 2.85885980666130812e-04 * SOLAR_MASS, 4.36624404335156298e-05 * SOLAR_MASS, 5.15138902046611451e-05 * SOLAR_MASS}

func offsetMomentum() {
	px, py, pz := 0.0, 0.0, 0.0
	for i := 0; i < N; i++ {
		px += vxs[i] * masses[i]
		py += vys[i] * masses[i]
		pz += vzs[i] * masses[i]
	}
	vxs[0] = -px / SOLAR_MASS
	vys[0] = -py / SOLAR_MASS
	vzs[0] = -pz / SOLAR_MASS
}

func energy() float64 {
	e := 0.0
	for i := 0; i < N; i++ {
		e += 0.5 * masses[i] * (vxs[i]*vxs[i] + vys[i]*vys[i] + vzs[i]*vzs[i])
		for j := i + 1; j < N; j++ {
			dx := xs[i] - xs[j]
			dy := ys[i] - ys[j]
			dz := zs[i] - zs[j]
			e -= masses[i] * masses[j] / math.Sqrt(dx*dx+dy*dy+dz*dz)
		}
	}
	return e
}

func advance(dt float64) {
	for i := 0; i < N; i++ {
		for j := i + 1; j < N; j++ {
			dx := xs[i] - xs[j]
			dy := ys[i] - ys[j]
			dz := zs[i] - zs[j]
			d2 := dx*dx + dy*dy + dz*dz
			mag := dt / (d2 * math.Sqrt(d2))
			mi := masses[i] * mag
			mj := masses[j] * mag
			vxs[i] -= dx * mj
			vys[i] -= dy * mj
			vzs[i] -= dz * mj
			vxs[j] += dx * mi
			vys[j] += dy * mi
			vzs[j] += dz * mi
		}
	}
	for i := 0; i < N; i++ {
		xs[i] += dt * vxs[i]
		ys[i] += dt * vys[i]
		zs[i] += dt * vzs[i]
	}
}

func run() int64 {
	xs = []float64{0.0, 4.84143144246472090e+00, 8.34336671824457987e+00, 1.28943695621391310e+01, 1.53796971148509165e+01}
	ys = []float64{0.0, -1.16032004402742839e+00, 4.12479856412430479e+00, -1.51111514016986312e+01, -2.59193146099879641e+01}
	zs = []float64{0.0, -1.03622044471123109e-01, -4.03523417114321381e-01, -2.23307578892655734e-01, 1.79258772950371181e-01}
	vxs = []float64{0.0, 1.66007664274403694e-03 * DAYS_PER_YEAR, -2.76742510726862411e-03 * DAYS_PER_YEAR, 2.96460137564761618e-03 * DAYS_PER_YEAR, 2.68067772490389322e-03 * DAYS_PER_YEAR}
	vys = []float64{0.0, 7.69901118419740425e-03 * DAYS_PER_YEAR, 4.99852801234917238e-03 * DAYS_PER_YEAR, 2.37847173959480950e-03 * DAYS_PER_YEAR, 1.62824170038242295e-03 * DAYS_PER_YEAR}
	vzs = []float64{0.0, -6.90460016972063023e-05 * DAYS_PER_YEAR, 2.30417297573763929e-05 * DAYS_PER_YEAR, -2.96589568540237556e-05 * DAYS_PER_YEAR, -9.51592254519715870e-05 * DAYS_PER_YEAR}
	offsetMomentum()
	for s := 0; s < 500000; s++ {
		advance(0.01)
	}
	e1 := energy()
	return int64(math.Floor(-e1 * 1e12))
}

// Lanceur du banc : LSBENCH_RUNS appels de run() dans le même processus, chacun chronométré (temps en ns sur stderr)
func main() {
	runs, err := strconv.Atoi(os.Getenv("LSBENCH_RUNS"))
	if err != nil || runs < 1 {
		runs = 1
	}
	times := make([]string, 0, runs)
	t := time.Now()
	result := run()
	times = append(times, strconv.FormatInt(time.Since(t).Nanoseconds(), 10))
	for i := 1; i < runs; i++ {
		t := time.Now()
		r := run()
		times = append(times, strconv.FormatInt(time.Since(t).Nanoseconds(), 10))
		if r != result {
			fmt.Fprintf(os.Stderr, "résultat différent à l'appel %d : %v au lieu de %v\n", i+1, r, result)
			os.Exit(1)
		}
	}
	fmt.Println(result)
	fmt.Fprintf(os.Stderr, "{\"times_ns\":[%s]}\n", strings.Join(times, ","))
}
