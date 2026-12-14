using System;
using System.Collections.Generic;

public static class Program {
	public static void Main(string[] args) {
		int ROUNDS = 15000;
		long seed = 42;
		long total = 0;
		for (int r = 0; r < ROUNDS; r++) {
			var parts = new List<string>();
			for (int i = 0; i < 200; i++) {
				seed = seed * 48271 % 2147483647;
				parts.Add("w" + (seed % 1000));
			}
			string s = string.Join(",", parts);
			total += s.Length;
			string s2 = s.Replace("w1", "X");
			total += s2.Length;
			string[] pieces = s2.Split(',');
			total += pieces.Length;
			// Comparaison ordinale, comme les autres langages (IndexOf(string) seul compare selon la culture)
			total += s2.IndexOf("X5", StringComparison.Ordinal);
			string acc = "";
			foreach (string p in pieces) {
				if (p.Length > 2) {
					acc += p;
				}
			}
			total += acc.Length;
			int nines = 0;
			int len = acc.Length;
			for (int j = 0; j < len; j++) {
				if (acc[j] == '9') {
					nines++;
				}
			}
			total += nines;
		}
		Console.WriteLine(total);
	}
}
