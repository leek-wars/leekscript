package main

import (
	"fmt"
	"math"
	"os"
	"strconv"
	"strings"
	"time"
)

const N = 300

var seed int

func nextRandom() float64 {
	seed = seed * 48271 % 2147483647
	return float64(seed) / 2147483647.0
}

func randomMatrix() [][]float64 {
	m := make([][]float64, N)
	for i := 0; i < N; i++ {
		row := make([]float64, N)
		for j := 0; j < N; j++ {
			row[j] = nextRandom()
		}
		m[i] = row
	}
	return m
}

func multiply(a, b [][]float64) [][]float64 {
	c := make([][]float64, N)
	for i := 0; i < N; i++ {
		row := make([]float64, N)
		for j := 0; j < N; j++ {
			s := 0.0
			for k := 0; k < N; k++ {
				s += a[i][k] * b[k][j]
			}
			row[j] = s
		}
		c[i] = row
	}
	return c
}

func run() int64 {
	seed = 42
	a := randomMatrix()
	b := randomMatrix()
	c := multiply(a, b)
	sum := 0.0
	for i := 0; i < N; i++ {
		for j := 0; j < N; j++ {
			sum += c[i][j]
		}
	}
	return int64(math.Floor(sum * 1e6))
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
