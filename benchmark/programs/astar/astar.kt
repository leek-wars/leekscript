@file:JvmName("Main")

import kotlin.math.abs

const val W = 50
const val H = 50
const val PAIRS = 8000
const val INF = 1000000000

fun heapPush(heap: IntArray, size: Int, key: Int): Int {
	var i = size
	heap[i] = key
	while (i > 0) {
		val parent = (i - 1) / 2
		if (heap[parent] <= heap[i]) break
		val tmp = heap[parent]
		heap[parent] = heap[i]
		heap[i] = tmp
		i = parent
	}
	return size + 1
}

// Retire la racine : le dernier élément remonte à sa place et redescend. Rend la nouvelle taille.
fun heapPop(heap: IntArray, size: Int): Int {
	val last = size - 1
	heap[0] = heap[last]
	var i = 0
	while (true) {
		val left = 2 * i + 1
		val right = left + 1
		var smallest = i
		if (left < last && heap[left] < heap[smallest]) smallest = left
		if (right < last && heap[right] < heap[smallest]) smallest = right
		if (smallest == i) break
		val tmp = heap[smallest]
		heap[smallest] = heap[i]
		heap[i] = tmp
		i = smallest
	}
	return last
}

fun heuristic(c: Int, goal: Int): Int {
	return abs(c % W - goal % W) + abs(c / W - goal / W)
}

fun astar(grid: IntArray, g: IntArray, closed: IntArray, heap: IntArray, start: Int, goal: Int): Int {
	for (i in 0 until W * H) {
		g[i] = INF
		closed[i] = 0
	}
	var size = 0
	g[start] = 0
	size = heapPush(heap, size, heuristic(start, goal) * 4096 + start)
	while (size > 0) {
		val key = heap[0]
		size = heapPop(heap, size)
		val c = key % 4096
		if (c == goal) return g[c]
		if (closed[c] == 1) continue
		closed[c] = 1
		val x = c % W
		val y = c / W
		val ng = g[c] + 1
		if (x > 0) {
			val n = c - 1
			if (grid[n] == 0 && closed[n] == 0 && ng < g[n]) {
				g[n] = ng
				size = heapPush(heap, size, (ng + heuristic(n, goal)) * 4096 + n)
			}
		}
		if (x < W - 1) {
			val n = c + 1
			if (grid[n] == 0 && closed[n] == 0 && ng < g[n]) {
				g[n] = ng
				size = heapPush(heap, size, (ng + heuristic(n, goal)) * 4096 + n)
			}
		}
		if (y > 0) {
			val n = c - W
			if (grid[n] == 0 && closed[n] == 0 && ng < g[n]) {
				g[n] = ng
				size = heapPush(heap, size, (ng + heuristic(n, goal)) * 4096 + n)
			}
		}
		if (y < H - 1) {
			val n = c + W
			if (grid[n] == 0 && closed[n] == 0 && ng < g[n]) {
				g[n] = ng
				size = heapPush(heap, size, (ng + heuristic(n, goal)) * 4096 + n)
			}
		}
	}
	return -1
}

fun main() {
	var seed = 42L
	val grid = IntArray(W * H)
	val g = IntArray(W * H)
	val closed = IntArray(W * H)
	val heap = IntArray(4 * W * H)
	for (i in 0 until W * H) {
		seed = seed * 48271 % 2147483647
		grid[i] = if (seed % 100 < 20) 1 else 0
		g[i] = INF
	}
	var total = 0L
	for (p in 0 until PAIRS) {
		seed = seed * 48271 % 2147483647
		val start = (seed % (W * H)).toInt()
		seed = seed * 48271 % 2147483647
		val goal = (seed % (W * H)).toInt()
		if (grid[start] == 0 && grid[goal] == 0) {
			total += astar(grid, g, closed, heap, start, goal)
		}
	}
	println(total)
}
