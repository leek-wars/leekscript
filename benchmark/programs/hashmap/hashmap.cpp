#include <cstdio>
#include <cstdint>
#include <string>
#include <unordered_map>
#include <chrono>
#include <cstdlib>
#include <vector>

int64_t run() {
	int n = 1500000;
	int64_t seed = 42;
	std::unordered_map<int64_t, int64_t> ints;
	for (int i = 0; i < n; i++) {
		seed = seed * 48271 % 2147483647;
		ints[seed] = i;
	}
	int64_t sum = 0;
	seed = 42;
	for (int i = 0; i < n; i++) {
		seed = seed * 48271 % 2147483647;
		sum += ints.at(seed);
		if (ints.contains(i)) sum += 1;
	}

	std::unordered_map<std::string, int64_t> words;
	int64_t distinct = 0;
	for (int i = 0; i < n; i++) {
		seed = seed * 48271 % 2147483647;
		std::string w = "w" + std::to_string(seed % 20000);
		auto it = words.find(w);
		if (it == words.end()) {
			words.emplace(w, 1);
			distinct++;
		} else {
			it->second += 1;
		}
	}
	for (int i = 0; i < 1000; i++) {
		auto it = words.find("w" + std::to_string(i));
		if (it != words.end()) sum += it->second * i;
	}
	return sum + distinct;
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
