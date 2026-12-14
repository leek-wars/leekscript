package main

import (
	"fmt"
	"os"
	"strconv"
	"strings"
	"time"
)

const W = 50
const H = 50
const PAIRS = 8000
const INF = 1000000000

func abs(x int) int {
	if x < 0 {
		return -x
	}
	return x
}

func heapPush(heap []int, size, key int) int {
	i := size
	heap[i] = key
	for i > 0 {
		parent := (i - 1) / 2
		if heap[parent] <= heap[i] {
			break
		}
		heap[parent], heap[i] = heap[i], heap[parent]
		i = parent
	}
	return size + 1
}

// Retire la racine : le dernier élément remonte à sa place et redescend. Rend la nouvelle taille.
func heapPop(heap []int, size int) int {
	size--
	heap[0] = heap[size]
	i := 0
	for {
		left := 2*i + 1
		right := left + 1
		smallest := i
		if left < size && heap[left] < heap[smallest] {
			smallest = left
		}
		if right < size && heap[right] < heap[smallest] {
			smallest = right
		}
		if smallest == i {
			break
		}
		heap[smallest], heap[i] = heap[i], heap[smallest]
		i = smallest
	}
	return size
}

func heuristic(c, goal int) int {
	return abs(c%W-goal%W) + abs(c/W-goal/W)
}

func astar(grid, g, closed, heap []int, start, goal int) int {
	for i := 0; i < W*H; i++ {
		g[i] = INF
		closed[i] = 0
	}
	size := 0
	g[start] = 0
	size = heapPush(heap, size, heuristic(start, goal)*4096+start)
	for size > 0 {
		key := heap[0]
		size = heapPop(heap, size)
		c := key % 4096
		if c == goal {
			return g[c]
		}
		if closed[c] == 1 {
			continue
		}
		closed[c] = 1
		x := c % W
		y := c / W
		ng := g[c] + 1
		if x > 0 {
			n := c - 1
			if grid[n] == 0 && closed[n] == 0 && ng < g[n] {
				g[n] = ng
				size = heapPush(heap, size, (ng+heuristic(n, goal))*4096+n)
			}
		}
		if x < W-1 {
			n := c + 1
			if grid[n] == 0 && closed[n] == 0 && ng < g[n] {
				g[n] = ng
				size = heapPush(heap, size, (ng+heuristic(n, goal))*4096+n)
			}
		}
		if y > 0 {
			n := c - W
			if grid[n] == 0 && closed[n] == 0 && ng < g[n] {
				g[n] = ng
				size = heapPush(heap, size, (ng+heuristic(n, goal))*4096+n)
			}
		}
		if y < H-1 {
			n := c + W
			if grid[n] == 0 && closed[n] == 0 && ng < g[n] {
				g[n] = ng
				size = heapPush(heap, size, (ng+heuristic(n, goal))*4096+n)
			}
		}
	}
	return -1
}

func run() int {
	seed := 42
	grid := make([]int, W*H)
	g := make([]int, W*H)
	closed := make([]int, W*H)
	heap := make([]int, 4*W*H)
	for i := 0; i < W*H; i++ {
		seed = seed * 48271 % 2147483647
		if seed%100 < 20 {
			grid[i] = 1
		}
		g[i] = INF
	}
	total := 0
	for p := 0; p < PAIRS; p++ {
		seed = seed * 48271 % 2147483647
		start := seed % (W * H)
		seed = seed * 48271 % 2147483647
		goal := seed % (W * H)
		if grid[start] == 0 && grid[goal] == 0 {
			total += astar(grid, g, closed, heap, start, goal)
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
