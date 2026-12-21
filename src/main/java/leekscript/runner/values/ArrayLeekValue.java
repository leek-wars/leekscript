package leekscript.runner.values;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.Map.Entry;

import tools.jackson.databind.node.ArrayNode;

import leekscript.AILog;
import leekscript.runner.AI;
import leekscript.runner.AI.RamUsage;
import leekscript.runner.LeekOperations;
import leekscript.runner.LeekRunException;
import leekscript.runner.LeekValueComparator;
import leekscript.runner.LeekValueManager;
import leekscript.util.Json;
import leekscript.common.Error;
import leekscript.common.Type;

public class ArrayLeekValue extends ArrayList<Object> implements GenericArrayLeekValue {

	private static final int READ_OPERATIONS = 1;
	private static final int WRITE_OPERATIONS = 2;
	private static final int MAX_SIZE = 10_000_000;

	public final static int ASC = 0;
	public final static int DESC = 1;
	public final static int RANDOM = 2;

	static class ElementComparator implements Comparator<Object> {

		private final int mOrder;

		public final static int SORT_ASC = 0;
		public final static int SORT_DESC = 1;

		// Stateless apart from mOrder → singletons pour éviter l'alloc
		// par appel à sort/arraySort (cas commun : ASC).
		public static final ElementComparator ASC_COMPARATOR = new ElementComparator(SORT_ASC, false);
		public static final ElementComparator DESC_COMPARATOR = new ElementComparator(SORT_DESC, false);
		// v5 : un entier et un réel comparés exactement (cf LeekValueComparator.compareNumbers)
		public static final ElementComparator ASC_EXACT = new ElementComparator(SORT_ASC, true);
		public static final ElementComparator DESC_EXACT = new ElementComparator(SORT_DESC, true);

		private final boolean exact;

		/** Ordre décroissant ? (Sur des cases toutes entières, toutes réelles ou toutes booléennes, l'ordre est celui de Long, Double ou Boolean.compare.) */
		boolean descending() {
			return mOrder == SORT_DESC;
		}

		private ElementComparator(int order, boolean exact) {
			mOrder = order;
			this.exact = exact;
		}

		public static ElementComparator of(AI ai, boolean desc) {
			boolean exact = ai.getVersion() >= 5;
			return desc ? (exact ? DESC_EXACT : DESC_COMPARATOR) : (exact ? ASC_EXACT : ASC_COMPARATOR);
		}

		@Override
		public int compare(Object v1, Object v2) {
			try {
				if (mOrder == SORT_ASC)
					return compareAsc(v1, v2);
				else if (mOrder == SORT_DESC)
					return compareAsc(v2, v1);
			} catch (Exception e) {
				e.printStackTrace();
			}
			return 0;
		}

		public int compareAsc(Object v1, Object v2) throws LeekRunException {
			var type1 = LeekValueManager.getType(v1);
			var type2 = LeekValueManager.getType(v2);
			if (type1 != type2)
				return type1 - type2;

			if (type1 == LeekValueType.BOOLEAN) {
				return Boolean.compare((Boolean) v1, (Boolean) v2);
			} else if (type1 == LeekValueType.NUMBER) {
				if (v1 instanceof Long l1 && v2 instanceof Long l2) {
					return Long.compare(l1, l2);
				}
				// big_integer : comparaison EXACTE (Double.compare perdrait les
				// chiffres au-delà de 2^53 -> gros entiers mal triés). #bigint
				if ((v1 instanceof BigIntegerValue || v2 instanceof BigIntegerValue)
						&& BigIntegerValue.isIntegerLike(v1) && BigIntegerValue.isIntegerLike(v2)) {
					return BigIntegerValue.compareIntegers(v1, v2);
				}
				if (exact) return LeekValueComparator.compareNumbers((Number) v1, (Number) v2);
				return Double.compare(((Number) v1).doubleValue(), ((Number) v2).doubleValue());
			} else if (type1 == LeekValueType.STRING) {
				return ((String) v1).compareTo((String) v2);
			} else if (type1 == LeekValueType.ARRAY) {
				return Integer.compare(((ArrayLeekValue) v1).size(), ((ArrayLeekValue) v2).size());
			}
			return 0;
		}
	}

	public static class ArrayIterator implements Iterator<Entry<Object, Object>>, Entry<Object, Object> {

		private ArrayLeekValue array;
		private int i = 0;
		private long currentKey;
		private Object currentValue;

		public ArrayIterator(ArrayLeekValue array) {
			this.array = array;
		}

		@Override
		public boolean hasNext() {
			return i < array.size();
		}

		/**
		 * L'iterator se sert lui-même d'Entry pour éviter d'allouer un
		 * SimpleEntry par itération. Le foreach compilé d'un conteneur typé
		 * tableau ou `any` passe par AI.foreachIterator, qui suit le même
		 * parcours : garder les deux identiques. L'Entry
		 * retournée est invalidée par le prochain appel à {@code next()} ;
		 * copier via {@code Map.entry(e.getKey(), e.getValue())} si besoin
		 * de la conserver.
		 */
		@Override
		public Entry<Object, Object> next() {
			currentKey = i;
			currentValue = array.get(i);
			i++;
			return this;
		}

		@Override
		public Object getKey() { return currentKey; }

		@Override
		public Object getValue() { return currentValue; }

		@Override
		public Object setValue(Object value) {
			throw new UnsupportedOperationException();
		}
	}

	// Coût d'un tableau vide, en cases de RAM (8 octets) : l'objet, sa liste et son RamUsage
	private static final int BASE_RAM = 11;

	private AI ai;
	public final int id;
	private final RamUsage ram;

	public ArrayLeekValue(AI ai) throws LeekRunException {
		this.ai = ai;
		this.id = ai.getNextObjectID();
		this.ram = ai.allocateRAM(this, BASE_RAM);
	}

	public void rebind(AI ai, Set<Object> visited) {
		if (!visited.add(this)) return;
		this.ai = ai;
		for (var value : this) {
			LeekOperations.rebind(ai, value, visited);
		}
	}

	/** Pour PrimitiveArrayLeekValue (`primitive` ne fait que distinguer cette surcharge) : liste héritée vide, RAM d'un tableau de `elements` cases. */
	ArrayLeekValue(AI ai, int elements, boolean primitive) throws LeekRunException {
		this.ai = ai;
		this.id = ai.getNextObjectID();
		this.ram = ai.allocateRAM(this, BASE_RAM + elements);
	}

	public ArrayLeekValue(AI ai, int capacity) throws LeekRunException {
		super(Math.min(MAX_SIZE, capacity));
		this.ai = ai;
		this.id = ai.getNextObjectID();
		this.ram = ai.allocateRAM(this, BASE_RAM);
	}

	public ArrayLeekValue(AI ai, Object values[]) throws LeekRunException {
		super(values.length);
		this.ai = ai;
		this.id = ai.getNextObjectID();
		for (var value : values) {
			add(value);
		}
		this.ram = ai.allocateRAM(this, BASE_RAM + values.length);
	}

	public ArrayLeekValue(AI ai, List<Object> values) throws LeekRunException {
		super(values);
		this.ai = ai;
		this.id = ai.getNextObjectID();
		this.ram = ai.allocateRAM(this, BASE_RAM + values.size());
	}

	public ArrayLeekValue(AI ai, ArrayLeekValue array) throws LeekRunException {
		this(ai, array, 1);
	}

	public ArrayLeekValue(AI ai, ArrayLeekValue array, int level) throws LeekRunException {
		this.ai = ai;
		this.id = ai.getNextObjectID();
		this.ram = ai.allocateRAM(this, BASE_RAM + array.size());
		for (var value : array) {
			if (level == 1) {
				add(value);
			} else {
				add(LeekOperations.clone(ai, value, level - 1));
			}
		}
	}

	/**
	 * Copie à `level` niveaux, comme `new ArrayLeekValue(ai, this, level)` (un tableau primitif garde son genre).
	 * Pas `copy` : une classe LeekScript qui étend Array en hériterait, masquant le helper copy de l'IA.
	 */
	public ArrayLeekValue copyArray(AI ai, int level) throws LeekRunException {
		return new ArrayLeekValue(ai, this, level);
	}

	public long count(AI ai) {
		return size();
	}

	public Object putv4(Object keyValue, Object value) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		return storeAt(boundedIndex(ai, keyValue), value);
	}

	/** putv4 d'un indice entier (cf AI.putv4Long) : même comptage, mêmes bornes, sans emballer l'indice. */
	public Object putv4At(long key, Object value) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		return storeAt(boundedIndex(ai, (int) key), value);
	}

	/** putv4, l'indice borné (cf boundedIndex) : rien hors bornes. */
	private Object storeAt(int i, Object value) {
		if (i < 0) return null;
		set(i, value);
		return value;
	}

	public Object put(Object keyValue, Object value) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		int i = ai.integer(keyValue);
		if (i < 0) i += size();
		if (i < 0 || i >= size()) {
			throw new LeekRunException(Error.ARRAY_OUT_OF_BOUND, new String[] {
				String.valueOf(i),
				String.valueOf(size())
			});
		}
		set(i, value);
		return value;
	}

	public Object put_inc(AI ai, Object key) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		int i = boundedIndex(ai, key);
		if (i < 0) return null;
		var previous_value = get(i);
		set(i, ai.add(previous_value, 1l));
		return previous_value;
	}

	public Object put_pre_inc(AI ai, Object key) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		int i = boundedIndex(ai, key);
		if (i < 0) return null;
		var new_value = ai.add(get(i), 1l);
		set(i, new_value);
		return new_value;
	}

	public Object put_dec(AI ai, Object key) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		int i = boundedIndex(ai, key);
		if (i < 0) return null;
		var previous_value = get(i);
		set(i, ai.sub(previous_value, 1l));
		return previous_value;
	}

	public Object put_pre_dec(AI ai, Object key) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		int i = boundedIndex(ai, key);
		if (i < 0) return null;
		var new_value = ai.sub(get(i), 1l);
		set(i, new_value);
		return new_value;
	}

	public Object put_add_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		int i = boundedIndex(ai, key);
		if (i < 0) return null;
		var new_value = ai.addAssign(get(i), value);
		set(i, new_value);
		return new_value;
	}

	public Object put_coalesce_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		int i = boundedIndex(ai, key);
		if (i < 0) return null;
		var current = get(i);
		var new_value = current != null ? current : value;
		set(i, new_value);
		return new_value;
	}

	public Object put_sub_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		int i = boundedIndex(ai, key);
		if (i < 0) return null;
		var new_value = ai.sub(get(i), value);
		set(i, new_value);
		return new_value;
	}

	public Object put_mul_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		int i = boundedIndex(ai, key);
		if (i < 0) return null;
		var new_value = ai.mul(get(i), value);
		set(i, new_value);
		return new_value;
	}

	public Object put_pow_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		int i = boundedIndex(ai, key);
		if (i < 0) return null;
		var new_value = ai.pow(get(i), value);
		set(i, new_value);
		return new_value;
	}

	public Object put_div_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		int i = boundedIndex(ai, key);
		if (i < 0) return null;
		var new_value = ai.div(get(i), value);
		set(i, new_value);
		return new_value;
	}

	public Object put_intdiv_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		int i = boundedIndex(ai, key);
		if (i < 0) return 0l;
		var new_value = ai.intdivAny(get(i), value);
		set(i, new_value);
		return new_value;
	}

	public Object put_mod_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		int i = boundedIndex(ai, key);
		if (i < 0) return null;
		var new_value = ai.mod(get(i), value);
		set(i, new_value);
		return new_value;
	}

	public Object put_bor_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		int i = boundedIndex(ai, key);
		if (i < 0) return 0l;
		var new_value = ai.borAny(get(i), value);
		set(i, new_value);
		return new_value;
	}

	/** Comme put_add_eq & co, la valeur rangée étant convertie vers `target` (cf AI.ArithmeticOperation). */
	public Object put_arithmetic_eq(AI ai, Object key, Object value, AI.ArithmeticOperation operation, Type target) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		int i = boundedIndex(ai, key);
		if (i < 0) return null;
		var result = ai.arithmetic(operation, get(i), value);
		set(i, ai.convertTo(result, target));
		return result;
	}

	/** Comme put_bor_eq & co, résultat converti vers `target` (cf AI.BitOperation). */
	public Object put_bit_eq(AI ai, Object key, Object value, AI.BitOperation operation, Type target) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		int i = boundedIndex(ai, key);
		if (i < 0) return 0l;
		var new_value = ai.convertTo(ai.bitAny(operation, get(i), value), target);
		set(i, new_value);
		return new_value;
	}

	public Object put_band_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		int i = boundedIndex(ai, key);
		if (i < 0) return 0l;
		var new_value = ai.bandAny(get(i), value);
		set(i, new_value);
		return new_value;
	}

	public Object put_bxor_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		int i = boundedIndex(ai, key);
		if (i < 0) return 0l;
		var new_value = ai.bxorAny(get(i), value);
		set(i, new_value);
		return new_value;
	}

	public Object put_shl_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		int i = boundedIndex(ai, key);
		if (i < 0) return 0l;
		var new_value = ai.shlAny(get(i), value);
		set(i, new_value);
		return new_value;
	}

	public Object put_shr_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		int i = boundedIndex(ai, key);
		if (i < 0) return 0l;
		var new_value = ai.shrAny(get(i), value);
		set(i, new_value);
		return new_value;
	}

	public Object put_ushr_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.WRITE_OPERATIONS);
		int i = boundedIndex(ai, key);
		if (i < 0) return 0l;
		var new_value = ai.ushrAny(get(i), value);
		set(i, new_value);
		return new_value;
	}

	public Object shuffle(AI ai) throws LeekRunException {
		sort(ai, RANDOM);
		return null;
	}

	public String join(AI ai, String sep) throws LeekRunException {
		ai.ops(1 + size() * 2);
		// Les morceaux d'abord, puis la chaîne d'un coup à sa taille (String.join), plutôt qu'un
		// StringBuilder agrandi puis recopié ; opérations et contrôle de longueur dans le même ordre
		var parts = new String[size()];
		int n = 0;
		int length = 0;
		for (Object val : this) {
			if (n > 0) length += sep.length();
			var part = ai.string(val);
			// Un string() d'utilisateur peut changer le tableau pendant le parcours
			if (n == parts.length) parts = Arrays.copyOf(parts, n * 2 + 1);
			parts[n++] = part;
			length += part.length();
			ai.checkStringLength(length);
		}
		ai.stringOps(length);
		return String.join(sep, n == parts.length ? parts : Arrays.copyOf(parts, n));
	}

	public String string(AI ai, Set<Object> visited) throws LeekRunException {
		visited.add(this);
		return toString(ai, visited);
	}

	public Object add_eq(AI ai, Object value) throws LeekRunException {
		if (value instanceof ArrayLeekValue) {
			pushAll(ai, (ArrayLeekValue) value);
		} else {
			push(ai, value);
		}
		return this;
	}

	public ArrayNode toJSON(AI ai) throws LeekRunException {
		return toJSON(ai, new HashSet<>());
	}

	public ArrayNode toJSON(AI ai, HashSet<Object> visited) throws LeekRunException {
		if (!visited.add(this)) return null;
		try {
			ArrayNode a = Json.createArray();
			for (var v : this) {
				a.addPOJO(ai.toJSON(v, visited));
			}
			return a;
		} finally {
			visited.remove(this);
		}
	}

	/**
	 * Retourne la valeur à pour une clé donnée
	 *
	 * @param key
	 *            Clé dont on veut la valeur
	 * @return Valeur à la clé donnée
	 * @throws LeekRunException
	 */
	public Object get(AI ai, Object key) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.READ_OPERATIONS);
		return boundedGet(ai, ai.longint(key));
	}

	/** get(AI, Object) d'un indice entier (cf AI.getLong) : même comptage, mêmes bornes, sans emballer l'indice. */
	public Object getAt(AI ai, long i) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.READ_OPERATIONS);
		return boundedGet(ai, i);
	}

	/** La case `i` (négatif : depuis la fin), null et une erreur hors bornes ; sans opération. */
	private Object boundedGet(AI ai, long i) throws LeekRunException {
		if (i < 0) i += size();
		if (i < 0 || i >= size()) {
			wrongIndexError(ai, i);
			return null;
		}
		return get((int) i);
	}

	public Object arrayGet(AI ai, long index) throws LeekRunException {
		return arrayGet(ai, index, null);
	}

	public Object arrayGet(AI ai, long index, Object defaultValue) throws LeekRunException {
		if (index < 0) index += size();
		if (index < 0 || index >= size()) return defaultValue;
		return get((int) index);
	}

	void wrongIndexError(AI ai, long i) throws LeekRunException {
		ai.addSystemLog(AILog.ERROR, Error.ARRAY_OUT_OF_BOUND, new String[] {
			String.valueOf(i),
			String.valueOf(size())
		});
	}

	/**
	 * Normalise (négatif → +size) et vérifie les bornes. Retourne -1 et logge
	 * une erreur si l'index est hors-bornes ; sinon retourne l'index valide.
	 */
	private int boundedIndex(AI ai, Object key) throws LeekRunException {
		return boundedIndex(ai, (int) ai.integer(key));
	}

	private int boundedIndex(AI ai, int i) throws LeekRunException {
		if (i < 0) i += size();
		if (i < 0 || i >= size()) {
			wrongIndexError(ai, i);
			return -1;
		}
		return i;
	}

	public Object get(Object key) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.READ_OPERATIONS);
		var i = ai.longint(key);
		if (i < 0) i += size();
		if (i < 0 || i >= size()) {
			wrongIndexError(ai, i);
			return null;
		}
		return get((int) i);
	}

	public Object get(long index) throws LeekRunException {
		ai.opsNoCheck(ArrayLeekValue.READ_OPERATIONS);
		if (index < 0) index += size();
		if (index < 0 || index >= size()) {
			wrongIndexError(ai, index);
			return null;
		}
		return get((int) index);
	}

	public long search(AI ai, Object value) throws LeekRunException {
		ai.opsNoCheck(1);
		for (var i = 0; i < size(); ++i) {
			var e = get(i);
			if (ai.equals_equals(value, e)) {
				ai.ops(i);
				return (long) i;
			}
		}
		ai.ops(size());
		return -1l;
	}

	/**
	 * Retourne la clé associé à une valeur
	 *
	 * @param value
	 *            Valeur à rechercher
	 * @param pos
	 * @return Clé associée à la valeur ou null si la valeur n'existe pas
	 * @throws LeekRunException
	 */
	public long search(AI ai, Object value, long pos) throws LeekRunException {
		ai.opsNoCheck(1);
		// v5 : même égalité que search(v) et inArray (`1 == 1.0`)
		boolean loose = ai.getVersion() >= 5;
		// v5 : bornée avant la conversion en int, qui ramenait une position de 2^32 au début
		int from = loose ? (int) Math.min(Math.max(0, pos), size()) : Math.max(0, (int) pos);
		for (var i = from; i < size(); ++i) {
			var e = get(i);
			if (loose ? ai.equals_equals(value, e) : ai.valueEquals(value, e)) {
				ai.ops(i);
				return (long) i;
			}
		}
		ai.ops(size());
		return -1l;
	}

	public boolean operatorIn(Object value) throws LeekRunException {
		return search(ai, value) != -1;
	}

	/**
	 * Supprime un objet par sa clé
	 *
	 * @param key
	 *            Clé à supprimer
	 * @throws LeekRunException
	 */
	public Object remove(AI ai, long key) throws LeekRunException {
		int numMoved = size() - (int) key - 1;
		ai.ops(1 + Math.max(0, numMoved));
		try {
			var result = remove((int) key);
			ai.decreaseRAM(ram, 1);
			return result;
		} catch (IndexOutOfBoundsException e) {
			wrongIndexError(ai, (int) key);
			return null;
		}
	}

	/**
	 * Trie le tableau
	 *
	 * @param comparator
	 * @throws LeekRunException
	 */
	public Object sort(AI ai) throws LeekRunException {
		ai.ops(1 + (int) (5 * size() * Math.log(size())));
		Collections.sort(this, ElementComparator.of(ai, false));
		return null;
	}

	/**
	 * Trie le tableau
	 *
	 * @param comparator
	 * @throws LeekRunException
	 */
	public Object sort(AI ai, long comparator) throws LeekRunException {
		ai.ops(1 + (int) (5 * size() * Math.log(size())));
		if (comparator == RANDOM) {
			Collections.shuffle(this, new Random(ai.getRandom().getInt(0, Integer.MAX_VALUE - 1)));
		} else {
			Collections.sort(this, ElementComparator.of(ai, comparator == ElementComparator.SORT_DESC));
		}
		return null;
	}

	/**
	 * Trie le tableau
	 *
	 * @param comparator
	 * @throws LeekRunException
	 */
	public void sort(AI ai, Comparator<Object> comparator) throws LeekRunException {
		ai.ops(1 + (int) (5 * size() * Math.log(size())));
		Collections.sort(this, comparator);
	}

	public ArrayLeekValue arraySort(AI ai) throws LeekRunException {
		ai.ops(1 + (int) (5 * size() * Math.log(size())));
		var result = copyArray(ai, 1);
		Collections.sort(result, ElementComparator.of(ai, false));
		return result;
	}

	public ArrayLeekValue arraySort(AI ai, FunctionLeekValue<?> function) throws LeekRunException {
		ai.ops(1 + (int) (5 * size() * Math.log(size())));
		var result = copyArray(ai, 1);
		try {
			Collections.sort(result, (o1, o2) -> {
				try {
					return ai.signum(function.run(ai, null, o1, o2));
				} catch (LeekRunException e) {
					// Seule l'exception vérifiée est emballée : une autre erreur du comparateur
					// (NullPointerException…) sort avec sa propre pile, qui contient les lignes
					// du comparateur ; emballée, la trace s'arrêtait à l'appel d'arraySort.
					throw new RuntimeException(e);
				}
			});
		} catch (RuntimeException e) {
			// Le comparateur emballe l'erreur du joueur (opérations, mémoire…) : elle sort
			// telle quelle d'arraySort, comme d'arraySort_v1_3, même imbriqué.
			if (e.getCause() instanceof LeekRunException lre) throw lre;
			throw e;
		}
		return result;
	}

	/**
	 * Inverse l'ordre
	 *
	 * @throws LeekRunException
	 */
	public Object reverse(AI ai) throws LeekRunException {
		ai.ops(1 + size());
		Collections.reverse(this);
		return null;
	}

	public Object removeElement(AI ai, Object value) throws LeekRunException {
		ai.ops(1 + size());
		if (remove(value)) {
			ai.decreaseRAM(ram, 1);
		}
		return null;
	}

	/**
	 * Ajouter un élément à la fin du array
	 *
	 * @param value
	 *            Element à ajouter
	 * @throws LeekRunException
	 */
	@Override
	public Object push(AI ai, Object value) throws LeekRunException {
		ai.increaseRAM(ram, 1);
		add(value);
		return null;
	}

	public Object pushNoClone(AI ai, Object value) throws LeekRunException {
		ai.increaseRAM(ram, 1);
		add(value);
		return null;
	}

	public Object pushAll(AI ai, ArrayLeekValue other) throws LeekRunException {
		ai.increaseRAM(ram, other.size());
		ai.ops(1 + other.size());
		addAll(other);
		return null;
	}

	/**
	 * Ajouter un élément au début du array (décale les index numériques)
	 *
	 * @param value
	 *            Element à ajouter
	 * @throws LeekRunException
	 */
	public Object unshift(AI ai, Object value) throws LeekRunException {
		ai.increaseRAM(ram, 1);
		ai.ops(1 + size());
		add(0, value);
		return null;
	}

	public Object insert(AI ai, Object value, long position) throws LeekRunException {
		if (position < 0) position += size();
		try {
			int shifted = size() - (int) position;
			ai.ops(1 + Math.max(0, shifted));
			add((int) position, value);
			ai.increaseRAM(ram, 1);
		} catch (IndexOutOfBoundsException e) {
			wrongIndexError(ai, (int) position);
		}
		return null;
	}

	/** La RAM du tableau augmentée de `n` cases. */
	protected final void increaseRAM(AI ai, int n) throws LeekRunException {
		ai.increaseRAM(ram, n);
	}

	public Object fill(AI ai, Object value) throws LeekRunException {
		return fill(ai, value, size());
	}

	public Object fill(AI ai, Object value, long size) throws LeekRunException {
		// Au-delà d'un int, le cast rendrait une taille négative et un compteur de RAM négatif
		if (size > Integer.MAX_VALUE) throw new LeekRunException(Error.OUT_OF_MEMORY);
		ai.ops(1, Math.max(0, (int) size));
		if (size >= size()) { // Agrandissement
			var to_add = (int) size - size();
			ai.increaseRAM(ram, to_add);
			Collections.fill(this, value);
			ensureCapacity((int) size);
			for (int i = 0; i < to_add; ++i) {
				add(value);
			}
		} else {
			for (int i = 0; i < size; ++i) {
				set(i, value);
			}
		}
		return null;
	}

	public double average(AI ai) throws LeekRunException {
		ai.ops(1 + 2 * size());
		double average = 0;
		for (var val : this) {
			average += ai.real(val);
		}
		if (average == 0)
			return 0.0;
		return average / size();
	}

	public double sum(AI ai) throws LeekRunException {
		ai.ops(1 + 2 * size());
		double somme = 0;
		for (var val : this) {
			somme += ai.real(val);
		}
		return somme;
	}

	public Object arrayMin(AI ai) throws LeekRunException {
		boolean exact = ai.getVersion() >= 5;
		ai.ops(1 + 2 * size());
		if (size() == 0) return null;
		Object min_value = get(0);
		for (int i = 1; i < size(); ++i) {
			var val = get(i);
			if (LeekValueComparator.compareAsc(val, min_value, exact) < 0)
				min_value = val;
		}
		return min_value;
	}

	public Object arrayMax(AI ai) throws LeekRunException {
		boolean exact = ai.getVersion() >= 5;
		ai.ops(1 + 2 * size());
		if (size() == 0) return null;
		Object max_value = get(0);
		for (int i = 1; i < size(); ++i) {
			var val = get(i);
			if (LeekValueComparator.compareAsc(val, max_value, exact) > 0)
				max_value = val;
		}
		return max_value;
	}

	// Résultat rempli par des ajouts bruts : sa RAM recalée sur sa taille, sur son propre compteur
	private ArrayLeekValue counted(AI ai) throws LeekRunException {
		ai.increaseRAM(ram, BASE_RAM + size() - ram.getValue());
		return this;
	}

	public ArrayLeekValue arrayMap(AI ai, FunctionLeekValue function) throws LeekRunException {
		ai.ops(1 + 2 * size());
		var result = new ArrayLeekValue(ai, size());
		for (int i = 0; i < size(); ++i) {
			result.add(function.run(ai, null, get(i), (long) i, this));
		}
		return result.counted(ai);
	}

	public ArrayLeekValue arraySlice(AI ai, Object start) throws LeekRunException {
		return arraySlice(ai, start, null, 1);
	}

	public ArrayLeekValue arraySlice(AI ai, Object start, Object end) throws LeekRunException {
		return arraySlice(ai, start, end, 1);
	}

	/**
	 * Le pas d'une slice. v5 : 1 pour 0, et borné à la longueur ; un pas plus grand ne prend qu'un élément, comme
	 * le pas égal à la longueur, alors que sa conversion en int le réduisait à 0 ou à un pas faux. Jusqu'à la v4,
	 * seulement 1 pour 0 : les IA existantes gardent leurs résultats.
	 */
	public static long sliceStride(AI ai, long stride, int length) {
		if (stride == 0) return 1;
		if (ai.getVersion() < 5) return stride;
		long bound = Math.max(1, length);
		return Math.max(-bound, Math.min(bound, stride));
	}

	public ArrayLeekValue arraySlice(AI ai, Object startValue, Object endValue, long stride) throws LeekRunException {
		stride = sliceStride(ai, stride, size());
		int start, end;
		if (startValue == null) {
			start = stride > 0 ? 0 : size() - 1;
		} else {
			start = ai.integer(startValue);
			if (start < 0) start += size();
			if (stride > 0) {
				start = Math.max(0, start);
			} else {
				start = Math.min(size() - 1, start);
			}
		}
		if (endValue == null) {
			end = stride > 0 ? size() : -1;
		} else {
			end = ai.integer(endValue);
			if (end < 0) end += size();
			if (stride > 0) {
				end = Math.min(size(), end);
			} else {
				end = Math.max(-1, end);
			}
		}
		int step = (int) Math.abs(stride);
		int size = Math.max(0, stride > 0 ? (end - start + step - 1) / step : (start - end + step - 1) / step);
		ai.ops(1 + size);
		var result = new ArrayLeekValue(ai, size);
		// System.out.println("slice start=" + start + " end=" + end + " stride=" + stride + " size=" + size);
		if (stride > 0) {
			for (int i = (int) start; i < end; i += stride) {
				result.add(get(i));
			}
		} else {
			for (int i = (int) start; i > end; i += stride) {
				result.add(get(i));
			}
		}
		return result.counted(ai);
	}

	public boolean isEmpty(AI ai) {
		return size() == 0;
	}

	public Object arrayIter(AI ai, FunctionLeekValue function) throws LeekRunException {
		ai.ops(1 + size());
		for (int i = 0; i < size(); ++i) {
			function.run(ai, null, get(i), (long) i, this);
		}
		return null;
	}

	public Object arrayFoldLeft(AI ai, FunctionLeekValue function, Object object) throws LeekRunException {
		ai.ops(1 + 2 * size());
		Object r = object;
		for (int i = 0; i < size(); ++i) {
			r = function.run(ai, null, r, get(i), (long) i, this);
		}
		return r;
	}

	public Object arrayFoldRight(AI ai, FunctionLeekValue function, Object object) throws LeekRunException {
		ai.ops(1 + 2 * size());
		Object r = object;
		for (int i = size() - 1; i >= 0; --i) {
			r = function.run(ai, null, get(i), r, (long) i, this);
		}
		return r;
	}

	public ArrayLeekValue arrayPartition(AI ai, FunctionLeekValue function) throws LeekRunException {
		ai.ops(1 + 2 * size());
		var r1 = new ArrayLeekValue(ai);
		var r2 = new ArrayLeekValue(ai);
		for (int i = 0; i < size(); ++i) {
			var v = get(i);
			boolean b = ai.bool(function.run(ai, null, v, (long) i, this));
			if (b) {
				r1.add(v);
			} else {
				r2.add(v);
			}
		}
		return new ArrayLeekValue(ai, new Object[] { r1.counted(ai), r2.counted(ai) });
	}

	public ArrayLeekValue arrayFlatten(AI ai) throws LeekRunException {
		return arrayFlatten(ai, 1);
	}

	public ArrayLeekValue arrayFlatten(AI ai, long depth) throws LeekRunException {
		var r = new ArrayLeekValue(ai);
		flatten_rec(ai, this, r, depth);
		return r;
	}

	public void flatten_rec(AI ai, ArrayLeekValue array, ArrayLeekValue result, long depth) throws LeekRunException {
		ai.ops(1 + 2 * array.size());
		for (var value : array) {
			if (value instanceof ArrayLeekValue inner && depth > 0) {
				flatten_rec(ai, inner, result, depth - 1);
			} else {
				result.push(ai, value);
			}
		}
	}

	public ArrayLeekValue arrayFilter(AI ai, FunctionLeekValue function) throws LeekRunException {
		ai.ops(1 + 2 * size());
		var result = new ArrayLeekValue(ai);
		for (int i = 0; i < size(); ++i) {
			var v = get(i);
			if (ai.bool(function.run(ai, null, v, (long) i, this))) {
				result.add(v);
			}
		}
		return result.counted(ai);
	}

	public Object arrayFind(AI ai, FunctionLeekValue function) throws LeekRunException {
		ai.opsNoCheck(1);
		for (int i = 0; i < size(); ++i) {
			var v = get(i);
			if (ai.bool(function.run(ai, null, v, (long) i, this))) {
				ai.ops(i);
				return v;
			}
		}
		ai.ops(size());
		return null;
	}

	public boolean arraySome(AI ai, FunctionLeekValue function) throws LeekRunException {
		ai.opsNoCheck(1);
		for (int i = 0; i < size(); ++i) {
			var v = get(i);
			if (ai.bool(function.run(ai, null, v, (long) i, this))) {
				ai.ops(i);
				return true;
			}
		}
		ai.ops(size());
		return false;
	}

	public boolean arrayEvery(AI ai, FunctionLeekValue function) throws LeekRunException {
		ai.opsNoCheck(1);
		for (int i = 0; i < size(); ++i) {
			var v = get(i);
			if (!ai.bool(function.run(ai, null, v, (long) i, this))) {
				ai.ops(i);
				return false;
			}
		}
		ai.ops(size());
		return true;
	}

	public Object arrayRemoveAll(AI ai, Object value) throws LeekRunException {
		ai.ops(1 + size());
		var sizeBefore = size();
		// v5 : même égalité que search(v) et inArray (`1 == 1.0`)
		boolean loose = ai.getVersion() >= 5;
		int kept = 0;
		for (int i = 0; i < sizeBefore; i++) {
			var v = get(i);
			if (loose ? ai.equals_equals(value, v) : ai.valueEquals(value, v)) continue;
			if (kept != i) set(kept, v);
			kept++;
		}
		removeRange(kept, sizeBefore);
		ai.decreaseRAM(ram, sizeBefore - size());
		return null;
	}

	public MapLeekValue arrayFrequencies(AI ai) throws LeekRunException {
		ai.ops(size() * 3);
		return MapLeekValue.frequencies(ai, this);
	}

	public ArrayLeekValue arrayChunk(AI ai, long size) throws LeekRunException {
		ai.ops(size() * 3);
		int isize = (int) Math.max(1, Math.min(size(), size));
		int n = (int) Math.ceil((float) size() / isize);
		var chunks = new ArrayLeekValue(ai, n);
		for (var c = 0; c < n; ++c) {
			int to = Math.min(size(), (c + 1) * isize);
			var chunk = new ArrayLeekValue(ai, subList(c * isize, to));
			chunks.push(ai, chunk);
		}
		return chunks;
	}

	public ArrayLeekValue arrayUnique(AI ai) throws LeekRunException {
		ai.ops(size() * 3);
		var set = new java.util.LinkedHashSet<Object>(size());
		for (var value : this) {
			set.add(value);
		}
		return new ArrayLeekValue(ai, set.toArray());
	}

	/** Copie décalée de `n` cases vers la droite (vers la gauche si `n` est négatif), les éléments sortis revenant de l'autre côté. */
	public ArrayLeekValue arrayRotate(AI ai, long n) throws LeekRunException {
		ai.ops(1 + size());
		var result = new ArrayLeekValue(ai, size());
		if (size() > 0) {
			int split = size() - (int) Math.floorMod(n, (long) size());
			for (int i = split; i < size(); i++) result.add(get(i));
			for (int i = 0; i < split; i++) result.add(get(i));
		}
		return result.counted(ai);
	}

	public ArrayLeekValue arrayRandom(AI ai) throws LeekRunException {
		return arrayRandom(ai, 1);
	}

	public ArrayLeekValue arrayRandom(AI ai, long count) throws LeekRunException {
		ai.ops(5 + size());
		var result = copyArray(ai, 1);
		result.shuffle(ai);
		var finalCount = Math.max(0, Math.min((int) count, size()));
		result.removeRange(finalCount, size());
		return result.counted(ai);
	}

	public boolean inArray(AI ai, Object value) throws LeekRunException {
		ai.opsNoCheck(1);
		for (int i = 0; i < size(); ++i) {
			if (ai.equals_equals(get(i), value)) {
				ai.ops(i);
				return true;
			}
		}
		ai.ops(size());
		return false;
	}

	public Object pop(AI ai) throws LeekRunException {
		if (size() == 0) {
			wrongIndexError(ai, 0);
			return null;
		}
		ai.decreaseRAM(ram, 1);
		return remove(size() - 1);
	}

	public Object shift(AI ai) throws LeekRunException {
		ai.ops(1 + size());
		if (size() == 0) {
			wrongIndexError(ai, 0);
			return null;
		}
		ai.decreaseRAM(ram, 1);
		return remove(0);
	}

	public ArrayLeekValue arrayConcat(AI ai, ArrayLeekValue other) throws LeekRunException {
		var result = new ArrayLeekValue(ai, size() + other.size());
		result.pushAll(ai, this);
		result.pushAll(ai, other);
		return result;
	}

	public ArrayLeekValue arrayClear(AI ai) {
		ai.decreaseRAM(ram, size());
		clear();
		return this;
	}

	public SetLeekValue arrayToSet(AI ai) throws LeekRunException {
		ai.ops(1 + 2 * this.size());
		return new SetLeekValue(ai, this.toArray());
	}

	public String toString(AI ai, Set<Object> visited) throws LeekRunException {

		ai.ops(1 + size() * 2);

		StringBuilder sb = new StringBuilder();
		sb.append("[");
		for (int i = 0; i < size(); ++i) {
			var value = get(i);
			if (i > 0)
				sb.append(", ");
			if (visited.contains(value)) {
				sb.append("<...>");
			} else {
				if (!ai.isPrimitive(value)) {
					// ai.ops(10);
					visited.add(value);
				}
				sb.append(ai.export(value, visited));
			}
			ai.checkStringLength(sb.length());
		}
		sb.append("]");
		return ai.builtString(sb);
	}

	public boolean eq(ArrayLeekValue array) throws LeekRunException {

		ai.ops(1);

		// On commence par vérifier la taille
		if (size() != array.size())
			return false;
		if (size() == 0)
			return true;

		ai.ops(size());

		// On va comparer chaque élément 1 à 1
		for (int i = 0; i < size(); ++i) {
			if (!ai.eq(get(i), array.get(i)))
				return false;
		}
		return true;
	}

	@Override
	public boolean equals(Object object) {
		return object == this;
	}

	@Override
	public int hashCode() {
		return this.id;
	}

	public Iterator<Entry<Object, Object>> genericIterator() {
		return new ArrayIterator(this);
	}
}
