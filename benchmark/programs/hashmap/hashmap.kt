@file:JvmName("Main")

fun main() {
	val n = 1500000
	var seed = 42L
	val ints = HashMap<Long, Long>()
	for (i in 0 until n) {
		seed = seed * 48271 % 2147483647
		ints[seed] = i.toLong()
	}
	var sum = 0L
	seed = 42
	for (i in 0 until n) {
		seed = seed * 48271 % 2147483647
		sum += ints[seed]!!
		if (ints.containsKey(i.toLong())) sum += 1
	}

	val words = HashMap<String, Long>()
	var distinct = 0L
	for (i in 0 until n) {
		seed = seed * 48271 % 2147483647
		val w = "w${seed % 20000}"
		val c = words[w]
		if (c == null) {
			words[w] = 1L
			distinct++
		} else {
			words[w] = c + 1
		}
	}
	for (i in 0 until 1000) {
		val c = words["w$i"]
		if (c != null) sum += c * i
	}
	println(sum + distinct)
}
