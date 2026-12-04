package test;


import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;

import leekscript.common.Error;

@ExtendWith(SummaryExtension.class)
public class TestMap extends TestCommon {


		@Test
	public void strictMissingKeyCompoundAssignment() throws Exception {
		// Forum 12116 : en v5 strict, une affectation composée sur une clé absente est une erreur
		code_strict_v5_("Map a = [:]; a[0] += 10; return a").error(Error.MAP_KEY_NOT_FOUND);
		code_strict_v5_("Map<integer, integer> a = [:]; a[0] += 10; return a").error(Error.MAP_KEY_NOT_FOUND);
		code_strict_v5_("Map<string, real> a = [:]; a['x'] *= 2; return a").error(Error.MAP_KEY_NOT_FOUND);
		code_strict_v5_("Map<integer, integer> a = [:]; a[0]++; return a").error(Error.MAP_KEY_NOT_FOUND);
		code_strict_v5_("Map<integer, integer> a = [:]; ++a[0]; return a").error(Error.MAP_KEY_NOT_FOUND);
		code_strict_v5_("Map<integer, integer> a = [:]; a[0]--; return a").error(Error.MAP_KEY_NOT_FOUND);
		code_strict_v5_("Map a = [:]; a[0] |= 1; return a").error(Error.MAP_KEY_NOT_FOUND);
		code_strict_v5_("class A { Map<integer, integer> m = [:] } var o = new A() o.m[3] += 1 return o.m").error(Error.MAP_KEY_NOT_FOUND);
		// Clé présente (même à null) : inchangé ; ??= reste fait pour une clé absente
		code_strict_v5_("Map<integer, integer> a = [0: 1]; a[0] += 1; return a").equals("[0 : 2]");
		code_strict_v5_("Map a = [0: null]; a[0] += 1; return a").equals("[0 : 1]");
		code_strict_v5_("Map a = [:]; a[0] ??= 1; return a").equals("[0 : 1]");
		// La map et la clé ne sont évaluées qu'une fois
		code_strict_v5_("Map<integer, integer> m = [0: 1]; var i = 0 m[i++] += 1; return [m, i]").equals("[[0 : 2], 1]");
		code_strict_v5_("Array<integer> a = [1] a[0] += 1 a[0]++ return a").equals("[3]");
		// Hors strict, et jusqu'à la v4 : la valeur absente vaut null
		code_v5_("var a = [:]; a[0] += 10; return a").equals("[0 : 10]");
		code_v5_("var a = [:]; a[0]++; return a").equals("[0 : 1]");
		code_strict_v4("Map a = [:]; a[0] += 10; return a").equals("[0 : 10]");
	}

	@Test
	public void testInit() throws Exception {
		header("Map");
	}

	@Test
	public void testConstructor() throws Exception {
		section("Constructor");
		code_v4_("return [:]").equals("[:]");
		code("return [1: 1, 2: 2]").equals("[1 : 1, 2 : 2]");
		code("return [1: 1, 2: 'a']").equals("[1 : 1, 2 : \"a\"]");
		code_v4_("var m = new Map() m[1] = 2 return m").equals("[1 : 2]");
	}

	@Test
	public void testMapto_bool() throws Exception {
		section("Map::to_bool()");
		// code("![:]").equals("true");
		code("return ![]").equals("true");
		code("return ![2: 2]").equals("false");
		code("if ([2: 2]) { return 12 } else { return 5 }").equals("12");
	}

	@Test
	public void testArray_of_maps() throws Exception {
		section("Array of maps");
		code("return [[], [1: 1], [1: 2]]").equals("[[], [1 : 1], [1 : 2]]");
		// code("return [[:], [1: 1], [1: 2]]").equals("[[:], [1: 1], [1: 2]]");
		code("var m = ['a': 'b'] return [m]").equals("[[\"a\" : \"b\"]]");
	}

	@Test
	public void testInfinite_maps() throws Exception {
		section("Infinite maps");
		code_v1("var a = [:] a[0] = a return a").equals("[[]]");
		code_v2_3("var a = [:] a[0] = a return a").equals("[<...>]");
		code_v4_("var a = [:] a[0] = a return a").equals("[0 : [0 : <...>]]");
		code_strict_v4_("any a = [:] a[0] = a return a").equals("[0 : [0 : <...>]]");
		code_v1("var a = [:] a[a] = 1 return a").equals("[1]");
		code_v2_3("var a = [:] a[a] = 1 return a").equals("[1]");
		code_v4_("var a = [:] a[a] = 1 return a").equals("[[<...> : 1] : 1]");
		code_strict_v4_("any a = [:] a[a] = 1 return a").equals("[[<...> : 1] : 1]");
		code_v1_3("var a = [3 : 4] a[a] = 2 return a").equals("[3 : 4, 1 : 2]");
		code_v1("var a = [:] a[a] = a return a").equals("[[]]");
		code_v2_3("var a = [:] a[a] = a return a").equals("[<...>]");
		code_v1("var a = [:] a[0] = [a] return a").equals("[[[]]]");
		code_v2_3("var a = [:] a[0] = [a] return a").equals("[[<...>]]");
		code_v4_("var a = [:] a[0] = [a] return a").equals("[0 : [[0 : <...>]]]");
		code_strict_v4_("any a = [:] a[0] = [a] return a").equals("[0 : [[0 : <...>]]]");
	}

	@Test
	public void testMap_duplicated_key() throws Exception {
		section("Map duplicated key");
		code_v1_3("return [1 : 2, 1 : 3]").warning(Error.MAP_DUPLICATED_KEY);
		code_v4_("return [1 : 2, 1 : 3]").error(Error.MAP_DUPLICATED_KEY);
		code_v1_3("return ['a' : 2, 'a' : 3]").warning(Error.MAP_DUPLICATED_KEY);
		code_v4_("return ['a' : 2, 'a' : 3]").error(Error.MAP_DUPLICATED_KEY);
		code_v1_3("return [true : 2, true : 3]").warning(Error.MAP_DUPLICATED_KEY);
		code_v4_("return [true : 2, true : 3]").error(Error.MAP_DUPLICATED_KEY);

	}

	@Test
	public void testMap_operator_EqualsEquals() throws Exception {
		section("Map.operator ==");
		var maps = new String[] {"[5: 5]", "[5: 9.99]", "[5: 'abc']", "[9.99: 5]", "[9.99: 9.99]", "[9.99: 'abc']", "['abc': 5]", "['abc': 9.99]", "['abc': 'abc']"};
		code("return ['a': 'b'] == [1: 1]").equals("false");
		code("return ['a': 'b'] == ['a': 'b']").equals("true");
		code("return [1: ['a': 'b']] == [1: ['a': 'b']]").equals("true");
		code("return ['a': 'b'] == ['a': 'b', 'c': 'd']").equals("false");
		// code("var x = ['a' : 'b'] var y = [1 : 1] return x.clear() == y.clear()").equals("true");
		for (var m1 : maps)
			for (var m2 : maps)
				code("return " + m1 + " == " + m2).equals(m1 == m2 ? "true" : "false");
		code("return [12.5: 9.99] == 'hello'").equals("false");

		// section("Map.operator <");
		// code("return ['a': 1, 'b': 2] < ['a': 1, 'b': 3]").equals("true");
		// code("return [1: 1, 2: 0] < [1: 1, 2: true]").equals("false");
		// code("return [1: 1, 2: 0.5] < [1: 1, 2: true]").equals("false");
		// code("return [1: 1, 2: 'a'] < [1: 1.5, 2: 5.5]").equals("true");
		// for (var i = 0; i < maps.length; ++i)
		// 	for (var j = 0; j < maps.length; ++j)
		// 		code("return " + maps[i] + " < " + maps[j]).equals(i < j ? "true" : "false");

		// section("Map.operator in");
		// code("var m = ['salut': 12] return 'salut' in m").equals("true");
		// code("var m = ['salut': 12] return 'salum' in m").equals("false");
		// code("var m = ['salut': 12] return 12 in m.values()").equals("true");
	}

	@Test
	public void testMap_operator() throws Exception {
		section("Map.operator []");
		code("var m = [1: 1] return m[1]").equals("1");
		code("var m = ['a': 'b'] return m['a']").equals("\"b\"");
		code("var m = [5: 12] return m[5]").equals("12");
		code_v1("var m = [5: 12.5] return m[5]").equals("12,5");
		code_v2_("var m = [5: 12.5] return m[5]").equals("12.5");
		code("var m = [5.5: 12] return m[5.5]").equals("12");
		code_v1("var m = [5.5: 12.5] return m[5.5]").equals("12,5");
		code_v2_("var m = [5.5: 12.5] return m[5.5]").equals("12.5");
		code("var m = ['salut': 12] return m['salut']").equals("12");
		code_v1("var m = ['salut': 12.5] return m['salut']").equals("12,5");
		code_v2_("var m = ['salut': 12.5] return m['salut']").equals("12.5");
		code("var m = ['salut': 'yolo'] return m['salut']").equals("\"yolo\"");
		code("var m = ['a': 'b'] m['a'] = 'c' return m").equals("[\"a\" : \"c\"]");
		code("var m = ['salut': 12] m['salut'] = 13 return m['salut']").equals("13");
		code("var m = ['salut': 'yo'] m['salut'] = 'ya' return m['salut']").equals("\"ya\"");
		code_v1_3("var m = [5: 12] return m[5.7]").equals("12");
		code_v4_("var m = [5: 12] return m[5.7]").equals("null");
		// code("var m = [5: 12] m['salut']").error(ls::Error::INVALID_MAP_KEY, {"'salut'", "m", env.tmp_string->to_string()});
		// code("var m = [5.7: 'hello'] m['salut']").error(ls::Error::INVALID_MAP_KEY, {"'salut'", "m", env.tmp_string->to_string()});
		code("var m = [1: 'a', 2: 'b'] m[2] = 'B' return m").equals("[1 : \"a\", 2 : \"B\"]");
		code("var m = [1: 2, 3: 4] m[5] = 6 return m").equals("[1 : 2, 3 : 4, 5 : 6]");
		code("var m = ['a': 2, 'b': 4] m['c'] = 6 return m").equals("[\"a\" : 2, \"b\" : 4, \"c\" : 6]");
		code_v1("var m = ['a': 2.5, 'b': 4.8] m['c'] = 6.9 return m").equals("[\"a\" : 2,5, \"b\" : 4,8, \"c\" : 6,9]");
		code_v2_("var m = ['a': 2.5, 'b': 4.8] m['c'] = 6.9 return m").equals("[\"a\" : 2.5, \"b\" : 4.8, \"c\" : 6.9]");
		code("var m = [1: 'a', 2: 'b'] m[3] = 'c' return m").equals("[1 : \"a\", 2 : \"b\", 3 : \"c\"]");
		code("var m = ['a': '2', 'b': '4'] m['c'] = '6' return m").equals("[\"a\" : \"2\", \"b\" : \"4\", \"c\" : \"6\"]");
		code("var m = [1: 2, 3: 4] m[3] = 6 return m").equals("[1 : 2, 3 : 6]");
		code_v1("var m = [1: 2.5, 3: 4.5] m[3] = 6.5 return m").equals("[1 : 2,5, 3 : 6,5]");
		code_v2_("var m = [1: 2.5, 3: 4.5] m[3] = 6.5 return m").equals("[1 : 2.5, 3 : 6.5]");
		code_v4_("var m = [1.5: 2, 3.5: 4] m[3.5] = 6 return m").equals("[1.5 : 2, 3.5 : 6]");
		code_v4_("var m = [1.5: 2.5, 3.5: 4.5] m[3.5] = 6.5 return m").equals("[1.5 : 2.5, 3.5 : 6.5]");
		code("var m = ['1': 2, '3': 4] m['3'] = 6 return m").equals("[\"1\" : 2, \"3\" : 6]");
		code_v4_("var m = [1.5: 'a', 2.5: 'b'] m[2.5] = 'c' return m").equals("[1.5 : \"a\", 2.5 : \"c\"]");
		code("return ['', [1: 2][1]]").equals("[\"\", 2]");
		code_v1("return ['', [1: 2.5][1]]").equals("[\"\", 2,5]");
		code_v2_("return ['', [1: 2.5][1]]").equals("[\"\", 2.5]");
		code_v1_3("var m = [] var ns = '01234566' return m[ns] = 1").equals("1");
		code_v4_("var m = [] var ns = '01234566' return m[ns] = 1").equals("null");
		code_strict_v4_("var m = [] var ns = '01234566' return m[ns] = 1").error(Error.ASSIGNMENT_INCOMPATIBLE_TYPE);
		code("var a = [12: 5] return a[5] = 7").equals("7");
		code("var a = [12: 5] var b = 7 return a[5] = b").equals("7");
		code("var a = [1 : 2] integer b = a[1] return b").equals("2");
		DISABLED_code_v1("var a = [1 : 2] integer b = a[0] return b").error(Error.IMPOSSIBLE_CAST);
		code_v2_4("var a = [1 : 2] integer b = a[0] return b").equals("0");
		code_v5_("var a = [1 : 2] integer b = a[0] return b").error(Error.IMPOSSIBLE_CAST); // #5389
		code_strict_v1("var a = [] a[12] = 5 return a").equals("[12 : 5]");
	}

	@Test
	public void testMap_operator_leftMinusvalue() throws Exception {
		section("Map.operator [] left-value");
		code("var m = [1: 2] m[1]++ return m").equals("[1 : 3]");
		code("var m = ['a': 2] m['a']++ return m").equals("[\"a\" : 3]");
		code("var k = ['a', 12][0] var m = ['a': 2] m[k]++ return m").equals("[\"a\" : 3]");
	}

	@Test
	public void testTyped_map_numeric_coercion() throws Exception {
		section("Typed map numeric coercion");
		// issue #2872: storing an int into a Map<_, real> must coerce to real
		code_v4("Map<integer, real> m = new Map() m[1] = round(1.5) return m[1]").equals("2.0");
		code_v4_("Map<integer, real> m = new Map() m[1] = 5 return m[1]").equals("5.0");
		// Un entier d'un littéral rangé tel quel dans une Map<K, real> se lit en real
		code_v4_("Map<integer, real> a = [1: 0] Map<integer, real> b = [1: 1] real r = 0.5 return r >= a[1] * b[1]").equals("true");
		code_strict_v4_("Map<integer, real> a = [1: 0] Map<integer, real> b = [1: 1] real r = 0.5 return r >= a[1]! * b[1]!").equals("true");
		code_v4_("Map<real, real> m = [1: 2, 1.5: 3] var s = 0.0 for (real k : real v in m) { s += k + v } return s").equals("7.5");
		code_v4("Map<integer, real> m = new Map() m[1] = round(1.5) m[2] = round(2.5) return arraySort(mapKeys(m), (a, b) -> m[b] - m[a])").equals("[2, 1]");
		// reverse direction: real into Map<_, integer>
		code_v4_("Map<integer, integer> m = new Map() m[1] = 5.7 return m[1]").equals("5");
	}

	@Test
	public void testOperators_on_map_element() throws Exception {
		section("Operators on map element");
		code_v2_("var m = [1: 10] return --m[1]").equals("9");
		code_v2_("var m = [1: 10] m[1]-- return m[1]").equals("9");
		code_v2_("var m = [1: 10] return ++m[1]").equals("11");
		code_v2_("var m = [1: 10] m[1]++ return m[1]").equals("11");
		code_v2_("var m = [1: 10] return m[1] += 5").equals("15");
		code_v2_("var m = [1: 10] return m[1] -= 5").equals("5");
		code_v2_("var m = [1: 10] return m[1] *= 5").equals("50");
		code_v2_("var m = [1: 10] return m[1] /= 5").equals("2.0");
		code_v2_("var m = [1: 10] return m[1] \\= 3").equals("3");
		code_v2_("var m = [1: 10] return m[1] %= 5").equals("0");
		code_v2_("var m = [1: 10] return m[1] **= 5").equals("100000");
		code_v2_("var m = [1: 10] return m[1] |= 5").equals("15");
		code_v2_("var m = [1: 10] return m[1] &= 5").equals("0");
		code_v2_("var m = [1: 10] return m[1] ^= 5").equals("15");
		code_v2_("var m = [1: 10] return m[1] <<= 5").equals("320");
		code_v2_("var m = [1: 10] return m[1] >>= 5").equals("0");
		code_v2_("var m = [1: 10] return m[1] >>>= 5").equals("0");
	}

	@Test
	public void testMap_operator_Plus() throws Exception {
		section("Map.operator +");
		code_v4_("return [:] + [:]").equals("[:]");
		code_v4_("return [1 : 2] + [3 : 4]").equals("[1 : 2, 3 : 4]");
		code_v4_("return [1 : 2] + [1 : 4]").equals("[1 : 2]");
		code_v4_("return ['a' : 2] + ['a' : 4]").equals("[\"a\" : 2]");
		code_v4_("return [:] + [1 : 2, 3 : 4]").equals("[1 : 2, 3 : 4]");
		code_v4_("return [1 : 2, 3 : 4] + [:]").equals("[1 : 2, 3 : 4]");
	}

	@Test
	public void testMap_operator_PlusEquals() throws Exception {
		section("Map.operator +=");
		code_v4_("var a = [:] a += [:] return a").equals("[:]");
		code_v4_("var a = [1 : 2] a += [3 : 4] return a").equals("[1 : 2, 3 : 4]");
		code_v4_("var a = [1 : 2] a += [1 : 4] return a").equals("[1 : 2]");
		code_v4_("var a = ['a' : 2] a += ['a' : 4] return a").equals("[\"a\" : 2]");
		code_v4_("var a = [:] a += [1 : 2, 3 : 4] return a").equals("[1 : 2, 3 : 4]");
		code_strict_v4_("any a = [:] a += [1 : 2, 3 : 4] return a").equals("[1 : 2, 3 : 4]");
		code_v4_("var a = [1 : 2, 3 : 4] a += [:] return a").equals("[1 : 2, 3 : 4]");
		// 15 = 8 (littéraux, variable, retour) + 1 + 3 par entrée de droite, comme mapPutAll
		code_v4_("var a = [1 : 2] a += [3 : 4, 5 : 6] return a").ops(15);

		// section("Map.operator [] on unknown maps");
		// code("var m = ptr(['a': '2']) m['c'] = '6' return m").equals("['a': '2', 'c': '6']");
		// code("var m = ptr([2: 'a']) m[3] = 'b' return m").equals("[2: 'a', 3: 'b']");
		// code("var m = ptr([2.5: 'a']) m[3.6] = 'b' return m").equals("[2.5: 'a', 3.6: 'b']");
		// code("var m = ptr(['a': 2]) m['c'] = 6 m").exception(ls::vm::Exception::NO_SUCH_OPERATOR);
		// code("var m = ptr(['a': 2.2]) m['c'] = 6.6 m").exception(ls::vm::Exception::NO_SUCH_OPERATOR);
		// code("var m = ptr([2: 2]) m[3] = 6 m").exception(ls::vm::Exception::NO_SUCH_OPERATOR);
		// code("var m = ptr([2.5: 2]) m[3.5] = 6 m").exception(ls::vm::Exception::NO_SUCH_OPERATOR);
		// code("var m = ptr([2.5: 2.8]) m[3.5] = 6 m").exception(ls::vm::Exception::NO_SUCH_OPERATOR);
		// code("var m = ptr([2: 2.8]) m[3] = 6 m").exception(ls::vm::Exception::NO_SUCH_OPERATOR);
		// code("var m = ptr([2: 'a']) m['toto'] = 'b' m").exception(ls::vm::Exception::NO_SUCH_OPERATOR);
		// code("var m = ptr([2.5: 'a']) m['toto'] = 'b' m").exception(ls::vm::Exception::NO_SUCH_OPERATOR);
	}

	@Test
	public void testMap_instanceof() throws Exception {
		section("Map.instanceof");
		code_v4_("return [:] instanceof Map").equals("true");

		/**
		 * Clone
		 */
	}

	@Test
	public void testMap_clone() throws Exception {
		section("Map clone()");
		code("var a = [1 : 'a', 2 : 'b', 3 : 'c'] var b = clone(a) b[4] = 'd' return [a, b]").equals("[[1 : \"a\", 2 : \"b\", 3 : \"c\"], [1 : \"a\", 2 : \"b\", 3 : \"c\", 4 : \"d\"]]");

		/**
		 * JSON
		 */
	}

	@Test
	public void testMap_JSON() throws Exception {
		section("Map JSON");
		code_v4_("return jsonEncode([:])").equals("\"{}\"");
		code_v4_("return jsonEncode([1 : 2])").equals("\"{\"1\":2}\"");
		code_v4_("return jsonEncode([1 : 2, 3 : 4, 5 : 6])").equals("\"{\"1\":2,\"3\":4,\"5\":6}\"");
		code_v4_("return jsonEncode(['a' : 'b', 'c' : 'd', 'e' : 'f'])").equals("\"{\"a\":\"b\",\"c\":\"d\",\"e\":\"f\"}\"");
		code_v4_("var a = [1, 2, 3] return jsonEncode([1 : a, 2 : 3])").equals("\"{\"1\":[1,2,3],\"2\":3}\"");
		code_v4_("var a = [1] return jsonEncode([1 : a, 2 : a])").equals("\"{\"1\":[1],\"2\":[1]}\"");
		code_v4_("var a = [:] a[a] = a return jsonEncode(a)").equals("\"{\"[[<...> : <...>] : <...>]\":null}\"");
		code_strict_v4_("any a = [:] a[a] = a return jsonEncode(a)").equals("\"{\"[[<...> : <...>] : <...>]\":null}\"");

		/*
		* Iteration
		*/
	}

	@Test
	public void testMap_iteration() throws Exception {
		section("Map iteration");
		code("var s = '' for (var v in [:]) { s += v } return s").equals("\"\"");
		code("var s = '' for (var v in [1:2]) { s += v } return s").equals("\"2\"");
		code("var s = '' for (var v in [1:2,3:4]) { s += v } return s").equals("\"24\"");
		code("var s = '' for (var v in [1:2,3:4,5:6]) { s += v } return s").equals("\"246\"");
		code("var s = '' for (var v in ['a':'b']) { s += v } return s").equals("\"b\"");
		code("var s = '' for (var v in ['a':'b','c':'d']) { s += v } return s").equals("\"bd\"");
		code("var s = '' for (var k : var v in ['a':'b','c':'d','e':'f']) { s += v } return s").equals("\"bdf\"");
		code("var s = '' for (var k : var v in [:]) { s += (k + ' ' + v) } return s").equals("\"\"");
		code("var s = '' for (var k : var v in [1:2]) { s += (k + ' ' + v) } return s").equals("\"1 2\"");
		code("var s = '' for (var k : var v in [1:2,3:4]) { s += (k + ' ' + v) } return s").equals("\"1 23 4\"");
		code("var s = '' for (var k : var v in [1:2,3:4,5:6]) { s += (k + ' ' + v) } return s").equals("\"1 23 45 6\"");
		code("var s = '' for (var k : var v in ['a':'b']) { s += (k + ' ' + v) } return s").equals("\"a b\"");
		code("var s = '' for (var k : var v in ['a':'b','c':'d']) { s += (k + ' ' + v) } return s").equals("\"a bc d\"");
		code("var s = '' for (var k : var v in ['a':'b','c':'d','e':'f']) { s += (k + ' ' + v) } return s").equals("\"a bc de f\"");

		/**
		 * Méthodes
		 */
	}

	@Test
	public void testMap_isEmpty() throws Exception {
		section("Map.isEmpty");
		code_v1_3("return isEmpty([2 : 8])").equals("false");
		code_v1_3("return mapIsEmpty([2 : 8])").error(Error.FUNCTION_NOT_AVAILABLE);
		code_v4("return mapIsEmpty([2 : 8])").equals("false");
		code_v4("return mapIsEmpty([:])").equals("true");
	}

	@Test
	public void testMap_clear() throws Exception {
		section("Map.clear");
		code_v1_3("var m = [:] mapClear(m) return m").error(Error.FUNCTION_NOT_AVAILABLE);
		code_v4("var m = [:] mapClear(m) return m").equals("[:]");
		code_v4("var m = [1 : 2, 3 : 4] mapClear(m) return m").equals("[:]");
		code_v4("var m = ['a' : 'b', 'c' : 'd'] mapClear(m) return m").equals("[:]");
	}

	@Test
	public void testMap_get() throws Exception {
		section("Map.get");
		code_v1_3("var m = [:] return mapGet(m, 2)").error(Error.FUNCTION_NOT_AVAILABLE);
		code_v4("var m = [:] return mapGet(m, 2)").equals("null");
		code_v4("var m = [:] return mapGet(m, 2, 'default')").equals("\"default\"");
		code_v4("var m = [1 : 2, 3 : 4] return mapGet(m, 5)").equals("null");
		code_v4("var m = [1 : 2, 3 : 4] return mapGet(m, 3)").equals("4");
		code_v4("var m = ['a' : 'b', 'c' : 'd'] return mapGet(m, 'c')").equals("\"d\"");
		code_v4("var m = ['a' : 'b', 'c' : 'd'] return mapGet(m, 'c', 'default')").equals("\"d\"");
		code_v4("var m = ['a' : 'b', 'c' : 'd'] return mapGet(m, 'b', 'default')").equals("\"default\"");
	}

	@Test
	public void testMap_put() throws Exception {
		section("Map.put");
		code_v1_3("var m = [:] mapPut(m, 2, 3) return m").error(Error.FUNCTION_NOT_AVAILABLE);
		code_v4("var m = [:] mapPut(m, 2, 3) return m").equals("[2 : 3]");
		code_v4("var m = [1 : 2, 3 : 4] mapPut(m, 5, 6) return m").equals("[1 : 2, 3 : 4, 5 : 6]");
		code_v4("var m = [1 : 2, 3 : 4] mapPut(m, 3, 6) return m").equals("[1 : 2, 3 : 6]");
		code_v4("var m = ['a' : 'b', 'c' : 'd'] mapPut(m, 'e', 'f') return m").equals("[\"a\" : \"b\", \"c\" : \"d\", \"e\" : \"f\"]");
	}

	@Test
	public void testMap_keys() throws Exception {
		section("Map.keys");
		code_v4("return mapKeys([1: 2, 3: 4, 5: 6])").equals("[1, 3, 5]");
		code_v4("return mapKeys(['1': 2, '3': 4, '5': 6])").equals("[\"1\", \"3\", \"5\"]");
	}

	@Test
	public void testMap_keySet() throws Exception {
		section("Map.keySet");
		code_v4("return mapKeySet([1: 2, 3: 4, 5: 6])").equals("<1, 3, 5>");
		code_v4("return mapKeySet(['a': 1, 'b': 2])").equals("<\"a\", \"b\">");
		code_v4("return mapKeySet([:])").equals("<>");
		code_v4("return mapKeySet([1: 2, 3: 4]) == arrayToSet(mapKeys([1: 2, 3: 4]))").equals("true");
		// Un nouvel ensemble, détaché de la map
		code_v4("var m = [1: 2] var s = mapKeySet(m) m[3] = 4 setPut(s, 5) return [m, s]").equals("[[1 : 2, 3 : 4], <1, 5>]");
		code_strict_v4("Map<integer, string> m = [1: 'a', 2: 'b'] Set<integer> s = mapKeySet(m) return s").equals("<1, 2>");
		code_v4("function f(x) { return mapKeySet(x) } return f([1: 2])").equals("<1>");
		// Moins cher que arrayToSet(mapKeys(m)), qui paie aussi le tableau intermédiaire
		code_v4("var m = [1: 2, 3: 4, 5: 6] mapKeySet(m)").ops(14);
		code_v4("var m = [1: 2, 3: 4, 5: 6] arrayToSet(mapKeys(m))").ops(18);
		code_v1_3("return mapKeySet([1: 2])").error(Error.FUNCTION_NOT_AVAILABLE);
		// v5 : forme méthode
		code_v5("return [1: 2, 3: 4, 5: 6].keySet()").equals("<1, 3, 5>");
		code_v5("var m = [1: 2, 3: 4, 5: 6] m.keySet()").ops(14); // comme la forme libre
		code_v5("return mapKeySet([1: 2])").error(Error.REMOVED_FUNCTION_REPLACEMENT);
		// Une fonction ou une variable du joueur du même nom reste prioritaire
		code("function mapKeySet(m) { return 'mine' } return mapKeySet([1: 2])").equals("\"mine\"");
		code_strict("function mapKeySet(m) { return 'mine' } return mapKeySet([1: 2])").equals("\"mine\"");
		code("var mapKeySet = 1 return mapKeySet").equals("1");
	}

	@Test
	public void testMap_values() throws Exception {
		section("Map.values");
		code_v4("return mapValues([1: 2, 3: 4, 5: 6])").equals("[2, 4, 6]");
	}

	@Test
	public void testMapMap() throws Exception {
		section("mapMap");
		code_v2_3("return arrayMap(['a': 1, 'b': 2], function(k, v) { return k + v })").equals("[\"a\" : \"a1\", \"b\" : \"b2\"]");
		code_v4("return mapMap(['a': 1, 'b': 2], function(v) { return v * 10 })").equals("[\"a\" : 10, \"b\" : 20]");
		code_v4("return mapMap(['a': 1, 'b': 2], function(v, k) { return k + v })").equals("[\"a\" : \"a1\", \"b\" : \"b2\"]");
		code_v2_3("return function() { var t = ['a': 1, 'b': 2]; arrayMap(t, function(k, v) { v = 'tomate'; k = 'ctus'; return 3; }); return t; }();").equals("[\"a\" : 1, \"b\" : 2]");
		code_v4("return function() { var t = ['a': 1, 'b': 2]; mapMap(t, function(v, k) { v = 'tomate'; k = 'ctus'; return 3; }); return t; }();").equals("[\"a\" : 1, \"b\" : 2]");
		code_v4("return mapMap(['a': 1, 'b': 2], function(v, k, a, b) { return v * 10 })").equals("[\"a\" : 10, \"b\" : 20]");
		code_v4("return mapMap(['a': 1, 'b': 2], function() { return 10 })").equals("[\"a\" : 10, \"b\" : 10]");
	}

	@Test
	public void testMapRemove() throws Exception {
		section("mapRemove()");
		code_v1_3("var a = ['a':'va','b':'vb','c':'vc','d':'vd']; removeKey(a,'a'); return a").equals("[\"b\" : \"vb\", \"c\" : \"vc\", \"d\" : \"vd\"]");
		code_v1_3("var a = [12 : 'a', 15: 'b'] removeKey(a, 12.12) return a").equals("[15 : \"b\"]");
		code_v4("removeKey([1, 2, 3])").error(Error.REMOVED_FUNCTION_REPLACEMENT);
		code_v4("var a = ['a':'va','b':'vb','c':'vc','d':'vd']; mapRemove(a,'a'); return a").equals("[\"b\" : \"vb\", \"c\" : \"vc\", \"d\" : \"vd\"]");
	}

	@Test
	public void testMap_removeAll() throws Exception {
		section("Map.removeAll()");
		code_v1_3("return mapRemoveAll([2 : 8], 8)").error(Error.FUNCTION_NOT_AVAILABLE);
		code_v4("var a = [:] mapRemoveAll(a, 2) return a").equals("[:]");
		code_v4("var a = [1 : 2] mapRemoveAll(a, 2) return a").equals("[:]");
		code_v4("var a = [1 : 2, 2 : 2, 3 : 10] mapRemoveAll(a, 55) return a").equals("[1 : 2, 2 : 2, 3 : 10]");
		code_v4("var a = [1 : 2, 2 : 2, 3 : 10, 4 : 2] mapRemoveAll(a, 2) return a").equals("[3 : 10]");
		code_v4("var a = [1 : null, 2 : 2, 3 : null] mapRemoveAll(a, null) return a").equals("[2 : 2]");
	}

	@Test
	public void testMap_replace() throws Exception {
		section("Map.replace()");
		code_v1_3("return mapReplace([2 : 8], 2, 10)").error(Error.FUNCTION_NOT_AVAILABLE);
		code_v4("var a = [:] mapReplace(a, 2, 10) return a").equals("[:]");
		code_v4("var a = [2 : 8] mapReplace(a, 2, 10) return a").equals("[2 : 10]");
		code_v4("var a = [2 : 8] var b = [2 : 10] mapReplace(a, 5, 10) return a").equals("[2 : 8]");
	}

	@Test
	public void testMap_replaceAll() throws Exception {
		section("Map.replaceAll()");
		code_v1_3("return mapReplaceAll([2 : 8], [:])").error(Error.FUNCTION_NOT_AVAILABLE);
		code_v4("var a = [2 : 8] var b = [2 : 10] mapReplaceAll(a, b) return a").equals("[2 : 10]");
		code_v4("var a = [2 : 8] var b = [5 : 10] mapReplaceAll(a, b) return a").equals("[2 : 8]");
		code_v4("var a = [:] var b = [5 : 10] mapReplaceAll(a, b) return a").equals("[:]");
		code_v4("var a = ['a' : 'b'] var b = [:] mapReplaceAll(a, b) return a").equals("[\"a\" : \"b\"]");
		code_v4("var a = ['a' : 'b', 'c' : 'd'] var b = ['a' : 10, 'c' : 20] mapReplaceAll(a, b) return a").equals("[\"a\" : 10, \"c\" : 20]");
	}

	@Test
	public void testMap_fill() throws Exception {
		section("Map.fill()");
		code_v1_3("return mapFill([2 : 8], 5)").error(Error.FUNCTION_NOT_AVAILABLE);
		code_v4("var a = [:] mapFill(a, 5) return a").equals("[:]");
		code_v4("var a = [2 : 8] mapFill(a, 5) return a").equals("[2 : 5]");
		code_v4("var a = [2 : 8, 4 : 5, 3: 1] mapFill(a, 'a') return a").equals("[2 : \"a\", 4 : \"a\", 3 : \"a\"]");
	}

	@Test
	public void testAssocSort_legacy() throws Exception {
		section("assocSort() legacy");
		code_v1_3("var t = [2:0,1:1,0:2]; return arraySort(t,function(k1, v1, k2, v2){return (k1>k2)?(-1):(k1<k2)?1:0;})").equals("[2 : 0, 1 : 1, 0 : 2]");
		code_v1_3("var a = ['b':'vb','c':'vc','a':'va','d':'vd']; assocSort(a); return a").equals("[\"a\" : \"va\", \"b\" : \"vb\", \"c\" : \"vc\", \"d\" : \"vd\"]");
		code_v1_3("var a = ['b':'vb','c':'vc','a':'va','d':'vd']; assocSort(a, SORT_DESC); return a").equals("[\"d\" : \"vd\", \"c\" : \"vc\", \"b\" : \"vb\", \"a\" : \"va\"]");
		code_v1_3("var a = [8,6,2,3,7,1,0]; assocSort(a); return a").equals("[6 : 0, 5 : 1, 2 : 2, 3 : 3, 1 : 6, 4 : 7, 0 : 8]");
		code_v1("var a = [0, 1, 1, 1, 2, 2, 2, 2, 2, null, 3, 3, 3, 3, 3, 3, 3, 3, 3, null, 4, 4, 4, null, 4, 4, 4, 4, 4, 4, 4, 4, 4, 5, 5, 5, null, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, null, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6] assocSort(a) return a").equals("[0 : 0, 1 : 1, 2 : 1, 3 : 1, 4 : 2, 5 : 2, 6 : 2, 7 : 2, 8 : 2, 10 : 3, 11 : 3, 12 : 3, 13 : 3, 14 : 3, 15 : 3, 16 : 3, 17 : 3, 18 : 3, 20 : 4, 21 : 4, 22 : 4, 24 : 4, 25 : 4, 26 : 4, 27 : 4, 28 : 4, 29 : 4, 30 : 4, 31 : 4, 32 : 4, 33 : 5, 34 : 5, 35 : 5, 37 : 5, 38 : 5, 39 : 5, 40 : 5, 41 : 5, 42 : 5, 43 : 5, 44 : 5, 45 : 5, 46 : 5, 47 : 5, 48 : 5, 49 : 5, 51 : 6, 52 : 6, 53 : 6, 54 : 6, 55 : 6, 56 : 6, 57 : 6, 58 : 6, 59 : 6, 60 : 6, 61 : 6, 62 : 6, 63 : 6, 64 : 6, 65 : 6, 66 : 6, 67 : 6, 68 : 6, 69 : 6, 70 : 6, 9 : null, 19 : null, 23 : null, 36 : null, 50 : null]");
		code_v2_3("var a = [0, 1, 1, 1, 2, 2, 2, 2, 2, null, 3, 3, 3, 3, 3, 3, 3, 3, 3, null, 4, 4, 4, null, 4, 4, 4, 4, 4, 4, 4, 4, 4, 5, 5, 5, null, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, null, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6] assocSort(a) return a").equals("[9 : null, 19 : null, 23 : null, 36 : null, 50 : null, 0 : 0, 1 : 1, 2 : 1, 3 : 1, 4 : 2, 5 : 2, 6 : 2, 7 : 2, 8 : 2, 10 : 3, 11 : 3, 12 : 3, 13 : 3, 14 : 3, 15 : 3, 16 : 3, 17 : 3, 18 : 3, 20 : 4, 21 : 4, 22 : 4, 24 : 4, 25 : 4, 26 : 4, 27 : 4, 28 : 4, 29 : 4, 30 : 4, 31 : 4, 32 : 4, 33 : 5, 34 : 5, 35 : 5, 37 : 5, 38 : 5, 39 : 5, 40 : 5, 41 : 5, 42 : 5, 43 : 5, 44 : 5, 45 : 5, 46 : 5, 47 : 5, 48 : 5, 49 : 5, 51 : 6, 52 : 6, 53 : 6, 54 : 6, 55 : 6, 56 : 6, 57 : 6, 58 : 6, 59 : 6, 60 : 6, 61 : 6, 62 : 6, 63 : 6, 64 : 6, 65 : 6, 66 : 6, 67 : 6, 68 : 6, 69 : 6, 70 : 6]");
		code_v1("var a = [162: 0, 144: 1, 145: 1, 180: 1, 179: 1, 128: 2, 197: 2, 161: 2, 181: null, 143: 3, 110: 3, 146: 3, 214: 3, 234: null, 230: null, 199: null, 125: 4, 92: 4, 164: 4, 232: 4, 160: 4, 93: 4, 231: 4, 77: null, 252: null, 247: null, 217: null, 251: null, 74: 5, 182: 5, 250: 5, 142: 5, 75: 5, 147: 5, 249: 5, 177: 5, 76: 5, 248: 5, 212: null, 54: null, 60: null, 270: null, 235: null, 269: null, 56: 6, 200: 6, 268: 6, 57: 6, 165: 6, 267: 6, 159: 6, 130: 6, 266: 6, 194: 6, 59: 6, 265: 6, 229: null] assocSort(a) return a").equals("[162 : 0, 144 : 1, 145 : 1, 180 : 1, 179 : 1, 128 : 2, 197 : 2, 161 : 2, 143 : 3, 110 : 3, 146 : 3, 214 : 3, 125 : 4, 92 : 4, 164 : 4, 232 : 4, 160 : 4, 93 : 4, 231 : 4, 74 : 5, 182 : 5, 250 : 5, 142 : 5, 75 : 5, 147 : 5, 249 : 5, 177 : 5, 76 : 5, 248 : 5, 56 : 6, 200 : 6, 268 : 6, 57 : 6, 165 : 6, 267 : 6, 159 : 6, 130 : 6, 266 : 6, 194 : 6, 59 : 6, 265 : 6, 181 : null, 234 : null, 230 : null, 199 : null, 77 : null, 252 : null, 247 : null, 217 : null, 251 : null, 212 : null, 54 : null, 60 : null, 270 : null, 235 : null, 269 : null, 229 : null]");
		code_v2_3("var a = [162: 0, 144: 1, 145: 1, 180: 1, 179: 1, 128: 2, 197: 2, 161: 2, 181: null, 143: 3, 110: 3, 146: 3, 214: 3, 234: null, 230: null, 199: null, 125: 4, 92: 4, 164: 4, 232: 4, 160: 4, 93: 4, 231: 4, 77: null, 252: null, 247: null, 217: null, 251: null, 74: 5, 182: 5, 250: 5, 142: 5, 75: 5, 147: 5, 249: 5, 177: 5, 76: 5, 248: 5, 212: null, 54: null, 60: null, 270: null, 235: null, 269: null, 56: 6, 200: 6, 268: 6, 57: 6, 165: 6, 267: 6, 159: 6, 130: 6, 266: 6, 194: 6, 59: 6, 265: 6, 229: null] assocSort(a) return a").equals("[181 : null, 234 : null, 230 : null, 199 : null, 77 : null, 252 : null, 247 : null, 217 : null, 251 : null, 212 : null, 54 : null, 60 : null, 270 : null, 235 : null, 269 : null, 229 : null, 162 : 0, 144 : 1, 145 : 1, 180 : 1, 179 : 1, 128 : 2, 197 : 2, 161 : 2, 143 : 3, 110 : 3, 146 : 3, 214 : 3, 125 : 4, 92 : 4, 164 : 4, 232 : 4, 160 : 4, 93 : 4, 231 : 4, 74 : 5, 182 : 5, 250 : 5, 142 : 5, 75 : 5, 147 : 5, 249 : 5, 177 : 5, 76 : 5, 248 : 5, 56 : 6, 200 : 6, 268 : 6, 57 : 6, 165 : 6, 267 : 6, 159 : 6, 130 : 6, 266 : 6, 194 : 6, 59 : 6, 265 : 6]");
		code_v1("var a = [162: 0, 144: 1, 145: 1, 180: 1, 179: 1, 128: 2, 197: 2, 161: 2, 181: null, 143: 3, 110: 3, 146: 3, 214: 3, 234: null, 230: null, 199: null, 125: 4, 92: 4, 164: 4, 232: 4, 160: 4, 93: 4, 231: 4, 77: null, 252: null, 247: null, 217: null, 251: null, 74: 5, 182: 5, 250: 5, 142: 5, 75: 5, 147: 5, 249: 5, 177: 5, 76: 5, 248: 5, 212: null, 54: null, 60: null, 270: null, 235: null, 269: null, 56: 6, 200: 6, 268: 6, 57: 6, 165: 6, 267: 6, 159: 6, 130: 6, 266: 6, 194: 6, 59: 6, 265: 6, 229: null] assocSort(a, SORT_DESC) return a").equals("[181 : null, 234 : null, 230 : null, 199 : null, 77 : null, 252 : null, 247 : null, 217 : null, 251 : null, 212 : null, 54 : null, 60 : null, 270 : null, 235 : null, 269 : null, 229 : null, 56 : 6, 200 : 6, 268 : 6, 57 : 6, 165 : 6, 267 : 6, 159 : 6, 130 : 6, 266 : 6, 194 : 6, 59 : 6, 265 : 6, 74 : 5, 182 : 5, 250 : 5, 142 : 5, 75 : 5, 147 : 5, 249 : 5, 177 : 5, 76 : 5, 248 : 5, 125 : 4, 92 : 4, 164 : 4, 232 : 4, 160 : 4, 93 : 4, 231 : 4, 143 : 3, 110 : 3, 146 : 3, 214 : 3, 128 : 2, 197 : 2, 161 : 2, 144 : 1, 145 : 1, 180 : 1, 179 : 1, 162 : 0]");
		code_v2_3("var a = [162: 0, 144: 1, 145: 1, 180: 1, 179: 1, 128: 2, 197: 2, 161: 2, 181: null, 143: 3, 110: 3, 146: 3, 214: 3, 234: null, 230: null, 199: null, 125: 4, 92: 4, 164: 4, 232: 4, 160: 4, 93: 4, 231: 4, 77: null, 252: null, 247: null, 217: null, 251: null, 74: 5, 182: 5, 250: 5, 142: 5, 75: 5, 147: 5, 249: 5, 177: 5, 76: 5, 248: 5, 212: null, 54: null, 60: null, 270: null, 235: null, 269: null, 56: 6, 200: 6, 268: 6, 57: 6, 165: 6, 267: 6, 159: 6, 130: 6, 266: 6, 194: 6, 59: 6, 265: 6, 229: null] assocSort(a, SORT_DESC) return a").equals("[56 : 6, 200 : 6, 268 : 6, 57 : 6, 165 : 6, 267 : 6, 159 : 6, 130 : 6, 266 : 6, 194 : 6, 59 : 6, 265 : 6, 74 : 5, 182 : 5, 250 : 5, 142 : 5, 75 : 5, 147 : 5, 249 : 5, 177 : 5, 76 : 5, 248 : 5, 125 : 4, 92 : 4, 164 : 4, 232 : 4, 160 : 4, 93 : 4, 231 : 4, 143 : 3, 110 : 3, 146 : 3, 214 : 3, 128 : 2, 197 : 2, 161 : 2, 144 : 1, 145 : 1, 180 : 1, 179 : 1, 162 : 0, 181 : null, 234 : null, 230 : null, 199 : null, 77 : null, 252 : null, 247 : null, 217 : null, 251 : null, 212 : null, 54 : null, 60 : null, 270 : null, 235 : null, 269 : null, 229 : null]");
		code_v4("assocSort([1 : 2])").error(Error.REMOVED_FUNCTION);
		code_v1("var a = [306 : 1610.592, 323 : 1207.944, 324 : 2013.24, 341 : 1525.741] assocSort(a, SORT_DESC) return a").equals("[324 : 2 013,24, 306 : 1 610,592, 341 : 1 525,741, 323 : 1 207,944]");
		code_v2_3("var a = [306 : 1610.592, 323 : 1207.944, 324 : 2013.24, 341 : 1525.741] assocSort(a, SORT_DESC) return a").equals("[324 : 2013.24, 306 : 1610.592, 341 : 1525.741, 323 : 1207.944]");
	}

	@Test
	public void testKeySort_legacy() throws Exception {
		section("keySort legacy");
		code_v1_3("var a = ['b':'vb','c':'vc','a':'va','d':'vd']; keySort(a); return a").equals("[\"a\" : \"va\", \"b\" : \"vb\", \"c\" : \"vc\", \"d\" : \"vd\"]");
		code_v1_3("var a = ['b':'vb','c':'vc','a':'va','d':'vd']; keySort(a, SORT_DESC); return a").equals("[\"d\" : \"vd\", \"c\" : \"vc\", \"b\" : \"vb\", \"a\" : \"va\"]");
		code_v1_3("var a = [6 : 0, 5 : 1, 2 : 2, 3 : 3, 1 : 6, 4 : 7, 0 : 8]; keySort(a); return a").equals("[8, 6, 2, 3, 7, 1, 0]");
		code_v4("keySort([1 : 2])").error(Error.REMOVED_FUNCTION);
	}

	@Test
	public void testMapSearch() throws Exception {
		section("mapSearch");
		code_v1_3("var a = ['cle1':'a','cle2':'b','cle3':'c','cle4':'d']; return search(a,'c')").equals("\"cle3\"");
		code_v4("var a = ['cle1':'a','cle2':'b','cle3':'c','cle4':'d']; return mapSearch(a,'c')").equals("\"cle3\"");
		code_v1_3("var a = ['cle1':'a','cle2':'b','cle3':'c','cle4':'d']; return search(a,'454')").equals("null");
		code_v4("var a = ['cle1':'a','cle2':'b','cle3':'c','cle4':'d']; return mapSearch(a,'454')").equals("null");
		code_v4("var a = [1: null, 2: 5, 3: 12] return mapSearch(a, 12)").equals("3");
		code_v4("var a = [1: [1], 2: [2], 3: [3]] return mapSearch(a, [2])").equals("2");
		// Facturée à la position de la valeur trouvée
		code_v4("var m = [:] for (var i = 0; i < 1000; i++) m[i] = i for (var k = 0; k < 1000; k++) mapSearch(m, 999)").max_ops(1_000_000).error(Error.TOO_MUCH_OPERATIONS);
		code_v4("var m = [:] for (var i = 0; i < 1000; i++) m[i] = i for (var k = 0; k < 1000; k++) mapSearch(m, 0) return 1").max_ops(1_000_000).equals("1");
	}

	@Test
	public void testMapContains() throws Exception {
		section("mapContains");
		code_v1_3("var a = ['cle1':'a','cle2':'b','cle3':'c','cle4':'d']; return inArray(a, 'c')").equals("true");
		code_v4("var a = ['cle1':'a','cle2':'b','cle3':'c','cle4':'d']; return mapContains(a, 'c')").equals("true");
		code_v1_3("var a = ['cle1':'a','cle2':'b','cle3':'c','cle4':'d']; return inArray(a,' cle3')").equals("false");
		code_v4("var a = ['cle1':'a','cle2':'b','cle3':'c','cle4':'d']; return mapContains(a, 'cle3')").equals("false");
		code_v1_3("var a = ['cle1':'a','cle2':'b','cle3':'c','cle4':'d']; return inArray(a, '454')").equals("false");
		code_v4("var a = ['cle1':'a','cle2':'b','cle3':'c','cle4':'d']; return mapContains(a, '454')").equals("false");
	}

	@Test
	public void testMapContainsKey() throws Exception {
		section("mapContainsKey");
		code_v4("var a = ['cle1':'a','cle2':'b','cle3':'c','cle4':'d']; return mapContainsKey(a, 'c')").equals("false");
		code_v4("var a = ['cle1':'a','cle2':'b','cle3':'c','cle4':'d']; return mapContainsKey(a, 'cle3')").equals("true");
		code_v4("var a = ['cle1':'a','cle2':'b','cle3':'c','cle4':'d']; return mapContainsKey(a, '454')").equals("false");
	}

	@Test
	public void testMap_in() throws Exception {
		section("Map.in");
		code_v4_("var a = ['cle1':'a','cle2':'b','cle3':'c','cle4':'d']; return 'c' in a").equals("false");
		code_v4_("var a = ['cle1':'a','cle2':'b','cle3':'c','cle4':'d']; return 'cle3' in a").equals("true");
		code_v4_("var a = ['cle1':'a','cle2':'b','cle3':'c','cle4':'d']; return '454' in a").equals("false");
	}

	@Test
	public void testMap_not_in() throws Exception {
		section("Map.not_in");
		code_v4_("var a = ['cle1':'a','cle2':'b']; return 'cle3' not in a").equals("true");
		code_v4_("var a = ['cle1':'a','cle2':'b']; return 'cle1' not in a").equals("false");
	}

	@Test
	public void testMapMin() throws Exception {
		section("mapMin()");
		code_v1_3("return arrayMin([0 : 7, 8 : 9, 'a' : 2])").equals("2");
		code_v4("return mapMin([0 : 7, 8 : 9, 'a' : 2])").equals("2");
		code_v1_3("var a = [560 : null, 595 : null, 601 : 15, 566 : 13, 531 : 13] return arrayMin(a)").equals("null");
		code_v4("var a = [560 : null, 595 : null, 601 : 15, 566 : 13, 531 : 13] return mapMin(a)").equals("null");
	}

	@Test
	public void testMapMax() throws Exception {
		section("mapMax()");
		code_v1_3("return arrayMax([0 : 7, 8 : 9, 'a' : 2])").equals("9");
		code_v4("return mapMax([0 : 7, 8 : 9, 'a' : 2])").equals("9");
		code_v1_3("var a = [560 : null, 595 : null, 601 : 15, 566 : 13, 531 : 13] return arrayMax(a)").equals("15");
		code_v4("var a = [560 : null, 595 : null, 601 : 15, 566 : 13, 531 : 13] return mapMax(a)").equals("15");
	}

	@Test
	public void testMapSum() throws Exception {
		section("mapSum()");
		code_v1("return sum([0:1,'a':5,'test':7])").equals("13");
		code_v2_3("return sum([0:1,'a':5,'test':7])").equals("13.0");
		code_v4("return mapSum([0 : 1, 'a' : 5, 'test' : 7])").equals("13.0");
	}

	@Test
	public void testMapAverage() throws Exception {
		section("mapAverage()");
		code_v1("return average([0: 2, 'a': 4, 'test': 6])").equals("4");
		code_v2_3("return average([0: 2, 'a': 4, 'test': 6])").equals("4.0");
		code_v4("return mapAverage([0: 2, 'a': 4, 'test': 6])").equals("4.0");
	}

	@Test
	public void testAssocReverse() throws Exception {
		section("assocReverse");
		code_v1_3("var a = [1 : 2, 3 : 4, 5 : 6] assocReverse(a) return a").equals("[5 : 6, 3 : 4, 1 : 2]");
		code_v4("assocReverse([1 : 2])").error(Error.REMOVED_FUNCTION);
	}

	@Test
	public void testMap_some() throws Exception {
		section("Map.some");
		code_v1_3("var a = [1 : 2, 3 : 4, 5 : 6] return mapSome(a, function(v, k) { return v == 6 })").error(Error.FUNCTION_NOT_AVAILABLE);
		code_v4("var a = [1 : 2, 3 : 4, 5 : 6] return mapSome(a, function(v, k) { return v == 6 })").equals("true");
		code_v4("var a = [1 : 2, 3 : 4, 5 : 6] return mapSome(a, function(v, k) { return v == 10 })").equals("false");
		code_v4("var a = [1 : 2, 3 : 4, 5 : 6] return mapSome(a, function(v, k) { return k == 5 })").equals("true");
		code_v4("var a = [1 : 2, 3 : 4, 5 : 6] return mapSome(a, function(v, k) { return k == 10 })").equals("false");
		code_v4("var a = [1 : 2, 3 : 4, 5 : 6] return mapSome(a, function(v, k) { return v * k == 30 })").equals("true");
		code_v4("var a = [1 : 2, 3 : 4, 5 : 6] return mapSome(a, function(v, k) { return v * k == 77 })").equals("false");
	}

	@Test
	public void testMap_every() throws Exception {
		section("Map.every");
		code_v1_3("var a = [1 : 2, 3 : 4, 5 : 6] return mapEvery(a, function(v, k) { return v == 6 })").error(Error.FUNCTION_NOT_AVAILABLE);
		code_v4("var a = [1 : 2, 3 : 4, 5 : 6] return mapEvery(a, function(v, k) { return v > 1 })").equals("true");
		code_v4("var a = [1 : 2, 3 : 4, 5 : 6] return mapEvery(a, function(v, k) { return v > 3 })").equals("false");
		code_v4("var a = [1 : 2, 3 : 4, 5 : 6] return mapEvery(a, function(v, k) { return k > 0 })").equals("true");
		code_v4("var a = [1 : 2, 3 : 4, 5 : 6] return mapEvery(a, function(v, k) { return k > 2 })").equals("false");
		code_v4("var a = [1 : 2, 3 : 4, 5 : 6] return mapEvery(a, function(v, k) { return v * k == 30 })").equals("false");
		code_v4("var a = [2 : 24, 4 : 12, 12 : 4] return mapEvery(a, function(v, k) { return v * k == 48 })").equals("true");
		// Troisième argument : la map, comme mapSome (il valait null)
		code_v4("var a = [1 : 2, 3 : 4] return mapEvery(a, function(v, k, m) { return mapContainsKey(m, 3) })").equals("true");
		code_v4("var a = [1 : 2, 3 : 4] return mapSome(a, function(v, k, m) { return mapContainsKey(m, 3) })").equals("true");
		code_v4("var a = [1 : -2, 3 : 4] return [mapEvery(a, abs), mapSome(a, abs)]").equals("[true, true]");
	}

	@Test
	public void testMap_fold() throws Exception {
		section("Map.fold");
		code_v1_3("var a = [1 : 2, 3 : 4, 5 : 6] return mapFold(a, function(v, k) {}, 10)").error(Error.FUNCTION_NOT_AVAILABLE);
		code_v4("var a = [:] return mapFold(a, function(r, v, k) { return r + v * k }, 10)").equals("10");
		code_v4("var a = [1 : 2, 3 : 4, 5 : 6] return mapFold(a, function(r, v, k) { return r + v * k }, 10)").equals("54");
		code_v4("var a = [1 : 'a', 3 : 'b', 5 : 'c'] return mapFold(a, function(r, v, k) { return r + ' ' + v }, 'r:')").equals("\"r: a b c\"");
		code_v4("var a = [1 : 'a', 3 : 'b', 5 : 'c'] return mapFold(a, function(r, v) { return r + ' ' + v }, 'r:')").equals("\"r: a b c\"");
		code_v4("var a = [1 : 'a', 3 : 'b', 5 : 'c'] return mapFold(a, function(r, v, a, b) { return r + ' ' + v }, 'r:')").equals("\"r: a b c\"");
		code_v4("var a = [1 : 'a', 3 : 'b', 5 : 'c'] return mapFold(a, function(r, v, k) { return r + ' ' + k }, 'r:')").equals("\"r: 1 3 5\"");
	}

	@Test
	public void testMap_filter() throws Exception {
		section("Map.filter");
		code_v1_3("var a = [1 : 2, 3 : 4, 5 : 6] return mapFilter(a, function(v, k) {})").error(Error.FUNCTION_NOT_AVAILABLE);
		code_v4("var a = [:] return mapFilter(a, function() { return true })").equals("[:]");
		code_v4("var a = [:] return mapFilter(a, function(v, k) { return v > 10 })").equals("[:]");
		code_v4("var a = [1 : 2, 3 : 4, 5 : 6] return mapFilter(a, function(v, k) { return k > 4 })").equals("[5 : 6]");
		code_v4("var a = [1 : 'a', 3 : 'b', 5 : 'c'] return mapFilter(a, function(v, k) { return k >= 3 })").equals("[3 : \"b\", 5 : \"c\"]");
		code_v4("var a = [1 : 'a', 3 : 'b', 5 : 'c'] return mapFilter(a, function(v) { return v === 'a' })").equals("[1 : \"a\"]");
		code_v4("var a = [1 : 'a', 3 : 'b', 5 : 'c'] return mapFilter(a, function(v, k, a, b) { return k >= 3 })").equals("[3 : \"b\", 5 : \"c\"]");
	}

	@Test
	public void testMap_merge() throws Exception {
		section("Map.merge");
		code_v1_3("return mapMerge([1 : 2], [3 : 4])").error(Error.FUNCTION_NOT_AVAILABLE);
		code_v4("return mapMerge([:], [:])").equals("[:]");
		code_v4("return mapMerge([1 : 2], [3 : 4])").equals("[1 : 2, 3 : 4]");
		code_v4("return mapMerge([1 : 2], [1 : 4])").equals("[1 : 2]");
		code_v4("return mapMerge(['a' : 2], ['a' : 4])").equals("[\"a\" : 2]");
		code_v4("return mapMerge([:], [1 : 2, 3 : 4])").equals("[1 : 2, 3 : 4]");
		code_v4("return mapMerge([1 : 2, 3 : 4], [:])").equals("[1 : 2, 3 : 4]");
	}

	@Test
	public void testMapPut_previousValue() throws Exception {
		section("mapPut renvoie la valeur précédente en LS5 (#3726)");
		// LS5 : put() renvoie la valeur PRÉCÉDENTE (null si la clé était absente).
		code_v5("var m = [1 : 10] return m.put(1, 20)").equals("10");
		code_v5("var m = [1 : 10] return m.put(2, 30)").equals("null");
		// La valeur est bien écrite (effet inchangé).
		code_v5("var m = [1 : 10] m.put(1, 20) return m[1]").equals("20");
		// v1-4 (gelé) : la forme libre mapPut renvoie la valeur INSÉRÉE.
		code_v4("var m = [1 : 10] return mapPut(m, 1, 20)").equals("20");
		code_v4("var m = [1 : 10] mapPut(m, 1, 20) return m[1]").equals("20");
	}

}
