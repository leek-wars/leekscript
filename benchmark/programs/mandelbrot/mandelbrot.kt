@file:JvmName("Main")

fun main() {
	val W = 600
	val H = 600
	val MAX_ITER = 50
	var inside = 0L
	var total = 0L
	for (y in 0 until H) {
		val ci = 2.0 * y / H - 1.0
		for (x in 0 until W) {
			val cr = 2.0 * x / W - 1.5
			var zr = 0.0
			var zi = 0.0
			var tr = 0.0
			var ti = 0.0
			var i = 0
			while (i < MAX_ITER && tr + ti <= 4.0) {
				zi = 2.0 * zr * zi + ci
				zr = tr - ti + cr
				tr = zr * zr
				ti = zi * zi
				i++
			}
			total += i
			if (i == MAX_ITER) inside++
		}
	}
	println(inside * 100000000 + total)
}
