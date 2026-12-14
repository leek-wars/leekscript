using System;

public static class Program {
	sealed class Node {
		public readonly Node left, right;
		public Node(Node left, Node right) { this.left = left; this.right = right; }
	}

	static Node Make(int d) {
		if (d == 0) return new Node(null, null);
		return new Node(Make(d - 1), Make(d - 1));
	}

	static long Check(Node n) {
		if (n.left == null) return 1;
		return 1 + Check(n.left) + Check(n.right);
	}

	public static void Main(string[] args) {
		int minDepth = 4, maxDepth = 16;
		long total = Check(Make(maxDepth + 1));
		Node longLived = Make(maxDepth);
		for (int d = minDepth; d <= maxDepth; d += 2) {
			int iterations = 1 << (maxDepth - d + minDepth);
			long c = 0;
			for (int i = 0; i < iterations; i++) {
				c += Check(Make(d));
			}
			total += c;
		}
		total += Check(longLived);
		Console.WriteLine(total);
	}
}
