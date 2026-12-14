using System;

public static class Program {
	static long Collatz(long limit) {
		long bestStart = 0;
		long bestLength = 0;
		for (long start = 1; start < limit; start++) {
			long n = start;
			long length = 1;
			while (n != 1) {
				if (n % 2 == 0) {
					n = n / 2;
				} else {
					n = 3 * n + 1;
				}
				length++;
			}
			if (length > bestLength) {
				bestLength = length;
				bestStart = start;
			}
		}
		return bestStart * 1000 + bestLength;
	}

	public static void Main(string[] args) {
		Console.WriteLine(Collatz(300000));
	}
}
