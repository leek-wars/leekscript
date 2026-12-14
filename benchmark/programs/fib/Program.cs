using System;

public static class Program {
	static long Fib(long n) {
		if (n < 2) return n;
		return Fib(n - 1) + Fib(n - 2);
	}

	public static void Main(string[] args) {
		Console.WriteLine(Fib(37));
	}
}
