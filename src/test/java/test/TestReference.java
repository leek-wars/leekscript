
package test;


import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;


@ExtendWith(SummaryExtension.class)
public class TestReference extends TestCommon {


	@Test
	public void run() throws Exception {

		section("Références");
		code_v1_4("var a = [] var b = @a push(b, 1) return a").equals("[1]");
		code("var a = [1] var b = @a[0] b++ return a").equals("[1]");
		code_v1("var f = function(@a) { a++ } var b = 10 f(b) return b").equals("11");
		code_v2_("var f = function(@a) { a++ } var b = 10 f(b) return b").equals("10");
		code("var t = [3, 4, 5]; var a = @t[1] a++ return t;").equals("[3, 4, 5]");
		code("var t = [3, 4, 5]; var a = null a = @t[1] a++ return t;").equals("[3, 4, 5]");
		code("var t = 0; var f = function(a) { t = a }; f([]);").equals("null");
		code("var t = 0; var f = function(a) { t = a }; var b = []; f(b);").equals("null");
		code_v1_4("var t = 0; var f = function(a) { t = a }; var b = []; f(b); push(t, 5);").equals("null");
		code_strict_v1_4("any t = 0; var f = function(a) { t = a }; var b = []; f(b); push(t, 5);").equals("null");
		code_v1("var t = 0; var f = function(a) { t = a }; var b = []; f(b); push(t, 5); return [t, b];").equals("[[5], []]");
		code_v2_4("var t = 0; var f = function(a) { t = a }; var b = []; f(b); push(t, 5); return [t, b];").equals("[[5], <...>]");
		code_strict_v2_4("any t = 0; var f = function(a) { t = a }; var b = []; f(b); push(t, 5); return [t, b];").equals("[[5], <...>]");
		code_v1("var t = 0; var f = function(a) { t = @a }; var b = []; f(b); push(t, 5); return b;").equals("[]");
		code_v2_4("var t = 0; var f = function(a) { t = @a }; var b = []; f(b); push(t, 5); return b;").equals("[5]");
		code_strict_v2_4("any t = 0; var f = function(a) { t = @a }; var b = []; f(b); push(t, 5); return b;").equals("[5]");
		code_v1_4("var t = 0; var f = function(@a) { t = @a }; var b = []; f(b); push(t, 5); return b;").equals("[5]");
		// Variable capturée affectée par référence (valeur par compileL)
		code_v1("global t = 1 function g() { return @t } var y = 0 var h = function() { return y } y = @g() t = 5 return h()").equals("1");
		code_v1("var g = function() { return 2 } var f = function() { var y = 0 var h = function() { return y } y = @g() return h() } return f()").equals("2");
		code_v1("var t = [5] var y = 0 var h = function() { return y } y = @t[0] t[0] = 7 return h()").equals("7");
		code("var t = 0; var f = function(a) { t; }; f(t); return 'ok';").equals("\"ok\"");
		code_v1("function ref() { var a = 2; return @a; } return 1 / ref();").equals("0,5");
		code_v2_("function ref() { var a = 2; return @a; } return 1 / ref();").equals("0.5");
		code("var a = @[1, 2, 3]; var b = @a; return (@(b));").equals("[1, 2, 3]");
		code_v1_4("var count = count([1, 2, 3]) return count").equals("3");
		code("var a = 12; var b = @a; a++; return [a, b]").equals("[13, 12]");
		code("var a = 12; var b = @a; var c = @b; a++; return [a, b, c]").equals("[13, 12, 12]");
		code("var a = [12]; var b = @a[0]; a[0]++; return [a, b]").equals("[[13], 12]");
		code("var a = @[1, 2, 3]; var b = @a; (@(b));").equals("[1, 2, 3]");
		code("var a = @[1, 2, 3]; var b = @a; return (@(b));").equals("[1, 2, 3]");
		code("var x = 7 var y = @x var f = function() { y = x } f() return y").equals("7");
		code("global x = 7 var y = @x var f = function() { y = x } f() return y").equals("7");

		section("v1 : la Box d'une variable rendue ou passée en argument");
		// L'appelé lit la Box après l'évaluation de tous les arguments
		code_v1("function h(a, b) { return a } function t() { var x = 1; return h(x, x = 5) } return t()").equals("5");
		code_v1("function h(a, b) { return a } function t() { var x = 1; return h(x, x++) } return t()").equals("2");
		code_v1("function h(a, b) { return a } function t() { var i = 1; return [h(i, ++i), i] } return t()").equals("[2, 2]");
		code_v1("function h(a, b) { return a } function t() { var y = 2; var g = function() { y = 9; return 0 }; return [h(y, g()), y] } return t()").equals("[9, 9]");
		// `r = @f()` sur une variable capturée reprend la Box rendue, sans écrire dans celle de `a`
		code_v1("function f() { var x = 5; return x } function t() { var a = 1; var r = @a; var g = function() { return r }; r = @f(); return [a, g()] } return t()").equals("[1, 5]");
		// Une Box rendue passe telle quelle à un paramètre @ : pas d'opération de plus
		code_v1("function f() { var x = 3; return x } function h(@p) { p = 7; return p } var s = 0 for (var i = 0; i < 100; i++) { s += h(f()) } return [s, getOperations()]").equals("[700, 808]");
		code_v1("function f() { var x = [1]; return x } function g(@p) { push(p, 2); return p } var k = @f() push(k, 3) var q = g(f()) var c = 0 var fn = function() { return c } c = @f() return [k, q, fn(), f()]").equals("[[1, 3], [1, 2], [1], [1]]");
		code_v1("function fib(n) { if (n < 2) return n return fib(n - 1) + fib(n - 2) } return [fib(15), getOperations()]").equals("[610, 10855]");
	}
}
