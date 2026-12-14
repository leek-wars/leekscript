package test;


import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;

import leekscript.common.Error;

@ExtendWith(SummaryExtension.class)
public class TestOverloading extends TestCommon {

	@Test
	public void testOverloading() throws Exception {
		section("Function overloading");
		// Surcharge par arité
		code_v5("function f() { return 0 } function f(x) { return x } return f() + f(5)").equals("5");
		code_v5("function g(a) { return a } function g(a, b) { return a + b } return g(3) * 10 + g(1, 2)").equals("33");
		// Surcharge par type : le bon CORPS est exécuté
		code_v5("function area(integer x) { return x * 2 } function area(string x) { return x + \"!\" } return area(5)").equals("10");
		code_v5("function area(integer x) { return x * 2 } function area(string x) { return x + \"!\" } return area(\"hi\")").equals("\"hi!\"");
		// Dispatch : la surcharge la plus précise gagne sur la version any
		code_v5("function d(x) { return \"any\" } function d(integer x) { return \"int\" } return d(5)").equals("\"int\"");
		code_v5("function d(x) { return \"any\" } function d(integer x) { return \"int\" } return d(\"s\")").equals("\"any\"");
		// Trois surcharges
		code_v5("function t(integer x) { return 1 } function t(string x) { return 2 } function t(real x) { return 3 } return t(1) * 100 + t(\"a\") * 10 + t(1.5)").equals("123");
		// Ambiguïté : deux surcharges à distance égale
		code_v5("function k(integer a, real b) { return 1 } function k(real a, integer b) { return 2 } return k(1, 2)").error(Error.AMBIGUOUS_OVERLOAD);
		// v1-4 : un nom de fonction dupliqué reste interdit (byte-identique)
		code_v2_4("function f() { return 1 } function f() { return 2 } return f()").error(Error.FUNCTION_NAME_UNAVAILABLE);
		code_v2_4("function f(x) { return 1 } function f(x, y) { return 2 } return f(1)").error(Error.FUNCTION_NAME_UNAVAILABLE);
		// En v5, un conflit avec une globale reste interdit
		code_v5("global f = 5 function f() { return 1 } return f").error(Error.FUNCTION_NAME_UNAVAILABLE);
		// Argument union de nombres : la surcharge se choisit à l'exécution, selon la valeur
		var fBig = "function f(integer x) { return \"int\" } function f(big_integer x) { return \"big\" } ";
		code_v5(fBig + "function k(c) { return f(c \\ 2) } return [k(10), k(1L << 70)]").equals("[\"int\", \"big\"]");
		code_v5(fBig + "function k(c) { return f(c >> 1) } return k(-(1L << 80))").equals("\"big\"");
		code_v5("function g(integer x) { return x * 2 } function g(real x) { return x / 2 } function k(c) { return g(c > 0 ? 3 : 1.5) } return [k(1), k(-1)]").equals("[6, 0.75]");
		code_v5("function h(integer a, integer b) { return a + b } function h(big_integer a, big_integer b) { return a * b } function k(c) { return h(c >> 1, 4) == 1L << 71 } return [k(10), k(1L << 70)]").equals("[false, true]");
		code_v5("function h(integer a, integer b) { return a + b } function h(big_integer a, big_integer b) { return a * b } function k(c) { return h(c >> 1, 4) } return k(10)").equals("9");
		// Retour integer des deux côtés : reste un index
		code_v5("global t = [10, 20, 30] function i(integer x) { return 1 } function i(big_integer x) { return 2 } function k(c) { return t[i(c \\ 2)] } return [k(4), k(1L << 70)]").equals("[20, 30]");
		// Surcharges sans retour
		code_v5("global n = [] function v(integer x) { n.push('i') } function v(big_integer x) { n.push('b') } function k(c) { v(c \\ 1) } k(3) k(1L << 70) return n").equals("[\"i\", \"b\"]");
		// Deux aiguillages de la même fonction, union en 1re puis en 2e position : deux méthodes distinctes
		code_v5("function h(integer a, integer b) { return 'i' } function h(big_integer a, big_integer b) { return 'b' } function k(c) { return [h(c >> 1, 4), h(4, c >> 1)] } return [k(10), k(1L << 70)]").equals("[[\"i\", \"i\"], [\"b\", \"b\"]]");
		// Argument hors union non numérique, passé tel quel
		code_v5("function p(string s, integer x) { return s + 'i' } function p(string s, big_integer x) { return s + 'b' } function k(c) { return p('a', c \\ 2) } return [k(4), k(1L << 70)]").equals("[\"ai\", \"ab\"]");
		// Argument typé : choix à la compilation, inchangé
		code_v5(fBig + "return [f(3), f(1L << 70)]").equals("[\"int\", \"big\"]");
		// Fonction simple non surchargée : inchangée
		code_v5("function single(x) { return x + 1 } return single(41)").equals("42");
	}
}
