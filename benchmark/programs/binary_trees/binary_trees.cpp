#include <cstdio>
#include <cstdint>
#include <memory>

struct Node {
	std::unique_ptr<Node> left, right;
};

std::unique_ptr<Node> make(int d) {
	auto n = std::make_unique<Node>();
	if (d > 0) {
		n->left = make(d - 1);
		n->right = make(d - 1);
	}
	return n;
}

int64_t check(const Node* n) {
	if (!n->left) return 1;
	return 1 + check(n->left.get()) + check(n->right.get());
}

int main() {
	int minDepth = 4, maxDepth = 16;
	int64_t total = check(make(maxDepth + 1).get());
	auto longLived = make(maxDepth);
	for (int d = minDepth; d <= maxDepth; d += 2) {
		int iterations = 1 << (maxDepth - d + minDepth);
		int64_t c = 0;
		for (int i = 0; i < iterations; i++) {
			c += check(make(d).get());
		}
		total += c;
	}
	total += check(longLived.get());
	printf("%lld\n", (long long) total);
}
