public class Main {
	public static void main(String[] args) {
		final int W = 600;
		final int H = 600;
		final int MAX_ITER = 50;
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
		System.out.println(inside * 100000000 + total);
	}
}
