package test;


import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;

import leekscript.common.Error;

@ExtendWith(SummaryExtension.class)
public class TestGlobals extends TestCommon {


		@Test
	public void testShadowing() throws Exception {
		section("Variable shadowing");
		// En v5, une variable locale peut masquer une FONCTION ou une GLOBALE homonyme ; erreur dure en v1-4.
		code_v5("function foo() { return 1 } if (true) { var foo = 2 return foo } return 0").equals("2");
		code_v2_4("function foo() { return 1 } if (true) { var foo = 2 return foo } return 0").error(Error.VARIABLE_NAME_UNAVAILABLE);
		code_v5("global g = 1 if (true) { var g = 2 return g } return 0").equals("2");
		code_v2_4("global g = 1 if (true) { var g = 2 return g } return 0").error(Error.VARIABLE_NAME_UNAVAILABLE);
		// Masquage au niveau top-level également
		code_v5("function foo() { return 1 } var foo = 2 return foo").equals("2");
		code_v2_4("function foo() { return 1 } var foo = 2 return foo").error(Error.VARIABLE_NAME_UNAVAILABLE);
		code_v5("global g = 5 var g = 2 return g").equals("2");
		// L'itérateur d'un `for … in` suit la même règle que `var` : il masque une fonction ou une globale en v5
		code_v5("function item() { return 1 } var s = 0 for (var item in [1, 2]) { s += item } return s").equals("3");
		code_v2_4("function item() { return 1 } var s = 0 for (var item in [1, 2]) { s += item } return s").error(Error.VARIABLE_NAME_UNAVAILABLE);
		code_v5("function k() { return 1 } function v() { return 1 } var s = 0 for (var k : var v in [10, 20]) { s += k + v } return s").equals("31");
		code_v2_4("function k() { return 1 } var s = 0 for (var k : var v in [10, 20]) { s += k + v } return s").error(Error.VARIABLE_NAME_UNAVAILABLE);
		code_v5("global g = 1 var s = 0 for (var g in [1, 2]) { s += g } return s").error(Error.VARIABLE_NAME_UNAVAILABLE);
		code_v5("var item = 0 for (var item in [1, 2]) {} return item").error(Error.VARIABLE_NAME_UNAVAILABLE);
		// Restent interdits en v5 : redéclaration d'une locale (même scope), masquage d'une classe, masquage d'une locale parente.
		code_v5("var a = 1 var a = 2 return a").error(Error.VARIABLE_NAME_UNAVAILABLE);
		code_v5("class A {} var A = 12 return A").error(Error.VARIABLE_NAME_UNAVAILABLE);
		code_v5("var foo = 1 if (true) { var foo = 2 return foo } return 0").error(Error.VARIABLE_NAME_UNAVAILABLE);
	}

		@Test
	public void testGlobals() throws Exception {
		section("Globals");
		code("global x; return x;").equals("null");
		code("global x = null; return x;").equals("null");
		code("global x = 12; return x;").equals("12");
		code("global x = [1, 2, 3]; return x;").equals("[1, 2, 3]");
		code("global x; x = 12 return x;").equals("12");
		code("global x; x = [1, 2, 3]; return x;").equals("[1, 2, 3]");
		code("var r = x; global x; return r;").equals("null");
		code("var r = x; global x = 12; return r;").equals("null");
		code("global r = 2 + 2; return r").equals("4");
		code("global r = [1, 2, 3]; return r").equals("[1, 2, 3]");
		code("global r = 'salut'; return r").equals("\"salut\"");
		code("global r = ['a': 12, 'b': 5]; return r").equals("[\"a\" : 12, \"b\" : 5]");
		code_v1_3("global r = [] return r[1] = 12").equals("12");
		code_v4_("global r = [] return r[1] = 12").equals("null");
		code_strict_v4_("global any r = [] return r[1] = 12").error(Error.ARRAY_OUT_OF_BOUND);
		code_v4_("global r = [:] return r[1] = 12").equals("12");
		code_strict("global any r = [:] return r[1] = 12").equals("12");
		code("global r = [0] return r[0] += 12").equals("12");
		code_v1_3("global r = [] return r[5] += 12").equals("12");
		code_v4_("global r = [] return r[5] += 12").equals("null");
		code_v4_("global r = [:] return r[5] += 12").equals("12");
		code_strict_v4_("global r = [:] return r[5] += 12").error(Error.ASSIGNMENT_INCOMPATIBLE_TYPE);
		code_v1("global r = 12 r = @null").equals("null");
		code("global m = [] return m = m").equals("[]");
		code_v2_("global m = {} return m = m").equals("{}");
		code_v2_("global m = {a: 12} return m = m").equals("{a: 12}");
	}

	@Test
	public void testGlobals_duplicateName() throws Exception {
		// l'erreur VARIABLE_NAME_UNAVAILABLE partait sans paramètre,
		// l'éditeur affichait le gabarit brut « Ce nom de variable « {0} » est indisponible »
		section("Duplicate global name");
		code("global test global test").errorWith(Error.VARIABLE_NAME_UNAVAILABLE, "test");
		code("global a, a").errorWith(Error.VARIABLE_NAME_UNAVAILABLE, "a");
	}

	@Test
	public void testGlobals_typedArrayAssignmentLegacy() throws Exception {
		// en v1-3, l'affectation indexée sur un tableau typé `Array` émettait
		// `.putv4(...)`, inexistant sur LegacyArrayLeekValue -> COMPILE_JAVA.
		section("Typed Array assignment in legacy versions");
		code_v1_3("global Array t = [] t[0] = 42 return t[0]").equals("42");
		code_v1_3("global Array t = [] t[5] = 12 return t[5]").equals("12");
		code_v1_3("global Array t = [] t['a'] = 7 return t['a']").equals("7");
		code_v1_3("Array t = [] t[1] = 12 return t[1]").equals("12");
		// Même famille : la branche Map typée de compileSetCopy (v1) émettait `.setv4(...)`,
		// qui n'existe sur aucune classe runtime. L'IMPOSSIBLE_CAST est un comportement v1
		// préexistant (déclaration typée sans valeur = Box à null) : on vérifie surtout
		// que la compilation Java passe et que l'erreur reste côté joueur.
		code_v1("global Map m m['a'] = 7 return m['a']").error(Error.IMPOSSIBLE_CAST);
		code_v1("Map m m['a'] = 7 return m['a']").error(Error.IMPOSSIBLE_CAST);
	}

	@Test
	public void testGlobals_operators() throws Exception {
		section("Globals operators");
		code("global x = 12; x++; return x;").equals("13");
		code("global integer x = 12; x++; return x;").equals("13");
		code("global x = 12; x--; return x;").equals("11");
		code("global integer x = 12; x--; return x;").equals("11");
		code("global x = 12; ++x; return x;").equals("13");
		code("global integer x = 12; ++x; return x;").equals("13");
		code("global x = 12; --x; return x;").equals("11");
		code("global integer x = 12; --x; return x;").equals("11");
		code("global x = 12; x += 5; return x;").equals("17");
		code("global integer x = 12; x += 5; return x;").equals("17");
		code("global x = 12; x -= 5; return x;").equals("7");
		code("global integer x = 12; x -= 5; return x;").equals("7");
		code("global x = 12; x *= 5; return x;").equals("60");
		code("global integer x = 12; x *= 5; return x;").equals("60");
		code_v1("global x = 12; x /= 5; return x;").equals("2,4");
		code_v2_("global x = 12; x /= 5; return x;").equals("2.4");
		code_v2_("global real x = 12; x /= 5; return x;").equals("2.4");
		code("global x = 12; x %= 5; return x;").equals("2");
		code("global integer x = 12; x %= 5; return x;").equals("2");
		code("global x = 2; x **= 5; return x;").equals("32");
		code("global integer x = 2; x **= 5; return x;").equals("32");
		code("global x = 12; x |= 5; return x;").equals("13");
		code("global integer x = 12; x |= 5; return x;").equals("13");
		code("global x = 12; x &= 5; return x;").equals("4");
		code("global integer x = 12; x &= 5; return x;").equals("4");
		code_v1("global x = 12; x ^= 5; return x;").equals("248832");
		code_v1("global integer x = 12; x ^= 5; return x;").equals("248832");
		code_v2_("global x = 12; x ^= 5; return x;").equals("9");
		// Compound operators with non-primitive RHS (any type from function return)
		section("Globals compound operators with any-typed RHS");
		code_v2_("function f() { return 5; } global integer x = 10; x += f(); return x;").equals("15");
		code_v2_("function f() { return 5; } global integer x = 10; x -= f(); return x;").equals("5");
		code_v2_("function f() { return 5; } global integer x = 10; x *= f(); return x;").equals("50");
		code_v2_("function f() { return 5; } global real x = 10; x /= f(); return x;").equals("2.0");
		code_v2_("function f() { return 5; } global integer x = 10; x %= f(); return x;").equals("0");
		code_v2_("function f() { return 5; } global integer x = 2; x **= f(); return x;").equals("32");
		// Compound operators with any-typed variable on both sides
		code_v2_("function f() { return 3; } global integer x = 0; x += f(); x += f(); return x;").equals("6");
		code("global x = 12; return x == 5;").equals("false");
		code("global x = 12; return x === 5;").equals("false");
	}

	@Test
	public void testInferredGlobalCompoundInFunction() throws Exception {
		// une globale à type inféré (strict, sans type explicite) réaffectée
		// avec `+=`/`-=`/... dans une FONCTION générait du Java invalide : le champ
		// était typé `long` mais le site d'usage croyait le type `any` (snapshot figé
		// avant l'inférence) → `g_x = add(g_x, ...)` sans cast → COMPILE_JAVA.
		section("Inferred global compound-assign inside a function");
		code_strict_v4_("global x = 0; function f(any v) { x += v } f(5) return x").equals("5");
		code_strict_v4_("global x = 10; function f(any v) { x -= v } f(5) return x").equals("5");
		code_strict_v4_("global x = 2; function f(any v) { x *= v } f(5) return x").equals("10");
		code_strict_v4_("global x = 17; function f(any v) { x %= v } f(5) return x").equals("2");
		code_strict_v4_("global x = 10; function f(any v) { x /= v } f(5) return x").equals("2");
		// Primitive RHS reste correct
		code_strict_v4_("global x = 0; function f() { x += 5 } f() return x").equals("5");
		// Comportement identique avec un type explicite
		code_strict_v4_("global integer x = 0; function f(any v) { x += v } f(5) return x").equals("5");
		code_strict_v4_("global real x = 0.0; function f(any v) { x += v } f(5) return x").equals("5.0");
	}

	@Test
	public void testGlobals_bitAssignNonIntegerOperand() throws Exception {
		// `g |= v` sur une globale integer émettait l'opérateur Java natif sans convertir
		// un opérande any ou real (« bad operand types for binary operator '|' ») : COMPILE_JAVA.
		section("Bit compound assignment on an integer global with an any or real operand");
		code_v2_("global integer gb = 7; var r = 3; gb |= r; return gb").equals("7");
		code_v2_("global integer gb = 12; var r = 10; gb &= r; return gb").equals("8");
		code_v2_("global integer gb = 12; var r = 10; gb ^= r; return gb").equals("6");
		code_v2_("global integer gb = 1; var r = 4; gb <<= r; return gb").equals("16");
		code_v2_("global integer gb = 64; var r = 2; gb >>= r; return gb").equals("16");
		code_v2_("global integer gb = 64; var r = 2; gb >>>= r; return gb").equals("16");
		code_v2_("global integer gb = 7; var r = 2.5; gb |= r; return gb").equals("7");
		code_v2_("global integer gb = 12; real r = 10.5; gb &= r; return gb").equals("8");
		code_v2_("global integer gb = 7; var r = 3; var w = (gb |= r * 8); return [gb, w]").equals("[31, 31]");
		code_strict_v2_("global integer gb = 7; any r = 3; gb |= r; return gb").equals("7");
		code_strict_v2_("global gb = 1; any r = 4; gb <<= r; return gb").equals("16");
		// Strict, dans une fonction : la référence à la globale inférée y est encore any
		code_strict_v2_("global gb = 7; function f() { any r = 8; gb |= r; return gb } return f()").equals("15");
		code_strict_v2_("global gb = 7; function f() { any r = 8; gb |= r; return gb } gb = 1; return f()").equals("9");
		// Opérande integer : Java inchangé
		code_v2_("global integer gb = 7; integer? r = 8; gb |= r; return gb").equals("15");
	}

	@Test
	public void testGlobals_strictInferredAssignment() throws Exception {
		// en strict, `global g = 9` déclare un champ `long`, mais `g = f()` le traitait
		// comme any (la variable revient à any à la première affectation) : `g_g = f_f()` rangeait
		// un Object dans un long, COMPILE_JAVA. En v1, l'initialisation construisait un
		// `Box<Object>` pour un champ `Box<Long>`.
		section("Strict inferred global reassigned");
		code_strict("global n = 0; function f() { n++; return n } global g = 9; g = f(); return g").equals("1");
		code_strict_v2_("global n = 0; function f() { n++; return n } global g = 9; var r = (g = f()); return [g, r]").equals("[1, 1]");
		code_strict_v2_("global n = 0; function f() { n++; return n } global g = 9; integer r = (g = f()); return r").equals("1");
		code_strict_v2_("function f() { return 2.5 } global g = 0.5; g = 1; g = f(); return g").equals("2.5");
		code_strict_v2_("function f() { return [1] } global g = [0]; g = f(); return g").equals("[1]");
		code_strict_v2_("global g = 9; g = 1; g = g; return g").equals("1");
		code_strict("global x = 20; x = 5; return x").equals("5");
		code_strict("global x = 20; x = 5; x += 2; return x").equals("7");
		code_strict("global x = 'a'; x = 'b'; return x").equals("\"b\"");
	}

	@Test
	public void testTypes() throws Exception {
		section("Types");
		code("global boolean? x = null; return x").equals("null");
		code_v1_4("global boolean x; x = count([]) == 0; return x").equals("true");
		code("global boolean? x = null; x = 1 == 2; return x").equals("false");
		code_v1_4("global Array<string> w = split('hello', ''); return w").equals("[\"h\", \"e\", \"l\", \"l\", \"o\"]");
		code_v4_("function f() { return [:] } global Map c = f(); return c").equals("[:]");
		code_strict("global a = [0] a[0] = 12 return a").equals("[12]");
		code_v1("global real x = 56 return x").equals("56");
		code_v2_("global real x = 56 return x").equals("56.0");
		code_v1("global real x x = 56 return x").equals("56");
		code_v2_("global real x x = 56 return x").equals("56.0");
		code_v4_("global Map x x = [:]").equals("[:]");
		code_v4_("global x global y x = (y = [:])").equals("[:]");
		code_v4_("global x global y = [1:2] x = (y[1] = [:])").equals("[:]");
		code_v4_("var z = 2 global x global y = [1:2] x = (y[z] = [:])").equals("[:]");
		code_v4_("var e = 2 var f = 4 global x global y = [1:2] x = (y[e | f << 2] = [:])").equals("[:]");
		code_v4_("global Array<integer> CELL_X = function() => Array<integer> { return [] }() CELL_X").equals("[]");
		code_v4_("global Map<integer, Map<integer, boolean>> x x = (x[1] = [:]) x").equals("[:]");
		code_v4_("global Map<integer, Map<integer, Map<integer, boolean>>> y = [:] global Map<integer, Map<integer, boolean>> x x = (y[5] = [:]) x").equals("[:]");
	}


	@Test
	public void testStrictGlobalPreTyping() throws Exception {
		section("Strict : globales typées avant les fonctions");
		// v5 strict : une fonction voit la globale avec le type de sa valeur, comme le bloc principal
		code_strict_v5_("global N = 5 function f() { var x = N x = x / 2 return x } return f()").equals("2");
		code_strict_v5_("global N = 5 var x = N x = x / 2 return x").equals("2");
		// v4 strict : inchangé, la fonction voit la globale en any
		code_strict_v4("global N = 5 function f() { var x = N x = x / 2 return x } return f()").equals("2.5");
		code_strict_v5_("global xs = [1.5, 2.5] global N = 2 function f() { var s = 0.0 for (var i = 0; i < N; i++) { s += xs[i] } return s } return f()").equals("4.0");
		code_strict_v5_("global PI = 3.0 global M = 4 * PI * PI function f() { return M } return f()").equals("36.0");
		code_strict_v5_("global A = -2 global B = A * 3 function f() { return B } return f()").equals("-6");
		code_strict_v5_("global xs = [1, 2] function f() { xs[0] = 7 return xs } return f()").equals("[7, 2]");
		code_strict_v5_("global s = 'a' function f() { return s + 'b' } return f()").equals("\"ab\"");
		// Une globale lue dans une fonction avant sa déclaration : sa valeur par défaut, typée
		code_strict_v5_("function f() { return N } var a = f() global N = 5 return [a, f()]").equals("[0, 5]");
		// Valeur non simple (appel de fonction) : pas d'analyse d'avance, la fonction voit la globale en any
		code_strict_v5_("function g() { return 5 } global N = g() function f() { var x = N x = x / 2 return x } return f()").equals("2.5");
		// Tableau mixte : Array<integer | real>, une case lue reste un entier ou un réel
		code_strict_v5_("global xs = [1, 2.5] function f() { var x = xs[0] x = x / 2 return x } return f()").equals("0.5");
		// Tableau vide : pas d'analyse d'avance (un Array<never> refuserait le push de la fonction)
		code_strict_v5_("global xs = [] function f() { xs.push(1) return xs } return f()").equals("[1]");
		// Une globale réaffectée hors de son type garde la règle du strict (conversion au type de la valeur)
		code_strict_v5_("global N = 5 function f() { N = 2.5 return N } return f()").equals("2");
	}
}
