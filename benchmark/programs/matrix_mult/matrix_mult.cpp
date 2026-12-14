#include <cstdio>
#include <cmath>
#include <vector>
#include <chrono>
#include <cstdlib>

typedef std::vector<std::vector<double>> Matrix;

const int N = 300;
long long seed = 42;

double nextRandom() {
	seed = seed * 48271 % 2147483647;
	return seed / 2147483647.0;
}

Matrix randomMatrix() {
	Matrix m;
	for (int i = 0; i < N; i++) {
		std::vector<double> row;
		for (int j = 0; j < N; j++) {
			row.push_back(nextRandom());
		}
		m.push_back(row);
	}
	return m;
}

Matrix multiply(const Matrix& a, const Matrix& b) {
	Matrix c;
	for (int i = 0; i < N; i++) {
		std::vector<double> row;
		for (int j = 0; j < N; j++) {
			double s = 0.0;
			for (int k = 0; k < N; k++) {
				s += a[i][k] * b[k][j];
			}
			row.push_back(s);
		}
		c.push_back(row);
	}
	return c;
}

long long run() {
	seed = 42;
	Matrix a = randomMatrix();
	Matrix b = randomMatrix();
	Matrix c = multiply(a, b);
	double sum = 0.0;
	for (int i = 0; i < N; i++) {
		for (int j = 0; j < N; j++) {
			sum += c[i][j];
		}
	}
	return (long long) std::floor(sum * 1e6);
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
