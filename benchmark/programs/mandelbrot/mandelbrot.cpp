#include <cstdio>
#include <chrono>
#include <cstdlib>
#include <vector>

long long run() {
	const int W = 600;
	const int H = 600;
	const int MAX_ITER = 50;
	long long inside = 0;
	long long total = 0;
	for (int y = 0; y < H; y++) {
		double ci = 2.0 * y / H - 1.0;
		for (int x = 0; x < W; x++) {
			double cr = 2.0 * x / W - 1.5;
			double zr = 0.0, zi = 0.0, tr = 0.0, ti = 0.0;
			int i = 0;
			while (i < MAX_ITER && tr + ti <= 4.0) {
				zi = 2.0 * zr * zi + ci;
				zr = tr - ti + cr;
				tr = zr * zr;
				ti = zi * zi;
				i++;
			}
			total += i;
			if (i == MAX_ITER) inside++;
		}
	}
	return inside * 100000000 + total;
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
