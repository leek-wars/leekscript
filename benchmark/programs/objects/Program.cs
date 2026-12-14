using System;
using System.Collections.Generic;

public static class Program {
	sealed class Vec2 {
		public readonly double x, y;
		public Vec2(double x, double y) { this.x = x; this.y = y; }
		public Vec2 Add(Vec2 o) => new Vec2(x + o.x, y + o.y);
		public Vec2 Scale(double k) => new Vec2(x * k, y * k);
		public double Length() => Math.Sqrt(x * x + y * y);
	}

	public static void Main(string[] args) {
		int n = 1000, steps = 3000;
		long seed = 42;
		List<Vec2> positions = new List<Vec2>(), velocities = new List<Vec2>();
		for (int i = 0; i < n; i++) {
			positions.Add(new Vec2(i % 10, i / 10));
			seed = seed * 48271 % 2147483647;
			double vx = (double) (seed % 2001 - 1000) / 1000;
			seed = seed * 48271 % 2147483647;
			double vy = (double) (seed % 2001 - 1000) / 1000;
			velocities.Add(new Vec2(vx, vy));
		}
		for (int s = 0; s < steps; s++) {
			for (int i = 0; i < n; i++) {
				positions[i] = positions[i].Add(velocities[i].Scale(0.5));
				if (positions[i].Length() > 100) {
					velocities[i] = velocities[i].Scale(-1);
				}
			}
		}
		double total = 0;
		for (int i = 0; i < n; i++) total += positions[i].Length();
		Console.WriteLine((long) Math.Floor(total * 1000));
	}
}
