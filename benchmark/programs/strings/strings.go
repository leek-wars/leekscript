package main

import (
	"fmt"
	"os"
	"strconv"
	"strings"
	"time"
)

func run() int {
	ROUNDS := 15000
	seed := 42
	total := 0
	for r := 0; r < ROUNDS; r++ {
		var parts []string
		for i := 0; i < 200; i++ {
			seed = seed * 48271 % 2147483647
			parts = append(parts, "w"+strconv.Itoa(seed%1000))
		}
		s := strings.Join(parts, ",")
		total += len(s)
		s2 := strings.ReplaceAll(s, "w1", "X")
		total += len(s2)
		pieces := strings.Split(s2, ",")
		total += len(pieces)
		total += strings.Index(s2, "X5")
		acc := ""
		for _, p := range pieces {
			if len(p) > 2 {
				acc += p
			}
		}
		total += len(acc)
		nines := 0
		length := len(acc)
		for j := 0; j < length; j++ {
			if acc[j] == '9' {
				nines++
			}
		}
		total += nines
	}
	return total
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
