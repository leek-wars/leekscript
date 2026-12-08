#include <cstdio>
#include <cstdint>

int64_t collatz(int64_t limit) {
	int64_t bestStart = 0;
	int64_t bestLength = 0;
	for (int64_t start = 1; start < limit; start++) {
		int64_t n = start;
		int64_t length = 1;
		while (n != 1) {
			if (n % 2 == 0) {
				n = n / 2;
			} else {
				n = 3 * n + 1;
			}
			length++;
		}
		if (length > bestLength) {
			bestLength = length;
			bestStart = start;
		}
	}
	return bestStart * 1000 + bestLength;
}

int main() {
	printf("%lld\n", (long long) collatz(300000));
}
