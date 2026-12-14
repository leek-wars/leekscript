#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <vector>
#include <chrono>

const int64_t W = 50;
const int64_t H = 50;
const int64_t PAIRS = 8000;
const int64_t INF = 1000000000;

int64_t heapPush(std::vector<int64_t>& heap, int64_t size, int64_t key) {
	int64_t i = size;
	heap[i] = key;
	while (i > 0) {
		int64_t parent = (i - 1) / 2;
		if (heap[parent] <= heap[i]) break;
		int64_t tmp = heap[parent];
		heap[parent] = heap[i];
		heap[i] = tmp;
		i = parent;
	}
	return size + 1;
}

// Retire la racine : le dernier élément remonte à sa place et redescend. Rend la nouvelle taille.
int64_t heapPop(std::vector<int64_t>& heap, int64_t size) {
	size--;
	heap[0] = heap[size];
	int64_t i = 0;
	while (true) {
		int64_t left = 2 * i + 1;
		int64_t right = left + 1;
		int64_t smallest = i;
		if (left < size && heap[left] < heap[smallest]) smallest = left;
		if (right < size && heap[right] < heap[smallest]) smallest = right;
		if (smallest == i) break;
		int64_t tmp = heap[smallest];
		heap[smallest] = heap[i];
		heap[i] = tmp;
		i = smallest;
	}
	return size;
}

int64_t heuristic(int64_t c, int64_t goal) {
	return std::llabs(c % W - goal % W) + std::llabs(c / W - goal / W);
}

int64_t astar(const std::vector<int64_t>& grid, std::vector<int64_t>& g, std::vector<int64_t>& closed, std::vector<int64_t>& heap, int64_t start, int64_t goal) {
	for (int64_t i = 0; i < W * H; i++) {
		g[i] = INF;
		closed[i] = 0;
	}
	int64_t size = 0;
	g[start] = 0;
	size = heapPush(heap, size, heuristic(start, goal) * 4096 + start);
	while (size > 0) {
		int64_t key = heap[0];
		size = heapPop(heap, size);
		int64_t c = key % 4096;
		if (c == goal) return g[c];
		if (closed[c] == 1) continue;
		closed[c] = 1;
		int64_t x = c % W;
		int64_t y = c / W;
		int64_t ng = g[c] + 1;
		if (x > 0) {
			int64_t n = c - 1;
			if (grid[n] == 0 && closed[n] == 0 && ng < g[n]) {
				g[n] = ng;
				size = heapPush(heap, size, (ng + heuristic(n, goal)) * 4096 + n);
			}
		}
		if (x < W - 1) {
			int64_t n = c + 1;
			if (grid[n] == 0 && closed[n] == 0 && ng < g[n]) {
				g[n] = ng;
				size = heapPush(heap, size, (ng + heuristic(n, goal)) * 4096 + n);
			}
		}
		if (y > 0) {
			int64_t n = c - W;
			if (grid[n] == 0 && closed[n] == 0 && ng < g[n]) {
				g[n] = ng;
				size = heapPush(heap, size, (ng + heuristic(n, goal)) * 4096 + n);
			}
		}
		if (y < H - 1) {
			int64_t n = c + W;
			if (grid[n] == 0 && closed[n] == 0 && ng < g[n]) {
				g[n] = ng;
				size = heapPush(heap, size, (ng + heuristic(n, goal)) * 4096 + n);
			}
		}
	}
	return -1;
}

int64_t run() {
	int64_t seed = 42;
	std::vector<int64_t> grid, g, closed, heap;
	for (int64_t i = 0; i < W * H; i++) {
		seed = seed * 48271 % 2147483647;
		grid.push_back(seed % 100 < 20 ? 1 : 0);
		g.push_back(INF);
		closed.push_back(0);
	}
	for (int64_t i = 0; i < 4 * W * H; i++) {
		heap.push_back(0);
	}
	int64_t total = 0;
	for (int64_t p = 0; p < PAIRS; p++) {
		seed = seed * 48271 % 2147483647;
		int64_t start = seed % (W * H);
		seed = seed * 48271 % 2147483647;
		int64_t goal = seed % (W * H);
		if (grid[start] == 0 && grid[goal] == 0) {
			total += astar(grid, g, closed, heap, start, goal);
		}
	}
	return total;
}

// Lanceur du banc : LSBENCH_RUNS appels de run() dans le même processus, chacun chronométré (temps en ns sur stderr)
int main() {
	const char* env = std::getenv("LSBENCH_RUNS");
	long runs = env && *env ? std::strtol(env, nullptr, 10) : 1;
	if (runs < 1) runs = 1;
	// run est appelée à travers un pointeur volatile : le compilateur ne peut pas réutiliser le résultat d'un appel précédent
	decltype(run()) (* volatile call)() = run;
	std::vector<long long> times;
	long long result = 0;
	for (long i = 0; i < runs; i++) {
		auto t0 = std::chrono::steady_clock::now();
		long long r = (long long) call();
		times.push_back(std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now() - t0).count());
		if (i == 0) {
			result = r;
		} else if (r != result) {
			std::fprintf(stderr, "résultat différent à l'appel %ld : %lld au lieu de %lld\n", i + 1, r, result);
			return 1;
		}
	}
	std::printf("%lld\n", result);
	std::fprintf(stderr, "{\"times_ns\":[");
	for (size_t i = 0; i < times.size(); i++) std::fprintf(stderr, i ? ",%lld" : "%lld", times[i]);
	std::fprintf(stderr, "]}\n");
	return 0;
}
