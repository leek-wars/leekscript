@file:JvmName("Main")

import kotlin.math.floor
import kotlin.math.sqrt

const val N = 500

fun a(i: Long, j: Long): Double {
	return 1.0 / ((i + j) * (i + j + 1) / 2 + i + 1)
}

// A * v
fun multAv(v: DoubleArray): DoubleArray {
	val out = DoubleArray(N)
	for (i in 0 until N) {
		var s = 0.0
		for (j in 0 until N) {
			s += a(i.toLong(), j.toLong()) * v[j]
		}
		out[i] = s
	}
	return out
}

// transposée(A) * v
fun multAtv(v: DoubleArray): DoubleArray {
	val out = DoubleArray(N)
	for (i in 0 until N) {
		var s = 0.0
		for (j in 0 until N) {
			s += a(j.toLong(), i.toLong()) * v[j]
		}
		out[i] = s
	}
	return out
}

fun multAtAv(v: DoubleArray): DoubleArray {
	return multAtv(multAv(v))
}

fun main() {
	var u = DoubleArray(N)
	for (i in 0 until N) {
		u[i] = 1.0
	}
	var v = DoubleArray(N)
	for (k in 0 until 10) {
		v = multAtAv(u)
		u = multAtAv(v)
	}
	var vBv = 0.0
	var vv = 0.0
	for (i in 0 until N) {
		vBv += u[i] * v[i]
		vv += v[i] * v[i]
	}
	println(floor(sqrt(vBv / vv) * 1e12).toLong())
}
