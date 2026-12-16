@file:JvmName("Main")

fun main() {
	val n = 2000000
	var seed = 42L
	val values = LongArray(n)
	for (i in 0 until n) {
		seed = seed * 48271 % 2147483647
		values[i] = seed % 1000000
	}
	values.sort()
	var checksum = 0L
	for (i in 0 until n) {
		checksum += values[i] * (i % 1000)
	}
	println(checksum)
}
