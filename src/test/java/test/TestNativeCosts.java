package test;

import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;

import leekscript.common.Error;
import leekscript.compiler.LeekScript;
import leekscript.compiler.Options;
import leekscript.runner.Session;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Coût des natives proportionnel à la taille de leurs entrées : une native qui parcourt N éléments
 * ou compare N caractères paie au moins k·N opérations, et rien de plus qu'avant pour les petites
 * entrées (chaînes de moins de 64 caractères, big_integer de moins de 512 bits).
 */
@ExtendWith(SummaryExtension.class)
public class TestNativeCosts extends TestCommon {

	// Deux chaînes égales, objets distincts, de 8 × 2^p + 1 caractères
	private static String strings(int p) {
		return "var s = 'abcdefgh' for (var i = 0; i < " + p + "; i++) { s += s } var a = s + 'x' var b = s + 'x' ";
	}

	// Deux big_integer égaux, objets distincts, de `bits` bits
	private static String bigs(int bits) {
		return "var a = (1L << " + bits + ") + 1 var b = (1L << " + bits + ") + 1 ";
	}

	/** Opérations de `expr` (après `setup`) : au moins `min` pour une grande entrée, au plus `max` pour une petite. */
	private void cost(String setup, String expr, String bigSetup, long min, String smallSetup, long max, int minVersion, int maxVersion) {
		var body = "var before = getOperations() var r = " + expr + " return getOperations() - before";
		code(bigSetup + setup + body + " >= " + min).minVersion(minVersion).maxVersion(maxVersion).equals("true");
		code(smallSetup + setup + body + " <= " + max).minVersion(minVersion).maxVersion(maxVersion).equals("true");
	}

	// Chaînes de 65 537 caractères : une comparaison complète vaut 1024 opérations ; chaînes de 9 caractères : rien
	private void stringCost(String setup, String expr, int minVersion, int maxVersion) {
		cost(setup, expr, strings(13), 1000, strings(0), 30, minVersion, maxVersion);
	}

	// big_integer de 2^16 bits : une comparaison vaut 128 opérations ; de 100 bits : rien
	private void bigCost(String setup, String expr, int minVersion, int maxVersion) {
		cost(setup, expr, bigs(65536), 120, bigs(100), 30, minVersion, maxVersion);
	}

	@Test
	public void testLongStringsCompared() throws Exception {
		section("Longues chaînes comparées par les natives");
		stringCost("var t = [1, 2, a] ", "search(t, b, 0)", 4, 4);
		stringCost("var t = [1, 2, a] ", "arrayRemoveAll(t, b)", 4, 4);
		stringCost("var m = [1: a] ", "mapRemoveAll(m, b)", 4, 4);
		stringCost("var m = [1: a] ", "mapContains(m, b)", 4, 4);
		stringCost("var t = [1, 2, a] ", "t.search(b, 0)", 5, LeekScript.MAX_VERSION);
		stringCost("var t = [1, 2, a] ", "t.removeAll(b)", 5, LeekScript.MAX_VERSION);
	}

	@Test
	public void testLongStringKeys() throws Exception {
		section("Clés de map et d'ensemble : longues chaînes");
		stringCost("var m = [a: 1] ", "m[b]", 4, LeekScript.MAX_VERSION);
		stringCost("var m = [a: 1] ", "m[b] = 2", 4, LeekScript.MAX_VERSION);
		stringCost("var m = [a: 1] ", "b in m", 4, LeekScript.MAX_VERSION);
		stringCost("var e = <a> ", "b in e", 4, LeekScript.MAX_VERSION);
		stringCost("var e = <a> ", "e.put(b)", 5, LeekScript.MAX_VERSION);
		stringCost("var e = <a> ", "e.remove(b)", 5, LeekScript.MAX_VERSION);
		stringCost("var m = [a: 1] ", "mapContainsKey(m, b)", 4, 4);
		stringCost("var m = [a: 1] ", "mapRemove(m, b)", 4, 4);
		// Tableaux associatifs v1-3 : comparaison avec la clé de même hash
		stringCost("var t = [] t[a] = 1 ", "t[b]", 1, 3);
	}

	@Test
	public void testBigIntegerKeys() throws Exception {
		section("Clés et égalités big_integer");
		bigCost("var m = [a: 1] ", "m[b]", 4, LeekScript.MAX_VERSION);
		bigCost("var m = [a: 1] ", "m[b] = 2", 4, LeekScript.MAX_VERSION);
		bigCost("var e = <a> ", "b in e", 4, LeekScript.MAX_VERSION);
		bigCost("var t = [1, 2, a] ", "search(t, b, 0)", 4, 4);
		bigCost("var t = [1, 2, a] ", "arrayRemoveAll(t, b)", 4, 4);
		// Clés de même hash rangées en arbre trié : la map reste juste
		// (i << 32) + 2^31 - 31·i : même hash pour tout i (BigInteger.hashCode = 31·mot haut + mot bas)
		code_v4_("var m = [:] for (var i = 0; i < 64; i++) { m[((i * 1L) << 32) + 2147483648L - 31L * i] = i } var s = 0 for (var i = 0; i < 64; i++) { s += m[((i * 1L) << 32) + 2147483648L - 31L * i] } return [mapSize(m), s]").maxVersion(4).equals("[64, 2016]");
	}

	@Test
	public void testBigIntegerString() throws Exception {
		section("string(big_integer)");
		// Jusqu'à 1024 bits : coût inchangé (127 opérations avant)
		code_v4_("var x = (1L << 1000) + 1 var before = getOperations() string(x) return getOperations() - before").equals("127");
		// Au-delà, la première conversion paie la division (~bits^1.5), les suivantes la lecture du cache
		code_v4_("var x = (1L << 1000000) + 1 var before = getOperations() string(x) return getOperations() - before > 200000").equals("true");
		code_v4_("var x = (1L << 1000000) + 1 string(x) var before = getOperations() var s = string(x) return [getOperations() - before < 10000, s]").equals("[true, \"9900656229...2747109377\"]");
		code_v4_("var x = (1L << 4096) + 1 return string(x)").equals("\"1044388881...3154190337\"");
		// 4096 bits : 153 opérations avant, 32 de plus pour la division
		code_v4_("var x = (1L << 4096) + 1 var before = getOperations() var r = string(x) return getOperations() - before").equals("185");
	}

	@Test
	public void testElementCount() throws Exception {
		section("Natives qui parcourent N éléments : au moins N opérations");
		// Q2 : coût ∝ nombre d'éléments, N = 10 000
		String[] natives = {
			"search(t, -1)", "search(t, -1, 0)", "arrayRemoveAll(t, -1)", "join(t, ',')", "string(t)", "arraySort(t)",
			"inArray(t, -1)", "arrayFrequencies(t)", "arrayMap(t, x -> x)", "arrayFilter(t, x -> true)", "sum(t)",
			"mapContains(m, -1)", "mapRemoveAll(m, -1)", "mapSearch(m, -1)", "string(m)", "mapKeys(m)", "mapValues(m)",
			"string(e)", "setIntersection(e, e)", "setUnion(e, e)",
		};
		for (var expr : natives) {
			code_v4_("var t = [] for (var i = 0; i < 10000; i++) { push(t, i) } var m = arrayFrequencies(t) var e = <> for (var i = 0; i < 10000; i++) { e += i } var before = getOperations() var r = " + expr + " return getOperations() - before >= 10000").maxVersion(4).equals("true");
		}
	}

	@Test
	public void testConsoleSharedBudget() throws Exception {
		section("Console : les lignes passées partagent le plafond de la ligne courante");
		var session = new Session(LeekScript.MAX_VERSION, false);
		int lines = 6;
		for (int i = 0; i < lines; i++) {
			// Chaque ligne définit une fonction qui consomme ~400 000 opérations
			run(session, "var f" + i + " = function() { var s = 0 for (var j = 0; j < 100000; j++) { s += j } return s }");
		}
		var calls = new StringBuilder();
		for (int i = 0; i < lines; i++) calls.append("f").append(i).append("() ");
		// 6 × 400 000 > 1 000 000 : le plafond de la ligne courante est atteint
		assertEquals(Error.TOO_MUCH_OPERATIONS, run(session, calls.toString()));
		// Deux appels tiennent dans le plafond : rien ne change
		assertEquals(null, run(session, "f0() f1()"));
	}

	@Test
	public void testConsoleMaxOperations() throws Exception {
		section("Console : getMaxOperations() d'une ligne passée");
		var session = new Session(LeekScript.MAX_VERSION, false);
		run(session, "var g = function() { return getMaxOperations() }");
		assertEquals(null, run(session, "var r = [getMaxOperations(), g()]"));
		assertEquals("[1000000, 1000000]", session.getVariable("r").get().toString());
	}

	/** Joue une ligne de console (plafond 1 M) : l'erreur levée, ou null. */
	private static Error run(Session session, String line) {
		try {
			var ai = LeekScript.compileSnippet(line, "AI", new Options(session));
			ai.maxOperations = 1_000_000;
			ai.maxRAM = 1_000_000;
			ai.init();
			ai.staticInit();
			ai.runIA(session);
			return null;
		} catch (leekscript.runner.LeekRunException e) {
			return e.getError();
		} catch (Exception e) {
			throw new RuntimeException(line, e);
		}
	}
}
