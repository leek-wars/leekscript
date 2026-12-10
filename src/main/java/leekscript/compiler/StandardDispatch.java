package leekscript.compiler;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import leekscript.common.LanguageFeature;
import leekscript.compiler.bytecode.JTypes;
import leekscript.runner.AI;
import leekscript.runner.LeekFunctions;
import leekscript.runner.values.ArrayLeekValue;
import leekscript.runner.values.IntegerIntervalLeekValue;
import leekscript.runner.values.MapLeekValue;
import leekscript.runner.values.RealIntervalLeekValue;
import leekscript.runner.values.SetLeekValue;

/**
 * Appel `x.m(args)` d'une méthode de bibliothèque sur un receveur dont le type n'est pas connu à la
 * compilation (v5, `var x`). {@link AI#callObjectAccess} y cherche la méthode Java au runtime et
 * l'appelle par réflexion. Le code généré passe à la place par une méthode `dispatch_<m>_<n>` de sa
 * classe, qui teste la classe du receveur et des arguments, appelle directement la méthode Java que
 * callObjectAccess aurait choisie, et retombe sur callObjectAccess dans tous les autres cas : même
 * méthode, mêmes opérations comptées, mêmes erreurs.
 *
 * Une branche n'est écrite que si la surcharge choisie par AI.pickOverload est certaine pour toutes les
 * valeurs qui passent ses tests, et ne dépend pas de l'ordre de Class.getMethods(), qui peut changer
 * d'une JVM à l'autre (une classe compilée peut tourner dans une autre JVM, par le cache).
 */
public final class StandardDispatch {

	private StandardDispatch() {}

	/**
	 * Receveur de classe `receiver` et arguments de classes `checks` (null : tout argument, null compris) :
	 * appel de `method` après `operations` opérations. `owner` : la classe qui qualifie l'appel ; une classe
	 * d'aide (`StringClass.length(ai, s)`) reçoit le receveur en argument, sinon la méthode est appelée sur lui.
	 */
	public record Branch(Class<?> receiver, Class<?> owner, Class<?>[] checks, Method method, int operations) {
		public boolean isStatic() {
			return Modifier.isStatic(method.getModifiers());
		}

		public boolean receiverArgument() {
			return owner != receiver;
		}
	}

	/** Une classe Java de valeur native, et sa classe de la bibliothèque (cf AI.standardClassOfValue). */
	private record Receiver(Class<?> type, String standardClass) {}

	// Aucune n'a de sous-classe : `instanceof` y vaut le `getClass() ==` sur lequel callObjectAccess cherche
	private static final List<Receiver> RECEIVERS = List.of(
		new Receiver(ArrayLeekValue.class, "Array"), new Receiver(MapLeekValue.class, "Map"), new Receiver(SetLeekValue.class, "Set"),
		new Receiver(IntegerIntervalLeekValue.class, "Interval"), new Receiver(RealIntervalLeekValue.class, "Interval"),
		new Receiver(String.class, "String"), new Receiver(Long.class, "Number"), new Receiver(Double.class, "Number")
	);

	/**
	 * Les branches directes de `x.name(…)` à `arity` arguments, et la méthode générée qui les porte :
	 * celles de la bibliothèque, puis celles des classes de l'utilisateur (cf {@link UserDispatch}).
	 */
	public record Dispatch(String name, int arity, List<Branch> branches, List<UserDispatch.MethodBranch> user) {
		public String methodName() {
			return "dispatch_" + name + "_" + arity;
		}
	}

	private record Key(String name, int arity, int version) {}
	// Seulement les aiguillages trouvés : les noms des méthodes des classes des joueurs n'y entrent pas
	private static final ConcurrentHashMap<Key, Dispatch> dispatches = new ConcurrentHashMap<>();

	/** L'aiguillage de `x.name(…)` à `arity` arguments, null si l'appel reste à callObjectAccess. */
	public static Dispatch of(String name, int arity, int version) {
		if (!LanguageFeature.OO_STDLIB.enabledIn(version)) return null;
		var key = new Key(name, arity, version);
		var dispatch = dispatches.get(key);
		if (dispatch != null) return dispatch;
		var branches = compute(name, arity, version);
		if (branches.isEmpty()) return null;
		return dispatches.computeIfAbsent(key, k -> new Dispatch(name, arity, branches, List.of()));
	}

	/** L'aiguillage de `x.name(…)` écrit dans la classe du module `module` (null : principal), branches des classes de l'utilisateur comprises. */
	public static Dispatch of(String name, int arity, leekscript.compiler.bloc.MainLeekBlock main, leekscript.compiler.bloc.Module module) {
		var dispatch = of(name, arity, main.getVersion());
		var user = UserDispatch.methods(main, module, name, arity);
		if (user.isEmpty()) return dispatch;
		return new Dispatch(name, arity, dispatch == null ? List.of() : dispatch.branches(), user);
	}

	/**
	 * Un argument de classe `value` (null : Object, sans test) passé à un paramètre `param` : ce que fait
	 * Method.invoke, déballage puis élargissement primitif (`(double) (long) x`). Rend les types des casts
	 * à appliquer, dans l'ordre.
	 */
	public static List<Class<?>> casts(Class<?> value, Class<?> param) {
		if (param == Object.class) return List.of();
		if (!param.isPrimitive()) return List.of(param);
		var unboxed = JTypes.unbox(value);
		return unboxed == param ? List.of(param) : List.of(unboxed, param);
	}

	private static List<Branch> compute(String name, int arity, int version) {
		var branches = new ArrayList<Branch>();
		for (var r : RECEIVERS) {
			var receiver = r.type();
			var builtin = LeekFunctions.getMethod(r.standardClass(), name, version);
			// Filtre de AI.resolveStandardCall : une fonction retirée ne revient pas en forme méthode
			if (builtin == null || builtin.isRemovedIn(version)) continue;
			boolean receiverArgument = builtin.isStatic();
			Class<?> owner = receiverArgument ? LeekFunctions.standardHelper(r.standardClass()) : receiver;
			if (owner == null) continue;
			// Les candidates de AI.pickOverload, triées : l'ordre de getMethods() n'est pas stable
			var candidates = new ArrayList<Method>();
			int length = arity + (receiverArgument ? 2 : 1);
			for (var m : owner.getMethods()) {
				if (!m.getName().equals(builtin.getJavaName())) continue;
				if (receiverArgument && !Modifier.isStatic(m.getModifiers())) continue;
				var params = m.getParameterTypes();
				if (params.length != length || params[0] != AI.class) continue;
				candidates.add(m);
			}
			candidates.sort(Comparator.comparing(Method::toGenericString));
			for (var method : candidates) {
				var checks = checks(method, receiverArgument);
				if (checks == null) continue;
				var full = new Value[length];
				int first = 1;
				if (receiverArgument) full[first++] = new Value(receiver, true);
				for (int i = 0; i < arity; i++) full[first + i] = checks[i] == null ? Value.ANY : new Value(checks[i], exact(checks[i]));
				if (pick(candidates, full) == method) {
					branches.add(new Branch(receiver, owner, checks, method, builtin.getOperations() - 1));
				}
			}
		}
		return List.copyOf(branches);
	}

	/** Le test de chaque argument pour que `method` convienne : sa classe, null pour un paramètre Object. Null si un paramètre ne s'y prête pas. */
	private static Class<?>[] checks(Method method, boolean receiverArgument) {
		var params = method.getParameterTypes();
		int first = receiverArgument ? 2 : 1;
		var checks = new Class<?>[params.length - first];
		for (int i = 0; i < checks.length; i++) {
			var p = params[first + i];
			if (p == Object.class) continue;
			if (p.isPrimitive()) {
				p = box(p);
				if (p == null) return null;
			}
			checks[i] = p;
		}
		return checks;
	}

	/** Valeur d'un argument : une instance de `type` (exactement, si `exact`), ou n'importe quelle valeur (ANY, null compris). */
	private record Value(Class<?> type, boolean exact) {
		static final Value ANY = new Value(null, false);
	}

	private enum Match { YES, NO, UNKNOWN }

	/**
	 * AI.pickOverload pour des arguments dont on ne connaît que la classe : la surcharge exacte s'il y en
	 * a une seule, sinon la seule qui élargit un entier en réel ; null si le choix dépend de valeurs
	 * inconnues ou de l'ordre des candidates.
	 */
	private static Method pick(List<Method> candidates, Value[] full) {
		Method exact = null, widened = null;
		int exacts = 0, wideneds = 0;
		for (var m : candidates) {
			var params = m.getParameterTypes();
			boolean no = false, unknown = false, isExact = true;
			for (int i = 1; i < full.length; i++) {
				var match = matches(params[i], full[i]);
				if (match == Match.NO) {
					// L'élargissement Long -> double de pickOverload
					match = params[i] == double.class ? matches(Long.class, full[i]) : Match.NO;
					isExact = false;
				}
				if (match == Match.NO) no = true;
				else if (match == Match.UNKNOWN) unknown = true;
			}
			if (no) continue;
			if (unknown) return null;
			if (isExact) { exact = m; exacts++; }
			else { widened = m; wideneds++; }
		}
		if (exacts > 0) return exacts == 1 ? exact : null;
		return wideneds == 1 ? widened : null;
	}

	/** AI.argMatches(param, v) pour toute valeur v que décrit `value`. */
	private static Match matches(Class<?> param, Value value) {
		if (value == Value.ANY) return param == Object.class ? Match.YES : Match.UNKNOWN;
		if (param.isPrimitive()) {
			param = box(param);
			if (param == null) return Match.NO;
		}
		if (param.isAssignableFrom(value.type())) return Match.YES;
		if (value.exact()) return Match.NO;
		return value.type().isAssignableFrom(param) || param.isInterface() || value.type().isInterface() ? Match.UNKNOWN : Match.NO;
	}

	/** La classe d'un argument qui passe `instanceof type` est-elle exactement `type` ? */
	private static boolean exact(Class<?> type) {
		if (Modifier.isFinal(type.getModifiers())) return true;
		return RECEIVERS.stream().anyMatch(r -> r.type() == type);
	}

	/** La boîte d'un primitif que reconnaît AI.argMatches, null pour les autres. */
	private static Class<?> box(Class<?> primitive) {
		if (primitive == long.class) return Long.class;
		if (primitive == double.class) return Double.class;
		if (primitive == boolean.class) return Boolean.class;
		if (primitive == int.class) return Integer.class;
		return null;
	}
}
