package main

import (
	"fmt"
	"os"
	"strconv"
	"strings"
	"time"
)

func run() int {
	const W = 600
	const H = 600
	const MAX_ITER = 50
	inside := 0
	total := 0
	for y := 0; y < H; y++ {
		ci := 2.0*float64(y)/H - 1.0
		for x := 0; x < W; x++ {
			cr := 2.0*float64(x)/W - 1.5
			zr, zi, tr, ti := 0.0, 0.0, 0.0, 0.0
			i := 0
			for i < MAX_ITER && tr+ti <= 4.0 {
				zi = 2.0*zr*zi + ci
				zr = tr - ti + cr
				tr = zr * zr
				ti = zi * zi
				i++
			}
			total += i
			if i == MAX_ITER {
				inside++
			}
		}
	}
	return inside*100000000 + total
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
