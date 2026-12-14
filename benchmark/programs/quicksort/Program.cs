using System;

public static class Program {
	static void Quicksort(long[] a, int lo, int hi) {
		int i = lo;
		int j = hi;
		long p = a[(lo + hi) / 2];
		while (i <= j) {
			while (a[i] < p) i++;
			while (a[j] > p) j--;
			if (i <= j) {
				long t = a[i];
				a[i] = a[j];
				a[j] = t;
				i++;
				j--;
			}
		}
		if (lo < j) Quicksort(a, lo, j);
		if (i < hi) Quicksort(a, i, hi);
	}

	static long Run(int n) {
		long[] a = new long[n];
		long seed = 42;
		for (int k = 0; k < n; k++) {
			seed = seed * 48271 % 2147483647;
			a[k] = seed;
		}
		Quicksort(a, 0, n - 1);
		long s = 0;
		for (int k = 0; k < n; k++) {
			s = (s * 31 + a[k]) % 1000000007;
		}
		return s;
	}

	public static void Main(string[] args) {
		Console.WriteLine(Run(1000000));
	}
}
