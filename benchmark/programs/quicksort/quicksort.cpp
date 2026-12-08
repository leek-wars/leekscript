#include <cstdio>
#include <cstdint>
#include <vector>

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

int main() {
	printf("%lld\n", (long long) run(1000000));
}
