public class Main {
	record Node(Node left, Node right) {}

	static Node make(int d) {
		if (d == 0) return new Node(null, null);
		return new Node(make(d - 1), make(d - 1));
	}

	static long check(Node n) {
		if (n.left == null) return 1;
		return 1 + check(n.left) + check(n.right);
	}

	public static void main(String[] args) {
		int minDepth = 4, maxDepth = 16;
		long total = check(make(maxDepth + 1));
		Node longLived = make(maxDepth);
		for (int d = minDepth; d <= maxDepth; d += 2) {
			int iterations = 1 << (maxDepth - d + minDepth);
			long c = 0;
			for (int i = 0; i < iterations; i++) {
				c += check(make(d));
			}
			total += c;
		}
		total += check(longLived);
		System.out.println(total);
	}
}
