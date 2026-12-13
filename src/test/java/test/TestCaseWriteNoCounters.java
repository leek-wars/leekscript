package test;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashSet;

import org.junit.jupiter.api.Test;

import leekscript.compiler.LeekScript;
import leekscript.compiler.Options;

/**
 * Sans comptage d'opérations (banc, CLI), rien n'enveloppe une écriture de case en instruction : le Java
 * généré (cast du résultat, expression switch d'une clé de Map) doit tout de même en rester une.
 */
public class TestCaseWriteNoCounters {

	@Test
	public void caseWritesAsStatements() throws Exception {
		for (int version = 1; version <= 5; version++) {
			check(version, false, "var a = [1] a[0] = 2 a[0] += 1 a[0]++ return a", "[4]");
		}
		for (int version = 4; version <= 5; version++) {
			check(version, true, "Map<integer, integer> m = [:] m[1] = 2 m[1] += 3 m[1] *= 2 return m", "[1 : 10]");
			check(version, true, "Array<string> a = [\"x\"] a[0] = \"y\" a[0] += \"z\" return a", "[\"yz\"]");
			check(version, true, "global A = [1, 2] function f(i) { var t = A[i] A[i] = A[1] A[1] = t } f(0) return A", "[2, 1]");
		}
		check(5, true, "global A = [1] function f(integer i) { A[i] = 3 A[i] += 1 A[i]++ } f(0) return A", "[5]");
		check(5, true, "Array<integer> a = [1] a[0] = 3 a[0] += 2 a[0]++ return a", "[6]");
	}

	private static void check(int version, boolean strict, String snippet, String expected) throws Exception {
		var options = new Options(version, strict, false, false, null, true);
		var ai = LeekScript.compileSnippet(snippet, "AI", options);
		ai.init();
		ai.staticInit();
		assertEquals(expected, ai.export(ai.runIA(), new HashSet<>()), "v" + version + (strict ? " strict : " : " : ") + snippet);
	}
}
