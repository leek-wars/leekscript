import java.util.ArrayList;

public class Main {
	public static void main(String[] args) {
		int ROUNDS = 15000;
		long seed = 42;
		long total = 0;
		for (int r = 0; r < ROUNDS; r++) {
			ArrayList<String> parts = new ArrayList<>();
			for (int i = 0; i < 200; i++) {
				seed = seed * 48271 % 2147483647;
				parts.add("w" + (seed % 1000));
			}
			String s = String.join(",", parts);
			total += s.length();
			String s2 = s.replace("w1", "X");
			total += s2.length();
			String[] pieces = s2.split(",", -1);
			total += pieces.length;
			total += s2.indexOf("X5");
			String acc = "";
			for (String p : pieces) {
				if (p.length() > 2) {
					acc += p;
				}
			}
			total += acc.length();
			int nines = 0;
			int len = acc.length();
			for (int j = 0; j < len; j++) {
				if (acc.charAt(j) == '9') {
					nines++;
				}
			}
			total += nines;
		}
		System.out.println(total);
	}
}
