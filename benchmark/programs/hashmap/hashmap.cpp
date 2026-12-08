#include <cstdio>
#include <cstdint>
#include <string>
#include <unordered_map>

int main() {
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
	printf("%lld\n", (long long) (sum + distinct));
}
