#include <cstdint>
#include <cstdio>
#include <vector>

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

int main() {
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
	printf("%lld\n", (long long) total);
}
