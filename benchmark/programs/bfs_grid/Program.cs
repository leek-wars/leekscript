using System;

public static class Program {
	const int W = 60;
	const int H = 60;

	static long Bfs(int[] grid, int[] dist, int[] queue, int start) {
		for (int i = 0; i < W * H; i++) {
			dist[i] = -1;
		}
		int head = 0;
		int tail = 0;
		queue[tail] = start;
		tail++;
		dist[start] = 0;
		long total = 0;
		while (head < tail) {
			int c = queue[head];
			head++;
			int d = dist[c];
			total += d;
			int x = c % W;
			int y = c / W;
			if (x > 0) {
				int n = c - 1;
				if (grid[n] == 0 && dist[n] == -1) {
					dist[n] = d + 1;
					queue[tail] = n;
					tail++;
				}
			}
			if (x < W - 1) {
				int n = c + 1;
				if (grid[n] == 0 && dist[n] == -1) {
					dist[n] = d + 1;
					queue[tail] = n;
					tail++;
				}
			}
			if (y > 0) {
				int n = c - W;
				if (grid[n] == 0 && dist[n] == -1) {
					dist[n] = d + 1;
					queue[tail] = n;
					tail++;
				}
			}
			if (y < H - 1) {
				int n = c + W;
				if (grid[n] == 0 && dist[n] == -1) {
					dist[n] = d + 1;
					queue[tail] = n;
					tail++;
				}
			}
		}
		return total;
	}

	public static void Main(string[] args) {
		long seed = 42;
		int[] grid = new int[W * H];
		int[] dist = new int[W * H];
		int[] queue = new int[W * H];
		for (int i = 0; i < W * H; i++) {
			seed = seed * 48271 % 2147483647;
			grid[i] = seed % 100 < 20 ? 1 : 0;
			dist[i] = -1;
		}
		long total = 0;
		for (int s = 0; s < W * H; s += 2) {
			if (grid[s] == 0) {
				total += Bfs(grid, dist, queue, s);
			}
		}
		Console.WriteLine(total);
	}
}
