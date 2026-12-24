package test;


import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;

import leekscript.common.Error;
import leekscript.compiler.AIFile;
import leekscript.compiler.Options;

@ExtendWith(SummaryExtension.class)
public class TestClass extends TestCommon {


		@Test
	public void staticFieldVisibilityV5() throws Exception {
		// jusqu'à la v4, écrire un statique privé de l'extérieur passe (avertissement
		// hors strict). En v5 : erreur à l'analyse, et refus journalisé à l'exécution (valeur inchangée).
		code_v4("class A { private static d = 1 static get() { return d } } A.d = 8 return A.get()").equals("8");
		code_v5_("class A { private static d = 1 static get() { return d } } A.d = 8 return A.get()").error(Error.PRIVATE_STATIC_FIELD);
		code_v5_("class A { private static d = 1 } return A.d").error(Error.PRIVATE_STATIC_FIELD);
		code_v4("class A { private static d = 1 static get() { return d } } var c = A c.d = 8 return A.get()").equals("8");
		code_v5_("class A { private static d = 1 static get() { return d } } var c = A c.d = 8 return A.get()").equals("1");
		code_v5_("class A { private static d = 1 static get() { return d } } var c = A c.d = 8 return A.get()").logsError(Error.PRIVATE_STATIC_FIELD);
		code_v5_("class A { private static d = 1 static get() { return d } } var c = A c.d += 8 return A.get()").equals("1");
		code_v5_("class A { private static d = 1 static get() { return d } } var c = A c.d++ return A.get()").equals("1");
		code_v5_("class A { private static d = 1 static get() { return d } } var c = A c['d'] = 8 return A.get()").equals("1");
		code_v5_("class A { private static d = 1 static get() { return d } } var c = A c['d'] += 8 return A.get()").equals("1");
		// Depuis la classe, ou un protégé depuis une fille, ou un public : l'écriture passe
		code_v5_("class A { private static d = 1 static get() { return d } static set(x) { var c = A c.d = x } } A.set(4) return A.get()").equals("4");
		code_v5_("class A { protected static d = 1 static get() { return d } } class B extends A { static f() { var c = A c.d = 5 } } B.f() return A.get()").equals("5");
		code_v5_("class A { public static d = 1 } var c = A c.d = 8 return A.d").equals("8");
		// Refusée, l'écriture ne modifie pas non plus le conteneur en place (+= en v5)
		code_v5_("class A { private static x = [1] static get() { return A.x } } var c = A c.x += [2] return A.get()").equals("[1]");
		code_v5_("class A { private static x = [1] static get() { return A.x } } var c = A c['x'] += [2] return A.get()").equals("[1]");
	}

	@Test
	public void membersBeforeOuterNamesV5() throws Exception {
		// Forum 11243 / 11170 : jusqu'à la v4, dans une méthode, une globale ou une fonction du programme
		// passe devant un membre de la classe, mais une fonction de Leek Wars passe derrière. En v5, la
		// portée la plus proche gagne toujours : locales et paramètres, puis membres, puis l'extérieur.
		code_v2_4("global toto = 'ext' class A { static toto = 'int' static f() { return toto } } return A.f()").equals("\"ext\"");
		code_v5_("global toto = 'ext' class A { static toto = 'int' static f() { return toto } } return A.f()").equals("\"int\"");
		code_v2_4("global tutu = 'ext' class A { tutu = 'int' f() { return tutu } } return new A().f()").equals("\"ext\"");
		code_v5_("global tutu = 'ext' class A { tutu = 'int' f() { return tutu } } return new A().f()").equals("\"int\"");
		code_v2_4("function titi() { return 'ext' } class A { static titi() { return 'int' } static f() { return titi() } } return A.f()").equals("\"ext\"");
		code_v5_("function titi() { return 'ext' } class A { static titi() { return 'int' } static f() { return titi() } } return A.f()").equals("\"int\"");
		code_v2_4("function tata() { return 'ext' } class A { tata() { return 'int' } f() { return tata() } } return new A().f()").equals("\"ext\"");
		code_v5_("function tata() { return 'ext' } class A { tata() { return 'int' } f() { return tata() } } return new A().f()").equals("\"int\"");
		code_v2_4("global toto = 'ext' class A { toto = 'int' f() { var g = function() { return toto } return g() } } return new A().f()").equals("\"ext\"");
		code_v5_("global toto = 'ext' class A { toto = 'int' f() { var g = function() { return toto } return g() } } return new A().f()").equals("\"int\"");
		code_v2_4("global toto = 'ext' class A { toto = 'int' f() { toto = 'w' return this.toto } } var r = new A().f() return [r, toto]").equals("[\"int\", \"w\"]");
		code_v5_("global toto = 'ext' class A { toto = 'int' f() { toto = 'w' return this.toto } } var r = new A().f() return [r, toto]").equals("[\"w\", \"ext\"]");
		code_v2_4("function f() { return 'ext' } class A { f() { return 'pa' } } class B extends A { g() { return f() } } return new B().g()").equals("\"ext\"");
		code_v5_("function f() { return 'ext' } class A { f() { return 'pa' } } class B extends A { g() { return f() } } return new B().g()").equals("\"pa\"");
		// Une fonction de Leek Wars masquée reste joignable par son espace de noms
		code_v5_("class A { abs(x) { return 'int' } f() { return [abs(-2), Math.abs(-2)] } } return new A().f()").equals("[\"int\", 2]");
		// Locales et paramètres passent devant les membres ; sans membre, l'extérieur
		code_v5_("global toto = 'ext' class A { toto = 'int' f(toto) { return toto } } return new A().f('arg')").equals("\"arg\"");
		code_v5_("global toto = 'ext' class A { toto = 'int' f() { var toto = 'loc' return toto } } return new A().f()").equals("\"loc\"");
		code_v5_("global toto = 'ext' class A { f() { return toto } } return new A().f()").equals("\"ext\"");
	}

	@Test
	public void testClass_toBoolean() throws Exception {
		section("Class toBoolean");
		code_v2_("class A {} return !!A").equals("true");
		code_v2_("class A {} if (A) { return 12 } return null").equals("12");
	}

	/** La classe compilée ne s'appelle plus AI_<id> : une erreur de cast nomme quand même les classes du joueur. */
	@Test
	public void castErrorNamesUserClassesWithTheDefaultClassName() throws Exception {
		var file = new AIFile("<cast>", "class A {} class B {} var l = [new A()] B b = l[0] return 1", System.currentTimeMillis(), 4, 7, false);
		file.setRootClass("AI");
		var ai = file.compile(new Options(4, false, false, true, null, true));
		ai.init();
		ai.staticInit();
		var error = ai.throwableToError(assertThrows(Throwable.class, ai::runIA));
		assertEquals(Error.IMPOSSIBLE_CAST, error.type);
		assertArrayEquals(new Object[] { "A", "B" }, error.parameters);
	}

	@Test
	public void testClass_and_variable() throws Exception {
		section("Class and variable");
		code_v2_("class A {} var A = 12;").error(Error.VARIABLE_NAME_UNAVAILABLE);
		code_v2_("var A = 12; class A {}").error(Error.VARIABLE_NAME_UNAVAILABLE);
		code_v2_("class A {} function f(A) { A = 1 return A } return f(2)").equals("1");
		code_v2_("class A {} function f() { var A = 1 return A } return f()").equals("1");
		code_v2_("class A {} A = 12").error(Error.CANT_ASSIGN_VALUE);
	}

	/** Un champ s'écrit sans préfixe en Java : il ne croise pas les temporaires numérotés du compilateur (`for … in`, `return?`, switch, match). */
	@Test
	public void fieldNamedLikeCompilerTemporary() throws Exception {
		code_strict_v4_("class A { i0 = false i1 = false i2 = false m(x) { for (var k : var v in x) { i0 = true i1 = true i2 = true } return [i0, i1, i2] } } return new A().m([1, 2])").equals("[true, true, true]");
		code_v4_("class A { v0 = 1 v1 = 2 v2 = 4 ar0 = 8 ar1 = 16 ar2 = 32 m(x) { var s = 0 for (var e in x) { s += v0 + v1 + v2 + ar0 + ar1 + ar2 } return s } } return new A().m([1, 2])").equals("126");
		code_v4_("class A { r0 = 7 r1 = 7 r2 = 7 m() { return? r0 return 0 } } return new A().m()").equals("7");
		code_v4_("class A { __sw_0 = 7 __sw_1 = 7 __si_0 = 7 __si_1 = 7 m(x) { switch (x) { case 1: return __sw_0 + __sw_1 + __si_0 + __si_1 } return 0 } } return new A().m(1)").equals("28");
		code_v5("class A { __match_0 = 7 __match_1 = 7 m(x) { return match (x) { 1 -> __match_0 + __match_1, _ -> 0 } } } return new A().m(1)").equals("14");
	}

	@Test
	public void testClass_typed_global_defined_after() throws Exception {
		section("Class - typed global with class defined after");
		// Une globale typée d'une classe définie plus loin : doit compiler
		code_v4_("global MyClass var1 = new MyClass(); class MyClass {} return var1 != null").equals("true");
		// Deux globales typées de la même classe définie plus loin : ne doit plus
		// faussement déclencher VARIABLE_NAME_UNAVAILABLE
		code_v4_("global MyClass var1 = new MyClass(); global MyClass var2 = new MyClass(); class MyClass {} return var1 != null && var2 != null").equals("true");
		// Idem en déclarations séparées avec valeurs ensuite
		code_v4_("global MyClass a = new MyClass() global MyClass b = new MyClass() class MyClass { public integer x = 7 } return a.x + b.x").equals("14");
		// Dans un type composé, comme en tête
		code_v2_("global Array<A> a global Set<A> b global A c class A {} global Array<A> d return [a, b, c, d]").equals("[[], <>, null, []]");
		code_v2_("global Map<string, A> a global Map<A, integer> b global Array<Array<A>> c class A {} return [a, b, c]").equals("[[:], [:], []]");
		code_v2_("global Function<A => integer> a global Function<integer, A => A> b global Function< => A> c class A {} return [a, b, c]").equals("[null, null, null]");
		code_v2_("global A? a global A? b global A | null c global integer | A d class A {} return [a, b, c, d]").equals("[null, null, null, null]");
		code_v2_("global Array<A> a = [new A()] class A { x = 7 } return a[0].x").equals("7");
		// Dans la valeur d'une globale
		code_v2_("global a = [] as Array<A> class A {} return a").equals("[]");
		code_v2_("global f = (A a, Array<A> b) => a.x class A { x = 7 } return f(new A(), [])").equals("7");
		code_v5("global Array<Color> a global Color? b global Color? c enum Color { RED, BLUE } return [a, b, c]").equals("[[], null, null]");
		// Un nom inconnu reste une erreur
		code_v2_("global integer | Unknown a class A {} return a").error(Error.TYPE_EXPECTED);
		code_v2_("global a = [] as Unknown class A {} return a").error(Error.TYPE_EXPECTED);
		// `class` suivi d'un nom à la ligne ne définit pas de classe
		code_v2_("global a = 1 global b = 2 class A { m() { var c = this.class b = 3 return c } } return a + b").equals("3");
	}

	@Test
	public void testClass_name() throws Exception {
		section("Class.name");
		code_v2_("class A { public m() { return name }} return new A().m()").error(Error.UNKNOWN_VARIABLE_OR_FUNCTION);
		code_v2_("class A { public m() { return class.name }} return new A().m()").equals("\"A\"");
		code_v2_("class A { public static m() { return name }} return A.m()").error(Error.UNKNOWN_VARIABLE_OR_FUNCTION);
		code_v2_("class A { public static m() { return class.name }} return A.m()").equals("\"A\"");
		// dans une méthode d'instance héritée, `class` doit désigner la classe
		// runtime de l'objet (late static binding), pas la classe où la méthode est définie.
		code_v2_("class A { public m() { return class.name }} class B extends A {} return new B().m()").equals("\"B\"");
		code_v2_("class A { public m() { return class }} class B extends A {} return new B().m() == B").equals("true");
		code_v2_("class A { constructor() {} public m() { return class.name }} class B extends A { constructor() {} } return new B().m()").equals("\"B\"");
	}

	@Test
	public void testStaticMethodReference_higherOrder() throws Exception {
		section("Static method reference passed to higher-order function");
		// arrayMap appelle le callback avec (élément, index, tableau) : comme une fonction
		// classique ou un built-in (cos, atan2), une référence de méthode statique doit
		// ignorer les arguments en trop et retomber sur la surcharge de plus grande arité.
		code_v2_4("class A { public static addOne(n) { return n + 1 } } return arrayMap([1, 2, 3], A.addOne)").equals("[2, 3, 4]");
		// Appel direct avec l'arité exacte inchangé
		code_v2_("class A { public static addOne(n) { return n + 1 } } return A.addOne(5)").equals("6");
		// Méthode 2 params : la référence rapporte sa vraie arité, donc les HOF legacy (v1-3)
		// lui passent (clé, valeur) au lieu d'1 seul argument. v4 passe (élément, index).
		code_v2_3("class A { public static m2(a, b) { return a * 10 + b } } return arrayMap([1, 2, 3], A.m2)").equals("[1, 12, 23]");
		code_v4("class A { public static m2(a, b) { return a * 10 + b } } return arrayMap([1, 2, 3], A.m2)").equals("[10, 21, 32]");
		// Méthode avec plus de params que fournis : les manquants sont paddés à null (comme une
		// fonction classique), m4 renvoie son 1er argument donc on retrouve clé (v1-3) / élément (v4).
		code_v2_3("class A { public static m4(a, b, c, d) { return a } } return arrayMap([1, 2, 3], A.m4)").equals("[0, 1, 2]");
		code_v4("class A { public static m4(a, b, c, d) { return a } } return arrayMap([1, 2, 3], A.m4)").equals("[1, 2, 3]");
	}

	@Test
	public void testMethod_call_with_nullable_argument() throws Exception {
		section("Method call with nullable argument");
		// Calling a method without this. prefix with a nullable parameter
		code_v2_4("class A { private Array<integer> list = [] private add(integer | null v) { if (v != null) { push(list, v) } } public run() { add(null) add(3) return list } } return new A().run()").equals("[3]");
		// Same with this. prefix
		code_v2_4("class A { private Array<integer> list = [] private add(integer | null v) { if (v != null) { push(list, v) } } public run() { this.add(null) this.add(3) return list } } return new A().run()").equals("[3]");
		// Nullable field passed to method without this.
		code_v2_("class A { private integer? val = null private get(integer? v) { return v } public run() { return get(val) } } return new A().run()").equals("null");
		code_v2_("class A { private integer? val = null private get(integer? v) { return v } public run() { val = 42 return get(val) } } return new A().run()").equals("42");
		// Class type nullable parameter
		code_v2_("class B { public integer x = 0 } class A { private check(B | null b) { return b != null ? b.x : -1 } public run() { return check(null) + ',' + check(new B()) } } return new A().run()").equals("\"-1,0\"");
	}

	@Test
	public void reflectiveCallJvmErrors() throws Exception {
		section("Erreur de la JVM dans une méthode appelée par son nom");
		// Le dépassement de pile remonte comme d'un appel direct, au lieu d'être avalé à une profondeur qui dépend du JIT
		code_v4_("class A { m() { return this['m']() } } return new A()['m']()").error(Error.UNKNOWN_ERROR);
		code_v4_("class A { m() { return this.m() } } any a = new A() return a.m()").error(Error.UNKNOWN_ERROR);
		code_v4_("class A { m() { return this.m() } string() { return this.m() } } return string(new A())").error(Error.UNKNOWN_ERROR);
	}

	@Test
	public void bracketAccessVisibilityV5() throws Exception {
		section("@Private / @Protected par crochets");
		// v5 : les crochets appliquent les mêmes droits que le point
		code_v5_("class A { private static d = 1 } return A['d']").equals("null");
		code_v5_("class A { private static d = 1 } return A['d']").logsError(Error.PRIVATE_STATIC_FIELD);
		code_v5_("class A { protected static d = 1 } return A['d']").logsError(Error.PROTECTED_STATIC_FIELD);
		code_v5_("class A { private static d = 1 static g() { return d } } var c = A return c['d']").logsError(Error.PRIVATE_STATIC_FIELD);
		code_v5_("class A { public static d = 1 } return A['d']").equals("1");
		code_v5_("class A { private static d = 7 static get() { return A['d'] } } return A.get()").equals("7");
		code_v5_("class A { protected static d = 7 } class B extends A { static get() { var c = A return c['d'] } } return B.get()").equals("7");

		code_v5_("class A { private m() { return 'pm' } } var a = new A() return a['m']()").equals("null");
		code_v5_("class A { private m() { return 'pm' } } var a = new A() return a['m']()").logsError(Error.PRIVATE_METHOD);
		code_v5_("class A { protected m() { return 'pm' } } var a = new A() return a['m']()").logsError(Error.PROTECTED_METHOD);
		code_v5_("class A { public m() { return 'pm' } } var a = new A() return a['m']()").equals("\"pm\"");
		code_v5_("class A { private m() { return 42 } public call() { return this['m']() } } return new A().call()").equals("42");
		code_v5_("class A { protected m() { return 42 } } class B extends A { public call() { return this['m']() } } return new B().call()").equals("42");

		// Méthode lue comme valeur (crochets, ou point sur un receveur `any`)
		code_v5_("class A { private m() { return 'pm' } } var a = new A() return a['m']").logsError(Error.PRIVATE_METHOD);
		code_v5_("class A { private m() { return 'pm' } } any a = new A() var f = a.m return f").logsError(Error.PRIVATE_METHOD);
		code_v5_("class A { protected m() { return 'pm' } } var a = new A() return a['m']").logsError(Error.PROTECTED_METHOD);
		code_v5_("class A { public m() { return 'pm' } } var a = new A() var f = a['m'] return f()").equals("\"pm\"");
		code_v5_("class A { private m() { return 42 } public get() { var f = this['m'] return f() } } return new A().get()").equals("42");
		// Une surcharge publique suffit à la lire, chaque appel vérifie la surcharge choisie
		code_v5_("class A { private m(x) { return x } public m() { return 1 } } var a = new A() var f = a['m'] return f()").equals("1");
		code_v5_("class A { private m(x) { return x } public m() { return 1 } } var a = new A() var f = a['m'] return f(5)").equals("null");
		code_v5_("class A { private m(x) { return x } public m() { return 1 } } var a = new A() var f = a['m'] return f(5)").logsError(Error.PRIVATE_METHOD);
		code_v5_("class A { private m(x) { return x } public m() { return 1 } public get() { return this['m'] } } var f = new A().get() return f(5)").equals("5");
		// Méthode non liée lue par la classe
		code_v5_("class A { private m() { return 'pm' } } var f = A['m'] return f").logsError(Error.PRIVATE_METHOD);
		code_v5_("class A { public m() { return 'pm' } } var f = A['m'] return f(new A())").equals("\"pm\"");
		// Droits jugés sur la classe qui déclare la méthode, le receveur pouvant être une sous-classe
		code_v5_("class A { private m() { return 1 } run() { return this['m']() } } class B extends A {} return new B().run()").equals("1");
		code_v5_("class A { protected m() { return 1 } run() { return this['m']() } } class B extends A {} return new B().run()").equals("1");
		code_v5_("class A { protected m() { return 1 } } class B extends A { run() { return this['m']() } } class C extends B {} return new C().run()").equals("1");

		// Jusqu'à la v4 les crochets passent (des IA en dépendent)
		code_v2_4("class A { private m() { return 'pm' } } var a = new A() return a['m']()").equals("\"pm\"");
		code_v2_4("class A { private static s = 7 } return A['s']").equals("7");
		code_v2_4("class A { private m() { return 'pm' } } var a = new A() var f = a['m'] return f()").equals("\"pm\"");
		code_v2_4("class A { private m(x) { return x } public m() { return 1 } } var a = new A() var f = a['m'] return f(5)").equals("5");
		code_v4_("class A { private m() { return 'pm' } } var f = A['m'] return f(new A())").maxVersion(4).equals("\"pm\"");
	}

	@Test
	public void memberListsVisibilityV5() throws Exception {
		section("Listes de membres et formes non liées : droits en v5");
		// keys() : les champs lisibles de l'extérieur, comme `"x" in o`
		code_v5_("class A { private x = 1 protected z = 3 public y = 2 } return new A().keys()").equals("[\"y\"]");
		code_v4_("class A { private x = 1 public y = 2 } return new A().keys()").maxVersion(4).equals("[\"x\", \"y\"]");
		// A.fields, A.staticFields, A.methods, A.staticMethods : publics hors de la classe, tous dedans
		code_v5_("class A { private x public y } return A.fields").equals("[\"y\"]");
		code_v5_("class A { private x public y } var c = A return c['fields']").equals("[\"y\"]");
		code_v5_("class A { private x public y static f() { return A.fields } } return A.f()").equals("[\"x\", \"y\"]");
		code_v5_("class A { private static x = 1 public static y = 2 } return A.staticFields").equals("[\"y\"]");
		code_v5_("class A { private m() {} public n() {} } return A.methods").equals("[\"n\"]");
		code_v5_("class A { private m() {} public m(x) {} } return A.methods").equals("[\"m\", \"m\"]");
		code_v5_("class A { private a() {} public a_b() {} } return A.methods").equals("[\"a_b\"]");
		code_v5_("class A { private static m() {} public static n() {} } return A.staticMethods").equals("[\"n\"]");
		code_v4_("class A { private x public y } return A.fields").maxVersion(4).equals("[\"x\", \"y\"]");
		// Depuis une descendante : publics et protégés
		code_v5_("class A { private x protected z public y } class B extends A { static f() { return A.fields } } return B.f()").equals("[\"z\", \"y\"]");
		code_v5_("class A { private a() {} protected b() {} public c() {} } class B extends A { static f() { return A.methods } } return [A.methods, B.f()]").equals("[[\"c\"], [\"b\", \"c\"]]");
		// keys() ne connaît pas l'appelant : champs publics, même depuis la classe
		code_v5_("class A { private x = 1 public y = 2 f() { return this.keys() } } return new A().f()").equals("[\"y\"]");

		// Forme non liée lue par la classe : chaque appel vérifie la surcharge choisie
		code_v5_("class A { private m(x) { return x } public m() { return 1 } } var f = A['m'] return [f(new A()), f(new A(), 5)]").equals("[1, null]");
		code_v5_("class A { private m(x) { return x } public m() { return 1 } } var f = A['m'] return f(new A(), 5)").logsError(Error.PRIVATE_METHOD);
		code_v5_("class A { private m(x) { return x } static get() { return A['m'] } } var f = A.get() return f(new A(), 5)").equals("5");
		code_v5_("class A { private static s() { return 1 } } var f = A['s'] return f()").logsError(Error.PRIVATE_STATIC_METHOD);
		code_v5_("class A { public static s() { return 1 } } var f = A['s'] return f()").equals("1");
		code_v5_("class A { public static s() { return 1 } } return A['s'] == A['s']").equals("true");
		code_v4_("class A { private static s() { return 1 } } var f = A['s'] return f()").maxVersion(4).equals("1");
		code_v4_("class A { private m(x) { return x } public m() { return 1 } } var f = A['m'] return f(new A(), 5)").maxVersion(4).equals("5");

		// Point sur un receveur `any` : droits jugés sur la classe qui déclare la méthode
		code_v5_("class A { private m() { return 1 } run() { any t = this return t.m() } } class B extends A {} return new B().run()").equals("1");
		code_v5_("class A { private m() { return 1 } } any a = new A() return a.m()").logsError(Error.PRIVATE_METHOD);
		// Une sous-classe n'appelle pas la méthode privée de son parent, protégée oui
		code_v5_("class A { private m() { return 1 } } class B extends A { run() { any t = this return t.m() } } return new B().run()").logsError(Error.PRIVATE_METHOD);
		code_v5_("class A { protected m() { return 1 } } class B extends A {} class C extends A { run() { any t = new B() return t.m() } } return new C().run()").equals("1");
		code_v5_("class A { protected m() { return 1 } } any a = new A() return a.m()").logsError(Error.PROTECTED_METHOD);
		code_v4_("class A { private m() { return 1 } run() { any t = this return t.m() } } class B extends A {} return new B().run()").maxVersion(4).equals("null");
	}

	@Test
	public void testMethod_call_via_array_access_typed_param() throws Exception {
		section("Array-access method call with typed parameter");
		// Untyped parameter — works (méthode privée : jusqu'à la v4 les crochets ne vérifient pas les droits)
		code_v2_4("class Test { private integer test_fct(a) { return 5 + a } } Test t = new Test(); return t['test_fct'](15)").equals("20");
		code_v2_("class Test { public integer test_fct(a) { return 5 + a } } Test t = new Test(); return t['test_fct'](15)").equals("20");
		// Typed parameter — should also work
		code_v2_4("class Test { private integer test_fct(integer a) { return 5 + a } } Test t = new Test(); return t['test_fct'](15)").equals("20");
		code_v2_("class Test { public integer test_fct(integer a) { return 5 + a } } Test t = new Test(); return t['test_fct'](15)").equals("20");
		// Multiple typed parameters
		code_v2_("class Test { public real f(integer a, real b) { return a + b } } return new Test()['f'](2, 3.5)").equals("5.5");
		// Typed string parameter
		code_v2_("class Test { public string f(string s) { return s + '!' } } return new Test()['f']('hi')").equals("\"hi!\"");
	}

	@Test
	public void testMethod_default_parameter_with_typed_class() throws Exception {
		section("Method default parameter with typed class");
		// Untyped field as default value for typed parameter (was crashing with incompatible types)
		code_v2_("class A { public truc public void f(A arg = truc) { debug(arg) } } new A().f()").equals("null");
		// Typed field as default value for same typed parameter
		code_v2_("class A { public A other public void f(A arg = other) { debug(arg) } } new A().f()").equals("null");
		// Typed field with value as default
		code_v2_("class B { public integer x = 42 } class A { public B b = new B() public integer f(B arg = b) { return arg.x } } return new A().f()").equals("42");
	}

	@Test
	public void testMethod_default_parameter_conversion() throws Exception {
		section("Method default parameter type conversion");

		// Élargissement sûr int -> real : un littéral entier comme défaut d'un paramètre
		// `real` produisait `Double u_x = 12l` (Java non compilable) => crash en combat.
		// Le nom Java primitif (`double`) autorise l'élargissement implicite.
		code_v2_("class Crash { public real attention(real douze = 12) { return douze } } return new Crash().attention()").equals("12.0");
		code_v2_("class C { public real v = 0 constructor(real x = 12) { this.v = x } } return new C().v").equals("12.0");
		code_v2_("class C { public static real s(real x = 12) { return x } } return C.s()").equals("12.0");

		// RÉGRESSION à ne jamais réintroduire : un défaut `null` sur un paramètre typé
		// (classe, Array, Map, string) doit compiler et rester `null`. Une vérification
		// de type trop stricte (ASSIGNMENT_INCOMPATIBLE_TYPE) avait cassé ces IA.
		code_v2_("class A {} class C { public A m(A a = null) { return a } } return new C().m()").equals("null");
		code_v4_("class C { public Array m(Array a = null) { return a } } return new C().m()").equals("null");
		code_v4_("class C { public Map m(Map a = null) { return a } } return new C().m()").equals("null");
		code_v2_("class C { public string m(string s = null) { return s } } return new C().m()").equals("null");

		// Cohérence avec les autres types primitifs
		code_v2_("class C { public integer m(integer x = 3) { return x } } return new C().m()").equals("3");
		code_v2_("class C { public boolean m(boolean b = true) { return b } } return new C().m()").equals("true");
	}

	@Test
	public void testNewOnClassValue() throws Exception {
		section("new sur une valeur de type Class");
		// Construire une classe portée par une valeur (variable, champ `Class`) donne une instance :
		// de cette classe si l'analyse la connaît, `any` sinon. Elle était typée `null`
		// (ClassValueType héritait du `returnType()` de Type) : affectation à une variable typée
		// refusée, `as` jugé impossible.
		code_strict_v5_("class A { public integer x = 3 } Class c = A; A a = new c(); return a.x").equals("3");
		code_strict_v5_("class A { public integer x = 3 } Class c = A; var a = new c() as A; return a.x").equals("3");
		code_strict_v5_("class F { public Class clazz constructor(Class c) { this.clazz = c } } class A { public integer x = 4 } var f = new F(A); A a = new f.clazz(); return a.x").equals("4");
		code_strict_v5_("class F { public Class clazz constructor(Class c) { this.clazz = c } } class A { public integer x = 4 } var f = new F(A); any o = new f.clazz(); return o instanceof A").equals("true");
		code_strict_v5_("class A { public integer x = 5 } var c = A; A a = new c(); return a.x").equals("5");
	}

	@Test
	public void testField_method_same_name() throws Exception {
		section("Champ et méthode homonymes");
		// Appel : `t.monNom()` vise la méthode, sans erreur trompeuse « champ privé /
		// non appelable » (le champ privé integer ne doit plus intercepter l'appel).
		code_strict_v2_("class Test { private integer monNom; public integer monNom() { return 7; } } Test t = new Test(); return t.monNom()").equals("7");
		// Lecture (sans parenthèses) : la sémantique de champ est préservée (priorité au
		// champ), on lit bien la valeur du champ et non une référence de méthode.
		code_v2_("class Test { public integer monNom = 5; public integer monNom() { return 7; } } Test t = new Test(); return t.monNom").equals("5");
		// Écriture : l'affectation cible bien le champ.
		code_v2_("class Test { public integer monNom = 5; public integer monNom() { return 7; } } Test t = new Test(); t.monNom = 9; return t.monNom").equals("9");
		// Sans collision, tout compile normalement
		code_v2_("class Test { private integer monNom = 3; public integer getMonNom() { return monNom; } } return new Test().getMonNom()").equals("3");
	}

	@Test
	public void testNonMinusexistent_field_access() throws Exception {
		section("Non-existent field access");
		// this.field where field doesn't exist: error in strict, warning in non-strict
		code_strict_v2_("class A { public m() { return this.x } } return new A().m()").error(Error.CLASS_MEMBER_DOES_NOT_EXIST);
		code_v2_("class A { public m() { return this.x } } return new A().m()").warning(Error.CLASS_MEMBER_DOES_NOT_EXIST);
		// Existing field should still work
		code_v2_("class A { public integer x = 42 public m() { return this.x } } return new A().m()").equals("42");
		// Implicit this field access to non-existent field
		code_strict_v2_("class A { public m() { return x } } return new A().m()").error(Error.UNKNOWN_VARIABLE_OR_FUNCTION);
		// Non-existent field on typed variable
		code_strict_v2_("class Foo { } Foo f = new Foo() return f.x").error(Error.CLASS_MEMBER_DOES_NOT_EXIST);
		code_v2_("class Foo { } Foo f = new Foo() return f.x").warning(Error.CLASS_MEMBER_DOES_NOT_EXIST);
		// Dynamic this.method() (non-statically-known) must compile (regression: u_this not in scope)
		code_v2_("class A { public m() { return this.unknownMethod() } } return new A().m()").equals("null");
	}

	/**
	 * foreach sans `var` dont l'itérateur porte le nom d'un champ de classe
	 * (ici hérité). preAnalyze trouvait le champ (includeClassMembers=true) et ne
	 * signalait pas d'erreur, mais analyze résout avec false → iteratorVariable=null
	 * → NPE dans ForeachBlock.writeJavaCode. Doit produire une erreur propre, pas crasher :
	 * VARIABLE_NAME_EXPECTED, comme `for (T.champ in …)`.
	 */
	@Test
	public void testForeach_iterator_shadows_class_field() throws Exception {
		section("Foreach iterator named like a class field (no var)");
		// Champ direct
		code_v2_4("class A { public field = [1, 2, 3] public m() { for (field in field) {} } } return new A().m()").compileError(Error.VARIABLE_NAME_EXPECTED);
		// Champ hérité (cas exact du rapport : Enemy extends Leek, `cell` défini dans Leek)
		code_v2_4("class P { public cell = 0 } class C extends P { public m(any arr) { for (cell in arr) {} } } return new C().m([1, 2])").compileError(Error.VARIABLE_NAME_EXPECTED);
		// Sanity : avec `var`, c'est une déclaration valide et ça itère normalement
		code_v2_4("class A { public field = [1, 2, 3] public m() { var s = 0 for (var x in field) { s += x } return s } } return new A().m()").equals("6");
	}

	/**
	 * Champ d'un objet de classe resté null : lire comme écrire signale le champ, pas une
	 * conversion impossible « null → ? » (forum, sujet 11203).
	 */
	@Test
	public void testClass_null_field_access() throws Exception {
		section("Class null field access");
		code_v4("class Test { testA; } Test t; t.testA = 1; return t").error(Error.UNKNOWN_FIELD);
		code_strict_v4_("class Test { testA; } Test t; t.testA = 1; return t").error(Error.UNKNOWN_FIELD);
		code_v4("class Test { testA; } Test t; return t.testA").error(Error.UNKNOWN_FIELD);
	}

	/**
	 * Optional chaining `obj?.field` / `obj?.method()` : court-circuite à null
	 * si l'objet est null, sinon accès/appel normal.
	 */
	@Test
	public void testOptional_chaining() throws Exception {
		section("Optional chaining");
		// Accès champ sur objet non null
		code_v4_("class A { public x = 42 } var a = new A() return a?.x").equals("42");
		// Appel de méthode sur objet non null
		code_v4_("class A { method m() { return 7 } } var a = new A() return a?.m()").equals("7");
		// Méthode avec arguments
		code_v4_("class A { method add(a, b) { return a + b } } var a = new A() return a?.add(3, 4)").equals("7");
		// Court-circuit : objet null → null
		code_v4_("class A { public x = 42 } A? a = null return a?.x").equals("null");
		code_v4_("class A { method m() { return 7 } } A? a = null return a?.m()").equals("null");
		// Chaîne : un maillon null court-circuite la suite
		code_v4_("class A { public next = null public v = 1 } var a = new A() return a?.next?.v").equals("null");
		// Chaîne d'appels
		code_v4_("class A { method self() { return this } public x = 9 } var a = new A() return a?.self()?.x").equals("9");
		// Objet anonyme
		code_v4_("var o = {x: 5} return o?.x").equals("5");
		code_v4_("var o = null return o?.x").equals("null");
		// Résultat utilisé dans une expression
		code_v4_("class A { public x = 10 } var a = new A() return a?.x + 5").equals("15");
		// `.` normal puis `?.`
		code_v4_("class B { public v = 3 } class A { public b = null } var a = new A() a.b = new B() return a.b?.v").equals("3");
		// Le ternaire reste non ambigu
		code_v4_("class A { public x = 7 } var a = new A() return true ? a.x : 0").equals("7");
		code_v4_("return 1 > 2 ? 10 : 20").equals("20");
		// Accès optionnel non assignable
		code_v4_("class A { public x = 1 } var a = new A() a?.x = 5 return a.x").error(Error.CANT_ASSIGN_VALUE);
		// Appel de méthode optionnel en mode strict : pas de faux warning "may not be
		// callable" (l'accès optionnel passe par le chemin dynamique null-safe)
		code_strict_v4_("class A { a(b) { return b } compute() { return this?.a(5) } } var x = new A() return x.compute()").equals("5");
		code_strict_v4_("class A { method m() { return 7 } } var a = new A() return a?.m()").noWarning();
		code_strict_v4_("class A { method add(a, b) { return a + b } } var a = new A() return a?.add(3, 4)").noWarning();
		// `obj?.field` est typé `membre | null` (et non ANY) : le type du membre est
		// conservé, exploitable en mode strict, sans faux warning.
		code_strict_v4_("class A { public integer x = 10 } var a = new A() return a?.x + 5").equals("15");
		code_strict_v4_("class A { public integer x = 10 } var a = new A() return a?.x + 5").noWarning();
	}

	@Test
	public void testOptional_call_arguments_short_circuit() throws Exception {
		section("Optional call: arguments not evaluated when the object is null");
		var a = "global n = 0; function f() { n++; return n } class A { m(p) { return p } } ";
		code_v2_(a + "var o = null; var r = o?.m(f()); return [r, n]").equals("[null, 0]");
		code_v2_(a + "var o = new A(); var r = o?.m(f()); return [r, n]").equals("[1, 1]");
		code_strict_v4_(a + "A? o = null; var r = o?.m(f()); return [r, n]").equals("[null, 0]");
		// An argument can itself be an optional call
		code_v2_(a + "var o = new A(); var p = null; var r = o?.m(p?.m(f())); return [r, n]").equals("[null, 0]");
		code_v2_(a + "var o = null; var p = new A(); var r = o?.m(p?.m(f())); return [r, n]").equals("[null, 0]");
		code_v2_(a + "var o = new A(); var p = new A(); var r = o?.m(p?.m(f())); return [r, n]").equals("[1, 1]");
		// The object is still evaluated once
		code_v2_(a + "function get(o) { n += 10; return o } var r = get(null)?.m(f()); return [r, n]").equals("[null, 10]");
		code_v2_(a + "function get(o) { n += 10; return o } var r = get(new A())?.m(f()); return [r, n]").equals("[11, 11]");
	}

	@Test
	public void testClass_clone_error_routing() throws Exception {
		section("Class clone() error routing (no stdout swallow)");
		// Deep-clone d'une instance de classe imbriquée : copies indépendantes
		code_v4_("class B { public integer x = 5 } class A { public B b = new B() } var a = new A() var c = clone(a, 3) c.b.x = 9 return [a.b.x, c.b.x]").equals("[5, 9]");
		// Un clone qui dépasse la limite RAM dans le constructeur de copie doit remonter
		// proprement OUT_OF_MEMORY (avant : avalé + craché sur stdout par le stub ErrorManager,
		// qui spammait les logs du worker).
		long low_ram = 10_000;
		code_v4("class A { public data = [] public fill() { for (var i = 0; i < 8000; ++i) push(data, i) } } var a = new A() a.fill() return clone(a, 2)").max_ram(low_ram).error(Error.OUT_OF_MEMORY);
	}

	@Test
	public void testClass_native_call_in_method_with_optional_parameters() throws Exception {
		section("Native named like a method, called from a method with optional parameters (forum 10994)");
		// `clone(x)` vise la native : la méthode `clone()` n'a pas d'argument.
		var c = "class T { public T clone() { return this } ";
		code_strict_v4_(c + "public string f(integer p) { return clone('a' + p) as string } } return new T().f(1)").equals("\"a1\"");
		var m = c + "public string f(integer p = 0) { return clone('a' + p) as string } } return new T().";
		code_strict_v4_(m + "f(1)").equals("\"a1\"");
		code_strict_v4_(m + "f(1)").noWarning();
		code_v4_(m + "f()").noWarning();
		code_strict_v4_(c + "public string f(integer p = 0, integer q = 0) { return clone('a' + p + q) as string } } return new T().f()").noWarning();
		var k = c + "public string s constructor(integer p = 0) { s = clone('a' + p) as string } } return new T(2).s";
		code_strict_v4_(k).equals("\"a2\"");
		code_strict_v4_(k).noWarning();
		var s = "class T { static integer abs() { return 7 } static integer f(integer p = 0) { return abs(p - 5) } } return ";
		code_strict_v4(s + "[T.f(), T.f(2), T.abs()]").equals("[5, 3, 7]");
		code_strict_v4(s + "T.f()").noWarning();
		// Les avertissements du corps sortent une fois, pas une fois par arité.
		code_strict_v4_("class T { m(integer p = 0, integer q = 0) { var unused = 1 return p + q } } return new T().m()").warnings(Error.UNUSED_VARIABLE, 1);
		code_strict_v4_("class T { constructor(integer p = 0, integer q = 0) { var unused = p + q } } return new T()").warnings(Error.UNUSED_VARIABLE, 1);
		// Le coût d'un `if` ne dépend pas du nombre de paramètres optionnels de la méthode.
		code_v4_("class T { f(p) { if (p) { return 1 } return 0 } } return new T().f(1)").ops(3);
		code_v4_("class T { f(p, q = 0, r = 0, s = 0) { if (p) { return 1 } return 0 } } return new T().f(1)").ops(3);
		code_v4_("class T { static f(p, q = 0, r = 0, s = 0) { if (p) { return 1 } return 0 } } return T.f(1)").ops(2);
		code_v4_("class T { x = 0 constructor(p, q = 0, r = 0) { if (p) { x = 1 } } } return new T(1).x").ops(5);
	}

	/**
	 * Champ statique typé sans initialiseur : vaut null pour les types qui acceptent
	 * null (Set, Array, string, classes…), comme un champ d'instance du même type.
	 * Les types numériques et boolean, eux, valent 0 / 0.0 / false (cf.
	 * testClass_static_field_defaults). L'erreur runtime doit être propre :
	 * « null vers Set », pas une signature Java interne tronquée, et pas d'erreur
	 * parasite « champ inconnu » sur une méthode qui existe (forum 11320).
	 */
	@Test
	public void testClass_static_field_uninitialized_errors() throws Exception {
		section("Static field uninitialized error messages (forum 11320)");
		// Message propre : null vers Set (avant : "leekscript.runner.values.SetLeekValue.setPut(leekscript.runner")
		code_v4("class A { public static Set<integer> aSet; } setPut(A.aSet, 1); return A.aSet").errorWith(Error.IMPOSSIBLE_CAST, "null", "Set");
		// Même chose via un appel de méthode statique typé
		code_v4("A.aMap[0] = new A(); A a = A.aMap[0]; a.update(); class A { public static Map<integer, A> aMap = new Map(); public static Set<A> aSet; public void update() { setPut(A.aSet, this); } } return 1").errorWith(Error.IMPOSSIBLE_CAST, "null", "Set");
		// Appel dynamique (méthode trouvée, erreur DANS son corps) : l'erreur est loggée
		// mais ne doit plus être suivie du parasite UNKNOWN_FIELD "update" ; l'exécution continue
		code_v4("A.aMap[0] = new A(); A.aMap[0].update(); class A { public static Map<integer, A> aMap = new Map(); public static Set<A> aSet; public void update() { setPut(A.aSet, this); } } return 1").equals("1");
		// Une variable locale typée est initialisée à la valeur par défaut du type, elle
		code_v4("Set<integer> s; setPut(s, 1); return s").equals("<1>");
	}

	/**
	 * un champ statique vit dans une Box (Object), pas dans un champ Java typé.
	 * Sans valeur initiale il valait donc null même pour un integer/real/boolean, et la
	 * lecture — qui déballe un long — plantait en IMPOSSIBLE_CAST.
	 */
	@Test
	public void testClass_static_field_defaults() throws Exception {
		section("Valeur par défaut d'un champ statique typé");
		code_v4_("class Z { public static integer b; } return Z.b;").equals("0");
		code_v4_("class Z { public static real r; } return Z.r;").equals("0.0");
		code_v4_("class Z { public static boolean f; } return Z.f;").equals("false");
		code_v4_("class Z { public static BigInteger b; } return Z.b;").equals("0");
		code_v4_("class Z { public static integer b; public static integer t() { return b; } } return Z.t();").equals("0");
		code_v4_("class Z { public static integer b; } Z.b++; return Z.b;").equals("1");
		code_v4_("class Z { public static integer b; } Z.b += 5; return Z.b;").equals("5");
		code_v4_("class Z { public static BigInteger b; } Z.b |= 1; return Z.b;").equals("1");
		code_v4_("class A { public static integer b; } class B extends A {} return B.b;").equals("0");
		// v1-4 : les types qui acceptent null gardent null, comme les champs d'instance
		code_v4("class Z { public static string s; } return Z.s;").equals("null");
		code_v4("class Z { public static Array a; } return Z.a;").equals("null");
		code_v4("class Z { public static string s; } Z.s ??= 'x'; return Z.s;").equals("\"x\"");
		code_v4("class Z { public static Array a; } Z.a ??= [1]; return Z.a;").equals("[1]");
		// v5 : ils reçoivent la valeur par défaut d'une locale, que `??=` ne remplace pas
		code_v5_("class Z { public static string s; } return Z.s;").equals("\"\"");
		code_v5_("class Z { public static Array a; } return Z.a;").equals("[]");
		code_v5_("class Z { public static string s; } Z.s ??= 'x'; return Z.s;").equals("\"\"");
		code_v5_("class Z { public static Array a; } Z.a ??= [1]; return Z.a;").equals("[]");
		code_v5_("class Z { public static Array? a; } Z.a ??= [1]; return Z.a;").equals("[1]");
		// Champ avec valeur : inchangé
		code_v4_("class Z { public static final integer C = 42; } return Z.C;").equals("42");
	}

	/**
	 * `A.x` et `x` lus par la boîte du champ statique, sans recherche par nom : mêmes valeurs que par
	 * getField, y compris pour un champ hérité, masqué, lu avant son initialisation, interdit d'accès,
	 * ou dont le nom est intercepté par la classe (`name`, `fields`).
	 */
	@Test
	public void testClass_static_field_direct_read() throws Exception {
		section("Lecture directe d'un champ statique");
		code_v2_("class A { static x = 5 } return A.x").equals("5");
		code_v2_("class A { public static x = 1 } A.x = 7 A.x += 2 return A.x").equals("9");
		code_v2_("class A { static x = 3 static f() { return x } } return A.f()").equals("3");
		code_v2_("class A { static x = 4 static f() { return class.x } } return A.f()").equals("4");
		// `class` dans une méthode d'instance : la classe de l'objet, pas celle qui déclare la méthode
		code_v2_("class A { static x = 1 f() { return class.x } } class B extends A { static x = 2 } return [new A().f(), new B().f()]").equals("[1, 2]");
		code_v2_("class A { static x = 1 } class B extends A {} A.x = 5 return B.x").equals("5");
		code_v2_("class A { static x = 1 } class B extends A { static x = 2 } return [A.x, B.x]").equals("[1, 2]");
		code_v2_("class A { static x = 1 } class B extends A { static x = 2 static f() { return [x, A.x, B.x, class.x] } } return B.f()").equals("[2, 1, 2, 2]");
		code_v2_("class A { static name = 'n' } return A.name").equals("\"A\"");
		code_v2_("class A { static fields = 'f' } return A.fields").equals("[]");
		// Lu pendant l'initialisation, avant que son initialiseur ait tourné
		code_v2_("class A { static x = B.y } class B { static y = 5 } return [A.x, B.y]").equals("[null, 5]");
		code_v2_("class B { static y = 5 } class A { static x = B.y } return [A.x, B.y]").equals("[5, 5]");
		code_v2_("class A { static y = A.x * 3 static x = 2 } return [A.y, A.x]").equals("[0, 2]");
		code_v4("class A { private static d = 1 } return A.d").equals("null");
		code_v4("class A { private static d = 3 } class B extends A { static f() { return A.d } } return B.f()").equals("null");
		code_v2_("class A { protected static d = 3 } class B extends A { static f() { return A.d } } return B.f()").equals("3");
		code_v2_("class A { static f = function(x) { return x * 2 } } return A.f(3)").equals("6");
		code_v2_("class A { static x = 5 static f() { var g = function() { return x + A.x } return g() } } return A.f()").equals("10");
		code_v2_("class A { static x = 5 } function f() { return A.x } return f()").equals("5");
		code_v2_("class A { static x = 1 } A['x'] = 4 return A.x").equals("4");
	}

	/**
	 * une opération composée range dans la Box le type que renvoie l'opérateur
	 * (`/=` un real, `\\=` un integer), pas le type déclaré du champ. La lecture doit
	 * donc convertir au lieu de caster, sinon ClassCastException / IMPOSSIBLE_CAST.
	 */
	@Test
	public void testClass_static_field_numeric_compound() throws Exception {
		section("Opérations composées sur un champ numérique statique");
		code_v4_("class Z { public static integer b = 10; } Z.b /= 4; return Z.b;").equals("2");
		code_v4_("class Z { public static integer b = 10; } Z.b += 1.5; return Z.b;").equals("11");
		code_v4_("class Z { public static integer b = 10; } Z.b *= 1.5; return Z.b;").equals("15");
		code_v4_("class Z { public static integer b = 7; } Z.b %= 2.5; return Z.b;").equals("2");
		code_v4_("class Z { public static integer b = 10; public static integer t() { b /= 4; return b; } } return Z.t();").equals("2");
		code_v4_("class Z { public static integer b = 10; public static integer t() { b += 1.5; return b; } } return Z.t();").equals("11");
		code_v4_("class Z { public static real r = 10.0; } Z.r \\= 3; return Z.r;").equals("3.0");
		code_v4_("class Z { public static real r = 10.0; public static real t() { r \\= 3; return r; } } return Z.t();").equals("3.0");
		// Champ d'instance lu par le chemin dynamique
		code_v4_("class Z { public integer b = 10; } var z = new Z(); z.b /= 4; return z.b;").equals("2");
		code_v4_("class Z { public real r = 10.0; } var z = new Z(); z.r \\= 3; return z.r;").equals("3.0");
		// Non-régression
		code_v4_("class Z { public static integer b = 10; } Z.b += 1; return Z.b;").equals("11");
		code_v4_("class Z { public static integer b = 10; } Z.b++; return Z.b;").equals("11");
		code_v4_("class Z { public static integer b = 10; } Z.b = 3; return Z.b + 1;").equals("4");
		code_v4_("class Z { public static real r = 1.5; } Z.r += 1; return Z.r;").equals("2.5");
		code_v4_("class Z { public static real r = 2.5; } return Z.r;").equals("2.5");
	}

	/**
	 * Une écriture de champ passe par un helper qui renvoie un Object (`setField`,
	 * `field_*_eq`). Utilisée comme valeur dans une fonction typée (`return champ = 5`),
	 * javac refusait de la convertir : COMPILE_JAVA « Object cannot be converted to
	 * long ». Le résultat doit être converti vers le type de l'expression.
	 */
	@Test
	public void testClass_field_write_as_value() throws Exception {
		section("Écriture de champ utilisée comme valeur");
		// Champ statique, accès qualifié `Classe.champ`
		code_v4_("class Z { public static integer b = 0; public static integer t() { return Z.b = 5; } } return Z.t();").equals("5");
		code_v4_("class Z { public static boolean f = false; public static boolean t() { return Z.f = true; } } return Z.t();").equals("true");
		code_v4_("class Z { public static real r = 0.0; public static real t() { return Z.r = 5; } } return Z.t();").equals("5.0");
		code_v4_("class Z { public static integer b = 4; public static integer t() { return Z.b += 2; } } return Z.t();").equals("6");
		code_v4_("class Z { public static integer b = 4; public static integer t() { return Z.b *= 2; } } return Z.t();").equals("8");
		code_v4_("class Z { public static integer b = 10; public static integer t() { return Z.b /= 4; } } return Z.t();").equals("2");
		// ++/-- qualifiés : chemin field_inc/field_pre_inc de LeekObjectAccess, qui
		// convertissait déjà son résultat — ici par symétrie avec le bloc suivant.
		code_v4_("class Z { public static integer b = 4; public static integer t() { return Z.b++; } } return Z.t();").equals("4");
		code_v4_("class Z { public static integer b = 4; public static integer t() { return ++Z.b; } } return Z.t();").equals("5");
		code_v4_("class Z { public static integer b = 4; public static integer t() { return Z.b ??= 2; } } return Z.t();").equals("4");
		// Champ statique, accès non qualifié depuis la classe
		code_v4_("class Z { public static integer b = 0; public static integer t() { return b = 5; } } return Z.t();").equals("5");
		code_v4_("class Z { public static boolean f = false; public static boolean t() { return f = true; } } return Z.t();").equals("true");
		code_v4_("class Z { public static real r = 0.0; public static real t() { return r = 5; } } return Z.t();").equals("5.0");
		code_v4_("class Z { public static integer b = 4; public static integer t() { return b += 2; } } return Z.t();").equals("6");
		code_v4_("class Z { public static integer b = 4; public static integer t() { return b -= 2; } } return Z.t();").equals("2");
		code_v4_("class Z { public static integer b = 4; public static integer t() { return b **= 2; } } return Z.t();").equals("16");
		code_v4_("class Z { public static integer b = 4; public static integer t() { return b++; } } return Z.t();").equals("4");
		code_v4_("class Z { public static integer b = 4; public static integer t() { return --b; } } return Z.t();").equals("3");
		code_v4_("class Z { public static integer b = 4; public static integer t() { return b ??= 2; } } return Z.t();").equals("4");
		// Champ d'instance
		code_v4_("class Z { public integer b = 0; public integer t() { return this.b = 5; } } return (new Z()).t();").equals("5");
		code_v4_("class Z { public integer b = 4; public integer t() { return this.b += 2; } } return (new Z()).t();").equals("6");
		// Chaînage : la valeur de l'affectation est réutilisée
		code_v4_("class Z { public static integer b = 0; } var x = 0; x = Z.b = 9; return [x, Z.b];").equals("[9, 9]");
		// Non-régression : en instruction seule, la valeur est ignorée et le Java
		// généré doit rester une instruction valide (pas de cast Java nu).
		code_v4_("class Z { public static integer b = 0; } Z.b = 5; Z.b += 1; Z.b++; return Z.b;").equals("7");
		code_v4_("class Z { public static integer b = 0; public static void t() { b = 5; b += 1; b++; } } Z.t(); return Z.b;").equals("7");
		code_v4_("class Z { public static boolean f = false; } Z.f = true; return Z.f;").equals("true");
		code_v4_("class Z { public static string s = 'a'; } Z.s = 'b'; return Z.s;").equals("\"b\"");
		code_v4_("class Z { public static Array a = []; } Z.a = [1, 2]; return Z.a;").equals("[1, 2]");
		// Un champ nullable garde son stockage dynamique : pas de conversion imposée
		code_v4_("class Z { public static integer|null b = 1; } Z.b = null; return Z.b;").equals("null");
	}

	@Test
	public void testClass_method_default_null_on_primitive_parameter() throws Exception {
		section("Class method - default null on primitive parameter (prod error #11872155)");
		code_v4_("class M { public computeDistance(integer from, integer to = null) { return to } } var m = new M() return m.computeDistance(1)").equals("null");
		code_v4_("class M { public computeDistance(integer from, integer to = null) { return to } } var m = new M() return m.computeDistance(1, 2)").equals("2");
		code_v4_("class M { public static f(real r = null) { return r } } return M.f()").equals("null");
		code_v4_("class M { public f(integer to = (null)) { return to } } return new M().f()").equals("null");
		code_v4_("class M { public x constructor(integer x = null) { this.x = x } } return new M().x").equals("null");
		code_v4_("class M { public x constructor(integer x = null) { this.x = x } } return new M(5).x").equals("5");
		// Types référence : inchangés
		code_v4_("class A {} class M { public f(A a = null) { return a } } return new M().f()").equals("null");
	}

	@Test
	public void testNew_builtin_and_class_value() throws Exception {
		// `new Function()` émettait new_functionClass(), absent du runtime (idem Class, Value,
		// JSON, System, String) : COMPILE_JAVA. Ces classes n'ont pas de constructeur au runtime
		// (UNKNOWN_CONSTRUCTOR), String rend "". Et une classe portée par une valeur (`var x = A`
		// en strict, `class` dans une méthode d'instance, `(A)`) émettait new_u_x() ou new_(u_A).
		section("new on a built-in class without constructor");
		code_v3_("Function f = new Function(); return f").compileError(Error.UNKNOWN_CONSTRUCTOR);
		code_v3_("return new Class()").compileError(Error.UNKNOWN_CONSTRUCTOR);
		code_v3_("return new JSON()").compileError(Error.UNKNOWN_CONSTRUCTOR);
		code_v3_("return new System()").compileError(Error.UNKNOWN_CONSTRUCTOR);
		code_v3_("return new Value()").compileError(Error.UNKNOWN_CONSTRUCTOR);
		code_v3_("return new String()").equals("\"\"");
		section("new on a class value");
		code_strict_v4_("class A {} var x = A; return new x()").equals("A {}");
		code_strict_v4_("class A { constructor(a) {} } var x = A; return new x(1)").equals("A {}");
		code_strict_v4_("var x = Array; return new x()").equals("[]");
		code_strict_v4_("var x = Integer; return new x()").equals("0");
		code_strict_v4_("class A {} var xs = [A]; return new (xs[0])()").equals("A {}");
		code_v3_("class A {} return new (A)()").equals("A {}");
		code_v2_("class A { m() { return new class() } } class B extends A {} return [new A().m(), new B().m()]").equals("[A {}, B {}]");
		code_v2_("class A { static m() { return new class() } } return A.m()").equals("A {}");
	}

	/**
	 * Rapports anciens (forum, 2014-2023) qui faisaient échouer la compilation (« raison inconnue »
	 * ou erreur Java) et qui sont refusés proprement à l'analyse, ou qui compilent, aujourd'hui.
	 */
	@Test
	public void testOld_reports_now_handled() throws Exception {
		section("Old reports");
		// affecter une classe
		code_v2_("class A {} A = 12").compileError(Error.CANT_ASSIGN_VALUE);
		// paramètre optionnel suivi d'un obligatoire dans une méthode
		code_v2_("class A { test(a = null, b, c) {} }").compileError(Error.DEFAULT_ARGUMENT_NOT_END);
		// surcharges d'une méthode, une seule typée
		code_v2_("class A { public a(b) { return this.a(b, 1) } public a(integer b, integer c) { return b + c } } return new A().a(5)").equals("6");
		// appel non qualifié d'une méthode statique typée depuis une méthode statique
		code_v2_("class A { static test() { integer dummy = getInt(); return dummy } static integer getInt() { return 7 } } return A.test()").equals("7");
		// champ statique privé écrit depuis une fonction anonyme définie dans la classe
		code_v2_("class C { static call(callback) { return id => callback(id) } } class A { public static a = C.call(id => { A.b = id }) private static b; static getB() { return A.b } } A.a(1) return A.getB()").equals("1");
		// `this` comme nom de paramètre
		code_v2_("class A { m(this) { return 1 } } return new A().m(5)").compileError(Error.PARAMETER_NAME_EXPECTED);
		// `new Effect()` dans une méthode statique de la classe Effect
		code_v2_("class Effect { static make() { return new Effect() } } return Effect.make()").equals("Effect {}");
		// `or` est un mot réservé (opérateur), pas un nom de méthode
		code_v2_("class A { or(x) { return x } } return new A().or(5)").compileError(Error.VARIABLE_NAME_EXPECTED);
		// Un ternaire entre parenthèses en instruction plantait le poireau
		code("(true ? 2 + 2 : 2 + 2); return 1").equals("1");
		code("var a = 0; (a == 0 ? a++ : a--); return a").equals("1");
	}

	@Test
	public void testMethodKeysOverridesRuntime() throws Exception {
		section("Méthode keys() typée : redéfinit celle des objets");
		code_v4_("class D { public Array<integer> keys() { return [7] } } var d = [new D()][0] return d.keys()").equals("[7]");
		code_v4_("class D { public Array<integer> keys() { return [7] } } class L extends D {} var d = [new L()][0] return d.keys()").equals("[7]");
		code_v4_("class D { public Array<integer> keys() { return [7] } } class L extends D { public Array<integer> keys() { return [8] } } var d = [new L()][0] return d.keys()").equals("[8]");
		code_v4_("class D { a = 1 } var d = [new D()][0] return d.keys()").equals("[\"a\"]");
	}

	@Test
	public void staticMethodReferenceToTypedFunctionParameter() throws Exception {
		// Méthode statique nommée nue (`c`) dans sa classe : lue par getField, donc en Object.
		// Passée à un paramètre `Function<…>` typé, elle doit être castée, sinon COMPILE_JAVA.
		code_v4_("class U { U r(Function<integer => integer> f) { return this } } class E { static U B = new U() static integer c(integer x) { return x * 3 } static R = [1, B.r(c)] } return E.R").equals("[1, U {}]");
		code_v4_("class U { integer r(Function<integer => integer> f) { return f(2) } } class E { static U B = new U() static integer c(integer x) { return x * 3 } static R = B.r(c) } return E.R").equals("6");
		code_v4_("class E { static integer c(integer x) { return x * 3 } static integer ap(Function<integer => integer> f) { return f(2) } static integer go() { return ap(c) } } return E.go()").equals("6");
		code_v4_("function ap(Function<integer => integer> f) { return f(2) } class E { static integer c(integer x) { return x * 3 } static integer go() { return ap(c) } } return E.go()").equals("6");
		code_v4_("class E { static integer c(integer x) { return x * 3 } static Function<integer => integer> get() { return c } } return E.get()(2)").equals("6");
	}

	@Test
	public void classKeywordOutsideADeclaration() throws Exception {
		// `x.class` suivi d'un nom à la ligne : le premier passage y voit un `class foo`, qui ne doit
		// pas prendre le nom d'une variable, au niveau du fichier comme dans un bloc
		code_v4_("var foo = 1\nvar c = [1].class\nfoo = 3\nreturn foo").equals("3");
		code_v4_("var foo = 1\nfor (var i in [1]) { var c = [1].class\nfoo = 3 }\nreturn foo").equals("3");
		code_v4_("var foo = 1\nif (true) { var c = [1].class\nfoo = 3 }\nreturn foo").equals("3");
		code_v5_("var c = [1].class\nstring\nreturn string(12)").equals("\"12\"");
		// Déclaration lue comme une expression (fin de commentaire restée seule) : l'erreur de syntaxe,
		// pas une classe sans type, qu'on l'appelle ou qu'on l'étende
		code_strict_v5_(" */ class A { static f(x) { return x } } return A.f(1)").error(Error.OPERATOR_UNEXPECTED);
		code_strict_v5_("*/ class P {}\nclass B extends P { m() { return 1 } }\nreturn new B().m()").error(Error.OPERATOR_UNEXPECTED);
		code_v4_("*/ class P {}\nclass B extends P { m() { return 1 } }\nreturn new B().m()").error(Error.OPERATOR_UNEXPECTED);
	}

	@Test
	public void testFieldNamedLikeALocal() throws Exception {
		// v5 : les locales s'appellent `u_<nom>` en Java, un champ `u_x` ne doit pas être masqué par la locale `x`
		// (jusqu'à la v4, les IA existantes gardent la valeur qu'elles lisaient)
		code_v4("class A { u_x = 5 m() { var x = 2 return this.u_x } } return new A().m()").equals("2");
		code_v4("class A { u_x = 5 m() { var x = 2 return u_x } } return new A().m()").equals("2");
		code_v4("class A { u_x = 5 m() { var x = 2 return this['u_x'] } } return new A().m()").equals("2");
		code_v4("class A { u_x = 5 m() { var x = 2 u_x += 3 this.u_x++ return [x, this.u_x] } } return new A().m()").equals("[5, 5]");
		code_v4("class A { u_x = 5 m(x) { return this.u_x } } return new A().m(7)").equals("7");
		code_v4("class A { u_x = 5 m() { for (var x in [8]) { return this.u_x } } } return new A().m()").equals("8");
		code_v4("class A { u_x = 5 m() { var y = 2 return this.u_x } } return new A().m()").equals("5");
		code_v4("class A { u_x = 5 m() { if (true) { var x = 2 } return this.u_x } } return new A().m()").equals("5");
		code_v4("class A { u_x = 5 m() { var x = 2 var f = function() { return this.u_x } return f() } } return new A().m()").equals("2");
		code_v4("class A { values = 1 m() { var f = function(a) { return values == null } return f(1) } } return new A().m()").equals("false");
		code_v4("class A { ai = 3 thiz = 4 m() { var f = function() { return [ai == 3, thiz] } return f() } } return new A().m()").equals("[false, null]");
		section("Field named u_x");
		code_v5_("class A { u_x = 5 m() { var x = 2 return this.u_x } } return new A().m()").equals("5");
		code_v5_("class A { u_x = 5 m() { var x = 2 return u_x } } return new A().m()").equals("5");
		code_v5_("class A { u_x = 5 m() { var x = 2 u_x += 3 this.u_x++ u_x *= 2 return [x, u_x, this.u_x] } } return new A().m()").equals("[2, 18, 18]");
		code_v5_("class A { u_x = 5 constructor(x) { this.u_x = x + 1 } } return new A(3).u_x").equals("4");
		code_v5_("class A { u_x = 5 m() { var x = 2 var f = function() { return u_x + this.u_x } return f() } } return new A().m()").equals("10");
		code_v5_("class A { u_x = 5 } class B extends A { m() { var x = 2 return super.u_x + u_x } } return new B().m()").equals("10");
		code_strict_v5_("class A { integer u_x = 5 m() { integer x = 2 u_x ??= 3 u_x |= 2 return u_x } } return new A().m()").equals("7");
		// Paramètres Java d'une fonction anonyme : `ai`, `thiz`, `values`
		code_v5_("class A { values = [1, 2] ai = 3 thiz = 4 m() { var f = function() { return [values, ai, thiz] } return f() } } return new A().m()").equals("[[1, 2], 3, 4]");
		code_v5_("class A { values = 1 m() { var f = function() { values += 2 return values } return f() } } return new A().m()").equals("3");
	}

	@Test
	public void testFieldNamedLikeAJavaKeyword() throws Exception {
		// Un champ d'instance devient un champ Java du même nom : un mot réservé de Java est refusé à
		// la compilation au lieu de faire échouer javac
		section("Field named like a Java keyword");
		code_v4("class A { assert = 5 } return new A().assert").error(Error.VARIABLE_NAME_UNAVAILABLE);
		code_v4("class A { strictfp = 5 } return 1").error(Error.VARIABLE_NAME_UNAVAILABLE);
		code_v4("class A { _ = 5 } return 1").error(Error.VARIABLE_NAME_UNAVAILABLE);
		// Champ statique et méthode : pas de champ Java de ce nom
		code_v4("class A { static assert = 5 } return A.assert").equals("5");
		code_v4("class A { assert() { return 5 } } return new A().assert()").equals("5");
		// Mots-clés contextuels de Java : des noms de champ valides
		code_v4("class A { record = 1 sealed = 2 permits = 3 } var a = new A() return a.record + a.sealed + a.permits").equals("6");
	}


	@Test
	public void userClassesWithoutReflection() throws Exception {
		section("v5 : new, méthodes et champs des classes de l'utilisateur sans réflexion (receveur non typé)");
		code_v5("class P { x = 1 y = 2 constructor(a, b) { this.x = a this.y = b } add(o) { return new P(this.x + o.x, this.y + o.y) } } var p = new P(1, 2) var q = p.add(new P(3, 4)) return [q.x, q.y]").equals("[4, 6]");
		// Paramètres typés : l'argument que Method.invoke accepterait, sinon le chemin d'avant
		code_v5("class A { half(real x) { return x / 2 } } var a = new A() return [a.half(3), a.half(3.5)]").equals("[1.5, 1.75]");
		code_v5("class A { get(integer k) { return k + 1 } } var a = new A() return a.get(2.5)").logsError(Error.UNKNOWN_FIELD);
		code_v5("class A { integer n constructor(integer n) { this.n = n } constructor() {} } var a = new A(null) return a.n").equals("0");
		code_v5("class A { integer n constructor(integer n) { this.n = n } constructor() {} } var a = new A(null) return a.n").logsError(Error.UNKNOWN_CONSTRUCTOR);
		code_v5("class C { x constructor(Array a) { this.x = a } } return new C(null).x").equals("null");
		// Visibilité : membres privés hors de la classe, comme avant
		code_v5("class A { private p = 1 } var a = new A() return a.p").logsError(Error.PRIVATE_FIELD);
		code_v5("class A { private g() { return 1 } } var a = new A() return a.g()").logsError(Error.PRIVATE_METHOD);
		// Héritage : redéfinition, champ, constructeur et init hérités, paramètre par défaut
		code_v5("class A { m() { return 'A' } } class B extends A { m() { return 'B' } } var l = [new A(), new B()] return [l[0].m(), l[1].m()]").equals("[\"A\", \"B\"]");
		code_v5("class A { x = 5 } class B extends A { } var b = new B() return b.x").equals("5");
		code_v5("class A { n = 0 constructor(n) { this.n = n } } class B extends A { } var b = new B(4) return b.n").equals("4");
		code_v5("class B { s constructor(a, b = 10) { this.s = a + b } } var b = new B(1) return b.s").equals("11");
		code_v5("class K { keys() { return ['k'] } } var k = new K() return k.keys()").equals("[\"k\"]");
		code_v5("class K { x = 1 } var k = new K() return k.keys()").equals("[\"x\"]");
		// Exception d'une méthode, d'un init (puis l'init suivant), d'un initialiseur de champ
		code_v5("class A { m() { return 1 \\ 0 } } var a = new A() return [a.m(), 7]").equals("[null, 7]");
		code_v5("class A { m() { return 1 \\ 0 } } var a = new A() return [a.m(), 7]").logsError(Error.DIVISION_BY_ZERO);
		code_v5("class A { x = 0 constructor(v) { this.x = 10 \\ v } constructor() { this.x = -1 } } var a = new A(0) return a.x").equals("-1");
		code_v5("class A { x constructor(v) { this.x = 1 \\ v } } var a = new A(0) return a.x").equals("null");
		// Initialiseur de champ qui lève : l'instance manque et le programme s'arrête, comme par réflexion
		code_v5("class A { x = 1 \\ 0 constructor(v) { this.x = v } } var a = new A(3) return a").any_error();
	}

}
