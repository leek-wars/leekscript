package test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import leekscript.common.Error;
import leekscript.compiler.IACompiler;
import leekscript.compiler.LeekScript;
import leekscript.compiler.Options;
import leekscript.compiler.WordCompiler;

/**
 * Bornes de l'analyse : profondeur d'imbrication (la pile du thread), littéral big_integer
 * trop long, variantes monomorphisées ; et la flèche d'une autre instruction qui faisait lire
 * `var x = a, y = 2` comme une lambda.
 */
public class TestCompilerLimits {

	private static List<Error> errors(String code) {
		var file = TestCommon.aiFile("limits", code);
		new IACompiler().analyze(file);
		return file.getErrors().stream().map(e -> e.error).toList();
	}

	private static String run(String code, int version) throws Exception {
		var ai = LeekScript.compileSnippet(code, "AI", new Options(version, false, false, true, null, true));
		ai.init();
		ai.staticInit();
		return ai.string(ai.runIA());
	}

	/** Les formes imbriquées, `n` niveaux. */
	private static List<String> nested(int n) {
		return List.of(
			"return " + "1 + ".repeat(n) + "1",
			"return " + "(".repeat(n) + "1" + ")".repeat(n),
			"return " + "[".repeat(n) + "1" + "]".repeat(n),
			"return " + "!".repeat(n) + "true",
			// (un appel compte double, plus son argument)
			"return " + "abs(".repeat(n / 3) + "1" + ")".repeat(n / 3),
			"if (true) { ".repeat(n) + "return 1" + " }".repeat(n),
			// (chaque niveau compte pour un bloc et une expression)
			"var f = " + "x => ".repeat(n / 3) + "1\nreturn 1",
			"var f = x => x\nreturn f" + "(1)".repeat(n / 2),
			"var a = [1]\nreturn a" + "[0]".repeat(n),
			// (dix opérateurs par niveau, après la sous-expression : la hauteur les cumule)
			"return " + "(".repeat(n / 12) + "1" + ")+1+1+1+1+1+1+1+1+1+1".repeat(n / 12),
			"Array<".repeat(n) + "integer" + ">".repeat(n) + " a = []\nreturn 1",
			"integer" + "|integer".repeat(n) + " a = 1\nreturn a"
		);
	}

	@Test
	public void deepNestingIsAnError() {
		for (var code : nested(20_000)) {
			assertEquals(List.of(Error.NESTING_TOO_DEEP), errors(code), code.substring(0, 40));
		}
	}

	@Test
	public void nestingBelowTheLimitCompiles() throws Exception {
		int n = WordCompiler.MAX_DEPTH / 2 - 10;
		for (var code : nested(n)) {
			assertTrue(errors(code).isEmpty(), code.substring(0, 40) + " " + errors(code));
		}
		assertEquals(String.valueOf(n + 1), run("return " + "1 + ".repeat(n) + "1", 4));
		// Une longue concaténation
		assertEquals(String.valueOf(320), run("return length(" + "\"a\" + ".repeat(319) + "\"a\")", 4));
		assertEquals("1", run("return " + "(".repeat(n) + "1" + ")".repeat(n), 4));
	}

	@Test
	public void bigIntegerLiteralTooLong() throws Exception {
		assertEquals(List.of(Error.CODE_TOO_LARGE), errors("return " + "9".repeat(70_000) + "L"));
		assertEquals("true", run("return " + "9".repeat(1000) + "L + 1L == 1" + "0".repeat(1000) + "L", 4));
	}

	@Test
	public void arrowOfAnotherStatementIsNotALambda() throws Exception {
		assertEquals("[1, 2, 3]", run("var a = 1\nvar x = a, y = 2\nvar g = (z) => z\nreturn [x, y, g(3)]", 4));
		assertEquals("[1, 2]", run("var a = 1; var x = a, y = 2; function f() { return (z) => z }\nreturn [x, y]", 4));
		assertEquals("3", run("var a = 1\nvar x = a, y\nfunction g() { return 2 }\nreturn x + g()", 4));
		assertEquals("[1, [1, 2]]", run("var a = 1\nvar x = a, y\nvar t = [1, 2]\nreturn [x, arrayMap(t, (z) => z)]", 4));
		// Une vraie lambda à plusieurs paramètres sans parenthèses, types compris
		assertEquals("3", run("var f = integer x, Function<integer => integer>? y => x + y(1)\nreturn f(1, (z) => z + 1)", 4));
		assertEquals("3", run("var f = x, y => x + y\nreturn f(1, 2)", 4));
		assertEquals("6", run("var f = x, y, z => x + y + z\nvar g = (w) => w\nreturn f(1, 2, g(3))", 4));
	}

	// Une variante par profil d'appel, au plus 16 par fonction : au-delà, la générique, même résultat
	@Test
	public void manyVariantsKeepTheGenericFunction() throws Exception {
		var code = new StringBuilder("// @version:5\n");
		for (int i = 0; i < 30; i++) code.append("class C").append(i).append(" { public v = ").append(i).append(" }\n");
		code.append("function f(o) { return o.v }\nvar s = 0\n");
		for (int i = 0; i < 30; i++) code.append("s += f(new C").append(i).append("())\n");
		code.append("return s");
		assertEquals(String.valueOf(29 * 30 / 2), run(code.toString(), 5));
	}
}
