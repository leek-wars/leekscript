#include <cstdio>
#include <cstdint>
#include <vector>
#include <functional>
#include <algorithm>
#include <numeric>
#include <iterator>
#include <chrono>
#include <cstdlib>

std::function<int64_t(int64_t)> makeAdder(int64_t k) {
	return [k](int64_t x) { return x + k; };
}

int64_t run() {
	int n = 10000, iterations = 1500;
	int64_t seed = 42;
	std::vector<int64_t> data;
	for (int i = 0; i < n; i++) {
		seed = seed * 48271 % 2147483647;
		data.push_back(seed % 1000);
	}
	int64_t total = 0;
	for (int it = 0; it < iterations; it++) {
		auto add = makeAdder(it);
		std::vector<int64_t> mapped;
		std::transform(data.begin(), data.end(), std::back_inserter(mapped), [&](int64_t x) { return add(x) * 3; });
		std::vector<int64_t> filtered;
		std::copy_if(mapped.begin(), mapped.end(), std::back_inserter(filtered), [](int64_t x) { return x % 2 == 0; });
		total += std::accumulate(filtered.begin(), filtered.end(), (int64_t) 0, [](int64_t acc, int64_t x) { return acc + x; });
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
