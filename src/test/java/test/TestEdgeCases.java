package test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;

import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;

import leekscript.common.Error;
import leekscript.compiler.LeekScript;
import leekscript.compiler.Options;

/**
 * Tests for edge cases that could cause bugs, based on recent commits:
 * - Memory pressure scenarios (SoftReference cache, OOM in tournaments)
 * - Deep recursion with temporary structures (minimax-like algorithms)
 * - Null/reference edge cases
 * - Operations and RAM limit boundaries
 */
@ExtendWith(SummaryExtension.class)
public class TestEdgeCases extends TestCommon {

		@Test
	public void testInit() throws Exception {
		/**
		 * Deep recursion with temporary arrays
		 * These simulate minimax-like algorithms that caused OOM in tournaments
		 */
	}

	@Test
	public void testParenthesizedSystemFunctionCall() throws Exception {
		// Parenthéser une fonction système la fait passer par le chemin valeur-fonction
		// (run() -> Object). Avec un retour primitif, le code généré faisait
		// Object.doubleValue() -> erreur de compilation Java côté worker (#11229886).
		code_v1("var x = (sqrt)(16); return x").equals("4");
		code_v1("var x = (abs)(-3); return x").equals("3");
	}

	@Test
	public void testCoalesce_real_with_int_default() throws Exception {
		section("Coalesce on real-typed value with int 0 fallback");
		// Production error #11225528: ternary mixing Double and 0l unboxes to primitive double, breaking .doubleValue().
		code_strict_v4_("Map<integer, real> coefs = [:]; real v = coefs[1] ?? 0; return v").equals("0.0");
		code_strict_v4_("Map<integer, Map<integer, real>> coefs = [:]; real v = (coefs[1] ?? [:])[2] ?? 0; return v").equals("0.0");
		code_strict_v4_("Map<integer, real> coefs = [1: 4.5]; real v = coefs[1] ?? 0; return v").equals("4.5");
		code_strict_v4_("Map<integer, Map<integer, real>> coefs = [1: [2: 7.25]]; real v = (coefs[1] ?? [:])[2] ?? 0; return v").equals("7.25");
	}

	@Test
	public void testCoalesce_typed_array_out_of_bounds() throws Exception {
		section("Coalesce on a typed array cell out of bounds");
		// En strict, une case de tableau est typée non-null : `??` la lit comme `a?[i]`
		code_strict_v4_("Array<integer> a = [1, 2]; return a[5] ?? 0").equals("0");
		code_strict_v4_("Array<string> a = ['x']; return a[5] ?? 'd'").equals("\"d\"");
		code_strict_v4_("Array<integer> a = [1, 2]; return a[1] ?? 0").equals("2");
		code_strict_v4_("Array<Array<integer>> a = [[1]]; return a[0][3] ?? 9").equals("9");
		code_strict_v4_("Array<integer> a = [1, 2]; integer x = a[5] ?? 0; return x").equals("0");
		code_v4_("Array<integer> a = [1, 2]; return a[5] ?? 0").equals("0");
		code_strict_v4_("Array<integer> a = [1, 2]; return (a[5]) ?? 0").equals("0");
		code_strict_v4_("Array<integer> a = [1, 2]; return a[5] ?: 7").equals("7");
		code_strict_v4_("Array<integer> a = [0, 2]; return a[0] ?: 7").equals("7");
		code("var s = 'abc'; return s[5] ?? 'z'").equals("\"z\"");
		code_strict_v4_("string s = 'abc'; return [s[5] ?? 'z', s[1] ?? 'z']").equals("[\"z\", \"b\"]");
		code_strict_v4_("Map<string, integer> m = ['a': 1]; return [m['b'] ?? 0, m['a'] ?? 0]").equals("[0, 1]");
		code_strict_v4_("Array<integer> | Array<real> a = [1, 2]; return a[5] ?? 0").equals("0");
		code_strict_v4_("Array<integer> a = []; Array<integer> b = []; return a[0] ?? b[0] ?? 5").equals("5");
		code_strict_v4_("Array<integer> a = []; boolean c = true; return (c ? a[3] : a[4]) ?? 5").equals("5");
		code_strict_v4_("Array<Array<integer>> a = []; return a[3]?[1] ?? 5").equals("5");
		code_strict_v4_("Array<Array<integer>> a = [[1, 2]]; return a[0]?[1] ?? 5").equals("2");
		code_strict_v4_("Array<Array<integer>> a = []; var x = a[3]?[1]; return x").equals("null");
		code_strict_v4_("return [][0] ?? 5").equals("5");
		code_strict_v4_("var a = []; var b = a[0] ?? 5; return b + 1").equals("6");
		code_strict_v4_("var a = []; a += ['x']; return a[0] ?? 5").equals("\"x\"");
		code_strict_v4_("var a = []; a += [2.5]; return (a[0] ?? 5) + 1").equals("3.5");
		code_strict_v4_("var a = []; a += [2.5]; return (a?[0] ?? 5) + 1").equals("3.5");
		code_strict_v4_("Array<Array<integer>> a = []; boolean c = true; return (c ? a[3] : a[4])?[1] ?? 5").equals("5");
		code_strict_v4_("Array<Array<integer>> a = [[1, 2]]; var x = a[0]?[1]; return x").noWarning();
		code_strict_v4("Map<string, integer> m = ['a': 1]; if (mapContainsKey(m, 'a')) { return m['a'] ?? 0 } return -1").equals("1");
	}

	@Test
	public void testNullComparedTypedCell() throws Exception {
		section("Strict: a typed array cell out of bounds compared to null");
		code_strict_v5_("Array<integer> a = [1]; return [a[5] == null, a[5] === null, a[5] != null, a[5] !== null, null == a[5], a[0] == null]").equals("[true, true, false, false, true, false]");
		code_strict_v5_("Array<integer> a = [1]; if (a[5] == null) return 1; return 0").equals("1");
		code_strict_v5_("Array<integer> a = [1]; return [(null) == a[5], (a[5]) != null, a[5] is null, a[0] is not null]").equals("[true, false, true, true]");
		code_strict_v5_("Array<real> a = [1.5]; var c = true; return (c ? a[3] : a[0]) == null").equals("true");
		code_strict_v5_("Array<string> a = ['x']; return [a[5] == null, a[0] == null]").equals("[true, false]");
		code_v5_("Array<integer> a = [1]; return a[5] == null").equals("true");
		// v4 strict : inchangé (IMPOSSIBLE_CAST), pour ne casser aucune IA existante
		code_strict_v4("Array<integer> a = [1]; return a[5] == null").error(Error.IMPOSSIBLE_CAST);
	}

	@Test
	public void testStrictArithmeticAssignOnNonNumber() throws Exception {
		section("Strict: a -= / *= / /= / **= on a variable that cannot hold a number");
		code_strict_v5_("var a = [1]; a *= 2; return a").error(Error.ASSIGNMENT_INCOMPATIBLE_TYPE);
		code_strict_v5_("var s = 'ab'; s -= 1; return s").error(Error.ASSIGNMENT_INCOMPATIBLE_TYPE);
		code_strict_v5_("Array<integer> a = [1]; a /= 2; return a").error(Error.ASSIGNMENT_INCOMPATIBLE_TYPE);
		code_v5_("string s = 'a'; s *= 2; return s").warning(Error.ASSIGNMENT_INCOMPATIBLE_TYPE);
		code_strict_v5_("var x = 5; x *= 2; return x").equals("10");
		code_strict_v5_("any a = [1]; a *= 2; return a").equals("2");
		code_strict_v5_("var a = [1]; a += [2]; return a").equals("[1, 2]");
		// v4 : un simple avertissement, l'erreur reste à l'exécution
		code_strict_v4("var a = [1]; a *= 2; return a").warning(Error.DANGEROUS_CONVERSION_VARIABLE);
	}

	@Test
	public void testCoalesce_chained_with_optional_access() throws Exception {
		section("Chained coalesce whose middle operand is an optional (`?.`) object access");
		// Production error #11231144: `this.m[k] ?? this.p?.get(k) ?? 0` in strict v4.
		// The optional call `?.` emits callObjectAccessNullSafe(...) WITHOUT a return-type
		// cast (unlike the regular `.` path), so the branch is Object-typed. The chained
		// `??` reused that branch verbatim, leaving the outer conditional `... ? Object : 0l`
		// -> javac "Object cannot be converted to long" in the worker.
		code_strict_v4_("class S { private S? p; private Map<integer, integer> m = [:]; public constructor(S? prev) { this.p = prev; } public void set(integer k, integer v) { this.m[k] = v; } public integer get(integer k) { return this.m[k] ?? this.p?.get(k) ?? 0; } } var root = new S(null); return new S(root).get(5)").equals("0");
		code_strict_v4_("class S { private S? p; private Map<integer, integer> m = [:]; public constructor(S? prev) { this.p = prev; } public void set(integer k, integer v) { this.m[k] = v; } public integer get(integer k) { return this.m[k] ?? this.p?.get(k) ?? 0; } } var root = new S(null); root.set(5, 7); return new S(root).get(5)").equals("7");
		// Same gap on optional FIELD access used as the coalesce middle operand.
		code_strict_v4_("class S { private S? p; private integer? v; public constructor(S? prev) { this.p = prev; } public void setV(integer x) { this.v = x; } public integer get() { return this.v ?? this.p?.v ?? 0; } } var root = new S(null); root.setV(9); return new S(root).get()").equals("9");
	}

	@Test
	public void testCoalesce_left_evaluated_once() throws Exception {
		section("Coalesce evaluates its left operand once");
		// `a ?? b` wrote `a` twice (null test, then value): a call or a write in `a` ran twice,
		// and so did its side effects and its operations.
		var call = "global n = 0; function f() { n++; return n } var r = f() ?? 0; return [r, n]";
		code(call).equals("[1, 1]");
		code_strict(call).equals("[1, 1]");
		code("global n = 0; function f() { n++; return null } function g() { n += 10; return 5 } var r = f() ?? g() ?? 0; return [r, n]").equals("[5, 11]");
		code("var a = [1]; var r = (a[0] += 1) ?? 0; return [r, a]").equals("[2, [2]]");
		code("global n = 0; function f() { n++; return n } if (f() ?? 0) { return n } return -1").equals("1");
		code("global n = 0; var f = function() { n++; return n }; var g = function() { return f() ?? 0 }; return [g(), n]").equals("[1, 1]");
		code("global n = 0; function f() => string? { n++; return 'a' } string s = f() ?? 'b'; return [s, n]").equals("[\"a\", 1]");
		// Typed results: the value kept for the branch is converted like any other Object
		var typed = "global n = 0; function f() => integer? { n++; return n } integer r = f() ?? 0; return [r, n, (f() ?? 0) + 10 + n]";
		code_v2_(typed).equals("[1, 1, 14]");
		code_strict_v2_(typed).equals("[1, 1, 14]");
		code("global n = 0; function f() => integer? { n++; return null } function g() => integer? { return 4 } integer? r = f() ?? g(); return [r, n]").equals("[4, 1]");
		code_v2_("class A { integer k = 0 integer? m() { this.k++ return this.k } } var a = new A(); var r = a.m() ?? 0; return [r, a.k]").equals("[1, 1]");
		code_v2_("class B { static integer c = 0 static f() { B.c++ return B.c } static g() { return B.f() ?? 0 } } return [B.g(), B.c]").equals("[1, 1]");
		// The value is bound to a Java local: a user class field with the same name is unaffected
		code_v2_("global n = 0; function f() { n++; return n } class A { __coalesce = 42 m() { var r = f() ?? 0; return [r, __coalesce] } } return new A().m()").equals("[1, 42]");
		// A left operand without side effect is still read correctly
		code("var x = null; var m = [1: 5]; return [x ?? 3, m[1] ?? 0, m[2] ?? 7]").equals("[3, 5, 7]");
	}

	@Test
	public void testCoalesce_element_read_charged_once() throws Exception {
		section("Coalesce reads an element once, and charges it once");
		// `m[k] ?? d` read the element twice when it was not null: one more operation for an
		// array, two for a map. The difference with a plain read is now the `??` alone.
		var cost = "var a = getOperations(); var r = {E} ?? 0; var b = getOperations(); var s = {E}; var c = getOperations(); return [r, (b - a) - (c - b)]";
		code("var m = [1: 5]; " + cost.replace("{E}", "m[1]")).equals("[5, 1]");
		code("var t = [5]; " + cost.replace("{E}", "t[0]")).equals("[5, 1]");
		code("var mm = [[1, 2], [3, 4]]; " + cost.replace("{E}", "mm[1][0]")).equals("[3, 1]");
		code("var m = [1: null]; " + cost.replace("{E}", "m[1]")).equals("[0, 1]");
	}

	@Test
	public void testCoalesceAssign_value_evaluated_only_if_null() throws Exception {
		section("Coalesce-assign evaluates its value only if the target is null");
		// `t[k] ??= v`, `o.f ??= v`, `A.S ??= v` and the variables in a Box (v1) evaluated `v`
		// even when the target was already set: a call in `v` ran for nothing.
		var f = "global n = 0; function f() { n++; return n } ";
		code(f + "var m = [1: 5]; var r = (m[1] ??= f()); return [r, m, n]").equals("[5, [1 : 5], 0]");
		code(f + "var m = [1: null]; var r = (m[1] ??= f()); return [r, m, n]").equals("[1, [1 : 1], 1]");
		code(f + "var m = [1: 5]; m[2] ??= f(); return [m, n]").equals("[[1 : 5, 2 : 1], 1]");
		code(f + "var t = [0, null]; t[0] ??= f(); t[1] ??= f(); return [t, n]").equals("[[0, 1], 1]");
		code_v4_(f + "Map<integer, integer> m = [1: 5]; m[1] ??= f(); m[2] ??= f(); return [m, n]").equals("[[1 : 5, 2 : 1], 1]");
		code_v2_(f + "var o = {x: 5}; o.x ??= f(); return [o.x, n]").equals("[5, 0]");
		code_v2_(f + "class A { public x = 5 public static S = 6 } var a = new A(); a.x ??= f(); A.S ??= f(); return [a.x, A.S, n]").equals("[5, 6, 0]");
		code_v2_(f + "class A { public x public static S } var a = new A(); a.x ??= f(); A.S ??= f(); return [a.x, A.S, n]").equals("[1, 2, 2]");
		code_v2_(f + "class A { x = 5 cache = [1: 5] m() { this.x ??= f(); this.cache[1] ??= f(); cache[1] ??= f(); return n } } return new A().m()").equals("0");
		code_v1(f + "var x = 5; x ??= f(); return [x, n]").equals("[5, 0]");
		code_v1(f + "global g = 5; g ??= f(); return [g, n]").equals("[5, 0]");
		code(f + "var m = [1: 5]; var y = null; m[1] ??= (y ??= f()); return [m, y, n]").equals("[[1 : 5], null, 0]");
		// A value without side effect keeps its Java
		code("var m = [1: null]; m[1] ??= []; m[2] ??= []; return m").equals("[1 : [], 2 : []]");
	}

	@Test
	public void testCoalesceAssign_variable_in_a_box() throws Exception {
		section("Coalesce-assign on a variable captured by a closure, or an argument in a Box");
		// A captured local lives in a Wrapper, which had no coalesce_eq; an argument captured or
		// in v1 lives in a Box, and was assigned an Object: COMPILE_JAVA in both cases.
		var f = "global n = 0; function f() { n++; return n } ";
		code(f + "var x = null; var g = function() { return x }; x ??= f(); return [x, g(), n]").equals("[1, 1, 1]");
		code(f + "var x = 5; var g = function() { return x }; x ??= f(); return [x, g(), n]").equals("[5, 5, 0]");
		code("var x = null; var g = function() { return x }; var r = (x ??= 7); return [r, g()]").equals("[7, 7]");
		code(f + "function h(a) { a ??= f(); return a } return [h(null), h(3), n]").equals("[1, 3, 1]");
		code(f + "function h(a) { var g = function() { return a }; a ??= f(); return [a, g()] } return [h(null), h(3), n]").equals("[[1, 1], [3, 3], 1]");
	}

	@Test
	public void testCoalesceAssign_impure_container_or_key() throws Exception {
		section("Coalesce-assign on an impure container or key: evaluated once, value only if needed");
		// They are kept in Java locals (switch expression) to test the target before the value
		var f = "global n = 0; function f() { n++; return n } global k = 0; function key() { k++; return 1 } ";
		code(f + "var m = [1: 5]; m[key()] ??= f(); return [m, k, n]").equals("[[1 : 5], 1, 0]");
		code(f + "var m = [1: null]; m[key()] ??= f(); return [m, k, n]").equals("[[1 : 1], 1, 1]");
		code(f + "var m = [1: 5]; var r = (m[key()] ??= f()); return [r, k, n]").equals("[5, 1, 0]");
		code(f + "var mm = [[5, null]]; mm[0][0] ??= f(); mm[0][1] ??= f(); return [mm, n]").equals("[[[5, 1]], 1]");
		code(f + "var m = [1: 5]; var y = null; m[key()] ??= (y ??= f()); return [m, y, k, n]").equals("[[1 : 5], null, 1, 0]");
		code_v2_(f + "class A { public x = 5 public y } global a = new A(); function getA() { k++; return a } getA().x ??= f(); getA().y ??= f(); return [a.x, a.y, k, n]").equals("[5, 1, 2, 1]");
		code_v2_(f + "class A { public static S = 5 public static T } function getC() { k++; return A } getC().S ??= f(); getC().T ??= f(); return [A.S, A.T, k, n]").equals("[5, 1, 2, 1]");
	}

	@Test
	public void testCoalesceAssign_primitive_variable() throws Exception {
		section("Coalesce-assign on a variable of primitive type, never null");
		// `x != null` on a long did not compile (COMPILE_JAVA); the value is not evaluated
		var f = "global n = 0; function f() { n++; return n } ";
		code_strict(f + "var x = 5; x ??= f(); return [x, n]").equals("[5, 0]");
		code_strict(f + "var x = 5; var r = (x ??= f()); return [r, x, n]").equals("[5, 5, 0]");
		code_strict(f + "global g = 5; g ??= f(); return [g, n]").equals("[5, 0]");
		code_v2_(f + "integer x = 5; x ??= f(); return [x, n]").equals("[5, 0]");
		code_v2_(f + "real x = 5.5; x ??= f(); return [x, n]").equals("[5.5, 0]");
		code_v2_(f + "boolean x = false; x ??= true; return [x, n]").equals("[false, 0]");
		code_v2_(f + "class A { integer x = 5 m() { x ??= f(); return [x, n] } } return new A().m()").equals("[5, 0]");
		// A nullable variable is still assigned
		code(f + "integer? x = null; x ??= f(); return [x, n]").equals("[1, 1]");
	}

	@Test
	public void testCompoundAssign_variable_in_a_box_as_value() throws Exception {
		section("Compound assignment on a variable in a Box or Wrapper, used as a value");
		// Box.add_eq, set, increment… return an Object while the variable is typed: a typed use
		// did not compile (COMPILE_JAVA), and `==` compared two Long by reference
		var cap = "integer x = 20; var g = function() { return x }; ";
		code(cap + "integer y = (x += 2); return [y, g()]").equals("[22, 22]");
		code(cap + "integer y = (x++); return [y, g()]").equals("[20, 21]");
		code(cap + "integer y = (++x); return [y, g()]").equals("[21, 21]");
		code(cap + "integer y = (x = 5); return [y, g()]").equals("[5, 5]");
		code(cap + "return (x += 2) + 1").equals("23");
		code(cap + "if (x -= 20) { return 1 } return 0").equals("0");
		code("boolean b = false; var g = function() { return b }; if (b = true) { return 1 } return 0").equals("1");
		code("function w(integer a) { var g = function() { return a }; integer y = (a += 2); return [y, g()] } return w(20)").equals("[22, 22]");
		code("integer x = 998; integer z = 998; var g = function() { return x + z }; return (x += 1) == (z += 1)").equals("true");
		// `\=` on a Wrapper: the method was missing
		code(cap + "x \\= 3; return g()").equals("6");
		code(cap + "integer y = (x \\= 3); return [y, g()]").equals("[6, 6]");
	}

	@Test
	public void testWrapper_has_every_box_operation() throws Exception {
		// Une variable capturée vit dans un Wrapper, à qui le code généré demande les mêmes
		// opérations qu'à un Box : il en manquait (coalesce_eq, intdiv_eq), d'où COMPILE_JAVA
		for (var method : leekscript.runner.values.Box.class.getDeclaredMethods()) {
			var name = method.getName();
			if (!java.lang.reflect.Modifier.isPublic(method.getModifiers())) continue;
			if (name.endsWith("_eq") || name.endsWith("increment") || name.endsWith("decrement")) {
				leekscript.runner.Wrapper.class.getMethod(name, method.getParameterTypes());
			}
		}
	}

	@Test
	public void testEquals_two_variables_in_a_box() throws Exception {
		section("== between two variables in a Box or Wrapper");
		// Their Java is a Long: in v4, `==` compared the two references, false above 127
		code("integer x = 1000; integer z = 1000; var g = function() { return x + z }; return [x == z, (x++) == (z++), (++x) == (++z)]").equals("[true, true, true]");
		code("function f(integer a, integer b) { var g = function() { return a + b }; return [a == b, (a++) == (b++), (++a) == (++b)] } return f(1000, 1000)").equals("[true, true, true]");
		code_v2_("var w = function(integer a, integer b) { var g = function() { return a + b }; return a == b }; return w(1000, 1000)").equals("true");
	}

	@Test
	public void testAssignRealIntoIntMap() throws Exception {
		section("Assigning a real expression into an integer map (operations enabled)");
		// Production error #11227756: `gain[puce] = effet[2] * (1 + getWisdom() / 100)`
		// in strict v4. The map value is coerced to long, but the result of .set() was
		// cast to the RHS type (Double) -> javac "Long cannot be converted to Double".
		// The assignment is wrapped in ops(...), so the cast is always emitted.
		code_strict_v4_("Map<integer, integer> gain = [:]; gain[1] = 6 * (1 + 50 / 100); return gain[1]").equals("9");
		code_strict_v4_("Map<integer, integer> gain = [:]; gain[1] = 4.0; return gain[1]").equals("4");
		// Assignment used as a value (not just a statement): the cast must still match the
		// element type, not the RHS type.
		code_strict_v4_("Map<integer, integer> gain = [:]; integer v = (gain[1] = 6 * 1.5); return v").equals("9");
		// Same bug on the array branch: real expression coerced into an integer array.
		code_strict_v4_("Array<integer> a = [0]; a[0] = 3 * (1 + 50 / 100); return a[0]").equals("4");
	}

	@Test
	public void testDeep_recursion_with_temporary_arrays() throws Exception {
		section("Deep recursion with temporary arrays");
		// Simple recursion creating arrays at each level
		code_v4("function rec(depth) { if (depth == 0) return [] var a = [1, 2, 3] return rec(depth - 1) } return count(rec(100))").equals("0");

		// Recursion that accumulates array references
		code_v4("function rec(depth, acc) { if (depth == 0) return acc push(acc, [depth, depth * 2]) return rec(depth - 1, acc) } return count(rec(50, []))").equals("50");

		// Tree-like recursion (simulates minimax)
		code_v4_("function tree(depth) { if (depth == 0) return 1 var left = tree(depth - 1) var right = tree(depth - 1) return left + right } return tree(10)").equals("1024");

		// Tree recursion with array creation at each node - returns nested array
		code_v4("function tree(depth) { if (depth == 0) return [1] var arr = [] push(arr, tree(depth - 1)) push(arr, tree(depth - 1)) return arr } return count(tree(5))").equals("2");

		/**
		 * Minimax simulation - this pattern caused OOM in tournaments
		 */
	}

	@Test
	public void testMinimaxMinuslike_patterns() throws Exception {
		section("Minimax-like patterns");
		// Minimax without pruning - creates many temporary arrays
		code_v4("function minimax(depth, isMax) { if (depth == 0) return randInt(0, 100) var scores = [] for (var i = 0; i < 3; i++) push(scores, minimax(depth - 1, !isMax)) if (isMax) return arrayMax(scores) else return arrayMin(scores) } return minimax(4, true) >= 0").equals("true");

		// Minimax with move generation - simplified version
		code_v4("function minimax2(val, depth, isMax) { if (depth == 0) return val var scores = [] for (var i = -1; i <= 1; i++) push(scores, minimax2(val + i, depth - 1, !isMax)) if (isMax) return arrayMax(scores) else return arrayMin(scores) } return minimax2(0, 3, true) >= -3").equals("true");

		/**
		 * Nested data structures - potential memory issues
		 */
	}

	@Test
	public void testDeeply_nested_structures() throws Exception {
		section("Deeply nested structures");
		// Deep array nesting - typeOf returns a number
		code_v4("var a = [1] for (var i = 0; i < 50; i++) a = [a] return count(a)").equals("1");

		// Deep map nesting - use mapSize instead of count
		code_v4("any m = ['a': 1] for (var i = 0; i < 50; i++) m = ['nested': m] return mapSize(m)").equals("1");

		// Deep object nesting
		code_v4_("class Node { any value; any next; } var n = new Node() n.value = 1 for (var i = 0; i < 50; i++) { var newN = new Node() newN.value = i newN.next = n n = newN } return n.value").equals("49");

		// Mixed nesting - use mapSize
		code_v4("any x = 1 for (var i = 0; i < 20; i++) x = ['arr': [x, x]] return mapSize(x)").equals("1");

		/**
		 * Edge cases with null references - related to NPE fixes
		 */
	}

	@Test
	public void testNull_reference_edge_cases() throws Exception {
		section("Null reference edge cases");
		// Null in array operations
		code_v4("var a = [null, null, null] return count(a)").equals("3");
		code_v4("var a = [1, 2, 3] return arrayFoldLeft(a, (acc, v) -> acc + v, 0)").equals("6");
		code_v4("var a = [null] push(a, null) return count(a)").equals("2");

		// Null in map operations - use mapSize for maps
		code_v4("any m = ['a': null, 'b': null] return mapSize(m)").equals("2");
		code_v4_("any m = [:] m['x'] = null return m['x']").equals("null");

		// Null function arguments
		code_v4_("function f(x) { return x == null ? 'null' : 'not null' } return f(null)").equals("\"null\"");
		code_v4_("function f(x, y, z) { return [x, y, z] } return f(null, null, null)").equals("[null, null, null]");

		// Null in conditionals
		code_v4_("var x = null if (x) return 'true' else return 'false'").equals("\"false\"");
		code_v4_("var x = null return x ? 'true' : 'false'").equals("\"false\"");
		code_v4_("var x = null return !x").equals("true");

		// Null coalescing patterns and ?? operator
		code_v4_("var x = null var y = x == null ? 42 : x return y").equals("42");
		code_v4_("var x = 0 var y = x == null ? 42 : x return y").equals("0");
		code_v4_("function maybeNull(b) { if (b) return 'value' return null } var r = maybeNull(false) return r == null ? 'default' : r").equals("\"default\"");

		// ?? operator: a ?? b is equivalent to (a != null) ? a : b
		code_v4_("var x = null return x ?? 42").equals("42");
		code_v4_("var x = 0 return x ?? 42").equals("0"); // 0 is not null, so keeps 0
		code_v4_("var x = 1 return x ?? 42").equals("1");
		code_v4_("var x = 'hello' return x ?? 'world'").equals("\"hello\"");
		code_v4_("var a = null var b = 10 var c = 20 return (a ?? b) + c").equals("30");
		code_v4_("var a = 0 var b = 10 var c = 20 return a ?? b + c").equals("0"); // parsed as a ?? (b + c)

		// ??= operator: a ??= b is equivalent to a = (a != null) ? a : b
		code_v4_("var x = null x ??= 42 return x").equals("42");
		code_v4_("var x = 0 x ??= 42 return x").equals("0");
		code_v4_("var x = null return (x ??= 42)").equals("42");
		code_v4_("var a = [null] a[0] ??= 5 return a[0]").equals("5");
		code_v4_("var a = [1] a[0] ??= 5 return a[0]").equals("1");
		code_v4_("class C { any v; } var c = new C() c.v ??= 7 return c.v").equals("7");

		// ?? operator type: null ?? a should have type A, not A?
		code_strict_v4_("integer a = 5; integer b = null ?? a; return b").equals("5");
		code_strict_v4_("integer? a = null; integer b = a ?? 5; return b").equals("5");
		code_strict_v4_("integer? a = null; integer b = a ?? 10; return b").equals("10");
		code_strict_v4_("integer? a = 3; integer b = a ?? 10; return b").equals("3");

		/**
		 * Operations limit edge cases
		 */
	}

	@Test
	public void testArraySortComparatorErrorKeepsItsStack() throws Exception {
		// Une erreur Java levée dans le comparateur sort d'arraySort telle quelle : sa pile
		// contient le comparateur, donc la trace d'erreur du joueur montre ses lignes. Emballée
		// dans une RuntimeException créée par arraySort, la trace s'arrêtait à l'appel.
		var ai = LeekScript.compileSnippet("class P { integer x constructor(x) { this.x = x } } function cmp(P a, P b) { return a.x - b.x } return arraySort([new P(2), null, new P(1)], cmp)", "AI", new Options(4, false, false, true, null, true));
		ai.init();
		ai.staticInit();
		var thrown = assertThrows(NullPointerException.class, ai::runIA);
		assertTrue(Arrays.stream(thrown.getStackTrace()).anyMatch(f -> f.getClassName().startsWith("AI_") && f.getMethodName().equals("f_cmp")));
	}

	@Test
	public void testOperations_limit_edge_cases() throws Exception {
		section("Operations limit edge cases");
		// Just under the limit
		code_v4_("var sum = 0 for (var i = 0; i < 1000; i++) sum += i return sum").max_ops(50000).equals("499500");

		// Exceeding the limit
		code_v4_("var sum = 0 for (var i = 0; i < 1000000; i++) sum += i return sum").max_ops(1000).error(Error.TOO_MUCH_OPERATIONS);

		// Recursive operations limit
		code_v4_("function rec(n) { if (n == 0) return 0 return 1 + rec(n - 1) } return rec(1000)").max_ops(50000).equals("1000");
		code_v4_("function rec(n) { if (n == 0) return 0 return 1 + rec(n - 1) } return rec(10000)").max_ops(1000).error(Error.TOO_MUCH_OPERATIONS);

		// Limite atteinte dans le comparateur d'arraySort, y compris imbriqué : l'erreur
		// remontait en « Erreur inconnue : leekscript.runner.LeekRunException »
		code_v4("var a = [3, 1, 2] return arraySort(a, function(x, y) { while (true) {} return 0 })").max_ops(10000).error(Error.TOO_MUCH_OPERATIONS);
		// La trace garde la ligne d'un appel dans une valeur par défaut (une ligne Java par paramètre)
		code_v1_4("function h() {\n  var t = []\n  for (var i = 0; i < 300; i++) push(t, 300 - i)\n  return arraySort(t)\n}\nfunction g() {\n  return 1\n}\nfunction f(a, b = g(),\n  c = h()) {\n  return a\n}\nwhile (true) {\n  f(1)\n}").max_ops(200000).error(Error.TOO_MUCH_OPERATIONS);
		// v1 : la trace garde la ligne d'un appel dans une déclaration par référence (`var p = @f(…)`)
		code_v1("function g(a) {\n  var p = @arraySort(@a)\n  return p\n}\nvar t = []\nfor (var i = 0; i < 300; i++) push(t, 300 - i)\nwhile (true) {\n  g(t)\n}").max_ops(200000).error(Error.TOO_MUCH_OPERATIONS);
		code_v4("var a = [3, 1, 2] return arraySort(a, function(x, y) { arraySort([2, 1, 3], function(p, q) { while (true) {} return 0 }) return x - y })").max_ops(10000).error(Error.TOO_MUCH_OPERATIONS);
		code_v1_3("var a = [3, 1, 2] return arraySort(a, function(x, y) { arraySort([2, 1, 3], function(p, q) { while (true) {} return 0 }) return x - y })").max_ops(10000).error(Error.TOO_MUCH_OPERATIONS);
		code_v4("class P { integer x constructor(x) { this.x = x } } function cmp(P a, P b) { return a.x - b.x } return arraySort([new P(2), null, new P(1)], cmp)").error(Error.UNKNOWN_FIELD);

		/**
		 * RAM limit edge cases
		 */
	}

	@Test
	public void testRAM_limit_edge_cases() throws Exception {
		section("RAM limit edge cases");
		// Array that grows to limit
		code_v4("var a = [] for (var i = 0; i < 1000; i++) push(a, i) return count(a)").max_ram(50000).equals("1000");
		code_v4("var a = [] for (var i = 0; i < 100000; i++) push(a, i) return count(a)").max_ram(1000).error(Error.OUT_OF_MEMORY);

		// Map that grows to limit - use any type and mapSize
		code_v4("any m = [:] for (var i = 0; i < 1000; i++) m[i] = i return mapSize(m)").max_ram(50000).equals("1000");
		code_v4("any m = [:] for (var i = 0; i < 100000; i++) m[i] = i return mapSize(m)").max_ram(1000).error(Error.OUT_OF_MEMORY);

		// String concatenation memory
		code_v4("var s = '' for (var i = 0; i < 1000; i++) s += 'x' return length(s)").max_ram(50000).equals("1000");

		/**
		 * Garbage collection scenarios - testing that temporary objects are freed
		 */
	}

	@Test
	public void testGC_scenarios_Minus_temporary_object_cleanup() throws Exception {
		section("GC scenarios - temporary object cleanup");
		// Create and discard many arrays (should not OOM if GC works)
		code_v4("for (var i = 0; i < 100; i++) { var temp = [] for (var j = 0; j < 1000; j++) push(temp, j) } return 'ok'").max_ram(100000).equals("\"ok\"");

		// Create and discard many maps
		// Headroom 2x sur la version Map (entries plus lourdes que push) pour absorber la variance GC du runner CI sans perdre l'intent du test (cap << 1MB qui serait l'accumulation totale sans GC)
		code_v4_("for (var i = 0; i < 100; i++) { any temp = [:] for (var j = 0; j < 1000; j++) temp[j] = j } return 'ok'").max_ram(200000).equals("\"ok\"");

		// Recursive function that creates and discards arrays
		code_v4_("function work(n) { if (n == 0) return 0 var temp = [1, 2, 3, 4, 5] return work(n - 1) } return work(100)").max_ram(20000).equals("0");

		/**
		 * Complex data structure patterns
		 */
	}

	@Test
	public void testComplex_data_structure_patterns() throws Exception {
		section("Complex data structure patterns");
		// Graph-like structure (adjacency list) - use global
		code_v4("global graph = [:] for (var i = 0; i < 10; i++) graph[i] = [] for (var i = 0; i < 10; i++) for (var j = i + 1; j < 10; j++) { push(graph[i], j) push(graph[j], i) } return count(graph[0])").equals("9");

		// Matrix operations
		code_v4("function createMatrix(n) { var m = [] for (var i = 0; i < n; i++) { var row = [] for (var j = 0; j < n; j++) push(row, i * n + j) push(m, row) } return m } var mat = createMatrix(10) return mat[5][5]").equals("55");

		// Priority queue simulation - use global
		code_v4("global pq = [] function pqPush(val) { push(pq, val) sort(pq) } function pqPop() { return shift(pq) } for (var i = 10; i > 0; i--) pqPush(i) return pqPop()").equals("1");

		/**
		 * Edge cases with closures and memory
		 */
	}

	@Test
	public void testClosure_memory_edge_cases() throws Exception {
		section("Closure memory edge cases");
		// Closure capturing large array
		code_v4("var large = [] for (var i = 0; i < 1000; i++) push(large, i) var f = function() { return count(large) } return f()").equals("1000");

		// Multiple closures sharing state
		code_v4_("var shared = [0] var inc = function() { shared[0]++ } var get = function() { return shared[0] } for (var i = 0; i < 100; i++) inc() return get()").equals("100");

		// Nested closures
		code_v4_("function outer(x) { return function(y) { return function(z) { return x + y + z } } } return outer(1)(2)(3)").equals("6");

		/**
		 * Type coercion edge cases
		 */
	}

	@Test
	public void testType_coercion_edge_cases() throws Exception {
		section("Type coercion edge cases");
		// Mixed type arrays
		code_v4("var a = [1, 'two', 3.0, null, true] return count(a)").equals("5");

		// String coercion
		code_v4_("return 'value: ' + 42").equals("\"value: 42\"");
		code_v4_("return 'value: ' + null").equals("\"value: null\"");
		code_v4_("return 'value: ' + [1, 2, 3]").equals("\"value: [1, 2, 3]\"");

		// Numeric operations
		code_v4_("return 1 + 2.5").almost(3.5);
		code_v4_("return 1 * 2.5").almost(2.5);

		/**
		 * Boundary value tests
		 */
	}

	@Test
	public void testBoundary_values() throws Exception {
		section("Boundary values");
		// Large integers
		code_v4_("return 9223372036854775807").equals("9223372036854775807");
		code_v4_("var x = 9223372036854775807 return x + 1").equals("-9223372036854775808"); // Overflow

		// Empty structures
		code_v4("var a = [] return count(a)").equals("0");
		code_v4("any m = [:] return mapSize(m)").equals("0");
		code_v4("var s = '' return length(s)").equals("0");

		// Single element structures
		code_v4_("var a = [42] return a[0]").equals("42");
		code_v4_("var m = ['key': 'value'] return m['key']").equals("\"value\"");

		/**
		 * Stress test combining multiple patterns
		 */
	}

	@Test
	public void testCombined_stress_test() throws Exception {
		section("Combined stress test");
		// Tree with arrays at each node, limited recursion
		code_v4_("function buildTree(depth) { if (depth == 0) return ['leaf': true, 'data': [1, 2, 3]] return ['left': buildTree(depth - 1), 'right': buildTree(depth - 1), 'data': [depth]] } var tree = buildTree(3) return tree['data'][0]").equals("3");

		// Recursive array transformation
		code_v4("function transform(arr, depth) { if (depth == 0) return arr return transform(arrayMap(arr, x -> x * 2), depth - 1) } return transform([1, 2, 3, 4], 3)").equals("[8, 16, 24, 32]");

		// Dynamic programming pattern with memoization
		code_v4_("function fib(n, memo) { if (n <= 1) return n if (memo[n] != null) return memo[n] memo[n] = fib(n - 1, memo) + fib(n - 2, memo) return memo[n] } any memo = [:] return fib(30, memo)").equals("832040");

		/**
		 * Additional stress tests for OOM scenarios
		 */
	}

	@Test
	public void testTournamentMinuslike_stress_scenarios() throws Exception {
		section("Tournament-like stress scenarios");
		// Multiple sequential computations (like tournament rounds)
		code_v4("var results = [] for (var round = 0; round < 8; round++) { var scores = [] for (var i = 0; i < 100; i++) push(scores, randInt(0, 1000)) push(results, arrayMax(scores)) } return count(results)").equals("8");

		// Simulate 16 fights in first round (tournament pattern)
		code_v4("function simulateFight() { var moves = [] for (var turn = 0; turn < 64; turn++) { push(moves, [randInt(0, 10), randInt(0, 10)]) } return randInt(0, 2) } var winners = [] for (var i = 0; i < 16; i++) { var winner = simulateFight() push(winners, winner) } return count(winners)").equals("16");

		// Deep tree search with alpha-beta like pruning
		code_v4("function search(depth, alpha, beta, isMax) { if (depth == 0) return randInt(-100, 100) for (var i = 0; i < 3; i++) { var score = search(depth - 1, alpha, beta, !isMax) if (isMax) { alpha = max(alpha, score) } else { beta = min(beta, score) } if (beta <= alpha) break } return isMax ? alpha : beta } return search(5, -1000, 1000, true) >= -1000").equals("true");

		/**
		 * Value conversions edge cases
		 */
	}

	@Test
	public void testValue_conversions() throws Exception {
		section("Value conversions");
		// Integer to real
		code_v4_("real x = 42 return x").equals("42.0");
		code_v4_("function f(real r) { return r } return f(42)").equals("42.0");
		code_v4_("var a = [1.0, 2.0] a[0] = 5 return a[0]").equals("5"); // Array doesn't enforce element type

		// Real to integer (truncation)
		code_v4_("integer x = 42.9 return x").equals("42");
		code_v4_("function f(integer i) { return i } return f(42.9)").equals("42");

		// Non-null assertion
		code_v4_("function f() => integer? { return 5 } integer x = f()! return x").equals("5");
		code_v4_("function f() => integer? { return 5 } if (f()!) { return 1 } return 0").equals("1");
		code_v4_("class A { integer? v constructor(integer? v) { this.v = v } } var a = new A(3) if (a.v!) { return 1 } return 0").equals("1");

		// as Type.method() - the dot/call must apply to the cast result, not the type
		code_v4("class G { boolean check() { return true } } var m = ['a': new G()] if (!mapGet(m, 'a', new G()) as G.check()) { return 0 } return 1").equals("1");
		code_v4("class G { boolean check() { return true } } var m = ['a': new G()] var g = mapGet(m, 'a', new G()) as G if (g.check()) { return 1 } return 0").equals("1");
		// `test as Test.no()` should behave like `(test as Test).no()`
		code_v4_("class Test { public boolean no(){ return false } } var test = new Test() if (test as Test.no()) { return 1 } return 0").equals("0");
		code_v4_("class Test { public boolean no(){ return false } } var test = new Test() return '' + (test as Test.no()) + ',' + ((test as Test).no())").equals("\"false,false\"");

		// Prefix operators with as - precedence regression tests
		code_v4_("var count = 0 if (++count == 1) { return count } return -1").equals("1");
		code_v4_("function f(x) { return x } var i = 3 return f(i += 2)").equals("5");

		// Boolean conversions
		code_v4_("return !!1").equals("true");
		code_v4_("return !!0").equals("false");
		code_v4_("return !!''").equals("false");
		code_v4_("return !!'hello'").equals("true");
		code_v4_("return !![]").equals("false"); // Empty array is falsy in LeekScript
		code_v4_("return !![1]").equals("true"); // Non-empty array is truthy
		code_v4_("return !!null").equals("false");

		// String conversions
		code_v4_("return '' + 42").equals("\"42\"");
		code_v4_("return '' + 3.14").equals("\"3.14\"");
		code_v4_("return '' + true").equals("\"true\"");
		code_v4_("return '' + false").equals("\"false\"");
		code_v4_("return '' + null").equals("\"null\"");

		// Array type declarations
		code_v4_("Array<integer> a = [1, 2, 3] return a").equals("[1, 2, 3]");
		code_v4_("Array<real> a = [1.0, 2.0, 3.0] return a").equals("[1.0, 2.0, 3.0]");
		code_v4_("any a = [1, 2, 3] Array<integer> b = a return b").equals("[1, 2, 3]");

		/**
		 * Complex assignments - nested maps and chained assignments
		 */
	}

	@Test
	public void testComplex_assignments() throws Exception {
		section("Complex assignments");
		// Simple chained assignment
		code_v4_("var a var b a = b = 5 return [a, b]").equals("[5, 5]");
		code_v4_("var a var b var c a = b = c = 10 return [a, b, c]").equals("[10, 10, 10]");

		// Assignment in expression
		code_v4_("var x = 0 return (x = 5) + 3").equals("8");
		code_v4_("var x = 0 var y = (x = 10) return [x, y]").equals("[10, 10]");

		// Nested map assignment (the buggy case)
		code_v4_("global Map x x = [:]").equals("[:]");
		code_v4_("global x global y x = (y = [:])").equals("[:]");
		code_v4_("global x global y = [1:2] x = (y[1] = [:])").equals("[:]");
		code_v4_("var z = 2 global x global y = [1:2] x = (y[z] = [:])").equals("[:]");

		// Complex nested map types
		code_v4_("global Map<integer, Map<integer, boolean>> x x = (x[1] = [:]) x").equals("[:]");
		code_v4_("global Map<integer, Map<integer, Map<integer, boolean>>> y = [:] global Map<integer, Map<integer, boolean>> x x = (y[5] = [:]) x").equals("[:]");

		// Triple nested assignment
		code_v4_("any a = [:] any b = [:] any c = [:] a[1] = b b[2] = c c[3] = 'value' return a[1][2][3]").equals("\"value\"");

		// Assignment with computed index
		code_v4_("var e = 2 var f = 4 global x global y = [1:2] x = (y[e | f << 2] = [:])").equals("[:]");

		// Array element assignment in expression
		code_v4_("var a = [0, 0, 0] var x = (a[1] = 42) return [a, x]").equals("[[0, 42, 0], 42]");

		// Compound assignment in nested structure
		code_v4_("any m = ['a': 10] m['a'] += 5 return m['a']").equals("15");
		code_v4_("var a = [[1, 2], [3, 4]] a[0][1] += 10 return a").equals("[[1, 12], [3, 4]]");

		/**
		 * Type inference and conversion in functions
		 */
	}

	@Test
	public void testType_inference_in_functions() throws Exception {
		section("Type inference in functions");
		// Return type inference
		code_v4_("function f() { return 42 } integer x = f() return x").equals("42");
		code_v4_("function f() { return [1, 2, 3] } Array<integer> x = f() return x").equals("[1, 2, 3]");

		// Generic function call type handling
		code_v4_("function f(x) { return x } return f(42)").equals("42");
		code_v4_("function f(x) { return x } return f('hello')").equals("\"hello\"");
		code_v4_("function f(x) { return x } return f([1, 2, 3])").equals("[1, 2, 3]");

		// Type checking with typeOf
		code_v4_("any x = 42 if (typeOf(x) == 1) { return x + 1 } return 0").equals("43"); // 1 = integer type
		code_v4("any x = 'hello' if (typeOf(x) == 3) { return length(x) } return 0").equals("5"); // 3 = string type

		/**
		 * Edge cases with operators and assignments
		 */
	}

	@Test
	public void testOperator_assignment_edge_cases() throws Exception {
		section("Operator assignment edge cases");
		// Increment/decrement with side effects
		code_v4_("var x = 5 var y = x++ return [x, y]").equals("[6, 5]");
		code_v4_("var x = 5 var y = ++x return [x, y]").equals("[6, 6]");
		code_v4_("var a = [1, 2, 3] var i = 0 a[i++] = 10 return [a, i]").equals("[[10, 2, 3], 1]");

		// Compound operators with type promotion
		code_v4_("var x = 5 x += 2.5 return x").almost(7.5);
		code_v4_("var x = 10 x /= 4 return x").almost(2.5);

		// Bitwise compound operators
		code_v4_("var x = 12 x |= 5 return x").equals("13");
		code_v4_("var x = 12 x &= 5 return x").equals("4");
		code_v4_("var x = 12 x <<= 2 return x").equals("48");
		code_v4_("var x = 12 x >>= 2 return x").equals("3");

		/**
		 * Map/Array access patterns that could cause issues
		 */
	}

	@Test
	public void testAccess_pattern_edge_cases() throws Exception {
		section("Access pattern edge cases");
		// Chained access
		code_v4_("var a = [[1, 2], [3, 4], [5, 6]] return a[1][1]").equals("4");
		code_v4_("any m = ['a': ['b': ['c': 42]]] return m['a']['b']['c']").equals("42");

		// Access with function call as index
		code_v4_("function idx() { return 1 } var a = [10, 20, 30] return a[idx()]").equals("20");
		code_v4_("function key() { return 'x' } any m = ['x': 42] return m[key()]").equals("42");

		// Modify through access
		code_v4_("var a = [[1, 2], [3, 4]] a[0][0] = 99 return a").equals("[[99, 2], [3, 4]]");
		code_v4_("any m = ['a': ['b': 1]] m['a']['b'] = 99 return m").equals("[\"a\" : [\"b\" : 99]]");

		// Null-safe access patterns
		code_v4_("any m = [:] var x = m['missing'] return x == null").equals("true");
		code_v4_("var a = [] var x = a[999] return x == null").equals("true");

		/**
		 * Reference and copy semantics
		 */
	}

	@Test
	public void testMap_array_access_type_mismatch() throws Exception {
		section("Map array access type mismatch");
		// Bug: typed Map + function with -> Array<integer>? return type
		// cache[key] returns Array<integer>|null, cache[key][idx] returns integer|null
		// In non-strict mode, UNSAFE_DOWNCAST in return should NOT produce a warning
		code_v4_("global Map<string, Array<integer>> cache = [:] function findBest() -> Array<integer> { return [1, 2, 3] } function getFromCache(string key, integer idx) -> Array<integer>? { if (key == '') return null cache[key] = findBest() return cache[key][idx] } return getFromCache('k', 0)").noWarning();
		// In strict mode, DANGEROUS_CONVERSION warning is expected
		code_strict_v4_("global Map<string, Array<integer>> cache = [:] function findBest() -> Array<integer> { return [1, 2, 3] } function getFromCache(string key, integer idx) -> Array<integer>? { if (key == '') return null cache[key] = findBest() return cache[key][idx] } return getFromCache('k', 0)").warning(Error.MAY_NOT_BE_INDEXABLE);
	}

	@Test
	public void testReference_vs_copy_semantics() throws Exception {
		section("Reference vs copy semantics");
		// Array reference behavior
		code_v4("var a = [1, 2, 3] var b = a push(b, 4) return a").equals("[1, 2, 3, 4]");
		code_v4("var a = [1, 2, 3] var b = clone(a) push(b, 4) return a").equals("[1, 2, 3]");

		// Map reference behavior
		code_v4_("any a = ['x': 1] any b = a b['y'] = 2 return a").equals("[\"x\" : 1, \"y\" : 2]");
		code_v4("any a = ['x': 1] any b = clone(a) b['y'] = 2 return mapSize(a)").equals("1");

		// Nested structure reference
		code_v4_("var outer = [[1, 2, 3]] var inner = outer[0] inner[0] = 99 return outer").equals("[[99, 2, 3]]");

		// Function parameter reference
		code_v4("function modify(arr) { push(arr, 99) } var a = [1, 2, 3] modify(a) return a").equals("[1, 2, 3, 99]");
	}

	/**
	 * Couvre le cache de matching brackets pré-calculé à la lex (LexicalParser.computeMatchingBrackets)
	 * et son utilisation dans WordCompiler.skipToMatchingBraceFirstPass + le skip de default
	 * value dans la signature. Le cache stocke matchIdx+1 (0 = pas de match) ; un off-by-one
	 * dans le décodage ou un mismatch cross-type (`{[}` ne doit pas matcher `{` et `}`)
	 * casserait silencieusement ces skips.
	 */
	@Test
	public void testBracketMatchingCache() throws Exception {
		section("Bracket matching cache");
		// Deep nesting de chaque type — exerce le stack interne
		code_v4_("function f() { return ((((((1)))))) } return f()").equals("1");
		code_v4_("return [[[[[1]]]]][0][0][0][0][0]").equals("1");
		// Mixed brackets imbriqués cross-type — firstPass skip body via le cache, le `{` matche bien son `}`
		code_v4_("function f() { var a = [[1, [2, 3]], [4]] return a[0][1][0] } return f()").equals("2");
		// Default value contenant des sous-expressions parenthésées + arrays + objects :
		// le skip default value dans la signature utilise le cache pour sauter en O(1)
		code_v4_("function f(any a = [1, [2, 3]], any b = ['x' : (1 + 2) * 3]) { return [a, b] } return f()").equals("[[1, [2, 3]], [\"x\" : 9]]");
		// Classe avec method dont le body contient des accolades imbriquées (object literal)
		code_v4_("class A { public m() { var o = ['a' : ['b' : 1]] return o['a']['b'] } } return new A().m()").equals("1");
	}


	@Test
	public void testCoalesceAssignForms() throws Exception {
		section("??= : variable, élément, champ, liés une seule fois");
		code("var x = null x ??= 42 return x").equals("42");
		code("var t = [1, null] t[1] ??= 5 return t").equals("[1, 5]");
		code("global n = 0 function f() { n++ return [null] } f()[0] ??= 3 return n").equals("1");
		code("global n = 0 var t = [null] function k() { n++ return 0 } function two() { return 2 } t[k()] ??= two() return [t, n]").equals("[[2], 1]");
		code_v2_("class A { x = null } global n = 0 global a = new A() function f() { n++ return a } function one() { return 1 } f().x ??= one() return [a.x, n]").equals("[1, 1]");
		code_v2_("class A { static s = null static m() { s ??= 4 return s } } return A.m()").equals("4");
		code_v2_("class A { x = 2 m() { x ??= 3 return x } } return new A().m()").equals("2");
	}
}
