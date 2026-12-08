import java.util.HashMap;

public class Main {
	public static void main(String[] args) {
		int n = 1500000;
		long seed = 42;
		HashMap<Long, Long> ints = new HashMap<>();
		for (int i = 0; i < n; i++) {
			seed = seed * 48271 % 2147483647;
			ints.put(seed, (long) i);
		}
		long sum = 0;
		seed = 42;
		for (int i = 0; i < n; i++) {
			seed = seed * 48271 % 2147483647;
			sum += ints.get(seed);
			if (ints.containsKey((long) i)) sum += 1;
		}

		HashMap<String, Long> words = new HashMap<>();
		long distinct = 0;
		for (int i = 0; i < n; i++) {
			seed = seed * 48271 % 2147483647;
			String w = "w" + (seed % 20000);
			Long c = words.get(w);
			if (c == null) {
				words.put(w, 1L);
				distinct++;
			} else {
				words.put(w, c + 1);
			}
		}
		for (int i = 0; i < 1000; i++) {
			Long c = words.get("w" + i);
			if (c != null) sum += c * i;
		}
		System.out.println(sum + distinct);
	}
}
