package main

import (
	"fmt"
	"os"
	"strconv"
	"strings"
	"time"
)

// Go n'a pas de map/filter/reduce dans sa bibliothèque standard : ce sont les fonctions habituelles.
func mapSlice[T, U any](s []T, f func(T) U) []U {
	var r []U
	for _, v := range s {
		r = append(r, f(v))
	}
	return r
}

func filter[T any](s []T, f func(T) bool) []T {
	var r []T
	for _, v := range s {
		if f(v) {
			r = append(r, v)
		}
	}
	return r
}

func reduce[T, A any](s []T, f func(A, T) A, init A) A {
	acc := init
	for _, v := range s {
		acc = f(acc, v)
	}
	return acc
}

func makeAdder(k int) func(int) int {
	return func(x int) int { return x + k }
}

func run() int {
	n, iterations := 10000, 1500
	seed := 42
	var data []int
	for i := 0; i < n; i++ {
		seed = seed * 48271 % 2147483647
		data = append(data, seed%1000)
	}
	total := 0
	for it := 0; it < iterations; it++ {
		add := makeAdder(it)
		mapped := mapSlice(data, func(x int) int { return add(x) * 3 })
		filtered := filter(mapped, func(x int) bool { return x%2 == 0 })
		total += reduce(filtered, func(acc, x int) int { return acc + x }, 0)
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
