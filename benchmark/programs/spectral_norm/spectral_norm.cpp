#include <cstdio>
#include <cmath>
#include <vector>

const int N = 500;

double a(long i, long j) {
	return 1.0 / ((i + j) * (i + j + 1) / 2 + i + 1);
}

// A * v
std::vector<double> multAv(const std::vector<double>& v) {
	std::vector<double> out;
	for (int i = 0; i < N; i++) {
		double s = 0.0;
		for (int j = 0; j < N; j++) {
			s += a(i, j) * v[j];
		}
		out.push_back(s);
	}
	return out;
}

// transposée(A) * v
std::vector<double> multAtv(const std::vector<double>& v) {
	std::vector<double> out;
	for (int i = 0; i < N; i++) {
		double s = 0.0;
		for (int j = 0; j < N; j++) {
			s += a(j, i) * v[j];
		}
		out.push_back(s);
	}
	return out;
}

std::vector<double> multAtAv(const std::vector<double>& v) {
	return multAtv(multAv(v));
}

int main() {
	std::vector<double> u(N, 1.0);
	std::vector<double> v;
	for (int k = 0; k < 10; k++) {
		v = multAtAv(u);
		u = multAtAv(v);
	}
	double vBv = 0.0, vv = 0.0;
	for (int i = 0; i < N; i++) {
		vBv += u[i] * v[i];
		vv += v[i] * v[i];
	}
	printf("%lld\n", (long long) std::floor(std::sqrt(vBv / vv) * 1e12));
}
