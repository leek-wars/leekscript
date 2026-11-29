package leekscript.compiler.bytecode;

import java.lang.constant.ClassDesc;
import java.util.List;

/**
 * Expression Java typée, construite depuis l'AST LeekScript à la place du texte de
 * {@link leekscript.compiler.JavaWriter}. Chaque nœud correspond à une construction du Java
 * que JavaWriter écrit (appel par nom, cast, littéral, opérateur natif…) : le backend en
 * déduit les types comme javac, résout les surcharges (cf {@link Resolver}) et émet le bytecode.
 */
public sealed interface JExpr {

	/** Littéral : Long/Double/Integer/Boolean/String, ou null (type {@link JTypes.Null}). */
	record Lit(Object value, Class<?> type) implements JExpr {}

	/** Lecture d'une variable : locale de la méthode, ou champ de la classe générée. */
	record Read(BytecodeWriter.Slot var) implements JExpr {}

	/** `this` : l'instance de la classe en cours d'écriture. */
	record This() implements JExpr {}

	/** `Outer.this` : l'instance d'une classe englobante, par les champs `this$0`. */
	record Outer(BytecodeWriter.ClassContext target) implements JExpr {}

	/** Appel de méthode d'instance par son nom ; receveur null = `this` (méthode de l'IA). */
	record Call(JExpr receiver, String name, List<JExpr> args) implements JExpr {}

	/**
	 * Appel d'une méthode d'instance d'une classe générée, de signature connue (pas de résolution) :
	 * celle de l'IA ou d'un module (`owner`, une classe racine), null = la racine de la classe en cours.
	 */
	record Self(BytecodeWriter.ClassContext owner, String name, List<Class<?>> parameters, Class<?> returnType, List<JExpr> args) implements JExpr {
		public Self(String name, List<Class<?>> parameters, Class<?> returnType, List<JExpr> args) {
			this(null, name, parameters, returnType, args);
		}
	}

	/** `e instanceof T`. */
	record InstanceOf(JExpr expr, Class<?> type) implements JExpr {}

	/** `T.class`. */
	record ClassLit(Class<?> type) implements JExpr {}

	/** Appel de méthode statique par son nom. */
	record StaticCall(Class<?> owner, String name, List<JExpr> args) implements JExpr {}

	/** Champ statique (`Double.NaN`…). */
	record GetStatic(Class<?> owner, String name) implements JExpr {}

	/** `new T(args)`. */
	record New(Class<?> type, List<JExpr> args) implements JExpr {}

	/** `new <classe interne générée>(this, args)` : constructeur de paramètres connus, typé `type` (sa super-classe pour une anonyme). */
	record NewInner(ClassDesc desc, List<Class<?>> parameters, List<JExpr> args, Class<?> type) implements JExpr {}

	/** `e instanceof Object x` : range e dans la locale `temp` et vaut vrai s'il n'est pas null. */
	record BindNonNull(JExpr expr, BytecodeWriter.LocalVar temp) implements JExpr {}

	/** `a.length` d'un tableau Java. */
	record ArrayLength(JExpr array) implements JExpr {}

	/** `a[i]` sur un tableau Java. */
	record ArrayGet(JExpr array, JExpr index) implements JExpr {}

	/** `super.name(args)` : la méthode de la super-classe de la classe en cours, appelée sans liaison dynamique. */
	record SuperCall(String name, List<JExpr> args, Class<?> owner) implements JExpr {
		/**
		 * `owner` : la classe utilisateur dont on appelle le super (`u_X.super.m()`), qui peut englober la
		 * classe en cours (une fonction anonyme d'une de ses méthodes) ; null = la classe en cours.
		 */
		public SuperCall(String name, List<JExpr> args) {
			this(name, args, null);
		}
	}

	/** `new T[] { e1, e2… }`. */
	record NewArray(Class<?> component, List<JExpr> elements) implements JExpr {}

	/**
	 * Cast Java `(T) e` : conversions de cast du JLS (checkcast, unboxing, conversions primitives) ;
	 * `generic`, l'argument de type d'un `(FunctionLeekValue<String>) e` (dont run() rend un String), ou null.
	 */
	record Cast(Class<?> type, JExpr expr, BytecodeWriter.GType generic) implements JExpr {
		public Cast(Class<?> type, JExpr expr) {
			this(type, expr, null);
		}
	}

	/** Opérateur binaire natif : + - * / % & | ^ << >> >>> == != < > <= >= && ||. */
	record Binary(String op, JExpr left, JExpr right) implements JExpr {}

	/** Opérateur unaire natif : `-` ou `!`. */
	record Unary(String op, JExpr expr) implements JExpr {}

	/** Affectation `x = e`, de valeur la valeur affectée. */
	record Assign(BytecodeWriter.Slot var, JExpr value) implements JExpr {}

	/** Affectation composée native `x op= e` : `x = (T) (x op e)` (JLS 15.26.2). */
	record Compound(BytecodeWriter.Slot var, String op, JExpr value) implements JExpr {}

	/** `x++`, `x--`, `++x`, `--x` sur une variable numérique, primitive ou boxée (Long, Double). */
	record Inc(BytecodeWriter.Slot var, boolean increment, boolean prefix) implements JExpr {}

	/**
	 * Expression switch `(switch (0) { default -> { <instructions> yield <valeur>; } })` de JavaWriter, qui
	 * lie des locales au milieu d'une expression : javac l'écrit en `iconst_0; lookupswitch` sans cas.
	 */
	record SwitchYield(List<JExpr> statements, JExpr value) implements JExpr {}

	/** `value`, précédée de `statements` dans une expression switch s'il y en a. */
	static JExpr yielding(List<JExpr> statements, JExpr value) {
		return statements.isEmpty() ? value : new SwitchYield(statements, value);
	}

	/** Ternaire `c ? a : b`. */
	record Cond(JExpr condition, JExpr then, JExpr otherwise) implements JExpr {}

	static Lit of(long v) { return new Lit(v, long.class); }
	static Lit of(int v) { return new Lit(v, int.class); }
	static Lit of(double v) { return new Lit(v, double.class); }
	static Lit of(boolean v) { return new Lit(v, boolean.class); }
	static Lit of(String v) { return new Lit(v, String.class); }
	static Lit nul() { return new Lit(null, JTypes.Null.class); }

	static Call call(String name, JExpr... args) { return new Call(null, name, List.of(args)); }
}
