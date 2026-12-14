using System;

public static class Program {
	public static void Main(string[] args) {
		const int W = 600;
		const int H = 600;
		const int MAX_ITER = 50;
		long inside = 0;
		long total = 0;
		for (int y = 0; y < H; y++) {
			double ci = 2.0 * y / H - 1.0;
			for (int x = 0; x < W; x++) {
				double cr = 2.0 * x / W - 1.5;
				double zr = 0.0, zi = 0.0, tr = 0.0, ti = 0.0;
				int i = 0;
				while (i < MAX_ITER && tr + ti <= 4.0) {
					zi = 2.0 * zr * zi + ci;
					zr = tr - ti + cr;
					tr = zr * zr;
					ti = zi * zi;
					i++;
				}
				total += i;
				if (i == MAX_ITER) inside++;
			}
		}
		Console.WriteLine(inside * 100000000 + total);
	}
}
