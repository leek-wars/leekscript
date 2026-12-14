package main

import (
	"fmt"
	"math"
	"os"
	"strconv"
	"strings"
	"time"
)

const N = 500

func a(i, j int) float64 {
	return 1.0 / float64((i+j)*(i+j+1)/2+i+1)
}

// A * v
func multAv(v []float64) []float64 {
	out := make([]float64, N)
	for i := 0; i < N; i++ {
		s := 0.0
		for j := 0; j < N; j++ {
			s += a(i, j) * v[j]
		}
		out[i] = s
	}
	return out
}

// transposée(A) * v
func multAtv(v []float64) []float64 {
	out := make([]float64, N)
	for i := 0; i < N; i++ {
		s := 0.0
		for j := 0; j < N; j++ {
			s += a(j, i) * v[j]
		}
		out[i] = s
	}
	return out
}

func multAtAv(v []float64) []float64 {
	return multAtv(multAv(v))
}

func run() int64 {
	u := make([]float64, N)
	for i := 0; i < N; i++ {
		u[i] = 1.0
	}
	var v []float64
	for k := 0; k < 10; k++ {
		v = multAtAv(u)
		u = multAtAv(v)
	}
	vBv, vv := 0.0, 0.0
	for i := 0; i < N; i++ {
		vBv += u[i] * v[i]
		vv += v[i] * v[i]
	}
	return int64(math.Floor(math.Sqrt(vBv/vv) * 1e12))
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
