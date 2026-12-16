@file:JvmName("Main")

class Node(val left: Node?, val right: Node?)

fun make(d: Int): Node {
	if (d == 0) return Node(null, null)
	return Node(make(d - 1), make(d - 1))
}

fun check(n: Node): Long {
	if (n.left == null) return 1
	return 1 + check(n.left) + check(n.right!!)
}

fun main() {
	val minDepth = 4
	val maxDepth = 16
	var total = check(make(maxDepth + 1))
	val longLived = make(maxDepth)
	for (d in minDepth..maxDepth step 2) {
		val iterations = 1 shl (maxDepth - d + minDepth)
		var c = 0L
		for (i in 0 until iterations) {
			c += check(make(d))
		}
		total += c
	}
	total += check(longLived)
	println(total)
}
