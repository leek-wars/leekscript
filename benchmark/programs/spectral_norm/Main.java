public class Main {
	static final int N = 500;

	static double a(long i, long j) {
		return 1.0 / ((i + j) * (i + j + 1) / 2 + i + 1);
	}

	// A * v
	static double[] multAv(double[] v) {
		double[] out = new double[N];
		for (int i = 0; i < N; i++) {
			double s = 0.0;
			for (int j = 0; j < N; j++) {
				s += a(i, j) * v[j];
			}
			out[i] = s;
		}
		return out;
	}

	// transposée(A) * v
	static double[] multAtv(double[] v) {
		double[] out = new double[N];
		for (int i = 0; i < N; i++) {
			double s = 0.0;
			for (int j = 0; j < N; j++) {
				s += a(j, i) * v[j];
			}
			out[i] = s;
		}
		return out;
	}

	static double[] multAtAv(double[] v) {
		return multAtv(multAv(v));
	}

	public static void main(String[] args) {
		double[] u = new double[N];
		for (int i = 0; i < N; i++) {
			u[i] = 1.0;
		}
		double[] v = null;
		for (int k = 0; k < 10; k++) {
			v = multAtAv(u);
			u = multAtAv(v);
		}
		double vBv = 0.0, vv = 0.0;
		for (int i = 0; i < N; i++) {
			vBv += u[i] * v[i];
			vv += v[i] * v[i];
		}
		System.out.println((long) Math.floor(Math.sqrt(vBv / vv) * 1e12));
	}
}
