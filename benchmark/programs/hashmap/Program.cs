using System;
using System.Collections.Generic;

public static class Program {
	public static void Main(string[] args) {
		int n = 1500000;
		long seed = 42;
		var ints = new Dictionary<long, long>();
		for (int i = 0; i < n; i++) {
			seed = seed * 48271 % 2147483647;
			ints[seed] = i;
		}
		long sum = 0;
		seed = 42;
		for (int i = 0; i < n; i++) {
			seed = seed * 48271 % 2147483647;
			sum += ints[seed];
			if (ints.ContainsKey(i)) sum += 1;
		}

		var words = new Dictionary<string, long>();
		long distinct = 0;
		for (int i = 0; i < n; i++) {
			seed = seed * 48271 % 2147483647;
			string w = "w" + (seed % 20000);
			if (words.TryGetValue(w, out long c)) {
				words[w] = c + 1;
			} else {
				words[w] = 1;
				distinct++;
			}
		}
		for (int i = 0; i < 1000; i++) {
			if (words.TryGetValue("w" + i, out long c)) sum += c * i;
		}
		Console.WriteLine(sum + distinct);
	}
}
