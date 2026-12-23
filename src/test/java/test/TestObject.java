package test;


import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;


import leekscript.common.Error;

@ExtendWith(SummaryExtension.class)
public class TestObject extends TestCommon {


	@Test
	public void run() throws Exception {

		section("Objects");
		code_v3_("return Object()").equals("{}");
		code_v3_("return new Object").equals("{}");
		code_v3_("return new Object()").equals("{}");
		code_v2_("return {}").equals("{}");
		code_v2_("return {a: 12}").equals("{a: 12}");
		code_v2_("return {a: 12, b: 5}").equals("{a: 12, b: 5}");
		code_v2_("return {a: {}, b: []}").equals("{a: {}, b: []}");
		code_v2_("var a = {} return a").equals("{}");
		code_v2_("var a = {b: 12, c: 5} return a").equals("{b: 12, c: 5}");
		// Erreurs de syntaxe d'un objet littéral (un bloc `{ … }` seul en est un) : plus de
		// « parenthèse fermante attendue après les paramètres d'une fonction »
		code_v2_4("{ var a; }").compileError(Error.KEYWORD_UNEXPECTED);
		code_v2_4("{ x = 1 }").compileError(Error.UNCOMPLETE_EXPRESSION);
		code_v2_("return {'a': 1}").compileError(Error.VARIABLE_NAME_EXPECTED);
		code_v2_("return {a 1}").compileError(Error.UNCOMPLETE_EXPRESSION);
		code_v2_("return {a: 1").compileError(Error.END_OF_SCRIPT_UNEXPECTED);

		section("Objects with functions");
		code_v2_("var f = function(obj) { return obj.a } return f({a: 'foo'})").equals("\"foo\"");
		code_v2_("var f = function(obj) { return obj.a } return [f({a: 'foo'}), f({a: 'bar'})]").equals("[\"foo\", \"bar\"]");
		//code("var f = function(obj) { return obj.a } [f(12), f({a: 'bar'})]").error(ls::Error::NO_SUCH_ATTRIBUTE, {"a", "Number"});

		section("No commas");
		code_v2_("return {a: 12 b: 5}").equals("{a: 12, b: 5}");
		code_v2_("return {a: 12 - 2 yo: -6}").equals("{a: 10, yo: -6}");
		code_v2_("return {a: 12 b: 'yo' c: true d: [1 2 3]}").equals("{a: 12, b: \"yo\", c: true, d: [1, 2, 3]}");

		section("Object in object");
		code_v2_("var a = {x: 1} var b = {v: a} return b").equals("{v: {x: 1}}");
		code_v2_("var a = {x: 1} var b = {v: a}.v return a == b").equals("true");

		section("Classes");
		code_v2_("class A { } return new A();").equals("A {}");
		code_v2_("class A { a = 10 } var a = [new A()]; a[0].a++ return a[0].a").equals("11");
		code_v2_("class A { a = 10 } var a = [new A()]; a[0].a-- return a[0].a").equals("9");
		code_v2_("class A { a = 10 } var a = [new A()]; ++a[0].a return a[0].a").equals("11");
		code_v2_("class A { a = 10 } var a = [new A()]; --a[0].a return a[0].a").equals("9");
		code_v2_("class A { a = 10 m() { return 12 } } var a = new A(); return a.m()").equals("12");
		code_v2_("class A { a = 10 m() { return 13 } } var a = new A(); return a['m']()").equals("13");
		code_v2_("class A { a = 10 m() { return 13 } } var a = new A(); var m = 'm' return a[m]()").equals("13");
		// `a.m` est une méthode LIÉE à `a` : elle s'appelle avec les seuls arguments de la
		// méthode. L'objet en premier argument n'est plus nécessaire ; il est encore
		// toléré comme n'importe quel argument en trop d'une fonction LeekScript (ignoré).
		code_v2_("class A { a = 10 m() { return a } } var a = new A(); var array = [a.m] return array[0]()").equals("10");
		code_v2_("class A { a = 10 m() { return a } } var a = new A(); var array = [a.m] return array[0](a)").equals("10");
		code_v2_("class A { a = 10 m() { return a } } var a = new A(); var array = [a['m']] return array[0]()").equals("10");
		code_v2_("class A { a = 10 m(x) { return a * x } } var a = new A(); var array = [a['m']] return array[0](5)").equals("50");

		section("Field function called with brackets");
		// Un champ qui contient une fonction s'appelle par crochets comme par le point :
		// `o['f']()` cherchait seulement une méthode, « Méthode f() inconnue dans la classe
		// Object » (rapport forum, topic 11217).
		code_v2_("return {f: function() { return 12 }}['f']()").equals("12");
		code_v2_("return {f: _ => 'coucou'}['f']()").equals("\"coucou\"");
		code_v2_("var o = {f: x => x + 1} var k = 'f' return o[k](2)").equals("3");
		code_v2_("var o = {f: x => x + 1} return [o['f'](2), o.f(2), (o['f'])(2)]").equals("[3, 3, 3]");
		code_v2_("class A { f = x => x * 2 } var a = new A() return a['f'](4)").equals("8");
		// Rien à ce nom : toujours une méthode inconnue (loguée, null) ; un champ privé reste
		// privé (sinon 1)
		code_v2_("return {a: 1}['b']()").equals("null");
		code_v2_("class A {} return new A()['b']()").equals("null");
		code_v2_("class A { private f = x => x } var a = new A() return a['f'](1)").equals("null");

		section("Unknown method called with a dot");
		// Par le point, sur un objet anonyme non typé : méthode inconnue loguée, null, et l'IA
		// continue (le nom de l'erreur se lisait dans « u_b » : NumberFormatException).
		code_v2_("function f(o) { return o.b() } return f({a: 1})").equals("null");
		code_v2_("function f(o) { return o.b(1, 2) } return [f({a: 1}), 12]").equals("[null, 12]");

		section("Specific class names");
		code_v2_("class AI { m() { return 'ok' } } return new AI().m()").equals("\"ok\"");

		section("Reserved fields");
		code_v2("class A { for while if var this }").error(Error.VARIABLE_NAME_EXPECTED);
		code_v2_("class A { for }").error(Error.VARIABLE_NAME_EXPECTED);
		code_v2_("class A { if }").error(Error.VARIABLE_NAME_EXPECTED);
		code_v2_("class A { while }").error(Error.VARIABLE_NAME_EXPECTED);
		code_v2_("class A { var }").error(Error.VARIABLE_NAME_EXPECTED);
		code_v2_("class A { this }").error(Error.VARIABLE_NAME_EXPECTED);

		section("Constructors");
		code_v2_("class A {} var a = new A() return a").equals("A {}");
		code_v2_("class A { constructor() {} } var a = new A() return a").equals("A {}");
		code_v2_("class A { constructor() { return; } } var a = new A() return a").equals("A {}");

		section("Default arguments on constructors");
		code_v2_3("class A { constructor(x, y) {} constructor(x, y, z = 2) {} }").error(Error.NONE);
		code_v4_("class A { constructor(x, y) {} constructor(x, y, z = 2) {} }").error(Error.DUPLICATED_CONSTRUCTOR);
		code_v2_("class A { constructor(x) {} constructor(x, y, z = 2) {} }").error(Error.NONE);
		code_v2_("class A { f constructor(x = 2) { f = x } } return A().f").equals("2");
		code_v2_("class A { f constructor(x = 2) { f = x } } return A(9).f").equals("9");
		code_v2_("class A { f constructor(x, y = 2) { f = x * y } } return A(9).f").equals("18");
		code_v2_("class A { f constructor(x = 5, y = 7) { f = x * y } } return A().f").equals("35");
		code_v2_("class A { f constructor(x = 5, y = 7, z = 10) { f = x * y * z } } return A().f").equals("350");
		code_v2_("class A { f constructor(x = 5, y = 7, z = 10) { f = x * y * z } } return A(4).f").equals("280");
		code_v2_("class A { f static v() { return 55 } constructor(x, y = v()) { f = x * y } } return A(9).f").equals("495");
		code_v2_("class A { f constructor(x, y = x) { f = x * y } } return A(9).f").equals("81");
		code_v2_("class A { f constructor(x, y = x, z = y) { f = x * y * z } } return A(9).f").equals("729");
		code_v2_4("class A { f constructor(x = 12) { f = arrayMap([1, 1, 1], (_) => x) } } return new A().f").equals("[12, 12, 12]");
		code_v2_4("class A { f constructor(x = 12, y = x) { f = arrayMap([1, 1, 1], (_) => x + y) } } return new A().f").equals("[24, 24, 24]");

		section("Static fields");
		code_v2_("class A { static x }").equals("null");
		code_v2_("class A { static x } return A.x").equals("null");
		code_v2_("class A { static x = 10 } return A.x").equals("10");
		code_v2_("class A { static x = 'hello' } return A.x").equals("\"hello\"");
		code_v2_("class A { static x = [1, 2, 3] } return A.x").equals("[1, 2, 3]");
		code_v2_("class A { static x = null } return A.x").equals("null");
		code_v2_("class Affiche { static COULEUR = getColor(42, 125, 78) } return Affiche.COULEUR").equals("2784590");
		code_v2_("class A { static b } A.c").error(Error.CLASS_STATIC_MEMBER_DOES_NOT_EXIST);
		code_v2_("class A { static b static m() { class.c } }").error(Error.CLASS_STATIC_MEMBER_DOES_NOT_EXIST);
		code_v2_("class titi { static real reel } titi.reel = 10 return titi.reel.class").equals("<class Real>");
		code_v2_("class A { static real? a = 12 } A.a").equals("12.0");
		code_v2_("class A { static integer x = 12 m() { integer i = x return i } } new A().m()").equals("12");

		section("Reserved static fields");
		code_v2("class A { static for static while static if static var static this }").error(Error.VARIABLE_NAME_EXPECTED);
		code_v2_("class A { static for }").error(Error.VARIABLE_NAME_EXPECTED);
		code_v2_("class A { static if }").error(Error.VARIABLE_NAME_EXPECTED);
		code_v2_("class A { static while }").error(Error.VARIABLE_NAME_EXPECTED);
		code_v2_("class A { static var }").error(Error.VARIABLE_NAME_EXPECTED);
		code_v2_("class A { static this }").error(Error.VARIABLE_NAME_EXPECTED);

		section("Static field dependencies on other static fields");
		code_v2_("class A { private static x = 1 static y = A.x } return A.y").equals("1");
		code_v2_("class A { private static x = 1 static y = class.x } return A.y").equals("1");
		code_v2_("class A { private static x = 1 static y = x } return A.y").equals("1");

		section("Operators on field");
		code_v2_("class A { a = 10 } var a = new A(); return --a.a").equals("9");
		code_v2_("class A { a = 10 } var a = new A(); a.a-- return a.a").equals("9");
		code_v2_("class A { a = 10 } var a = new A(); return ++a.a").equals("11");
		code_v2_("class A { a = 10 } var a = new A(); a.a++ return a.a").equals("11");
		code_v2_("class A { a = 10 } var a = new A(); return a.a += 5").equals("15");
		code_v2_("class A { a = 10 } var a = new A(); return a.a -= 5").equals("5");
		code_v2_("class A { a = 10 } var a = new A(); return a.a *= 5").equals("50");
		code_v2_("class A { a = 10 } var a = new A(); return a.a /= 5").equals("2.0");
		code_v2_("class A { a = 10 } var a = new A(); return a.a \\= 3").equals("3");
		code_v2_("class A { a = 10 } var a = new A(); return a.a %= 5").equals("0");
		code_v2_("class A { a = 10 } var a = new A(); return a.a **= 5").equals("100000");
		code_v2_("class A { a = 10 } var a = new A(); return a.a |= 5").equals("15");
		code_v2_("class A { a = 10 } var a = new A(); return a.a &= 5").equals("0");
		code_v2_("class A { a = 10 } var a = new A(); return a.a ^= 5").equals("15");
		code_v2_("class A { a = 10 } var a = new A(); return a.a <<= 5").equals("320");
		code_v2_("class A { a = 10 } var a = new A(); return a.a >>= 5").equals("0");
		code_v2_("class A { a = 10 } var a = new A(); return a.a >>>= 5").equals("0");

		section("Operators on field in method");
		code_v2_("class A { a = 10 m() { return --a } } return new A().m()").equals("9");
		code_v2_("class A { a = 10 m() { return a-- } } var a = A() return [a.m(), a.a]").equals("[10, 9]");
		code_v2_("class A { a = 10 m() { return ++a } } return new A().m()").equals("11");
		code_v2_("class A { a = 10 m() { return a++ } } var a = A() return [a.m(), a.a]").equals("[10, 11]");
		code_v2_("class A { a = 10 m() { return a += 5 } } return new A().m()").equals("15");
		code_v2_("class A { a = 10 m() { return a -= 5 } } return new A().m()").equals("5");
		code_v2_("class A { a = 10 m() { return a *= 5 } } return new A().m()").equals("50");
		code_v2_("class A { a = 10 m() { return a /= 5 } } return new A().m()").equals("2.0");
		code_v2_("class A { a = 10 m() { return a %= 5 } } return new A().m()").equals("0");
		code_v2_("class A { a = 10 m() { return a **= 5 } } return new A().m()").equals("100000");
		code_v2_("class A { a = 10 m() { return a |= 5 } } return new A().m()").equals("15");
		code_v2_("class A { a = 10 m() { return a &= 5 } } return new A().m()").equals("0");
		code_v2_("class A { a = 10 m() { return a ^= 5 } } return new A().m()").equals("15");
		code_v2_("class A { a = 10 m() { return a <<= 5 } } return new A().m()").equals("320");
		code_v2_("class A { a = 10 m() { return a >>= 5 } } return new A().m()").equals("0");
		code_v2_("class A { a = 10 m() { return a >>>= 5 } } return new A().m()").equals("0");

		section("Operators on static field");
		code_v2_("class A { static a = 10 } return --A.a").equals("9");
		code_v2_("class A { static a = 10 } A.a-- return A.a").equals("9");
		code_v2_("class A { static a = 10 } return ++A.a").equals("11");
		code_v2_("class A { static a = 10 } A.a++ return A.a").equals("11");
		code_v2_("class A { static a = 10 } return A.a += 5").equals("15");
		code_v2_("class A { static a = 10 } return A.a -= 5").equals("5");
		code_v2_("class A { static a = 10 } return A.a *= 5").equals("50");
		code_v2_("class A { static a = 10 } return A.a /= 5").equals("2.0");
		code_v2_("class A { static a = 10 } return A.a %= 5").equals("0");
		code_v2_("class A { static a = 10 } return A.a **= 5").equals("100000");
		code_v2_("class A { static a = 10 } return A.a |= 5").equals("15");
		code_v2_("class A { static a = 10 } return A.a &= 5").equals("0");
		code_v2_("class A { static a = 10 } return A.a ^= 5").equals("15");
		code_v2_("class A { static a = 10 } return A.a <<= 5").equals("320");
		code_v2_("class A { static a = 10 } return A.a >>= 5").equals("0");
		code_v2_("class A { static a = 10 } return A.a >>>= 5").equals("0");

		section("Operators on static field in method");
		code_v2_("class A { static a = 10 static m() { return --a } } return A.m()").equals("9");
		code_v2_("class A { static a = 10 static m() { a-- return a } } return A.m()").equals("9");
		code_v2_("class A { static a = 10 static m() { return ++a } } return A.m()").equals("11");
		code_v2_("class A { static a = 10 static m() { a++ return a } } return A.m()").equals("11");
		code_v2_("class A { static a = 10 static m() { return a += 5 } } return A.m()").equals("15");
		code_v2_("class A { static a = 10 static m() { return a -= 5 } } return A.m()").equals("5");
		code_v2_("class A { static a = 10 static m() { return a *= 5 } } return A.m()").equals("50");
		code_v2_("class A { static a = 10 static m() { return a /= 5 } } return A.m()").equals("2.0");
		code_v2_("class A { static a = 10 static m() { return a %= 5 } } return A.m()").equals("0");
		code_v2_("class A { static a = 10 static m() { return a **= 5 } } return A.m()").equals("100000");
		code_v2_("class A { static a = 10 static m() { return a |= 5 } } return A.m()").equals("15");
		code_v2_("class A { static a = 10 static m() { return a &= 5 } } return A.m()").equals("0");
		code_v2_("class A { static a = 10 static m() { return a ^= 5 } } return A.m()").equals("15");
		code_v2_("class A { static a = 10 static m() { return a <<= 5 } } return A.m()").equals("320");
		code_v2_("class A { static a = 10 static m() { return a >>= 5 } } return A.m()").equals("0");
		code_v2_("class A { static a = 10 static m() { return a >>>= 5 } } return A.m()").equals("0");

		section("Operators on static field in method with class.");
		code_v2_("class A { static a = 10 static m() { return --class.a } } return A.m()").equals("9");
		code_v2_("class A { static a = 10 static m() { class.a-- return class.a } } return A.m()").equals("9");
		code_v2_("class A { static a = 10 static m() { return ++class.a } } return A.m()").equals("11");
		code_v2_("class A { static a = 10 static m() { class.a++ return class.a } } return A.m()").equals("11");
		code_v2_("class A { static a = 10 static m() { return class.a += 5 } } return A.m()").equals("15");
		code_v2_("class A { static a = 10 static m() { return class.a -= 5 } } return A.m()").equals("5");
		code_v2_("class A { static a = 10 static m() { return class.a *= 5 } } return A.m()").equals("50");
		code_v2_("class A { static a = 10 static m() { return class.a /= 5 } } return A.m()").equals("2.0");
		code_v2_("class A { static a = 10 static m() { return class.a %= 5 } } return A.m()").equals("0");
		code_v2_("class A { static a = 10 static m() { return class.a **= 5 } } return A.m()").equals("100000");
		code_v2_("class A { static a = 10 static m() { return class.a |= 5 } } return A.m()").equals("15");
		code_v2_("class A { static a = 10 static m() { return class.a &= 5 } } return A.m()").equals("0");
		code_v2_("class A { static a = 10 static m() { return class.a ^= 5 } } return A.m()").equals("15");
		code_v2_("class A { static a = 10 static m() { return class.a <<= 5 } } return A.m()").equals("320");
		code_v2_("class A { static a = 10 static m() { return class.a >>= 5 } } return A.m()").equals("0");
		code_v2_("class A { static a = 10 static m() { return class.a >>>= 5 } } return A.m()").equals("0");

		section("Call of static field");
		code_v2_("class A { static a = -> 12 } return A.a()").equals("12");
		code_v2_("class A { private static a = -> 12 } return A.a()").error(Error.PRIVATE_STATIC_FIELD);
		code_v2_("class A { static a = -> 12 } return A.b()").error(Error.CLASS_STATIC_MEMBER_DOES_NOT_EXIST);
		code_v2_("class A { public static Function< => integer> f = function () => integer { return 1 } } return A.f()").equals("1");
		code_v2_("class A { public static Function< => integer> f = function () => integer { return 1 } } function g() => integer { return A.f() } return g()").equals("1");
		code_v3_("class A { public static Function< => Array<integer>> | Function<integer => Array<integer>?> f = function (integer a) => Array<integer> { return new Array() as Array<integer> } } function g() => Array<integer>? { return A.f(1) } return g()").equals("[]");
		// Champ fonction typé : son appel rend le type de retour déclaré (argument d'une méthode typée), hérité ou non
		code_v4_("class V { x = 2 } class K {} class D { public void set(K key, V? value) {} } class L extends D { public Function<K => V?> cb = function(K _) => V? { return new V() }; m(K key) { this.set(key, this.cb(key)) return 1 } } return new L().m(new K())").equals("1");
		code_v4_("class V { x = 2 } class D { public Function< => V> cb = function() => V { return new V() } } class L extends D { m() { return this.cb().x } } return new L().m()").equals("2");
		code_v3_("class A { public static Function< => Array<Array<integer | boolean>>> | Function<integer? => Array<Array<integer | boolean>>?> f = function (integer? a) => Array<Array<integer | boolean>>? { return new Array() as Array<Array<integer | boolean>>? } }	function g() => Array<Array<integer|boolean>>? { return A.f(1) } return g()").equals("[]");

		section("Fields");
		code_v2_("class A { real? a = 12 } new A().a").equals("12.0");

		section("Final fields");
		code_strict_v2_("class A { final a = 12 } var a = new A() a.a = 15 return a.a").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_strict_v2_("class A { final a = 12 } var a = new A() a.a += 10 return a.a").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_strict_v2_("class A { final a = [] } var a = new A() a.a += 10 return a.a").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v2_("class A { final a = 12 } var a = new A() a['a'] = 15 return a['a']").equals("12");
		code_v2_("class A { final a = 12 } var a = new A() a['a'] += 15 return a['a']").equals("12");
		code_v2_("class A { final a m(x) { this.a = x } } return new A(12)").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v2_("class A { final a m(x) { a = x } } return new A(12)").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v2_("class A { final a m(x) { if (2) { this.a = x } } } return new A(12)").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v2_("class A { final a m(x) { if (2) { a = x } } } return new A(12)").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v2_("class A { final a constructor(x) { this.a = x } } return new A(12)").equals("A {a: 12}");
		code_v2_("class A { final a constructor(x) { if (1) { this.a = x } } } return new A(12)").equals("A {a: 12}");
		code_v2_("class A { final a constructor(x) { a = x } } return new A(12)").equals("A {a: 12}");
		code_v2_("class A { final a constructor(x) { if (1) { a = x } } } return new A(12)").equals("A {a: 12}");
		code_strict_v2_("class A { final a = 12 } var a = new A() a.a++ return a.a").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_strict_v2_("class A { final a = 12 } var a = new A() a.a-- return a.a").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_strict_v2_("class A { final a = 12 } var a = new A(); ++a.a return a.a").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_strict_v2_("class A { final a = 12 } var a = new A(); --a.a return a.a").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_strict_v2_("class A { final a = 12 } var a = new A() a.a += 10 return a.a").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_strict_v2_("class A { final a = 12 } var a = new A() a.a -= 10 return a.a").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_strict_v2_("class A { final a = 12 } var a = new A() a.a *= 10 return a.a").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_strict_v2_("class A { final a = 12 } var a = new A() a.a **= 10 return a.a").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_strict_v2_("class A { final a = 12 } var a = new A() a.a /= 10 return a.a").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_strict_v2_("class A { final a = 12 } var a = new A() a.a %= 10 return a.a").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_strict_v2_("class A { final a = 12 } var a = new A() a.a |= 10 return a.a").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_strict_v2_("class A { final a = 12 } var a = new A() a.a &= 10 return a.a").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_strict_v2_("class A { final a = 12 } var a = new A() a.a ^= 10 return a.a").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_strict_v2_("class A { final a = 12 } var a = new A() a.a >>= 10 return a.a").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_strict_v2_("class A { final a = 12 } var a = new A() a.a >>>= 10 return a.a").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_strict_v2_("class A { final a = 12 } var a = new A() a.a <<= 10 return a.a").error(Error.CANNOT_ASSIGN_FINAL_FIELD);

		section("Final static fields");
		code_v2_("class A { static final a = 12 } A.a = 15").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v2_("class A { static final a = 12 } A.a += 10 return A.a").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v2_("class A { static final a = [] } A.a += 10 return A.a").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v4("class A { static final a = [1, 2, 3] } arrayClear(A.a) return A.a").equals("[]");
		code_v2_("class A { static final a = 12 } A['a'] = 15 return A['a']").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v2_("class A { static final a = 12 } A['a'] += 15 return A['a']").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v3_("Real.MAX_VALUE++").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v3_("Real.MAX_VALUE--").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v3_("++Real.MAX_VALUE").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v3_("--Real.MAX_VALUE").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v3_("Real.MAX_VALUE += 10").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v3_("Real.MAX_VALUE -= 10").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v3_("Real.MAX_VALUE *= 10").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v3_("Real.MAX_VALUE /= 10").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v3_("Real.MAX_VALUE %= 10").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v3_("Real.MAX_VALUE **= 10").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v3_("Real.MAX_VALUE |= 10").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v3_("Real.MAX_VALUE &= 10").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v3_("Real.MAX_VALUE ^= 10").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v3_("Real.MAX_VALUE >>= 10").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v3_("Real.MAX_VALUE <<= 10").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v3_("Real.MAX_VALUE >>>= 10").error(Error.CANNOT_ASSIGN_FINAL_FIELD);

		// un champ static final assigné sous son nom NU (depuis un membre de la
		// classe) n'était refusé qu'au runtime, alors qu'un champ d'instance l'est à
		// l'analyse. compileError() vérifie bien le diagnostic de compilation : error()
		// accepte aussi l'erreur runtime, et ne distinguait donc pas les deux.
		code_v4_("class A { private static final string S; static m() { S = 'test' } } A.m() return 1").compileError(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v4_("class A { private static final string S = 'a'; static m() { S = 'test' } } A.m() return 1").compileError(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v4_("class A { private static final string S; static m() { A.S = 'test' } } A.m() return 1").compileError(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v4_("class A { static final integer N = 1 static m() { N += 2 } } A.m() return 1").compileError(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v4_("class A { static final integer N = 1 static m() { N++ } } A.m() return 1").compileError(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v4_("class A { static final integer N = 1 static m() { --N } } A.m() return 1").compileError(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v4_("class A { public static final integer N = 1 } A.N = 2 return A.N").compileError(Error.CANNOT_ASSIGN_FINAL_FIELD);
		// Un champ STATIQUE final n'a pas de constructeur où s'initialiser : contrairement
		// à un champ d'instance, le constructeur ne l'exempte pas.
		code_v4_("class A { private static final string S; constructor() { S = 'test' } } return new A()").compileError(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v4_("class A { static final X = 5 constructor() { A.X = 9 } } new A() return A.X").compileError(Error.CANNOT_ASSIGN_FINAL_FIELD);
		// Non-régressions : statique non final, champ d'instance dans le constructeur,
		// locale homonyme du champ, et lecture du champ.
		code_v4_("class A { public static integer N = 1 static m() { N = 2 } } A.m() return A.N").equals("2");
		code_v4_("class A { public static integer N = 1 } A.N = 2 return A.N").equals("2");
		code_v4_("class A { final integer n constructor(x) { n = x } } return new A(7).n").equals("7");
		code_v4_("class A { final integer n constructor(x) { this.n = x } } return new A(7).n").equals("7");
		code_v4_("class A { static final integer N = 1 static m() { integer N = 2 N = 3 return N } } return A.m()").equals("3");
		code_v4_("class A { static final integer N = 42 static m() { return N } } return A.m()").equals("42");

		/**
		 * Methods
		 */
		section("Static methods");
		code_v2_("class A { static a() { return 12 } } return A.a()").equals("12");
		code_v2_("class A { static a(x) { return 12 } } return A.a()").error(Error.INVALID_PARAMETER_COUNT);
		code_v2_("class A { static a() { return 12 } } return A.b()").error(Error.CLASS_STATIC_MEMBER_DOES_NOT_EXIST);
		code_v2_("class A { static f(x) {} static g() { f(1) } }").error(Error.NONE);
		code_v2_("class A { static f(x) {} static g() { f() } }").error(Error.INVALID_PARAMETER_COUNT);
		code_v2_("class A { static f(x) {} static g() { class.f() } }").error(Error.INVALID_PARAMETER_COUNT);
		code_v2_("class test { static boolean f1(Array<any> x) {} static boolean f2(any x) { f1(x) } }").equals("null");

		section("Duplicated static method");
		code_v2_3("class A { static m() {} static m() {} }").error(Error.NONE); // OK in LS2-3
		code_v4_("class A { static m() {} static m() {} }").error(Error.DUPLICATED_METHOD); // Error in LS4+
		code_v4_("class A { m() {} static m() {} }").error(Error.DUPLICATED_METHOD);
		code_v2_("class A { static m() {} static m(x) {} }").error(Error.NONE);

		section("Static method calls with with class.");
		code_v2_("class A { static m() { return 'x' } t() { return class.m() } } var a = new A() return a.t()").equals("\"x\"");
		code_v2_("class A { static m() { return 'x' } t() { return class.zz() } } var a = new A() return a.t()").error(Error.CLASS_STATIC_MEMBER_DOES_NOT_EXIST);

		section("Default arguments on static methods");
		code_v2_3("class A { static m(x, y) {} static m(x, y, z = 2) {} }").error(Error.NONE);
		code_v4_("class A { static m(x, y) {} static m(x, y, z = 2) {} }").error(Error.DUPLICATED_METHOD);
		code_v2_("class A { static m(x) {} static m(x, y, z = 2) {} }").error(Error.NONE);
		code_v2_("class A { static m(x = 2) { return x } } return A.m()").equals("2");
		code_v2_("class A { static m(x = 2) { return x } } return A.m(9)").equals("9");
		code_v2_("class A { static m(x, y = 2) { return x * y } } return A.m(9)").equals("18");
		code_v2_("class A { static m(x = 5, y = 7) { return x * y } } return A.m()").equals("35");
		code_v2_("class A { static m(x = 5, y = 7, z = 10) { return x * y * z } } return A.m()").equals("350");
		code_v2_("class A { static m(x = 5, y = 7, z = 10) { return x * y * z } } return A.m(4)").equals("280");
		code_v2_("class A { static v() { return 55 } static m(x, y = v()) { return x * y } } return A.m(9)").equals("495");
		code_v2_("class A { static m(x, y = x) { return x * y } } return A.m(9)").equals("81");
		code_v2_("class A { static m(x, y = x, z = y) { return x * y * z } } return A.m(9)").equals("729");
		code_v2_4("class A { static m(x = 12) { return arrayMap([1, 1, 1], (_) => x) } } return A.m()").equals("[12, 12, 12]");
		code_v2_4("class A { static m(x = 12, y = x) { return arrayMap([1, 1, 1], (_) => x + y) } } return A.m()").equals("[24, 24, 24]");

		section("Static method null argument");
		code_v2_("class Debug { static log(x) { debug(x) } } Debug.log(null)").equals("null");

		section("Methods");
		code_v2_("class A { a(x) { b(x) } b(x, y) {} }").error(Error.INVALID_PARAMETER_COUNT);
		code_v2_("class A { a(x) { this.b(x) } b(x, y) {} }").error(Error.INVALID_PARAMETER_COUNT);
		code_v2_("class Test { public real getReal() {return 1.5;} public void setInteger(integer? a = null){} } Test test = new Test(); test.setInteger(test.getReal())").debug().equals("null");

		section("Duplicated method");
		code_v2_3("class A { m() {} m() {} }").error(Error.NONE); // OK in LS2-3
		code_v4_("class A { m() {} m() {} }").error(Error.DUPLICATED_METHOD); // Error in LS4+
		code_v4_("class A { static m() {} m() {} }").error(Error.DUPLICATED_METHOD);
		code_v2_("class A { m() {} m(x) {} }").error(Error.NONE);

		section("Default arguments on methods");
		code_v2_3("class A { m(x, y) {} m(x, y, z = 2) {} }").error(Error.NONE);
		code_v4_("class A { m(x, y) {} m(x, y, z = 2) {} }").error(Error.DUPLICATED_METHOD);
		code_v2_("class A { m(x) {} m(x, y, z = 2) {} }").error(Error.NONE);
		code_v2_("class A { m(x = 2) { return x } } return new A().m()").equals("2");
		code_v2_("class A { m(x = 2) { return x } } return new A().m(9)").equals("9");
		code_v2_("class A { m(x, y = 2) { return x * y } } return new A().m(9)").equals("18");
		code_v2_("class A { m(x = 5, y = 7) { return x * y } } return new A().m()").equals("35");
		code_v2_("class A { m(x = 5, y = 7, z = 10) { return x * y * z } } return new A().m()").equals("350");
		code_v2_("class A { m(x = 5, y = 7, z = 10) { return x * y * z } } return new A().m(4)").equals("280");
		code_v2_("class A { v() { return 55 } m(x, y = v()) { return x * y } } return new A().m(9)").equals("495");
		code_v2_("class A { m(x, y = x) { return x * y } } return new A().m(9)").equals("81");
		code_v2_("class A { m(x, y = x, z = y) { return x * y * z } } return new A().m(9)").equals("729");
		code_v2_4("class A { m(x = 12) { return arrayMap([1, 1, 1], (_) => x) } } return new A().m()").equals("[12, 12, 12]");
		code_v2_4("class A { m(x = 12, y = x) { return arrayMap([1, 1, 1], (_) => x + y) } } return new A().m()").equals("[24, 24, 24]");

		section("Duplicated method argument");
		code_v2_("class A { m(x, x) {} }").error(Error.DUPLICATED_ARGUMENT);
		code_v2_("class A { static m(x, x) {} }").error(Error.DUPLICATED_ARGUMENT);
		code_v2_("class A { constructor(x, x) {} }").error(Error.DUPLICATED_ARGUMENT);

		section("Overloaded instance method with typed params");
		code_v2_("class B { integer x = 0 } class A { m(B b, B c) { return 1 } m(any a, any b, any c) { return 2 } } var a = new A() var b = new B() return a.m(b, b)").equals("1");

		section("Field access by array access");
		code_v2_("var test = {} test['a'] = 8 return test").equals("{a: 8}");
		code_v2_("var test = {} test['a'] = 8 test['b'] = 12 return test").equals("{a: 8, b: 12}");
		code_v2_("class Test { a b c } var test2 = new Test() test2['a'] = 8 return test2").equals("Test {a: 8, b: null, c: null}");
		code_v2_("class Test { a b c } var test2 = new Test() for (var field in Test.fields) { test2[field] = 8 } return test2").equals("Test {a: 8, b: 8, c: 8}");
		code_v2_("class Test { a b c constructor(a, b, c) { this.a = a this.b = b this.c = c } } var test1 = new Test(1, 2, 3) var test2 = new Test() for (var field in test1.class.fields) { test2[field] = test1[field] } return test2").equals("Test {a: 1, b: 2, c: 3}");
		code_v2_("class Test { a b c constructor(a, b, c) { this.a = a this.b = b this.c = c } } var test1 = new Test(1, 2, 3) var test2 = new Test() for (var field in test2.class.fields) { test2[field] = test1[field] } return test2").equals("Test {a: 1, b: 2, c: 3}");
		code_v2_("class A { a = 6 m() { return this['a'] } } return new A().m()").equals("6");
		// Une clé this[...] non-identifiant passe par l'accès générique (champ inexistant -> null),
		// au lieu d'être émise telle quelle dans le code généré.
		code_v2_("class A { a = 6 m() { return this['a + 1'] } } return new A().m()").equals("null");
		code_v2_("class A { a = 6 m() { return this['a; b'] } } return new A().m()").equals("null");
		// Seul un champ d'instance déclaré est lu directement ; tout autre nom passe par l'accès
		// dynamique, qui ne connaît que les champs des classes LeekScript.
		code_v2_("class A { a = 6 } class B extends A { m() { return this['a'] } } return new B().m()").equals("6");
		code_v2_("class A { m() { return this['b'] } } class B extends A { b = 3 } return new B().m()").equals("3");
		code_v2_("class A { maxOperations = 4 m() { return this['maxOperations'] } } return new A().m()").equals("4");
		code_v2_("class A { a = 6 m() { return this['b'] } } return new A().m()").equals("null");
		code_v2_("class A { a = 6 m() { return this['maxOperations'] } } return new A().m()").equals("null");
		code_v2_("class A { a = 6 m() { return this['mOperations'] } } return new A().m()").equals("null");
		code_v2_("class A { m() { var x = 3 return this['u_x'] } } return new A().m()").equals("null");
		code_v2_("class A { static s = 5 m() { return this['s'] } } return new A().m()").equals("null");

		section("Operators on field by array access");
		code_v2_("class A { a = 10 } var a = new A(); return --a['a']").equals("9");
		code_v2_("class A { a = 10 } var a = new A(); a['a']-- return a['a']").equals("9");
		code_v2_("class A { a = 10 } var a = new A(); return ++a['a']").equals("11");
		code_v2_("class A { a = 10 } var a = new A(); a['a']++ return a['a']").equals("11");
		code_v2_("class A { a = 10 } var a = new A(); return a['a'] += 5").equals("15");
		code_v2_("class A { a = 10 } var a = new A(); return a['a'] -= 5").equals("5");
		code_v2_("class A { a = 10 } var a = new A(); return a['a'] *= 5").equals("50");
		code_v2_("class A { a = 10 } var a = new A(); return a['a'] /= 5").equals("2.0");
		code_v2_("class A { a = 10 } var a = new A(); return a['a'] %= 5").equals("0");
		code_v2_("class A { a = 10 } var a = new A(); return a['a'] **= 5").equals("100000");
		code_v2_("class A { a = 10 } var a = new A(); return a['a'] |= 5").equals("15");
		code_v2_("class A { a = 10 } var a = new A(); return a['a'] &= 5").equals("0");
		code_v2_("class A { a = 10 } var a = new A(); return a['a'] ^= 5").equals("15");
		code_v2_("class A { a = 10 } var a = new A(); return a['a'] <<= 5").equals("320");
		code_v2_("class A { a = 10 } var a = new A(); return a['a'] >>= 5").equals("0");
		code_v2_("class A { a = 10 } var a = new A(); return a['a'] >>>= 5").equals("0");

		section("Static field access by array access");
		code_v2_("class Test { static a static b static c } Test['a'] = 12 Test['b'] = 15 Test['c'] = 20 return [Test.a, Test.b, Test.c]").equals("[12, 15, 20]");
		code_v2_("class A { static a = 6 static m() { return class['a'] } } return A.m()").equals("6");

		section("Operators on static field by array access");
		code_v2_("class A { static a = 10 } return --A['a']").equals("9");
		code_v2_("class A { static a = 10 } A['a']-- return A['a']").equals("9");
		code_v2_("class A { static a = 10 } return ++A['a']").equals("11");
		code_v2_("class A { static a = 10 } A['a']++ return A['a']").equals("11");
		code_v2_("class A { static a = 10 } return A['a'] += 5").equals("15");
		code_v2_("class A { static a = 10 } return A['a'] -= 5").equals("5");
		code_v2_("class A { static a = 10 } return A['a'] *= 5").equals("50");
		code_v2_("class A { static a = 10 } return A['a'] /= 5").equals("2.0");
		code_v2_("class A { static a = 10 } return A['a'] %= 5").equals("0");
		code_v2_("class A { static a = 10 } return A['a'] **= 5").equals("100000");
		code_v2_("class A { static a = 10 } return A['a'] |= 5").equals("15");
		code_v2_("class A { static a = 10 } return A['a'] &= 5").equals("0");
		code_v2_("class A { static a = 10 } return A['a'] ^= 5").equals("15");
		code_v2_("class A { static a = 10 } return A['a'] <<= 5").equals("320");
		code_v2_("class A { static a = 10 } return A['a'] >>= 5").equals("0");
		code_v2_("class A { static a = 10 } return A['a'] >>>= 5").equals("0");

		section("Method call by array access");
		code_v2_("class A { m() { return 12 } } var a = new A() return a['m']()").equals("12");
		code_v2_("class A { m(x, y) { return x * y } } var a = new A() return a['m'](5, 12)").equals("60");

		section("Assign this/class/super");
		code_v2_("class A { m() { this = 12 } }").error(Error.CANT_ASSIGN_VALUE);
		code_v2_("class A { m() { class = 12 } }").error(Error.CANT_ASSIGN_VALUE);
		code_v2_("class B {} class A extends B { m() { super = 12 } }").error(Error.CANT_ASSIGN_VALUE);

		section("Inheritance");
		code_v2_("class A { x = 10 } class B extends A {} var a = new B() return a.x").equals("10");
		code_v2_("class A { m() { return 'ok' } } class B extends A { m() { return super.m() } } var a = new B() return a.m()").equals("\"ok\"");
		code_v2_("class A { x = 10 } class B extends A {} class C extends B {} var a = new C() return a.x").equals("10");
		code_v2_("class A { m() { return 'ok' } } class B extends A {} class C extends B {} var a = new C() return a.m()").equals("\"ok\"");
		code_v2_("class A { m() { return 'ok' } } class B extends A { m() { return super.m() }} class C extends B { m() { return super.m() } } var a = new C() return a.m()").equals("\"ok\"");
		code_v2_("class A { m() { return 'ok' } } class B extends A {} class C extends B { m() { return super.m() } } var a = new C() return a.m()").equals("\"ok\"");
		code_v2_("class A { m() { return 'okA' } } class B extends A { m() { return super.m() + 'B' }} class C extends B { m() { return super.m() + 'C' } } var a = new C()return a.m()").equals("\"okABC\"");
		code_v2_("class A { items } class B extends A { constructor() { this.items = [] } } var x = new B() return x").equals("B {items: []}");
		code_v2_("class A { items } class B extends A { constructor() { this.items = [] super() } } var x = new B() return x").equals("B {items: []}");
		code_v2_("class A { m() { return 'parent' } t() { return this.m() } } class B extends A { m() { return 'enfant' } } return new B().t()").equals("\"enfant\"");
		code_v2_("class A { m() { return 'parent' } t() { return m() } } class B extends A { m() { return 'enfant' } } return new B().t()").equals("\"enfant\"");
		code_v2_("class A {	public id; } class W extends A {} class H extends W { constructor(id){ this.id=id } }").equals("null");
		code_v2_("class A { public x(a) { return a } } class B extends A { public x(a, b) { return x(a + b) } } return new B().x(5, 7)").equals("12");
		code_v2_("class A { m(null|Array<integer> x) { return x } } class B extends A { m(null|Array<integer> x) { return super.m(x) } } return new B().m(null)").equals("null");
		code_v2_("class A { m(null|Array<integer> x) { return x } } class B extends A { m(null|Array<integer> x) { return super.m(x) } } return new B().m([1, 2])").equals("[1, 2]");
		code_v2_4("class A { m(null|Array<integer> x) { return x == null ? 'none' : count(x) } } class B extends A { m(null|Array<integer> x) { return super.m(null) } } return new B().m([1])").equals("\"none\"");

		// Super.method() vers une méthode inexistante sur les ancêtres
		// générait du Java invalide (super.u_method) qui plantait à la compilation Java
		// côté worker. On doit lever une erreur d'analyse propre.
		code_v2_("class A {} class B extends A { m() { return super.foo() } } return new B().m()").error(Error.UNKNOWN_METHOD);
		// Le message nomme la classe parente, où la méthode est cherchée, pas la classe courante
		code_v2_("class Tool { constructor() {} } class Chip extends Tool { constructor() {} update() { super.update() } } var obj = new Chip() obj.update()").errorWith(Error.UNKNOWN_METHOD, "Tool", "update");
		code_v2_("class A { foo() { return 1 } } class B extends A { foo() { return super.bar() } } return new B().foo()").error(Error.UNKNOWN_METHOD);
		// La méthode existe sur l'ancêtre mais avec un autre nombre d'arguments
		code_v2_("class A { foo(x) { return x } } class B extends A { foo() { return super.foo() } } return new B().foo()").error(Error.INVALID_PARAMETER_COUNT);
		// Cas valides : la méthode est bien résolue sur un ancêtre (pas d'erreur)
		code_v2_("class A { foo() { return 'ok' } } class B extends A { foo() { return super.foo() } } return new B().foo()").equals("\"ok\"");
		code_v2_("class A { foo() { return 'ok' } } class B extends A {} class C extends B { foo() { return super.foo() } } return new C().foo()").equals("\"ok\"");

		// Accès à un champ hérité via `super`. Un champ n'est ni
		// polymorphe ni shadowable, `super.champ` = `this.champ` ; le receveur SUPER
		// s'émettait en valeur de classe parente → UNKNOWN_FIELD / IMPOSSIBLE_CAST
		// au runtime (lecture, écriture, composés, incréments).
		code_v2_("class A { protected boolean _toto } class B extends A { constructor(boolean titi) { super._toto = titi } get() { return this._toto } } return new B(true).get()").equals("true");
		code_v2_("class A { protected integer x = 7 } class B extends A { m() { return super.x } } return new B().m()").equals("7");
		code_v2_("class A { protected integer x = 7 } class B extends A { m() { super.x = 9 return this.x } } return new B().m()").equals("9");
		code_v2_("class A { public integer y = 3 } class B extends A { m() { super.y = 5 return this.y } } return new B().m()").equals("5");
		code_v2_("class A { protected integer x = 7 } class B extends A { m() { super.x += 2 return this.x } } return new B().m()").equals("9");
		code_v2_("class A { protected integer x = 7 } class B extends A { m() { super.x++ return this.x } } return new B().m()").equals("8");
		// Dans une fonction anonyme (le code Java est généré dans une classe interne)
		code_v2_("class A { protected integer x = 1 } class B extends A { m() { var f = function() { return super.x + 1 } return f() } } return new B().m()").equals("2");
		// Champ et méthode via super dans la même expression
		code_v2_("class A { protected integer x = 3 m() { return 10 } } class B extends A { m() { return super.m() + super.x } } return new B().m()").equals("13");
		// En méthode statique il n'y a pas de `this` : un champ d'instance via super
		// garde le chemin dynamique (erreur runtime propre, pas de COMPILE_JAVA),
		// un champ statique via super se résout sur la classe parente.
		code_v2_("class A { protected integer x = 7 } class B extends A { static m() { return super.x } } return B.m()").error(Error.IMPOSSIBLE_CAST);
		code_v2_("class A { static integer s = 5 } class B extends A { static m() { return super.s } } return B.m()").equals("5");
		// Un membre STATIQUE via super depuis une méthode d'instance garde aussi le
		// receveur classe parente (getMember exclut les statiques → chemin dynamique) :
		// comportement pré-fix à préserver, lecture comme écriture.
		code_v2_("class A { static integer s = 5 } class B extends A { m() { return super.s } } return new B().m()").equals("5");
		code_v2_("class A { static integer s = 5 } class B extends A { m() { super.s = 9 return A.s } } return new B().m()").equals("9");
		// super vers une méthode native de la classe de base (keys) : doit rester accepté
		// et fonctionnel, pas de régression (super.u_keys() existe sur NativeObjectLeekValue).
		code_v2_("class A { x = 1 } class B extends A { m() { return super.keys() } } return new B().m()").equals("[\"x\"]");

		// Super.method() dans une fonction anonyme générait un `super` Java
		// non qualifié qui désignait la classe de base de la closure (FunctionLeekValue)
		// au lieu du parent de la classe utilisateur → erreur javac "cannot find symbol".
		code_v2_("class A { foo() { return 'ok' } } class B extends A { m() { var f = function() { return super.foo() } return f() } } return new B().m()").equals("\"ok\"");
		code_v2_("class A { foo() { return 7 } } class B extends A { m() { var f = function() { var g = function() { return super.foo() } return g() } return f() } } return new B().m()").equals("7");
		code_v2_("class A { x constructor() { x = 1 } } class B extends A { constructor() { var f = function() { super() } f() } } return new B().x").equals("1");
		code_v2_("class A { x constructor() { x = 1 } } class B extends A { constructor() { var f = function() { super() } f() } } return new B().x").noWarning();

		// Constructeur qui appelle super() (forum 11710) : le constructeur sans argument du parent
		// n'est pas appelé en plus avant le corps.
		code_v2_("global s = '' class A { constructor() { s += 'A' } } class B extends A { constructor() { s += 'B' super() } } new B() return s").equals("\"BA\"");
		code_v2_("global s = '' class A { constructor() { s += 'A' } } class B extends A { constructor() { super() s += 'B' } } new B() return s").equals("\"AB\"");
		code_v2_("global s = '' class A { constructor(x) { s += 'A' + x } } class B extends A { constructor() { s += 'B' super(2) } } new B() return s").equals("\"BA2\"");
		code_v2_("global s = '' class A { constructor() { s += 'A' } } class B extends A { constructor() { s += 'B' } } new B() return s").equals("\"AB\"");
		code_v2_("global s = '' class A { constructor() { s += 'A' } } class B extends A { } new B() return s").equals("\"A\"");
		code_v2_("global s = '' class A { constructor() { s += 'A' } } class B extends A { constructor() { s += 'B' super() } } class C extends B { constructor() { s += 'C' super() } } new C() return s").equals("\"CBA\"");
		// super() hors du premier niveau du corps (if, boucle) : l'appel implicite reste, le parent
		// est construit même quand la branche n'est pas prise
		code_v2_("global s = '' class A { constructor() { s += 'A' } } class B extends A { constructor(x = 1) { if (x > 0) { super() } s += 'B' + x } } new B() new B(0) return s").equals("\"AAB1AB0\"");
		code_v2_("class A { x = 0 constructor() { x = x + 1 } constructor(a) { x = a } } class B extends A { constructor(c) { if (c) super(5) } } return [new B(true).x, new B(false).x]").equals("[5, 1]");
		// Le champ du parent rempli par la fille avant super() est visible du constructeur parent
		code_v2_("class Item { string name = 'x' string seen = '' constructor() { seen = name } } class Arme extends Item { constructor(n) { name = n super() } } return new Arme('pistol').seen").equals("\"pistol\"");
		// super() dans une fonction anonyme du constructeur : l'appel implicite reste
		code_v2_("global s = '' class A { constructor() { s += 'A' } } class B extends A { constructor() { var f = function() { super() } f() } } new B() return s").equals("\"AA\"");
		// super() qui peut ne pas s'exécuter (après un return, dans une expression) : l'appel implicite reste
		code_v2_("class A { x constructor() { x = 1 } } class B extends A { constructor(c) { if (c) { return null } super() } } return [new B(true).x, new B(false).x]").equals("[1, 1]");
		code_v2_("class A { x = 0 constructor() { x = 1 } constructor(a) { x = a } } class B extends A { constructor(c) { c && super(5) } } return [new B(true).x, new B(false).x]").equals("[5, 1]");
		// Un return dans une fonction anonyme ne quitte pas le constructeur
		code_v2_("global n = 0 class A { constructor() { n++ } } class B extends A { constructor() { var f = function() { return 1 } super() } } new B() return n").equals("1");
		// super(5) hérité du grand-parent : le constructeur du parent direct s'exécute quand même
		code_v2_("class A { constructor(x) {} } class M extends A { m constructor() { m = 1 } } class C extends M { constructor() { super(5) } } return new C().m").equals("1");
		// ... mais un parent direct sans constructeur ne change rien
		code_v2_("global n = 0 class A { constructor() { n++ } constructor(x) { n++ } } class M extends A { } class C extends M { constructor() { super(5) } } new C() return n").equals("1");
		// Constructeur sans argument privé jamais appelé : rien à signaler
		code_v2_("class A { x private constructor() { x = 1 } constructor(a) { x = a } } class B extends A { constructor() { super(5) } } return new B().x").noWarning();
		// Parent avec valeurs par défaut, et parent direct sans constructeur sans argument
		code_v2_("global n = 0 class A { constructor(x = 1) { n++ } } class B extends A { constructor() { super(5) } } new B() return n").equals("1");
		code_v2_("global n = 0 class A { constructor() { n++ } } class M extends A { constructor(x) { super() } } class C extends M { constructor() { super(1) } } new C() return n").equals("1");

		// super(...) hors d'un constructeur : avertissement dans une méthode d'instance (qui
		// relance toujours le constructeur parent), erreur dans une méthode statique (le Java
		// généré ne compilait pas).
		code_v2_("class A { x = 0 constructor() { x++ } } class B extends A { m() { super() return x } } return new B().m()").warning(Error.SUPER_NOT_AVAILABLE_PARENT);
		code_v2_("class A { x = 0 constructor() { x++ } } class B extends A { m() { super() return x } } return new B().m()").equals("2");
		code_v2_("class A {} class B extends A { m() { var f = function() { super() } } } return 1").warning(Error.SUPER_NOT_AVAILABLE_PARENT);
		code_v2_("class A {} class B extends A { static s() { super() } } return 1").compileError(Error.SUPER_NOT_AVAILABLE_PARENT);
		code_v2_("class A {} class B extends A { static s() { var f = function() { super() } } } return 1").compileError(Error.SUPER_NOT_AVAILABLE_PARENT);

		// StackOverflowError quand parent et fille ont une valeur
		// par défaut sur leur constructeur. Le `return init(...)` du fall-through
		// dispatchait virtuellement vers la sous-classe, créant une boucle via
		// le super.init() auto-injecté.
		code_v2_("class A { public id; constructor(integer i = 5) { this.id = i } } class B extends A { constructor(integer i = 7) { super(i) } } return new B().id").equals("7");
		code_v2_("class A { public id; constructor(integer i = 5) { this.id = i } } class B extends A { constructor(integer i = 7) { super(i) } } return new B(42).id").equals("42");

		section("Access levels: fields");
		code_v2_("class A { x = 10 } var a = new A() return a.x").equals("10");
		code_v2_("class A { public x = 10 } var a = new A() return a.x").equals("10");
		code_strict_v2_("class A { protected x = 10 } var a = new A() return a.x").error(Error.PROTECTED_FIELD);
		code_strict_v2_("class A { protected x = 10 } var a = new A() return a.x = 10").error(Error.PROTECTED_FIELD);
		code_strict_v2_("class A { private x = 10 } var a = new A() return a.x").error(Error.PRIVATE_FIELD);
		code_v2_("class A { private x = 10 m() { return x } } var a = new A() return a.m()").equals("10");
		code_strict_v2_("class A { private x = 10 } class B extends A {} var a = new B() return a.x").error(Error.PRIVATE_FIELD);
		code_strict_v2_("class A { protected x = 10 } class B extends A {} var a = new B() return a.x").error(Error.PROTECTED_FIELD);
		code_v2_("class A { protected x = 10 } class B extends A { m() { return x } } var a = new B() return a.m()").equals("10");
		code_v2_("class A { private x = 10 constructor() { x = 15 } } var a = new A() return a").equals("A {x: 15}");
		code_v2_("class A { private x; constructor() { this.x = []; } } return new A()").equals("A {x: []}");
		code_v2_("class Parent { private chaine = 'Nawak'; public get_chaine_parent() { return this.chaine; } } class Enfant extends Parent { public get_chaine_enfant() { return this.get_chaine_parent() } } var e = Enfant() return [e.get_chaine_parent(), e.get_chaine_enfant() ]").equals("[\"Nawak\", \"Nawak\"]");
		code_v2_("class Parent { protected chaine = 'Nawak'; public get_chaine_parent() { return this.chaine; } } class Enfant extends Parent { public get_chaine_enfant() { return this.get_chaine_parent() } } var e = Enfant() return [e.get_chaine_parent(), e.get_chaine_enfant() ]").equals("[\"Nawak\", \"Nawak\"]");
		code_v2_4("class A { private x; constructor() { this.x = [] push(this.x, 10); } } return new A()").equals("A {x: [10]}");
		code_v2_("class A { private x } class B extends A { m() { this.x = 12 } }").error(Error.PRIVATE_FIELD);

		code_v2_("class A { private x = 10 m() { return x } } var a = new A() return a.m()").equals("10");
		section("Access levels: static fields");
		code_v2_("class A { static x = 10 } return A.x").equals("10");
		code_v2_("class A { public static x = 10 } return A.x").equals("10");
		code_v2_4("class A { protected static x = 10 } return A.x").equals("null");
		code_v2_4("class A { private static x = 10 } return A.x").equals("null");
		code_v2_("class A { private static x = 10 static m() { return x } } return A.m()").equals("10");
		code_v2_4("class A { private static x = 10 } class B extends A {} return B.x").equals("null");
		code_v2_4("class A { protected static x = 10 } class B extends A {} return B.x").equals("null");
		code_v2_("class A { protected static x = 10 } class B extends A { static m() { return x } } return B.m()").equals("10");
		code_v2_("class A { private static x = 10 static m() { return A.x } } return A.m()").equals("10");
		// accès hors classe à un statique privé/protégé, en lecture comme en écriture
		code_strict_v2_("class A { private static x = 10 } return A.x").error(Error.PRIVATE_STATIC_FIELD);
		code_strict_v2_("class A { protected static x = 10 } return A.x").error(Error.PROTECTED_STATIC_FIELD);
		code_strict_v2_("class A { private static x = 10 } A.x = 12 return 0").error(Error.PRIVATE_STATIC_FIELD);
		code_strict_v2_("class A { protected static x = 10 } A.x = 12 return 0").error(Error.PROTECTED_STATIC_FIELD);
		code_strict_v2_("class A { private static x = 10 } class B extends A {} return B.x").error(Error.PRIVATE_STATIC_FIELD);
		code_strict_v2_("class A { protected static x = 10 } class B extends A {} return B.x").error(Error.PROTECTED_STATIC_FIELD);
		code_strict_v2_("class A { private static x = 10 } class B extends A { static m() { return A.x } } return B.m()").error(Error.PRIVATE_STATIC_FIELD);
		code_strict_v2_("class A { protected static x = 10 } class B extends A { static m() { return A.x } } return B.m()").equals("10");
		code_strict_v2_("class A { protected static x = 10 } class B extends A { static m() { return B.x } } return B.m()").equals("10");
		code_strict_v2_("class A { private static x = 10 static m() { return class.x } } return A.m()").equals("10");
		code_strict_v2_("class A { private static x = 10 static m() { A.x = 12 return A.x } } return A.m()").equals("12");
		code_strict_v2_("class A { public static x = 10 } A.x = 12 return A.x").equals("12");
		// Hors strict jusqu'à la v4 : avertissement seulement, une IA qui compilait doit continuer à
		// compiler ; erreur en v5
		code_v2_4("class A { private static x = 10 } A.x = 12 return 0").warning(Error.PRIVATE_STATIC_FIELD);
		code_v2_4("class A { protected static x = 10 } return A.x").warning(Error.PROTECTED_STATIC_FIELD);
		code_v5_("class A { private static x = 10 } A.x = 12 return 0").error(Error.PRIVATE_STATIC_FIELD);
		code_v5_("class A { protected static x = 10 } return A.x").error(Error.PROTECTED_STATIC_FIELD);
		code_v5_("class A { private static x = 10 } class B extends A {} return B.x").error(Error.PRIVATE_STATIC_FIELD);

		section("Access levels: methods");
		code_v2_("class A { m() { return 10 } } var a = new A() return a.m()").equals("10");
		code_v2_("class A { public m() { return 10 } } var a = new A() return a.m()").equals("10");
		code_v2_("class A { protected m() { return 10 } } var a = new A() return a.m()").equals("null");
		code_v2_("class A { protected m() { return 10 } } A a = new A() return a.m()").error(Error.PROTECTED_METHOD);
		code_v2_("class A { private m() { return 10 } } var a = new A() return a.m()").equals("null");
		code_v2_("class A { private m() { return 10 } } A a = new A() return a.m()").error(Error.PRIVATE_METHOD);
		code_v2_("class A { public m() { return 10 } } class B extends A {} var a = new B() return a.m()").equals("10");
		code_v2_("class A { protected m() { return 10 } } class B extends A {} var a = new B() return a.m()").equals("null");
		code_v2_("class A { private m() { return 10 } } class B extends A {} var a = new B() return a.m()").equals("null");
		code_v2_("class A { protected m() { return 10 } } class B extends A { m() { return super.m() } } var a = new B() return a.m()").equals("10");
		code_v2_("class A { private m() { return 5 } public n() { var x = this return x.m() } } return new A().n()").equals("5");
		// Typed instance call without `new`
		code_v2_("class A { protected m() { return 10 } } A a = A() return a.m()").error(Error.PROTECTED_METHOD);
		code_v2_("class A { private m() { return 10 } } A a = A() return a.m()").error(Error.PRIVATE_METHOD);
		// Implicit method call inside a subclass: private from parent must be rejected, protected must be allowed
		code_v2_("class A { protected m() { return 10 } } class B extends A { public r() { return m() } } return new B().r()").equals("10");
		code_v2_("class A { private m() { return 10 } } class B extends A { public r() { return m() } } return new B().r()").error(Error.PRIVATE_METHOD);
		code_v2_("class A { private m() { return 10 } public r() { return m() } } return new A().r()").equals("10");
		// Une override ne peut pas réduire la visibilité (warning en v1-4, erreur dure en LS5)
		code_v2_4("class A { public m() { return 1 } } class B extends A { private m() { return 2 } } return 0").warning(Error.OVERRIDDEN_METHOD_NARROWER_VISIBILITY);
		code_v2_4("class A { public m() { return 1 } } class B extends A { protected m() { return 2 } } return 0").warning(Error.OVERRIDDEN_METHOD_NARROWER_VISIBILITY);
		code_v2_4("class A { protected m() { return 1 } } class B extends A { private m() { return 2 } } return 0").warning(Error.OVERRIDDEN_METHOD_NARROWER_VISIBILITY);
		code_v5("class A { public m() { return 1 } } class B extends A { private m() { return 2 } } return 0").error(Error.OVERRIDDEN_METHOD_NARROWER_VISIBILITY);
		code_v5("class A { public m() { return 1 } } class B extends A { protected m() { return 2 } } return 0").error(Error.OVERRIDDEN_METHOD_NARROWER_VISIBILITY);
		code_v5("class A { protected m() { return 1 } } class B extends A { private m() { return 2 } } return 0").error(Error.OVERRIDDEN_METHOD_NARROWER_VISIBILITY);
		// Le widening (protected -> public) reste légal en toute version
		code_v2_("class A { protected m() { return 1 } } class B extends A { public m() { return 2 } } return new B().m()").equals("2");
		// Méthode héritée accédant à un champ protected du parent
		code_v2_("class A { protected value = 0 public increment() { this.value += 1 return this.value } } class B extends A {} return B().increment()").equals("1");
		code_v2_("class A { protected value = 0 public increment() { this.value += 1 return this.value } } class B extends A {} return new B().increment()").equals("1");

		section("Access levels: constructors");
		code_v2_("class A { constructor() { } } return new A()").equals("A {}");
		code_v2_("class A { public constructor() { } } return new A()").equals("A {}");
		code_v2_("class A { protected constructor() { } } return new A()").error(Error.PROTECTED_CONSTRUCTOR);
		code_v2_("class A { private constructor() { } } return new A()").error(Error.PRIVATE_CONSTRUCTOR);
		code_v2_("class A { public constructor() { } } class B extends A {} return new B()").equals("B {}");
		code_v2_("class A { x protected constructor() { x = 10 } } class B extends A { constructor() { super() } } return new B().x").equals("10");
		code_v2_("class A { x private constructor() { x = 10 } } class B extends A { constructor() { super() } } return new B().x").error(Error.PRIVATE_CONSTRUCTOR);
		// B(args) doit accepter le constructeur hérité de A
		code_v2_("class A { public x; constructor(integer v) { this.x = v } } class B extends A {} return B(7).x").equals("7");
		code_v2_("class A { public x; constructor(integer v) { this.x = v } } class B extends A {} return new B(7).x").equals("7");
		code_v2_("class A { constructor(integer v) {} } class B extends A {} class C extends B {} return new C(7) != null").equals("true");
		// le `super.init()` implicite d'une fille appelait le constructeur privé du parent
		// sans un mot. Erreur en strict, avertissement sinon (des IA compilaient avec).
		code_v2_("class A { private constructor() { } } class B extends A {} return new B()").warning(Error.PRIVATE_CONSTRUCTOR);
		code_strict_v2_("class A { private constructor() { } } class B extends A {} return new B()").error(Error.PRIVATE_CONSTRUCTOR);
		code_strict_v2_("class A { private constructor() { } } class B extends A { constructor() {} } return new B()").error(Error.PRIVATE_CONSTRUCTOR);
		code_strict_v2_("class A { protected constructor() { } } class B extends A {} return new B()").equals("B {}");
		code_strict_v2_("class A { public constructor() { } } class B extends A {} return new B()").equals("B {}");
		code_strict_v2_("class A { public x = 1 } class B extends A {} return new B()").equals("B {x: 1}");
		// Seule la classe dont le parent DIRECT déclare le constructeur privé est signalée :
		// les intermédiaires n'en déclarent aucun, quel que soit l'ordre de déclaration.
		code_strict_v2_("class A { private constructor() {} } class B extends A {} class C extends B {} return new C()").error(Error.PRIVATE_CONSTRUCTOR);
		code_strict_v2_("class C extends B {} class B extends A {} class A { private constructor() {} } return new C()").error(Error.PRIVATE_CONSTRUCTOR);
		code_strict_v2_("class C extends B {} class B extends A {} class A { constructor() {} } return new C()").equals("C {}");
		// Un constructeur privé à arguments ne bloque pas : la fille appelle l'init 0-arg public
		code_strict_v2_("class A { private constructor(integer v) {} } class B extends A {} return new B()").equals("B {}");
		code_v2_("class A { private constructor() {} static getInstance() { return new A() } } return A.getInstance()").equals("A {}");

		section("Inheritance fields");
		code_v2_("class A { a = 7 } class B extends A { } return new B().a").equals("7");
		code_v2_("class A { a = 7 } class B extends A { } return new B()['a']").equals("7");
		code_v2_("class A { a = 7 } class B extends A { } return new B()['a']++").equals("7");

		section("Inheritance static fields");
		code_v2_("class A { static a = 7 } class B extends A { } return B.a").equals("7");
		code_v2_("class A { static a = 7 } class B extends A { } return B['a']").equals("7");
		code_v2_("class A { static a = 7 } class B extends A { } return B['a']++").equals("7");

		section("Inheritance static method");
		code_v2_("class A { static m() { return 12 } } class B extends A { static n() { return class.m() } } return B.n()").equals("12");

		section("Constructor as function");
		code_v2_("class A { x constructor(x) { this.x = x } } var f = A var o = {c: f} return o.c('a')").equals("A {x: \"a\"}");
		code_v2_4("class A { x constructor(x) { this.x = x } } var a = [1, 2, 3, 4] return arrayMap(a, A)").equals("[A {x: 1}, A {x: 2}, A {x: 3}, A {x: 4}]");

		section("Access levels: static methods");
		code_v2_("class A { static m() { return 10 } } return A.m()").equals("10");
		code_v2_("class A { public static m() { return 10 } } return A.m()").equals("10");
		code_v2_("class A { protected static m() { return 10 } } return A.m()").error(Error.PROTECTED_STATIC_METHOD);
		code_v2_("class A { private static m() { return 10 } } return A.m()").error(Error.PRIVATE_STATIC_METHOD);
		code_v2_("class A { public static m() { return 10 } } class B extends A {} return B.m()").equals("10");
		code_v2_("class A { protected static m() { return 10 } } class B extends A {} return B.m()").error(Error.PROTECTED_STATIC_METHOD);
		code_v2_("class A { private static m() { return 10 } } class B extends A {} return B.m()").error(Error.PRIVATE_STATIC_METHOD);
		// Implicit static call inside a subclass: private from parent must be rejected, protected must be allowed
		code_v2_("class A { protected static m() { return 10 } } class B extends A { static n() { return m() } } return B.n()").equals("10");
		code_v2_("class A { private static m() { return 10 } } class B extends A { static n() { return m() } } return B.n()").error(Error.PRIVATE_STATIC_METHOD);
		code_v2_("class A { private static m() { return 10 } static n() { return m() } } return A.n()").equals("10");

		section("Initialization of fields");
		code_v2_("class A { x = [1, 2, 3] } var a = new A() return a.x").equals("[1, 2, 3]");
		code_v2_4("class A { x = [1, 2, 3] } var a = new A() push(a.x, 4) var b = new A() return b.x").equals("[1, 2, 3]");
		code_v2_("class B { y = 10 } class A { x = new B() } var a = new A() return a.x").equals("B {y: 10}");
		code_v2_("class B { y = 10 } class A { x = new B() } var a = new A() return a.x.y").equals("10");
		code_v2_("class B { y = 10 } class A { static x = new B() } return A.x").equals("B {y: 10}");

		section("Initialization of static fields");
		code_v2_4("class A { public static x = arrayMap([1, 3, 5], function(y) { return y ** 3 }) } return A.x").equals("[1, 27, 125]");
		code_v2_4("class A { static x = arrayMap([1, 3, 5], function(y) { return y ** 3 }) } return A.x").equals("[1, 27, 125]");
		code_v2_3("class Map { public static obstacles = toUpper('hello') } return Map.obstacles").equals("\"HELLO\"");
		code_v4("class Map { public static obstacles = toUpper('hello') } return Map.obstacles").error(Error.VARIABLE_NAME_UNAVAILABLE);

		section("Method is a system method");
		code_v2_4("class A { sqrt() { return sqrt(25) } }").equals("null");
		code_v2("return sqrt(25, 12)").error(Error.NONE);
		code_v3_4("return sqrt(25, 12)").error(Error.INVALID_PARAMETER_COUNT);
		code_v2_("class A {} return new A().sqrt()").equals("null");
		code_v2_4("class A { sqrt() { return sqrt(25) } } return new A().sqrt()").equals("5.0");
		code_v2_4("class A { sqrt() { return sqrt(10, 15) } sqrt(x, y) { return sqrt(x + y) } } return new A().sqrt()").equals("5.0");

		section("Static method is a system method");
		code_v2_4("class A { static sqrt() { return sqrt(25) } }").equals("null");
		code_v2_("class A {} return new A().sqrt()").equals("null");
		code_v2_4("class A { static sqrt() { return sqrt(25) } } return A.sqrt()").equals("5.0");
		code_v2_4("class A { static sqrt() { return sqrt(10, 15) } static sqrt(x, y) { return sqrt(x + y) } } return A.sqrt()").equals("5.0");

		section("Method as value");
		code_v2_("class A { x = 12 m() { return x } } var o = new A() var r = [A.m] return r[0](o)").equals("12");
		code_v2_("class A { m() { return 12 } } var o = new A() var r = {x: A.m} return r.x(o)").equals("12");
		code_v2_("class A { m() { return 12 } } var o = new A() var r = [A.m] var m = r[0] return m(o)").equals("12");
		code_v2_("class A { m() { return [1, 2, 3] } } var o = new A() var r = [A.m] var m = r[0] return m(o)").equals("[1, 2, 3]");
		code_v2_("class A { m(x, y) { return x * y } } class B { x = A.m } return new B().x(new A(), 5, 12)").equals("60");
		code_v2_("class A { m(x, y) { return x * y } } var f = A.m return f(new A(), 5, 12)").equals("60");
		code_v2_("class A { m(x, y) { return x * y } } var f = A.m return f(new A(), 5)").equals("null");

		// Méthode LIÉE : prise sur un OBJET, `o.m` capture son receveur et s'appelle avec les
		// seuls arguments de la méthode. La forme non liée reste celle de la CLASSE.
		code_v2_("class A { m(x, y) { return x * y } } var f = new A().m return f(5, 12)").equals("60");
		code_v2_("class A { x = 12 m() { return x } } var o = new A() var f = o.m return f()").equals("12");
		code_v2_("class A { x = 12 m() { return x } } var o = new A() return o['m']()").equals("12");
		code_v2_("class A { x = 12 m() { return x } } var o = new A() var r = {f: o.m} return r.f()").equals("12");
		// Le receveur est bien celui de l'accès, pas le dernier objet créé
		code_v2_("class A { x constructor(v) { x = v } m() { return x } } var f = new A(1).m var g = new A(2).m return [f(), g()]").equals("[1, 2]");
		// Méthode héritée : la référence remonte la hiérarchie (UNKNOWN_FIELD auparavant)
		code_v2_("class A { m(x) { return x * 2 } } class B extends A {} var f = new B().m return f(21)").equals("42");
		// Depuis une AUTRE classe : le receveur était ignoré, la méthode était cherchée dans
		// la classe courante et l'accès valait null
		code_v2_("class A { m() { return 12 } } class B { run(a) { var f = a.m return f() } } return new B().run(new A())").equals("12");
		// `this.m` est lié à `this`
		code_v2_("class A { x = 7 m() { return x } run() { var f = this.m return f() } } return new A().run()").equals("7");
		// Passage à une fonction d'ordre supérieur, et à un paramètre de type Function
		code_v2_4("class A { twice(x) { return x * 2 } } var o = new A() return arrayMap([1, 2, 3], o.twice)").equals("[2, 4, 6]");
		code_v2_("class A { boolean los(integer a, integer b) { return a < b } } function test(Function<integer, integer => boolean> f) { return f(5, 6) } return test(new A().los)").equals("true");
		code_strict_v2_("class A { boolean los(integer a, integer b) { return a < b } } function test(Function<integer, integer => boolean> f) { return f(5, 6) } return test(new A().los)").equals("true");
		// Une méthode liée reste nommée comme la méthode
		code_v2_("class A { m() {} } return string(new A().m)").equals("\"#Function A.m\"");
		// Forme non liée d'une méthode héritée : `B.m` était refusé à la compilation
		code_v2_("class A { m(x) { return x * 2 } } class B extends A {} var f = B.m return f(new B(), 21)").equals("42");
		code_v2_("class A { x constructor() { this.x = this.m } m() {} } return new A().x").equals("#Function A.m");
		code_v2_("class A { m() {} } return string(A.m)").equals("\"#Function A.m\"");
		code_v2_("class A { static s() {} } return string(A.s)").equals("\"#Function A.s\"");

		// Chaque accès `o.m` crée une nouvelle méthode liée, mais c'est la même VALEUR : même
		// méthode sur le même objet. Un Set, une Map ou `==` doivent la retrouver.
		code_v4("class A { m() {} } Set<Function> set; A a = new A(); setPut(set, a.m); setPut(set, a.m); var n = setSize(set); setRemove(set, a.m); return [n, setSize(set)]").equals("[1, 0]");
		code_strict_v4("class A { m() {} } Set<Function> set; A a = new A(); setPut(set, a.m); setPut(set, a.m); var n = setSize(set); setRemove(set, a.m); return [n, setSize(set)]").equals("[1, 0]");
		code_v4("class A { m() {} } var a = new A() var m = [:] m[a.m] = 1 m[a.m] = 2 return [mapSize(m), m[a.m]]").equals("[1, 2]");
		code_v2_("class A { m() {} } var a = new A() return [a.m == a.m, a.m != a.m, a.m == a['m']]").equals("[true, false, true]");
		code_v2_4("class A { m() {} } var a = new A() return [inArray([a.m], a.m), search([12, a.m], a.m)]").equals("[true, 1]");
		code_v2_("class A { m() {} run() { return this.m == this.m } } return new A().run()").equals("true");
		code_v2_("class A { m() {} } class B extends A {} var b = new B() return b.m == b.m").equals("true");
		code_strict_v4_("class A { m() {} } A a = new A() Function f = a.m Function g = a.m return f == g").equals("true");
		// Un autre objet, une autre méthode ou la forme non liée restent des valeurs différentes
		code_v2_("class A { m() {} n() {} } var a = new A() var b = new A() return [a.m == b.m, a.m == a.n, a.m == A.m]").equals("[false, false, false]");
		code_v4("class A { m() {} } var s = <> setPut(s, new A().m) setPut(s, new A().m) return setSize(s)").equals("2");

		section("Assign to method");
		code_v2_("class A { m() {} } A.m = 12").error(Error.CANT_ASSIGN_VALUE);

		section("Static method as value");
		code_v2_("class A { static m() { return 12 } } var r = [A.m] return r[0]()").equals("12");
		code_v2_("class A { static m() { return 12 } } var r = {x: A.m} return r.x()").equals("12");
		code_v2_("class A { static m() { return 12 } } var r = [A.m] var m = r[0] return m()").equals("12");
		code_v2_("class A { static m() { return [1, 2, 3] } } var r = [A.m] var m = r[0] return m()").equals("[1, 2, 3]");
		code_v2_("class a { static method() { return '42' } } class b { toto constructor() { this.toto = a.method } } return new b().toto()").equals("\"42\"");
		code_v2_("class a { static method() { return '42' } } class b { toto constructor() { this.toto = a.method } } var o = new b() return o.toto()").equals("\"42\"");
		code_v2_("class a { static method() { return '42' } } class b { toto constructor() { this.toto = a.method } m() { return this.toto() } } var o = new b() return o.m()").equals("\"42\"");
		code_v2_("class Test { private static method_1() { return 4 } private static method_2() { return 9 } public static array = [1: Test.method_1, 2: Test.method_2] } return [Test.array[1](), Test.array[2]()]").equals("[4, 9]");
		code_v2_3("class Test { private static method_1() { return 4 } private static method_2() { return 9 } public static array = [1: Test.method_1, 2: Test.method_2] } return arrayMap(Test.array, function(x) { return x() })").equals("[1 : 4, 2 : 9]");
		code_v4("class Test { private static method_1() { return 4 } private static method_2() { return 9 } public static map = [1: Test.method_1, 2: Test.method_2] } return mapMap(Test.map, function(x) { return x() })").equals("[1 : 4, 2 : 9]");
		code_v2_("class A { a a() { return 12 } } return new A().a()").equals("12");
		code_v2_("class A { static m(v) { return v } } var f = A.m return [A.m(5), A['m'](6), f(7)]").equals("[5, 6, 7]");

		section("Return of field");
		code_v2_3("class R { f = [] m(k, r) { return this.f[k] = r } } var x = new R() return x.m(1, 2)").equals("2");
		code_v4_("class R { f = [:] m(k, r) { return this.f[k] = r } } var x = new R() return x.m(1, 2)").equals("2");
		code_v2_3("class R { private f = [] m(k, r) { return this.f[k] = r } } var x = new R() return x.m(1, 'hello')").equals("\"hello\"");
		code_v4_("class R { private f = [:] m(k, r) { return this.f[k] = r } } var x = new R() return x.m(1, 'hello')").equals("\"hello\"");

		section("Constant in static field");
		code_v2_("class A { static bulbsNameChip = ['puny_bulb': PI] } return A.bulbsNameChip").equals("[\"puny_bulb\" : 3.141592653589793]");

		section("Field access in lambda");
		code_v2_("class A { x = 5 m() { return (-> this.x)() } } return new A().m()").equals("5");
		code_v2_("class A { x = 5 m() { return (-> this.x = 7)() } } return new A().m()").equals("7");
		code_v2_("class A { x = 5 m() { return (-> n(this))() } n(p) { return p.x } } return A().m()").equals("5");

		section("Misc");
		code_v2_("class A { static x() {} static m(item) { return x == item } } return A.m(12)").equals("false");
		code_v2_("class A { static x() {} static m(item) { return x == item } } return A.m(A.x)").equals("true");
		code_v2_("class A { static f(x) { x = 2 var g = function() { f(x) } } }").equals("null");
		code_v2_("class A { f(x) { x = 2 var g = function() { f(x) } } }").equals("null");
		code_v2_("class A { f(x) {} constructor(x) { x = 2 var g = function() { f(x) } } }").equals("null");
		code_v2_("return null.toto()").warning(Error.CLASS_MEMBER_DOES_NOT_EXIST);
		code_strict_v2_("return null.toto()").error(Error.CLASS_MEMBER_DOES_NOT_EXIST);
		code_v2_("class A { a = 12 public clone() { return clone(a, 2) }} return new A().clone()").equals("12");
		code_v2_("class A {} Class clazz = A return clazz()").equals("A {}");
		code_v2_("class C { private static void parse() {} static apply() { parse() } } C.apply()").equals("null");

		section("Field in method and in function");
		code_v2_("class A { f = 155 m() { return (=> f)() } } return new A().m()").equals("155");
		code_v2_("class A { f = 155 m() { return (=> f = 22)() } } return new A().m()").equals("22");
		code_v2_("class A { f = 155 m() { return (=> f++)() } } return new A().m()").equals("155");
		code_v2_("class A { f = 155 m() { return (=> ++f)() } } return new A().m()").equals("156");
		code_v2_("class A { f = 155 m() { return (=> f--)() } } return new A().m()").equals("155");
		code_v2_("class A { f = 155 m() { return (=> --f)() } } return new A().m()").equals("154");
		code_v2_("class A { f = 155 m() { return (=> f += 2)() } } return new A().m()").equals("157");
		code_v2_("class A { f = 155 m() { return (=> f -= 2)() } } return new A().m()").equals("153");
		code_v2_("class A { f = 155 m() { return (=> f *= 2)() } } return new A().m()").equals("310");
		code_v2_("class A { f = 155 m() { return (=> f /= 2)() } } return new A().m()").equals("77.5");
		code_v2_("class A { f = 155 m() { return (=> f \\= 2)() } } return new A().m()").equals("77");
		code_v2_("class A { f = 155 m() { return (=> f %= 2)() } } return new A().m()").equals("1");
		code_v2_("class A { f = 155 m() { return (=> f **= 2)() } } return new A().m()").equals("24025");
		code_v2_("class A { f = 155 m() { return (=> f &= 2)() } } return new A().m()").equals("2");
		code_v2_("class A { f = 155 m() { return (=> f |= 2)() } } return new A().m()").equals("155");
		code_v2_("class A { f = 155 m() { return (=> f ^= 2)() } } return new A().m()").equals("153");
		code_v2_("class A { f = 155 m() { return (=> f <<= 2)() } } return new A().m()").equals("620");
		code_v2_("class A { f = 155 m() { return (=> f >>= 2)() } } return new A().m()").equals("38");
		code_v2_("class A { f = 155 m() { return (=> f >>>= 2)() } } return new A().m()").equals("38");

		section("Types : field operators (field op y)");
		code_v2_("class A { integer x = 10 m() { return x++ } } return new A().m()").equals("10");
		code_v2_("class A { integer x = 10 m() { return ++x } } return new A().m()").equals("11");
		code_v2_("class A { integer x = 10 m() { return x-- } } return new A().m()").equals("10");
		code_v2_("class A { integer x = 10 m() { return --x } } return new A().m()").equals("9");
		code_v2_("class A { integer x = 10 m(y) { x = y return this } } return new A().m(50)").equals("A {x: 50}");
		code_v2_("class A { integer x = 10 m(y) { x += y return this } } return new A().m(50)").equals("A {x: 60}");
		code_v2_("class A { integer x = 10 m(y) { x -= y return this } } return new A().m(50)").equals("A {x: -40}");
		code_v2_("class A { integer x = 10 m(y) { x *= y return this } } return new A().m(50)").equals("A {x: 500}");
		code_v2_("class A { real x = 10 m(y) { x /= y return this } } return new A().m(4)").equals("A {x: 2.5}");
		code_v2_("class A { integer x = 10 m(y) { x \\= y return this } } return new A().m(3)").equals("A {x: 3}");
		code_v2_("class A { integer x = 10 m(y) { x %= y return this } } return new A().m(4)").equals("A {x: 2}");
		code_v2_("class A { integer x = 10 m(y) { x **= y return this } } return new A().m(3)").equals("A {x: 1000}");
		code_v2_("class A { integer x = 155 m(y) { x &= y return this } } return new A().m(2)").equals("A {x: 2}");
		code_v2_("class A { integer x = 155 m(y) { x |= y return this } } return new A().m(2)").equals("A {x: 155}");
		code_v2_("class A { integer x = 155 m(y) { x ^= y return this } } return new A().m(2)").equals("A {x: 153}");
		code_v2_("class A { integer x = 155 m(y) { x <<= y return this } } return new A().m(2)").equals("A {x: 620}");
		code_v2_("class A { integer x = 155 m(y) { x >>= y return this } } return new A().m(2)").equals("A {x: 38}");
		code_v2_("class A { integer x = 155 m(y) { x >>>= y return this } } return new A().m(2)").equals("A {x: 38}");

		section("Types : field operators (this.field op y)");
		code_v2_("class A { integer x = 10 m() { return this.x++ } } return new A().m()").equals("10");
		code_v2_("class A { integer x = 10 m() { return ++this.x } } return new A().m()").equals("11");
		code_v2_("class A { integer x = 10 m() { return this.x-- } } return new A().m()").equals("10");
		code_v2_("class A { integer x = 10 m() { return --this.x } } return new A().m()").equals("9");
		code_v2_("class A { integer x = 10 m(y) { this.x = y return this } } return new A().m(50)").equals("A {x: 50}");
		code_v2_("class A { integer x = 10 m(y) { this.x += y return this } } return new A().m(50)").equals("A {x: 60}");
		code_v2_("class A { integer x = 10 m(y) { this.x -= y return this } } return new A().m(50)").equals("A {x: -40}");
		code_v2_("class A { integer x = 10 m(y) { this.x *= y return this } } return new A().m(50)").equals("A {x: 500}");
		code_v2_("class A { real x = 10 m(y) { this.x /= y return this } } return new A().m(4)").equals("A {x: 2.5}");
		code_v2_("class A { integer x = 10 m(y) { this.x \\= y return this } } return new A().m(3)").equals("A {x: 3}");
		code_v2_("class A { integer x = 10 m(y) { this.x %= y return this } } return new A().m(4)").equals("A {x: 2}");
		code_v2_("class A { integer x = 10 m(y) { this.x **= y return this } } return new A().m(3)").equals("A {x: 1000}");
		code_v2_("class A { integer x = 155 m(y) { this.x &= y return this } } return new A().m(2)").equals("A {x: 2}");
		code_v2_("class A { integer x = 155 m(y) { this.x |= y return this } } return new A().m(2)").equals("A {x: 155}");
		code_v2_("class A { integer x = 155 m(y) { this.x ^= y return this } } return new A().m(2)").equals("A {x: 153}");
		code_v2_("class A { integer x = 155 m(y) { this.x <<= y return this } } return new A().m(2)").equals("A {x: 620}");
		code_v2_("class A { integer x = 155 m(y) { this.x >>= y return this } } return new A().m(2)").equals("A {x: 38}");
		code_v2_("class A { integer x = 155 m(y) { this.x >>>= y return this } } return new A().m(2)").equals("A {x: 38}");

		section("Base classes");
		code_v3_("return Value").equals("<class Value>");
		code_v3_("return Null").equals("<class Null>");
		code_v3_("return Number").equals("<class Number>");
		code_v3_("return Integer").equals("<class Integer>");
		code_v3_("return Real").equals("<class Real>");
		code_v3_("return String").equals("<class String>");
		code_v3_("return Array").equals("<class Array>");
		code_v3_("return Object").equals("<class Object>");
		code_v3_("return Function").equals("<class Function>");
		code_v3_("return Class").equals("<class Class>");
		code_v3_("return JSON").equals("<class JSON>");
		code_v3_("return System").equals("<class System>");

		code_v2("return Array").error(Error.UNKNOWN_VARIABLE_OR_FUNCTION);
		code_v2("class Array {} return Array").equals("<class Array>");

		section(".class");
		code_v2_("return null.class").equals("<class Null>");
		code_v2_("return true.class").equals("<class Boolean>");
		code_v2_("return (12).class").equals("<class Integer>");
		code_v2_("return (12.5).class").equals("<class Real>");
		code_v2_("return 'salut'.class").equals("<class String>");
		code_v2_("return [].class").equals("<class Array>");
		code_v2_("return {}.class").equals("<class Object>");
		code_v2_("return (function() {}).class").equals("<class Function>");
		code_v2_("class A {} return A.class").equals("<class Class>");
		code_v2_("class A {} return new A().class").equals("<class A>");
		code_v2_("class A { m() { return this.class.name } } return new A().m()").equals("\"A\"");

		section("Class.class");
		code_v2_("class A { class }").error(Error.VARIABLE_NAME_EXPECTED);
		code_v2_("class A { class() {} }").error(Error.VARIABLE_NAME_EXPECTED);
		code_v2_("class A { } return new A().class").equals("<class A>");
		code_v2_("class A { } return A.class").equals("<class Class>");

		section("Class.super");
		code_v2_("class A { super }").error(Error.VARIABLE_NAME_EXPECTED);
		code_v2_("class A { super() {} }").error(Error.VARIABLE_NAME_EXPECTED);
		// Le mot-clé function n'introduit pas une méthode
		code_v2_("class A { function fct() {} } return 1").compileError(Error.VARIABLE_NAME_EXPECTED);
		code_v2_("class A { function fct() {} } function blabla() {} return 1").compileError(Error.VARIABLE_NAME_EXPECTED);
		code_v2_("class A { } class B extends A {} return B.super").equals("<class A>");
		code_v2_("class A { } class B extends A {} return B.super.name").equals("\"A\"");
		code_v2_("class A { } class B extends A {} return new B().class.super.name").equals("\"A\"");
		code_v2_("class A { } return A.class.super").equals("<class Value>");

		section("Class.name");
		code_v2_("class A { static name }").error(Error.NONE);
		code_v2_("class A { static name() {} }").error(Error.NONE);
		code_v2_("class A {} return A.name").equals("\"A\"");
		code_v2_("class A {} return new A().class.name").equals("\"A\"");
		code_v2_("class A { } A.name = 'toto'").error(Error.CANNOT_ASSIGN_FINAL_FIELD);

		section("Class.fields");
		code_v2_("class A { static fields }").error(Error.NONE);
		code_v2_("class A { } return A.fields").equals("[]");
		code_v2_("class A { x y z } return A.fields").equals("[\"x\", \"y\", \"z\"]");
		code_v2_("class A { z y x } return A.fields").equals("[\"z\", \"y\", \"x\"]");
		code_v2_("class A { a b c static d m() {} n() {} o() {} } return A.fields").equals("[\"a\", \"b\", \"c\"]");
		code_v2_("class A { } A.fields = [1, 2]").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v3_("return Array.fields").equals("[]");
		code_v3_("return Integer.fields").equals("[]");

		section("Class.staticFields");
		code_v2_("class A { static staticFields }").error(Error.NONE);
		code_v2_("class A { } return A.staticFields").equals("[]");
		code_v2_("class A { static x static y static z } return A.staticFields").equals("[\"x\", \"y\", \"z\"]");
		code_v2_("class A { static z static y static x } return A.staticFields").equals("[\"z\", \"y\", \"x\"]");
		code_v2_("class A { static a static b c d m() {} n() {} o() {} } return A.staticFields").equals("[\"a\", \"b\"]");
		code_v2_("class A { } A.staticFields = 'toto'").error(Error.CANNOT_ASSIGN_FINAL_FIELD);

		section("Class.methods");
		code_v2_("class A { static methods }").error(Error.NONE);
		code_v2_4("class A { a() {} b() {} static c() {} } return arraySort(A.methods)").equals("[\"a\", \"b\"]");
		code_v2_("class A { } A.methods = 'toto'").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v3_("return Array.methods").equals("[]");
		code_v3_("return Integer.methods").equals("[]");
		code_v2_4("class B { a() {} } class A extends B { b() {} } return arraySort(A.methods)").equals("[\"a\", \"b\"]");
		code_v2_4("class B { a() {} } class A extends B { b() {} b(x) {} } return arraySort(A.methods)").equals("[\"a\", \"b\", \"b\"]");

		section("Class.staticMethods");
		code_v2_("class A { static staticMethods }").error(Error.NONE);
		code_v2_("class A { a() {} b() {} static c() {} static d() {} } return A.staticMethods").equals("[\"c\", \"d\"]");
		code_v2_("class A { } A.staticMethods = 'toto'").error(Error.CANNOT_ASSIGN_FINAL_FIELD);
		code_v2_4("class B { static a() {} } class A extends B { static b() {} } return arraySort(A.staticMethods)").equals("[\"a\", \"b\"]");
		code_v2_4("class B { static a() {} } class A extends B { static b() {} static b(x) {} } return arraySort(A.staticMethods)").equals("[\"a\", \"b\", \"b\"]");

		section("Object.string()");
		code_v2_("return string({x: 1, y: 2, z: 3})").equals("\"{x: 1, y: 2, z: 3}\"");
		code_v2_("return string({z: 1, y: 2, x: 3})").equals("\"{z: 1, y: 2, x: 3}\"");
		code_v2_("class A { z = 1 y = 2 x = 3 } return string(new A())").equals("\"A {z: 1, y: 2, x: 3}\"");
		code_v2_("class A { x = 1 y = 2 z = 3 } return string(new A())").equals("\"A {x: 1, y: 2, z: 3}\"");

		/*
		* Operators
		*/
		section("Object.operator !");
		code_v2_("return !{}").equals("true");
		code_v2_("return !{a: 32}").equals("false");

		section("Object.operator | |");
		// code_v11("var a = {a: 32, b: 'toto', c: false}; return |a|").equals("3");

		section("Object.operator in ()");
		// Teste les champs, comme `in` teste les clés d'une map
		code_v2_("return 'x' in {x: 5, y: 'yo'}").equals("true");
		code_v2_("return 'z' in {x: 5, y: 'yo'}").equals("false");
		code_v2_("return 12 in {x: 5, y: 12}").equals("false");
		code_v2_("return 1 in {a: 1}").equals("false");
		code_v2_("return null in {a: 1}").equals("false");
		code_v2_("return 'x' in {x: null}").equals("true");
		code_v2_("return 'class' in {a: 1}").equals("false");
		code_v2_("var k = 'b' return k in {a: 1, b: 2}").equals("true");
		code_v2_("var o = {a: {b: 1}} return ['b' in o.a, 'a' in o.a]").equals("[true, false]");
		code_v2_("return 'z' not in {x: 5}").equals("true");
		code_v2_("return 'x' not in {x: 5}").equals("false");
		code_v2_("return 'x' in {}").equals("false");
		// Instances de classe : les champs publics seulement, lisibles de l'extérieur sans erreur
		code_v2_("class A { x y } var a = new A() return ['x' in a, 'y' in a, 'z' in a]").equals("[true, true, false]");
		code_v2_("class A { private x public y } var a = new A() return ['x' in a, 'y' in a]").equals("[false, true]");
		code_v2_("class A { protected x } return 'x' in new A()").equals("false");
		code_v2_("class A { x m() {} } var a = new A() return ['m' in a, 'class' in a]").equals("[false, false]");
		code_v2_("class B { x } class A extends B { y } var a = new A() return ['x' in a, 'y' in a]").equals("[true, true]");
		code_v2_("class A { x } return 'x' not in new A()").equals("false");
		// Dans une méthode, le code généré vit dans la classe de l'objet : aucune de ses méthodes ne doit masquer operatorIn
		code_v2_("class A { x m(c) { return [1 in c, 'x' in this, 'y' in c] } } return new A().m([1, 2])").equals("[true, true, false]");
		code_v4_("class A { integer x = 1 } A a = new A() return 'x' in a").equals("true");
		code_v4_("class A { private integer x = 1 } A a = new A() return 'x' in a").equals("false");

		section("Object.operator . ()");
		code_v2_("return { v: 12 }.v").equals("12");
		code_v2_("var a = {b: 12, c: 5} return a.b").equals("12");
		code_v2_("var a = {v: 5} return a.v = 12").equals("12");
		code_v2_("var a = {v: 5} a.v = 12 return a").equals("{v: 12}");
		code_v2_("var a = {v: 5} return a.v = 'salut'").equals("\"salut\"");
		code_v2_("var a = {v: 5} a.v = 'salut' return a").equals("{v: \"salut\"}");
		code_v2_("var a = {b: 12} return a.b += 10").equals("22");
		code_v2_("var a = {b: 12} return a.b -= 10").equals("2");
		code_v2_("var a = {b: 12} return a.b *= 10").equals("120");
		code_v2_("var a = {b: 12} return a.b /= 10").almost(1.2);
		code_v2_("var a = {b: 12} return a.b %= 10").equals("2");
		code_v2_("var o = {} o.new_val = 12 return o").equals("{new_val: 12}");
		code_v2_("var o = {a: 'a'} o.b = 'b' return o").equals("{a: \"a\", b: \"b\"}");
		// DISABLED_code("Object.readonly.v = 5").exception(ls::vm::Exception::CANT_MODIFY_READONLY_OBJECT);
		// code_v11("var o = [{}, ''][0] return o.values").equals("<function>");
		code_v2_("var pq = [{p: 22, v: 55}] return pq[0].p").equals("22");
		code_v2_("var pq = [{p: 22, v: 55}] var o = pq[0] return o.v").equals("55");

		section("Object.operator ==");
		code_v2_("class A {} return {} == new A").equals("false");
		code_v2_("class A { }; class B { }; return new A() == new B();").equals("false");
		code_v2_("class A {} return new A == new A").equals("false");
		code_v2_("return {a: 2} == {}").equals("false");
		code_v2_("return {a: 2} == {a: 1}").equals("false");
		code_v2_("return {a: 2} == {b: 2}").equals("false");
		code_v2_("return {a: 2} == {a: 2}").equals("false");

		section("Object.operator <");
		// code("return {} < {}").equals("false");
		// code("return {a: 2} < {a: 3}").equals("true");
		// code("return {a: 2} < {a: 1}").equals("false");
		// code("return {a: 'b'} < {a: 'c'}").equals("true");
		// code("return {a: 'b'} < {a: 'a'}").equals("false");
		// code("return {b: 2} < {c: 2}").equals("true");
		// code("return {b: 2} < {a: 2}").equals("false");
		// code("return {a: 1} < {a: 1, b: 2}").equals("true");
		// code("return {a: 1, b: 2} < {a: 1}").equals("false");
		// code("return {a: 0, b: 2} < {a: 1}").equals("true");
		// code("class A {} class B {} return new A < new B").equals("true");
		// code("class A {} class B {} return new B < new A").equals("false");
		// code("class A {} return {} < new A").equals("true");
		// code("class A {} return new A < {}").equals("false");

		section("Operator instanceof");
		code_v3_("return null instanceof Null").equals("true");
		code_v3_("return true instanceof Boolean").equals("true");
		code_v3_("return false instanceof Boolean").equals("true");
		code_v3_("return 12 instanceof Integer").equals("true");
		code_v3_("return 12 instanceof Real").equals("true");
		code_v3_("return 12.5 instanceof Integer").equals("false");
		code_v3_("return 'hello' instanceof String").equals("true");
		code_v3_("return [] instanceof Array").equals("true");
		code_v3_("return {} instanceof Object").equals("true");
		code_v3_("return Number instanceof Class").equals("true");
		code_v3_("return function() {} instanceof Function").equals("true");

		// instanceof Class with narrowing (accessing .name after check)
		code_v3_("class A {} var x = A if (x instanceof Class) { return x.name } return ''").equals("\"A\"");
		code_v3_("var x = Number if (x instanceof Class) { return x.name } return ''").equals("\"Number\"");
		code_v3_("function getName(any location) { if (location instanceof Class) { return location.name } return '' } return getName(Number)").equals("\"Number\"");

		section("Operator + with an object");
		code_v2_("class A {} var x x += new A() return x").equals("0");

		/*
		* Iteration
		*/
		// code("var s = '' for v in {a: 5, b: 'hello'} { s += v } s").error(ls::Error::Type::VALUE_NOT_ITERABLE, {"{a: 5, b: 'hello'}", env.tmp_object->to_string()}); // TODO .equals("'5hello'");

		/*
		* Methods
		*/
		section("Object.keys()");
		code_v3_("return {}.keys()").equals("[]");
		code_v3_("return {a: 5, b: 'toto', c: true, d: function() { return 5 } }.keys()").equals("[\"a\", \"b\", \"c\", \"d\"]");
		code_v3_("class A { x y z } return new A().keys()").equals("[\"x\", \"y\", \"z\"]");
		code_v3_("class A { z y x } return new A().keys()").equals("[\"z\", \"y\", \"x\"]");
		code_v3_("return 'x' in {x: 5, y: 'yo'}.keys()").equals("true");
		code_v3_("return 'x' in {a: 5, y: 'yo'}.keys()").equals("false");

		section("Object.values()");
		code_v3_("return {}.values()").equals("[]");
		code_v3_("return {a: 1}.values()").equals("[1]");
		code_v3_("return {a: 1, b: 1}.values()").equals("[1, 1]");
		code_v3_("return {a: 5, b: 'toto', c: true, d: function() { return 5 } }.values()").equals("[5, \"toto\", true, #Anonymous Function]");
		code_v3_("return {c: 5, a: 'toto', d: true, b: function() { return 5 } }.values()").equals("[5, \"toto\", true, #Anonymous Function]");
		code_v3_4("return count({a: 1, b: 1}.values())").equals("2");

		section("Object.isTrue()");
		code_v2_("if ({x: 12}) { return 5 } else { return 12 }").equals("5");
		code_v2_("if ({}) { return 5 } else { return 12 }").equals("12");

		section("Object.clone()");
		code_v2_("var a = {v: 12} return [a]").equals("[{v: 12}]");
		code_v2_("class A { public x public y } var a = new A() a.x = 10 a.y = 15 return clone(a)").equals("A {x: 10, y: 15}");
		code_v2_("class A { public x public y } var a = new A() a.x = 10 a.y = 15 var b = clone(a) b.x++ return a").equals("A {x: 10, y: 15}");
		code_v2_("class A { private x = 10 private y = 15 } class B extends A { private z = 20 } var b = new B() return clone(b)").equals("B {x: 10, y: 15, z: 20}");

		section("Object.map()");
		// code("return {}.map(x -> x + 1)").equals("{}");
		// code("return {x: 12, y: 5}.map(x -> x + 1)").equals("{x: 13, y: 6}");
		// code("return {x: 'a', y: 'b'}.map(x -> x + ' !')").equals("{x: 'a !', y: 'b !'}");

		section("equals() method");
		code_v2_("class A { equals(x) { return this == x } } var a = new A() return a.equals(a)").equals("true");

		section("string() method");
		code_v2_("class A { string() { return 'test' } } return new A()").equals("test");
	}

	@Test
	public void testFieldConversion() {

		code_v2_("class A { real? x = null m() { this.x = 5 } } var a = new A() a.m() a.x").debug().equals("5.0");
		code_v2_("class A { integer? x = null m() { x = 5.5 } } var a = new A() a.m() a.x").debug().equals("5");

		// Un champ boolean renvoyé là où un type référence est attendu : la conversion est
		// incompatible (warning non strict) mais NE DOIT PAS générer du Java non compilable
		// (crash worker COMPILE_JAVA). Elle doit rester une erreur runtime propre (#11741953).
		code_v2_("class T { public boolean b = true } class C { public T build() { return new T() } } class S { public T foo(C c) { return c.build().b } } var s = new S() return s.foo(new C())").equals("null");

		// Même famille avec une valeur non primitive (Long) assignée à un champ typé classe
		// nullable : `(u_Entity) (Long)` est un cast Java invalide entre classes sans lien
		// (crash worker COMPILE_JAVA, rapport #11806855). Doit rester une erreur runtime propre.
		code_v4_("class A {} class B { public A? a  m(integer? v) { this.a = v } } var b = new B() b.m(5) return b.a").equals("null");
	}
}
