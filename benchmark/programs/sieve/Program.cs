using System;

public static class Program {
	static long Sieve(int n) {
		bool[] isPrime = new bool[n + 1];
		for (int k = 0; k <= n; k++) isPrime[k] = true;
		isPrime[0] = false;
		isPrime[1] = false;
		for (long i = 2; i * i <= n; i++) {
			if (isPrime[i]) {
				for (long j = i * i; j <= n; j += i) {
					isPrime[j] = false;
				}
			}
		}
		long count = 0;
		for (int k = 0; k <= n; k++) {
			if (isPrime[k]) count++;
		}
		return count;
	}

	public static void Main(string[] args) {
		Console.WriteLine(Sieve(10000000));
	}
}
