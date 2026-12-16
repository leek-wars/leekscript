@file:JvmName("Main")

fun collatz(limit: Long): Long {
	var bestStart = 0L
	var bestLength = 0L
	for (start in 1 until limit) {
		var n = start
		var length = 1L
		while (n != 1L) {
			if (n % 2 == 0L) {
				n = n / 2
			} else {
				n = 3 * n + 1
			}
			length++
		}
		if (length > bestLength) {
			bestLength = length
			bestStart = start
		}
	}
	return bestStart * 1000 + bestLength
}

fun main() {
	println(collatz(300000))
}
