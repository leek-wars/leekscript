#include <cstdio>
#include <cstdint>
#include <vector>
#include <chrono>
#include <cstdlib>

int64_t fannkuch(int n) {
	std::vector<int> perm(n), perm1(n), count(n);
	for (int i = 0; i < n; i++) perm1[i] = i;
	int64_t maxFlips = 0;
	int64_t permCount = 0;
	int64_t checksum = 0;
	int r = n;
	while (true) {
		while (r != 1) {
			count[r - 1] = r;
			r--;
		}
		for (int i = 0; i < n; i++) perm[i] = perm1[i];
		int64_t flips = 0;
		int k = perm[0];
		while (k != 0) {
			int i = 0;
			int j = k;
			while (i < j) {
				int t = perm[i];
				perm[i] = perm[j];
				perm[j] = t;
				i++;
				j--;
			}
			flips++;
			k = perm[0];
		}
		if (flips > maxFlips) maxFlips = flips;
		if (permCount % 2 == 0) {
			checksum += flips;
		} else {
			checksum -= flips;
		}
		// permutation suivante
		while (true) {
			if (r == n) return checksum * 1000 + maxFlips;
			int perm0 = perm1[0];
			for (int i = 0; i < r; i++) perm1[i] = perm1[i + 1];
			perm1[r] = perm0;
			count[r]--;
			if (count[r] > 0) break;
			r++;
		}
		permCount++;
	}
}

int64_t run() {
	return fannkuch(10);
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
