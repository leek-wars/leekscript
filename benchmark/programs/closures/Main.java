import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

public class Main {
	static Function<Long, Long> makeAdder(long k) {
		return x -> x + k;
	}

	public static void main(String[] args) {
		int n = 10000, iterations = 1500;
		long seed = 42;
		List<Long> data = new ArrayList<>();
		for (int i = 0; i < n; i++) {
			seed = seed * 48271 % 2147483647;
			data.add(seed % 1000);
		}
		long total = 0;
		for (int it = 0; it < iterations; it++) {
			var add = makeAdder(it);
			List<Long> mapped = data.stream().map(x -> add.apply(x) * 3).toList();
			List<Long> filtered = mapped.stream().filter(x -> x % 2 == 0).toList();
			total += filtered.stream().reduce(0L, (acc, x) -> acc + x);
		}
		System.out.println(total);
	}
}
