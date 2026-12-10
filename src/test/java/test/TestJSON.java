package test;

import leekscript.common.Error;

import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;

@ExtendWith(SummaryExtension.class)
public class TestJSON extends TestCommon {


		@Test
	public void testJsonEncode() throws Exception {
		section("jsonEncode()");
		// code("jsonEncode()").error(ls::Error::Type::WRONG_ARGUMENT_COUNT, {"jsonEncode", "1", "0"});
		// integer
		code("return jsonEncode(0)").equals("\"0\"");
		code("return jsonEncode(12)").equals("\"12\"");
		code("return jsonEncode(-589)").equals("\"-589\"");
		// real
		code("return jsonEncode(54.123)").equals("\"54.123\"");
		code("return jsonEncode(-65.89)").equals("\"-65.89\"");
		// long
		// code("return jsonEncode(1l)").equals("1");
		// code("return jsonEncode(1234567890987)").equals("1234567890987");
		// mpz
		// code("return jsonEncode(1m)").equals("1");
		// code("return jsonEncode(123456789098712345678909871234567890987m)").equals("'123456789098712345678909871234567890987'");
		// code("return jsonEncode(15m ** 5)").equals("'759375'");
		// boolean
		code("return jsonEncode(true)").equals("\"true\"");
		code("return jsonEncode(false)").equals("\"false\"");
		code("return jsonEncode(12 > 5)").equals("\"true\"");
		// string
		code("return jsonEncode('')").equals("\"\"\"\"");
		code("return jsonEncode('hello')").equals("\"\"hello\"\"");
		// array
		code("return jsonEncode([])").equals("\"[]\"");
		code("return jsonEncode([1, 2, 3])").equals("\"[1,2,3]\"");
		// object
		code_v3_("return jsonEncode({})").equals("\"{}\"");
		code_v3_("return jsonEncode({a: 1, b: 2, c: 3})").equals("\"{\"a\":1,\"b\":2,\"c\":3}\"");
		code_v3_("return jsonEncode({hello: [], b: {d: 12}, ccccc: [1, 2, [], 4]})").equals("\"{\"b\":{\"d\":12},\"ccccc\":[1,2,[],4],\"hello\":[]}\"");
		// function : not transformable into JSON
		// code("return jsonEncode(x -> x)").equals("''");
		// code("return jsonEncode([1, x -> x, 3])").equals("'[1, 3]'");
		code_v4_("var m = ['20000': {L:5}, '10000': {L:5}, '50000': {L:5}] return m").equals("[\"20000\" : {L: 5}, \"10000\" : {L: 5}, \"50000\" : {L: 5}]");
		code_v4_("var m = ['20000':['L':5], '10000':['L':5], '50000':['L':5]] return m").equals("[\"20000\" : [\"L\" : 5], \"10000\" : [\"L\" : 5], \"50000\" : [\"L\" : 5]]");
		code_v4_("var m = ['20000':['L':5], '10000':['L':5], '50000':['L':5]] return jsonEncode(m)").equals("\"{\"10000\":{\"L\":5},\"20000\":{\"L\":5},\"50000\":{\"L\":5}}\"");
		code_v4_("var m = ['20000':['L':5], '10000':['L':5], '50000':['L':5]] var o = {m: m} return jsonEncode(o)").equals("\"{\"m\":{\"10000\":{\"L\":5},\"20000\":{\"L\":5},\"50000\":{\"L\":5}}}\"");

		// Shared references re-encoded on parallel branches; cycles → null.
		code_v4_("var a = {test: 'valeur'} var b = {a: a, b: a} return jsonEncode(b)").equals("\"{\"a\":{\"test\":\"valeur\"},\"b\":{\"test\":\"valeur\"}}\"");
		code_v4_("var d = [1, 2, 3, 4] var e = {a: d, b: d, c: d} return jsonEncode(e)").equals("\"{\"a\":[1,2,3,4],\"b\":[1,2,3,4],\"c\":[1,2,3,4]}\"");
		code_v3_("var d = [1, 2, 3, 4] var e = ['a': d, 'b': d, 'c': d] return jsonEncode(e)").equals("\"{\"a\":[1,2,3,4],\"b\":[1,2,3,4],\"c\":[1,2,3,4]}\"");

		// section("Value.json()");
		// // null
		// code("null.json()").equals("'null'");
		// // integer
		// code("0.json()").equals("'0'");
		// code("12.json()").equals("'12'");
		// code("(-589).json()").equals("'-589'");
		// // real
		// code("54.123.json()").equals("'54.123'");
		// code("(-65.89).json()").equals("'-65.89'");
		// // long
		// code("(1l).json()").equals("'1'");
		// code("1234567890987.json()").equals("'1234567890987'");
		// // boolean
		// code("true.json()").equals("'true'");
		// code("false.json()").equals("'false'");
		// code("(12 > 5).json()").equals("'true'");
		// // string
		// code("''.json()").equals("'\"\"'");
		// code("'hello'.json()").equals("'\"hello\"'");
		// // array
		// code("[].json()").equals("'[]'");
		// code("[1, 2, 3].json()").equals("'[1, 2, 3]'");
		// code("['a', 'b', 'c'].json()").equals("'[\"a\", \"b\", \"c\"]'");
		// // set
		// code("<1, 2, 3>.json()").equals("'[1, 2, 3]'");
		// code("<9.99>.json()").equals("'[9.990000]'");
		// code("<'a', 'b', 'c'>.json()").equals("'[\"a\", \"b\", \"c\"]'");
		// // map
		// code("[1: 1].json()").equals("'{\"1\": 1}'");
		// code("['1': 1].json()").equals("'{\"1\": 1}'");
		// code("['a': 'b'].json()").equals("'{\"a\": \"b\"}'");
		// // object
		// code("{}.json()").equals("'{}'");
		// code("{a: 1, b: 2, c: 3}.json()").equals("'{\"a\":1,\"b\":2,\"c\":3}'");
		// code("{hello: [], b: {d: 12}, ccccc: [1, 2, [], 4]}.json()").equals("'{\"b\":{\"d\":12},\"ccccc\":[1, 2, [], 4],\"hello\":[]}'");
		// // class
		// code("Number.json()").equals("'\"<class Number>\"'");
	}

	@Test
	public void testJsonDecode() throws Exception {
		section("jsonDecode()");
		code("return jsonDecode('')").equals("null");
		code("return jsonDecode('null')").equals("null");
		code("return jsonDecode('true')").equals("true");
		code("return jsonDecode('false')").equals("false");

		code("return jsonDecode('12')").equals("12");
		code("return jsonDecode('-589')").equals("-589");
		code_v1("return jsonDecode('54.123')").equals("54,123");
		code_v2_("return jsonDecode('54.123')").equals("54.123");
		code_v1("return jsonDecode('-65.89')").equals("-65,89");
		code_v2_("return jsonDecode('-65.89')").equals("-65.89");
		code("return jsonDecode('1234567890987')").equals("1234567890987");

		code("return jsonDecode('\"\"')").equals("\"\"");
		code("return jsonDecode('\"hello\"')").equals("\"hello\"");

		code("return jsonDecode('[]')").equals("[]");
		code("return jsonDecode('[1,2,3]')").equals("[1, 2, 3]");
		code_v1("return jsonDecode('[1.6,2.1,3.77]')").equals("[1,6, 2,1, 3,77]");
		code_v2_("return jsonDecode('[1.6,2.1,3.77]')").equals("[1.6, 2.1, 3.77]");
		code("return jsonDecode('[\"a\",\"b\",\"c\"]')").equals("[\"a\", \"b\", \"c\"]");
		code("return jsonDecode('[[],[[],[]],[]]')").equals("[[], [[], []], []]");
		code_v1("return average(jsonDecode('[1, 2, 3, 4, 5]'))").equals("3");
		code_v2_4("return average(jsonDecode('[1, 2, 3, 4, 5]'))").equals("3.0");

		code_v1_3("return jsonDecode('{}')").equals("[]");
		code_v1_3("return jsonDecode('{\"a\":1,\"b\":2,\"c\":3}')").equals("[\"a\" : 1, \"b\" : 2, \"c\" : 3]");
		code_v1_3("return jsonDecode('{\"c\":1,\"b\":2,\"a\":3}')").equals("[\"a\" : 3, \"b\" : 2, \"c\" : 1]");
		code_v1_3("return jsonDecode('{\"b\":{\"d\":12},\"ccccc\":[1,2,[],4],\"hello\":[]}')").equals("[\"b\" : [\"d\" : 12], \"ccccc\" : [1, 2, [], 4], \"hello\" : []]");
		code_v4_("return jsonDecode('{}')").equals("{}");
		code_v4_("return jsonDecode('{\"a\":1,\"b\":2,\"c\":3}')").equals("{a: 1, b: 2, c: 3}");
		code_v4_("return jsonDecode('{\"b\":{\"d\":12},\"ccccc\":[1,2,[],4],\"hello\":[]}')").equals("{b: {d: 12}, ccccc: [1, 2, [], 4], hello: []}");
	}

	@Test
	public void testFileRead() throws Exception {
		section("fileRead()");
		// Lecture réelle et cache : TestIncludeCache (le système de fichiers des ressources n'a pas de dossiers).
		code_v4_("return fileRead('nope.json')").error(Error.FILE_NOT_FOUND);
		// Chemin calculé : lu à l'exécution, introuvable hors des fichiers d'une IA
		code_v4_("var p = 'a.json' return fileRead(p)").equals("null");
		// Un chemin qui ne peut pas être une chaîne reste refusé à l'analyse
		code_v4_("return fileRead(12)").error(Error.FILE_PATH_EXPECTED);
		code_v4_("var f = fileRead return f").error(Error.FILE_PATH_EXPECTED);
	}

	@Test
	public void testCombinations() throws Exception {
		section("Combinations");
		code("var v = 'salut' return jsonDecode(jsonEncode(v)) == v").equals("true");
		code_v3("var v = {b: {d: 12}, cc: [[], 4], h: []} return string(jsonDecode(jsonEncode(v))) == string(v)").equals("false");
		code_v4_("var v = {b: {d: 12}, cc: [[], 4], h: []} return string(jsonDecode(jsonEncode(v))) == string(v)").equals("true");
		code("var v = 'salut' return jsonEncode(jsonEncode(v))").equals("\"\"\\\"salut\\\"\"\"");
	}

	@Test
	public void testSharedReferencesBilledWhileBuilding() throws Exception {
		section("jsonEncode() : une référence partagée se facture à chaque occurrence");
		code_v4("var a = [1] for (var i = 0; i < 3; i++) a = [a, a] return jsonEncode(a)").equals("\"[[[[1],[1]],[[1],[1]]],[[[1],[1]],[[1],[1]]]]\"");
		code_v4("var a = [1] for (var i = 0; i < 40; i++) a = [a, a] return jsonEncode(a)").max_ops(10_000_000).equals("\"\"");
		section("jsonDecode() : un texte refusé se facture à sa longueur");
		code_v4("var s = 'x' for (var i = 0; i < 17; i++) s += s for (var k = 0; k < 20; k++) jsonDecode(s) return 1").max_ops(10_000_000).error(Error.TOO_MUCH_OPERATIONS);
	}

	@Test
	public void testDeepNestingReturnsNull() throws Exception {
		// Deeply-nested JSON used to throw StackOverflowError, killing the worker
		// thread. The mapper now caps nesting at 64 and jsonDecode catches Throwable,
		// so a hostile payload returns null instead of crashing.
		section("jsonDecode() depth limit");
		code("var s = '' for (var i = 0; i < 5000; i++) s = '[' + s + ']' return jsonDecode(s)").equals("null");
	}

	@Test
	public void testBuiltStringLength() throws Exception {
		section("Longueur des chaînes fabriquées (MAX_STRING_LENGTH)");
		var big = "var s = 'x' for (var i = 0; i < 19; i++) s += s var a = [] for (var i = 0; i < 100; i++) push(a, s) ";
		code_v4(big + "return join(a, '')").error(Error.OUT_OF_MEMORY);
		code_v4(big + "return string(a)").error(Error.OUT_OF_MEMORY);
		code_v4(big + "var m = [:] for (var i = 0; i < 100; i++) m[i] = s return string(m)").error(Error.OUT_OF_MEMORY);
		code_v4(big + "return jsonEncode(a)").equals("\"\"");
		code_v1_3(big + "return join(a, '')").error(Error.OUT_OF_MEMORY);
		var underLimit = big.replace("i < 100", "i < 10"); // 10 × 524 288 caractères
		code_v4(underLimit + "return length(join(a, ''))").equals("5242880");
		code_v4(underLimit + "return length(jsonEncode(a))").equals("5242911");
	}

	@Test
	public void testJsonEncodeObjectFields() throws Exception {
		section("jsonEncode of an object with an id field");
		// L'identifiant interne de l'objet n'est pas exporté
		code_v4("class A { id = 12 x = 1 } return jsonEncode(new A())").equals("\"{\"id\":12,\"x\":1}\"");
		code_v4("class A { x = 1 } return jsonEncode(new A())").equals("\"{\"x\":1}\"");
		code_v4("class A { private p = 3 } return jsonEncode(new A())").equals("\"{\"p\":3}\"");
		// v5 : les champs publics de la classe et de ses parentes seulement
		code_v5_("class A { id = 12 private p = 3 protected q = 4 } return jsonEncode(new A())").equals("\"{\"id\":12}\"");
		code_v5_("class A { x = 1 } class B extends A { y = 2 } return jsonEncode(new B())").equals("\"{\"y\":2,\"x\":1}\"");
	}

}
