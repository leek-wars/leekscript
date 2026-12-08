#include <cstdio>
#include <cstdint>
#include <vector>
#include <functional>
#include <algorithm>
#include <numeric>
#include <iterator>

std::function<int64_t(int64_t)> makeAdder(int64_t k) {
	return [k](int64_t x) { return x + k; };
}

int main() {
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
	printf("%lld\n", (long long) total);
}
