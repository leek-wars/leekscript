using System;
using System.Collections.Generic;
using System.Linq;

public static class Program {
	static Func<long, long> MakeAdder(long k) {
		return x => x + k;
	}

	public static void Main(string[] args) {
		int n = 10000, iterations = 1500;
		long seed = 42;
		List<long> data = new List<long>();
		for (int i = 0; i < n; i++) {
			seed = seed * 48271 % 2147483647;
			data.Add(seed % 1000);
		}
		long total = 0;
		for (int it = 0; it < iterations; it++) {
			var add = MakeAdder(it);
			List<long> mapped = data.Select(x => add(x) * 3).ToList();
			List<long> filtered = mapped.Where(x => x % 2 == 0).ToList();
			total += filtered.Aggregate(0L, (acc, x) => acc + x);
		}
		Console.WriteLine(total);
	}
}
