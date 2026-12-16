@file:JvmName("Main")

fun fannkuch(n: Int): Long {
	val perm = IntArray(n)
	val perm1 = IntArray(n)
	val count = IntArray(n)
	for (i in 0 until n) perm1[i] = i
	var maxFlips = 0L
	var permCount = 0L
	var checksum = 0L
	var r = n
	while (true) {
		while (r != 1) {
			count[r - 1] = r
			r--
		}
		for (i in 0 until n) perm[i] = perm1[i]
		var flips = 0L
		var k = perm[0]
		while (k != 0) {
			var i = 0
			var j = k
			while (i < j) {
				val t = perm[i]
				perm[i] = perm[j]
				perm[j] = t
				i++
				j--
			}
			flips++
			k = perm[0]
		}
		if (flips > maxFlips) maxFlips = flips
		if (permCount % 2 == 0L) {
			checksum += flips
		} else {
			checksum -= flips
		}
		// permutation suivante
		while (true) {
			if (r == n) return checksum * 1000 + maxFlips
			val perm0 = perm1[0]
			for (i in 0 until r) perm1[i] = perm1[i + 1]
			perm1[r] = perm0
			count[r]--
			if (count[r] > 0) break
			r++
		}
		permCount++
	}
}

fun main() {
	println(fannkuch(10))
}
