package test;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map.Entry;
import java.util.Random;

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
 * Le mode dense de LegacyArrayLeekValue ne doit rien changer de visible. Le code d'origine (mode table) reste dans
 * la classe : deux IA reçoivent la même suite aléatoire d'opérations, l'une sur des tableaux qui naissent denses,
 * l'autre sur des tableaux matérialisés dès leur création. Après chaque pas : même résultat (identité des Box
 * comprise), même exception, mêmes opérations, même RAM, mêmes journaux, même contenu dans le même ordre.
 * Les pas couvrent les méthodes publiques, des clés hors du mode dense, des références gardées, des itérateurs
 * ouverts pendant des modifications, des fonctions qui modifient le tableau qu'on parcourt, et des limites
 * d'opérations et de RAM qui tombent au milieu d'un appel.
 */
public class TestLegacyArrayDense {

	private static final int POOL = 4;
	private static final long NO_LIMIT = Long.MAX_VALUE / 4;
	private static final String STACK_OVERFLOW = new String("débordement de pile");

	static class RamAI extends AI {
		RamAI(int version) {
			super(0, version);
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
			alive.add(obj); // sous-tableau d'une copie paresseuse v1, réalisé ou lâché
			return super.transferRAM(from, obj, ram);
		}
	}

	/** Une des deux exécutions. */
	static class Side {
		final RamAI ai;
		final boolean table;
		final LegacyArrayLeekValue[] pool = new LegacyArrayLeekValue[POOL];
		final List<Box> boxes = new ArrayList<>();
		final List<Iterator<Entry<Object, Object>>> iterators = new ArrayList<>();
		final List<Entry<Object, Object>> entries = new ArrayList<>();
		final StringBuilder logs = new StringBuilder();

		Side(int version, boolean table, long seed) throws LeekRunException {
			ai = new RamAI(version);
			ai.getRandom().seed(seed);
			ai.maxOperations = NO_LIMIT;
			ai.getLogs().setStream(log -> logs.append(log).append('\n'));
			this.table = table;
			for (int i = 0; i < POOL; i++) pool[i] = newArray();
		}

		LegacyArrayLeekValue newArray() throws LeekRunException {
			return adopt(new LegacyArrayLeekValue(ai));
		}

		LegacyArrayLeekValue adopt(LegacyArrayLeekValue a) {
			if (table) a.materialize();
			return a;
		}
	}

	/** Valeur abstraite, résolue de chaque côté. */
	private record Val(int kind, long n) {
		Object resolve(Side side) throws LeekRunException {
			return switch (kind) {
				case 0 -> null;
				case 1 -> n;
				case 2 -> n + 0.5;
				case 3 -> "s" + n;
				case 4 -> n % 2 == 0;
				case 5 -> side.pool[(int) n];
				case 6 -> side.adopt(new LegacyArrayLeekValue(side.ai, new Object[] { n, "x" }));
				case 7 -> side.boxes.isEmpty() ? null : side.boxes.get((int) (n % side.boxes.size())); // une Box comme valeur
				default -> throw new IllegalStateException();
			};
		}
	}

	private static Val randomVal(Random r) {
		int k = r.nextInt(100);
		if (k < 5) return new Val(0, 0);
		if (k < 55) return new Val(1, r.nextInt(7) - 1);
		if (k < 65) return new Val(2, r.nextInt(5));
		if (k < 73) return new Val(3, r.nextInt(3));
		if (k < 80) return new Val(4, r.nextInt(2));
		if (k < 88) return new Val(5, r.nextInt(POOL));
		if (k < 95) return new Val(6, r.nextInt(3));
		return new Val(7, r.nextInt(10));
	}

	/** Clé abstraite : surtout autour de la taille du tableau, parfois hors du mode dense. */
	private static Object randomKey(Random r, int size) {
		int k = r.nextInt(100);
		if (k < 60) return (long) r.nextInt(size + 2);
		if (k < 70) return (long) size;
		if (k < 75) return -1L;
		if (k < 78) return 1L << 40;
		if (k < 83) return r.nextBoolean() ? "a" : "1";
		if (k < 88) return r.nextInt(size + 1) + 0.7;
		if (k < 91) return null;
		if (k < 94) return true;
		return (long) Math.max(0, size - 1);
	}

	/** Fonction de rappel : rend une valeur, et parfois modifie un tableau du côté (celui qu'on parcourt, souvent). */
	private static FunctionLeekValue<Object> function(Side side, int arguments, int mode, int target) {
		return new FunctionLeekValue<Object>(arguments) {
			@Override
			public Object run(AI ai, Object thiz, Object... values) throws LeekRunException {
				var array = side.pool[target];
				switch (mode) {
					case 1 -> array.push(ai, 9L);
					case 2 -> array.remove(ai, (long) array.size() - 1);
					case 3 -> array.sort(ai, 0);
					case 4 -> array.unshift(ai, 7L);
					case 5 -> array.removeKey(ai, 0L);
					default -> {}
				}
				var last = values.length > 0 ? values[values.length - 1] : null;
				if (last instanceof Box<?> box) last = box.get();
				if (arguments == 2 && values.length == 2 && !(values[0] instanceof Box)) {
					// comparateur : un ordre total sur les nombres, sinon 0
					var a = values[0];
					var b = values[1];
					if (a instanceof Long x && b instanceof Long y) return (long) Long.compare(x, y);
					return 0L;
				}
				return last instanceof Long l ? l % 3 : last;
			}
		};
	}

	/** Lancement direct (les propriétés -Ddense.* n'atteignent pas la JVM des tests de Gradle). */
	public static void main(String[] args) throws Exception {
		new TestLegacyArrayDense().sameBehaviourAsTable();
		System.out.println("ok");
	}

	@Test
	public void sameBehaviourAsTable() throws Exception {
		int sequences = Integer.getInteger("dense.sequences", 200);
		int steps = Integer.getInteger("dense.steps", 120);
		long base = Long.getLong("dense.seed", 1);
		for (int version = Integer.getInteger("dense.version", 1); version <= 3; version++) {
			for (int s = 0; s < sequences; s++) {
				run(version, base + s * 7919L, steps);
			}
		}
	}

	/**
	 * Un itérateur arrivé au bout, sur un tableau qui rétrécit puis se matérialise sous un autre itérateur ouvert
	 * (`for (v in a) { if (v == 3) { pop(a); for (w in a) { unshift(a, 0); break } } }`) : hasNext reste faux.
	 */
	@Test
	public void finishedIteratorAfterShrinkAndMaterialize() throws Exception {
		for (boolean table : new boolean[] { false, true }) {
			var side = new Side(1, table, 1);
			var a = side.adopt(new LegacyArrayLeekValue(side.ai, new Object[] { 1L, 2L, 3L }));
			var outer = a.iterator();
			var seen = new ArrayList<Object>();
			while (outer.hasNext()) {
				var v = outer.next().getValue();
				seen.add(v);
				if (Long.valueOf(3).equals(v)) {
					a.pop(side.ai);
					var inner = a.iterator();
					inner.next();
					a.unshift(side.ai, 0L);
				}
			}
			if (!seen.equals(List.of(1L, 2L, 3L)) || !render(side, a).equals("[0:L0,1:L1,2:L2,]"))
				throw new AssertionError((table ? "table " : "dense ") + seen + " " + render(side, a));
		}
	}

	private static void run(int version, long seed, int steps) throws Exception {
		var dense = new Side(version, false, seed);
		var table = new Side(version, true, seed);
		var r = new Random(seed);
		var trace = new ArrayList<String>();
		for (int step = 0; step < steps; step++) {
			int op = r.nextInt(64);
			int target = r.nextInt(POOL);
			int other = r.nextInt(POOL);
			var key = randomKey(r, dense.pool[target].size());
			var val = randomVal(r);
			long n = r.nextInt(6) - 1;
			int mode = r.nextInt(10) < 7 ? 0 : 1 + r.nextInt(5);
			int fnTarget = r.nextInt(3) == 0 ? other : target;
			int budget = r.nextInt(12) == 0 ? r.nextInt(40) : -1;
			int ramBudget = r.nextInt(40) == 0 ? r.nextInt(40) : -1;
			int pick = r.nextInt(1000);
			if (Boolean.getBoolean("dense.trace")) System.err.println("== pas " + step + " op " + op);
			var a = apply(dense, op, target, other, key, val, n, mode, fnTarget, budget, ramBudget, pick);
			var b = apply(table, op, target, other, key, val, n, mode, fnTarget, budget, ramBudget, pick);
			if (a == STACK_OVERFLOW || b == STACK_OVERFLOW) return;
			trace.add("pas " + step + " op " + op + " t" + target + " o" + other + " k=" + key + " v=" + val + " n=" + n + " mode " + mode + "/" + fnTarget + " budget " + budget + "/" + ramBudget + " → " + a);
			if (!a.equals(b)) {
				var from = Math.max(0, trace.size() - 12);
				int d = 0;
				while (d < a.length() && d < b.length() && a.charAt(d) == b.charAt(d)) d++;
				int w0 = Math.max(0, d - 300);
				throw new AssertionError("v" + version + " graine " + seed + "\n" + String.join("\n", trace.subList(from, trace.size()).stream().map(t -> t.length() > 400 ? t.substring(0, 400) + "…" : t).toList())
					+ "\n  écart au caractère " + d + "\n  dense : …" + a.substring(w0, Math.min(a.length(), d + 300)) + "\n  table : …" + b.substring(w0, Math.min(b.length(), d + 300)));
			}
		}
	}

	private static String apply(Side side, int op, int target, int other, Object key, Val val, long n, int mode, int fnTarget, int budget, int ramBudget, int pick) {
		var ai = side.ai;
		var array = side.pool[target];
		var sb = new StringBuilder();
		long ops0 = ai.operations();
		// Limites finies même sans budget : pushAll(t, t) ou un rappel qui pousse court sans fin, comme à l'origine
		ai.maxOperations = ops0 + (budget >= 0 ? budget : 200_000);
		ai.setMaxRAM((int) (ai.ram() + (ramBudget >= 0 ? ramBudget : 4_000)));
		try {
			Object result = switch (op) {
				case 0, 1, 2 -> array.get(key);
				case 3 -> array.getLong(key instanceof Long l ? l : n);
				case 4, 5, 6, 7 -> array.put(key, val.resolve(side));
				case 8 -> array.putLong(key instanceof Long l ? l : n, val.resolve(side));
				case 9, 10, 11, 12 -> array.push(ai, val.resolve(side));
				case 13 -> array.pushNoClone(ai, val.resolve(side));
				case 14 -> keep(side, array.getBox(ai, key));
				case 15 -> keep(side, array.getOrCreate(ai, key));
				case 16 -> array.put_inc(ai, key);
				case 17 -> array.put_add_eq(ai, key, val.resolve(side));
				case 18 -> array.put_coalesce_eq(ai, key, val.resolve(side));
				case 19 -> array.pop(ai);
				case 20 -> array.shift(ai);
				case 21 -> array.unshift(ai, val.resolve(side));
				case 22 -> array.insert(ai, val.resolve(side), n);
				case 23 -> array.remove(ai, n);
				case 24 -> array.removeKey(ai, key);
				case 25 -> array.removeElement(ai, val.resolve(side));
				case 26 -> array.sort(ai, (pick % 9) - 1);
				case 27 -> array.reverse(ai);
				case 28 -> array.assocReverse(ai);
				case 29 -> side.pool[other] = side.adopt(array.arraySort_v1_3(ai));
				case 30 -> {
					var sorted = array.arraySort_v1_3(ai, function(side, pick % 2 == 0 ? 2 : 4, mode, fnTarget));
					yield sorted == null ? null : (side.pool[other] = side.adopt(sorted));
				}
				case 31 -> array.inArray(ai, val.resolve(side));
				case 32 -> array.search(ai, val.resolve(side));
				case 33 -> array.search(ai, val.resolve(side), n);
				case 34 -> array.join(ai, ",");
				case 35 -> array.string(ai, LeekOperations.newVisitedSet());
				case 36 -> array.export(ai, LeekOperations.newVisitedSet());
				case 37 -> array.equals(ai, side.pool[other]);
				case 38 -> array.equals(ai, val.resolve(side));
				case 39 -> array.add_eq(ai, side.pool[other]);
				case 40 -> side.pool[other] = side.adopt((LegacyArrayLeekValue) LeekOperations.clone(ai, array));
				case 41 -> array.arrayMin(ai);
				case 42 -> array.sum(ai);
				case 43 -> array.subArray_v1_3(ai, Math.max(0, n), Math.max(0, n) + pick % 3);
				case 44 -> array.fill(ai, val.resolve(side), Math.max(0, n));
				case 45 -> array.pushAll(ai, side.pool[other]);
				case 46 -> keep(side, pick % 2 == 0 ? array.end() : array.start());
				case 47 -> array.arrayIter(ai, function(side, 1 + pick % 2, mode, fnTarget));
				case 48 -> array.arrayMap_v1_3(ai, function(side, 1 + pick % 2, mode, fnTarget));
				case 49 -> array.arrayFilter_v1_3(ai, function(side, 1 + pick % 2, mode, fnTarget));
				case 50 -> array.arrayPartition_v1_3(ai, function(side, 1 + pick % 2, mode, fnTarget));
				case 51 -> array.arrayFoldLeft(ai, function(side, 2, mode, fnTarget), 0L);
				case 52 -> array.arrayFoldRight(ai, function(side, 2, mode, fnTarget), 0L);
				case 53 -> array.some(ai, function(side, 3, mode, fnTarget));
				case 54 -> array.keySort(ai, pick % 2);
				case 55 -> array.assocSort(ai, pick % 2);
				case 56 -> { // ouvrir un parcours (foreach du code généré)
					side.iterators.add(array.iterator());
					yield side.iterators.size();
				}
				case 57, 58, 59 -> { // un pas de parcours : next() puis clé et valeur de l'entrée, ou lecture au curseur
					if (side.iterators.isEmpty()) yield "aucun";
					var it = (LegacyArrayLeekValue.ArrayIterator) side.iterators.get(pick % side.iterators.size());
					if (!it.hasNext()) yield "fin";
					if (op == 59 && pick % 3 == 0) yield "curseur " + it.key() + " = " + render(side, it.value());
					if (op == 59 && pick % 3 == 1) yield keep(side, (Box) it.getValueBox());
					var entry = it.next();
					yield entry == null ? "null" : entry.getKey() + " = " + render(side, entry.getValue());
				}
				case 60 -> { // une référence gardée : lecture, écriture, incrément
					if (side.boxes.isEmpty()) yield "aucune";
					var box = side.boxes.get(pick % side.boxes.size());
					if (pick % 3 == 0) yield box.set(val.resolve(side));
					if (pick % 3 == 1) yield box.increment();
					yield render(side, box.get());
				}
				case 61 -> {
					var f = side.pool[other];
					yield setForSet(f, ai, key, val.resolve(side));
				}
				case 62 -> side.pool[target] = side.newArray();
				default -> side.pool[target] = side.adopt(new LegacyArrayLeekValue(ai, new Object[] { val.resolve(side), n, "z" }));
			};
			sb.append("= ").append(render(side, result));
		} catch (LeekRunException e) {
			sb.append("! ").append(e.getError());
		} catch (RuntimeException e) {
			var cause = e.getCause() != null ? e.getCause() : e;
			sb.append("!! ").append(cause.getClass().getSimpleName());
			if (cause instanceof LeekRunException l) sb.append(' ').append(l.getError());
		} catch (StackOverflowError e) {
			return STACK_OVERFLOW; // tableau qui se contient lui-même : la profondeur atteinte dépend de la JVM
		} catch (Exception e) {
			sb.append("!!! ").append(e);
		}
		ai.maxOperations = NO_LIMIT;
		ai.setMaxRAM(Integer.MAX_VALUE);
		sb.append(" | ops ").append(ai.operations() - ops0).append(" | ram ").append(ai.ram());
		for (int i = 0; i < POOL; i++) sb.append(" | t").append(i).append(' ').append(side.pool[i].size()).append(' ').append(render(side, side.pool[i]));
		sb.append(" | logs ").append(side.logs);
		return sb.toString();
	}

	private static Object setForSet(LegacyArrayLeekValue array, AI ai, Object key, Object value) throws LeekRunException {
		array.setForSet(array.getOrCreateForSet(ai, key), value);
		return null;
	}

	private static Object keep(Side side, Box box) {
		if (box != null && !side.boxes.contains(box)) side.boxes.add(box);
		return box;
	}

	/**
	 * Rendu sans opération : valeurs, clés, ordre, identité des Box et des tableaux du réservoir. Un tableau du
	 * réservoir imbriqué s'écrit par son nom (son contenu est rendu à part), et le rendu est plafonné : des tableaux
	 * partagés à plusieurs niveaux le feraient sinon exploser.
	 */
	private static String render(Side side, Object value) {
		var sb = new StringBuilder();
		render(side, value, new IdentityHashMap<>(), sb, true);
		return sb.toString();
	}

	private static void render(Side side, Object value, IdentityHashMap<Object, Boolean> visited, StringBuilder sb, boolean top) {
		if (sb.length() > 20_000) {
			sb.append('…');
			return;
		}
		if (value instanceof Box<?> box) {
			int index = -1;
			for (int i = 0; i < side.boxes.size(); i++) if (side.boxes.get(i) == box) index = i;
			sb.append("Box#").append(index).append('(');
			render(side, box.get(), visited, sb, false);
			sb.append(')');
			return;
		}
		if (value instanceof LegacyArrayLeekValue array) {
			for (int i = 0; i < POOL; i++) {
				if (side.pool[i] == array) {
					sb.append('t').append(i);
					if (!top) return;
				}
			}
			if (visited.containsKey(array)) {
				sb.append("<…>");
				return;
			}
			visited.put(array, true);
			sb.append('[');
			var it = array.iterator();
			while (it.hasNext()) {
				sb.append(it.key()).append(':');
				render(side, it.value(), visited, sb, false);
				sb.append(',');
				it.next();
			}
			visited.remove(array);
			sb.append(']');
			return;
		}
		sb.append(renderScalar(value));
	}

	private static String renderScalar(Object value) {
		if (value == null) return "null";
		return value.getClass().getSimpleName().charAt(0) + String.valueOf(value);
	}
}
