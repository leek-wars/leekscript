package test;


import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import leekscript.common.Error;
import leekscript.common.Type;
import leekscript.runner.AI;
import leekscript.runner.LeekFunctions;
import leekscript.runner.values.IntegerIntervalLeekValue;
import leekscript.runner.values.RealIntervalLeekValue;

@ExtendWith(SummaryExtension.class)
public class TestInterval extends TestCommon {

		@Test
	public void testInterval_constructor() throws Exception {
		section("Interval.constructor()");
		code("return [..]").equals("[..]");
		code("return [1..2]").equals("[1..2]");
		code_v1("return [1.0..2.0]").equals("[1..2]");
		code_v2_("return [1.0..2.0]").equals("[1.0..2.0]");
		code("return [-10..-2]").equals("[-10..-2]");
		code("return [1 * 5 .. 8 + 5]").equals("[5..13]");
		code("return ]-∞..5]").equals("]-∞..5]");
		code("return ]-∞..∞[").equals("]-∞..∞[");
		code("return ]-Infinity..Infinity[").equals("]-∞..∞[");
		code_v1("return ]-Infinity..1]").equals("]-∞..1]");
		code_v2_("return ]-Infinity..1]").equals("]-∞..1.0]");
		code_v1("return [1..Infinity[").equals("[1..∞[");
		code_v2_("return [1..Infinity[").equals("[1.0..∞[");
		code("return ]..[").equals("]-∞..∞[");
		code("return ]..1]").equals("]-∞..1]");
		code("return [1..[").equals("[1..∞[");
		code_v1("return ]..1.0]").equals("]-∞..1]");
		code_v2_("return ]..1.0]").equals("]-∞..1.0]");
		code_v1("return [1.0 ..[").equals("[1..∞[");
		code_v2_("return [1.0 ..[").equals("[1.0..∞[");
		code("[1..2]").ops(2);
		code_v3_("Interval a = new Interval() return a").equals("[..]");
	}

	@Test
	public void testInterval_indexInBounds() throws Exception {
		section("Interval with an index access in its end bound");
		code("var t = [1, 5, 9] return [t[0]..t[2]]").equals("[1..9]");
		code("var t = [[1, 5]] return [0..t[0][1]]").equals("[0..5]");
		code("var t = [1, 5] return [t[0]..t[1][").equals("[1..5[");
		code_v4_("var t = [1, 5] return [0..t?[1]]").equals("[0..5]");
		code_v3_("class E { public final integer type public final Interval power public constructor(Array<real> e) { this.type = e[0] this.power = [e[1]..e[2]] } } var x = new E([1.7, 2.5, 3.0]) return [x.type, x.power]").equals("[1, [2.5..3.0]]");
		// The `[` still closes a right-open interval
		code("var i = [1..5[var t = [7] return t[0]").equals("7");
		code("var n = 3 var a = [[0..n[] return a").equals("[[0..3[]");
		code("var n = 3 var a = [[0..n[, [1]] return a").equals("[[0..3[, [1]]");
		code("function f(x) { return x } var n = 3 return f([0..n[)").equals("[0..3[");
		code_v1_4("var n = 3 var x = 2 return count([[0..n[x])").equals("2");
		code("var n = 3 var t = 7 return [[0..n[ t][0]").equals("[0..3[");
	}

	@Test
	public void testInterval_intervalMin() throws Exception {
		section("Interval.intervalMin");
		// Comme valeur : les deux versions (bornes entières ou réelles) choisies à l'exécution
		code_v2_("var f = intervalMin return [f([1..5]), f([1.5..4.5])]").equals("[1, 1.5]");
		code_v2_("var f = intervalMax return [f([1..5]), f([1.5..4.5])]").equals("[5, 4.5]");
		// L'ancienne version retenue garde son comportement (pas entier sur un intervalle entier), l'autre s'y ajoute
		code_v2_("var f = intervalToArray return [f([1..5], 2), f([1.0..2.0], 0.5)]").equals("[[1.0, 3.0, 5.0], [1.0, 1.5, 2.0]]");
		code_v2_("var f = intervalMin return f(12)").equals("0");
		code_v2_("var f = intervalSize return [f([1..5]), f([1.5..4.5])]").equals("[4, 3.0]");
		code("return intervalMin([1..2])").equals("1");
		code("return intervalMin([1.0 .. 2.0])").almost(1.0);
		code("return intervalMin([-10..-2])").equals("-10");
		code("return intervalMin([-10.0 .. -2.0])").almost(-10.0);
		code("return intervalMin([1 * 5 .. 8 + 5])").equals("5");
		code("return intervalMin([1..1])").equals("1");
		code("return intervalMin([1..0])").equals("1");
		code("return intervalMin(]..[)").equals("-∞");
		code("intervalMin([1..2])").ops(3);
		code_v3_("Interval inter = [1..10] integer min = -intervalMin(inter) return min").equals("-1");
	}

	@Test
	public void testInterval_intervalMax() throws Exception {
		section("Interval.intervalMax");
		code("return intervalMax([1..2])").equals("2");
		code("return intervalMax([1.0 .. 2.0])").almost(2.0);
		code("return intervalMax([-10..-2])").equals("-2");
		code("return intervalMax([-10.0 .. -2.0])").almost(-2.0);
		code("return intervalMax([1 * 5 .. 8 + 5])").equals("13");
		code("return intervalMax([1..1])").equals("1");
		code("return intervalMax([1..0])").equals("0");
		code("return intervalMax(]..[)").equals("∞");
		code("intervalMax([1..2])").ops(3);
	}

	@Test
	public void testInterval_intervalSize() throws Exception {
		section("Interval.intervalSize");
		code("return intervalSize([1..10])").equals("9");
		code_v2_("return intervalSize([1.5 .. 10.0])").almost(8.5);
		code("return intervalSize([-10..-2])").equals("8");
		code("return intervalSize(]1..5[)").equals("4");
		code("return intervalSize([1..1])").equals("0");
		code("return intervalSize([1..0])").equals("0");
		code_v1("return intervalSize([..])").equals("0");
		code_v2_("return intervalSize([..])").equals("0.0");
		code("return intervalSize(]..[)").equals("∞");
		code("return intervalSize(]..1.5])").equals("∞");
		code("return intervalSize([-5000000000000000000..5000000000000000000])").equals("9223372036854775807");
		code_strict_v4_("Interval i = [1.5..10]; return intervalSize(i)").almost(8.5);
		code("intervalSize([1..2])").ops(3);
		// Un intervalle converti en nombre vaut sa taille
		code("var i = [1..10]; return i * 2").equals("18");
		code("var i = [1..10]; return -i").equals("-9");
		code_v4_("any i = [1..10]; integer x = i; return x").equals("9");
	}

	@Test
	public void testInterval_intervalIsEmpty() throws Exception {
		section("Interval.intervalIsEmpty");
		code("return intervalIsEmpty([..])").equals("true");
		code("return intervalIsEmpty([1..2])").equals("false");
		code("return intervalIsEmpty([-10..-2])").equals("false");
		code("return intervalIsEmpty([1..1])").equals("false");
		code("return intervalIsEmpty([1..0])").equals("true");
		code("return intervalIsEmpty([1..[)").equals("false");
		code("return intervalIsEmpty(]..[)").equals("false");
		code("return intervalIsEmpty(]1..1])").equals("true");
		code("return intervalIsEmpty([1..1[)").equals("true");
		code("return intervalIsEmpty(]1..1[)").equals("true");
		code("return intervalIsEmpty(]1.5..1.5])").equals("true");
		code("return intervalIsEmpty([1.5..1.5])").equals("false");
		code("intervalIsEmpty([1..2])").ops(3);
	}

	@Test
	public void testInterval_as_boolean() throws Exception {
		section("Interval as boolean");
		code("return !![1..2]").equals("true");
		code("return !![-10..-2]").equals("true");
		code("return !![1..1]").equals("true");
		code("return !![1..0]").equals("false");
		code("return !![1..[").equals("true");
	}

	@Test
	public void testInterval_intervalIsBounded() throws Exception {
		section("Interval.intervalIsBounded");
		code("return intervalIsBounded([1..2])").equals("true");
		code("return intervalIsBounded(]..-2])").equals("false");
		code("return intervalIsBounded([1..[)").equals("false");
		code("return intervalIsBounded(]..[)").equals("false");
		code("intervalIsBounded([1..2])").ops(3);
	}

	@Test
	public void testInterval_intervalIsLeftBounded() throws Exception {
		section("Interval.intervalIsLeftBounded");
		code("return intervalIsLeftBounded([1..[)").equals("true");
		code("return intervalIsLeftBounded(]..2])").equals("false");
		code("intervalIsLeftBounded([1..2])").ops(3);
	}

	@Test
	public void testInterval_intervalIsRightBounded() throws Exception {
		section("Interval.intervalIsRightBounded");
		code("return intervalIsRightBounded([1..[)").equals("false");
		code("return intervalIsRightBounded(]..2])").equals("true");
		code("intervalIsRightBounded([1..2])").ops(3);
	}

	@Test
	public void testInterval_in() throws Exception {
		section("Interval.in");
		code("return 1 in [1..2]").equals("true");
		code("return 1 in [-1..[").equals("true");
		code("return 1 in ]..[").equals("true");
		code("return 1 in [..]").equals("false");
		code("return Infinity in ]..[").equals("true");
		code("return -Infinity in ]..[").equals("true");
		code("return 1 in [0..2]").equals("true");
		code("return 2 in [1..2]").equals("true");
		code("return 3 in [1..2]").equals("false");
		code("return 0 in [1..2]").equals("false");
		code("return 1 in [1..1]").equals("true");
		code("return 1 in [2..1]").equals("false");
		code_strict_v4_("boolean x = 1 in [1..1] return x").equals("true");
		code("1 in [1..2]").ops(4);
		code("return 2 in [1..2[").equals("false");
		code("return 1 in ]1..2[").equals("false");
		code("return 2.0 in [1.0 ..2.0[").equals("false");
		code("return 1.0 in ]1.0 ..2.0[").equals("false");
		code("return Infinity in [0..[").equals("true");
		code_v3_("return Integer.MAX_VALUE in [0.0 ..[").equals("true");
	}

	@Test
	public void testInterval_intervalContains() throws Exception {
		section("Interval.intervalContains");
		code("return intervalContains([1..2], 1)").equals("true");
		code("return intervalContains([1..2], 2)").equals("true");
		code("return intervalContains([1..2], 3)").equals("false");
		code("return intervalContains([1..2], 0)").equals("false");
		code("return intervalContains([1..2], 1.5)").equals("true");
		code("return intervalContains([1..1], 1)").equals("true");
		code("return intervalContains([2..1], 1)").equals("false");
		code("return intervalContains([1..2[, 2)").equals("false");
		code("return intervalContains(]1..2[, 1)").equals("false");
		code("return intervalContains([1.0..2.0], 1.5)").equals("true");
		code("return intervalContains([1.0..2.0[, 2.0)").equals("false");
		code("var x = 2 return intervalContains([1..3], x)").equals("true");
		code("function f(x) { return intervalContains([1..3], x) } return f(2)").equals("true");
		code("function f(x) { return intervalContains([1..3], x) } return f(1.5)").equals("true");
		code("function f(x) { return intervalContains([1..3], x) } return f(5)").equals("false");
	}

	@Test
	public void testInterval_typing() throws Exception {
		section("Interval typing");
		code_strict_v4_("Interval i = [0..[ return i instanceof Interval").equals("true");
		code_v2_("return [0..1].class").equals("<class Interval>");
	}

	@Test
	public void testInterval_intervalAverage() throws Exception {
		section("Interval.intervalAverage");
		code_v1("return intervalAverage([1..2]);").equals("1,5");
		code_v2_("return intervalAverage([1..2]);").almost(1.5);
		code("return intervalAverage([-10..10]);").almost(0.0);
		code("return intervalAverage([1..1]);").almost(1.0);
		code("return intervalAverage([1..0]);").equals("NaN");
		code("return intervalAverage(]..1]);").equals("-∞");
		code("return intervalAverage([1..[)").equals("∞");
		code("return intervalAverage(]..[)").equals("NaN");
		code("return intervalAverage(]0..5]);").almost(3.0);
		code("intervalAverage([1..2])").ops(5);
	}

	@Test
	public void testInterval_intervalIntersection() throws Exception {
		section("Interval.intervalIntersection");
		code("return intervalIntersection([1..2], [1..2])").equals("[1..2]");
		code("return intervalIntersection([1..2], [1..3])").equals("[1..2]");
		code("return intervalIntersection([1..2], [0..1])").equals("[1..1]");
		code("return intervalIntersection([1..2], [-1..0])").equals("[1..0]");
		code("return intervalIntersection([-1..2], [1..[)").equals("[1..2]");
		code("return intervalIntersection([1..2], ]..1])").equals("[1..1]");
		code_v1("return intervalIntersection([1..2], ]..[)").equals("[1..2]");
		code_v2_("return intervalIntersection([1..2], ]..[)").equals("[1.0..2.0]");
		code("return intervalIntersection(]..2], [1..[)").equals("[1..2]");
		code("intervalIntersection([1..2], [1..2])").ops(7);
	}

	@Test
	public void testInterval_intervalCombine() throws Exception {
		section("Interval.intervalCombine");
		code("return intervalCombine([1..2], [1..2])").equals("[1..2]");
		code_v1("return intervalCombine([1.0 .. 2.0], [1.0 .. 2.0])").equals("[1..2]");
		code_v2_("return intervalCombine([1.0 .. 2.0], [1.0 .. 2.0])").equals("[1.0..2.0]");
		code("return intervalCombine([1..2], [1..3])").equals("[1..3]");
		code("return intervalCombine([1..2], [0..1])").equals("[0..2]");
		code("return intervalCombine([1..2], [-1..0])").equals("[-1..2]");
		code("return intervalCombine([-1..2], [1..[)").equals("[-1..∞[");
		code("return intervalCombine([1..2], ]..1])").equals("]-∞..2]");
		code("return intervalCombine([1..2], ]..[)").equals("]-∞..∞[");
		code("return intervalCombine(]..2], [1..[)").equals("]-∞..∞[");
		code("intervalCombine([1..2], [1..2])").ops(7);
		code("var a = [1..10] var b = [5..20] return intervalCombine(a, b)").equals("[1..20]");
		code_v1("var a = [1..10] var b = [5.0..20.0] return intervalCombine(a, b)").equals("[1..20]");
		code_v2_("var a = [1..10] var b = [5.0..20.0] return intervalCombine(a, b)").equals("[1.0..20.0]");
		code_v1("var a = [1.0..10.0] var b = [5..20] return intervalCombine(a, b)").equals("[1..20]");
		code_v2_("var a = [1.0..10.0] var b = [5..20] return intervalCombine(a, b)").equals("[1.0..20.0]");
		code("var a = [1..10] var b = [5..20] return intervalIntersection(a, b)").equals("[5..10]");
		code_v2_("var a = [1.0..2.0] var b = ]..5] return intervalCombine(a, b)").equals("]-∞..5.0]");
		code_v2_("return intervalCombine(]..5], [1.0..2.0])").equals("]-∞..5.0]");
		code_v2_("var a = [1.0..2.0] var b = [0..[ return intervalCombine(a, b)").equals("[0.0..∞[");
		code_v2_("return intervalIntersection(]..5], ]..2.0])").equals("]-∞..2.0]");
		code_v2_("var a = ]..2.0] var b = ]..5] return intervalIntersection(a, b)").equals("]-∞..2.0]");
	}

	/**
	 * Chaque signature déclarée dans LeekFunctions pour un intervalle concret doit exister en Java :
	 * sinon l'IA passe l'analyse mais l'appel généré ne compile pas (COMPILE_JAVA en combat).
	 */
	@Test
	public void testInterval_declaredVersionsExistInJava() throws Exception {
		var missing = new java.util.ArrayList<String>();
		int checked = 0;
		for (var f : LeekFunctions.getStandardFunctions().values()) {
			if (!"Interval".equals(f.getStandardClass())) continue;
			for (var v : f.getVersions()) {
				if (v.arguments.length == 0) continue;
				var receiver = javaClass(v.arguments[0]);
				if (receiver == null || receiver.isPrimitive()) continue;
				var params = new Class<?>[v.arguments.length];
				params[0] = AI.class;
				boolean mappable = true;
				for (int i = 1; i < v.arguments.length; i++) {
					params[i] = javaClass(v.arguments[i]);
					if (params[i] == null) { mappable = false; break; }
				}
				if (!mappable) continue;
				checked++;
				try {
					receiver.getMethod(f.getName(), params);
				} catch (NoSuchMethodException e) {
					missing.add(receiver.getSimpleName() + "." + f.getName() + java.util.Arrays.toString(v.arguments));
				}
			}
		}
		Assertions.assertTrue(checked > 10, "trop peu de signatures vérifiées : " + checked);
		Assertions.assertEquals(java.util.List.of(), missing);
	}

	private static Class<?> javaClass(Type type) {
		if (type == Type.INTEGER_INTERVAL) return IntegerIntervalLeekValue.class;
		if (type == Type.REAL_INTERVAL) return RealIntervalLeekValue.class;
		if (type == Type.INT) return long.class;
		if (type == Type.REAL) return double.class;
		return null;
	}

	@Test
	public void testInterval_strictGenericInterval() throws Exception {
		section("Interval : fonctions sur un Interval générique en strict");
		// Un Interval est entier ou réel : les versions entière et réelle le couvrent à elles deux
		code_strict_v4_("Interval i = [1..10]; return intervalMin(i)").noWarning();
		code_strict_v4_("Interval i = [1..10]; return intervalMax(i)").noWarning();
		code_strict_v4_("Interval i = [1..10]; return intervalSize(i)").noWarning();
		code_strict_v4_("Interval i = [1..10]; return intervalToArray(i, 0.5)").noWarning();
		code_strict_v4_("Interval i = [1..10]; return intervalToSet(i)").noWarning();
		code_strict_v4_("Interval i = [1..10]; return intervalIntersection(i, i)").noWarning();
		code_strict_v4_("Interval i = [1..10]; return intervalMin(i)").equals("1");
		code_strict_v4_("Interval i = [1.5..10]; return intervalMax(i)").equals("10.0");
		code_strict_v4_("Interval i = [1..3]; return intervalToArray(i)").equals("[1, 2, 3]");
		code_strict_v4_("Interval i = [1..10]; Interval j = [5.5..20]; return intervalIntersection(i, j)").equals("[5.5..10.0]");
		code_strict_v4_("any x = [1..2]; return intervalMin(x)").warning(Error.DANGEROUS_CONVERSION);
	}

	@Test
	public void testInterval_intervalToArray() throws Exception {
		section("Interval.intervalToArray()");
		code_v1("return intervalToArray([1.0 ..2.0])").equals("[1, 2]");
		code_v2_("return intervalToArray([1.0 ..2.0])").equals("[1.0, 2.0]");
		code_v1("return intervalToArray([-2.0 ..2.0])").equals("[-2, -1, 0, 1, 2]");
		code_v2_("return intervalToArray([-2.0 ..2.0])").equals("[-2.0, -1.0, 0.0, 1.0, 2.0]");
		code_v1("return intervalToArray([1.0 ..1.0])").equals("[1]");
		code_v2_("return intervalToArray([1.0 ..1.0])").equals("[1.0]");
		code("return intervalToArray([1.0 ..0.0])").equals("[]");
		code("return intervalToArray([1.0 ..[)").equals("null");
		code("return intervalToArray([1..2])").equals("[1, 2]");
		code("return intervalToArray([-2..2])").equals("[-2, -1, 0, 1, 2]");
		code("return intervalToArray([1..1])").equals("[1]");
		code("return intervalToArray([1..0])").equals("[]");
		code("return intervalToArray([1..[)").equals("null");
		code("return intervalToArray([1..5[)").equals("[1, 2, 3, 4]");
		code("return intervalToArray(]1..5[)").equals("[2, 3, 4]");
		code_v1_3("intervalToArray([1..2])").ops(12);
		code_v4_("intervalToArray([1..2])").ops(6);
	}

	@Test
	public void testInterval_intervalToArray_2() throws Exception {
		section("Interval.intervalToArray(<step>)");
		code_v1("return intervalToArray([1.0 ..2.0], 0.8);").equals("[1, 1,8]");
		code_v2_("return intervalToArray([1.0 ..2.0], 0.8);").equals("[1.0, 1.8]");
		code_v1("return intervalToArray([1.0 ..2.0], 2);").equals("[1]");
		code_v2_("return intervalToArray([1.0 ..2.0], 2);").equals("[1.0]");
		code_v1("return intervalToArray([-10.0 ..10.0], 5);").equals("[-10, -5, 0, 5, 10]");
		code_v2_("return intervalToArray([-10.0 ..10.0], 5);").equals("[-10.0, -5.0, 0.0, 5.0, 10.0]");
		code_v1("return intervalToArray([1.0 ..1.0], 7);").equals("[1]");
		code_v2_("return intervalToArray([1.0 ..1.0], 7);").equals("[1.0]");
		code("return intervalToArray([1.0 ..0.0], 2);").equals("[]");
		code("return intervalToArray([1.0 ..[, 2);").equals("null");
		code_v1("return intervalToArray([1..2], 0.8);").equals("[1, 1,8]");
		code_v2_("return intervalToArray([1..2], 0.8);").equals("[1.0, 1.8]");
		code("return intervalToArray([1..2], 2);").equals("[1]");
		code("return intervalToArray([-10..10], 5);").equals("[-10, -5, 0, 5, 10]");
		code("return intervalToArray([1..1], 7);").equals("[1]");
		code("return intervalToArray([1..0], 2);").equals("[]");
		code("return intervalToArray([1..[, 2);").equals("null");
		// Un pas nul vaut 1 (comme range()) au lieu de remplir la RAM
		code("return intervalToArray([1..3], 0);").equals("[1, 2, 3]");
		code_v2_("return intervalToArray([1..3], 0.0);").equals("[1.0, 2.0, 3.0]");
		code_v2_("return intervalToArray([1.0..3.0], 0);").equals("[1.0, 2.0, 3.0]");
	}

	@Test
	public void testInterval_intervalToArray_3() throws Exception {
		section("Interval.intervalToArray(<negative step>)");
		code_v1("return intervalToArray([1.0 ..2.0], -0.8);").equals("[2, 1,2]");
		code_v2_("return intervalToArray([1.0 ..2.0], -0.8);").equals("[2.0, 1.2]");
		code_v1("return intervalToArray([1.0 ..2.0], -2);").equals("[2]");
		code_v2_("return intervalToArray([1.0 ..2.0], -2);").equals("[2.0]");
		code_v1("return intervalToArray([-10.0 ..10.0], -5);").equals("[10, 5, 0, -5, -10]");
		code_v2_("return intervalToArray([-10.0 ..10.0], -5);").equals("[10.0, 5.0, 0.0, -5.0, -10.0]");
		code_v1("return intervalToArray([1.0 ..1.0], -7);").equals("[1]");
		code_v2_("return intervalToArray([1.0 ..1.0], -7);").equals("[1.0]");
		code("return intervalToArray([1.0 ..0.0], -2);").equals("[]");
		code_v1("return intervalToArray([1..2], -0.8);").equals("[2, 1,2]");
		code_v2_("return intervalToArray([1..2], -0.8);").equals("[2.0, 1.2]");
		code("return intervalToArray([1..2], -2);").equals("[2]");
		code("return intervalToArray([-10..10], -5);").equals("[10, 5, 0, -5, -10]");
		code("return intervalToArray([1..1], -7);").equals("[1]");
		code("return intervalToArray([1..0], -2);").equals("[]");
		code("return intervalToArray([0..5], -1);").equals("[5, 4, 3, 2, 1, 0]");
		code("return intervalToArray([0..5[, -1);").equals("[4, 3, 2, 1, 0]");
		code("return intervalToArray(]0..5[, -1);").equals("[4, 3, 2, 1]");
	}

	@Test
	public void testInterval_intervalToSet() throws Exception {
		section("Interval.intervalToSet()");
		code_v4_("return intervalToSet([1.0 ..2.0])").equals("<1.0, 2.0>");
		code_v4_("return intervalToSet([-2.0 ..2.0])").equals("<-2.0, -1.0, 0.0, 1.0, 2.0>");
		code_v4_("return intervalToSet([1.0 ..1.0])").equals("<1.0>");
		code_v4_("return intervalToSet([1.0 ..0.0])").equals("<>");
		code_v4_("return intervalToSet([1.0 ..[)").equals("null");
		code_v4_("return intervalToSet([1..2])").equals("<1, 2>");
		code_v4_("return intervalToSet([-2..2])").equals("<-2, -1, 0, 1, 2>");
		code_v4_("return intervalToSet([1..1])").equals("<1>");
		code_v4_("return intervalToSet([1..0])").equals("<>");
		code_v4_("return intervalToSet([1..[)").equals("null");
		code_v4_("return intervalToSet([1..5[)").equals("<1, 2, 3, 4>");
		code_v4_("return intervalToSet(]1..5[)").equals("<2, 3, 4>");
		code_v4_("intervalToSet([1..2])").ops(6);
	}

	@Test
	public void testInterval_stepOverflow() throws Exception {
		section("Interval : pas entier au bord des entiers");
		code_v4_("return intervalToSet([0..9223372036854775806], 4611686018427387904)").equals("<0, 4611686018427387904>");
		code_v4_("return intervalToArray([0..9223372036854775806], 4611686018427387904)").equals("[0, 4611686018427387904]");
		code_v4_("return intervalToArray([-9223372036854775807..9223372036854775806], -4611686018427387904)").equals("[9223372036854775806, 4611686018427387902, -2, -4611686018427387906]");
		code_v4_("return intervalToSet([1..10], 3)").equals("<1, 4, 7, 10>");
		code_v4_("return intervalToSet([1..10], -3)").equals("<10, 7, 4, 1>");
	}

	@Test
	public void testInterval_intervalToSet_2() throws Exception {
		section("Interval.intervalToSet(<step>)");
		code_v4_("return intervalToSet([1.0 ..2.0], 0.8);").equals("<1.0, 1.8>");
		code_v4_("return intervalToSet([1.0 ..2.0], 2);").equals("<1.0>");
		code_v4_("return intervalToSet([-10.0 ..10.0], 5);").equals("<-10.0, -5.0, 0.0, 5.0, 10.0>");
		code_v4_("return intervalToSet([1.0 ..1.0], 7);").equals("<1.0>");
		code_v4_("return intervalToSet([1.0 ..0.0], 2);").equals("<>");
		code_v4_("return intervalToSet([1.0 ..[, 2);").equals("null");
		code_v4_("return intervalToSet([1..2], 0.8);").equals("<1.0, 1.8>");
		code_v4_("return intervalToSet([1..2], 2);").equals("<1>");
		code_v4_("return intervalToSet([-10..10], 5);").equals("<-10, -5, 0, 5, 10>");
		code_v4_("return intervalToSet([1..1], 7);").equals("<1>");
		code_v4_("return intervalToSet([1..0], 2);").equals("<>");
		code_v4_("return intervalToSet([1..[, 2);").equals("null");
		// Un pas nul ou absorbé par l'arrondi ne boucle plus sans fin
		code_v4_("return intervalToSet([1..3], 0);").equals("<1, 2, 3>");
		code_v4_("return intervalToSet([1..3], 0.0);").equals("<1.0, 2.0, 3.0>");
		code_v4_("return intervalToSet([1.0..3.0], 0);").equals("<1.0, 2.0, 3.0>");
		code_v4_("return intervalToSet([1.0..2.0], 1e-20);").equals("<1.0>");
		code_v4_("return intervalToSet([1..2], -1e-20);").equals("<2.0>");
	}

	@Test
	public void testInterval_intervalToSet_3() throws Exception {
		section("Interval.intervalToSet(<negative step>)");
		code_v4_("return intervalToSet([1.0 ..2.0], -0.8);").equals("<2.0, 1.2>");
		code_v4_("return intervalToSet([1.0 ..2.0], -2);").equals("<2.0>");
		code_v4_("return intervalToSet([-10.0 ..10.0], -5);").equals("<10.0, 5.0, 0.0, -5.0, -10.0>");
		code_v4_("return intervalToSet([1.0 ..1.0], -7);").equals("<1.0>");
		code_v4_("return intervalToSet([1.0 ..0.0], -2);").equals("<>");
		code_v4_("return intervalToSet([1..2], -0.8);").equals("<2.0, 1.2>");
		code_v4_("return intervalToSet([1..2], -2);").equals("<2>");
		code_v4_("return intervalToSet([-10..10], -5);").equals("<10, 5, 0, -5, -10>");
		code_v4_("return intervalToSet([1..1], -7);").equals("<1>");
		code_v4_("return intervalToSet([1..0], -2);").equals("<>");
		code_v4_("return intervalToSet([0..5], -1);").equals("<5, 4, 3, 2, 1, 0>");
		code_v4_("return intervalToSet([0..5[, -1);").equals("<4, 3, 2, 1, 0>");
		code_v4_("return intervalToSet(]0..5[, -1);").equals("<4, 3, 2, 1>");
	}

	@Test
	public void testInterval_startendstep() throws Exception {
		section("Interval.[start:end:step]");
		code_v4_("return [1..10][2:4:2]").equals("[5.0, 7.0]");
		code_v4_("return [1..3][2:4:2]").equals("[]");
		code_v4_("return [1..3][::2]").equals("[1.0, 3.0]");
		code_v4_("return [1..3][::-1.5]").equals("[3.0, 1.5]");
		code_v4_("return [1..10][2:4:-2]").equals("[6.0, 4.0]");
		code_v4_("return [1..4][::]").equals("[1.0, 2.0, 3.0, 4.0]");
		code_v4_("return [1..4][-1::]").equals("[4.0]");
		code_v4_("return [1..4][:-1:]").equals("[1.0, 2.0, 3.0]");
		code_v4_("return [1..4][2::]").equals("[3.0, 4.0]");
		code_v4_("return [1..4][:2:]").equals("[1.0, 2.0]");
	}

	@Test
	public void testInterval_oo_methods() throws Exception {
		section("Interval OO methods (#21)");
		// Forme méthode v5, cohérente avec Array/Map/Set/String/Number
		code_v5("return [1..10].min()").equals("1");
		code_v5("return [1..10].max()").equals("10");
		code_v5("return [1..2].contains(1)").equals("true");
		code_v5("return [1..2].contains(3)").equals("false");
		code_v5("return [1..2].isEmpty()").equals("false");
		code_v5("return [1..0].isEmpty()").equals("true");
		code_v5("return [1..10].isBounded()").equals("true");
		code_v5("var i = ]..[ return i.isBounded()").equals("false");
		code_v5("return [1..3].toArray()").equals("[1, 2, 3]");
		code_v5("return [1..3].toSet()").equals("<1, 2, 3>");
		code_v5("return [0..10].average()").equals("5.0");
		// Receveur de type statique abstrait Interval (bornes any) : dispatch dynamique au runtime,
		// PAS de Java non compilable — revue #21
		code_v5("function fInterval(a, b) { return [a..b].min() } return fInterval(1, 10)").equals("1");
		code_v5("function fInterval(a, b) { return [a..b].max() } return fInterval(1, 10)").equals("10");
		// La forme libre reste disponible en toute version (non régressée)
		code("return intervalMin([1..2])").equals("1");
	}

	@Test
	public void testInterval_iteration() throws Exception {
		section("Interval iteration");
		code("var i = [1..5] var x = 0 for (var y in i) x += y return x").equals("15");
		code("var i = [1..5[ var x = 0 for (var y in i) x += y return x").equals("10");
		code("var i = ]1..5] var x = 0 for (var y in i) x += y return x").equals("14");
		code("var i = ]1..5[ var x = 0 for (var y in i) x += y return x").equals("9");
		code_v2_("var i = [1.0..5.0] var x = 0.0 for (var y in i) x += y return x").equals("15.0");
		code_v2_("var i = [1.0..5.0[ var x = 0.0 for (var y in i) x += y return x").equals("10.0");
		code_v2_("var i = ]1.0..5.0] var x = 0.0 for (var y in i) x += y return x").equals("14.0");
		code_v2_("var i = ]1.0..5.0[ var x = 0.0 for (var y in i) x += y return x").equals("9.0");
	}

	@Test
	public void testSliceOfHugeInterval() throws Exception {
		// v5 : plus de 2^31 valeurs, la taille convertie en int saturait et la tranche était vide (gardé jusqu'à la v4)
		code_v4("return [1..5000000000][0:2]").equals("[]");
		section("Slice of an interval beyond 2^31 values");
		code_v5_("return [1..5000000000][0:2]").equals("[1.0, 2.0]");
		code_v5_("return [1..5000000000][-2:]").equals("[4.999999999E9, 5.0E9]");
		code_v5_("return [1.0..5000000000.0][0:2]").equals("[1.0, 2.0]");
		code_v4("return [1..5][0:2]").equals("[1.0, 2.0]");
	}

}
