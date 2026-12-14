#include <cstdio>
#include <cstdint>
#include <cmath>
#include <vector>
#include <chrono>
#include <cstdlib>

class Vec2 {
public:
	double x, y;
	Vec2(double x, double y) : x(x), y(y) {}
	Vec2 add(const Vec2& o) const { return Vec2(x + o.x, y + o.y); }
	Vec2 scale(double k) const { return Vec2(x * k, y * k); }
	double length() const { return std::sqrt(x * x + y * y); }
};

long long run() {
	int n = 1000, steps = 3000;
	int64_t seed = 42;
	std::vector<Vec2> positions, velocities;
	for (int i = 0; i < n; i++) {
		positions.emplace_back(i % 10, i / 10);
		seed = seed * 48271 % 2147483647;
		double vx = (double) (seed % 2001 - 1000) / 1000;
		seed = seed * 48271 % 2147483647;
		double vy = (double) (seed % 2001 - 1000) / 1000;
		velocities.emplace_back(vx, vy);
	}
	for (int s = 0; s < steps; s++) {
		for (int i = 0; i < n; i++) {
			positions[i] = positions[i].add(velocities[i].scale(0.5));
			if (positions[i].length() > 100) {
				velocities[i] = velocities[i].scale(-1);
			}
		}
	}
	double total = 0;
	for (int i = 0; i < n; i++) total += positions[i].length();
	return (long long) std::floor(total * 1000);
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
