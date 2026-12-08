#include <cstdio>
#include <cstdint>
#include <cmath>
#include <vector>

class Vec2 {
public:
	double x, y;
	Vec2(double x, double y) : x(x), y(y) {}
	Vec2 add(const Vec2& o) const { return Vec2(x + o.x, y + o.y); }
	Vec2 scale(double k) const { return Vec2(x * k, y * k); }
	double length() const { return std::sqrt(x * x + y * y); }
};

int main() {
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
	printf("%lld\n", (long long) std::floor(total * 1000));
}
