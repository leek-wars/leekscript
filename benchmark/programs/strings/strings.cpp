#include <cstdint>
#include <cstdio>
#include <string>
#include <vector>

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

int main() {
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
	printf("%lld\n", (long long) total);
}
