#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <vector>
#include <chrono>
#include <cstdlib>

int64_t run() {
	const int64_t n = 2000000;
	int64_t seed = 42;
	std::vector<int64_t> values;
	for (int64_t i = 0; i < n; i++) {
		seed = seed * 48271 % 2147483647;
		values.push_back(seed % 1000000);
	}
	std::sort(values.begin(), values.end());
	int64_t checksum = 0;
	for (int64_t i = 0; i < n; i++) {
		checksum += values[i] * (i % 1000);
	}
	return checksum;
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
