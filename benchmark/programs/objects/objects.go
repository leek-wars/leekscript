package main

import (
	"fmt"
	"math"
	"os"
	"strconv"
	"strings"
	"time"
)

type Vec2 struct {
	x, y float64
}

func (v Vec2) add(o Vec2) Vec2      { return Vec2{v.x + o.x, v.y + o.y} }
func (v Vec2) scale(k float64) Vec2 { return Vec2{v.x * k, v.y * k} }
func (v Vec2) length() float64      { return math.Sqrt(v.x*v.x + v.y*v.y) }

func run() int64 {
	n, steps := 1000, 3000
	seed := 42
	var positions, velocities []Vec2
	for i := 0; i < n; i++ {
		positions = append(positions, Vec2{float64(i % 10), float64(i / 10)})
		seed = seed * 48271 % 2147483647
		vx := float64(seed%2001-1000) / 1000
		seed = seed * 48271 % 2147483647
		vy := float64(seed%2001-1000) / 1000
		velocities = append(velocities, Vec2{vx, vy})
	}
	for s := 0; s < steps; s++ {
		for i := 0; i < n; i++ {
			positions[i] = positions[i].add(velocities[i].scale(0.5))
			if positions[i].length() > 100 {
				velocities[i] = velocities[i].scale(-1)
			}
		}
	}
	total := 0.0
	for i := 0; i < n; i++ {
		total += positions[i].length()
	}
	return int64(math.Floor(total * 1000))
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
