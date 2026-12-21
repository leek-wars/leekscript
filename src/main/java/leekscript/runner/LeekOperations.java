package leekscript.runner;

import java.lang.reflect.InvocationTargetException;
import java.util.IdentityHashMap;
import java.util.Set;

import leekscript.AILog;
import leekscript.runner.AI.NativeObjectLeekValue;
import leekscript.runner.values.ArrayLeekValue;
import leekscript.runner.values.Box;
import leekscript.runner.values.LegacyArrayLeekValue;
import leekscript.runner.values.MapLeekValue;
import leekscript.runner.values.ObjectLeekValue;
import leekscript.runner.values.SetLeekValue;

public class LeekOperations {

	/**
	 * Rebinds a value graph to a new AI so that subsequent ops() calls from
	 * methods on MapLeekValue/ArrayLeekValue/Box/... are accounted on `ai`,
	 * not on the (possibly dead) AI that originally created the value.
	 * Used by the REPL/Session so that ops reported per snippet match the
	 * cost of operations performed in that snippet.
	 */
	public static void rebind(AI ai, Object value, Set<Object> visited) {
		if (value == null) return;
		if (value instanceof Box<?> b) b.rebind(ai, visited);
		else if (value instanceof MapLeekValue m) m.rebind(ai, visited);
		else if (value instanceof ArrayLeekValue a) a.rebind(ai, visited);
		else if (value instanceof SetLeekValue s) s.rebind(ai, visited);
		else if (value instanceof LegacyArrayLeekValue l) l.rebind(ai, visited);
		else if (value instanceof ObjectLeekValue o) o.rebind(ai, visited);
	}

	/**
	 * Identity semantics: deux collections structurellement égales
	 * (ex. [1,2,3] et un autre [1,2,3]) doivent être rebind séparément,
	 * et on ne veut pas déclencher leurs `.equals()` qui peuvent être coûteux.
	 */
	public static Set<Object> newVisitedSet() {
		return java.util.Collections.newSetFromMap(new IdentityHashMap<>());
	}

	public static Object clone(AI ai, Object value) throws LeekRunException {
		return clone(ai, value, 1);
	}

	public static Object clone(AI ai, Object value, int level) throws LeekRunException {
		// Fast path : types primitifs et immuables (Long/Double/Boolean/String/null).
		// Représentent la grande majorité des valeurs en v1 où put() clone systématiquement.
		if (value == null || value instanceof Number || value instanceof Boolean || value instanceof String) {
			return value;
		}
		return cloneSlow(ai, value, level);
	}

	private static Object cloneSlow(AI ai, Object value, int level) throws LeekRunException {
		if (value == null || value instanceof Number || value instanceof Boolean || value instanceof String) {
			return value;
		}
		if (value instanceof LegacyArrayLeekValue) {
			if (level == 0) return value;
			var array = (LegacyArrayLeekValue) value;
			// v1 : copie profonde paresseuse (hors de ce cadre, que la copie d'origine empile à chaque niveau)
			if (ai.getVersion() == 1 && ai.eagerCopies == 0) return cloneV1(ai, array, level);
			ai.ops(LegacyArrayLeekValue.copyOperations(array.size()));
			return new LegacyArrayLeekValue(ai, array, level);
		} else if (value instanceof ArrayLeekValue) {
			if (level == 0) return value;
			var array = (ArrayLeekValue) value;
			ai.ops(1 + array.size());
			return array.copyArray(ai, level);
		} else if (value instanceof MapLeekValue) {
			if (level == 0) return value;
			var map = (MapLeekValue) value;
			ai.ops(1 + map.size());
			return new MapLeekValue(ai, map, level);
		} else if (value instanceof ObjectLeekValue) {
			if (level == 0) return value;
			ai.ops(1);
			return new ObjectLeekValue(ai, (ObjectLeekValue) value, level);
		} else if (value instanceof SetLeekValue set) {
			if (level == 0) return value;
			ai.ops(1 + set.size());
			return new SetLeekValue(ai, set, level);
		} else if (value instanceof NativeObjectLeekValue o) {
			if (level == 0) return value;

			ai.ops(1 + o.size());
			
			// Call copy constructor
			Object object = null;
			try {
				var owner = ai.userClassOwner(o.getClass());
				object = o.getClass().getConstructor(owner.getClass(), o.getClass(), int.class).newInstance(owner, o, level);
			} catch (InvocationTargetException e1) {
				// Cause normale (limite d'opérations / RAM) : on la propage comme erreur joueur.
				AI.rethrowInvocation(e1);
				// Sinon : erreur dans le constructeur de copie de l'objet. On la route vers le log
				// du combat (cause réelle déballée, visible par le joueur) plutôt que de la cracher
				// sur stdout via le stub ErrorManager, qui spammait les logs du worker.
				ai.addSystemLog(AILog.ERROR, e1);
			} catch (InstantiationException | IllegalAccessException | IllegalArgumentException | NoSuchMethodException | SecurityException e1) {
				ai.addSystemLog(AILog.ERROR, e1);
			}
			// v5 : une copie ratée ne compte rien, une référence nulle ne serait jamais libérée (compté jusqu'à la v4)
			int ram = AI.INSTANCE_BASE_RAM + 2 * o.size();
			if (ai.getVersion() < 5) ai.allocateRAM(object, ram);
			else if (object != null) ai.allocateInstanceRAM(object, ram);
			return object;
		}
		return value;
	}

	/**
	 * Copie v1 d'un tableau : paresseuse (mêmes opérations et RAM, sous-tableaux copiés à leur première lecture),
	 * sinon d'origine jusqu'en bas, sans retenter de copie paresseuse dessous : chaque sous-tableau regèlerait son
	 * sous-arbre, et un tableau cyclique doit déborder de la pile comme avant. Le chemin d'origine est recopié ici
	 * plutôt qu'appelé : un cadre de plus par niveau changerait la profondeur où il déborde.
	 */
	private static Object cloneV1(AI ai, LegacyArrayLeekValue array, int level) throws LeekRunException {
		var copy = array.lazyCopy(ai);
		if (copy != null) return copy;
		ai.eagerCopies++;
		try {
			ai.ops(LegacyArrayLeekValue.copyOperations(array.size()));
			return new LegacyArrayLeekValue(ai, array, level);
		} finally {
			ai.eagerCopies--;
		}
	}

	public static boolean equals_equals(AI ai, Object v1, Object v2) throws LeekRunException {
		ai.ops(1);
		// Fast paths : types primitifs identiques
		if (v1 instanceof Long l1 && v2 instanceof Long l2) return (long) l1 == (long) l2;
		if (v1 instanceof String s1 && v2 instanceof String s2) return ai.stringEquals(s1, s2);
		if (v1 instanceof Boolean b1 && v2 instanceof Boolean b2) return (boolean) b1 == (boolean) b2;
		if (v1 instanceof Double d1 && v2 instanceof Double d2) return (double) d1 == (double) d2;
		if (v1 instanceof ObjectLeekValue && v2 instanceof ObjectLeekValue) {
			return v1 == v2;
		}
		if (v1 instanceof NativeObjectLeekValue && v2 instanceof NativeObjectLeekValue) {
			return v1 == v2;
		}
		return LeekValueManager.getType(v1) == LeekValueManager.getType(v2) && ai.eq(v1, v2);
	}

	public static boolean notequals_equals(AI ai, Object v1, Object v2) throws LeekRunException {
		return !equals_equals(ai, v1, v2);
	}
}
