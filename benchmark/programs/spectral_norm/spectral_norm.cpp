#include <cstdio>
#include <cmath>
#include <vector>
#include <chrono>
#include <cstdlib>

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

long long run() {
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
	return (long long) std::floor(std::sqrt(vBv / vv) * 1e12);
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
