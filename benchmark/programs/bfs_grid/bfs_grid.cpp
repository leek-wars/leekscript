#include <cstdint>
#include <cstdio>
#include <vector>
#include <chrono>
#include <cstdlib>

const int64_t W = 60;
const int64_t H = 60;

int64_t bfs(const std::vector<int64_t>& grid, std::vector<int64_t>& dist, std::vector<int64_t>& queue, int64_t start) {
	for (int64_t i = 0; i < W * H; i++) {
		dist[i] = -1;
	}
	int64_t head = 0;
	int64_t tail = 0;
	queue[tail] = start;
	tail++;
	dist[start] = 0;
	int64_t total = 0;
	while (head < tail) {
		int64_t c = queue[head];
		head++;
		int64_t d = dist[c];
		total += d;
		int64_t x = c % W;
		int64_t y = c / W;
		if (x > 0) {
			int64_t n = c - 1;
			if (grid[n] == 0 && dist[n] == -1) {
				dist[n] = d + 1;
				queue[tail] = n;
				tail++;
			}
		}
		if (x < W - 1) {
			int64_t n = c + 1;
			if (grid[n] == 0 && dist[n] == -1) {
				dist[n] = d + 1;
				queue[tail] = n;
				tail++;
			}
		}
		if (y > 0) {
			int64_t n = c - W;
			if (grid[n] == 0 && dist[n] == -1) {
				dist[n] = d + 1;
				queue[tail] = n;
				tail++;
			}
		}
		if (y < H - 1) {
			int64_t n = c + W;
			if (grid[n] == 0 && dist[n] == -1) {
				dist[n] = d + 1;
				queue[tail] = n;
				tail++;
			}
		}
	}
	return total;
}

int64_t run() {
	int64_t seed = 42;
	std::vector<int64_t> grid, dist, queue;
	for (int64_t i = 0; i < W * H; i++) {
		seed = seed * 48271 % 2147483647;
		grid.push_back(seed % 100 < 20 ? 1 : 0);
		dist.push_back(-1);
		queue.push_back(0);
	}
	int64_t total = 0;
	for (int64_t s = 0; s < W * H; s += 2) {
		if (grid[s] == 0) {
			total += bfs(grid, dist, queue, s);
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
