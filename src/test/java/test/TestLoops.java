package test;


import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;

import leekscript.common.Error;

@ExtendWith(SummaryExtension.class)
public class TestLoops extends TestCommon {


		@Test
	public void testInit() throws Exception {
		/*
		* While loops
		*/
	}

	@Test
	public void testWhile_loops() throws Exception {
		section("While loops");
		code("var i = 0 while (i < 10) { i++ } return i;").equals("10");
		code("var i = 0 var s = 0 while (i < 10) { s += i i++ } return s;").equals("45");
		code("var i = 0 while (i < 100) { i++ if (i == 50) break } return i;").equals("50");
		code("var i = 0 var a = 0 while (i < 10) { i++ if (i < 8) continue a++ } return a;").equals("3");
		code("while (true) { break }").equals("null");
		code("var i = 10 while (['hello', i][1]) { i-- } return i;").equals("0");
		code("var i = 0 while (i < 10) i++ return i;").equals("10");
		// code("var i = 5 while (i-- > 0) { System.print(i) }").output("4\n3\n2\n1\n0\n");
		code("while (true) { return 12 }").equals("12");
		code_v1_4("var n = 5 var a = [] while (n--) { push(a, 1) }").equals("null");
		code_v1_4("var n = 5 var a = [] while (n--) { push(a, 1) } return a;").equals("[1, 1, 1, 1, 1]");
		code_v1_4("var n = 5 var a = [] while (n--) { push(a, 1) } return a;").equals("[1, 1, 1, 1, 1]");
		code("var mp = 10, grow = [100] while (mp--) { grow = [1] } return grow;").equals("[1]");
		// DISABLED_code("var a = [] while |a += 'a'| < 5 { a += 'b' } return a;").equals("['a', 'b', 'a', 'b', 'a']");
		code_v1_4("var s = 0 var j = [] while (count(j) < 10) { push(j, 'a') s++ } return s;").equals("10");
		// DISABLED_code("var s = [] var i = 10 while (i--) { if i < 5 { s += i } else { s += ('a'.code() + i).char() } } return s;").equals("['j', 'i', 'h', 'g', 'f', 4, 3, 2, 1, 0]");
		// DISABLED_code("var s = <> var i = 10 while (i--) { if i < 5 { s += i } else { s += ('a'.code() + i).char() } } return s;").equals("<0, 1, 2, 3, 4, 'f', 'g', 'h', 'i', 'j'>");
		// DISABLED_code("var s = [:] var i = 10 while (i--) { if i < 5 { s[i] = 5.5 } else { s['a'] = i } } return s;").equals("[0: 5.5, 1: 5.5, 2: 5.5, 3: 5.5, 4: 5.5, 'a': 5]");
		// DISABLED_code("var s = [:] var i = 10 while (i--) { if i < 5 { s[i] = 12 } else { s[1 / i] = 7 } } return s;").equals("[0: 12, 0.111111: 7, 0.125: 7, 0.142857: 7, 0.166667: 7, 0.2: 7, 1: 12, 2: 12, 3: 12, 4: 12]");
		// DISABLED_code("var s = [:] var i = 10 while (i--) { if i < 5 { s[i] = 12 } else { s[12] = i } } return s;").equals("[0: 12, 1: 12, 2: 12, 3: 12, 4: 12, 12: 5]");
		// DISABLED_code("var a = 5 while (a-- > 0);").equals("null");
		code("var i = 10 while (i--); return i;").equals("-1");
		code("var i = 10 while (--i); return i;").equals("0");
		code("var t = 0; while(t<5){ t++; return t;}").equals("1");
		code("var t = 0; while(t<5){ t++; return t;} return 0;").equals("1");
	}

	@Test
	public void testDouble_while_loops() throws Exception {
		section("Double while loops");
		code_v1_4("var s = [] var i = 0 while (i < 2) { i++ var j = 0 while (j < 3) { j++ push(s, j) }} return s;").equals("[1, 2, 3, 1, 2, 3]");
		code_v1_4("var s = [] var i = 0 var j = 0 while (i < 2) { i++ j = 0 while (j < 3) { j++ push(s, j) }} return s;").equals("[1, 2, 3, 1, 2, 3]");
		code_v1_4("var s = [] var i = 0 var j = 0 while (i < 4) { j = i i++ while (j < 4) { j++ push(s, j) }} return s;").equals("[1, 2, 3, 4, 2, 3, 4, 3, 4, 4]");
		code_v1_4("var s = [] var i = 0 while (i < 2) { i++ var j = 0 while (j < 2) { j++ var k = 0 while (k < 2) { k++ push(s, k) }}} return s;").equals("[1, 2, 1, 2, 1, 2, 1, 2]");
		code_v1("var s = [] var i = 0 while (i < 2) { i++ push(s, 0.5) var j = 0 while (j < 3) { j++ push(s, j) }} return s;").equals("[0,5, 1, 2, 3, 0,5, 1, 2, 3]");
		code_v2_4("var s = [] var i = 0 while (i < 2) { i++ push(s, 0.5) var j = 0 while (j < 3) { j++ push(s, j) }} return s;").equals("[0.5, 1, 2, 3, 0.5, 1, 2, 3]");
		// DISABLED_code("var s = [] var i = 0 while (i < 2) { i++ s.push([]) var j = 0 while j < 3 { j++ s[|s| - 1] += 1 }} s").equals("[[1, 1, 1], [1, 1, 1]]");
		// DISABLED_code("var s = [] var i = 0 while (i < 2) { i++ s.push([]) var j = 0 while j < 3 { j++ s[|s| - 1] += ('a'.code() + 3 * (i - 1) + j - 1).char() }} s").equals("[['a', 'b', 'c'], ['d', 'e', 'f']]");
		// file("test/code/loops/lot_of_whiles_int.leek").equals("30030");
		// file("test/code/loops/lot_of_whiles_array.leek").equals("30030");
	}

	@Test
	public void testDo_while() throws Exception {
		section("Do while");
		code("var i = 0 do { i++ } while (i < 10); return i;").equals("10");
		code("var i = 0 var s = 0 do { s += i i++ } while (i < 10); return s;").equals("45");
		code("var i = 0 do { i++ if (i == 50) break } while (i < 100); return i;").equals("50");
		code("function f(A) { var i = 0 do { i++ } while (i < A); return i } return f(10);").equals("10");
		code("var i = 0 var a = 0 do { i++ if (i < 8) continue a++ } while (i < 10); return a;").equals("3");
		code("do { break } while (true);").equals("null");
		code("do { if (true) return 12 } while (true); return 1;").equals("12");
		code("var t = 0; do { t++; return t; } while (t < 5);").equals("1");
		// Le corps s'exécute au moins une fois et retourne : la suite est du code mort
		code("var t = 0; do { t++; return t;} while (t < 5); return 2;").error(Error.CANT_ADD_INSTRUCTION_AFTER_BREAK);
		// #2891 : un corps sans accolades qui est lui-même un bloc sans accolades (`if`, `while`,
		// `for`…) fermait le do avant son `while (…)`, lu ensuite comme une nouvelle boucle
		code("do if (true) debug('test'); while (false); return 1").equals("1");
		code("var n = 0 do if (true) n++; while (n < 3); return n").equals("3");
		code("var n = 0 do\n\tif (true) n++\nwhile (n < 3)\nreturn n").equals("3");
		code("var n = 0 do if (n > 100) n = 0; else n++; while (n < 3); return n").equals("3");
		code("var n = 0 do if (n > 100) n = 0; else if (n > 50) n = 1; else n++; while (n < 3) return n").equals("3");
		code("var n = 0 do for (var i = 0; i < 2; i++) n++; while (n < 5); return n").equals("6");
		code("var n = 0 do do n++; while (n < 2); while (n < 5); return n").equals("5");
		code("var n = 0 if (true) do n++; while (n < 2); else n = 10; return n").equals("2");
		code("function f() { var n = 0; do if (true) n++; while (n < 3); return n } return f()").equals("3");
		// Même chose dans le corps d'un case, qui ferme ses blocs sans accolades par sa propre boucle
		code_v3_("var a = 0; switch (1) { case 1: do if (a < 9) a++; while (a < 3); break; } return a").equals("3");
		code_v3_("var a = 0; switch (1) { case 1: do a++; while (a < 3); } return a").equals("3");
		code_v3_("var a = 0; switch (1) { case 1: do if (a > 100) a = 0; else a++; while (a < 3); case 2: a += 10 } return a").equals("13");
	}

	@Test
	public void testForeachIteratorMustBeLocal() throws Exception {
		section("foreach : variable de boucle non-locale → erreur claire, pas un crash (#3101)");
		// Un champ statique ou d'instance comme variable de boucle (sans `var`) : erreur claire,
		// comme `for (T.champ in …)`. Avec une clé, il faisait planter le compilateur (NPE).
		code_v4_("class T { static s = 0 static go() { for (s in [1, 2, 3]) {} return s } } return T.go()").compileError(Error.VARIABLE_NAME_EXPECTED);
		code_v4_("global maMap = ['index': 'value'] class toto { static maVar; static init() { for (maVar in maMap) {} } } toto.init() return 1").compileError(Error.VARIABLE_NAME_EXPECTED);
		code_v4_("class T { static k static go() { for (k : var v in [1, 2, 3]) {} return k } } return T.go()").compileError(Error.VARIABLE_NAME_EXPECTED);
		code_v4_("class T { static v static go() { for (var k : v in [1, 2, 3]) {} return v } } return T.go()").compileError(Error.VARIABLE_NAME_EXPECTED);
		code_v4_("class T { f m() { for (f in [1, 2, 3]) {} return f } } return new T().m()").compileError(Error.VARIABLE_NAME_EXPECTED);
		code("for (zz in [1]) {} return 1").compileError(Error.UNKNOWN_VARIABLE_OR_FUNCTION);
		code("for (zz : var v in [1]) {} return 1").compileError(Error.UNKNOWN_VARIABLE_OR_FUNCTION);
		// Les formes valides restent valides : local pré-déclaré, paramètre et global.
		code("var v = 0 for (v in [1, 2, 3]) {} return v").equals("3");
		code("global g = 0 for (g in [1, 2, 3]) {} return g").equals("3");
		code("var k var v for (k : v in [5, 6]) {} return [k, v]").equals("[1, 6]");
		code("global k global v for (k : v in [5, 6]) {} return [k, v]").equals("[1, 6]");
		code("function f(k, v) { for (k : v in [5, 6]) {} return [k, v] } return f(0, 0)").equals("[1, 6]");
		code("for (var x in [1, 2, 3]) {} return 0").equals("0");
		// Le contournement recommandé fonctionne.
		code_v4_("class T { static s = 0 static go() { for (var x in [1, 2, 3]) { s = x } return s } } return T.go()").equals("3");
	}

	@Test
	public void testDo_while_abrupt_exit_completes_normally() throws Exception {
		section("Do while : un break/continue le rend terminable normalement");
		// `do { ... return }` ne retourne plus toujours dès qu'un break ou un
		// continue peut en sortir : le return implicite qui suit doit être émis,
		// sinon javac réclame un « missing return statement ».
		code_v3_("function f(x) { do { if (x == 1) break return 1 } while (x > 5) } return f(1)").equals("null");
		code_v3_("function f(x) { do { if (x == 1) continue return 1 } while (x > 5) } return f(1)").equals("null");
		code_v3_("function f(x) { do { if (x == 2) break return 1 } while (x > 5) } return f(1)").equals("1");
		// Et le code qui suit la boucle redevient légal
		code_v3_("function f(x) { do { if (x == 1) break return 1 } while (x > 5) return 2 } return f(1)").equals("2");
		// Un break qui vise une boucle imbriquée ne compte pas : le do-while
		// retourne toujours, et la suite reste du code mort
		code_v3_("function f(x) { do { for (var i = 0; i < 2; i++) { if (x == 1) break } return 1 } while (x > 5) } return f(1)").equals("1");
		code_v3_("function f(x) { do { for (var i = 0; i < 2; i++) { if (x == 1) break } return 1 } while (x > 5) return 2 }").error(Error.CANT_ADD_INSTRUCTION_AFTER_BREAK);
		// En revanche un continue dans un switch imbriqué vise bien le do-while
		code_v3_("function f(x) { do { switch (x) { case 1: continue default: } return 1 } while (x > 5) } return f(1)").equals("null");
	}

	@Test
	public void testDo_while_without_semicolon() throws Exception {
		section("Do while without semicolon");
		code("var i = 0 do { i++ } while (i < 10) return i;").equals("10");
		code("var i = 0 var s = 0 do { s += i i++ } while (i < 10) return s;").equals("45");
		code("var i = 0 do { i++ if (i == 50) break } while (i < 100) return i;").equals("50");
		code("function f(A) { var i = 0 do { i++ } while (i < A) return i } return f(10);").equals("10");
		code("var i = 0 var a = 0 do { i++ if (i < 8) continue a++ } while (i < 10) return a;").equals("3");
		code("do { break } while (true) return 1;").equals("1");
		code("do { if (true) return 12 } while (true) return 1;").equals("12");
		code("var t = 0 do { t++ return t } while (t < 5)").equals("1");
	}

	@Test
	public void testDo_while_missing_condition() throws Exception {
		section("Do while without closing condition");
		// Un do sans accolade dont le corps absorbe le while de fermeture laissait
		// la condition nulle et faisait planter la génération de code (NPE #4375).
		// On attend désormais une erreur de compilation propre.
		code("do while (true);").error(Error.WHILE_EXPECTED_AFTER_DO);
		code("var i = 0 do while (i < 10);").error(Error.WHILE_EXPECTED_AFTER_DO);
		code("do while (true) while (false);").error(Error.WHILE_EXPECTED_AFTER_DO);
		// Formes valides : le corps (vide ou boucle complète) puis le while ferme le do.
		code("do {} while (false);").equals("null");
		code("do; while (false);").equals("null");
		code("var i = 0 do while (i < 3) { i++ } while (false); return i;").equals("3");
	}

	@Test
	public void testFor_loops() throws Exception {
		section("For loops");
		// code("for var i = 0; ; i++ {}").ops_limit(1000).exception(ls::vm::Exception::OPERATION_LIMIT_EXCEEDED);
		code("for (var i = 0; false; i++) {}").equals("null");
		code("for (var i = 0; i < 10; i++) {}").equals("null");
		// DISABLED_code("var s = 0 for (var i = 0; i < 5; i++) do s += i end s").equals("10");
		// DISABLED_code("var s = 0 for (var i = 0; i < 10; i += 2) do s += i end s").equals("20");
		code("var s = 0 for (var i = 0; i < 5; i++) { s += i } return s;").equals("10");
		code("var s = 0 for (var i = 0; i < 10; i += 2) { s += i } return s;").equals("20");
		code("var a = 0 for (var i = 0; i < 10; i++) { a++ } return a;").equals("10");
		code("var a = 0 for (var i = 0; i < 10; i++) { if (i < 5) { continue } a++ } return a;").equals("5");
		code("var a = 0 for (var i = 0; i < 10; i++) { if (i > 5) { break } a++ } return a;").equals("6");
		code_v1_4("var c = 0 for (var t = []; count(t) < 10; push(t, 'x')) { c++ } return c;").equals("10");
		// DISABLED_code("var s = 0 for (var m = [1: 3, 2: 2, 3: 1]; m; var l = 0 for (k, x in m) { l = k } m.erase(l)) { for (x in m) { s += x } } return s;").equals("14");
		code("for (var i = 0; ['', i < 10][1]; i++) {}").equals("null");
		// DISABLED_code("var i = ['', 1][1] for (; i < 10; i <<= 1) {}").equals("null");
		// code("for (var i = 0, j = 0; i < 5; i++, j++) { System.print(i + ', ' + j) }").output("0, 0\n1, 1\n2, 2\n3, 3\n4, 4\n");
		// code("for (var i = 0, j = 10; i < 5; i++, j += 2) { System.print(i + ', ' + j) }").output("0, 10\n1, 12\n2, 14\n3, 16\n4, 18\n");
		// DISABLED_code("for (var i = 0, j = 1, k = 2, l = 3; i < 5; i++, j++, k++, l++) { System.print([i j k l]) }").output("[0, 1, 2, 3]\n[1, 2, 3, 4]\n[2, 3, 4, 5]\n[3, 4, 5, 6]\n[4, 5, 6, 7]\n");
		// code("for var i = 0m; i < 10m; i++ {}").equals("(void)");
		// code("var s = 0m for var i = 0m; i < 10m; i++ { s += i } s").equals("45");
		// code("var s = 0m for var i = 0m; i < 10m; i += 2m { s += i } s").equals("20");
		code("function f() => Function< => void> { var a = 0; var b = 10; return function() => void { for (var range = a; range <= b; range += 1) {} } }").equals("null");
	}

	@Test
	public void testFor_variable_defined_before_the_loop() throws Exception {
		section("For variable defined before the loop");
		// DISABLED_code("var i = 0 for (; i < 10; i++) { } return i;").equals("10");
		code("var i = 0 for (i = 0; i < 10; i++) { } return i;").equals("10");
		code("var i = 0 for (i = 0; i < 10; i++) { if (i == 5) { break } } return i;").equals("5");
		code_v1("var i var c = 0 for (i = 0; i < 20; i += 0.573) { c++ } return i;").equals("20,055");
		code_v2_("var i var c = 0 for (i = 0; i < 20; i += 0.573) { c++ } return i;").equals("20.05500000000001");
		code_v1_4("var i = 's' var c = 0 for (i = []; count(i) < 8; push(i, 1)) { c++ } return i;").equals("[1, 1, 1, 1, 1, 1, 1, 1]");
		code_strict_v1_4("any i = 's' var c = 0 for (i = []; count(i) < 8; push(i, 1)) { c++ } return i;").equals("[1, 1, 1, 1, 1, 1, 1, 1]");
		// DISABLED_code("var i = 0 for (; i < 10; i += 0.5) { } return i;").equals("10");
		// code("var i = 0 for (i = 2l; i < 10; i += 0.5) { } return i;").equals("10");
	}

	@Test
	public void testFor_whitout_braces() throws Exception {
		section("For whitout braces");
		code("var s = 0 for (var i = 0; i < 10; i++) s += i return s;").equals("45");
	}

	@Test
	public void testFor_loops_with_returns() throws Exception {
		section("For loops with returns");
		// DISABLED_code("for (return 12; true; null) {}").equals("12");
		// DISABLED_code("for (;; return 'hello') {}").equals("'hello'");
		code("for(var i=0;i<3;i++){ return i; }").equals("0");
		code("for(var i=0;i<3;i++){ return i; } return 2;").equals("0");
	}

	@Test
	public void testNested_for_loops() throws Exception {
		section("Nested for loops");
		code("var s = 0 for (var i = 0; i < 10; ++i) { for (var j = 0; j < 10; ++j) { s++ }} return s;").equals("100");
		code("var s = 0 for (var i = 0; i < 5; ++i) { for (var j = 0; j < 5; ++j) { for (var k = 0; k < 5; ++k) { s++ }}} return s;").equals("125");
		code("var s = 0 for (var i = 0; i < 10; i += 1) { for (var j = 0; j < 10; j += 1) { s++ }} return s;").equals("100");
		// DISABLED_code("var s = 0 for (var i = 0; i < 10; i += 1) { var j = 0 for (; j < 10; j += 1) { s++ }} return s;").equals("100");
		// file("test/code/loops/lot_of_fors_int.leek").equals("15015");
		// file("test/code/loops/lot_of_fors_array.leek").equals("15015");
		code_v1_3("var tabmulti=[]; for (var i = 0; i < 8; ++i) tabmulti[i]=1; return tabmulti").equals("[1, 1, 1, 1, 1, 1, 1, 1]");
		code_v4_("var tabmulti=[]; for (var i = 0; i < 8; ++i) tabmulti[i]=1; return tabmulti").equals("[]");
		code_strict_v4_("any tabmulti=[]; for (var i = 0; i < 8; ++i) tabmulti[i]=1; return tabmulti").error(Error.ARRAY_OUT_OF_BOUND);
		code_v1_3("var tabmulti=[]; for (var i = 0; i < 9; ++i) tabmulti[i]=1; return tabmulti").equals("[1, 1, 1, 1, 1, 1, 1, 1, 1]");
		code_v4_("var tabmulti=[]; for (var i = 0; i < 9; ++i) tabmulti[i]=1; return tabmulti").equals("[]");
		code_strict_v4_("any tabmulti=[]; for (var i = 0; i < 9; ++i) tabmulti[i]=1; return tabmulti").error(Error.ARRAY_OUT_OF_BOUND);
		code_v1_3("var tabmulti=[]; for (var i = 0; i < 50; ++i) tabmulti[i]=1; return tabmulti").equals("[1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1]");
		code_v4_("var tabmulti=[]; for (var i = 0; i < 50; ++i) tabmulti[i]=1; return tabmulti").equals("[]");
		code_strict_v4_("any tabmulti=[]; for (var i = 0; i < 50; ++i) tabmulti[i]=1; return tabmulti").error(Error.ARRAY_OUT_OF_BOUND);
		code_v1_3("var tabmulti=[[],[],[],[],[]]; var i = 3, j = -2 tabmulti[i][j]=i*j; return tabmulti").equals("[[], [], [], [-2 : -6], []]");
		code_v4_("var tabmulti=[[],[],[],[],[]]; var i = 3, j = -2 tabmulti[i][j]=i*j; return tabmulti").equals("[[], [], [], [], []]");
		code_strict_v4_("any tabmulti=[[],[],[],[],[]]; var i = 3, j = -2 tabmulti[i][j]=i*j; return tabmulti").error(Error.ARRAY_OUT_OF_BOUND);
		code("var tabmulti=[[],[],[],[],[]]; var vPM=4; for(var i=0;i<=vPM;i++){ for(var j=-vPM;j<=vPM;j++){ }} return tabmulti").equals("[[], [], [], [], []]");
		code_v1_3("var tabmulti=[[],[],[],[],[]]; var vPM=1; for(var i=0;i<=vPM;i++){ for(var j=-vPM;j<=vPM;j++){ tabmulti[i][j]=i*j;}} return tabmulti").equals("[[-1 : 0, 0 : 0, 1 : 0], [-1 : -1, 0 : 0, 1 : 1], [], [], []]");
		code_v4_("var tabmulti=[[:],[:],[:],[:],[:]]; var vPM=1; for(var i=0;i<=vPM;i++){ for(var j=-vPM;j<=vPM;j++){ tabmulti[i][j]=i*j;}} return tabmulti").equals("[[-1 : 0, 0 : 0, 1 : 0], [-1 : -1, 0 : 0, 1 : 1], [:], [:], [:]]");
		code_strict_v4_("any tabmulti=[[:],[:],[:],[:],[:]]; var vPM=1; for(var i=0;i<=vPM;i++){ for(var j=-vPM;j<=vPM;j++){ tabmulti[i][j]=i*j;}} return tabmulti").equals("[[-1 : 0, 0 : 0, 1 : 0], [-1 : -1, 0 : 0, 1 : 1], [:], [:], [:]]");
		code_v1_3("var tabmulti=[[],[],[],[],[]]; var vPM=2; for(var i=0;i<=vPM;i++){ for(var j=-vPM;j<=vPM;j++){ tabmulti[i][j]=i*j;}} return tabmulti").equals("[[-2 : 0, -1 : 0, 0 : 0, 1 : 0, 2 : 0], [-2 : -2, -1 : -1, 0 : 0, 1 : 1, 2 : 2], [-2 : -4, -1 : -2, 0 : 0, 1 : 2, 2 : 4], [], []]");
		code_v4_("var tabmulti=[[:],[:],[:],[:],[:]]; var vPM=2; for(var i=0;i<=vPM;i++){ for(var j=-vPM;j<=vPM;j++){ tabmulti[i][j]=i*j;}} return tabmulti").equals("[[-2 : 0, -1 : 0, 0 : 0, 1 : 0, 2 : 0], [-2 : -2, -1 : -1, 0 : 0, 1 : 1, 2 : 2], [-2 : -4, -1 : -2, 0 : 0, 1 : 2, 2 : 4], [:], [:]]");
		code_strict_v4_("any tabmulti=[[:],[:],[:],[:],[:]]; var vPM=2; for(var i=0;i<=vPM;i++){ for(var j=-vPM;j<=vPM;j++){ tabmulti[i][j]=i*j;}} return tabmulti").equals("[[-2 : 0, -1 : 0, 0 : 0, 1 : 0, 2 : 0], [-2 : -2, -1 : -1, 0 : 0, 1 : 1, 2 : 2], [-2 : -4, -1 : -2, 0 : 0, 1 : 2, 2 : 4], [:], [:]]");
		code_v1_3("var tabmulti=[[],[],[],[],[]]; var vPM=3; for(var i=0;i<=vPM;i++){ for(var j=-vPM;j<=vPM;j++){ tabmulti[i][j]=i*j;}} return tabmulti").equals("[[-3 : 0, -2 : 0, -1 : 0, 0 : 0, 1 : 0, 2 : 0, 3 : 0], [-3 : -3, -2 : -2, -1 : -1, 0 : 0, 1 : 1, 2 : 2, 3 : 3], [-3 : -6, -2 : -4, -1 : -2, 0 : 0, 1 : 2, 2 : 4, 3 : 6], [-3 : -9, -2 : -6, -1 : -3, 0 : 0, 1 : 3, 2 : 6, 3 : 9], []]");
		code_v4_("var tabmulti=[[:],[:],[:],[:],[:]]; var vPM=3; for(var i=0;i<=vPM;i++){ for(var j=-vPM;j<=vPM;j++){ tabmulti[i][j]=i*j;}} return tabmulti").equals("[[-3 : 0, -2 : 0, -1 : 0, 0 : 0, 1 : 0, 2 : 0, 3 : 0], [-3 : -3, -2 : -2, -1 : -1, 0 : 0, 1 : 1, 2 : 2, 3 : 3], [-3 : -6, -2 : -4, -1 : -2, 0 : 0, 1 : 2, 2 : 4, 3 : 6], [-3 : -9, -2 : -6, -1 : -3, 0 : 0, 1 : 3, 2 : 6, 3 : 9], [:]]");
		code_strict_v4_("any tabmulti=[[:],[:],[:],[:],[:]]; var vPM=3; for(var i=0;i<=vPM;i++){ for(var j=-vPM;j<=vPM;j++){ tabmulti[i][j]=i*j;}} return tabmulti").equals("[[-3 : 0, -2 : 0, -1 : 0, 0 : 0, 1 : 0, 2 : 0, 3 : 0], [-3 : -3, -2 : -2, -1 : -1, 0 : 0, 1 : 1, 2 : 2, 3 : 3], [-3 : -6, -2 : -4, -1 : -2, 0 : 0, 1 : 2, 2 : 4, 3 : 6], [-3 : -9, -2 : -6, -1 : -3, 0 : 0, 1 : 3, 2 : 6, 3 : 9], [:]]");
		code_v1_3("var tabmulti=[[],[],[],[],[]]; var vPM=4; for(var i=0;i<=vPM;i++){ for(var j=-vPM;j<=vPM;j++){ tabmulti[i][j]=i*j;}} return tabmulti").equals("[[-4 : 0, -3 : 0, -2 : 0, -1 : 0, 0 : 0, 1 : 0, 2 : 0, 3 : 0, 4 : 0], [-4 : -4, -3 : -3, -2 : -2, -1 : -1, 0 : 0, 1 : 1, 2 : 2, 3 : 3, 4 : 4], [-4 : -8, -3 : -6, -2 : -4, -1 : -2, 0 : 0, 1 : 2, 2 : 4, 3 : 6, 4 : 8], [-4 : -12, -3 : -9, -2 : -6, -1 : -3, 0 : 0, 1 : 3, 2 : 6, 3 : 9, 4 : 12], [-4 : -16, -3 : -12, -2 : -8, -1 : -4, 0 : 0, 1 : 4, 2 : 8, 3 : 12, 4 : 16]]");
		code_v4_("var tabmulti=[[:],[:],[:],[:],[:]]; var vPM=4; for(var i=0;i<=vPM;i++){ for(var j=-vPM;j<=vPM;j++){ tabmulti[i][j]=i*j;}} return tabmulti").equals("[[-4 : 0, -3 : 0, -2 : 0, -1 : 0, 0 : 0, 1 : 0, 2 : 0, 3 : 0, 4 : 0], [-4 : -4, -3 : -3, -2 : -2, -1 : -1, 0 : 0, 1 : 1, 2 : 2, 3 : 3, 4 : 4], [-4 : -8, -3 : -6, -2 : -4, -1 : -2, 0 : 0, 1 : 2, 2 : 4, 3 : 6, 4 : 8], [-4 : -12, -3 : -9, -2 : -6, -1 : -3, 0 : 0, 1 : 3, 2 : 6, 3 : 9, 4 : 12], [-4 : -16, -3 : -12, -2 : -8, -1 : -4, 0 : 0, 1 : 4, 2 : 8, 3 : 12, 4 : 16]]");
		code_strict_v4_("any tabmulti=[[:],[:],[:],[:],[:]]; var vPM=4; for(var i=0;i<=vPM;i++){ for(var j=-vPM;j<=vPM;j++){ tabmulti[i][j]=i*j;}} return tabmulti").equals("[[-4 : 0, -3 : 0, -2 : 0, -1 : 0, 0 : 0, 1 : 0, 2 : 0, 3 : 0, 4 : 0], [-4 : -4, -3 : -3, -2 : -2, -1 : -1, 0 : 0, 1 : 1, 2 : 2, 3 : 3, 4 : 4], [-4 : -8, -3 : -6, -2 : -4, -1 : -2, 0 : 0, 1 : 2, 2 : 4, 3 : 6, 4 : 8], [-4 : -12, -3 : -9, -2 : -6, -1 : -3, 0 : 0, 1 : 3, 2 : 6, 3 : 9, 4 : 12], [-4 : -16, -3 : -12, -2 : -8, -1 : -4, 0 : 0, 1 : 4, 2 : 8, 3 : 12, 4 : 16]]");
	}

	@Test
	public void testMix_for_and_while_loops() throws Exception {
		section("Mix for and while loops");
		code("var s = 0 for (var i = 0; i < 10; i += 1) { var j = 10 while (j--) { s++ }} return s;").equals("100");
		code_v1_4("var s = [] for (var i = 0; i < 2; i += 1) { var j = 0 while (j < 3) { j++ push(s, 1) }} return s;").equals("[1, 1, 1, 1, 1, 1]");
		code_v1_4("var s = 0 for (var i = 0; i < 10; i += 1) { var j = [] while (count(j) < 10) { push(j, 'a') s++ }} return s;").equals("100");
		code_v1_4("var s = [] var i = 3 while (i--) { for (var j = 0; j < 2; ++j) { push(s, j) }} return s;").equals("[0, 1, 0, 1, 0, 1]");
		code_v1_4("var s = [] var i = 3 var j while (i--) { for (j = 0; j < 2; ++j) { push(s, j) }} return s;").equals("[0, 1, 0, 1, 0, 1]");
		code("for (var x in [1, 2, 3]) { for (var x = 0; x < 10; ++x) { } }").error(Error.VARIABLE_NAME_UNAVAILABLE);

		header("Foreach loops");
	}

	@Test
	public void testEmpty_containers() throws Exception {
		section("Empty containers");
		code("for (var v in []) {}").equals("null");
		// code("for (v in new Array) {}").equals("(void)");
		code("var s = 0; var a; for (a in [1, 2, 3]) { s += a } return s").equals("6");
		code("var s = 0; var a; for (var k : a in [1, 2, 3]) { s += a } return s").equals("6");
		code("var s = 0; var k; for (k : var a in [1, 2, 3, 4, 5]) { s += k } return s").equals("10");
		// DISABLED_code("for (var x in 12) {}").error(Error.NOT_ITERABLE);
	}

	@Test
	public void testForeach_array_modified() throws Exception {
		section("Foreach on a modified array");
		// Le parcours d'un tableau relit sa taille à chaque tour et lit l'élément courant au moment du tour
		var p1 = "var a = [1, 2, 3]; var r = []; for (var x in a) { if (count(a) < 6) push(a, x * 10); push(r, x) } return [r, a]";
		code_v4(p1).equals("[[1, 2, 3, 10, 20, 30], [1, 2, 3, 10, 20, 30]]");
		code_v4(p1).ops(61);
		code_v4("var a = [1, 2, 3, 4]; var r = []; for (var x in a) { removeElement(a, x); push(r, x) } return [r, a]").equals("[[1, 3], [2, 4]]");
		code_v4("var a = [1, 2, 3, 4]; var r = []; for (var k : var x in a) { if (k == 0) { remove(a, 2) } push(r, [k, x]) } return [r, a]").equals("[[[0, 1], [1, 2], [2, 4]], [1, 2, 4]]");
		var p2 = "var a = [1, 2, 3]; var r = []; for (var k : var x in a) { if (k < 3) insert(a, 0, 0); push(r, [k, x]) } return [r, a]";
		code_v4(p2).equals("[[[0, 1], [1, 1], [2, 1], [3, 1], [4, 2], [5, 3]], [0, 0, 0, 1, 2, 3]]");
		code_v4(p2).ops(83);
		code_v4("var a = [1, 2, 3]; var r = []; for (var x in a) { a = [9]; push(r, x) } return [r, a]").equals("[[1, 2, 3], [9]]");
		code_v4("var a = [1, 2, 3]; var r = []; for (var x in a) { pop(a); push(r, x) } return [r, a]").equals("[[1, 2], [1]]");
		code_v4("var a = [3, 1, 2]; var r = []; for (var x in a) { sort(a); push(r, x) } return [r, a]").equals("[[3, 2, 3], [1, 2, 3]]");
		code_v4("var a = [1, 2, 3]; var n = 0; for (var x in a) { for (var y in a) { if (count(a) < 5) push(a, y); n++ } } return [n, a]").equals("[25, [1, 2, 3, 1, 2]]");
		// Clés au-delà du cache des Long
		var p3 = "var big = []; for (var i = 0; i < 200; i++) push(big, i); var t = 0; for (var k : var x in big) { t += k } return t";
		code_v4(p3).equals("19900");
		code_v4(p3).ops(1406);
		code_v4("var r = []; for (integer k : string x in ['a', 'b']) { push(r, k); push(r, x) } return r").equals("[0, \"a\", 1, \"b\"]");
		code_v4("var r = []; for (string k : var x in ['a', 'b']) { push(r, k) } return r").error(Error.IMPOSSIBLE_CAST);
		// Variable d'itération capturée par une fonction : une seule boîte pour toute la boucle
		code_v4("var fs = []; for (var k : var x in [5, 6]) { push(fs, function() { return [k, x] }) } return [fs[0](), fs[1]()]").equals("[[1, 6], [1, 6]]");
		code_v4("var fs = []; for (var x in [5, 6]) { push(fs, function() { return x }) } return [fs[0](), fs[1]()]").equals("[6, 6]");
		// Conteneur `any` : tableau, map, set ou intervalle selon l'appel
		var p4 = "function f(a) { var r = []; for (var k : var x in a) { push(r, [k, x]) } return r } return [f([5, 6]), f([1: 'a', 'b': 2]), f(<7, 8>), f([2..4]), f([1.0..2.0])]";
		code_v4(p4).equals("[[[0, 5], [1, 6]], [[1, \"a\"], [\"b\", 2]], [[0, 7], [1, 8]], [[0, 2], [1, 3], [2, 4]], [[0, 1.0], [1, 2.0]]]");
		code_v4(p4).ops(123);
		var p5 = "function f(a) { var t = 0; for (var x in a) { t += x } return t } return [f([5, 6]), f([1: 3, 'b': 2]), f(<7, 8>), f([2..4])]";
		code_v4(p5).equals("[11, 5, 15, 9]");
		code_v4(p5).ops(52);
	}

	@Test
	public void testNormal_containers() throws Exception {
		section("Normal containers");
		code("for (var v in [1, 2, 3, 4]) {}").equals("null");
		// code("for (var v in [1, 2, 3, 4]) do end").equals("(void)");
		code("var s = 0 for (var v in [1, 2, 3, 4]) { s += v } return s;").equals("10");
		// code("var s = 0 for v in [1l, 2l, 3l, 4l] { s += v } return s;").equals("10");
		// code("var s = 0.0 for v in [1.2, 2, 3.76, 4.01] { s += v } s").almost(10.97);
		// code("var s = 0 for v in [1.2, 2, 3.76, 4.01] { s += v } s").almost(10.97);
		code("var s = '' for (var v in ['salut ', 'ça ', 'va ?']) { s += v } return s;").equals("\"salut ça va ?\"");
		code("var a = 0 var x = [0, 1, 2, 3, 4, 5, 6, 7, 8, 9] for (var i in x) { if (i < 5) { continue } a++ } return a;").equals("5");
		code("var s = 0 for (var k : var v in [1, 2, 3, 4]) { s += k * v } return s;").equals("20");
		// code("var s = '' for (var k : var v in ['a': 1, 'b': 2, 'c': 3, 'd': 4]) { s += v * k } return s;").equals("abbcccdddd");
		code_v1("return (function (a) { var s = 0.0; for (var x in a) { s += x } return s; })([1, 2, 3, 4.25]);").equals("10,25");
		code_v2_("return (function (a) { var s = 0.0; for (var x in a) { s += x } return s; })([1, 2, 3, 4.25]);").equals("10.25");
		// DISABLED_code("var y = '' for k, x in { var x = [] x.push(4) x } { y += k + ':' + x + ' ' } y").equals("'0:4 '");
		// DISABLED_code("var y = '' for k, x in { var x = [1: 2] x.insert(3, 4) x } { y += k + ':' + x + ' ' } y").equals("'1:2 3:4 '");
		// DISABLED_code("var y = '' for k, x in { var x = [1: 2.5] x.insert(3, 4) x } { y += k + ':' + x + ' ' } y").equals("'1:2.5 3:4 '");
		// DISABLED_code("var y = '' for k, x in { var x = [1: '2'] x.insert(3, 4) x } { y += k + ':' + x + ' ' } y").equals("'1:2 3:4 '");
		// code("var y = 'test' for (var x in 1) { y = x } y").equals("1");
		// code("var y = 'test' for (var x in 'salut') { y = x } y").equals("'t'");
		code("var x = 'test' for (var x in [1]) {} return x;").errorWith(Error.VARIABLE_NAME_UNAVAILABLE, "x");
		code("var k = 0 for (var k : var v in [1]) {} return k;").errorWith(Error.VARIABLE_NAME_UNAVAILABLE, "k");
		// code("var y = '' for k, x in { var x = <> x.insert(4) x } { y += k + ':' + x } y").equals("'0:4'");
		// DISABLED_code("var fs = [] fs.push(s -> {var sum = 0 for v in s {sum += v} sum}) fs[0](<1, 2>)").equals("3"); // TODO issue #243
		// DISABLED_code("var fs = [] fs.push(s -> {[for v in s {v}]}) fs[0](<2,1>)").equals("[1, 2]"); // TODO issue #243
		// code("var s = 0l for i in [0..1000] { s += i ** 2 } s").equals("333833500");
		// code("var S = 'salut' var N = [] for var s in S.split('') { N += String.code(s) } N").equals("[115, 97, 108, 117, 116]");
		code("var tab = [0,1,2,3]; for(var i in tab){ return i; }").equals("0");
		code("var tab = [0,1,2,3]; for(var i in tab){ return i; } return 5;").equals("0");
		code("var tab = [1:0,2:1,3:2,4:3]; for(var i : var j in tab){ return i; } ").equals("1");
		code("var tab = [1:0,2:1,3:2,4:3]; for(var i : var j in tab){ return i; } return 0;").equals("1");
	}

	@Test
	public void testForeach_Minus_no_braces() throws Exception {
		section("Foreach - no braces");
		code("var s = 0 for (var v in [1, 2, 3, 4]) s += v return s;").equals("10");
	}

	@Test
	public void testFor_implicit_it() throws Exception {
		section("For implicit it (#358)");
		// Forme courte `for <collection> { ... }` avec variable de boucle implicite `it`, en v5
		code_v5("var s = 0 for [1, 2, 3] { s += it } return s").equals("6");
		code_v5("var a = [1, 2, 3, 4] var s = 0 for a { s += it } return s").equals("10");
		// Itération sur les valeurs d'une map
		code_v5("var s = 0 for [10 : 1, 20 : 2, 30 : 3] { s += it } return s").equals("6");
		// continue / collection vide
		code_v5("var s = 0 for [1, 2, 3, 4] { if (it == 2) { continue } s += it } return s").equals("8");
		code_v5("var s = 0 for [] { s += it } return s").equals("0");
		// Sans accolades : une seule instruction
		code_v5("var s = 0 for [1, 2, 3] s += it return s").equals("6");
		// `it` reste un identifiant normal en dehors de la boucle
		code_v5("var it = 5 return it").equals("5");
		// En v1-4 la forme courte n'existe pas : `for <expr>` exige une parenthèse ouvrante
		code_v4("for [1, 2, 3] { }").error(Error.OPENING_PARENTHESIS_EXPECTED);
		// Limitation v1 : deux boucles implicites imbriquées entrent en collision sur `it`
		code_v5("for [1, 2] { for [3, 4] { } }").error(Error.VARIABLE_NAME_UNAVAILABLE);
	}

	@Test
	public void testForeach_Minus_double() throws Exception {
		section("Foreach - double");
		code_v1_4("var r = [] for (var x in [1, 2, 3]) { for (var y in [4, 5, 6]) { push(r, x * y) }} return r;").equals("[4, 5, 6, 8, 10, 12, 12, 15, 18]");
		// code("var r = [] for x in ['a', 'b', 'c'] { for y in [4, 5, 6] { r += x * y }} r").equals("['aaaa', 'aaaaa', 'aaaaaa', 'bbbb', 'bbbbb', 'bbbbbb', 'cccc', 'ccccc', 'cccccc']");
		code("for (var x in [1, 2, 3]) { for (var x in [4, 5, 6]) { } }").error(Error.VARIABLE_NAME_UNAVAILABLE);
		code("for (var x : var y1 in [1, 2, 3]) { for (var x : var y2 in [4, 5, 6]) { } }").error(Error.VARIABLE_NAME_UNAVAILABLE);
		code("for (var x1 : var y in [1, 2, 3]) { for (var x2 : var y in [4, 5, 6]) { } }").error(Error.VARIABLE_NAME_UNAVAILABLE);
	}

	@Test
	public void testForeach_Minus_mix() throws Exception {
		section("Foreach - mix");
		// code("var n = 3 while (n--) { var r = [] for x in [1, 2, 3] { r += x } print(r) }").output("[1, 2, 3]\n[1, 2, 3]\n[1, 2, 3]\n");
	}

	@Test
	public void testForeach_Minus_references() throws Exception {
		section("Foreach - references");
		code_v1("var s = 0 for (var @v in [1, 2, 3, 4]) { s += v } return s;").equals("10");
		code_v1("var s = 0 for (var @k : var @v in [1, 2, 3, 4]) { s += k * v } return s;").equals("20");
	}

	@Test
	public void testForeach_Minus_captures() throws Exception {
		section("Foreach - captures");
		code("for (var e in [1, 2, 3]) { (function() { return e })() } return null;").equals("null");
		code("for (var i : var e in [1, 2, 3]) { (function() { return e })() } return null;").equals("null");
		code_v1("var a = [1, 2, 3] for (var @e in a) { (function() { e = 5 })() } return a;").equals("[1, 2, 3]");
		code_v1("var a = [1, 2, 3] for (var i : var @e in a) { (function() { e = 5 })() } return a;").equals("[1, 2, 3]");
		code("var a = [1, 2, 3] for (var i : var v in a) { (function() { i += 1 })() } return a;").equals("[1, 2, 3]");
		code_v1_4("var x for (x in [1, 2]) { return arrayMap([3, 4], function(y) { return x }) }").equals("[1, 1]");
		code_v1_4("var x var y for (x : y in [1, 2]) { return arrayMap([3, 4], function(z) { return x + y }) }").equals("[1, 1]");
		// v1 : une clé capturée, parcourue par référence, compte son opération à chaque tour
		code_v1("var r = [] var k = 0 for (@k : var v in [5, 6]) { push(r, function() { return k }) } return count(r)").equals("2");
		code_v1("var r = [] var k = 0 var v = 0 for (@k : @v in [5, 6]) { push(r, function() { return k + v }) } return count(r)").equals("2");
	}

	@Test
	public void testForeach_Minus_return() throws Exception {
		section("Foreach - return");
		code("for (var x in [1]) { return 12 }").equals("12");
		// code("for (var x in 'salut') { return 13 }").equals("13");
		// code("for (var x in 123) { return 14 }").equals("14");
	}

	@Test
	public void testForeach_Minus_argument() throws Exception {
		section("Foreach - argument");
		code_v1_4("function main(r) { for (var x in [1, 2, 3]) { for (var y in [4, 5, 6]) { push(r, x * y) }} return r } return main([]);").equals("[4, 5, 6, 8, 10, 12, 12, 15, 18]");
		// #11229404 : un paramètre par référence (@) est une Box ; le réutiliser comme
		// itérateur de foreach non-déclaratif générait `u_x = (Object) ...` sur une Box.
		code("function f(@cell, mp) { for (cell in [7, 8]) {} return cell; } return f(0, 1);").equals("8");
		// Pareil pour la boucle clé : valeur
		code("function f(@k, @v) { for (k : v in [7, 8]) {} return [k, v]; } return f(0, 0);").equals("[1, 8]");
	}

	/**
	 * Un itérateur typé est déclaré boxé (`Long u_x`) : `==` entre deux itérateurs comparait deux
	 * Long par référence (faux au-delà de 127), et un ternaire imbriqué sur l'itérateur ne
	 * compilait pas (« reference to ops is ambiguous »).
	 */
	@Test
	public void testForeach_Minus_typed_iterator_is_boxed() throws Exception {
		section("Foreach - typed iterator is boxed");
		code_v4_("for (integer a in [1000]) { for (integer b in [999 + 1]) { return a == b } } return null").equals("true");
		code_v4_("for (integer a in [1000]) { for (integer b in [1001]) { return a == b } } return null").equals("false");
		code_v4_("for (integer k : var x in [1000: 5]) { for (integer k2 : var y in [1000: 6]) { return k == k2 } } return null").equals("true");
		code_strict_v4_("Array<integer> t = [1000]; Array<integer> u = [1000]; for (var a in t) { for (var b in u) { return a == b } } return null").equals("true");
		code_v4_("for (integer x in [1000]) { boolean c = true; integer r = c ? (c ? x : x) : 0; return r } return null").equals("1000");
		code_v4_("for (var k : real x in [5: 2.5]) { boolean c = true; real r = c ? (c ? x : x) : 0.0; return r } return null").equals("2.5");
		code_v4_("for (boolean x in [true]) { boolean c = true; boolean r = c ? (c ? x : x) : false; return r } return null").equals("true");
	}

	@Test
	public void testForeach_Minus_variable_used_in_container() throws Exception {
		section("Foreach - variable used in container");
		code("for (var x in x) {}").error(Error.UNKNOWN_VARIABLE_OR_FUNCTION);
		code("for (var x in [x]) {}").error(Error.UNKNOWN_VARIABLE_OR_FUNCTION);
		code_v1_4("for (var x in arrayMap(x, => 12)) {}").error(Error.UNKNOWN_VARIABLE_OR_FUNCTION);
		code("for (var x : var y in x) {}").error(Error.UNKNOWN_VARIABLE_OR_FUNCTION);
		code("for (var x : var y in [x]) {}").error(Error.UNKNOWN_VARIABLE_OR_FUNCTION);
		code_v1_4("for (var x : var y in arrayMap(x, => 12)) {}").error(Error.UNKNOWN_VARIABLE_OR_FUNCTION);
		code("for (var x : var y in y) {}").error(Error.UNKNOWN_VARIABLE_OR_FUNCTION);
		code("for (var x : var y in [y]) {}").error(Error.UNKNOWN_VARIABLE_OR_FUNCTION);
		code_v1_4("for (var x : var y in arrayMap(y, => 12)) {}").error(Error.UNKNOWN_VARIABLE_OR_FUNCTION);

		// header("Foreach - unknown container");
		// code("for x in ['hello', 12345][0] { print(x) }").equals("h\ne\nl\nl\no\n");

		// header("Foreach - not iterable");
		// code("for x in null {}").error(ls::Error::Type::VALUE_NOT_ITERABLE, {"null", env.null->to_string()});
		// code("for x in true {}").error(ls::Error::Type::VALUE_NOT_ITERABLE, {"true", env.boolean->to_string()});
		// code("for x in Number {}").error(ls::Error::Type::VALUE_NOT_ITERABLE, {"Number", env.const_class()->to_string()});

		// header("Array For");
		// code("[for var i = 0; i < 5; ++i { i }]").equals("[0, 1, 2, 3, 4]");
		// code("[for var i = 1; i <= 10; ++i { [for var j = 1; j <= 3; ++j { if i == 3 break 2 i * j}] }]").equals("[[1, 2, 3], [2, 4, 6]]");
		// code("[for x in [1, 2, 3] { x }]").equals("[1, 2, 3]");
		// code("let a = ['a': 'b', 'c': 'd'] [for k, x in a { k + x }]").equals("['ab', 'cd']");
		// code("[for x in [1, 2, 3] {[ for y in [1, 2, 3] { if y == 2 continue x * y }] }]").equals("[[1, 3], [2, 6], [3, 9]]");
		// code("let sorted = [for x in <5, 2, 4, 1, 3> { x }] sorted").equals("[1, 2, 3, 4, 5]");
		// code("[for i in [1..10] { i }]").equals("[1, 2, 3, 4, 5, 6, 7, 8, 9, 10]");
		// DISABLED_code("function attrs(o) { [for k : v in o {v}] } attrs(['a'])").equals("['a']");
		// DISABLED_code("function attrs(o) { [for k : v in o {v}] } attrs([1])").equals("[1]");
		// DISABLED_code("function attrs(o) { [for k : v in o {v}] } attrs([])").equals("[]");
		// DISABLED_code("function f() { [for x in [1, 2, 3] { x }] } f()").equals("[1, 2, 3]");
		// DISABLED_code("function f() { for x in [1, 2, 3] { print(x) } } f()").output("1\n2\n3\n");

		header("Breaks and Continues");
		code("break").error(Error.BREAK_OUT_OF_LOOP);
		code("continue").error(Error.CONTINUE_OUT_OF_LOOP);
		// code("while (true) { break 2 }").error(ls::Error::Type::BREAK_MUST_BE_IN_LOOP, {});
		// code("while (true) { continue 2 }").error(ls::Error::Type::CONTINUE_MUST_BE_IN_LOOP, {});
		// code("var r = 0 for (var x in [1, 2]) { for (var y in [3, 4]) { r = 10 * x + y if (x + y) >= 5 break 2 }} r").equals("14");
		// code("var r = 0 for (var x in [1, 2]) { for (var y in [3, 4]) { r = 10 * x + y continue 2 } r = 0 } r").equals("23");
		// code("for (var x in ['a']) { var a = 'a' { var b = 'b' break } var d = 'd' } return 0;").equals("0");
		code("for (var x in ['a']) { var a = 'a' for (var y in ['a']) { var b = 'b' break } var d = 'd' } return 0;").equals("0");
		// code("for (var x in ['a']) { var a = 'a' for y in ['a'] { var b = 'b' break 2 let c = 'c' } let d = 'd' } 0").equals("0");
		// code("for (var x = 0; x < 2; ++x) { var a = 'a' { var b = 'b' break } let d = 'd' } 0").equals("0");
		code("for (var x = 0; x < 2; ++x) { var a = 'a' for (var y = 0; y < 2; ++y) { var b = 'b' break } var d = 'd' } return 0;").equals("0");
		// code("for (var x = 0; x < 2; ++x) { var a = 'a' for (var y = 0; y < 2; ++y) { var b = 'b' break 2 var c = 'c' } var d = 'd' } return 0;").equals("0");
		// code("while (true) { break 0 }").error(ls::Error::Type::BREAK_LEVEL_ZERO, {});
		// code("while (true) { continue 0 }").error(ls::Error::Type::CONTINUE_LEVEL_ZERO, {});
		code_v1_4("arrayMap([1, 2, 3], function(arr) { if (1) continue })").error(Error.CONTINUE_OUT_OF_LOOP);
		code_v1_4("for (var i in [1, 2, 3]) { arrayMap([1, 2, 3], function(arr) { if (1) continue }) }").error(Error.CONTINUE_OUT_OF_LOOP);
	}

}
