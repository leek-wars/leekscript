public class Main {
	static long sieve(int n) {
		boolean[] isPrime = new boolean[n + 1];
		for (int k = 0; k <= n; k++) isPrime[k] = true;
		isPrime[0] = false;
		isPrime[1] = false;
		for (long i = 2; i * i <= n; i++) {
			if (isPrime[(int) i]) {
				for (long j = i * i; j <= n; j += i) {
					isPrime[(int) j] = false;
				}
			}
		}
		long count = 0;
		for (int k = 0; k <= n; k++) {
			if (isPrime[k]) count++;
		}
		return count;
	}

	public static void main(String[] args) {
		System.out.println(sieve(10000000));
	}
}
