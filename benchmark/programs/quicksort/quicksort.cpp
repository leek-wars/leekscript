#include <cstdio>
#include <cstdint>
#include <vector>
#include <chrono>
#include <cstdlib>

void quicksort(std::vector<int64_t>& a, int64_t lo, int64_t hi) {
	int64_t i = lo;
	int64_t j = hi;
	int64_t p = a[(lo + hi) / 2];
	while (i <= j) {
		while (a[i] < p) i++;
		while (a[j] > p) j--;
		if (i <= j) {
			int64_t t = a[i];
			a[i] = a[j];
			a[j] = t;
			i++;
			j--;
		}
	}
	if (lo < j) quicksort(a, lo, j);
	if (i < hi) quicksort(a, i, hi);
}

int64_t run(int64_t n) {
	std::vector<int64_t> a;
	int64_t seed = 42;
	for (int64_t k = 0; k < n; k++) {
		seed = seed * 48271 % 2147483647;
		a.push_back(seed);
	}
	quicksort(a, 0, n - 1);
	int64_t s = 0;
	for (int64_t k = 0; k < n; k++) {
		s = (s * 31 + a[k]) % 1000000007;
	}
	return s;
}

int64_t run() {
	return run(1000000);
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
