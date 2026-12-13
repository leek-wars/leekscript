package leekscript.runner;

import java.util.Random;

import leekscript.compiler.RandomGenerator;

/** Hasard par défaut d'une IA (hors combat), et celui d'une session de console (cf Session). */
public class JavaRandomGenerator implements RandomGenerator {

	private final Random random = new Random();

	@Override
	public void seed(long seed) {
		random.setSeed(seed);
	}

	@Override
	public int getInt(int min, int max) {
		if (max - min + 1 <= 0)
			return 0;
		return min + random.nextInt(max - min + 1);
	}

	@Override
	public long getLong(long min, long max) {
		if (max - min + 1 <= 0)
			return 0;
		// Bornes dans l'int : le tirage d'avant, que reprennent les graines rejouées (polyglotte)
		if (min >= Integer.MIN_VALUE && max <= Integer.MAX_VALUE) return min + random.nextInt((int) max - (int) min + 1);
		return min + (long) (random.nextDouble() * (max - min + 1));
	}

	@Override
	public double getDouble() {
		return random.nextDouble();
	}
}
