@file:JvmName("Main")

import kotlin.math.floor
import kotlin.math.sqrt

class Vec2(val x: Double, val y: Double) {
	fun add(o: Vec2): Vec2 = Vec2(x + o.x, y + o.y)
	fun scale(k: Double): Vec2 = Vec2(x * k, y * k)
	fun length(): Double = sqrt(x * x + y * y)
}

fun main() {
	val n = 1000
	val steps = 3000
	var seed = 42L
	val positions = ArrayList<Vec2>()
	val velocities = ArrayList<Vec2>()
	for (i in 0 until n) {
		positions.add(Vec2((i % 10).toDouble(), (i / 10).toDouble()))
		seed = seed * 48271 % 2147483647
		val vx = (seed % 2001 - 1000).toDouble() / 1000
		seed = seed * 48271 % 2147483647
		val vy = (seed % 2001 - 1000).toDouble() / 1000
		velocities.add(Vec2(vx, vy))
	}
	for (s in 0 until steps) {
		for (i in 0 until n) {
			positions[i] = positions[i].add(velocities[i].scale(0.5))
			if (positions[i].length() > 100) {
				velocities[i] = velocities[i].scale(-1.0)
			}
		}
	}
	var total = 0.0
	for (i in 0 until n) total += positions[i].length()
	println(floor(total * 1000).toLong())
}
