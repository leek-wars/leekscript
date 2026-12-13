package test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;

import org.junit.jupiter.api.Test;

import leekscript.compiler.LeekScript;
import leekscript.compiler.Options;
import leekscript.compiler.OpsGroups;
import leekscript.compiler.bytecode.BytecodeBackend;
import leekscript.runner.AI;
import leekscript.runner.LeekRunException;

/**
 * Comptage par groupe (cf OpsGroups) : un programme compilé avec et sans groupes se comporte pareil sous
 * TOUTES les limites d'opérations. Le dépassement tombe sur la même instruction (message d'erreur), avec
 * le même compteur, les mêmes logs et les mêmes globales (ce qu'un tour suivant verrait).
 */
public class TestOpsGroups {

	private static final String[] PROGRAMS = {
		// Boucles typées : corps muets, rotation du for et du while
		"var s = 0 for (var i = 0; i < 20; i++) { var a = i * 2 var b = a + 1 s += a * b } return s",
		"var s = 0.5 var k = 0 while (k < 15) { k++ s = s * 0.5 + k } return s",
		"var k = 10 do { k-- } while (k > 0) return k",
		// continue et break dans une boucle tournée
		"var s = 0 for (var i = 0; i < 30; i++) { if (i % 3 == 0) continue if (i > 25) break s += i } return s",
		"var s = 0 var i = 0 while (i < 30) { i++ if (i % 4 == 0) continue s += i if (s > 200) break } return s",
		// Boucles imbriquées
		"var s = 0 for (var i = 0; i < 8; i++) { for (var j = 0; j < i; j++) { s += i * j } s -= 1 } return s",
		// Effets entre les instructions muettes : globale, tableau, debug
		"global G = 0 var s = 0 for (var i = 0; i < 20; i++) { s += i G += s s = s * 2 } return G",
		"global T = [] for (var i = 0; i < 15; i++) { var x = i * 3 push(T, x) x += 1 } return T",
		"var s = 0 for (var i = 0; i < 12; i++) { s += i debug(s) s = s - 1 } return s",
		// Coûts dynamiques au milieu (chaînes)
		"var s = '' var n = 0 for (var i = 0; i < 10; i++) { n += i s += 'ab' + i n = n * 2 } return s + n",
		// Ce qui peut lever : division et modulo entiers par une variable
		"var s = 0 var d = 3 for (var i = 0; i < 10; i++) { s += i d = d - 1 s = s % (d + 5) } return s",
		"var s = 0 var d = 4 for (var i = 0; i < 10; i++) { s += i d-- var q = s \\ d } return s",
		// Fonctions : entrée, paramètres, retour, récursion
		"function f(a, b) { var c = a + b var d = c * 2 return d } var s = 0 for (var i = 0; i < 10; i++) { s += f(i, 1) } return s",
		"function fib(n) { if (n < 2) return n var a = n - 1 var b = n - 2 return fib(a) + fib(b) } return fib(10)",
		// Paramètres par défaut : les opérations du dernier partagent la ligne du `ops(1)` d'entrée
		"function f(a, b = [1, 2], c = 3 + 4) { var x = a + 1 var y = x * 2 return y + c } var s = 0 for (var i = 0; i < 5; i++) { s += f(i) } return s",
		"function f(a = [1, [2, 3]]) { var n = 2 var m = n * 3 return m } return f() + f([1])",
		// Fermetures : une variable capturée vit dans un objet
		"var s = 0 var f = function() { return s } for (var i = 0; i < 10; i++) { s += i var t = s * 2 } return f()",
		"global F = null var k = 0 F = function() { return k } for (var i = 0; i < 10; i++) { k = k + i var z = k * 2 } return F()",
		// if / else if / else
		"var s = 0 for (var i = 0; i < 20; i++) { var m = i % 5 if (m == 0) { s += 1 } else if (m == 1) { s += 2 } else { s -= 1 } } return s",
		// return au milieu d'une boucle
		"function g() { var s = 0 for (var i = 0; i < 50; i++) { s += i if (s > 100) return s } return -1 } return g()",
		// Un `case` qui commence par une boucle tournée : le `ops(1)` d'entrée écrit par le switch
		"var x = 1 var s = 0 switch (x) { case 1: for (var i = 0; i < 3; i++) { s += i } break } return s",
		"function f(x) { switch (x) { case 1: for (var i = 0; i < 3; i++) { if (x == 1) break } return 'r1' default: return 'r2' } } return f(1)",
		// Sur plusieurs lignes : chaque dépassement doit tomber sur la bonne ligne, pas seulement sur une ligne
		"var x = 1\nvar s = 0\nswitch (x) {\ncase 1:\nfor (var i = 0; i < 3; i++) {\ns += i\n}\nbreak\n}\nreturn s",
		"var x = 2\nvar s = 0\nswitch (x) {\ncase 2: {\nfor (var i = 0; i < 3; i++) {\ns += i\n}\n}\nbreak\n}\nreturn s",
		"function f(a,\nb = [1, 2]) {\nvar x = a + 1\nvar y = x * 2\nreturn y\n}\nvar s = 0\nfor (var i = 0; i < 4; i++) {\ns += f(i)\n}\nreturn s",
		"var s = 0\nvar i = 0\nwhile (i < 6) {\ni++\nvar t = i * 2\nif (t > 8) {\ncontinue\n}\ns += t\n}\nreturn s",
		// Corps vides
		"var i = 0 while (i < 10) { i++ } for (var j = 0; j < 5; j++) {} return i",
	};

	private static final String[] TYPED = {
		"function h(integer n) => integer { integer s = 0 for (integer i = 0; i < n; i++) { integer a = i * 3 s += a % 7 } return s } return h(25)",
		"function h(real x) => real { real s = 0.0 integer k = 0 while (k < 20) { k++ s = s * 0.5 + x if (k == 13) break } return s } return h(1.5)",
		"function h(integer n) => integer { integer s = 0 for (integer i = 0; i < n; i++) { if (i % 2 == 0) continue s += i } return s } return h(30)",
		"function h(integer n) => integer { integer s = 0 integer d = 5 for (integer i = 0; i < n; i++) { d = d - 1 s += i \\ (d + 10) } return s } return h(30)",
	};

	@Test
	public void sameBehaviourUnderEveryLimit() throws Exception {
		int checked = 0;
		for (boolean bytecode : new boolean[] { false, true }) {
			for (int version = 1; version <= LeekScript.MAX_VERSION; version++) {
				for (var program : PROGRAMS) checked += compare(program, version, false, bytecode);
			}
			for (int version = 4; version <= LeekScript.MAX_VERSION; version++) {
				for (var program : PROGRAMS) checked += compare(program, version, true, bytecode);
				for (var program : TYPED) checked += compare(program, version, true, bytecode);
			}
		}
		assertTrue(checked > 1000, "exécutions comparées : " + checked);
	}

	/** Le programme avec et sans groupes, sous chaque limite de 1 au total + 1 : rend le nombre d'exécutions comparées. */
	private int compare(String code, int version, boolean strict, boolean bytecode) throws Exception {
		AI without, with;
		try {
			without = compile(code, version, strict, bytecode, false);
			with = compile(code, version, strict, bytecode, true);
		} catch (Exception e) {
			return 0; // ne compile pas dans cette version
		}
		var reference = run(without, Long.MAX_VALUE);
		long total = Long.parseLong(reference.substring(reference.indexOf("ops=") + 4, reference.indexOf(' ', reference.indexOf("ops="))));
		assertEquals(reference, run(with, Long.MAX_VALUE), code + " v" + version + (strict ? " strict" : ""));
		for (long limit = 1; limit <= total + 1; limit++) {
			assertEquals(run(without, limit), run(with, limit), code + " v" + version + (strict ? " strict" : "") + (bytecode ? " bytecode" : " javac") + " limite " + limit);
		}
		return (int) total + 2;
	}

	private static AI compile(String code, int version, boolean strict, boolean bytecode, boolean groups) throws Exception {
		BytecodeBackend.override.set(bytecode);
		OpsGroups.override.set(groups);
		try {
			return LeekScript.compileSnippet(code, "AI", new Options(version, strict, false, true, null, true));
		} finally {
			OpsGroups.override.remove();
			BytecodeBackend.override.remove();
		}
	}

	/** Une exécution neuve de l'IA sous `limit` : résultat ou erreur, position, compteur, logs, globales. */
	private static String run(AI model, long limit) throws Exception {
		var ai = model.getClass().getDeclaredConstructor().newInstance();
		ai.setFile(model.getFile());
		ai.setId(model.getId());
		var logs = new ArrayList<String>();
		String outcome;
		try {
			ai.init();
			ai.getRandom().seed(42);
			ai.staticInit();
			ai.resetCounter();
			ai.maxOperations = limit;
			ai.getLogs().setStream(a -> logs.add(a.toString()));
			var v = ai.runIA();
			outcome = "ok ops=" + ai.operations() + " " + ai.export(v, new HashSet<>());
		} catch (LeekRunException e) {
			outcome = e.getError() + " ops=" + ai.getOperations() + " " + ai.getErrorMessage(e);
		} catch (Throwable e) {
			// Comme le générateur : toute exception arrête l'IA, convertie en erreur LeekScript
			outcome = ai.throwableToError(e).type + " ops=" + ai.getOperations() + " " + ai.getErrorMessage(e);
		}
		return (outcome + " logs=" + logs + " globals=" + globals(ai)).replaceAll("<snippet \\d+>", "<snippet>");
	}

	private static String globals(AI ai) {
		var values = new ArrayList<String>();
		for (var field : ai.getClass().getDeclaredFields()) {
			if (!field.getName().startsWith("g_")) continue;
			try {
				field.setAccessible(true);
				var value = field.get(ai);
				values.add(field.getName() + "=" + (value instanceof leekscript.runner.values.FunctionLeekValue ? "fonction" : String.valueOf(ai.export(value, new HashSet<>()))));
			} catch (Throwable e) {
				values.add(field.getName() + "=?");
			}
		}
		values.sort(null);
		return String.join(";", values);
	}

	/** Les groupes servent : la boucle typée en a un, et rien sans eux (coupe-circuit). */
	@Test
	public void typedLoopIsGrouped() throws Exception {
		var code = "function h(integer n) => integer { integer s = 0 for (integer i = 0; i < n; i++) { integer a = i * 3 s += a % 7 } return s } return h(25)";
		assertTrue(java(code, true).contains("opsGroup("));
		assertTrue(!java(code, false).contains("opsGroup("));
	}

	private static String java(String code, boolean groups) throws Exception {
		var options = new Options(5, true, false, true, null, true);
		var file = new leekscript.compiler.AIFile("<groupes>", code, System.currentTimeMillis(), 5, -1, true);
		file.setJavaClass("AI_groupes");
		file.setRootClass("AI");
		OpsGroups.override.set(groups);
		try {
			return new leekscript.compiler.IACompiler().compile(file, options, true).getJavaCode();
		} finally {
			OpsGroups.override.remove();
		}
	}
}
