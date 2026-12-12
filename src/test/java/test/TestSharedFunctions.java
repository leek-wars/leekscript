package test;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * Les valeurs fonction sans capture (enveloppes des méthodes, valeurs des fonctions nommées et des
 * fonctions système) partagent quelques classes `Fn<k>` par classe racine (cf SharedFunctions).
 */
@ExtendWith(SummaryExtension.class)
public class TestSharedFunctions extends TestCommon {

	/** Une classe de `n` méthodes `m<i>(x)` et `n` méthodes statiques `s<i>(x)` : plusieurs groupes. */
	private static String manyMethods(int n) {
		var sb = new StringBuilder("class C {\n");
		for (int i = 0; i < n; i++) sb.append("m").append(i).append("(x) { return x + ").append(i).append(" }\n");
		for (int i = 0; i < n; i++) sb.append("static s").append(i).append("(x) { return x * ").append(i).append(" }\n");
		return sb.append("}\n").toString();
	}

	/** `n` fonctions `f<i>(x, y = <i>)` prises comme valeur. */
	private static String manyFunctions(int n) {
		var sb = new StringBuilder();
		for (int i = 0; i < n; i++) sb.append("function f").append(i).append("(x, y = ").append(i).append(") { return x - y }\n");
		sb.append("var fs = [");
		for (int i = 0; i < n; i++) sb.append(i > 0 ? ", " : "").append("f").append(i);
		return sb.append("]\n").toString();
	}

	@Test
	public void testManyGroups() throws Exception {
		section("Valeurs fonction partagées : plusieurs groupes");
		var methods = manyMethods(300);
		// Méthodes appelées sur un receveur non typé (par leur FunctionLeekValue), du premier au dernier groupe
		code_v2_(methods + "var o = new C() return [o.m0(1), o.m150(1), o.m299(1)]").equals("[1, 151, 300]");
		code_v2_(methods + "var g = C.s299 var h = C.s0 return [g(2), h(2), C.s150(2)]").equals("[598, 0, 300]");
		code_v2_(methods + "return [string(C.s7), C.s7 == C.s7, C.s7 == C.s8]").equals("[\"#Function C.s7\", true, false]");
		var functions = manyFunctions(300);
		code(functions + "return [fs[0](10), fs[150](1000), fs[299](300, 1)]").equals("[10, 850, 299]");
		code(functions + "return [string(fs[299]), fs[3] == f3, fs[3] == fs[4]]").equals("[\"#Function f299\", true, false]");
	}

	@Test
	public void testDefaults() throws Exception {
		section("Valeurs fonction partagées : valeurs par défaut");
		// Un défaut qui n'est pas un littéral garde sa classe anonyme
		code("function g(a = [1, 2]) { return a[1] } var h = g return [h(), h([5, 6])]").equals("[2, 6]");
		code("function k(a = -1) { return a } var h = k return [h(), h(3)]").equals("[-1, 3]");
		code("function k(a = 'x', b = true, c = null, d = 2) { return [a, b, c, d] } var h = k return h()").equals("[\"x\", true, null, 2]");
	}

	@Test
	public void testSystemFunctionValues() throws Exception {
		section("Valeurs fonction partagées : fonctions système");
		code("var m = max return m(1, 2) == 2").equals("true");
		code("var m = max return string(m)").equals("\"#Function max\"");
		code("var m = max return m == max").equals("true");
	}
}
