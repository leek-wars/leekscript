#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <vector>

int main() {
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
	printf("%lld\n", (long long) checksum);
}
