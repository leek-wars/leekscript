package test;

import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

import leekscript.common.Error;

@ExtendWith(SummaryExtension.class)
public class TestInference extends TestCommon {

	@Test
	public void testReturnTypeInference() throws Exception {
		section("Return type inference (#43)");

		// Retour littéral : le type de retour est inféré `integer`, donc `integer m = f()`
		// ne warn pas en strict v5. En v4 (inférence désactivée) le retour reste `any` et
		// l'affectation à un integer warn : prouve l'inférence ET son gating v5.
		code_strict_v5_("function getFive() { return 5 } integer m = getFive() return m").noWarning();
		code_strict_v4("function getFive() { return 5 } integer m = getFive() return m").warning(Error.DANGEROUS_CONVERSION_VARIABLE);
		// Runtime inchangé.
		code_v5("function getFive() { return 5 } return getFive() * 2").equals("10");
		code_v4_("function getFive() { return 5 } return getFive() * 2").equals("10");

		// Plusieurs branches du même type, toutes terminales : inféré `integer`.
		code_strict_v5_("function f(c) { if (c) { return 1 } else { return 2 } } integer m = f(true) return m").noWarning();

		// Retour d'une chaîne : inféré `string`.
		code_strict_v5_("function greet() { return \"hi\" } string s = greet() return s").noWarning();

		// Annotation explicite respectée (inférence non régressive).
		code_strict_v5_("function f() -> integer { return 5 } integer m = f() return m").noWarning();
		// `-> any` explicite BLOQUE l'inférence : le retour reste `any`, l'affectation warn.
		code_strict_v5_("function f() -> any { return 5 } integer m = f() return m").warning(Error.DANGEROUS_CONVERSION_VARIABLE);
	}

	@Test
	public void testReturnTypeInference_nullable() throws Exception {
		section("Return type inference — chute en fin de corps (#43)");

		// Le corps peut tomber en fin (pas de return sur tous les chemins) → le type inféré
		// inclut `null` : `integer m = f()` warn en strict (int | null), et f(false) renvoie
		// bien `null` (et NON 0) au runtime — c'est l'invariant de correction du retour implicite.
		code_strict_v5_("function f(c) { if (c) { return 5 } } integer m = f(true) return m").warning(Error.DANGEROUS_CONVERSION_VARIABLE);
		code_v5("function f(c) { if (c) { return 5 } } return f(true)").equals("5");
		code_v5("function f(c) { if (c) { return 5 } } return f(false)").equals("null");
		// Aucun return du tout → renvoie null.
		code_v5("function f() { var x = 5 } return f()").equals("null");
	}

	@Test
	public void testReturnTypeInference_recursion() throws Exception {
		section("Return type inference — récursion (#43)");

		// Récursion : l'appel récursif vaut `any` au moment de l'analyse → l'union retombe
		// sur `any` (pas de point fixe, pas de boucle infinie). Le runtime reste correct.
		code_v5("function fact(n) { if (n <= 1) { return 1 } return n * fact(n - 1) } return fact(5)").equals("120");
		// Récursion mutuelle : pas de crash, runtime correct.
		code_v5("function isEven(n) { if (n == 0) { return true } return isOdd(n - 1) } function isOdd(n) { if (n == 0) { return false } return isEven(n - 1) } return isEven(10)").equals("true");
	}

	@Test
	public void testReturnTypeInference_generic() throws Exception {
		section("Return type inference — corps générique non annoté (#43)");

		// Un corps générique SANS `-> T` infère le retour T (effacé en Object, re-casté au
		// site d'appel via la substitution générique). Équivaut à annoter `-> T`.
		code_v5("function f<T>(T x) { return x } return f(5)").equals("5");
		code_v5("function f<T>(T x) { return x } return f([1, 2, 3])").equals("[1, 2, 3]");
		// La substitution donne un type précis : `integer m = f(5)` ne warn pas en strict.
		code_strict_v5_("function f<T>(T x) { return x } integer m = f(5) return m").noWarning();
	}

	@Test
	public void testReturnTypeInference_propagation() throws Exception {
		section("Return type inference — propagation à travers les appels (#43 T2)");

		// Chaîne de helpers a -> b -> c -> littéral. L'analyse à la demande infère c avant b
		// avant a, quel que soit l'ordre de déclaration (a déclaré AVANT c) → a() est typé
		// `integer`, donc `integer m = a()` ne warn pas en strict.
		code_strict_v5_("function a() { return b() } function b() { return c() } function c() { return 42 } integer m = a() return m").noWarning();
		code_v5("function a() { return b() } function b() { return c() } function c() { return 42 } return a()").equals("42");

		// Récursion mutuelle via l'analyse à la demande : pas de boucle infinie ni de crash,
		// runtime correct (le type retombe sur any pour le cycle).
		code_v5("function ping(n) { if (n <= 0) { return 0 } return pong(n - 1) } function pong(n) { return ping(n - 1) } return ping(5)").equals("0");

		// Sûreté de la ré-entrance : la valeur par défaut d'un paramètre de l'appelé ne voit
		// PAS les locales de l'appelant (la résolution se fait en preAnalyze, contexte correct,
		// avant toute analyse à la demande). `leaked` reste donc inconnu dans callee.
		code_v5("function caller() { var leaked = 99 return callee() } function callee(p = leaked) { return p } return caller()").error(Error.UNKNOWN_VARIABLE_OR_FUNCTION);
	}


	@Test
	public void testParameterMonomorphization_collections() throws Exception {
		section("Parameter monomorphization — collections (#43 T3)");

		// Array/Map/Set : un paramètre non annoté appelé avec une collection crée une variante
		// typée vers le type LARGE (Array<any>/Map/Set) → méthodes en dispatch statique, sémantique
		// préservée (sum() reste real, mutation visible, accès élément correct).
		code_v5("function total(a) { return a.sum() } return total([1, 2, 3])").equals("6.0");
		code_v5("function f(a) { a.push(4) return a } return f([1, 2, 3])").equals("[1, 2, 3, 4]");
		code_v5("function first(a) { return a[0] } return first([7, 8, 9])").equals("7");
		code_v5("function sz(m) { return m.size() } return sz([1 : 10, 2 : 20])").equals("2");
		code_v5("function get(m) { return m[1] } return get([1 : 10, 2 : 20])").equals("10");
		code_v5("function has(s) { return s.contains(2) } return has(<1, 2, 3>)").equals("true");

		// Profils mixtes selon le site : array ET int → deux variantes distinctes.
		code_v5("function id(x) { return x } return id([1, 2])[0] + id(5)").equals("6");
	}



	@Test
	public void testParameterMonomorphization() throws Exception {
		section("Parameter monomorphization (#43 tranche 3)");

		// Cœur : un paramètre non annoté appelé avec un type concret crée une VARIANTE
		// spécialisée (corps re-parsé + analysé typé, 1×). Son type de retour précis se
		// PROPAGE à l'appelant → en strict v5, `integer m = dbl(5)` ne warn plus (dbl(5)
		// dispatche vers la variante dbl$i qui renvoie int). v4 (off) → x any → warn.
		code_strict_v5_("function dbl(x) { return x * 2 } integer m = dbl(5) return m").noWarning();
		code_strict_v4("function dbl(x) { return x * 2 } integer m = dbl(5) return m").warning(Error.DANGEROUS_CONVERSION_VARIABLE);
		// Runtime correct (la variante produit la même valeur).
		code_v5("function dbl(x) { return x * 2 } return dbl(21)").equals("42");
		code_v4_("function dbl(x) { return x * 2 } return dbl(21)").equals("42");

		// Argument = local typé (pas un littéral) : profil int détecté pareil.
		code_v5("function dbl(x) { return x * 2 } var n = 7 return dbl(n)").equals("14");

		// real et bool.
		code_strict_v5_("function half(x) { return x / 2.0 } real r = half(9) return r").noWarning();
		code_v5("function neg(b) { return !b } return neg(true)").equals("false");

		// Profils MULTIPLES : la même fonction appelée int ET real → DEUX variantes (id$i, id$r),
		// chacune correcte. (id$a — appel any — garderait la générique.)
		code_v5("function id(x) { return x } return id(5) + id(10)").equals("15");
		code_v5("function id(x) { return x } return [id(5), id(2.5)]").equals("[5, 2.5]");

		// String : un paramètre appelé avec une string crée une variante typée (méthodes string
		// résolues statiquement). Runtime correct. (En strict, le CORPS générique `s.length()`
		// sur `any` warn FIELD_MAY_NOT_EXIST indépendamment — strict encourage l'annotation ;
		// la conversion d'appel, elle, est bien propagée précise.)
		code_v5("function up(s) { return s.toUpper() } return up(\"hi\")").equals("\"HI\"");
		code_v5("function len(s) { return s.length() } return len(\"hello\")").equals("5");
		code_v5("function f(s) { return s + \"!\" } return f(\"hi\")").equals("\"hi!\"");
	}


	@Test
	public void testParameterMonomorphization_class() throws Exception {
		section("Parameter monomorphization — types classe (#43 T3, getHP(entity))");

		// Un paramètre non annoté appelé avec une instance de classe crée une variante typée :
		// l'accès méthode se résout statiquement (plus de dispatch dynamique par nom).
		code_v5("class A { getX() { return 7 } } function get(a) { return a.getX() } return get(new A())").equals("7");

		// Le cas phare de l'issue #43 : un helper `getHP(entity)` non typé devient typé.
		code_v5("class Entity { getLife() { return 100 } } function getHP(e) { return e.getLife() } return getHP(new Entity())").equals("100");

		// DISPATCH VIRTUEL à travers la variante : le paramètre est typé par le type STATIQUE de
		// l'argument ; une sous-classe redéfinissant la méthode appelle bien la redéfinition.
		code_v5("class A { getX() { return 1 } } class B extends A { getX() { return 2 } } function get(a) { return a.getX() } return get(new B())").equals("2");
		code_v5("class A { getX() { return 1 } } class B extends A { getX() { return 2 } } function get(a) { return a.getX() } A a = new B() return get(a)").equals("2");

		// Profils MULTIPLES : la même fonction appelée avec deux classes différentes → deux
		// variantes distinctes, chacune correcte.
		code_v5("class A { v() { return 1 } } class C { v() { return 9 } } function get(x) { return x.v() } return get(new A()) + get(new C())").equals("10");

		// Mélange primitif + classe selon le site d'appel (une variante par profil).
		code_v5("class A { v() { return 3 } } function f(x) { return x } return f(5) + f(new A()).v()").equals("8");
	}

	@Test
	public void testParameterMonomorphization_generics() throws Exception {
		section("Parameter monomorphization — classes génériques (#43 T3, Box<T>)");

		String BOX = "class Box<T> { T value constructor(T v) { this.value = v } public T get() { return this.value } } ";
		// Un paramètre non annoté appelé avec Box<integer> reçoit le type paramétré PRÉCIS :
		// le corps re-parsé type b.get()/b.value en int → variante `f_unwrap$v0(u_Box)` au
		// retour int qui se PROPAGE à l'appelant (confirmé white-box : `long u_r = ...$v0(...)`).
		// (Comme pour string, le CORPS générique `b.get()` sur `any` warn FIELD_MAY_NOT_EXIST
		// en strict indépendamment de la monomorphisation ; la conversion d'appel est précise.)
		code_v5(BOX + "function unwrap(b) { return b.get() } return unwrap(new Box(5))").equals("5");
		// Accès direct au champ générique précis dans la variante.
		code_v5(BOX + "function val(b) { return b.value } return val(new Box(42))").equals("42");
		// Box<string> : variante DISTINCTE (clé de cache injective par liaisons), retour string.
		code_v5(BOX + "function unwrap(b) { return b.get() } return unwrap(new Box('hi'))").equals("\"hi\"");
		// Box<integer> ET Box<string> de la MÊME fonction dans le même programme → deux
		// variantes distinctes (la clé inclut les liaisons), chacune correcte.
		code_v5(BOX + "function unwrap(b) { return b.get() } return unwrap(new Box(5)) + \", \" + unwrap(new Box('hi'))").equals("\"5, hi\"");
		// Deux profils Box<int> de la même fonction → variante réutilisée (cache).
		code_v5(BOX + "function len(b) { return b.get() } return len(new Box(5)) + len(new Box(7))").equals("12");
	}

	// Tri rapide dont le corps perd le type de ses paramètres (var i = lo) : récursion à profils mêlés
	private static final String QS = "global A = [5, 3, 8, 1, 9, 2] function qs(lo, hi) { var i = lo var j = hi var p = A[(lo + hi) \\ 2] while (i <= j) { while (A[i] < p) i++ while (A[j] > p) j-- if (i <= j) { var t = A[i] A[i] = A[j] A[j] = t i++ j-- } } if (lo < j) qs(lo, j) if (i < hi) qs(i, hi) } ";

	/** Compile `code` en non strict ; rend le fichier (diagnostics) et le Java. */
	private static java.util.Map.Entry<leekscript.compiler.AIFile, String> compileNonStrict(String code, int version) throws Exception {
		var file = new leekscript.compiler.AIFile("<inference>", code, 0, version, -1, false);
		file.setRootClass("AI");
		file.setJavaClass("AI_inference");
		var generated = new leekscript.compiler.IACompiler().compile(file, new leekscript.compiler.Options(version, false, false, true, null, true), true).getJavaCode();
		return java.util.Map.entry(file, generated);
	}

	private static String javaOf(String code) throws Exception {
		return javaOf(code, 5);
	}

	private static String javaOf(String code, int version) throws Exception {
		return compileNonStrict(code, version).getValue();
	}

	// Le même, dont `i` et `j` restent dynamiques (`??` n'a pas de valeur exacte, cf VarInference)
	private static final String QS_DYNAMIC = QS.replace("var i = lo var j = hi", "var i = lo ?? 0 var j = hi ?? 0");

	@Test
	public void testParameterMonomorphization_recursion() throws Exception {
		// Les appels récursifs de qs vont à la générique : l'appelant la prend aussi
		var java = javaOf(QS_DYNAMIC + "qs(0, 5) return A");
		assertTrue(java.contains("f_qs(0l, 5l)"), java);
		assertFalse(java.contains("f_qs$ia(") || java.contains("f_qs$ai("), java);
		// Avec `i` et `j` typés par inférence, toute la récursion reste dans la variante
		var typed = javaOf(QS + "qs(0, 5) return A");
		assertTrue(typed.contains("f_qs$ii(0l, 5l)") && typed.contains("f_qs$ii(u_lo, u_j)") && typed.contains("f_qs$ii(u_i, u_hi)"), typed);
		// Une récursion qui reste dans la variante la garde, même avec une branche vers la générique
		var fact = javaOf("global m = [:] function fact(n) { if (n > 1000) { return fact(m[n]) } if (n <= 1) { return 1 } return n * fact(n - 1) } return fact(5)");
		assertTrue(fact.contains("f_fact$i(5l)") && fact.contains("f_fact$i(u_n - 1l)"), fact);
		// La générique qui s'appelle avec un profil concret garde sa variante
		var walk = javaOf("function walk(x) { if (x == null) { return walk(3) } return x <= 0 ? 0 : walk(x - 1) } var v = null return walk(v)");
		assertTrue(walk.contains("f_walk$i(3l)"), walk);
	}

	@Test
	public void testVarInference_typed() throws Exception {
		// Non strict v5 : une `var` qui ne reçoit que des valeurs exactes, lue là où son type ne change rien
		var java = javaOf("var n = 27 var steps = 0 while (n != 1) { if (n % 2 == 0) { n = n \\ 2 } else { n = 3 * n + 1 } steps++ } return steps");
		assertTrue(java.contains("long u_n = ") && java.contains("long u_steps = "), java);
		var real = javaOf("var x = 0.5 var b = false for (var i = 0; i < 10; i++) { x *= 2 x /= 3 b = !b } var r = x var rb = b return [r, rb]");
		assertTrue(real.contains("double u_x = ") && real.contains("boolean u_b = ") && real.contains("long u_i = "), real);
		// Côté non exact d'une comparaison : une variable nue reste typée
		var count = javaOf("var a = [1, 2, 3] var s = 0 for (var i = 0; i < a.count(); i++) { s += i } return s");
		assertTrue(count.contains("long u_i = ") && count.contains("long u_s = "), count);
		// Indice d'un tableau `var a = [...]` (qui reste dynamique)
		var index = javaOf("var a = [5, 6, 7] var s = 0 for (var i = 0; i < 3; i++) { s += a[i] } return s");
		assertTrue(index.contains("long u_i = ") && index.contains("Object u_s = "), index);
	}

	@Test
	public void testVarInference_dynamic() throws Exception {
		// Change de genre, reçoit null, un élément de tableau, un appel, une chaîne : reste dynamique
		for (var code : new String[] {
			"var x = 0 x += 0.5 return x",
			"var x = 0 x = null return x",
			"var a = [1] var x = 0 x = a[0] return x",
			"var x = 0 x = Math.abs(-2) return x",
			"var x = 0 return 'v' + x",
			"var x = 0 x /= 2 return x",
			"var x = 2 x **= 2 return x",
			"var x = 1 var y = @x return y",
			"var x = 1 return [x]",
			"var x = 1 return x.toString()",
			"var x = 1 string s = x return s",
			"var x = 1 if (x == null) { return 0 } return x",
			"var x = 1 var f = function() { x = 'a' } f() return x",
			"var x = 0 for (x in [1.5, 'a']) {} return x",
			"var z = 0 z = 2.5 var x = z++ return x",
		}) {
			var java = javaOf(code);
			assertTrue(java.contains("Object u_x = ") || java.contains("Wrapper<Object> u_x") || java.contains("var u_x = "), code + "\n" + java);
		}
		// Le type de retour d'une fonction ne bouge pas : `return x * 2` compte `any`, comme sans inférence
		var ret = javaOf("function f() { var x = 3 return x * 2 } return f()");
		assertTrue(ret.contains("private Object f_f("), ret);
		// `\\` sur une opérande `any` vaut `integer | big_integer` en v5 : le retour reste celui-là
		var div = javaOf("function f() { var x = 7 return x \\ 2 } return f()");
		assertTrue(div.contains("private Object f_f("), div);
	}

	@Test
	public void testVarInference_versions() throws Exception {
		// Non strict dès la v1 (sans Box quand elle est privée), jamais en strict
		var code = "var n = 27 var steps = 0 while (n != 1) { if (n % 2 == 0) { n = n \\ 2 } else { n = 3 * n + 1 } steps++ } return steps";
		for (int version = 2; version <= 4; version++) {
			var java = javaOf(code, version);
			assertTrue(java.contains("long u_n = ") && java.contains("long u_steps = "), java);
		}
		var v1 = javaOf(code, 1);
		assertTrue(v1.contains("long u_n = ") && v1.contains("long u_steps = "), v1);
		// v1 : `/` et `%` rendent null devant un diviseur nul, exacts seulement devant un diviseur non nul connu
		var zero = javaOf("var y = 3 var z = 0 var q = y / z return q", 1);
		assertTrue(!zero.contains("double u_q") && !zero.contains("long u_z"), zero);
		var rewritten = javaOf("var y = 3 var h = 2 h = 0 var q = y / h return q", 1);
		assertTrue(!rewritten.contains("double u_q"), rewritten);
		var nonZero = javaOf("var y = 3 var h = 600 var q = y / h var r = y % 7 return q + r", 1);
		assertTrue(nonZero.contains("double u_q") && nonZero.contains("long u_r"), nonZero);
		section("Var inference — v1 : mêmes résultats et opérations qu'avec la Box");
		code_v1(code).equals("111");
		code_v1("var x = 7 var y = 0 return x / y").equals("null");
		code_v1("var x = 7 var h = 2 h = 0 var q = x / h return q").equals("null");
		code_v1("var x = 7 var y = 2 var q = x / y var r = x % y return [q, r]").equals("[3,5, 1]");
		code_v1("var x = 7 var y = 0 return x % y").equals("null");
		code_v1("var x = 7.5 x /= 0 return x").equals("null");
		code_v1("function h(a, b) { return a } function t() { var x = 1; return h(x, x++) } return t()").equals("2");
		code_v1("function incrRef(@x) { x++; return x } function n() { var k = 5; k += 2; return k } return incrRef(n())").equals("8");
		code_v1("var s = 0 for (var i = 0; i < 10; i++) { s += i * 2 } return s").equals("90");
		// Indice entier sans Box (AI.getLong, AI.putLong) : mêmes cases que la prod
		code_v1("var t = [] for (var i = 0; i < 300; i++) { t[i] = i * 2 } var s = 0 for (var i = 0; i < 300; i++) { s += t[i] } return [s, count(t)]").equals("[89700, 300]");
		code_v1("var t = [5: 1, \"a\": 2] for (var i = -3; i < 8; i++) { t[i] = i } return t").equals("[5 : 5, \"a\" : 2, -3 : -3, -2 : -2, -1 : -1, 0 : 0, 1 : 1, 2 : 2, 3 : 3, 4 : 4, 6 : 6, 7 : 7]");
		code_v1("var t = [\"1\": 5] var i = 1 return [t[i], t[\"1\"]]").equals("[null, 5]");
		code_v1("var t = [] var i = 3 t[i] = [1] t[i][0] = 9 var u = t[i] u[0] = 5 return [t, u]").equals("[[3 : [9]], [5]]");
		section("Var inference — v2 à v4 : mêmes résultats et opérations");
		code_v2_4(code).equals("111");
		code_v2_4("var x = 9223372036854775807 x++ return x").equals("-9223372036854775808");
		code_v2_4("var x = 7 var y = 0 return x % y").error(Error.UNKNOWN_ERROR);
		code_v2_4("var a = [5, 6, 7] var s = 0 for (var i = 0; i < count(a); i++) { s += a[i] } return s").equals("18");
		code_v2_4("var x = 5 var f = function() { x++ } f() f() return x + 0").equals("7");
		code_v2_4("var b = true var n = 0 for (var i = 0; i < 5; i++) { b = !b if (b) n++ } return [b, n]").equals("[false, 2]");
		code_v2_4("var x = 7 var y = 2 return [x / y, x \\ y, x % y, -x]").equals("[3.5, 3, 1, -7]");
		code_v2_4("var x = 0.5 var y = 2 y += x return y").equals("2.5");
	}

	@Test
	public void testVarInference_parametersAndIndices_v2_4() throws Exception {
		// v2-v4 : un paramètre que tous les appels remplissent d'un entier exact est typé, comme en v1 ; un indice entier
		// primitif part sans être emballé (AI.getLong, AI.putv4Long)
		for (int version = 2; version <= 4; version++) {
			var sieve = javaOf("function f(n) { var t = [] for (var k = 0; k <= n; k++) { push(t, true) } for (var i = 2; i * i <= n; i++) { if (t[i]) { for (var j = i * i; j <= n; j += i) { t[j] = false } } } return t } return f(100)", version);
			assertTrue(sieve.contains("f_f(long p_n)") && sieve.contains("long u_j = ") && sieve.contains("getLong(") && sieve.contains("putv4Long("), sieve);
			// Fonction lue comme valeur, arguments de genres différents : paramètre dynamique
			var value = javaOf("function g(a) { return a + 1 } var h = g return [g(1), h(2)]", version);
			assertTrue(value.contains("f_g(Object p_a)"), value);
			var mixed = javaOf("function g(a) { return a + 1 } return [g(1), g(1.5)]", version);
			assertTrue(mixed.contains("f_g(Object p_a)"), mixed);
		}
		// Strict v4, v5 non strict : ni paramètre typé ni indice non emballé
		var code = "function f(n) { var t = [0, 1] var i = 1 t[i] = n return t[i] + n } return f(1)";
		var file = new leekscript.compiler.AIFile("<inference>", code, 0, 4, -1, true);
		file.setRootClass("AI");
		file.setJavaClass("AI_inference");
		var strict = new leekscript.compiler.IACompiler().compile(file, new leekscript.compiler.Options(4, true, false, true, null, true), true).getJavaCode();
		assertTrue(!strict.contains("Long(") && !strict.contains("long p_n"), strict);
		var v5 = javaOf(code, 5);
		assertTrue(!v5.contains("Long(") && v5.contains("f_f(Object p_n)"), v5);
		section("Paramètres typés et indices non emballés v2-v4 : mêmes résultats, opérations et erreurs");
		code_v2_3("var t = [1, 2, 3] var i = 4294967297 t[i] = 9 return [t, t[i], t[i - 4294967296]]").equals("[[0 : 1, 1 : 2, 2 : 3, 4294967297 : 9], 9, 2]");
		code_v4("var t = [1, 2, 3] var i = 4294967297 t[i] = 9 return [t, t[i], t[i - 4294967296]]").equals("[[1, 9, 3], null, 9]");
		code_v2_3("var t = [1, 2, 3] var r = [] for (var i = -4; i < 5; i++) { push(r, t[i]) t[i] = i * 10 } return [r, t]").equals("[[null, null, null, null, 1, 2, 3, null, null], [0 : 0, 1 : 10, 2 : 20, -4 : -40, -3 : -30, -2 : -20, -1 : -10, 3 : 30, 4 : 40]]");
		code_v4("var t = [1, 2, 3] var r = [] for (var i = -4; i < 5; i++) { push(r, t[i]) t[i] = i * 10 } return [r, t]").equals("[[null, 1, 2, 3, -30, -20, -10, null, null], [0, 10, 20]]");
		code_v2_4("function f(n, p) { var t = [] for (var k = 0; k <= n; k++) { push(t, k * p) } var s = 0 for (var i = 0; i * i <= n; i++) { s += t[i] } return [s, t[n], t[n + 1]] } return [f(10, 2), f(0, 3)]").equals("[[12, 20, null], [0, 0, null]]");
		code_v2_4("function q(lo, hi) { if (lo >= hi) return lo return q(lo + 1, hi) + (lo + hi) \\ 2 } return [q(0, 10), q(5, 5)]").equals("[80, 5]");
		code_v2_4("var m = [1: 'a', 5: 'b'] var s = 'xyz' var r = [] for (var i = 0; i < 6; i++) { push(r, m[i]) push(r, s[i % 3]) } m[7] = 'c' return [r, m]").equals("[[null, \"x\", \"a\", \"y\", null, \"z\", null, \"x\", null, \"y\", \"b\", \"z\"], [1 : \"a\", 5 : \"b\", 7 : \"c\"]]");
		code_v2_4("function f(x) { x = x * 2 x++ return x } return [f(3), f(-1), f(9223372036854775807)]").equals("[7, -1, -1]");
	}

	@Test
	public void testConstantGlobals_v2_4() throws Exception {
		// v2-v4 : une globale littérale jamais réécrite se lit comme sa valeur, sauf si un champ statique exécute du code
		// avant le code principal (il lirait la globale encore à null)
		for (int version = 2; version <= 4; version++) {
			// La condition de la boucle lit la constante (`u_i < (50l * 2l)`), ou le champ de la globale si un champ statique
			// exécute du code avant le code principal
			var loop = javaOf("global W = 50 global H = 2 var s = 0 var a = [W] for (var i = 0; i < W * H; i++) { s += i } return [s, a]", version);
			assertTrue(loop.contains("u_i < (50l * 2l)"), loop);
			var arrays = javaOf("global W = 50 class C { static D = [1, -1, [2]] static f = x -> x + W } var s = 0 for (var i = 0; i < W * 2; i++) { s += i } return [C.D, s]", version);
			assertTrue(arrays.contains("u_i < (50l * 2l)"), arrays);
			var guarded = javaOf("global W = 50 function f(x) { return x + W } class C { static s = f(1) } var s = 0 for (var i = 0; i < W * 2; i++) { s += i } return [C.s, s]", version);
			assertTrue(!guarded.contains("50l * 2l") && guarded.contains("g_W"), guarded);
		}
		section("Globales constantes v2-v4 : mêmes résultats et opérations");
		code_v2_4("global W = 50 function f(x) { return x + W } class C { static s = f(1) } return [C.s, f(1)]").equals("[1, 51]");
		code_v2_4("global W = 5 var g = () -> { W = 7 } g() return W * 2").equals("14");
		code_v2_4("global W = 5 class C { m() { return W * 2 } static sm() { return W + 1 } } return [new C().m(), C.sm()]").equals("[10, 6]");
		code_v2_4("global W = 50 global H = 2 var s = 0 for (var i = 0; i < W * H; i++) { s += i } return s").equals("4950");
		code_v2_4("global W = 3 class C { static s = 4 f = W } var a = arrayMap([1, 2], x -> x * W) return [a, new C().f, C.s]").equals("[[3, 6], 3, 4]");
		code_v2_4("function f() { return W * 2 } var a = f() global W = 5 return [a, f()]").equals("[0, 10]");
		// Écrite depuis une méthode, un constructeur, une méthode statique, un champ d'instance ; passée à un paramètre `@`
		code_v2_4("global W = 5 class C { m() { W = 7 } } new C().m() return W * 2").equals("14");
		code_v2_4("global W = 5 class C { constructor() { W++ } } new C() return W * 2").equals("12");
		code_v2_4("global W = 5 class C { static sm() { W += 2 } } C.sm() return W * 2").equals("14");
		code_v2_4("global W = 5 class C { f = W++ } new C() return W * 2").equals("12");
		code_v2_4("global W = 5 function s(@x) { x = 1 } s(W) var a = [W] return [W * 2, a]").equals("[10, [5]]");
	}

	@Test
	public void testVarInference_session() throws Exception {
		// Console : une variable de session reçoit ses écritures dans les extraits suivants, pas d'inférence
		for (int version = 4; version <= 5; version++) {
			var session = new leekscript.runner.Session(version, false);
			String result = null;
			for (var step : new String[] { "var v = 1", "v = 'str'", "v" }) {
				var ai = leekscript.compiler.LeekScript.compileSnippet(step, "AI", new leekscript.compiler.Options(session));
				ai.init();
				ai.staticInit();
				result = ai.export(ai.runIA(session));
			}
			org.junit.jupiter.api.Assertions.assertEquals("\"str\"", result);
		}
	}

	private static String diagnosticsOf(String code, int version) throws Exception {
		var out = new StringBuilder();
		for (var e : compileNonStrict(code, version).getKey().getErrors()) out.append(e.toJSON()).append('\n');
		return out.toString();
	}

	@Test
	public void testVarInference_diagnostics() throws Exception {
		// Les messages gardent le type d'avant l'inférence : `any` pour la variable inférée, `string` pour
		// `'s' + d` (d dynamique), comme sans inférence
		for (int version = 4; version <= 5; version++) {
			var d = diagnosticsOf("var x = 3 var d = 0 d = 'a' var b = x < 'z' return true | ('s' + d)", version);
			assertTrue(d.contains("[\"<\",\"any\",\"string\"]") && d.contains("[\"|\",\"boolean\",\"string\"]"), d);
		}
	}

	@Test
	public void testVarInference_semantics() throws Exception {
		section("Var inference — mêmes résultats et opérations (non strict v5)");
		code_v5("var n = 27 var steps = 0 while (n != 1) { if (n % 2 == 0) { n = n \\ 2 } else { n = 3 * n + 1 } steps++ } return steps").equals("111");
		code_v5("var x = 9223372036854775807 x++ return x").equals("-9223372036854775808");
		code_v5("var x = 7 var y = 0 return x % y").error(Error.DIVISION_BY_ZERO);
		code_v5("var x = 7 var y = 0 x \\= y return x").error(Error.DIVISION_BY_ZERO);
		code_v5("var x = 1.0 x /= 0 return x").equals("∞");
		code_v5("var b = true var n = 0 for (var i = 0; i < 5; i++) { b = !b if (b) n++ } return [b, n]").equals("[false, 2]");
		code_v5("var x = 5 var f = () -> x + 1 return f()").equals("6");
		code_v5("var x = 5 var f = function() { x++ } f() f() return x + 0").equals("7");
		code_v5("var x = -7 return x \\ 2").equals("-3");
		code_v5("var x = 3 return x < 'a'").equals("false");
		code_v5("var x = 3 return x < 'a'").warning(Error.UNKNOWN_OPERATOR);
		code_v5("var x = 0 for (x in [1.5, 'a']) {} return x").equals("\"a\"");
		code_v5("var z = 0 z = 2.5 var x = z++ return x").equals("2.5");
		code_v5("var a = [5, 6, 7] var s = 0 for (var i = 0; i < 3; i++) { s += a[i] } return s").equals("18");
		code_v5("function f(a) { var s = 0 for (var k = 0; k < 4; k++) { s += a * k } return s } return [f(2), f(1.5)]").equals("[12, 9.0]");
	}

	@Test
	public void testParameterMonomorphization_safety() throws Exception {
		section("Parameter monomorphization — sûreté (#43 T3)");

		// Récursion : l'appel récursif (n int) dispatche vers la MÊME variante (cache avant
		// analyse → pas de boucle). Runtime correct.
		code_v5("function fact(n) { if (n <= 1) { return 1 } return n * fact(n - 1) } return fact(5)").equals("120");
		// Récursion à profils mêlés : résultat inchangé (le Java : testParameterMonomorphization_recursion)
		code_v5(QS + "qs(0, 5) return A").equals("[1, 2, 3, 5, 8, 9]");
		code_v5("function f(a, b) { if (a <= 0) { return b } var c = a return f(c - 1, b + 1) } return f(3, 0)").equals("3");

		// Abandon de variante : spécialiser x en int rendrait `x[0]` invalide → la variante est
		// abandonnée SANS erreur visible, l'appelant garde la générique (accès dynamique → null).
		code_v5("function f(x) { return x[0] } return f(5)").equals("null");

		// Paramètre annoté : inchangé (pas de variante, déjà typé).
		code_v5("function f(integer x) { return x * 2 } return f(9)").equals("18");

		// Fonction utilisée comme VALEUR (échappe) : l'appel dynamique via la variable utilise la
		// générique ; un appel direct concret peut quand même se spécialiser. Runtime correct.
		code_v5("function f(x) { return x * 2 } var g = f return g(5) + f(10)").equals("30");

		// Appel avec un argument any (non concret) → pas de variante, générique. Correct.
		code_v5("function dbl(x) { return x * 2 } var a = [1] return dbl(a[0])").equals("2");

		// Fermeture DANS un corps monomorphisé : la variante re-parse une closure fraîche qui
		// capture le paramètre typé. Runtime correct (pas de collision d'identité de closure).
		code_v5("function apply(x) { var f = u -> u + x return f(10) } return apply(5)").equals("15");

		// Chaîne de monomorphisation : twice(5) → twice$i dont le corps appelle inc(int) →
		// inc$i (typé), imbriqué. Propagation à travers les variantes.
		code_v5("function inc(x) { return x + 1 } function twice(x) { return inc(inc(x)) } return twice(5)").equals("7");

		// Mutuelle récursion typée : ping(int)/pong(int) créent ping$i/pong$i. Pas de boucle de
		// création (cache avant analyse). Runtime correct.
		code_v5("function ping(n) { if (n <= 0) { return 0 } return pong(n - 1) } function pong(n) { return ping(n - 1) } return ping(6)").equals("0");

		// Variante créée depuis une MÉTHODE (currentClass posée) : la fonction libre s'analyse
		// hors contexte de classe (currentClass annulé). Runtime correct.
		code_v5("function dbl(x) { return x * 2 } class A { m() { return dbl(5) } } return new A().m()").equals("10");

		// Paramètres par DÉFAUT : seul l'appel TOUTES-args monomorphise (variante sans défaut,
		// tous params requis). Un appel partiel garde la générique (qui conserve ses défauts).
		code_v5("function f(x, y = 5) { return x + y } return f(3, 7)").equals("10"); // full-arg → variante
		code_v5("function f(x, y = 5) { return x + y } return f(3)").equals("8");      // partiel → générique (défaut)
		// Propagation sur l'appel full-arg : x+y (int,int) → int → pas de warn en strict.
		code_strict_v5_("function f(x, y = 5) { return x + y } integer m = f(3, 7) return m").noWarning();
		// Les deux formes d'appel coexistent dans le même programme.
		code_v5("function f(x, y = 5) { return x + y } return f(3, 7) + f(3)").equals("18");
	}

	@Test
	public void testConstantGlobalsV1() throws Exception {
		// v1 : une globale initialisée par un littéral, jamais réécrite et dont la Box ne sort pas, se lit comme sa
		// valeur ; chaque cas où elle peut changer (ou être lue avant) doit rendre ce que rend la lecture de sa Box
		// Box confiée à un paramètre @ : réécrite
		code_v1("global K = 200 function setter(@x) { x = 99 } setter(K) var s = 0 for (var i = 0; i < 1; i++) { s = K % 3 } return s").equals("0");
		// réécrite dans une fonction
		code_v1("global W = 5 function f() { W = 7 } f() var s = W * 2 return s").equals("14");
		// appel dynamique
		code_v1("global W = 5 function s(@x) { x = 1 } var g = s g(W) var r = W + 1 return r").equals("2");
		// lue avant son initialisation
		code_v1("function f() { return W * 2 } var a = f() global W = 5 return [a, f()]").equals("[0, 10]");
		// branche de ternaire passée à un paramètre @
		code_v1("global W = 5 function s(@x) { x = 1 } s(true ? W : 0) var r = W + 1 return r").equals("6");
		// tableau littéral
		code_v1("global W = 5 var t = [W] t[0] = 9 return W + 0").equals("5");
		// itérateur d'un foreach
		code_v1("global W = 5 for (W in [1, 2]) {} return W * 1").equals("2");
		// fonction système redéfinie
		code_v1("global W = 5 function setter(@x) { x = 1000 return 0 } count = setter count(W) return W * 2").equals("2000");
		// constantes
		code_v1("global W = 50 global H = 50 var s = 0 for (var i = 0; i < W * H; i++) { s += 1 } return s").equals("2500");
		// après un tableau vide
		code_v1("global g = [] global W = 3 var s = 0 for (var i = 0; i < W; i++) { push(g, i) } return [g, W * 2]").equals("[[0, 1, 2], 6]");
		// négatives
		code_v1("global A = -1 global B = -0.5 var s = 0 var r = 0.0 for (var i = 0; i < 2; i++) { s = i - -A r = -B * i } return [s, r]").equals("[0, 0,5]");
		// rendue par une fonction
		code_v1("global W = 5 function f() { return W } var r = f() + 1 return r").equals("6");
		// référence @
		code_v1("global W = 5 function f() { var y = @W y = 8 } f() return W + 1").equals("6");
		// booléen
		code_v1("global B = true var n = 0 for (var i = 0; i < 3; i++) { if (B && i > 0) n++ } return n").equals("2");
	}
}
