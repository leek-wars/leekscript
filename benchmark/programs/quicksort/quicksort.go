package main

import (
	"fmt"
	"os"
	"strconv"
	"strings"
	"time"
)

func quicksort(a []int, lo, hi int) {
	i := lo
	j := hi
	p := a[(lo+hi)/2]
	for i <= j {
		for a[i] < p {
			i++
		}
		for a[j] > p {
			j--
		}
		if i <= j {
			t := a[i]
			a[i] = a[j]
			a[j] = t
			i++
			j--
		}
	}
	if lo < j {
		quicksort(a, lo, j)
	}
	if i < hi {
		quicksort(a, i, hi)
	}
}

func run() int {
	n := 1000000
	a := make([]int, n)
	seed := 42
	for k := 0; k < n; k++ {
		seed = seed * 48271 % 2147483647
		a[k] = seed
	}
	quicksort(a, 0, n-1)
	s := 0
	for k := 0; k < n; k++ {
		s = (s*31 + a[k]) % 1000000007
	}
	return s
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
