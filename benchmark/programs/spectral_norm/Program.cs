using System;

public static class Program {
	const int N = 500;

	static double A(long i, long j) {
		return 1.0 / ((i + j) * (i + j + 1) / 2 + i + 1);
	}

	// A * v
	static double[] MultAv(double[] v) {
		double[] output = new double[N];
		for (int i = 0; i < N; i++) {
			double s = 0.0;
			for (int j = 0; j < N; j++) {
				s += A(i, j) * v[j];
			}
			output[i] = s;
		}
		return output;
	}

	// transposée(A) * v
	static double[] MultAtv(double[] v) {
		double[] output = new double[N];
		for (int i = 0; i < N; i++) {
			double s = 0.0;
			for (int j = 0; j < N; j++) {
				s += A(j, i) * v[j];
			}
			output[i] = s;
		}
		return output;
	}

	static double[] MultAtAv(double[] v) {
		return MultAtv(MultAv(v));
	}

	public static void Main(string[] args) {
		double[] u = new double[N];
		for (int i = 0; i < N; i++) {
			u[i] = 1.0;
		}
		double[] v = null;
		for (int k = 0; k < 10; k++) {
			v = MultAtAv(u);
			u = MultAtAv(v);
		}
		double vBv = 0.0, vv = 0.0;
		for (int i = 0; i < N; i++) {
			vBv += u[i] * v[i];
			vv += v[i] * v[i];
		}
		Console.WriteLine((long) Math.Floor(Math.Sqrt(vBv / vv) * 1e12));
	}
}
