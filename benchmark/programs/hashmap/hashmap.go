package main

import (
	"fmt"
	"os"
	"strconv"
	"strings"
	"time"
)

func run() int {
	n := 1500000
	seed := 42
	ints := map[int]int{}
	for i := 0; i < n; i++ {
		seed = seed * 48271 % 2147483647
		ints[seed] = i
	}
	sum := 0
	seed = 42
	for i := 0; i < n; i++ {
		seed = seed * 48271 % 2147483647
		sum += ints[seed]
		if _, ok := ints[i]; ok {
			sum += 1
		}
	}

	words := map[string]int{}
	distinct := 0
	for i := 0; i < n; i++ {
		seed = seed * 48271 % 2147483647
		w := "w" + strconv.Itoa(seed%20000)
		c, ok := words[w]
		if !ok {
			words[w] = 1
			distinct++
		} else {
			words[w] = c + 1
		}
	}
	for i := 0; i < 1000; i++ {
		if c, ok := words["w"+strconv.Itoa(i)]; ok {
			sum += c * i
		}
	}
	return sum + distinct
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
