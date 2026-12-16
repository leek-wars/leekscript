@file:JvmName("Main")

fun quicksort(a: LongArray, lo: Int, hi: Int) {
	var i = lo
	var j = hi
	val p = a[(lo + hi) / 2]
	while (i <= j) {
		while (a[i] < p) i++
		while (a[j] > p) j--
		if (i <= j) {
			val t = a[i]
			a[i] = a[j]
			a[j] = t
			i++
			j--
		}
	}
	if (lo < j) quicksort(a, lo, j)
	if (i < hi) quicksort(a, i, hi)
}

fun run(n: Int): Long {
	val a = LongArray(n)
	var seed = 42L
	for (k in 0 until n) {
		seed = seed * 48271 % 2147483647
		a[k] = seed
	}
	quicksort(a, 0, n - 1)
	var s = 0L
	for (k in 0 until n) {
		s = (s * 31 + a[k]) % 1000000007
	}
	return s
}

fun main() {
	println(run(1000000))
}
