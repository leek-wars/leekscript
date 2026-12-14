#include <cstdint>
#include <cstdio>
#include <string>
#include <vector>
#include <chrono>
#include <cstdlib>

std::string join(const std::vector<std::string>& parts, const std::string& sep) {
	std::string r;
	for (size_t i = 0; i < parts.size(); i++) {
		if (i > 0) r += sep;
		r += parts[i];
	}
	return r;
}

std::string replace(const std::string& s, const std::string& search, const std::string& by) {
	std::string r;
	size_t pos = 0;
	while (true) {
		size_t k = s.find(search, pos);
		if (k == std::string::npos) break;
		r.append(s, pos, k - pos);
		r += by;
		pos = k + search.size();
	}
	r.append(s, pos, std::string::npos);
	return r;
}

std::vector<std::string> split(const std::string& s, const std::string& sep) {
	std::vector<std::string> r;
	size_t pos = 0;
	while (true) {
		size_t k = s.find(sep, pos);
		if (k == std::string::npos) break;
		r.push_back(s.substr(pos, k - pos));
		pos = k + sep.size();
	}
	r.push_back(s.substr(pos));
	return r;
}

int64_t run() {
	const int64_t ROUNDS = 15000;
	int64_t seed = 42;
	int64_t total = 0;
	for (int64_t r = 0; r < ROUNDS; r++) {
		std::vector<std::string> parts;
		for (int i = 0; i < 200; i++) {
			seed = seed * 48271 % 2147483647;
			parts.push_back("w" + std::to_string(seed % 1000));
		}
		std::string s = join(parts, ",");
		total += s.size();
		std::string s2 = replace(s, "w1", "X");
		total += s2.size();
		std::vector<std::string> pieces = split(s2, ",");
		total += pieces.size();
		size_t k = s2.find("X5");
		total += k == std::string::npos ? -1 : (int64_t) k;
		std::string acc = "";
		for (const std::string& p : pieces) {
			if (p.size() > 2) {
				acc += p;
			}
		}
		total += acc.size();
		int64_t nines = 0;
		size_t len = acc.size();
		for (size_t j = 0; j < len; j++) {
			if (acc[j] == '9') {
				nines++;
			}
		}
		total += nines;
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
