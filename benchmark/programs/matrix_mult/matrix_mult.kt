@file:JvmName("Main")

import kotlin.math.floor

const val N = 300
private var seed = 0L

fun nextRandom(): Double {
	seed = seed * 48271 % 2147483647
	return seed / 2147483647.0
}

fun randomMatrix(): Array<DoubleArray> {
	return Array(N) { DoubleArray(N) { nextRandom() } }
}

fun multiply(a: Array<DoubleArray>, b: Array<DoubleArray>): Array<DoubleArray> {
	return Array(N) { i ->
		DoubleArray(N) { j ->
			var s = 0.0
			for (k in 0 until N) {
				s += a[i][k] * b[k][j]
			}
			s
		}
	}
}

fun main() {
	seed = 42
	val a = randomMatrix()
	val b = randomMatrix()
	val c = multiply(a, b)
	var sum = 0.0
	for (i in 0 until N) {
		for (j in 0 until N) {
			sum += c[i][j]
		}
	}
	println(floor(sum * 1e6).toLong())
}
