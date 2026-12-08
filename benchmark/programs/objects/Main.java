import java.util.ArrayList;
import java.util.List;

public class Main {
	static class Vec2 {
		final double x, y;
		Vec2(double x, double y) { this.x = x; this.y = y; }
		Vec2 add(Vec2 o) { return new Vec2(x + o.x, y + o.y); }
		Vec2 scale(double k) { return new Vec2(x * k, y * k); }
		double length() { return Math.sqrt(x * x + y * y); }
	}

	public static void main(String[] args) {
		int n = 1000, steps = 3000;
		long seed = 42;
		List<Vec2> positions = new ArrayList<>(), velocities = new ArrayList<>();
		for (int i = 0; i < n; i++) {
			positions.add(new Vec2(i % 10, i / 10));
			seed = seed * 48271 % 2147483647;
			double vx = (double) (seed % 2001 - 1000) / 1000;
			seed = seed * 48271 % 2147483647;
			double vy = (double) (seed % 2001 - 1000) / 1000;
			velocities.add(new Vec2(vx, vy));
		}
		for (int s = 0; s < steps; s++) {
			for (int i = 0; i < n; i++) {
				positions.set(i, positions.get(i).add(velocities.get(i).scale(0.5)));
				if (positions.get(i).length() > 100) {
					velocities.set(i, velocities.get(i).scale(-1));
				}
			}
		}
		double total = 0;
		for (int i = 0; i < n; i++) total += positions.get(i).length();
		System.out.println((long) Math.floor(total * 1000));
	}
}
