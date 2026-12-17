package leekscript.runner.values;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;

import leekscript.AILog;
import leekscript.common.AccessLevel;
import leekscript.common.Error;
import leekscript.runner.AI;
import leekscript.runner.AI.RamUsage;
import leekscript.runner.LeekOperations;
import leekscript.runner.LeekRunException;
import leekscript.util.Json;

public class ObjectLeekValue implements LeekValue {

	public final ClassLeekValue clazz;
	public final int id;
	public final LinkedHashMap<String, ObjectVariableValue> fields = new LinkedHashMap<>();
	private final RamUsage ram;

	// Coût d'un objet vide, en cases de RAM (8 octets) : l'objet, sa table de champs et son RamUsage
	private static final int BASE_RAM = 18;
	// Coût d'un champ, en cases : son entrée dans la table des champs et sa variable (la valeur à part)
	public static final int FIELD_RAM = 8;

	public ObjectLeekValue(AI ai, ClassLeekValue clazz) throws LeekRunException {
		this.clazz = clazz;
		this.id = ai.getNextObjectID();
		this.ram = ai.allocateRAM(this, BASE_RAM);
	}

	public void rebind(AI ai, Set<Object> visited) {
		if (!visited.add(this)) return;
		for (var field : fields.values()) {
			field.rebind(ai, visited);
		}
	}

	public ObjectLeekValue(AI ai, String[] keys, Object[] values) throws LeekRunException {
		this(ai, ai.objectClass);
		for (int i = 0; i < keys.length; ++i) {
			addField(ai, keys[i], values[i], AccessLevel.PUBLIC, false);
		}
	}

	public ObjectLeekValue(AI ai, ObjectLeekValue value, int level) throws LeekRunException {
		this(ai, value.clazz);
		ai.ops(value.fields.size());
		for (var field : value.fields.entrySet()) {
			var v = field.getValue();
			if (level == 1) {
				fields.put(field.getKey(), new ObjectVariableValue(ai, v.get(), v.level, v.isFinal));
			} else {
				fields.put(field.getKey(), new ObjectVariableValue(ai, LeekOperations.clone(ai, v.get(), level - 1), v.level, v.isFinal));
			}
		}
		ai.increaseRAM(ram, FIELD_RAM * value.fields.size());
	}

	public void addField(AI ai, String field, Object value, AccessLevel level, boolean isFinal) throws LeekRunException {
		// Un champ remplacé ne compte qu'une fois
		if (fields.put(field, new ObjectVariableValue(ai, value, level, isFinal)) == null) ai.increaseRAM(ram, FIELD_RAM);
	}

	public Object getField(String field) throws LeekRunException {
		return getField(field, clazz);
	}

	/**
	 * `"x" in objet` : vrai si l'objet a un champ public x, c'est-à-dire lisible de
	 * l'extérieur sans erreur. Les méthodes et le pseudo-champ `class` n'en sont pas.
	 */
	public boolean operatorIn(Object value) throws LeekRunException {
		clazz.ai.ops(1);
		if (!(value instanceof String name)) return false;
		var field = fields.get(name);
		return field != null && field.level == AccessLevel.PUBLIC;
	}

	public Object getField(String field, ClassLeekValue fromClass) throws LeekRunException {
		// System.out.println("getField " + field);
		if (field.equals("class")) {
			return clazz;
		}
		// Private : Access from same class
		var result = fields.get(field);
		if (result != null) {
			if (fromClass == clazz || clazz.descendsFrom(fromClass)) {
				return result.mValue;
			} else {
				// Protected : Access from descendant
				if (fromClass != null && fromClass.descendsFrom(clazz)) {
					if (result.level == AccessLevel.PRIVATE) {
						clazz.ai.addSystemLog(AILog.ERROR, Error.PRIVATE_FIELD, new String[] { clazz.name, field });
						return null;
					}
					return result.mValue;
				} else {
					// Public : Access from outside
					if (result.level != AccessLevel.PUBLIC) {
						clazz.ai.addSystemLog(AILog.ERROR, result.level == AccessLevel.PROTECTED ? Error.PROTECTED_FIELD : Error.PRIVATE_FIELD, new String[] { clazz.name, field });
						return null;
					}
					return result.mValue;
				}
			}
		}
		// Méthode utilisée comme valeur (`obj.m`) : elle est LIÉE à cet objet, donc appelée
		// avec les seuls arguments de la méthode. La recherche remonte la hiérarchie,
		// une méthode héritée n'étant pas recopiée dans la sous-classe.
		var method = clazz.readMethod(this, field, fromClass);
		if (method == ClassLeekValue.ACCESS_DENIED) return null;
		if (method == null) method = clazz.genericMethods.get(field);
		if (method != null) return method;

		clazz.ai.addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new String[] { clazz.name, field });
		return null;
	}

	public Box getFieldL(String field) throws LeekRunException {
		// System.out.println("getField " + field);
		var result = fields.get(field);
		if (result != null) {
			return result;
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
		// ai.addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new String[] { clazz.name, field });
		// return null;
	}

	public Object initField(String field, Object value) throws LeekRunException {
		var result = fields.get(field);
		// Pour un objet anonyme (classe Object), on peut rajouter des proprietés à la volée
		if (result == null && clazz == clazz.ai.objectClass) {
			addField(clazz.ai, field, value, AccessLevel.PUBLIC, false);
			return value;
		}
		if (result != null) {
			result.set(value);
			return value;
		}
		clazz.ai.addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new String[] { clazz.name, field });
		return null;
	}

	public Object setField(String field, Object value) throws LeekRunException {
		var result = fields.get(field);
		// Pour un objet anonyme (classe Object), on peut rajouter des proprietés à la volée
		if (result == null && clazz == clazz.ai.objectClass) {
			addField(clazz.ai, field, value, AccessLevel.PUBLIC, false);
			return value;
		}
		if (result != null) {
			if (result.isFinal) {
				clazz.ai.addSystemLog(AILog.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD, new String[] { clazz.name, field });
				return null;
			}
			result.set(value);
			return value;
		}
		clazz.ai.addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new String[] { clazz.name, field });
		return null;
	}

	public Object field_inc(String field) throws LeekRunException {
		var result = fields.get(field);
		if (result != null) {
			if (result.isFinal) {
				clazz.ai.addSystemLog(AILog.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD, new String[] { clazz.name, field });
				return null;
			}
			return result.increment();
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
	}

	public Object field_pre_inc(String field) throws LeekRunException {
		var result = fields.get(field);
		if (result != null) {
			if (result.isFinal) {
				clazz.ai.addSystemLog(AILog.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD, new String[] { clazz.name, field });
				return null;
			}
			return result.pre_increment();
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
	}

	public Object field_dec(String field) throws LeekRunException {
		var result = fields.get(field);
		if (result != null) {
			if (result.isFinal) {
				clazz.ai.addSystemLog(AILog.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD, new String[] { clazz.name, field });
				return null;
			}
			return result.decrement();
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
	}

	public Object field_pre_dec(String field) throws LeekRunException {
		var result = fields.get(field);
		if (result != null) {
			if (result.isFinal) {
				clazz.ai.addSystemLog(AILog.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD, new String[] { clazz.name, field });
				return null;
			}
			return result.pre_decrement();
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
	}

	public Object field_add_eq(String field, Object value) throws LeekRunException {
		var result = fields.get(field);
		if (result != null) {
			if (result.isFinal) {
				clazz.ai.addSystemLog(AILog.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD, new String[] { clazz.name, field });
				return null;
			}
			return result.add_eq(value);
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
	}

	public Object field_sub_eq(String field, Object value) throws LeekRunException {
		var result = fields.get(field);
		if (result != null) {
			if (result.isFinal) {
				clazz.ai.addSystemLog(AILog.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD, new String[] { clazz.name, field });
				return null;
			}
			return result.sub_eq(value);
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
	}

	public Object field_mul_eq(String field, Object value) throws LeekRunException {
		var result = fields.get(field);
		if (result != null) {
			if (result.isFinal) {
				clazz.ai.addSystemLog(AILog.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD, new String[] { clazz.name, field });
				return null;
			}
			return result.mul_eq(value);
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
	}

	public Object field_pow_eq(String field, Object value) throws LeekRunException {
		var result = fields.get(field);
		if (result != null) {
			if (result.isFinal) {
				clazz.ai.addSystemLog(AILog.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD, new String[] { clazz.name, field });
				return null;
			}
			return result.pow_eq(value);
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
	}

	public Object field_div_eq(String field, Object value) throws LeekRunException {
		var result = fields.get(field);
		if (result != null) {
			if (result.isFinal) {
				clazz.ai.addSystemLog(AILog.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD, new String[] { clazz.name, field });
				return null;
			}
			return result.div_eq(value);
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
	}

	public Object field_intdiv_eq(String field, Object value) throws LeekRunException {
		var result = fields.get(field);
		if (result != null) {
			if (result.isFinal) {
				clazz.ai.addSystemLog(AILog.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD, new String[] { clazz.name, field });
				return 0l;
			}
			return result.intdiv_eq(value);
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
	}

	public Object field_mod_eq(String field, Object value) throws LeekRunException {
		var result = fields.get(field);
		if (result != null) {
			if (result.isFinal) {
				clazz.ai.addSystemLog(AILog.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD, new String[] { clazz.name, field });
				return null;
			}
			return result.mod_eq(value);
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
	}

	public Object field_bor_eq(String field, Object value) throws LeekRunException {
		var result = fields.get(field);
		if (result != null) {
			if (result.isFinal) {
				clazz.ai.addSystemLog(AILog.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD, new String[] { clazz.name, field });
				return 0l;
			}
			return result.bor_eq(value);
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
	}

	public Object field_bxor_eq(String field, Object value) throws LeekRunException {
		var result = fields.get(field);
		if (result != null) {
			if (result.isFinal) {
				clazz.ai.addSystemLog(AILog.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD, new String[] { clazz.name, field });
				return 0l;
			}
			return result.bxor_eq(value);
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
	}

	public Object field_band_eq(String field, Object value) throws LeekRunException {
		var result = fields.get(field);
		if (result != null) {
			if (result.isFinal) {
				clazz.ai.addSystemLog(AILog.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD, new String[] { clazz.name, field });
				return 0l;
			}
			return result.band_eq(value);
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
	}

	public Object field_shl_eq(String field, Object value) throws LeekRunException {
		var result = fields.get(field);
		if (result != null) {
			if (result.isFinal) {
				clazz.ai.addSystemLog(AILog.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD, new String[] { clazz.name, field });
				return 0l;
			}
			return result.shl_eq(value);
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
	}

	public Object field_shr_eq(String field, Object value) throws LeekRunException {
		var result = fields.get(field);
		if (result != null) {
			if (result.isFinal) {
				clazz.ai.addSystemLog(AILog.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD, new String[] { clazz.name, field });
				return 0l;
			}
			return result.shr_eq(value);
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
	}

	public Object field_ushr_eq(String field, Object value) throws LeekRunException {
		var result = fields.get(field);
		if (result != null) {
			if (result.isFinal) {
				clazz.ai.addSystemLog(AILog.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD, new String[] { clazz.name, field });
				return 0l;
			}
			return result.ushr_eq(value);
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
	}

	public Object field_coalesce_eq(String field, Object value) throws LeekRunException {
		var result = fields.get(field);
		if (result != null) {
			if (result.isFinal) {
				clazz.ai.addSystemLog(AILog.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD, new String[] { clazz.name, field });
				return null;
			}
			return result.coalesce_eq(value);
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
	}

	public Box getOrCreate(AI ai, Object value) throws LeekRunException {
		return getFieldL(ai.string(value));
	}

	// keys() / values() : copie dans un nouveau tableau. Jusqu'à la v3, le tableau legacy facture déjà chaque case créée.
	private Object copyToArray(Collection<?> values) throws LeekRunException {
		if (clazz.ai.getVersion() >= 4) {
			clazz.ai.ops(1 + values.size());
		}
		var result = clazz.ai.newArray(values.size());
		for (var value : values) {
			result.pushNoClone(clazz.ai, value);
		}
		return result;
	}

	public Object callAccess(String field, String method, ClassLeekValue fromClass, Object... arguments) throws LeekRunException {
		var resultM = clazz.getMethod(clazz.ai, method, fromClass);
		if (resultM == null) {
			if (method.equals("u_keys")) return copyToArray(fields.keySet());
			if (method.equals("u_values")) return copyToArray(fields.values());
		}
		if (resultM == null) {
			var result = fields.get(field);
			if (result != null) {
				return callField(result, field, fromClass, arguments);
			}
			// Pas de méthode. `method` vaut ici « u_nom », sans arité : le nom de l'erreur se
			// construit sur le champ, sinon « u_b » donnait une NumberFormatException.
			clazz.ai.addSystemLog(AILog.ERROR, Error.UNKNOWN_METHOD, new String[] { clazz.name, ClassLeekValue.createMethodError(field + "_" + arguments.length) });
			return null;
		}

		// Call method with new arguments, add the object at the beginning
		return resultM.run(clazz.ai, this, arguments);
	}

	public Object callMethod(String method, ClassLeekValue fromClass, Object... arguments) throws LeekRunException {
		var result = clazz.getMethod(clazz.ai, method, fromClass);
		if (result == null) {
			if (method.equals("keys_0")) {
				String[] values = new String[fields.size()];
				int i = 0;
				for (var key : fields.keySet()) {
					values[i++] = key;
				}
				return new LegacyArrayLeekValue(clazz.ai, values);
			}
			if (method.equals("values_0")) {
				Object[] values = new Object[fields.size()];
				int i = 0;
				for (var value : fields.values()) {
					values[i++] = value;
				}
				return new LegacyArrayLeekValue(clazz.ai, values);
			}
		}
		if (result == null) {
			// Pas de méthode : le champ, s'il contient une fonction (`o['f']()` comme `o.f()`)
			var name = method.substring(0, method.lastIndexOf("_"));
			var field = fields.get(name);
			if (field != null) {
				return callField(field, name, fromClass, arguments);
			}
			clazz.ai.addSystemLog(AILog.ERROR, Error.UNKNOWN_METHOD, new String[] { clazz.name, ClassLeekValue.createMethodError(method) });
			return null;
		}
		// Call method with new arguments, add the object at the beginning
		return result.run(clazz.ai, this, arguments);
	}

	/** Appelle la valeur d'un champ, avec les droits d'accès de l'appel `o.f()`. */
	private Object callField(ObjectVariableValue value, String field, ClassLeekValue fromClass, Object... arguments) throws LeekRunException {
		// Private : Access from same class
		if (value.level == AccessLevel.PRIVATE && fromClass != clazz) {
			clazz.ai.addSystemLog(AILog.ERROR, Error.PRIVATE_FIELD, new String[] { clazz.name, field });
			return null;
		}
		// Protected : Access from descendant
		if (value.level == AccessLevel.PROTECTED && (fromClass != clazz && !clazz.descendsFrom(fromClass))) {
			clazz.ai.addSystemLog(AILog.ERROR, Error.PROTECTED_FIELD, new String[] { clazz.name, field });
			return null;
		}
		return clazz.ai.execute(value.mValue, arguments);
	}

	public Object callSuperMethod(AI ai, String method, ClassLeekValue currentClass, Object... arguments) throws LeekRunException {
		var result = currentClass.getSuperMethod(ai, method, currentClass);
		if (result == null) {
			int underscore = method.lastIndexOf("_");
			int argCount = Integer.parseInt(method.substring(underscore + 1));
			String methodRealName = method.substring(0, underscore) + "(";
			for (int i = 0; i < argCount; ++i) {
				if (i > 0) methodRealName += ", ";
				methodRealName += "x";
			}
			methodRealName += ")";
			ai.addSystemLog(AILog.ERROR, Error.UNKNOWN_METHOD, new String[] { clazz.name, methodRealName });
			return null;
		}
		// Call method with new arguments, add the object at the beginning
		return result.run(clazz.ai, this, arguments);
	}

	public int getInt(AI ai) {
		return fields.size();
	}

	public double getDouble(AI ai) {
		return fields.size();
	}

	public String export(AI ai, Set<Object> visited) throws LeekRunException {
		return getStringBase(ai, visited, true);
	}

	public String string(AI ai, Set<Object> visited) throws LeekRunException {
		return getStringBase(ai, visited, false);
	}

	public String getStringBase(AI ai, Set<Object> visited, boolean export) throws LeekRunException {
		visited.add(this);

		var string_method = clazz.getMethod(ai, "string_0", null);
		if (string_method != null) {
			var result = string_method.run(clazz.ai, this);
			if (!(result instanceof String)) {
				ai.addSystemLog(AILog.ERROR, Error.STRING_METHOD_MUST_RETURN_STRING, new String[] { clazz.name });
			} else {
				return ai.string(result, visited);
			}
		}

		ai.ops(1 + fields.size() * 2);

		var sb = new StringBuilder();
		if (clazz != clazz.ai.objectClass) {
			sb.append(clazz.name).append(" ");
		}
		sb.append("{");
		boolean first = true;
		for (HashMap.Entry<String, ObjectVariableValue> field : fields.entrySet()) {
			if (first) first = false;
			else sb.append(", ");
			sb.append(field.getKey());
			sb.append(": ");
			var v = field.getValue().get();
			if (visited.contains(v)) {
				sb.append("<...>");
			} else {
				if (!ai.isPrimitive(v)) {
					visited.add(v);
				}
				if (export) {
					sb.append(ai.export(v, visited));
				} else {
					sb.append(ai.string(v, visited));
				}
			}
			ai.checkStringLength(sb.length());
		}
		sb.append("}");
		return ai.builtString(sb);
	}

	public boolean equals(AI ai, Object comp) throws LeekRunException {
		if (comp instanceof ObjectLeekValue) {
			return this == comp;
		}
		return false;
	}

	public boolean equalsDeep(AI ai, Object comp) throws LeekRunException {
		if (comp instanceof ObjectLeekValue) {
			var o = (ObjectLeekValue) comp;
			if (o.clazz != clazz) return false;
			for (var f : fields.entrySet()) {
				if (!ai.eq(f.getValue().get(), o.fields.get(f.getKey()))) {
					return false;
				}
			}
			return true;
		}
		return false;
	}

	public Object toJSON(AI ai, HashSet<Object> visited) throws LeekRunException {
		// `visited` suit la chaîne d'ancêtres du DFS, pas l'ensemble des nœuds vus :
		// les références partagées entre branches parallèles doivent se ré-encoder,
		// seul un cycle réel doit être tronqué.
		if (!visited.add(this)) return null;
		try {
			var o = Json.createObject();
			// Sort keys alphabetically for consistent JSON output
			var keys = new java.util.ArrayList<>(fields.keySet());
			java.util.Collections.sort(keys);
			for (var key : keys) {
				var v = fields.get(key).get();
				o.putPOJO(ai.string(key), ai.toJSON(v, visited));
			}
			return o;
		} finally {
			visited.remove(this);
		}
	}

	public ClassLeekValue getClazz() {
		return clazz;
	}

	public int size() {
		return fields.size();
	}

	public String toString() {
		var sb = new StringBuilder();
		if (clazz != clazz.ai.objectClass) {
			sb.append(clazz.name).append(" ");
		}
		sb.append("{");
		boolean first = true;
		for (HashMap.Entry<String, ObjectVariableValue> field : fields.entrySet()) {
			if (first) first = false;
			else sb.append(", ");
			sb.append(field.getKey());
			sb.append(": ");
			sb.append(field.getValue().toString());
		}
		sb.append("}");
		return sb.toString();
	}

	@Override
	public int hashCode() {
		return this.id;
	}
}
