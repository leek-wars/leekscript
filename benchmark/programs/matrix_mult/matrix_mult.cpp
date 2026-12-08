#include <cstdio>
#include <cmath>
#include <vector>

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

int main() {
	Matrix a = randomMatrix();
	Matrix b = randomMatrix();
	Matrix c = multiply(a, b);
	double sum = 0.0;
	for (int i = 0; i < N; i++) {
		for (int j = 0; j < N; j++) {
			sum += c[i][j];
		}
	}
	printf("%lld\n", (long long) std::floor(sum * 1e6));
}
