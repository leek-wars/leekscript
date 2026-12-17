package leekscript.runner.values;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Iterator;
import java.util.Map.Entry;
import java.util.Set;

import leekscript.common.Type;
import leekscript.runner.AI;
import leekscript.runner.AI.RamUsage;
import leekscript.runner.LeekOperations;
import leekscript.runner.LeekRunException;
import leekscript.runner.LeekValueComparator;
import leekscript.util.Json;
import tools.jackson.databind.node.ObjectNode;

/**
 * Implémentation du type Map de LeekScript.
 *
 * Étend LinkedHashMap (et non HashMap) pour garantir un ordre d'itération
 * déterministe = ordre d'insertion. C'est le contrat user-facing du type
 * Map en LeekScript (cohérent avec JS Map / Python dict / Java
 * LinkedHashMap), permettant aussi de pré-dimensionner les constructeurs
 * sans casser de tests dépendant de l'ordre de buckets HashMap.
 */
public class MapLeekValue extends LinkedHashMap<Object, Object> implements Iterable<Entry<Object, Object>>, GenericMapLeekValue {

	private static final int READ_OPERATIONS = 2;
	private static final int WRITE_OPERATIONS = 3;
	// Coût d'une map vide, en cases de RAM (8 octets) : l'objet, sa table et son RamUsage
	private static final int BASE_RAM = 15;
	// Coût d'une entrée, en cases : son nœud de la table chaînée et sa part de la table (la clé et la valeur à part)
	public static final int ENTRY_RAM = 5;

	private AI ai;
	public final int id;
	private RamUsage ram;

	public MapLeekValue(AI ai) throws LeekRunException {
		this.ai = ai;
		this.id = ai.getNextObjectID();
		this.ram = ai.allocateRAM(this, BASE_RAM);
	}

	public void rebind(AI ai, Set<Object> visited) {
		if (!visited.add(this)) return;
		this.ai = ai;
		for (var entry : entrySet()) {
			LeekOperations.rebind(ai, entry.getKey(), visited);
			LeekOperations.rebind(ai, entry.getValue(), visited);
		}
	}

	public MapLeekValue(AI ai, int expectedSize) throws LeekRunException {
		// Capacity = N / loadFactor (+1) pour éviter le resize quand on ajoute N entrées.
		super((int) (expectedSize / 0.75f) + 1);
		this.ai = ai;
		this.id = ai.getNextObjectID();
		this.ram = ai.allocateRAM(this, BASE_RAM);
	}

	public MapLeekValue(AI ai, Object values[]) throws LeekRunException {
		// values contient des paires clé/valeur, donc N entries = values.length/2.
		super((int) ((values.length / 2) / 0.75f) + 1);
		this.ai = ai;
		this.id = ai.getNextObjectID();
		for (int i = 0; i < values.length; i += 2) {
			put(values[i], values[i + 1]);
		}
		// ENTRY_RAM par entrée, comme set() (une clé répétée ne compte qu'une fois)
		this.ram = ai.allocateRAM(this, BASE_RAM + ENTRY_RAM * size());
	}

	public MapLeekValue(AI ai, MapLeekValue map) throws LeekRunException {
		this(ai, map, 1);
	}

	public MapLeekValue(AI ai, MapLeekValue map, int level) throws LeekRunException {
		super((int) (map.size() / 0.75f) + 1);
		this.ai = ai;
		this.id = ai.getNextObjectID();
		for (var entry : map) {
			if (level == 1) {
				put(entry.getKey(), entry.getValue());
			} else {
				put(entry.getKey(), LeekOperations.clone(ai, entry.getValue(), level - 1));
			}
		}
		this.ram = ai.allocateRAM(this, BASE_RAM + ENTRY_RAM * size());
	}

	@Override
	public void set(AI ai, Object key, Object value) throws LeekRunException {
		set(key, value);
	}

	public <V> V set(Object key, V value) throws LeekRunException {
		ai.opsNoCheck(MapLeekValue.WRITE_OPERATIONS);
		store(key, value);
		return value;
	}

	// Écriture de set() et des put_* : une clé neuve coûte sa RAM, les opérations restant à l'appelant
	private Object store(Object key, Object value) throws LeekRunException {
		var sizeBefore = size();
		var previous = put(key, value);
		if (size() > sizeBefore) ai.increaseRAM(ram, ENTRY_RAM);
		return previous;
	}

	private Object delete(Object key) {
		var sizeBefore = size();
		var previous = remove(key);
		if (size() < sizeBefore) ai.decreaseRAM(ram, ENTRY_RAM);
		return previous;
	}

	public Object mapPut(AI ai, Object key, Object value) throws LeekRunException {
		// LS5 : mapPut/put renvoie la valeur PRÉCÉDENTE à cette clé (null si absente),
		// comme Map.put en Java. v1-4 (gelé) : renvoie la valeur insérée.
		if (ai.getVersion() >= 5) {
			ai.opsNoCheck(MapLeekValue.WRITE_OPERATIONS);
			int sizeBefore = size();
			Object previous = put(key, value);
			if (size() > sizeBefore) {
				ai.increaseRAM(ram, ENTRY_RAM);
			}
			return previous;
		}
		return set(key, value);
	}

	public Object mapPutAll(AI ai, MapLeekValue map) throws LeekRunException {
		ai.ops(1 + 3 * map.size());
		var sizeBefore = size();
		putAll(map);
		ai.increaseRAM(ram, ENTRY_RAM * (size() - sizeBefore));
		return null;
	}

	public Object get(Object index) {
		ai.opsNoCheck(MapLeekValue.READ_OPERATIONS);
		ai.keyOps(index);
		return super.get(index);
	}

	// Toute recherche de clé paie la longueur de la clé (AI.keyOps) : les accès de LeekScript
	// comme ceux des natives (fusion, intersection, clone, fréquences) passent par ces méthodes.

	@Override
	public Object getOrDefault(Object key, Object defaultValue) {
		ai.keyOps(key);
		return super.getOrDefault(key, defaultValue);
	}

	@Override
	public boolean containsKey(Object key) {
		ai.keyOps(key);
		return super.containsKey(key);
	}

	@Override
	public Object put(Object key, Object value) {
		ai.keyOps(key);
		return super.put(key, value);
	}

	@Override
	public void putAll(java.util.Map<? extends Object, ? extends Object> map) {
		for (var key : map.keySet()) ai.keyOps(key);
		super.putAll(map);
	}

	@Override
	public Object putIfAbsent(Object key, Object value) {
		ai.keyOps(key);
		return super.putIfAbsent(key, value);
	}

	@Override
	public Object remove(Object key) {
		ai.keyOps(key);
		return super.remove(key);
	}

	@Override
	public Object replace(Object key, Object value) {
		ai.keyOps(key);
		return super.replace(key, value);
	}

	@Override
	public Object merge(Object key, Object value, java.util.function.BiFunction<? super Object, ? super Object, ? extends Object> remapping) {
		ai.keyOps(key);
		return super.merge(key, value, remapping);
	}

	public Object mapGet(AI ai, Object key) {
		return get(key);
	}

	public Object mapGet(AI ai, Object key, Object defaultValue) {
		return getOrDefault(key, defaultValue);
	}

	// `m += m2` : compté comme mapPutAll
	public Object add_eq(AI ai, Object y) throws LeekRunException {
		if (y instanceof MapLeekValue map) {
			ai.ops(1 + 3 * map.size());
			putAllAbsent(map);
		}
		return this;
	}

	// Clés absentes de `map` ajoutées (`+` et `+=` gardent la valeur de gauche), RAM comptée sur cette map
	private void putAllAbsent(MapLeekValue map) throws LeekRunException {
		var sizeBefore = size();
		for (var entry : map.entrySet()) {
			putIfAbsent(entry.getKey(), entry.getValue());
		}
		ai.increaseRAM(ram, ENTRY_RAM * (size() - sizeBefore));
	}

	/** Nombre d'occurrences de chaque valeur (arrayFrequencies), RAM des entrées comptée sur la map. */
	static MapLeekValue frequencies(AI ai, Iterable<Object> values) throws LeekRunException {
		var result = new MapLeekValue(ai);
		for (var value : values) {
			result.merge(value, 1l, (x, y) -> (Long) x + (Long) y);
		}
		return result.counted(ai);
	}

	// Résultat rempli par des ajouts bruts : sa RAM recalée sur sa taille, sur son propre compteur
	private MapLeekValue counted(AI ai) throws LeekRunException {
		ai.increaseRAM(ram, BASE_RAM + ENTRY_RAM * size() - ram.getValue());
		return this;
	}

	public Object put_inc(AI ai, Object key) throws LeekRunException {
		ai.opsNoCheck(MapLeekValue.WRITE_OPERATIONS);
		var v = get(key);
		store(key, ai.add(v, 1l));
		return v;
	}

	public Object put_pre_inc(AI ai, Object key) throws LeekRunException {
		ai.opsNoCheck(MapLeekValue.WRITE_OPERATIONS);
		var v = ai.add(get(key), 1l);
		store(key, v);
		return v;
	}

	public Object put_dec(AI ai, Object key) throws LeekRunException {
		ai.opsNoCheck(MapLeekValue.WRITE_OPERATIONS);
		return store(key, ai.sub(get(key), 1l));
	}

	public Object put_pre_dec(AI ai, Object key) throws LeekRunException {
		ai.opsNoCheck(MapLeekValue.WRITE_OPERATIONS);
		var v = ai.sub(get(key), 1l);
		store(key, v);
		return v;
	}

	public Object put_add_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(MapLeekValue.WRITE_OPERATIONS);
		var v = ai.addAssign(get(key), value);
		store(key, v);
		return v;
	}

	public Object put_sub_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(MapLeekValue.WRITE_OPERATIONS);
		var v = ai.sub(get(key), value);
		store(key, v);
		return v;
	}

	public Object put_mul_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(MapLeekValue.WRITE_OPERATIONS);
		var v = ai.mul(get(key), value);
		store(key, v);
		return v;
	}

	public Object put_div_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(MapLeekValue.WRITE_OPERATIONS);
		var v = ai.div(get(key), value);
		store(key, v);
		return v;
	}

	public Object put_intdiv_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(MapLeekValue.WRITE_OPERATIONS);
		var v = ai.intdivAny(get(key), value);
		store(key, v);
		return v;
	}

	public Object put_mod_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(MapLeekValue.WRITE_OPERATIONS);
		var v = ai.mod(get(key), value);
		store(key, v);
		return v;
	}

	public Object put_pow_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(MapLeekValue.WRITE_OPERATIONS);
		var v = ai.pow(get(key), value);
		store(key, v);
		return v;
	}

	public Object put_band_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(MapLeekValue.WRITE_OPERATIONS);
		var v = ai.bandAny(get(key), value);
		store(key, v);
		return v;
	}

	public Object put_bor_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(MapLeekValue.WRITE_OPERATIONS);
		var v = ai.borAny(get(key), value);
		store(key, v);
		return v;
	}

	/** Comme put_add_eq & co, la valeur rangée étant convertie vers `target` (cf AI.ArithmeticOperation). */
	public Object put_arithmetic_eq(AI ai, Object key, Object value, AI.ArithmeticOperation operation, Type target) throws LeekRunException {
		ai.opsNoCheck(MapLeekValue.WRITE_OPERATIONS);
		var result = ai.arithmetic(operation, get(key), value);
		store(key, ai.convertTo(result, target));
		return result;
	}

	/** Comme put_bor_eq & co, résultat converti vers `target` (cf AI.BitOperation). */
	public Object put_bit_eq(AI ai, Object key, Object value, AI.BitOperation operation, Type target) throws LeekRunException {
		ai.opsNoCheck(MapLeekValue.WRITE_OPERATIONS);
		var v = ai.convertTo(ai.bitAny(operation, get(key), value), target);
		store(key, v);
		return v;
	}

	public Object put_bxor_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(MapLeekValue.WRITE_OPERATIONS);
		var v = ai.bxorAny(get(key), value);
		store(key, v);
		return v;
	}

	public Object put_coalesce_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(MapLeekValue.WRITE_OPERATIONS);
		var current = get(key);
		var v = current != null ? current : value;
		store(key, v);
		return v;
	}

	public Object put_shr_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(MapLeekValue.WRITE_OPERATIONS);
		var v = ai.shrAny(get(key), value);
		store(key, v);
		return v;
	}

	public Object put_ushr_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(MapLeekValue.WRITE_OPERATIONS);
		var v = ai.ushrAny(get(key), value);
		store(key, v);
		return v;
	}

	public Object put_shl_eq(AI ai, Object key, Object value) throws LeekRunException {
		ai.opsNoCheck(MapLeekValue.WRITE_OPERATIONS);
		var v = ai.shlAny(get(key), value);
		store(key, v);
		return v;
	}

	public long mapSize(AI ai) {
		return size();
	}

	public boolean mapIsEmpty(AI ai) {
		return size() == 0;
	}

	public ArrayLeekValue mapKeys(AI ai) throws LeekRunException {
		ai.ops(1 + size());
		return new ArrayLeekValue(ai, keySet().toArray());
	}

	// Comme arrayToSet(mapKeys(m)), en moins cher : pas de tableau intermédiaire
	public SetLeekValue mapKeySet(AI ai) throws LeekRunException {
		ai.ops(1 + 2 * size());
		var set = new SetLeekValue(ai, size());
		set.addAll(keySet());
		return set.counted(ai);
	}

	public ArrayLeekValue mapValues(AI ai) throws LeekRunException {
		ai.ops(1 + size());
		return new ArrayLeekValue(ai, values().toArray());
	}

	public MapLeekValue mapMap(AI ai, FunctionLeekValue function) throws LeekRunException {
		ai.ops(1 + 3 * size());
		var result = new MapLeekValue(ai, size());
		for (var entry : this.entrySet()) {
			var key = entry.getKey();
			result.set(key, function.run(ai, null, entry.getValue(), key, this));
		}
		return result;
	}

	public Object mapIter(AI ai, FunctionLeekValue function) throws LeekRunException {
		ai.ops(1 + 2 * size());
		for (var entry : this.entrySet()) {
			function.run(ai, null, entry.getValue(), entry.getKey(), this);
		}
		return null;
	}

	public double mapSum(AI ai) throws LeekRunException {
		ai.ops(1 + 3 * size());
		double sum = 0;
		for (var val : this.values()) {
			sum += ai.real(val);
		}
		return sum;
	}

	public double mapAverage(AI ai) throws LeekRunException {
		ai.ops(1 + 3 * size());
		double average = 0;
		for (var val : this.values()) {
			average += ai.real(val);
		}
		if (average == 0)
			return 0.0;
		return average / size();
	}

	public Object mapMin(AI ai) throws LeekRunException {
		boolean exact = ai.getVersion() >= 5;
		ai.ops(1 + 3 * size());
		if (size() == 0) return null;
		var it = entrySet().iterator();
		Object min_value = it.next().getValue();
		while (it.hasNext()) {
			var val = it.next().getValue();
			if (LeekValueComparator.compareAsc(val, min_value, exact) < 0)
				min_value = val;
		}
		return min_value;
	}

	public Object mapMax(AI ai) throws LeekRunException {
		boolean exact = ai.getVersion() >= 5;
		ai.ops(1 + 3 * size());
		if (size() == 0) return null;
		var it = values().iterator();
		Object max_value = it.next();
		while (it.hasNext()) {
			var val = it.next();
			if (LeekValueComparator.compareAsc(val, max_value, exact) > 0) {
				max_value = val;
			}
		}
		return max_value;
	}

	public Object mapSearch(AI ai, Object value) throws LeekRunException {
		ai.opsNoCheck(1);
		int i = 0;
		for (var entry : entrySet()) {
			if (ai.equals_equals(entry.getValue(), value)) {
				ai.ops(2 * i);
				return entry.getKey();
			}
			i++;
		}
		ai.ops(2 * size());
		return null;
	}

	public boolean operatorIn(Object value) throws LeekRunException {
		return mapContainsKey(ai, value);
	}

	public Object mapRemove(AI ai, Object key) throws LeekRunException {
		return delete(key);
	}

	public Object mapRemoveAll(AI ai, Object value) throws LeekRunException {
		ai.ops(1 + 2 * size());
		var sizeBefore = size();
		// v5 : même égalité que mapSearch (`1 == 1.0`)
		boolean loose = ai.getVersion() >= 5;
		for (var it = values().iterator(); it.hasNext();) {
			var v = it.next();
			if (loose ? ai.equals_equals(v, value) : ai.valueEquals(v, value)) it.remove();
		}
		ai.decreaseRAM(ram, ENTRY_RAM * (sizeBefore - size()));
		return null;
	}

	public Object mapReplace(AI ai, Object key, Object value) {
		return replace(key, value);
	}

	public Object mapReplaceAll(AI ai, MapLeekValue map) throws LeekRunException {
		ai.ops(1 + 2 * size());
		for (var entry : map) {
			replace(entry.getKey(), entry.getValue());
		}
		return null;
	}

	public Object mapFill(AI ai, Object value) throws LeekRunException {
		ai.ops(1 + 2 * size());
		for (var entry : entrySet()) {
			entry.setValue(value);
		}
		return null;
	}

	public boolean mapEvery(AI ai, FunctionLeekValue function) throws LeekRunException {
		ai.opsNoCheck(1);
		int i = 0;
		for (var entry : entrySet()) {
			if (!ai.bool(function.run(ai, null, entry.getValue(), entry.getKey(), this))) {
				ai.ops(2 * i);
				return false;
			}
			i++;
		}
		ai.ops(2 * size());
		return true;
	}

	public boolean mapSome(AI ai, FunctionLeekValue function) throws LeekRunException {
		ai.opsNoCheck(1);
		int i = 0;
		for (var entry : entrySet()) {
			if (ai.bool(function.run(ai, null, entry.getValue(), entry.getKey(), this))) {
				ai.ops(2 * i);
				return true;
			}
			i++;
		}
		ai.ops(2 * size());
		return false;
	}

	public Object mapFold(AI ai, FunctionLeekValue function, Object v) throws LeekRunException {
		ai.ops(1 + 3 * size());
		var result = v;
		for (var entry : entrySet()) {
			result = function.run(ai, null, result, entry.getValue(), entry.getKey(), this);
		}
		return result;
	}

	public MapLeekValue mapFilter(AI ai, FunctionLeekValue function) throws LeekRunException {
		ai.ops(1 + 3 * size());
		var result = new MapLeekValue(ai);
		for (var entry : entrySet()) {
			var key = entry.getKey();
			var value = entry.getValue();
			if (ai.bool(function.run(ai, null, value, key, this))) {
				result.set(key, value);
			}
		}
		return result;
	}

	public MapLeekValue mapMerge(AI ai, MapLeekValue map) throws LeekRunException {
		ai.ops((size() + map.size()) * 3);
		var result = new MapLeekValue(ai, this);
		result.putAllAbsent(map);
		return result;
	}

	public MapLeekValue mapClear(AI ai) {
		ai.decreaseRAM(ram, ENTRY_RAM * size());
		clear();
		return this;
	}

	public boolean mapContains(AI ai, Object value) throws LeekRunException {
		ai.ops(1 + 2 * size());
		for (var v : values()) {
			if (ai.valueEquals(value, v)) return true;
		}
		return false;
	}

	public boolean mapContainsKey(AI ai, Object key) {
		return containsKey(key);
	}

	public Object mapRemoveKey(AI ai, Object key) {
		return delete(key);
	}

	public String string(AI ai, Set<Object> visited) throws LeekRunException {

		ai.ops(1 + size() * 2);

		if (size() == 0) {
			return "[:]";
		}

		StringBuilder sb = new StringBuilder("[");

		boolean first = true;
		for (var entry : this.entrySet()) {
			if (!first)
				sb.append(", ");
			else
				first = false;

			var k = entry.getKey();
			if (visited.contains(k)) {
				sb.append("<...>");
			} else {
				if (!ai.isPrimitive(k)) {
					visited.add(k);
				}
				sb.append(ai.export(k, visited));
			}

			sb.append(" : ");

			var v = entry.getValue();
			if (visited.contains(v)) {
				sb.append("<...>");
			} else {
				if (!ai.isPrimitive(v)) {
					visited.add(v);
				}
				sb.append(ai.export(v, visited));
			}
			ai.checkStringLength(sb.length());
		}
		sb.append("]");
		return ai.builtString(sb);
	}

	@Override
	public Iterator<Entry<Object, Object>> iterator() {
		return entrySet().iterator();
	}

	public boolean eq(MapLeekValue map) throws LeekRunException {

		ai.ops(1);

		// On commence par vérifier la taille
		if (size() != map.size())
			return false;
		if (size() == 0)
			return true;

		ai.ops(2 * size());

		// On va comparer chaque élément 1 à 1
		for (var entry : entrySet()) {
			var key = entry.getKey();
			var otherValue = map.get(key);
			if (otherValue == null) {
				// Soit clé absente, soit valeur null : on doit distinguer
				if (entry.getValue() != null || !map.containsKey(key)) return false;
			} else if (!ai.eq(entry.getValue(), otherValue)) return false;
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

	public ObjectNode toJSON(AI ai, HashSet<Object> visited) throws LeekRunException {
		if (!visited.add(this)) return null;
		try {
			var o = Json.createObject();
			// Sort keys alphabetically for consistent JSON output
			var sortedEntries = new java.util.TreeMap<String, Object>();
			for (var entry : entrySet()) {
				sortedEntries.put(ai.string(entry.getKey()), entry.getValue());
			}
			for (var entry : sortedEntries.entrySet()) {
				o.putPOJO(entry.getKey(), ai.toJSON(entry.getValue(), visited));
			}
			return o;
		} finally {
			visited.remove(this);
		}
	}
}
