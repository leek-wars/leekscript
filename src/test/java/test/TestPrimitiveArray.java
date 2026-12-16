package test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import leekscript.compiler.RandomGenerator;
import leekscript.runner.AI;
import leekscript.runner.LeekRunException;
import leekscript.runner.Session;
import leekscript.runner.values.ArrayLeekValue;
import leekscript.runner.values.BooleanArrayLeekValue;
import leekscript.runner.values.LongArrayLeekValue;
import leekscript.runner.values.PrimitiveArrayLeekValue;
import leekscript.runner.values.RealArrayLeekValue;

/**
 * Un tableau primitif (PrimitiveArrayLeekValue) se comporte exactement comme un ArrayLeekValue
 * ordinaire de même contenu : résultats, exceptions, opérations et RAM comptées, avant comme après
 * son repli. Le même programme d'opérations tirées au hasard est rejoué sur les deux, chacun avec son IA.
 */
public class TestPrimitiveArray {

	/** Toute méthode publique ou protégée d'ArrayList lit son stockage : elle doit être redéfinie. */
	@Test
	public void everyArrayListMethodIsOverridden() {
		var missing = new TreeSet<String>();
		for (var method : ArrayList.class.getDeclaredMethods()) {
			int modifiers = method.getModifiers();
			if (Modifier.isStatic(modifiers) || method.isSynthetic() || !(Modifier.isPublic(modifiers) || Modifier.isProtected(modifiers))) continue;
			if (method.getName().equals("equals") || method.getName().equals("hashCode")) continue; // redéfinies par ArrayLeekValue
			try {
				PrimitiveArrayLeekValue.class.getDeclaredMethod(method.getName(), method.getParameterTypes());
			} catch (NoSuchMethodException e) {
				missing.add(method.toString());
			}
		}
		assertTrue(missing.isEmpty(), "méthodes d'ArrayList non redéfinies : " + missing);
	}

	@Test
	public void literalsAndInflation() throws Exception {
		var ai = newAI(1, 5);
		var a = new LongArrayLeekValue(ai, new long[] { 1, 2, 300 });
		assertTrue(a.isPrimitive());
		assertEquals("[1, 2, 300]", ai.export(a));
		a.push(ai, 4L);
		assertTrue(a.isPrimitive());
		a.push(ai, 1.5);
		assertFalse(a.isPrimitive());
		assertEquals("[1, 2, 300, 4, 1.5]", ai.export(a));
		var r = new RealArrayLeekValue(ai, new double[] { 0.0, -0.0, 1.5 });
		r.push(ai, 2L);
		assertFalse(r.isPrimitive());
		assertEquals("[0.0, -0.0, 1.5, 2]", ai.export(r));
	}

	interface Op {
		Object apply(AI ai, ArrayLeekValue a) throws Exception;
	}

	@Test
	public void sameBehaviourLong() throws Exception {
		run(new Object[] { 0L, 1L, -1L, 5L, 127L, 128L, 1000L, Long.MAX_VALUE, Long.MIN_VALUE },
			new Object[] { 1.5, 2.0, null, "s", true },
			(ai) -> {
				try { return new LongArrayLeekValue(ai); } catch (LeekRunException e) { throw new RuntimeException(e); }
			});
	}

	@Test
	public void sameBehaviourReal() throws Exception {
		run(new Object[] { 0.0, -0.0, 1.5, -2.25, 1e300, Double.NaN, Double.POSITIVE_INFINITY, 3.0 },
			new Object[] { 1L, 0L, null, "s", false },
			(ai) -> {
				try { return new RealArrayLeekValue(ai); } catch (LeekRunException e) { throw new RuntimeException(e); }
			});
	}

	@Test
	public void sameBehaviourBoolean() throws Exception {
		run(new Object[] { true, false },
			new Object[] { 1L, 0.0, null, "s" },
			(ai) -> {
				try { return new BooleanArrayLeekValue(ai); } catch (LeekRunException e) { throw new RuntimeException(e); }
			});
	}

	private void run(Object[] fitting, Object[] foreign, Function<AI, ArrayLeekValue> primitive) throws Exception {
		// v4 et v5 : ArrayLeekValue a des branches propres à chacune (recherche, tri, min/max, slice)
		for (int version = 4; version <= 5; version++) {
			run(version, fitting, foreign, primitive);
		}
	}

	private void run(int version, Object[] fitting, Object[] foreign, Function<AI, ArrayLeekValue> primitive) throws Exception {
		for (int seed = 0; seed < 400; seed++) {
			var plain = new Trace(seed, version, fitting, foreign, ai -> {
				try { return new ArrayLeekValue(ai); } catch (LeekRunException e) { throw new RuntimeException(e); }
			});
			var typed = new Trace(seed, version, fitting, foreign, primitive);
			// Un tableau sur cinq reçoit des valeurs étrangères : repli à un moment tiré au hasard
			boolean pollute = seed % 5 == 0;
			plain.play(pollute);
			typed.play(pollute);
			// La première ligne qui diffère : les journaux complets sont longs
			var a = plain.log.toString().split("\n", -1);
			var b = typed.log.toString().split("\n", -1);
			for (int k = 0; k < Math.min(a.length, b.length); k++) assertEquals(a[k], b[k], "v" + version + " graine " + seed + ", pas " + k);
			assertEquals(a.length, b.length, "v" + version + " graine " + seed);
			// Un booléen incrémenté devient un entier : seuls les tableaux de nombres restent primitifs à coup sûr
			if (!pollute && !(typed.array instanceof BooleanArrayLeekValue)) assertTrue(((PrimitiveArrayLeekValue) typed.array).isPrimitive(), "graine " + seed + " : repli inattendu");
		}
	}

	private static class Trace {
		final Random random;
		final Object[] fitting;
		final Object[] foreign;
		final AI ai;
		final ArrayLeekValue array;
		final StringBuilder log = new StringBuilder();
		final List<Object> keep = new ArrayList<>(); // rien de libéré : la RAM comptée reste déterministe

		Trace(int seed, int version, Object[] fitting, Object[] foreign, Function<AI, ArrayLeekValue> factory) throws Exception {
			this.random = new Random(seed);
			this.fitting = fitting;
			this.foreign = foreign;
			this.ai = newAI(seed, version);
			this.array = factory.apply(ai);
		}

		Object value(boolean pollute) {
			if (pollute && random.nextInt(40) == 0) return foreign[random.nextInt(foreign.length)];
			return fitting[random.nextInt(fitting.length)];
		}

		long index() {
			int n = Math.max(1, array.size());
			return random.nextInt(2 * n + 4) - n - 2; // négatifs et hors bornes compris
		}

		void play(boolean pollute) throws Exception {
			for (int i = 0; i < 12; i++) array.push(ai, value(false));
			for (int step = 0; step < 120; step++) {
				int op = random.nextInt(OPS);
				// Ces méthodes replient le tableau (subList, removeIf…) : réservées aux tableaux pollués
				if (!pollute && (op == 17 || op == 27 || op == 44)) op = 0;
				Object result;
				try {
					result = apply(op, pollute);
					keep.add(result);
					result = result instanceof ArrayLeekValue r ? "array " + ai.export(r) + " ram=" + ram(r) : ai.export(result);
				} catch (Throwable t) {
					// Le message d'une NPE nomme la classe où elle a eu lieu, et une exception implicite d'un code
					// chaud peut n'en avoir aucun (OmitStackTraceInFastThrow) : seule la classe compte
					result = "throw " + t.getClass().getName() + (t instanceof NullPointerException || t instanceof ClassCastException ? "" : ": " + t.getMessage());
				}
				log.append(op).append(" -> ").append(result).append(" | ").append(ai.export(array))
					.append(" ops=").append(ai.operations()).append(" ram=").append(ram(array)).append('\n');
			}
		}

		static final int OPS = 53;

		Object apply(int op, boolean pollute) throws Exception {
			var a = array;
			int size = a.size();
			int k = size == 0 ? 0 : random.nextInt(size);
			switch (op) {
				case 0: return a.get(ai, (Object) index());
				case 1: return a.get(index());
				case 2: return a.get((Object) index());
				case 3: return a.put(index(), value(pollute));
				case 4: return a.putv4(index(), value(pollute));
				case 5: return a.push(ai, value(pollute));
				case 6: return a.pop(ai);
				case 7: return a.shift(ai);
				case 8: return a.unshift(ai, value(pollute));
				case 9: return a.insert(ai, value(pollute), index());
				case 10: return a.remove(ai, index());
				case 11: return a.removeElement(ai, value(pollute));
				case 12: return a.fill(ai, value(pollute), random.nextInt(24) - 4);
				case 13: return a.sort(ai);
				case 14: return a.sort(ai, random.nextInt(3));
				case 15: return a.reverse(ai);
				case 16: return a.arraySlice(ai, index(), index());
				case 17: return a.arrayRemoveAll(ai, value(pollute));
				case 18: return a.inArray(ai, value(pollute));
				case 19: return a.search(ai, value(pollute));
				case 20: return a.search(ai, value(pollute), index());
				case 21: return a.join(ai, ",");
				case 22: return a.sum(ai);
				case 23: return a.average(ai);
				case 24: return a.arrayMin(ai);
				case 25: return a.arrayMax(ai);
				case 26: return a.arrayUnique(ai);
				case 27: return a.arrayChunk(ai, 1 + random.nextInt(4));
				case 28: return a.arrayRotate(ai, index());
				case 29: return a.arrayConcat(ai, a);
				case 30: return random.nextInt(10) == 0 ? a.arrayClear(ai) : a.arrayGet(ai, index(), "d");
				case 31: return a.arrayToSet(ai).size();
				case 32: return a.arrayFrequencies(ai).size();
				case 33: return a.eq(new ArrayLeekValue(ai, a.toArray()));
				case 34: return a.put_inc(ai, index());
				case 35: return a.put_add_eq(ai, index(), value(pollute));
				case 36: return a.put_mul_eq(ai, index(), value(pollute));
				case 37: return a.pushAll(ai, new ArrayLeekValue(ai, new Object[] { value(pollute), value(pollute) }));
				case 38: return a.indexOf(value(pollute)) + " " + a.lastIndexOf(value(pollute)) + " " + a.contains(value(pollute));
				case 39: {
					var it = a.iterator();
					var sb = new StringBuilder();
					while (it.hasNext()) sb.append(ai.export(it.next())).append(';');
					return sb.toString();
				}
				case 40: return a.toJSON(ai).toString();
				case 41: return a.arrayRandom(ai, random.nextInt(5)).size();
				case 42: return a.string(ai, new HashSet<>());
				case 43: return a.remove(value(pollute));
				case 44: return a.subList(0, k).size();
				case 45: return new ArrayLeekValue(ai, a, 1);
				case 46: return leekscript.runner.LeekOperations.clone(ai, a, 2);
				case 47: return a.arraySort(ai);
				case 48: return ai.add(a, value(pollute));
				// Accès typés du code généré (chemin rapide d'AI.array_*), avec une valeur du genre du tableau
				case 49: return switch (fitting[0]) {
					case Long l -> ai.array_int_get(a, index());
					case Double d -> ai.array_real_get(a, index());
					default -> ai.array_bool_get(a, index());
				};
				case 50: return switch (value(false)) {
					case Long l -> ai.array_int_set(a, index(), l);
					case Double d -> ai.array_real_set(a, index(), d);
					case Boolean b -> ai.array_bool_set(a, index(), b);
					default -> throw new IllegalStateException();
				};
				// Écritures composées du code généré (array_*_apply / array_*_update), chaque opération
				case 51, 52: {
					var updates = PrimitiveArrayLeekValue.Update.values();
					var update = updates[random.nextInt(updates.length)];
					boolean apply = op == 51;
					// ++ et -- : le code généré passe 1
					boolean step = update == PrimitiveArrayLeekValue.Update.INC || update == PrimitiveArrayLeekValue.Update.DEC || update == PrimitiveArrayLeekValue.Update.PRE_INC || update == PrimitiveArrayLeekValue.Update.PRE_DEC;
					switch (fitting[0]) {
						case Long l -> {
							if (update == PrimitiveArrayLeekValue.Update.DIV) return null; // division entière : jamais émise
							long x = step ? 1 : (Long) fitting[random.nextInt(fitting.length)];
							if (!apply) return ai.array_int_update(a, index(), x, update);
							ai.array_int_apply(a, index(), x, update);
							return "appliqué"; // valeur jetée par le code généré : 0 dans la forme générique
						}
						case Double d -> {
							double x = step ? 1 : (Double) fitting[random.nextInt(fitting.length)];
							if (!apply) return ai.array_real_update(a, index(), x, update);
							ai.array_real_apply(a, index(), x, update);
							return "appliqué";
						}
						default -> { return null; }
					}
				}
			}
			throw new IllegalStateException();
		}
	}

	/** RAM comptée du tableau lui-même (getUsedRAM dépend des GC : les résultats intermédiaires sont libérés). */
	private static long ram(ArrayLeekValue array) throws Exception {
		var field = ArrayLeekValue.class.getDeclaredField("ram");
		field.setAccessible(true);
		return ((AI.RamUsage) field.get(array)).getValue();
	}

	private static AI newAI(int seed, int version) throws Exception {
		var ai = new AI(0, version) {
			{
				var random = new Random(seed);
				randomGenerator = new RandomGenerator() {
					public void seed(long s) { random.setSeed(s); }
					public int getInt(int min, int max) { return min + random.nextInt(max - min + 1); }
					public long getLong(long min, long max) { return min + (long) (random.nextDouble() * (max - min + 1)); }
					public double getDouble() { return random.nextDouble(); }
				};
			}

			@Override
			public Object runIA(Session session) {
				return null;
			}
		};
		return ai;
	}
}
