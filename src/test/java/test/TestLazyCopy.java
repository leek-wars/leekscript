package test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import leekscript.runner.AI;
import leekscript.runner.AI.RamUsage;
import leekscript.runner.LeekOperations;
import leekscript.runner.LeekRunException;
import leekscript.runner.Session;
import leekscript.runner.values.Box;
import leekscript.runner.values.FunctionLeekValue;
import leekscript.runner.values.LegacyArrayLeekValue;

/**
 * La copie paresseuse des tableaux v1 ne doit rien changer de visible. Deux IA v1 reçoivent la même suite aléatoire
 * d'opérations : l'une copie paresseusement, l'autre par la copie d'origine (eagerCopies > 0). Après chaque pas :
 * même résultat, même exception, mêmes opérations, même RAM, même contenu de tous les tableaux et des Box gardées.
 * Les pas lisent et modifient copies et originaux à toutes les profondeurs (références, ++, pop qui rend un
 * sous-tableau, tris, parcours, clés qui font quitter le mode dense), recopient des copies, et placent des limites
 * d'opérations et de RAM au hasard pour qu'elles tombent au milieu d'une copie.
 */
public class TestLazyCopy {

	private static final int POOL = 5;
	private static final long NO_LIMIT = Long.MAX_VALUE / 4;
	private static final String STACK_OVERFLOW = new String("débordement de pile");

	static class RamAI extends AI {
		RamAI() {
			super(0, 1);
		}

		@Override
		public Object runIA(Session session) {
			return null;
		}

		long ram() {
			return mRAM;
		}

		/** Tout ce qui est suivi reste vivant : la RAM rendue par le GC ne dépend plus du moment où il passe. */
		final List<Object> alive = new ArrayList<>();

		@Override
		public RamUsage allocateRAM(Object obj, int ram) throws LeekRunException {
			alive.add(obj);
			return super.allocateRAM(obj, ram);
		}

		@Override
		public RamUsage transferRAM(RamUsage from, Object obj, int ram) {
			alive.add(obj);
			return super.transferRAM(from, obj, ram);
		}
	}

	static class Side {
		final RamAI ai = new RamAI();
		final LegacyArrayLeekValue[] pool = new LegacyArrayLeekValue[POOL];
		final List<Box> boxes = new ArrayList<>();

		Side(boolean eager) throws LeekRunException {
			ai.maxOperations = NO_LIMIT;
			ai.getLogs().setStream(log -> {});
			if (eager) ai.eagerCopies = 1;
		}
	}

	/** Tableau imbriqué aléatoire, construit à l'identique des deux côtés (sans copie : pushNoClone). */
	private static LegacyArrayLeekValue build(Side side, Random r, int depth) throws LeekRunException {
		var a = new LegacyArrayLeekValue(side.ai);
		int n = r.nextInt(depth > 0 ? 5 : 4);
		for (int i = 0; i < n; i++) {
			a.pushNoClone(side.ai, depth > 0 && r.nextInt(100) < 55 ? build(side, r, depth - 1) : prim(r));
		}
		if (r.nextInt(100) < 5) a.put("k", 1L); // mode table
		return a;
	}

	private static Object prim(Random r) {
		return switch (r.nextInt(6)) {
			case 0 -> null;
			case 1, 2 -> (long) r.nextInt(5);
			case 3 -> r.nextInt(3) + 0.5;
			case 4 -> "s" + r.nextInt(3);
			default -> r.nextBoolean();
		};
	}

	private static LegacyArrayLeekValue binary(Side side, int d) throws LeekRunException {
		var a = new LegacyArrayLeekValue(side.ai);
		a.pushNoClone(side.ai, d == 0 ? null : binary(side, d - 1));
		a.pushNoClone(side.ai, d == 0 ? 1L : binary(side, d - 1));
		return a;
	}

	/** Une valeur : primitive, tableau neuf, ou tableau du pool (que put/push v1 recopie). */
	private static Object value(Side side, Random r) throws LeekRunException {
		int k = r.nextInt(100);
		if (k < 45) return prim(r);
		if (k < 70) return build(side, r, r.nextInt(3));
		return side.pool[r.nextInt(POOL)];
	}

	/** Un tableau du pool, ou un de ses sous-tableaux (lu par get : il est réalisé). */
	private static LegacyArrayLeekValue target(Side side, Random r) throws LeekRunException {
		LegacyArrayLeekValue a = side.pool[r.nextInt(POOL)];
		int d = r.nextInt(4);
		for (int i = 0; i < d && a.size() > 0; i++) {
			var v = a.get((long) r.nextInt(a.size()));
			if (!(v instanceof LegacyArrayLeekValue sub)) break;
			a = sub;
		}
		return a;
	}

	/** Une opération ; rend une description de son résultat. */
	private static String step(Side side, Random r) throws LeekRunException {
		var ai = side.ai;
		int op = r.nextInt(25);
		switch (op) {
			case 0, 1, 2 -> { // copie (paramètre, affectation)
				int i = r.nextInt(POOL);
				side.pool[i] = (LegacyArrayLeekValue) LeekOperations.clone(ai, target(side, r));
				return "copy";
			}
			case 3 -> { // copie de la valeur rendue au joueur
				return String.valueOf(LeekOperations.clone(ai, target(side, r)));
			}
			case 4, 5 -> {
				var t = target(side, r);
				return String.valueOf(t.get((long) r.nextInt(t.size() + 2) - 1));
			}
			case 6, 7 -> {
				var t = target(side, r);
				t.put((long) r.nextInt(t.size() + 1), value(side, r));
				return "put";
			}
			case 8 -> {
				var t = target(side, r);
				t.push(ai, value(side, r));
				return "push";
			}
			case 9 -> {
				return String.valueOf(target(side, r).pop(ai));
			}
			case 10 -> {
				return String.valueOf(target(side, r).shift(ai));
			}
			case 11 -> {
				var t = target(side, r);
				if (t.size() == 0) return "empty";
				return String.valueOf(t.remove(ai, r.nextInt(t.size())));
			}
			case 12 -> { // référence sur une case (@a[i], foreach @)
				var t = target(side, r);
				var b = t.getBox(ai, (long) r.nextInt(t.size() + 1));
				if (b != null) side.boxes.add(b);
				return String.valueOf(b == null ? null : b.get());
			}
			case 13 -> { // écriture par une référence gardée
				if (side.boxes.isEmpty()) return "nobox";
				// comme le code généré v1 (`r = v` : la valeur est copiée avant Box.set, qui ne copie pas)
				side.boxes.get(r.nextInt(side.boxes.size())).set(LeekOperations.clone(ai, value(side, r)));
				return "boxset";
			}
			case 14 -> {
				var t = target(side, r);
				return String.valueOf(t.put_inc(ai, (long) r.nextInt(t.size() + 1)));
			}
			case 15 -> {
				var t = target(side, r);
				t.sort(ai, r.nextBoolean() ? LegacyArrayLeekValue.ASC : LegacyArrayLeekValue.DESC);
				return "sort";
			}
			case 16 -> {
				target(side, r).reverse(ai);
				return "reverse";
			}
			case 17 -> { // parcours, valeurs et Box (foreach v1 avec @)
				var sb = new StringBuilder();
				var it = target(side, r).iterator();
				boolean ref = r.nextBoolean();
				while (it.hasNext()) {
					sb.append(ref ? ((Box) it.getValueBox()).get() : it.getValue(ai)).append(';');
					it.next();
				}
				return sb.toString();
			}
			case 18 -> {
				return String.valueOf(target(side, r).equals(ai, target(side, r)));
			}
			case 19 -> {
				return String.valueOf(target(side, r).inArray(ai, value(side, r)));
			}
			case 20 -> { // clé non entière : le tableau quitte le mode dense
				target(side, r).put("x", value(side, r));
				return "assoc";
			}
			case 21 -> {
				var t = target(side, r);
				return String.valueOf(t.arrayMap_v1_3(ai, new FunctionLeekValue<Object>(1) {
					@Override
					public Object run(AI ai, Object thiz, Object... values) throws LeekRunException {
						return values[0];
					}
				}));
			}
			case 22 -> {
				var t = target(side, r);
				// insert v1 ne copie pas sa valeur : un tableau du pool pourrait se contenir lui-même
				t.insert(ai, r.nextBoolean() ? prim(r) : build(side, r, 2), r.nextInt(t.size() + 1));
				return "insert";
			}
			case 23 -> {
				return String.valueOf(target(side, r).subArray_v1_3(ai, 0, 1));
			}
			default -> {
				return ai.string(target(side, r));
			}
		}
	}

	private static String guarded(Side side, long seed, long opsBudget, long ramBudget) {
		var ai = side.ai;
		ai.maxOperations = opsBudget >= 0 ? ai.operations() + opsBudget : NO_LIMIT;
		ai.setMaxRAM((int) (ramBudget >= 0 ? ai.ram() + ramBudget : Integer.MAX_VALUE));
		var sb = new StringBuilder();
		try {
			sb.append(step(side, new Random(seed)));
		} catch (LeekRunException e) {
			sb.append("! ").append(e.getError());
		} catch (RuntimeException e) {
			sb.append("!! ").append(e.getClass().getSimpleName());
		} catch (StackOverflowError e) {
			return STACK_OVERFLOW; // tableau qui se contient lui-même (insert ne copie pas) : profondeur propre à la JVM
		}
		ai.maxOperations = NO_LIMIT;
		ai.setMaxRAM(Integer.MAX_VALUE);
		return sb.toString();
	}

	/** Compteurs et tailles, sans lire les sous-tableaux (une lecture les réaliserait : on veut aussi des suites où ils restent virtuels). */
	private static String counters(Side side) {
		var sb = new StringBuilder("ops=").append(side.ai.operations()).append(" ram=").append(side.ai.ram());
		for (var a : side.pool) sb.append(" #").append(a.size());
		return sb.append(" boxes=").append(side.boxes.size()).toString();
	}

	private static String state(Side side) {
		var sb = new StringBuilder(counters(side));
		for (var a : side.pool) sb.append(" | ").append(a);
		for (var b : side.boxes) sb.append(" b:").append(b.get());
		return sb.toString();
	}

	private static void sequence(long seed, int steps) throws LeekRunException {
		var lazy = new Side(false);
		var eager = new Side(true);
		var r = new Random(seed);
		for (int i = 0; i < POOL; i++) {
			long s = r.nextLong();
			int depth = 1 + r.nextInt(4);
			lazy.pool[i] = build(lazy, new Random(s), depth);
			eager.pool[i] = build(eager, new Random(s), depth);
		}
		Assertions.assertEquals(counters(eager), counters(lazy), "construction, graine " + seed);
		for (int k = 0; k < steps; k++) {
			long s = r.nextLong();
			long ops = r.nextInt(100) < 15 ? r.nextInt(400) : -1;
			long ram = r.nextInt(100) < 15 ? r.nextInt(600) : -1;
			var a = guarded(lazy, s, ops, ram);
			var b = guarded(eager, s, ops, ram);
			if (a == STACK_OVERFLOW || b == STACK_OVERFLOW) return;
			Assertions.assertEquals(b, a, "graine " + seed + ", pas " + k);
			Assertions.assertEquals(counters(eager), counters(lazy), "graine " + seed + ", pas " + k);
		}
		Assertions.assertEquals(state(eager), state(lazy), "graine " + seed + ", fin");
		Assertions.assertEquals(counters(eager), counters(lazy), "graine " + seed + ", après lecture de tout");
	}

	@Test
	public void lazyCopyMatchesOriginalCopy() throws LeekRunException {
		int sequences = Integer.getInteger("lazyCopy.sequences", 1500);
		int steps = Integer.getInteger("lazyCopy.steps", 80);
		long base = Long.getLong("lazyCopy.seed", 1);
		for (int i = 0; i < sequences; i++) sequence(base + i, steps);
	}

	@Test
	public void lazyCopyChargesOnceAndSharesUntilRead() throws LeekRunException {
		var lazy = new Side(false);
		var eager = new Side(true);
		for (var side : new Side[] { lazy, eager }) {
			var tree = binary(side, 6);
			side.pool[0] = tree;
			side.pool[1] = (LegacyArrayLeekValue) LeekOperations.clone(side.ai, tree);
		}
		Assertions.assertEquals(eager.ai.operations(), lazy.ai.operations());
		Assertions.assertEquals(eager.ai.ram(), lazy.ai.ram());
		// Une copie paresseuse n'alloue qu'un tableau tant qu'on ne lit pas ses sous-tableaux
		Assertions.assertTrue(lazy.ai.alive.size() < eager.ai.alive.size());
	}

	static class GcAI extends AI {
		GcAI(boolean eager) {
			super(0, 1);
			maxOperations = NO_LIMIT;
			if (eager) eagerCopies = 1;
		}

		@Override
		public Object runIA(Session session) {
			return null;
		}

		/** RAM après des GC complets : ce que le GC peut rendre est rendu. */
		long settled() {
			for (int i = 0; i < 4; i++) {
				System.gc();
				getUsedRAM();
			}
			return getUsedRAM();
		}
	}

	private static LegacyArrayLeekValue binary(AI ai, int d) throws LeekRunException {
		var a = new LegacyArrayLeekValue(ai);
		a.pushNoClone(ai, d == 0 ? null : binary(ai, d - 1));
		a.pushNoClone(ai, d == 0 ? 1L : binary(ai, d - 1));
		return a;
	}

	/**
	 * Sous un vrai GC, la RAM d'un sous-tableau copié est rendue quand il devient inaccessible : écrasé alors qu'il
	 * est encore virtuel, lâché après avoir été lu, ou avec la copie entière.
	 */
	@Test
	public void ramIsReleasedLikeTheOriginalCopy() throws LeekRunException {
		var trace = new ArrayList<List<Long>>();
		for (boolean eager : new boolean[] { false, true }) {
			var ai = new GcAI(eager);
			var steps = new ArrayList<Long>();
			var tree = binary(ai, 7);
			var copy = (LegacyArrayLeekValue) LeekOperations.clone(ai, tree);
			steps.add(ai.settled());
			copy.put(0L, 1L); // sous-tableau encore virtuel écrasé
			steps.add(ai.settled());
			var child = (LegacyArrayLeekValue) copy.get(1L); // réalisé
			child.get(0L);
			steps.add(ai.settled());
			copy.put(1L, 2L); // lâché par la copie, encore tenu ici
			steps.add(ai.settled());
			child = null;
			steps.add(ai.settled());
			var copy2 = (LegacyArrayLeekValue) LeekOperations.clone(ai, tree);
			((LegacyArrayLeekValue) copy2.get(0L)).get(1L);
			steps.add(ai.settled());
			copy = null;
			copy2 = null;
			steps.add(ai.settled());
			steps.add(tree.size() + 0L); // garde l'arbre vivant jusqu'ici
			trace.add(steps);
		}
		Assertions.assertEquals(trace.get(1), trace.get(0));
	}
}
