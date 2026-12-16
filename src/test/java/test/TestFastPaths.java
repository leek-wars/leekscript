package test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import leekscript.runner.AI;
import leekscript.runner.LeekOperations;
import leekscript.runner.LeekRunException;
import leekscript.runner.Session;
import leekscript.runner.values.ArrayLeekValue;
import leekscript.runner.values.BigIntegerValue;
import leekscript.runner.values.Box;
import leekscript.runner.values.ClassLeekValue;
import leekscript.runner.values.FunctionLeekValue;
import leekscript.runner.values.IntegerIntervalLeekValue;
import leekscript.runner.values.LegacyArrayLeekValue;
import leekscript.runner.values.MapLeekValue;
import leekscript.runner.values.SetLeekValue;

/**
 * Les opérations génériques du runtime ont un chemin rapide (quelques cas courants, assez court pour
 * que le JIT l'inline) devant `<nom>Slow`, qui garde le code complet. Chaque méthode publique doit
 * rendre exactement ce que rend sa version complète, pour toute valeur : résultat, exception,
 * opérations comptées, journaux et état des valeurs reçues après l'appel. Toutes les versions du
 * langage, chaque appel sur des valeurs et une IA neuves.
 */
public class TestFastPaths {

	/** Une valeur de la matrice, créée pour une IA donnée (les conteneurs sont modifiés par les put_*). */
	private record Value(String name, ValueFactory factory) {}

	@FunctionalInterface
	private interface ValueFactory {
		Object make(AI ai) throws Exception;
	}

	private static List<Value> values() {
		var list = new ArrayList<Value>();
		list.add(new Value("null", ai -> null));
		for (long l : new long[] { 0, 1, -1, 2, 7, 127, 128, -129, 1000, 1L << 53, (1L << 53) + 1, Long.MAX_VALUE, Long.MIN_VALUE }) {
			list.add(new Value("long " + l, ai -> l));
		}
		for (double d : new double[] { 0.0, -0.0, 1.0, -1.5, 2.5, 1e300, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 9.007199254740993E15 }) {
			list.add(new Value("real " + d, ai -> d));
		}
		list.add(new Value("true", ai -> true));
		list.add(new Value("false", ai -> false));
		for (String s : new String[] { "", "0", "12", "1.5", "abc", "true", "false" }) {
			list.add(new Value("string '" + s + "'", ai -> s));
		}
		list.add(new Value("big 3", ai -> new BigIntegerValue(ai, 3)));
		list.add(new Value("big 2^70", ai -> new BigIntegerValue(ai, BigInteger.ONE.shiftLeft(70))));
		list.add(new Value("array [1, 2.5]", ai -> new ArrayLeekValue(ai, new Object[] { 1L, 2.5 })));
		list.add(new Value("array []", ai -> new ArrayLeekValue(ai)));
		list.add(new Value("legacy [1, 'a']", ai -> new LegacyArrayLeekValue(ai, new Object[] { 1L, "a" })));
		list.add(new Value("map [1: 2]", ai -> {
			var map = new MapLeekValue(ai);
			map.put(1L, 2L);
			return map;
		}));
		list.add(new Value("set <1>", ai -> {
			var set = new SetLeekValue(ai);
			set.add(1L);
			return set;
		}));
		list.add(new Value("interval [1..3]", ai -> new IntegerIntervalLeekValue(ai, true, 1L, true, 3L)));
		list.add(new Value("function", ai -> new FunctionLeekValue<Object>(0) {
			@Override
			public Object run(AI ai2, Object thiz, Object... values) {
				return null;
			}
		}));
		list.add(new Value("box 5", ai -> new Box<>(ai, 5L)));
		list.add(new Value("box 2.5", ai -> new Box<>(ai, 2.5)));
		return list;
	}

	/** Méthode publique et sa version complète. */
	private record Pair(Method fast, Method slow) {}

	private static List<Pair> pairs() throws Exception {
		var pairs = new ArrayList<Pair>();
		for (var owner : List.of(AI.class, Box.class, LeekOperations.class)) {
			for (var slow : owner.getDeclaredMethods()) {
				if (!slow.getName().endsWith("Slow")) continue;
				var fast = owner.getMethod(slow.getName().substring(0, slow.getName().length() - 4), slow.getParameterTypes());
				slow.setAccessible(true);
				pairs.add(new Pair(fast, slow));
			}
		}
		return pairs;
	}

	/** Paramètres fournis par le test, hors matrice de valeurs. */
	private static boolean injected(Class<?> parameter) {
		return parameter == AI.class || parameter == int.class || parameter == ClassLeekValue.class;
	}

	/** Valeurs reçues que le chemin rapide examine : le conteneur seul pour get / put*, les deux opérandes sinon. */
	private static int examined(Method method) {
		return method.getName().equals("get") || method.getName().startsWith("put") ? 1 : 2;
	}

	private static AI newAI(int version) {
		return new AI(0, version) {
			@Override
			public Object runIA(Session session) {
				return null;
			}
		};
	}

	/** Ce qu'un appel laisse voir : résultat, exception, opérations, journaux, valeurs reçues après coup. */
	private static String observe(Method method, int version, List<Value> arguments) throws Exception {
		var ai = newAI(version);
		var logs = new StringBuilder();
		ai.getLogs().setStream(log -> logs.append(log).append('\n'));
		var parameters = method.getParameterTypes();
		var args = new Object[parameters.length];
		int v = 0;
		for (int i = 0; i < parameters.length; i++) {
			if (parameters[i] == AI.class) args[i] = ai;
			else if (parameters[i] == int.class) args[i] = 1;
			else if (injected(parameters[i])) args[i] = null;
			else args[i] = arguments.get(v++).factory().make(ai);
		}
		// Box : l'objet appelé est la valeur reçue ; LeekOperations : méthode statique
		Object target = null;
		if (method.getDeclaringClass() == AI.class) target = ai;
		else if (method.getDeclaringClass() == Box.class) target = new Box<>(ai, arguments.get(0).factory().make(ai));
		var sb = new StringBuilder();
		long before = ai.operations();
		try {
			var result = method.invoke(target, args);
			sb.append("= ").append(render(ai, result));
		} catch (InvocationTargetException e) {
			// Le message d'une exception Java peut disparaître à chaud (OmitStackTraceInFastThrow, que le
			// worker désactive) : seule sa classe compte ici, et l'erreur d'une LeekRunException
			var cause = e.getCause();
			sb.append("! ").append(cause.getClass().getName());
			if (cause instanceof LeekRunException l) sb.append(' ').append(l.getError());
		}
		sb.append(" | ops ").append(ai.operations() - before);
		for (var arg : args) if (arg != ai) sb.append(" | arg ").append(render(ai, arg));
		if (target instanceof Box<?> box) sb.append(" | box ").append(render(ai, box.get()));
		sb.append(" | logs ").append(logs);
		return sb.toString();
	}

	private static String render(AI ai, Object value) {
		if (value == null) return "null";
		try {
			return value.getClass().getSimpleName() + " " + ai.export(value);
		} catch (Exception e) {
			return value.getClass().getSimpleName() + " ?" + e.getClass().getSimpleName();
		}
	}

	@Test
	public void fastPathsBehaveLikeTheFullMethods() throws Exception {
		var values = values();
		var few = values.stream().filter(v -> List.of("null", "long 2", "real 2.5", "string '12'", "array [1, 2.5]").contains(v.name())).toList();
		assertEquals(5, few.size());
		var pairs = pairs();
		assertTrue(pairs.size() >= 20, "méthodes scindées trouvées : " + pairs.size());
		int checked = 0;
		for (var pair : pairs) {
			assertTrue(Modifier.isPrivate(pair.slow().getModifiers()), pair.slow().getName());
			int arity = (int) Arrays.stream(pair.fast().getParameterTypes()).filter(t -> !injected(t)).count();
			if (pair.fast().getDeclaringClass() == Box.class) arity++;
			for (int version = 1; version <= 5; version++) {
				for (var combination : combinations(values, arity, examined(pair.fast()), few)) {
					var expected = observe(pair.slow(), version, combination);
					var actual = observe(pair.fast(), version, combination);
					assertEquals(expected, actual, pair.fast().getName() + " v" + version + " " + combination.stream().map(Value::name).toList());
					checked++;
				}
			}
		}
		assertTrue(checked > 10_000, "cas vérifiés : " + checked);
	}

	/** Les suites de `arity` valeurs : toutes pour les `examined` premières, quelques-unes au-delà. */
	private static List<List<Value>> combinations(List<Value> values, int arity, int examined, List<Value> few) {
		List<List<Value>> result = new ArrayList<>();
		result.add(new ArrayList<>());
		for (int i = 0; i < arity; i++) {
			var next = new ArrayList<List<Value>>();
			for (var prefix : result) {
				for (var value : i < examined ? values : few) {
					var combination = new ArrayList<>(prefix);
					combination.add(value);
					next.add(combination);
				}
			}
			result = next;
		}
		return result;
	}
}
