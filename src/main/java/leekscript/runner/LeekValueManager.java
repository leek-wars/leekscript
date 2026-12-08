package leekscript.runner;

import java.lang.reflect.InvocationTargetException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import leekscript.AILog;
import leekscript.runner.AI.NativeObjectLeekValue;
import leekscript.runner.values.ArrayLeekValue;
import leekscript.runner.values.LegacyArrayLeekValue;
import leekscript.runner.values.MapLeekValue;
import leekscript.runner.values.ClassLeekValue;
import leekscript.runner.values.FunctionLeekValue;
import leekscript.runner.values.IntervalLeekValue;
import leekscript.runner.values.LeekValueType;
import leekscript.runner.values.ObjectLeekValue;
import leekscript.runner.values.SetLeekValue;
import leekscript.runner.values.Box;
import leekscript.common.AccessLevel;
import leekscript.common.Error;

public class LeekValueManager {

	public static Object parseJSON(Object o, AI ai) throws LeekRunException {
		// Handle Jackson JsonNode types first
		if (o instanceof JsonNode) {
			JsonNode node = (JsonNode) o;
			if (node.isNull() || node.isMissingNode()) {
				return null;
			}
			if (node.isBoolean()) {
				return node.asBoolean();
			}
			if (node.isString()) {
				return node.asString();
			}
			if (node.isInt()) {
				return (long) node.asInt();
			}
			if (node.isLong()) {
				return node.asLong();
			}
			if (node.isDouble() || node.isFloat()) {
				return node.asDouble();
			}
			if (node.isNumber()) {
				return node.asDouble();
			}
			// ArrayNode and ObjectNode will be handled below
		}

		if (o instanceof Boolean) {
			return o;
		}
		if (o instanceof String) {
			return o;
		}
		if (o instanceof Double) {
			return o;
		}
		if (o instanceof Integer) {
			return (long) (Integer) o;
		}
		if (o instanceof Long) {
			return o;
		}
		if (o instanceof BigInteger) {
			ai.addSystemLog(AILog.ERROR, Error.INVALID_OPERATOR, new String[] { "jsonDecode(" + ai.export(o) + ")" });
			return null;
		}
		if (o instanceof BigDecimal) {
			return ((BigDecimal) o).doubleValue();
		}
		if (o instanceof ArrayNode a) {
			var array = ai.newArray(a.size());
			for (var oo : a) {
				array.pushNoClone(ai, parseJSON(oo, ai));
			}
			return array;
		}
		if (o instanceof ObjectNode a) {
			var keys = new ArrayList<String>(a.size());
			a.properties().forEach(entry -> keys.add(entry.getKey()));
			Collections.sort(keys);

			if (ai.getVersion() <= 3) {
				var array = new LegacyArrayLeekValue(ai);
				for (var key : keys) {
					array.getOrCreate(ai, key).set(parseJSON(a.get(key), ai));
				}
				return array;
			}
			var object = new ObjectLeekValue(ai, ai.objectClass);
			for (String key : keys) {
				object.addField(ai, key, parseJSON(a.get(key), ai), AccessLevel.PUBLIC, false);
			}
			return object;
		}

		return "Class " + o.getClass().getSimpleName();
	}

	public static long bnot(AI ai, Object value) throws LeekRunException {
		return ~ai.longint(value);
	}

	public static Box getOrCreate(AI ai, Object value, Object index) throws LeekRunException {
		if (value instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) value).getOrCreate(ai, index);
		}
		throw new LeekRunException(Error.UNKNOWN_FUNCTION);
	}

	public static Box getFieldL(AI ai, Object value, String field) throws LeekRunException {
		// value = getValue(value);
		if (value instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) value).getFieldL(field);
		}
		if (value instanceof ClassLeekValue) {
			return ((ClassLeekValue) value).getFieldL(field);
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
	}

	public static Object callMethod(AI ai, Object value, String method, Object... arguments) throws LeekRunException {
		// Aucune méthode
		ai.addSystemLog(AILog.ERROR, Error.UNKNOWN_METHOD, new Object[] { value, method });
		return null;
	}

	public static Object callSuperMethod(AI ai, Object value, String method, Object... arguments) throws LeekRunException {
		// Aucune méthode
		ai.addSystemLog(AILog.ERROR, Error.UNKNOWN_METHOD, new Object[] { value, method });
		return null;
	}

	public static int getType(Object v) {
		if (v == null) return LeekValueType.NULL;
		if (v instanceof Boolean) return LeekValueType.BOOLEAN;
		if (v instanceof Number) return LeekValueType.NUMBER;
		if (v instanceof String) return LeekValueType.STRING;
		if (v instanceof LegacyArrayLeekValue || v instanceof ArrayLeekValue) return LeekValueType.ARRAY;
		if (v instanceof MapLeekValue) return LeekValueType.MAP;
		if (v instanceof ObjectLeekValue || v instanceof NativeObjectLeekValue) return LeekValueType.OBJECT;
		if (v instanceof ClassLeekValue) return LeekValueType.CLASS;
		if (v instanceof FunctionLeekValue) return LeekValueType.FUNCTION;
		if (v instanceof SetLeekValue) return LeekValueType.SET;
		if (v instanceof IntervalLeekValue) return LeekValueType.INTERVAL;
		if (v instanceof Box) return getType(((Box) v).get());
		return 0;
	}

	public static int getV1Type(Object v) {
		if (v == null) return LeekValueType.NULL_V1;
		if (v instanceof Boolean) return LeekValueType.BOOLEAN_V1;
		if (v instanceof Number) return LeekValueType.NUMBER_V1;
		if (v instanceof String) return LeekValueType.STRING_V1;
		if (v instanceof LegacyArrayLeekValue) return LeekValueType.ARRAY_V1;
		if (v instanceof ObjectLeekValue || v instanceof NativeObjectLeekValue) return LeekValueType.OBJECT_V1;
		if (v instanceof ClassLeekValue) return LeekValueType.CLASS_V1;
		if (v instanceof FunctionLeekValue) return LeekValueType.FUNCTION_V1;
		if (v instanceof SetLeekValue) return LeekValueType.SET_V1;
		if (v instanceof IntervalLeekValue) return LeekValueType.INTERVAL_V1;
		if (v instanceof Box box) return getV1Type(box.get());
		return 0;
	}

	public static String toJSON(AI ai, Object value) {
		return null;
	}

	public static Object executeArrayAccess(AI ai, Object array, Object key, ClassLeekValue fromClass, Object... arguments) throws LeekRunException {
		if (array instanceof ObjectLeekValue) {
			ai.ops(1);
			return ((ObjectLeekValue) array).callMethod(ai.string(key) + "_" + arguments.length, fromClass, arguments);
		} else if (array instanceof AI.NativeObjectLeekValue) {
			ai.ops(1);
			// Lookup by name + arity (not by exact parameter types), so methods
			// declared with typed parameters like `u_test_fct(long)` are found
			// when invoked via array-access syntax `obj["name"](args)`.
			var methodName = ai.string(key);
			var javaName = "u_" + methodName;
			var m = AI.findMethod(array.getClass(), javaName, arguments.length);
			if (m == null) {
				// Un champ qui contient une fonction s'appelle par crochets comme par le point
				// (`a['f']()` comme `a.f()`) : même chemin, droits d'accès compris.
				if (hasField(array.getClass(), methodName)) {
					return ai.callObjectAccess(array, methodName, javaName, fromClass, arguments);
				}
				ai.addSystemLog(AILog.ERROR, Error.UNKNOWN_METHOD, new String[] { AI.userClassName(array.getClass()), ClassLeekValue.createMethodError(methodName + "_" + arguments.length) });
				return null;
			}
			// v5 : mêmes droits que `obj.name(args)`. Jusqu'à la v4 les crochets passent (des IA en dépendent)
			if (ai.getVersion() >= 5 && !ai.canCallMethod(array.getClass(), m.getDeclaringClass(), m, methodName, fromClass)) return null;
			try {
				return m.invoke(array, arguments);
			} catch (IllegalAccessException | IllegalArgumentException | InvocationTargetException | SecurityException e) {
				AI.rethrowInvocation(e);
			}
			return null;
		} else if (array instanceof ClassLeekValue) {
			return ((ClassLeekValue) array).callMethod("u_" + ai.string(key) + "_" + arguments.length, fromClass, arguments);
		} else {
			return ai.execute(ai.get(array, key, fromClass), arguments);
		}
	}

	private static boolean hasField(Class<?> clazz, String name) {
		try {
			AI.getFieldCached(clazz, name);
			return true;
		} catch (NoSuchFieldException e) {
			return false;
		}
	}
}
