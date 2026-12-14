package main

import (
	"fmt"
	"os"
	"strconv"
	"strings"
	"time"
)

const W = 60
const H = 60

func bfs(grid, dist, queue []int, start int) int {
	for i := 0; i < W*H; i++ {
		dist[i] = -1
	}
	head := 0
	tail := 0
	queue[tail] = start
	tail++
	dist[start] = 0
	total := 0
	for head < tail {
		c := queue[head]
		head++
		d := dist[c]
		total += d
		x := c % W
		y := c / W
		if x > 0 {
			n := c - 1
			if grid[n] == 0 && dist[n] == -1 {
				dist[n] = d + 1
				queue[tail] = n
				tail++
			}
		}
		if x < W-1 {
			n := c + 1
			if grid[n] == 0 && dist[n] == -1 {
				dist[n] = d + 1
				queue[tail] = n
				tail++
			}
		}
		if y > 0 {
			n := c - W
			if grid[n] == 0 && dist[n] == -1 {
				dist[n] = d + 1
				queue[tail] = n
				tail++
			}
		}
		if y < H-1 {
			n := c + W
			if grid[n] == 0 && dist[n] == -1 {
				dist[n] = d + 1
				queue[tail] = n
				tail++
			}
		}
	}
	return total
}

func run() int {
	seed := 42
	grid := make([]int, W*H)
	dist := make([]int, W*H)
	queue := make([]int, W*H)
	for i := 0; i < W*H; i++ {
		seed = seed * 48271 % 2147483647
		if seed%100 < 20 {
			grid[i] = 1
		}
		dist[i] = -1
	}
	total := 0
	for s := 0; s < W*H; s += 2 {
		if grid[s] == 0 {
			total += bfs(grid, dist, queue, s)
		}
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
