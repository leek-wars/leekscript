package leekscript.runner;

import java.util.Arrays;

import leekscript.common.Type;

public class CallableVersion {

	public Type return_type;
	public Type[] arguments;
	public LeekFunctions function;
	public Type type;
	private final boolean[] nullKept;
	private final boolean generic;

	public CallableVersion(Type return_type) {
		this(return_type, new Type[0]);
	}

	public CallableVersion(Type return_type, Type[] arguments) {
		this.return_type = return_type;
		this.arguments = arguments;
		this.type = Type.function(return_type, arguments);
		this.nullKept = new boolean[arguments.length];
		boolean g = return_type.containsTypeVariable();
		if (!g) for (var a : arguments) if (a.containsTypeVariable()) { g = true; break; }
		this.generic = g;
	}

	/**
	 * L'argument garde son type pour l'analyse, mais le wrapper générique (argument any, LS1-3,
	 * fonction en valeur) passe la valeur brute, null compris, au lieu de la convertir (null vaudrait
	 * 0 pour un integer) : la méthode Java doit avoir une surcharge Object à cette position.
	 */
	public CallableVersion keepNull(int argument) {
		nullKept[argument] = true;
		return this;
	}

	public boolean keepsNull(int argument) {
		return nullKept[argument];
	}

	/** Copie de la signature (mêmes arguments, mêmes keepNull) avec un autre type de retour. */
	public CallableVersion withReturnType(Type returnType) {
		var copy = new CallableVersion(returnType, arguments);
		System.arraycopy(nullKept, 0, copy.nullKept, 0, nullKept.length);
		return copy;
	}

	/**
	 * La signature des paramètres, qui nomme l'enveloppe générique de la version. Un intervalle y porte le
	 * type de ses bornes (`ti`, `tr`) : `t` seul donnait le même nom aux deux versions d'intervalMin.
	 */
	public String getParametersSignature() {
		return signature(true);
	}

	private String signature(boolean intervalBounds) {
		String r = "";
		for (var argument : arguments) {
			r += argument.getSignature();
			if (intervalBounds && argument instanceof leekscript.common.IntervalType) r += argument.element().getSignature();
		}
		return r;
	}

	/**
	 * Les versions d'une fonction utilisée comme valeur, par enveloppe : chacune seule, sauf celles de même
	 * arité que seul le type de bornes d'un intervalle distingue (intervalMin, intervalToArray…), qui
	 * partageaient une enveloppe où la dernière l'emportait. Elles sont réunies dans une enveloppe qui garde
	 * cette dernière en repli (ses conversions, le comportement d'avant) et essaie les autres par instanceof.
	 * La première version d'un groupe est le repli de son enveloppe.
	 */
	/** Le nom (sans classe) de l'enveloppe générique des versions `versions` : `<fonction>_<signature>_…`. */
	public static String genericKey(java.util.List<CallableVersion> versions) {
		var key = new StringBuilder(versions.get(0).function.getName());
		for (var version : versions) key.append('_').append(version.getParametersSignature());
		return key.toString();
	}

	public static java.util.List<java.util.List<CallableVersion>> valueGroups(CallableVersion[] versions) {
		var groups = new java.util.LinkedHashMap<String, java.util.List<CallableVersion>>();
		for (var version : versions) groups.computeIfAbsent(version.arguments.length + ":" + version.signature(false), k -> new java.util.ArrayList<>()).add(version);
		var result = new java.util.ArrayList<java.util.List<CallableVersion>>();
		for (var group : groups.values()) {
			if (group.size() > 1) group.add(0, group.remove(group.size() - 1));
			result.add(group);
		}
		return result;
	}

	public String toString() {
		return Arrays.toString(this.arguments) + " => " + return_type;
	}

	public Type getType() {
		return type;
	}

	/**
	 * True if this signature mentions any type variable (generic version). Generic
	 * versions trigger type-variable inference + substitution at the call site
	 * ({@code LeekFunctionCall.verifyVersions}).
	 */
	public boolean isGeneric() {
		return generic;
	}

	/**
	 * Type de la signature, variables de type effacées vers leur borne (any) : celui que voit un
	 * programme sans génériques (v1-4), identique à l'ancienne signature non générique.
	 */
	public Type getErasedType() {
		if (!generic) return type;
		// Signature immuable : effacée une fois (lue à chaque référence d'une fonction système en v1-4)
		if (erasedType == null) {
			var variables = new java.util.HashSet<leekscript.common.TypeVariable>();
			collectTypeVariables(type, variables);
			var bindings = new java.util.HashMap<leekscript.common.TypeVariable, Type>();
			for (var variable : variables) bindings.put(variable, Type.ANY);
			erasedType = type.substitute(bindings);
		}
		return erasedType;
	}

	private Type erasedType = null;

	/** Variables de type mentionnées dans `type` (éléments, clés, signatures, unions). */
	public static void collectTypeVariables(Type type, java.util.Set<leekscript.common.TypeVariable> out) {
		if (type instanceof leekscript.common.TypeVariable variable) {
			out.add(variable);
		} else if (type instanceof leekscript.common.ArrayType || type instanceof leekscript.common.SetType || type instanceof leekscript.common.IntervalType) {
			collectTypeVariables(type.element(), out);
		} else if (type instanceof leekscript.common.MapType) {
			collectTypeVariables(type.key(), out);
			collectTypeVariables(type.element(), out);
		} else if (type instanceof leekscript.common.FunctionType function) {
			collectTypeVariables(function.returnType(), out);
			for (var a : function.getArguments()) collectTypeVariables(a, out);
		} else if (type instanceof leekscript.common.CompoundType compound) {
			for (var t : compound.getTypes()) collectTypeVariables(t, out);
		}
	}
}
