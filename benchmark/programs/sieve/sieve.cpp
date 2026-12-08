#include <cstdio>
#include <cstdint>
#include <vector>

int64_t sieve(int64_t n) {
	std::vector<bool> isPrime(n + 1, true);
	isPrime[0] = false;
	isPrime[1] = false;
	for (int64_t i = 2; i * i <= n; i++) {
		if (isPrime[i]) {
			for (int64_t j = i * i; j <= n; j += i) {
				isPrime[j] = false;
			}
		}
	}
	int64_t count = 0;
	for (int64_t k = 0; k <= n; k++) {
		if (isPrime[k]) count++;
	}
	return count;
}

int main() {
	printf("%lld\n", (long long) sieve(10000000));
}
