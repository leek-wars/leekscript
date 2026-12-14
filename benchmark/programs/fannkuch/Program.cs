using System;

public static class Program {
	static long Fannkuch(int n) {
		int[] perm = new int[n];
		int[] perm1 = new int[n];
		int[] count = new int[n];
		for (int i = 0; i < n; i++) perm1[i] = i;
		long maxFlips = 0;
		long permCount = 0;
		long checksum = 0;
		int r = n;
		while (true) {
			while (r != 1) {
				count[r - 1] = r;
				r--;
			}
			for (int i = 0; i < n; i++) perm[i] = perm1[i];
			long flips = 0;
			int k = perm[0];
			while (k != 0) {
				int i = 0;
				int j = k;
				while (i < j) {
					int t = perm[i];
					perm[i] = perm[j];
					perm[j] = t;
					i++;
					j--;
				}
				flips++;
				k = perm[0];
			}
			if (flips > maxFlips) maxFlips = flips;
			if (permCount % 2 == 0) {
				checksum += flips;
			} else {
				checksum -= flips;
			}
			// permutation suivante
			while (true) {
				if (r == n) return checksum * 1000 + maxFlips;
				int perm0 = perm1[0];
				for (int i = 0; i < r; i++) perm1[i] = perm1[i + 1];
				perm1[r] = perm0;
				count[r]--;
				if (count[r] > 0) break;
				r++;
			}
			permCount++;
		}
	}

	public static void Main(string[] args) {
		Console.WriteLine(Fannkuch(10));
	}
}
