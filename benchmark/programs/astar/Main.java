public class Main {
	static final int W = 50;
	static final int H = 50;
	static final int PAIRS = 8000;
	static final int INF = 1000000000;

	static int heapPush(int[] heap, int size, int key) {
		int i = size;
		heap[i] = key;
		while (i > 0) {
			int parent = (i - 1) / 2;
			if (heap[parent] <= heap[i]) break;
			int tmp = heap[parent];
			heap[parent] = heap[i];
			heap[i] = tmp;
			i = parent;
		}
		return size + 1;
	}

	// Retire la racine : le dernier élément remonte à sa place et redescend. Rend la nouvelle taille.
	static int heapPop(int[] heap, int size) {
		size--;
		heap[0] = heap[size];
		int i = 0;
		while (true) {
			int left = 2 * i + 1;
			int right = left + 1;
			int smallest = i;
			if (left < size && heap[left] < heap[smallest]) smallest = left;
			if (right < size && heap[right] < heap[smallest]) smallest = right;
			if (smallest == i) break;
			int tmp = heap[smallest];
			heap[smallest] = heap[i];
			heap[i] = tmp;
			i = smallest;
		}
		return size;
	}

	static int heuristic(int c, int goal) {
		return Math.abs(c % W - goal % W) + Math.abs(c / W - goal / W);
	}

	static int astar(int[] grid, int[] g, int[] closed, int[] heap, int start, int goal) {
		for (int i = 0; i < W * H; i++) {
			g[i] = INF;
			closed[i] = 0;
		}
		int size = 0;
		g[start] = 0;
		size = heapPush(heap, size, heuristic(start, goal) * 4096 + start);
		while (size > 0) {
			int key = heap[0];
			size = heapPop(heap, size);
			int c = key % 4096;
			if (c == goal) return g[c];
			if (closed[c] == 1) continue;
			closed[c] = 1;
			int x = c % W;
			int y = c / W;
			int ng = g[c] + 1;
			if (x > 0) {
				int n = c - 1;
				if (grid[n] == 0 && closed[n] == 0 && ng < g[n]) {
					g[n] = ng;
					size = heapPush(heap, size, (ng + heuristic(n, goal)) * 4096 + n);
				}
			}
			if (x < W - 1) {
				int n = c + 1;
				if (grid[n] == 0 && closed[n] == 0 && ng < g[n]) {
					g[n] = ng;
					size = heapPush(heap, size, (ng + heuristic(n, goal)) * 4096 + n);
				}
			}
			if (y > 0) {
				int n = c - W;
				if (grid[n] == 0 && closed[n] == 0 && ng < g[n]) {
					g[n] = ng;
					size = heapPush(heap, size, (ng + heuristic(n, goal)) * 4096 + n);
				}
			}
			if (y < H - 1) {
				int n = c + W;
				if (grid[n] == 0 && closed[n] == 0 && ng < g[n]) {
					g[n] = ng;
					size = heapPush(heap, size, (ng + heuristic(n, goal)) * 4096 + n);
				}
			}
		}
		return -1;
	}

	public static void main(String[] args) {
		long seed = 42;
		int[] grid = new int[W * H];
		int[] g = new int[W * H];
		int[] closed = new int[W * H];
		int[] heap = new int[4 * W * H];
		for (int i = 0; i < W * H; i++) {
			seed = seed * 48271 % 2147483647;
			grid[i] = seed % 100 < 20 ? 1 : 0;
			g[i] = INF;
		}
		long total = 0;
		for (int p = 0; p < PAIRS; p++) {
			seed = seed * 48271 % 2147483647;
			int start = (int) (seed % (W * H));
			seed = seed * 48271 % 2147483647;
			int goal = (int) (seed % (W * H));
			if (grid[start] == 0 && grid[goal] == 0) {
				total += astar(grid, g, closed, heap, start, goal);
			}
		}
		System.out.println(total);
	}
}
