using System;

public static class Program {
	const int N = 300;
	static long seed;

	static double NextRandom() {
		seed = seed * 48271 % 2147483647;
		return seed / 2147483647.0;
	}

	static double[][] RandomMatrix() {
		double[][] m = new double[N][];
		for (int i = 0; i < N; i++) {
			double[] row = new double[N];
			for (int j = 0; j < N; j++) {
				row[j] = NextRandom();
			}
			m[i] = row;
		}
		return m;
	}

	static double[][] Multiply(double[][] a, double[][] b) {
		double[][] c = new double[N][];
		for (int i = 0; i < N; i++) {
			double[] row = new double[N];
			for (int j = 0; j < N; j++) {
				double s = 0.0;
				for (int k = 0; k < N; k++) {
					s += a[i][k] * b[k][j];
				}
				row[j] = s;
			}
			c[i] = row;
		}
		return c;
	}

	public static void Main(string[] args) {
		seed = 42;
		double[][] a = RandomMatrix();
		double[][] b = RandomMatrix();
		double[][] c = Multiply(a, b);
		double sum = 0.0;
		for (int i = 0; i < N; i++) {
			for (int j = 0; j < N; j++) {
				sum += c[i][j];
			}
		}
		Console.WriteLine((long) Math.Floor(sum * 1e6));
	}
}
