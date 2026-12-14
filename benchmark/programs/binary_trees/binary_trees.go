package main

import (
	"fmt"
	"os"
	"strconv"
	"strings"
	"time"
)

type Node struct {
	left, right *Node
}

func makeTree(d int) *Node {
	if d == 0 {
		return &Node{nil, nil}
	}
	return &Node{makeTree(d - 1), makeTree(d - 1)}
}

func check(n *Node) int {
	if n.left == nil {
		return 1
	}
	return 1 + check(n.left) + check(n.right)
}

func run() int {
	minDepth, maxDepth := 4, 16
	total := check(makeTree(maxDepth + 1))
	longLived := makeTree(maxDepth)
	for d := minDepth; d <= maxDepth; d += 2 {
		iterations := 1 << (maxDepth - d + minDepth)
		c := 0
		for i := 0; i < iterations; i++ {
			c += check(makeTree(d))
		}
		total += c
	}
	total += check(longLived)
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
