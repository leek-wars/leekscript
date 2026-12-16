@file:JvmName("Main")

fun main() {
	val ROUNDS = 15000
	var seed = 42L
	var total = 0L
	for (r in 0 until ROUNDS) {
		val parts = ArrayList<String>()
		for (i in 0 until 200) {
			seed = seed * 48271 % 2147483647
			parts.add("w${seed % 1000}")
		}
		val s = parts.joinToString(",")
		total += s.length
		val s2 = s.replace("w1", "X")
		total += s2.length
		val pieces = s2.split(",")
		total += pieces.size
		total += s2.indexOf("X5")
		var acc = ""
		for (p in pieces) {
			if (p.length > 2) {
				acc += p
			}
		}
		total += acc.length
		var nines = 0
		val len = acc.length
		for (j in 0 until len) {
			if (acc[j] == '9') {
				nines++
			}
		}
		total += nines
	}
	println(total)
}
