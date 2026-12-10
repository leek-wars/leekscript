package leekscript.compiler;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import leekscript.common.AccessLevel;
import leekscript.common.LanguageFeature;
import leekscript.compiler.bloc.ClassMethodBlock;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.bloc.Module;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;
import leekscript.compiler.instruction.ClassDeclarationInstruction;

/**
 * Les classes de l'utilisateur sans réflexion (v5). Sur un receveur dont le type n'est pas connu à la
 * compilation, `o.m(args)` et `o.x` passent par {@link leekscript.runner.AI#callObjectAccess} et
 * {@link leekscript.runner.AI#getField}, qui cherchent la méthode ou le champ Java au runtime et
 * l'atteignent par réflexion ; `new C(args)` passe par ClassLeekValue.run, qui crée l'instance et
 * cherche son `init` de même. Le code généré teste à la place la classe du receveur et appelle
 * directement le membre que le runtime aurait trouvé, et laisse au runtime tous les autres cas.
 *
 * Une branche `o instanceof C` couvre aussi les instances des descendantes de C, même déclarées
 * dans un module que le code ne voit pas : l'appel Java reste virtuel, et le compilateur garantit
 * qu'une descendante n'a pas d'autre méthode Java du même nom et du même nombre de paramètres
 * (une redéfinition garde les types des paramètres, OVERRIDDEN_METHOD_DIFFERENT_TYPE) ni d'autre
 * champ du même nom (FIELD_ALREADY_EXISTS), et qu'elle ne réduit pas la visibilité d'une méthode
 * (STRICT_OVERRIDE_VISIBILITY). Seuls les membres publics ont une branche : le droit d'accès ne
 * dépend alors pas de l'appelant.
 *
 * Seules les classes que le module voit par leur nom ont une branche (les siennes, celles qu'il
 * importe) : son Java ne dépend que d'elles, comme le reste de son code.
 */
public final class UserDispatch {

	private UserDispatch() {}

	/**
	 * Un paramètre d'une méthode Java : son type tel que le Java l'écrit. Method.invoke n'accepte un
	 * argument que s'il convient (déballé, élargi) ; le code généré le teste de même avant l'appel.
	 */
	public record Param(String javaType) {
		/** Le type Java, sans ses paramètres génériques (pour `instanceof` et les casts). */
		public String erased() {
			int lt = javaType.indexOf('<');
			return lt < 0 ? javaType : javaType.substring(0, lt);
		}

		/**
		 * Le test Java qu'un argument `a` doit passer pour que Method.invoke l'accepte (null : tout
		 * argument) : déballage d'un primitif, élargissement d'un entier vers un réel, null ou une
		 * instance pour un type référence. Un argument que le test refuse et qu'invoke aurait pris
		 * (Integer…) passe par le runtime, qui fait la même chose qu'avant.
		 */
		public String javaCheck(String a) {
			return switch (javaType) {
				case "Object" -> null;
				case "long" -> a + " instanceof Long";
				case "boolean" -> a + " instanceof Boolean";
				case "double" -> "(" + a + " instanceof Double || " + a + " instanceof Long)";
				default -> "(" + a + " == null || " + a + " instanceof " + erased() + ")";
			};
		}

		/** L'argument `a`, qui a passé {@link #javaCheck}, converti vers le paramètre. */
		public String javaArgument(String a) {
			return switch (javaType) {
				case "Object" -> a;
				case "long", "boolean" -> "(" + javaType + ") " + a;
				case "double" -> "((Number) " + a + ").doubleValue()";
				default -> "(" + erased() + ") " + a;
			};
		}
	}

	/** {@link Param#javaCheck} pour le backend bytecode. */
	private static JExpr bytecodeCheck(BytecodeWriter writer, Param p, JExpr a) {
		return switch (p.javaType()) {
			case "Object" -> null;
			case "long" -> new JExpr.InstanceOf(a, Long.class);
			case "boolean" -> new JExpr.InstanceOf(a, Boolean.class);
			case "double" -> new JExpr.Binary("||", new JExpr.InstanceOf(a, Double.class), new JExpr.InstanceOf(a, Long.class));
			default -> new JExpr.Binary("||", new JExpr.Binary("==", a, JExpr.nul()), new JExpr.InstanceOf(a, writer.typeNamed(p.erased())));
		};
	}

	/** {@link Param#javaArgument} pour le backend bytecode. */
	private static JExpr bytecodeArgument(BytecodeWriter writer, Param p, JExpr a) {
		return switch (p.javaType()) {
			case "Object" -> a;
			case "long" -> new JExpr.Cast(long.class, a);
			case "boolean" -> new JExpr.Cast(boolean.class, a);
			case "double" -> new JExpr.Call(new JExpr.Cast(Number.class, a), "doubleValue", List.of());
			default -> new JExpr.Cast(writer.typeNamed(p.erased()), a);
		};
	}

	/** {@link #javaChecks} pour le backend bytecode, sur les arguments `args`. */
	public static JExpr bytecodeChecks(BytecodeWriter writer, List<Param> params, List<JExpr> args) {
		JExpr condition = null;
		for (int i = 0; i < params.size(); i++) {
			var check = bytecodeCheck(writer, params.get(i), args.get(i));
			if (check != null) condition = condition == null ? check : new JExpr.Binary("&&", condition, check);
		}
		return condition;
	}

	/** {@link #javaArguments} pour le backend bytecode, sur les arguments `args`. */
	public static List<JExpr> bytecodeArguments(BytecodeWriter writer, List<Param> params, List<JExpr> args) {
		var converted = new ArrayList<JExpr>();
		for (int i = 0; i < params.size(); i++) converted.add(bytecodeArgument(writer, params.get(i), args.get(i)));
		return converted;
	}

	/** Les tests des arguments `a0`, `a1`… pour ces paramètres, joints par `&&` ; null s'il n'y en a pas. */
	public static String javaChecks(List<Param> params) {
		var checks = new ArrayList<String>();
		for (int i = 0; i < params.size(); i++) {
			var check = params.get(i).javaCheck("a" + i);
			if (check != null) checks.add(check);
		}
		return checks.isEmpty() ? null : String.join(" && ", checks);
	}

	/** Les arguments `a0`, `a1`… convertis vers ces paramètres, séparés par des virgules. */
	public static String javaArguments(List<Param> params) {
		var args = new ArrayList<String>();
		for (int i = 0; i < params.size(); i++) args.add(params.get(i).javaArgument("a" + i));
		return String.join(", ", args);
	}

	/** `o.name(…)` sur un receveur `instanceof owner` : la méthode Java `u_name` de ces paramètres. */
	public record MethodBranch(ClassDeclarationInstruction owner, String name, List<Param> params, String returnType) {}

	/** `o.name` sur un receveur `instanceof owner` : son champ Java public. */
	public record FieldBranch(ClassDeclarationInstruction owner, String name) {}

	/** L'init que ClassLeekValue.run appelle pour `new C(…)` à `arity` arguments : celui à `parameters.size()` paramètres. */
	public record Constructor(ClassDeclarationInstruction clazz, int arity, List<Param> parameters) {
		/** `create_u_<C>_<n>` : ni `new_u_<C_n>` d'une classe `C_n`, ni un autre membre généré. */
		public String methodName() {
			return "create_u_" + clazz.getInternalName() + "_" + arity;
		}
	}

	/** Les types Java des paramètres que Method.invoke sait remplir, testés par le code généré. */
	private static boolean supported(Param p) {
		return switch (p.javaType()) {
			case "long", "double", "boolean" -> true;
			case "int", "short", "byte", "char", "float", "void" -> false;
			default -> !p.javaType().contains("[");
		};
	}

	/**
	 * Une classe dont les membres Java sont ceux que déclare l'utilisateur : ni enum, ni générique (ses
	 * méthodes effacées pourraient côtoyer celles, typées, d'une descendante), ni descendante d'une classe
	 * du langage ou d'une classe générique.
	 */
	private static boolean eligible(ClassDeclarationInstruction clazz) {
		for (var c = clazz; c != null; c = c.getParent()) {
			if (c.internal || c.isEnum() || c.isGeneric()) return false;
		}
		return true;
	}

	private static boolean enabled(MainLeekBlock main) {
		return LanguageFeature.OO_STDLIB.enabledIn(main.getVersion());
	}

	/** Les classes de l'utilisateur que `module` (null : le module principal) voit par leur nom, dans un ordre stable. */
	public static List<ClassDeclarationInstruction> visibleClasses(MainLeekBlock main, Module module) {
		var key = module == null ? main.getMainModule() : module;
		return cached(main, new VisibleKey(key), () -> computeVisibleClasses(main, key));
	}

	// Clés du cache de la compilation (MainLeekBlock.userDispatchCache) : chaque site d'appel demande le même résultat
	private record VisibleKey(Module module) {}
	private record MethodsKey(Module module, String name, int arity) {}
	private record FieldsKey(Module module, String name) {}
	private record ConstructorsKey(ClassDeclarationInstruction clazz) {}

	@SuppressWarnings("unchecked")
	private static <T> T cached(MainLeekBlock main, Object key, java.util.function.Supplier<T> compute) {
		var cache = main.userDispatchCache;
		var value = cache.get(key);
		if (value == null) {
			value = compute.get();
			cache.put(key, value);
		}
		return (T) value;
	}

	private static List<ClassDeclarationInstruction> computeVisibleClasses(MainLeekBlock main, Module module) {
		var classes = new ArrayList<ClassDeclarationInstruction>();
		for (var clazz : main.getUserClasses()) {
			if (clazz.internal) continue;
			if (sameModule(main, clazz.getModule(), module)) classes.add(clazz);
		}
		if (module != null) {
			for (var name : module.getImportedClassNames()) {
				var clazz = main.getDefinedClass(name, module);
				if (clazz != null && !clazz.internal && !classes.contains(clazz)) classes.add(clazz);
			}
		}
		classes.sort(Comparator.comparing(ClassDeclarationInstruction::getJavaTypeName));
		return List.copyOf(classes);
	}

	private static boolean sameModule(MainLeekBlock main, Module a, Module b) {
		var mainModule = main.getMainModule();
		if (a == null) a = mainModule;
		if (b == null) b = mainModule;
		return a == b;
	}

	private static List<Param> params(MainLeekBlock main, ClassMethodBlock block, int count) {
		var params = new ArrayList<Param>();
		for (int i = 0; i < count; i++) params.add(new Param(block.getParametersDeclarations().get(i).getType().getJavaPrimitiveName(main.getVersion())));
		return params;
	}

	/** La méthode publique `name` à `arity` paramètres que `clazz` déclare elle-même, null sinon. */
	private static ClassDeclarationInstruction.ClassDeclarationMethod declared(ClassDeclarationInstruction clazz, String name, int arity) {
		var versions = clazz.getMethods().get(name);
		return versions == null ? null : versions.get(arity);
	}

	/** Les branches directes de `o.name(…)` à `arity` arguments dans le module `module`. */
	public static List<MethodBranch> methods(MainLeekBlock main, Module module, String name, int arity) {
		if (!enabled(main)) return List.of();
		return cached(main, new MethodsKey(module, name, arity), () -> computeMethods(main, module, name, arity));
	}

	private static List<MethodBranch> computeMethods(MainLeekBlock main, Module module, String name, int arity) {
		var owners = new ArrayList<ClassDeclarationInstruction>();
		for (var clazz : visibleClasses(main, module)) {
			var method = declared(clazz, name, arity);
			if (method != null && method.level == AccessLevel.PUBLIC && eligible(clazz)) owners.add(clazz);
		}
		var branches = new ArrayList<MethodBranch>();
		for (var clazz : owners) {
			// Une ancêtre qui a déjà sa branche couvre la classe (appel virtuel)
			if (owners.stream().anyMatch(o -> o != clazz && clazz.descendsFrom(o))) continue;
			var block = declared(clazz, name, arity).block;
			var params = params(main, block, arity);
			if (!params.stream().allMatch(UserDispatch::supported)) continue;
			branches.add(new MethodBranch(clazz, name, params, block.getType().returnType().getJavaPrimitiveName(main.getVersion())));
		}
		return List.copyOf(branches);
	}

	/** La méthode générée de la lecture `o.name`. */
	public static String fieldMethodName(String name) {
		return "getField_" + name;
	}

	/** Les branches directes de la lecture `o.name` dans le module `module`. */
	public static List<FieldBranch> fields(MainLeekBlock main, Module module, String name) {
		if (!enabled(main) || name.equals("class")) return List.of();
		return cached(main, new FieldsKey(module, name), () -> computeFields(main, module, name));
	}

	private static List<FieldBranch> computeFields(MainLeekBlock main, Module module, String name) {
		var branches = new ArrayList<FieldBranch>();
		for (var clazz : visibleClasses(main, module)) {
			var field = clazz.getFields().get(name);
			if (field != null && field.level == AccessLevel.PUBLIC && eligible(clazz)) branches.add(new FieldBranch(clazz, name));
		}
		return List.copyOf(branches);
	}

	/**
	 * Le `new C(…)` direct à `arity` arguments : l'init que ClassLeekValue.run trouverait en premier,
	 * à `arity` paramètres, sinon moins (AI.findMethod parmi les méthodes Java `init` de la classe et de
	 * ses ancêtres). Null si ce choix tiendrait à l'ordre de Class.getMethods() (deux `init` de même
	 * arité aux paramètres différents dans la lignée) ou à un paramètre que le code ne sait pas tester.
	 */
	private static Constructor constructor(MainLeekBlock main, ClassDeclarationInstruction clazz, int arity) {
		if (!eligible(clazz) || !clazz.isInstantiable()) return null;
		for (int a = arity; a >= 0; a--) {
			List<Param> found = null;
			for (var c = clazz; c != null; c = c.getParent()) {
				var ctor = c.getConstructors().get(a);
				if (ctor == null) continue;
				var params = ctor.block == null ? List.<Param>of() : params(main, ctor.block, a);
				if (found == null) found = params;
				else if (!found.equals(params)) return null;
			}
			if (found == null) continue;
			if (!found.stream().allMatch(UserDispatch::supported)) return null;
			return new Constructor(clazz, arity, found);
		}
		return null;
	}

	/** Le plus grand nombre de paramètres d'un init de la classe ou de ses ancêtres. */
	private static int maxConstructorArity(ClassDeclarationInstruction clazz) {
		int max = 0;
		for (var c = clazz; c != null; c = c.getParent()) {
			for (var a : c.getConstructors().keySet()) max = Math.max(max, a);
		}
		return max;
	}

	/** Les `new C(…)` directs que la classe déclare, un par nombre d'arguments jusqu'à son plus grand init. */
	public static List<Constructor> constructors(MainLeekBlock main, ClassDeclarationInstruction clazz) {
		if (!enabled(main)) return List.of();
		return cached(main, new ConstructorsKey(clazz), () -> {
			var result = new ArrayList<Constructor>();
			for (int n = 0; n <= maxConstructorArity(clazz); n++) {
				var ctor = constructor(main, clazz, n);
				if (ctor != null) result.add(ctor);
			}
			return List.copyOf(result);
		});
	}

	/** Le `new C(…)` direct d'un site d'appel à `arity` arguments, s'il existe (cf {@link #constructors}). */
	public static Constructor call(MainLeekBlock main, ClassDeclarationInstruction clazz, int arity) {
		for (var ctor : constructors(main, clazz)) if (ctor.arity() == arity) return ctor;
		return null;
	}
}
