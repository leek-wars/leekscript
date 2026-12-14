#include <cstdio>
#include <cstdint>
#include <memory>
#include <chrono>
#include <cstdlib>
#include <vector>

struct Node {
	std::unique_ptr<Node> left, right;
};

std::unique_ptr<Node> make(int d) {
	auto n = std::make_unique<Node>();
	if (d > 0) {
		n->left = make(d - 1);
		n->right = make(d - 1);
	}
	return n;
}

int64_t check(const Node* n) {
	if (!n->left) return 1;
	return 1 + check(n->left.get()) + check(n->right.get());
}

int64_t run() {
	int minDepth = 4, maxDepth = 16;
	int64_t total = check(make(maxDepth + 1).get());
	auto longLived = make(maxDepth);
	for (int d = minDepth; d <= maxDepth; d += 2) {
		int iterations = 1 << (maxDepth - d + minDepth);
		int64_t c = 0;
		for (int i = 0; i < iterations; i++) {
			c += check(make(d).get());
		}
		total += c;
	}
	total += check(longLived.get());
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
