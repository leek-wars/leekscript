import java.util.Arrays;

public class Main {
	public static void main(String[] args) {
		int n = 2000000;
		long seed = 42;
		long[] values = new long[n];
		for (int i = 0; i < n; i++) {
			seed = seed * 48271 % 2147483647;
			values[i] = seed % 1000000;
		}
		Arrays.sort(values);
		long checksum = 0;
		for (int i = 0; i < n; i++) {
			checksum += values[i] * (i % 1000);
		}
		System.out.println(checksum);
	}
}
