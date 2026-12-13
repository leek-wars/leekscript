package leekscript.runner.values;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

import leekscript.AILog;
import leekscript.Util;
import leekscript.runner.AI;
import leekscript.runner.LeekRunException;
import leekscript.common.LanguageFeature;
import leekscript.common.AccessLevel;
import leekscript.common.Error;
import leekscript.common.Type;

public class ClassLeekValue extends FunctionLeekValue<Object> {

	public static class ClassField {
		Object value;
		AccessLevel level;
		boolean isFinal;
		public ClassField(Object value, AccessLevel level, boolean isFinal) {
			this.value = value;
			this.level = level;
			this.isFinal = isFinal;
		}
	};

	public static class ClassMethod {
		FunctionLeekValue value;
		AccessLevel level;
		public ClassMethod(FunctionLeekValue value, AccessLevel level) {
			this.value = value;
			this.level = level;
		}
	};

	public static class ClassStaticMethod {
		FunctionLeekValue value;
		AccessLevel level;
		public ClassStaticMethod(FunctionLeekValue value, AccessLevel level) {
			this.value = value;
			this.level = level;
		}
	};

	public AI ai;
	public String name;
	public ClassLeekValue parent;
	public Type type;
	public LinkedHashMap<String, ClassField> fields = new LinkedHashMap<>();
	public LinkedHashMap<String, ObjectVariableValue> staticFields = new LinkedHashMap<>();
	public HashMap<Integer, ClassMethod> constructors = new HashMap<>();
	public HashMap<String, ClassMethod> methods = new HashMap<>();
	public HashMap<String, Object> genericMethods = new HashMap<>();
	public HashMap<String, ClassStaticMethod> staticMethods = new HashMap<>();
	public HashMap<String, Object> genericStaticMethods = new HashMap<>();
	public Class<?> clazz;
	// Le constructeur Java de la classe (paramètre : son propriétaire), cherché une fois : getConstructor
	// refait une recherche par réflexion et copie un Constructor à chaque appel, soit à chaque `new`
	private Constructor<?> javaConstructor;

	/** Une instance Java de la classe, liée à son propriétaire (le module qui la déclare, sinon l'IA). */
	private Object newJavaInstance() throws InstantiationException, IllegalAccessException, InvocationTargetException, NoSuchMethodException {
		var owner = this.owner != null ? this.owner : ai;
		if (javaConstructor == null) {
			javaConstructor = clazz.getConstructor(owner.getClass());
			Util.skipAccessCheck(javaConstructor);
		}
		return javaConstructor.newInstance(owner);
	}

	private Object fieldsArray;
	// v5, listes de membres vues hors de la classe : [0] de l'extérieur, [1] d'une descendante, par genre (cf memberList)
	private Object[][] memberLists;
	private Object staticFieldsArray;
	// Noms des méthodes (celles du parent comprises) ; le tableau de A.methods n'est construit qu'à sa lecture
	private final ArrayList<String> methodNames = new ArrayList<>();
	private final ArrayList<String> staticMethodNames = new ArrayList<>();
	private Object methodsArray;
	private Object staticMethodsArray;

	public ClassLeekValue(AI ai, String name) {
		this(ai, name, null, null);
	}

	/** v5 : l'instance de la classe de module qui englobe les objets de cette classe ; null = l'IA. */
	public Object owner = null;

	/** Classe déclarée par un module : `module` est l'instance de la classe Java du module. */
	public ClassLeekValue inModule(Object module) {
		this.owner = module;
		ai.registerModuleClass(this);
		return this;
	}

	public ClassLeekValue(AI ai, String name, ClassLeekValue parent) {
		this(ai, name, parent, null);
	}

	public ClassLeekValue(AI ai, String name, ClassLeekValue parent, Class<?> clazz) {
		super(0);
		// this.mAnonymous = new LeekAnonymousFunction() {
		// 	@Override
		// 	public Object run(ObjectLeekValue thiz, Object... values) throws LeekRunException {
		// 		return execute(ai, values);
		// 	}
		// };
		this.ai = ai;
		this.name = name;
		this.parent = parent;
		this.type = new Type(name, "c", "ClassLeekValue", "ClassLeekValue", "new ClassLeekValue()");
		this.clazz = clazz;
	}

	public void setParent(ClassLeekValue parent) throws LeekRunException {
		this.parent = parent;
		methodNames.addAll(parent.methodNames);
		staticMethodNames.addAll(parent.staticMethodNames);
	}

	public void addConstructor(int arg_count, FunctionLeekValue function, AccessLevel level) {
		constructors.put(arg_count, new ClassMethod(function, level));
	}

	public void addField(String field, AccessLevel level, boolean isFinal) {
		fields.put(field, new ClassField(null, level, isFinal));
	}

	// Enum (v5) : noms et valeurs (Long ou String) de ses constantes, dans l'ordre de déclaration ; null pour une classe
	private String[] enumNames = null;
	private Object[] enumValues = null;
	// Rang de chaque valeur, et de chaque nom
	private HashMap<Object, Integer> enumRanks = null;
	private HashMap<String, Integer> enumNameRanks = null;
	// Receveur des méthodes, par rang de constante (cf AI.EnumObject), créé au premier appel
	private Object[] enumObjects = null;

	/** Fait de cette classe celle d'une enum, de constantes `names` et de valeurs `values`. */
	public ClassLeekValue asEnum(String[] names, Object[] values) {
		this.enumNames = names;
		this.enumValues = values;
		this.enumObjects = new Object[names.length];
		this.enumRanks = new HashMap<>();
		this.enumNameRanks = new HashMap<>();
		for (int i = 0; i < names.length; i++) {
			enumRanks.put(values[i], i);
			enumNameRanks.put(names[i], i);
		}
		return this;
	}

	public boolean isEnum() {
		return enumNames != null;
	}

	/**
	 * Rang de la constante de valeur `value`, -1 si aucune : une recherche dans une table, facturée
	 * une opération. Comparaison exacte : 1.0 n'est pas 1 (un Double n'est jamais une clé).
	 */
	private int enumOrdinal(Object value) throws LeekRunException {
		ai.ops(1);
		var rank = enumRanks.get(value);
		return rank == null ? -1 : rank;
	}

	/** `Color.values()` : les valeurs, dans l'ordre de déclaration. */
	public ArrayLeekValue enumValues() throws LeekRunException {
		ai.ops(enumValues.length);
		return new ArrayLeekValue(ai, enumValues.clone());
	}

	/** `Color.fromValue(v)` : v s'il est la valeur d'une constante, sinon null. */
	public Object enumFromValue(Object value) throws LeekRunException {
		return enumOrdinal(value) < 0 ? null : value;
	}

	/** `Color.fromName(s)` : la valeur de la constante nommée s, sinon null. */
	public Object enumFromName(Object name) throws LeekRunException {
		ai.ops(1);
		var rank = name instanceof String text ? enumNameRanks.get(text) : null;
		return rank == null ? null : enumValues[rank];
	}

	/** `Color.nameOf(v)`, `c.name()` : le nom de la constante de valeur v, sinon null. */
	public Object enumNameOf(Object value) throws LeekRunException {
		int i = enumOrdinal(value);
		return i < 0 ? null : enumNames[i];
	}

	/** `c.ordinal()` : le rang de la constante de valeur v, -1 si aucune. */
	public long enumOrdinalOf(Object value) throws LeekRunException {
		return enumOrdinal(value);
	}

	/** `v instanceof Color` : v est-il la valeur d'une constante ? */
	public boolean enumContains(Object value) throws LeekRunException {
		return enumOrdinal(value) >= 0;
	}

	/** Le receveur d'un appel de méthode sur la constante de valeur v (cf AI.EnumObject). */
	public Object enumObject(Object value) throws LeekRunException {
		int i = enumOrdinal(value);
		if (i < 0) throw new LeekRunException(Error.ENUM_UNKNOWN_VALUE, new Object[] { name, ai.string(value) });
		var object = enumObjects[i];
		if (object == null) {
			try {
				object = newJavaInstance();
			} catch (ReflectiveOperationException e) {
				AI.rethrowInvocation(e);
				throw new IllegalStateException(e);
			}
			((AI.EnumObject) object).$v = enumValues[i];
			enumObjects[i] = object;
		}
		return object;
	}

	public void addStaticField(AI ai, String field, Object value, AccessLevel level, boolean isFinal) throws LeekRunException {
		staticFields.put(field, new ObjectVariableValue(ai, value, level, isFinal));
	}

	public void addStaticField(AI ai, String field, Type type, Object value, AccessLevel level, boolean isFinal) throws LeekRunException {
		staticFields.put(field, new ObjectVariableValue(ai, type, value, level, isFinal));
	}

	public void addMethod(String method, int argCount, FunctionLeekValue function, AccessLevel level) throws LeekRunException {
		methods.put(method + "_" + argCount, new ClassMethod(function, level));
		methodNames.add(method);
	}

	public void addGenericMethod(String method) {
		genericMethods.put(method, new GenericMethod(method, null, false));
	}

	/**
	 * Forme non liée d'une méthode, `A.m(objet, …)`. `checked` (v5, lue hors de la classe) : chaque
	 * appel vérifie les droits de `fromClass` sur la surcharge choisie.
	 */
	private class GenericMethod extends FunctionLeekValue<Object> {

		private final String method;
		private final ClassLeekValue fromClass;
		private final boolean checked;

		GenericMethod(String method, ClassLeekValue fromClass, boolean checked) {
			// Nommée pour que `string(a.m)` affiche `#Function A.m` et non `#Anonymous Function`
			super(1, "#Function " + ClassLeekValue.this.name + "." + method);
			this.method = method;
			this.fromClass = fromClass;
			this.checked = checked;
		}

		public Object run(AI ai, Object thiz, Object... arguments) throws LeekRunException {

			// Le receveur est le PREMIER argument de la forme non liée. L'erreur était
			// jusqu'ici seulement journalisée : l'appel continuait quand même et plantait
			// sur une ClassCastException Java au lieu de s'arrêter proprement.
			if (arguments.length == 0) {
				ai.addSystemLog(AILog.ERROR, Error.CAN_NOT_EXECUTE_WITH_ARGUMENTS, new String[] { LeekValueType.getParamString(arguments), "1+" });
				return null;
			}
			// `isInstance` et non `getClass() != clazz` : un objet d'une SOUS-classe est un
			// receveur parfaitement valide pour `A.m(objet, …)` (fausse erreur sinon).
			if (clazz != null && !clazz.isInstance(arguments[0])) {
				ai.addSystemLog(AILog.ERROR, Error.CAN_NOT_EXECUTE_WITH_ARGUMENTS, new String[] { LeekValueType.getParamString(arguments), "object" });
				return null;
			}

			final var methodCode = method + "_" + (arguments.length - 1);
			final var m = findMethod(methodCode);
			if (m != null) {
				var function = checked ? getMethod(ai, methodCode, fromClass) : m.value;
				return function == null ? null : function.run(ai, arguments[0], Arrays.copyOfRange(arguments, 1, arguments.length));
			}
			ai.addSystemLog(leekscript.AILog.ERROR, Error.UNKNOWN_METHOD, new String[] { name, createMethodError(methodCode) });
			return null;
		}
	}

	// Une méthode héritée n'est pas recopiée dans la `methods` de la sous-classe : toute
	// résolution par nom_arité doit remonter la hiérarchie.
	private ClassMethod findMethod(String methodCode) {
		var current = this;
		while (current != null) {
			var m = current.methods.get(methodCode);
			if (m != null) return m;
			current = current.parent;
		}
		return null;
	}

	/** Règles de {@link #getMethod} : une méthode de `owner` de niveau `level` est-elle accessible depuis `fromClass` ? */
	private static boolean canAccess(ClassLeekValue owner, AccessLevel level, ClassLeekValue fromClass) {
		return fromClass == owner || level == AccessLevel.PUBLIC || (level == AccessLevel.PROTECTED && fromClass != null && fromClass.descendsFrom(owner));
	}

	private void logMethodAccess(AccessLevel level, String method) throws LeekRunException {
		ai.addSystemLog(AILog.ERROR, level == AccessLevel.PROTECTED ? Error.PROTECTED_METHOD : Error.PRIVATE_METHOD, new String[] { name, method });
	}

	// Lecture d'une méthode comme valeur refusée par readMethod (erreur déjà loguée)
	public static final Object ACCESS_DENIED = new Object();
	private static final int DENIED = -2;

	/** Niveau d'accès LeekScript d'un champ ou d'une méthode d'une classe utilisateur compilée. */
	public static AccessLevel memberLevel(java.lang.reflect.AnnotatedElement member) {
		return member.isAnnotationPresent(leekscript.runner.Private.class) ? AccessLevel.PRIVATE : member.isAnnotationPresent(leekscript.runner.Protected.class) ? AccessLevel.PROTECTED : AccessLevel.PUBLIC;
	}

	/** Arité d'une clé de méthode `<nom>_<arité>` pour le préfixe `<nom>_`, ou -1 si la clé est d'un autre nom. */
	private static int arityOf(String key, String prefix) {
		if (!key.startsWith(prefix)) return -1;
		try {
			return Integer.parseInt(key.substring(prefix.length()));
		} catch (NumberFormatException e) {
			return -1;
		}
	}

	/**
	 * Plus grande arité déclarée pour ce nom de méthode, hiérarchie comprise, ou -1 si aucune
	 * méthode ne porte ce nom. `checked` (v5) : DENIED, erreur loguée, si aucune surcharge n'est
	 * accessible depuis `fromClass` (jusqu'à la v4 une méthode privée se lit comme valeur, des IA
	 * en dépendent).
	 */
	private int readableArity(String method, ClassLeekValue fromClass, boolean checked) throws LeekRunException {
		final String prefix = method + "_";
		int max = -1;
		boolean accessible = !checked;
		AccessLevel refused = null;
		for (var current = this; current != null; current = current.parent) {
			for (var entry : current.methods.entrySet()) {
				int arity = arityOf(entry.getKey(), prefix);
				if (arity < 0) continue;
				max = Math.max(max, arity);
				if (accessible) continue;
				var level = entry.getValue().level;
				if (canAccess(current, level, fromClass)) accessible = true;
				else if (refused == null || level == AccessLevel.PROTECTED) refused = level;
			}
		}
		if (max < 0 || accessible) return max;
		logMethodAccess(refused, method);
		return DENIED;
	}

	/**
	 * Méthode LIÉE à un objet : `t.m` capture son receveur comme une fermeture et s'appelle
	 * donc avec les seuls arguments de la méthode, `f(5, 6)` et non `f(t, 5, 6)`.
	 * C'est ce que dit déjà le TYPE de `t.m` (la signature de la méthode, sans receveur) ;
	 * la valeur renvoyée, elle, était la méthode générique non liée, d'où l'incohérence.
	 * La forme non liée reste accessible par la classe : `A.m(objet, 5, 6)`.
	 * Renvoie null si aucune méthode de ce nom n'existe, ACCESS_DENIED si `fromClass` n'a droit à
	 * aucune (v5). En v5 la méthode liée garde `fromClass` et vérifie la surcharge de chaque appel.
	 */
	public Object readMethod(Object object, String method, ClassLeekValue fromClass) throws LeekRunException {
		boolean checked = ai.getVersion() >= 5;
		int maxArity = readableArity(method, fromClass, checked);
		if (maxArity == DENIED) return ACCESS_DENIED;
		if (maxArity < 0) return null;
		return new BoundMethod(object, method, maxArity, fromClass, checked);
	}

	/**
	 * Chaque accès `t.m` crée une NOUVELLE méthode liée : il lui faut une égalité de valeur,
	 * sans quoi `t.m == t.m` vaut false et un Set ou une Map ne retrouve jamais la méthode
	 * qu'on y a rangée. Deux méthodes liées sont égales si elles portent le même nom
	 * sur le MÊME objet (identité, comme `==` entre objets). Le hash reprend celui de l'objet,
	 * son id, déterministe d'un combat à l'autre.
	 */
	private class BoundMethod extends FunctionLeekValue<Object> {

		private final Object object;
		private final String method;
		private final ClassLeekValue fromClass;
		private final boolean checked;

		BoundMethod(Object object, String method, int maxArity, ClassLeekValue fromClass, boolean checked) {
			super(maxArity, "#Function " + ClassLeekValue.this.name + "." + method);
			this.object = object;
			this.method = method;
			this.fromClass = fromClass;
			this.checked = checked;
		}

		public Object run(AI ai, Object thiz, Object... arguments) throws LeekRunException {
			// Surcharge exacte
			int target = arguments.length;
			var m = findMethod(method + "_" + target);
			if (m == null) {
				// Référence passée à une fonction d'ordre supérieur (arrayMap, etc.) qui appelle
				// le callback avec (élément, index, tableau) : on choisit la surcharge la plus
				// proche et on ajuste les arguments, comme pour les méthodes statiques.
				target = nearestOverload(arguments.length, getArgumentsCount(), n -> findMethod(method + "_" + n) != null);
				if (target < 0) {
					ai.addSystemLog(leekscript.AILog.ERROR, Error.UNKNOWN_METHOD, new String[] { name, createMethodError(method + "_" + arguments.length) });
					return null;
				}
				arguments = Arrays.copyOf(arguments, target);
				m = findMethod(method + "_" + target);
			}
			// v5 : droits de la classe qui a lu la méthode sur la surcharge choisie
			var function = checked ? getMethod(ai, method + "_" + target, fromClass) : m.value;
			return function == null ? null : function.run(ai, object, arguments);
		}

		@Override
		public boolean equals(Object other) {
			return other instanceof BoundMethod bound && bound.object == object && bound.method.equals(method);
		}

		@Override
		public int hashCode() {
			return 31 * object.hashCode() + method.hashCode();
		}
	}

	public void addStaticMethod(String method, int argCount, FunctionLeekValue function, AccessLevel level) throws LeekRunException {
		staticMethods.put("u_" + method + "_" + argCount, new ClassStaticMethod(function, level));
		staticMethodNames.add(method);
	}

	public void addGenericStaticMethod(String method) {
		// Toutes les surcharges (u_<method>_<arité>) sont déjà enregistrées ici : on lit les
		// arités disponibles pour que la référence se comporte comme une vraie fonction.
		final String prefix = "u_" + method + "_";
		int max = -1;
		for (var key : staticMethods.keySet()) {
			max = Math.max(max, arityOf(key, prefix));
		}
		// Arité rapportée = la plus grande surcharge, pour que les fonctions d'ordre supérieur
		// legacy (v1-3, qui adaptent via getArgumentsCount) passent le bon nombre d'arguments.
		genericStaticMethods.put(method, new GenericStaticMethod(method, Math.max(0, max), null, false));
	}

	/** Méthode statique comme valeur, `A.s`. `checked` : comme {@link GenericMethod}. */
	private class GenericStaticMethod extends FunctionLeekValue<Object> {

		private final String prefix;
		private final ClassLeekValue fromClass;
		private final boolean checked;

		GenericStaticMethod(String method, int maxArity, ClassLeekValue fromClass, boolean checked) {
			super(maxArity, "#Function " + ClassLeekValue.this.name + "." + method);
			this.prefix = "u_" + method + "_";
			this.fromClass = fromClass;
			this.checked = checked;
		}

		public Object run(AI ai, Object thiz, Object... arguments) throws LeekRunException {
			// Surcharge exacte, sinon référence passée à une fonction d'ordre supérieur (arrayMap,
			// etc.) qui appelle le callback avec (élément, index, tableau) : on choisit la surcharge
			// la plus proche et on ajuste les arguments (tronque le surplus, padde les manquants à
			// null) pour se comporter comme une fonction classique.
			var methodCode = prefix + arguments.length;
			var m = staticMethods.get(methodCode);
			if (m == null) {
				int target = nearestOverload(arguments.length, getArgumentsCount(), n -> staticMethods.containsKey(prefix + n));
				if (target < 0) {
					ai.addSystemLog(leekscript.AILog.ERROR, Error.UNKNOWN_METHOD, new String[] { name, createMethodError(methodCode) });
					return null;
				}
				arguments = Arrays.copyOf(arguments, target);
				methodCode = prefix + target;
				m = staticMethods.get(methodCode);
			}
			var function = checked ? getStaticMethod(ai, methodCode, fromClass) : m.value;
			return function == null ? null : function.run(ai, null, arguments);
		}
	}

	/** La surcharge la plus proche de `count` arguments : la plus grande en dessous, sinon la plus petite au-dessus (jusqu'à `max`), ou -1. */
	private static int nearestOverload(int count, int max, java.util.function.IntPredicate exists) {
		for (int n = count - 1; n >= 0; --n) {
			if (exists.test(n)) return n;
		}
		for (int n = count + 1; n <= max; ++n) {
			if (exists.test(n)) return n;
		}
		return -1;
	}

	// v5 : formes non liées vérifiées, une par classe appelante et par nom (une même lecture rend la même valeur)
	private HashMap<ClassLeekValue, HashMap<String, Object>> checkedGenerics;

	/**
	 * La forme non liée `generic` lue depuis `fromClass` : elle-même si l'appelant a droit à toutes ses
	 * surcharges (ou jusqu'à la v4), sinon une forme qui vérifie chaque appel. Décision gardée par
	 * appelant et par nom : les classes ne changent plus une fois déclarées.
	 */
	private Object checkedGeneric(String field, Object generic, ClassLeekValue fromClass) {
		if (ai.getVersion() < 5) return generic;
		if (checkedGenerics == null) checkedGenerics = new HashMap<>();
		var forCaller = checkedGenerics.computeIfAbsent(fromClass, c -> new HashMap<>());
		var known = forCaller.get(field);
		if (known != null) return known;
		java.util.function.BiPredicate<ClassLeekValue, AccessLevel> refused = (owner, level) -> !canAccess(owner, level, fromClass);
		Object view;
		if (generic instanceof GenericStaticMethod s) {
			view = anyOverload("u_" + field + "_", c -> c.staticMethods, false, refused) ? new GenericStaticMethod(field, s.getArgumentsCount(), fromClass, true) : generic;
		} else {
			view = anyOverload(field + "_", c -> c.methods, true, refused) ? new GenericMethod(field, fromClass, true) : generic;
		}
		forCaller.put(field, view);
		return view;
	}

	public Object getField(String field) throws LeekRunException {
		return getField(field, this);
	}

	/** Les noms que getField rend avant les champs statiques (`super` et `class` ne peuvent pas en être). */
	public static final Set<String> MEMBERS_BEFORE_STATIC_FIELDS = Set.of("fields", "staticFields", "methods", "staticMethods", "name");

	public Object getField(String field, ClassLeekValue fromClass) throws LeekRunException {
		switch (field) { // cf MEMBERS_BEFORE_STATIC_FIELDS
			case "fields": return memberList(0, fromClass);
			case "staticFields": return memberList(1, fromClass);
			case "methods": return memberList(2, fromClass);
			case "staticMethods": return memberList(3, fromClass);
			case "name": return name;
			case "super": return parent;
		}
		// Private
		var result = getStaticField(field, fromClass);
		if (result != null) {
			return result.get();
		}
		var generic = genericMethods.get(field);
		if (generic != null) return readableArity(field, fromClass, ai.getVersion() >= 5) == DENIED ? null : checkedGeneric(field, generic, fromClass);
		generic = genericStaticMethods.get(field);
		if (generic != null) return checkedGeneric(field, generic, fromClass);

		if (parent instanceof ClassLeekValue) {
			return parent.getField(field, fromClass);
		}
		return null;
	}

	public ObjectVariableValue getStaticField(String field, ClassLeekValue fromClass) throws LeekRunException {
		var result = staticFields.get(field);
		if (result != null) {
			if (fromClass == this) {
				return result;
			} else {
				// Protected : Access from descendant
				if (fromClass != null && fromClass.descendsFrom(this)) {
					if (result.level == AccessLevel.PRIVATE) {
						ai.addSystemLog(AILog.ERROR, Error.PRIVATE_STATIC_FIELD, new String[] { this.name, field });
						return null;
					}
					return result;
				} else {
					// Public : Access from outside
					if (result.level != AccessLevel.PUBLIC) {
						ai.addSystemLog(AILog.ERROR, result.level == AccessLevel.PROTECTED ? Error.PROTECTED_STATIC_FIELD : Error.PRIVATE_STATIC_FIELD, new String[] { this.name, field });
						return null;
					}
					return result;
				}
			}
		}
		return null;
	}

	/**
	 * v5 : écrire un champ statique hors de sa visibilité (privé hors de sa classe, protégé hors
	 * de sa descendance) est refusé, l'erreur est journalisée et la valeur reste inchangée, comme
	 * pour un champ d'instance privé. Jusqu'à la v4 l'écriture passe (des IA en dépendent).
	 */
	public boolean canWriteStaticField(String field, ClassLeekValue fromClass) throws LeekRunException {
		if (!LanguageFeature.STATIC_FIELD_VISIBILITY.enabledIn(ai.getVersion())) return true;
		// Même règle (et même erreur journalisée) que la lecture, sur la classe qui déclare le champ
		for (var c = this; c != null; c = c.parent instanceof ClassLeekValue p ? p : null) {
			if (c.staticFields.containsKey(field)) return c.getStaticField(field, fromClass) != null;
		}
		return true;
	}

	public Box getFieldL(String field) throws LeekRunException {
		var result = staticFields.get(field);
		if (result != null) {
			if (result.isFinal) {
				throw new LeekRunException(Error.CANNOT_ASSIGN_FINAL_FIELD);
			}
			return result;
		}
		if (parent instanceof ClassLeekValue) {
			return parent.getFieldL(field);
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
	}

	public Object initField(String field, Object value) throws LeekRunException {
		var result = staticFields.get(field);
		if (result != null) {
			return result.set(value);
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
	}

	public Object setField(String field, Object value) throws LeekRunException {
		var result = staticFields.get(field);
		if (result != null) {
			if (result.isFinal) {
				throw new LeekRunException(Error.CANNOT_ASSIGN_FINAL_FIELD);
			}
			return result.set(value);
		}
		throw new LeekRunException(Error.UNKNOWN_FIELD);
	}

	public Object field_inc(String field) throws LeekRunException {
		var result = getFieldL(field);
		return result.increment();
	}

	public Object field_pre_inc(String field) throws LeekRunException {
		var result = getFieldL(field);
		return result.pre_increment();
	}

	public Object field_dec(String field) throws LeekRunException {
		var result = getFieldL(field);
		return result.decrement();
	}

	public Object field_pre_dec(String field) throws LeekRunException {
		var result = getFieldL(field);
		return result.pre_decrement();
	}

	public Object field_add_eq(String field, Object value) throws LeekRunException {
		var result = getFieldL(field);
		return result.add_eq(value);
	}

	public Object field_sub_eq(String field, Object value) throws LeekRunException {
		var result = getFieldL(field);
		return result.sub_eq(value);
	}

	public Object field_mul_eq(String field, Object value) throws LeekRunException {
		var result = getFieldL(field);
		return result.mul_eq(value);
	}

	public Object field_pow_eq(String field, Object value) throws LeekRunException {
		var result = getFieldL(field);
		return result.pow_eq(value);
	}

	public Object field_div_eq(String field, Object value) throws LeekRunException {
		var result = getFieldL(field);
		return result.div_eq(value);
	}

	public Object field_intdiv_eq(String field, Object value) throws LeekRunException {
		var result = getFieldL(field);
		return result.intdiv_eq(value);
	}

	public Object field_mod_eq(String field, Object value) throws LeekRunException {
		var result = getFieldL(field);
		return result.mod_eq(value);
	}

	public Object field_bor_eq(String field, Object value) throws LeekRunException {
		var result = getFieldL(field);
		return result.bor_eq(value);
	}

	public Object field_arithmetic_eq(String field, Object value, AI.ArithmeticOperation operation, Type target) throws LeekRunException {
		return getFieldL(field).arithmetic_eq(value, operation, target);
	}

	public Object field_bit_eq(String field, Object value, AI.BitOperation operation, Type target) throws LeekRunException {
		return getFieldL(field).bit_eq(value, operation, target);
	}

	public Object field_bxor_eq(String field, Object value) throws LeekRunException {
		var result = getFieldL(field);
		return result.bxor_eq(value);
	}

	public Object field_band_eq(String field, Object value) throws LeekRunException {
		var result = getFieldL(field);
		return result.band_eq(value);
	}

	public Object field_shl_eq(String field, Object value) throws LeekRunException {
		var result = getFieldL(field);
		return result.shl_eq(value);
	}

	public Object field_shr_eq(String field, Object value) throws LeekRunException {
		var result = getFieldL(field);
		return result.shr_eq(value);
	}

	public Object field_ushr_eq(String field, Object value) throws LeekRunException {
		var result = getFieldL(field);
		return result.ushr_eq(value);
	}

	public Object field_coalesce_eq(String field, Object value) throws LeekRunException {
		var result = getFieldL(field);
		return result.coalesce_eq(value);
	}

	public Object callMethod(String method, ClassLeekValue fromClass, Object... arguments) throws LeekRunException {
		ai.ops(1);
		var result = getStaticMethod(ai, method, fromClass);
		if (result == null) {
			ai.addSystemLog(AILog.ERROR, Error.UNKNOWN_STATIC_METHOD, new String[] { name, createMethodError(method) });
			return null;
		}

		// Call method with new arguments, add the object at the beginning
		return result.run(ai, null, arguments);
	}

	public Object callStaticField(String field, ClassLeekValue fromClass, Object... arguments) throws LeekRunException {
		ai.ops(1);
		// Already check statically
		var result = staticFields.get(field);

		// Call the static field
		return ai.execute(result.get(), arguments);
	}

	public Object callConstructor(ObjectLeekValue thiz, Object... arguments) throws LeekRunException {
		var ctor = constructors.get(arguments.length);
		if (ctor == null) {
			ai.addSystemLog(AILog.ERROR, Error.UNKNOWN_CONSTRUCTOR, new String[] { name, String.valueOf(arguments.length) });
			return thiz;
		}
		ctor.value.run(ai, thiz, arguments);
		return thiz;
	}

	public static String createMethodError(String method) {
		int underscore = method.lastIndexOf("_");
		int argCount = Integer.parseInt(method.substring(underscore + 1));
		String methodRealName = method.substring(0, underscore) + "(";
		for (int i = 0; i < argCount; ++i) {
			if (i > 0) methodRealName += ", ";
			methodRealName += "x";
		}
		methodRealName += ")";
		return methodRealName;
	}

	/**
	 * Constructors
	 */
	public Object run(AI ai, Object thiz, Object... arguments) throws LeekRunException {
		// System.out.println("Class " + name + " execute " + Arrays.toString(arguments));
		if (this == ai.valueClass || this == ai.jsonClass || this == ai.systemClass || this == ai.functionClass || this == ai.classClass || this == ai.intervalClass) {
			ai.addSystemLog(AILog.ERROR, Error.UNKNOWN_CONSTRUCTOR, new String[] { name, String.valueOf(arguments.length) });
			return null;
		}
		if (this == ai.nullClass) return null;
		if (this == ai.booleanClass) return false;
		if (this == ai.integerClass) return 0l;
		if (this == ai.realClass || this == ai.numberClass) return 0.0;
		if (this == ai.stringClass) return "";
		if (this == ai.legacyArrayClass) {
			return new LegacyArrayLeekValue(ai);
		}
		if (this == ai.arrayClass) {
			// `new C(n[, valeur])` d'une classe C qui vaut Array (v5), comme `new Array(n[, valeur])`
			if ((arguments.length == 1 || arguments.length == 2) && LanguageFeature.ARRAY_SIZE_CONSTRUCTOR.enabledIn(ai.getVersion())) {
				return ai.new_arrayClass(arguments[0], arguments.length == 2 ? arguments[1] : null);
			}
			return new ArrayLeekValue(ai);
		}
		if (this == ai.mapClass) {
			return new MapLeekValue(ai);
		}
		if (this == ai.setClass) {
			return new SetLeekValue(ai);
		}
		if (this == ai.objectClass) return new ObjectLeekValue(ai, ai.objectClass);

		// Une enum n'a que ses constantes (`new` refusé à la compilation quand la classe y est connue)
		if (isEnum()) {
			ai.addSystemLog(AILog.ERROR, Error.UNKNOWN_CONSTRUCTOR, new String[] { name, String.valueOf(arguments.length) });
			return null;
		}

		// Create the actual object
		ai.ops(1);
		Object object = null;
		try {
			object = newJavaInstance();
		} catch (InstantiationException | IllegalAccessException | IllegalArgumentException | InvocationTargetException | NoSuchMethodException | SecurityException e1) {
			// Erreur normale (trop d'opés ou RAM) ou de la JVM
			AI.rethrowInvocation(e1);
			// Erreur dans le constructeur de la classe utilisateur : on la route vers le log du
			// combat (cause réelle déballée, visible par le joueur) plutôt que de la cracher sur
			// stdout via le stub ErrorManager, qui spammait les logs du worker.
			ai.addSystemLog(AILog.ERROR, e1);
		}
		return initFrom(object, arguments.length, arguments);
	}

	/*
	 * Suites de run() pour le `new C(args)` direct du code généré (v5), qui crée l'instance et appelle
	 * le bon init sans réflexion : au premier écart (exception, argument qu'init ne prendrait pas), il
	 * passe la main ici, au point où run() en serait, et le reste se déroule comme dans run().
	 */

	/**
	 * Reprise de run() : `e` (null s'il n'y en a pas) journalisée comme run() le fait, puis la recherche
	 * d'un init à partir de `from` arguments, sur `object` (null si sa création a échoué).
	 */
	public Object resume(Object object, RuntimeException e, int from, Object[] arguments) throws LeekRunException {
		if (e != null) ai.addSystemLog(AILog.ERROR, e);
		return initFrom(object, from, arguments);
	}

		/** La recherche d'un init de run(), à partir de `from` arguments. */
	private Object initFrom(Object object, int from, Object[] arguments) throws LeekRunException {
		// Recherche d'un constructeur à N arguments puis N - 1, N - 2 etc.
		for (var a = from; a >= 0; --a) {
			try {
				// var types = new Class<?>[a];
				var args = new Object[a];
				for (int i = 0; i < a; ++i) {
				// 	types[i] = Object.class;
					args[i] = arguments[i];
				}
				Method m = AI.findMethod(this.clazz, "init", args.length);
				if (m != null) {
					m.invoke(object, args);
					return object;
				}
			} catch (IllegalAccessException | IllegalArgumentException | SecurityException | InvocationTargetException e) {
				AI.rethrowInvocation(e);
				if (e instanceof IllegalArgumentException || e instanceof NoSuchMethodException) {
					ai.addSystemLog(AILog.ERROR, Error.UNKNOWN_CONSTRUCTOR, new String[] { name, String.valueOf(arguments.length) });
				} else {
					ai.addSystemLog(AILog.ERROR, e);
				}
			}
		}
		ai.addSystemLog(AILog.ERROR, Error.UNKNOWN_CONSTRUCTOR, new String[] { name, String.valueOf(arguments.length) });
		return object;
	}

	private Object getFieldsArray() throws LeekRunException {
		if (fieldsArray == null) fieldsArray = namesArray(clazz == null ? List.of() : Arrays.stream(AI.getFieldsCached(clazz)).map(Field::getName).toList());
		return fieldsArray;
	}

	private Object getStaticFieldsArray() throws LeekRunException {
		if (staticFieldsArray == null) staticFieldsArray = namesArray(staticFields.keySet());
		return staticFieldsArray;
	}

	private Object getMethodsArray() throws LeekRunException {
		if (methodsArray == null) methodsArray = namesArray(methodNames);
		return methodsArray;
	}

	private Object getStaticMethodsArray() throws LeekRunException {
		if (staticMethodsArray == null) staticMethodsArray = namesArray(staticMethodNames);
		return staticMethodsArray;
	}

	/**
	 * A.fields, A.staticFields, A.methods, A.staticMethods (`kind` 0 à 3). v5, lus hors de la classe :
	 * les membres publics, et protégés depuis une descendante, comme les accès. Jusqu'à la v4 et
	 * depuis la classe, tous (des IA en dépendent).
	 */
	private Object memberList(int kind, ClassLeekValue fromClass) throws LeekRunException {
		if (ai.getVersion() < 5 || fromClass == this) {
			return switch (kind) {
				case 0 -> getFieldsArray();
				case 1 -> getStaticFieldsArray();
				case 2 -> getMethodsArray();
				default -> getStaticMethodsArray();
			};
		}
		boolean descendant = fromClass != null && fromClass.descendsFrom(this);
		if (memberLists == null) memberLists = new Object[2][4];
		var lists = memberLists[descendant ? 1 : 0];
		if (lists[kind] == null) {
			java.util.function.Predicate<AccessLevel> visible = level -> level == AccessLevel.PUBLIC || (descendant && level == AccessLevel.PROTECTED);
			lists[kind] = namesArray(switch (kind) {
				case 0 -> clazz == null ? List.<String>of() : Arrays.stream(AI.getFieldsCached(clazz)).filter(f -> visible.test(memberLevel(f))).map(Field::getName).toList();
				case 1 -> staticFields.entrySet().stream().filter(e -> visible.test(e.getValue().level)).map(e -> e.getKey()).toList();
				case 2 -> methodNames.stream().filter(name -> anyOverload(name + "_", c -> c.methods, true, (owner, level) -> visible.test(level))).toList();
				default -> staticMethodNames.stream().filter(name -> anyOverload("u_" + name + "_", c -> c.staticMethods, true, (owner, level) -> visible.test(level))).toList();
			});
		}
		return lists[kind];
	}

	/** Une surcharge `<prefix><arité>` (de la hiérarchie si `inherited`) dont la classe et le niveau vérifient `test` ? */
	private boolean anyOverload(String prefix, java.util.function.Function<ClassLeekValue, java.util.Map<String, ?>> members, boolean inherited, java.util.function.BiPredicate<ClassLeekValue, AccessLevel> test) {
		for (var current = this; current != null; current = inherited ? current.parent : null) {
			for (var entry : members.apply(current).entrySet()) {
				if (arityOf(entry.getKey(), prefix) >= 0 && test.test(current, levelOf(entry.getValue()))) return true;
			}
		}
		return false;
	}

	private static AccessLevel levelOf(Object member) {
		return member instanceof ClassMethod m ? m.level : ((ClassStaticMethod) member).level;
	}

	/** Tableau LeekScript des noms, dans l'ordre, compté dans la RAM de l'IA. */
	private Object namesArray(Collection<String> names) throws LeekRunException {
		if (ai.getVersion() >= 4) {
			return new ArrayLeekValue(ai, names.toArray());
		}
		return new LegacyArrayLeekValue(ai, names.toArray());
	}

	public FunctionLeekValue getMethod(AI ai, String method, ClassLeekValue fromClass) throws LeekRunException {
		var m = methods.get(method);
		if (m != null) {
			// Private : depuis la classe ; Protected : depuis une descendante ; Public : de partout
			if (canAccess(this, m.level, fromClass)) return m.value;
			logMethodAccess(m.level, method);
			return null;
		}
		if (parent instanceof ClassLeekValue) {
			return ((ClassLeekValue) parent).getMethod(ai, method, fromClass);
		}
		return null;
	}

	public FunctionLeekValue getStaticMethod(AI ai, String method, ClassLeekValue fromClass) throws LeekRunException {
		var m = staticMethods.get(method);
		if (m != null) {
			// Private : Access from same class
			if (fromClass == this) {
				return m.value;
			} else {
				// Protected : Access from descendant
				if (fromClass != null && fromClass.descendsFrom(this)) {
					if (m.level == AccessLevel.PRIVATE) {
						ai.addSystemLog(AILog.ERROR, Error.PRIVATE_STATIC_METHOD, new String[] { this.name, method });
						return null;
					}
					return m.value;
				} else {
					// Public : Access from outside
					if (m.level != AccessLevel.PUBLIC) {
						ai.addSystemLog(AILog.ERROR, m.level == AccessLevel.PROTECTED ? Error.PROTECTED_STATIC_METHOD : Error.PRIVATE_STATIC_METHOD, new String[] { this.name, method });
						return null;
					}
					return m.value;
				}
			}
		}
		if (parent instanceof ClassLeekValue) {
			return ((ClassLeekValue) parent).getStaticMethod(ai, method, fromClass);
		}
		return null;
	}

	public FunctionLeekValue getSuperMethod(AI ai, String method, ClassLeekValue fromClass) throws LeekRunException {
		if (parent instanceof ClassLeekValue) {
			return ((ClassLeekValue) parent).getMethod(ai, method, fromClass);
		}
		return null;
	}

	public String string(AI ai) throws LeekRunException {
		return "<class " + name + ">";
	}

	@Override
	public String string(AI ai, Set<Object> visited) throws LeekRunException {
		return "<class " + name + ">";
	}

	public boolean equals(AI ai, Object comp) throws LeekRunException {
		if (comp instanceof ClassLeekValue) {
			return ((ClassLeekValue) comp).name.equals(this.name);
		}
		return false;
	}

	public Object toJSON(AI ai) {
		return name;
	}

	public boolean descendsFrom(ClassLeekValue clazz) {
		var current = this;
		while (current != null) {
			if (current == clazz) return true;
			if (current.parent instanceof ClassLeekValue) {
				current = (ClassLeekValue) current.parent;
			} else {
				return false;
			}
		}
		return false;
	}

	public int getArgumentsCount(AI ai) throws LeekRunException {
		return 1;
	}

	public Type getType() {
		return type;
	}
}
