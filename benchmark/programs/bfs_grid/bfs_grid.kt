@file:JvmName("Main")

const val W = 60
const val H = 60

fun bfs(grid: IntArray, dist: IntArray, queue: IntArray, start: Int): Long {
	for (i in 0 until W * H) {
		dist[i] = -1
	}
	var head = 0
	var tail = 0
	queue[tail] = start
	tail++
	dist[start] = 0
	var total = 0L
	while (head < tail) {
		val c = queue[head]
		head++
		val d = dist[c]
		total += d
		val x = c % W
		val y = c / W
		if (x > 0) {
			val n = c - 1
			if (grid[n] == 0 && dist[n] == -1) {
				dist[n] = d + 1
				queue[tail] = n
				tail++
			}
		}
		if (x < W - 1) {
			val n = c + 1
			if (grid[n] == 0 && dist[n] == -1) {
				dist[n] = d + 1
				queue[tail] = n
				tail++
			}
		}
		if (y > 0) {
			val n = c - W
			if (grid[n] == 0 && dist[n] == -1) {
				dist[n] = d + 1
				queue[tail] = n
				tail++
			}
		}
		if (y < H - 1) {
			val n = c + W
			if (grid[n] == 0 && dist[n] == -1) {
				dist[n] = d + 1
				queue[tail] = n
				tail++
			}
		}
	}
	return total
}

fun main() {
	var seed = 42L
	val grid = IntArray(W * H)
	val dist = IntArray(W * H)
	val queue = IntArray(W * H)
	for (i in 0 until W * H) {
		seed = seed * 48271 % 2147483647
		grid[i] = if (seed % 100 < 20) 1 else 0
		dist[i] = -1
	}
	var total = 0L
	for (s in 0 until W * H step 2) {
		if (grid[s] == 0) {
			total += bfs(grid, dist, queue, s)
		}
	}
	println(total)
}
