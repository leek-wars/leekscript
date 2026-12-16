@file:JvmName("Main")

fun makeAdder(k: Long): (Long) -> Long {
	return { x -> x + k }
}

fun main() {
	val n = 10000
	val iterations = 1500
	var seed = 42L
	val data = ArrayList<Long>()
	for (i in 0 until n) {
		seed = seed * 48271 % 2147483647
		data.add(seed % 1000)
	}
	var total = 0L
	for (it in 0 until iterations) {
		val add = makeAdder(it.toLong())
		val mapped = data.map { x -> add(x) * 3 }
		val filtered = mapped.filter { x -> x % 2 == 0L }
		total += filtered.fold(0L) { acc, x -> acc + x }
	}
	println(total)
}
