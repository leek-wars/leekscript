@file:JvmName("Main")

fun sieve(n: Int): Long {
	val isPrime = BooleanArray(n + 1)
	for (k in 0..n) isPrime[k] = true
	isPrime[0] = false
	isPrime[1] = false
	var i = 2L
	while (i * i <= n) {
		if (isPrime[i.toInt()]) {
			var j = i * i
			while (j <= n) {
				isPrime[j.toInt()] = false
				j += i
			}
		}
		i++
	}
	var count = 0L
	for (k in 0..n) {
		if (isPrime[k]) count++
	}
	return count
}

fun main() {
	println(sieve(10000000))
}
