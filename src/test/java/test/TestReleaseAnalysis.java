package test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import leekscript.compiler.AIFile;
import leekscript.compiler.JavaCompiler;
import leekscript.compiler.LeekScript;
import leekscript.compiler.Options;
import leekscript.common.Error;
import leekscript.compiler.LeekScriptException;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.runner.AI;
import leekscript.runner.LeekRunException;

/**
 * Mode `leekscript.releaseAnalysis` : une compilation lâche les jetons de ses fichiers (et l'AST
 * qu'ils retiennent), ses classes et son Java ; le graphe des includes ne garde pas ceux qu'il lexe.
 * Une recompilation relexe et donne le même programme.
 *
 * @Isolated : le mode et LeekScript.setFileSystem sont globaux.
 */
@Isolated
public class TestReleaseAnalysis {

	@TempDir Path tmpRoot;
	private RamFileSystem fs;
	private static final AtomicLong UNIQUE = new AtomicLong();
	private String uniqueId;

	@BeforeEach
	void setUp() {
		uniqueId = Long.toHexString(System.nanoTime()) + "_" + UNIQUE.incrementAndGet();
		fs = new RamFileSystem(tmpRoot, LeekScript.MAX_VERSION);
		LeekScript.setFileSystem(fs);
		JavaCompiler.setReleaseAnalysis(true);
	}

	@AfterEach
	void tearDown() {
		JavaCompiler.setReleaseAnalysis(false);
		LeekScript.resetFileSystem();
	}

	@Test
	public void includeIsReleasedAndRecompiles() throws Exception {
		String sub = write("sub_" + uniqueId, "// @version:4\n\n\nfunction f() {\n\treturn getSourceLine();\n}\nclass Box { x = 3 }");
		String main = write("Main_" + uniqueId, "// @version:4\ninclude('" + sub + "');\nreturn [getSourceLine(), f(), new Box().x];");
		assertReleasedAcrossRecompile(main, sub, "[3, 5, 3]", 4);
	}

	@Test
	public void importedModuleIsReleased() throws Exception {
		String utils = write("utils_" + uniqueId, "export function clamp(x, lo, hi) { return x < lo ? lo : (x > hi ? hi : x) }");
		String main = write("Main_" + uniqueId, "import { clamp } from \"" + utils + "\"\nreturn clamp(15, 0, 10)");
		assertReleasedAcrossRecompile(main, utils, "10", LeekScript.MAX_VERSION);
	}

	/** Compilé, puis réanalysé (relexé) quand `main` change. */
	private void assertReleasedAcrossRecompile(String main, String dependency, String expected, int version) throws Exception {
		for (int pass = 0; pass < 2; pass++) {
			if (pass > 0) touch(main);
			assertEquals(expected, run(main, version));
			assertReleased(resolve(main));
			assertReleased(resolve(dependency));
		}
	}

	// Modifier un include recompile l'IA, sur son nouveau code
	@Test
	public void changedIncludeRecompiles() throws Exception {
		String sub = write("sub_" + uniqueId, "function f() { return 1 }");
		String main = write("Main_" + uniqueId, "// @version:4\ninclude('" + sub + "')\nreturn f()");
		assertEquals("1", run(main, 4));
		write(sub, "function f() { return 2 }");
		touch(sub);
		assertEquals("2", run(main, 4));
		assertReleased(resolve(main));
		assertReleased(resolve(sub));
	}

	// Le graphe des includes lexe tous les fichiers du propriétaire, mais n'en garde pas les jetons
	@Test
	public void includeGraphKeepsNoTokens() throws Exception {
		String other = write("other_" + uniqueId, "include('nowhere_" + uniqueId + "')\nvar x = 1");
		String main = write("Main_" + uniqueId, "return 1");
		assertEquals("1", run(main, LeekScript.MAX_VERSION));
		assertEquals(LeekScript.MAX_VERSION, resolve(other).getLexedVersion());
		assertNull(resolve(other).getTokenStream());
		assertReleased(resolve(main));
	}

	// Une erreur de lexique n'est dite qu'au premier lexage d'un fichier (des jetons gardés se relisent
	// sans elle) : des jetons lâchés et relexés donnent les mêmes résultats que des jetons gardés
	@Test
	public void lexicalErrorsAsWithKeptTokens() throws Exception {
		assertEquals(compileTwiceWithInvalidChar(false), compileTwiceWithInvalidChar(true));
	}

	private String compileTwiceWithInvalidChar(boolean release) throws Exception {
		JavaCompiler.setReleaseAnalysis(release);
		String sub = write("sub_" + uniqueId + release, "// @version:4\nfunction f() { return 2 § }");
		String main = write("Main_" + uniqueId + release, "// @version:4\ninclude('" + sub + "')\nreturn [1 ¤, f()]");
		var results = new StringBuilder();
		for (int pass = 0; pass < 2; pass++) {
			if (pass > 0) touch(main);
			try {
				results.append(run(main, 4));
			} catch (LeekCompilerException e) {
				results.append(e.getError());
			}
			results.append(' ');
		}
		return results.toString();
	}

	@Test
	public void failedAnalysisIsReleased() throws Exception {
		String main = write("Main_" + uniqueId, "var a = [1, 2]\nreturn a + ;");
		assertThrows(LeekCompilerException.class, () -> run(main, LeekScript.MAX_VERSION));
		assertReleased(resolve(main));
	}

	// Refusé par javac (limite de la JVM) : le Java, de la taille du programme, ne reste pas sur le fichier
	@Test
	public void programRefusedByJavacIsReleased() throws Exception {
		String main = write("Main_" + uniqueId, "return \"" + "a".repeat(70_000) + "\"");
		var e = assertThrows(LeekScriptException.class, () -> run(main, LeekScript.MAX_VERSION));
		assertEquals(Error.CODE_TOO_LARGE, e.getType());
		assertReleased(resolve(main));
	}

	// La ligne d'une erreur à l'exécution se lit dans le fichier .lines, pas dans le code compilé lâché
	@Test
	public void runtimeErrorKeepsItsLine() throws Exception {
		String loop = write("loop_" + uniqueId, "export global done = 0\nvar i = 0\nwhile (true) { i++ }");
		String main = write("Main_" + uniqueId, "import { done } from \"" + loop + "\"\nreturn done");
		AI ai = load(main, LeekScript.MAX_VERSION);
		assertReleased(resolve(main));
		var e = assertThrows(LeekRunException.class, ai::runIA);
		assertEquals("\t▶ AI " + loop + ", line 3\n", ai.getErrorMessage(e));
	}

	/** Ni jetons ni code compilé. */
	private static void assertReleased(AIFile file) {
		assertNull(file.getCompiledCode(), file.getPath());
		assertNull(file.getTokenStream(), file.getPath());
	}

	private AIFile resolve(String name) throws Exception {
		return fs.getRoot(0).resolve(name);
	}

	private AI load(String name, int version) throws Exception {
		var file = resolve(name);
		file.setJavaClass("AI_" + file.getId());
		file.setRootClass("AI");
		AI ai = JavaCompiler.compile(file, new Options(version, false, true, true, null, true));
		ai.init();
		ai.staticInit();
		ai.resetCounter();
		return ai;
	}

	private String run(String name, int version) throws Exception {
		AI ai = load(name, version);
		return ai.string(ai.runIA());
	}

	/** Écrit `name`.leek, rend `name`. */
	private String write(String name, String content) throws IOException {
		Files.writeString(tmpRoot.resolve(name + ".leek"), content);
		return name;
	}

	private void touch(String name) throws IOException {
		Files.setLastModifiedTime(tmpRoot.resolve(name + ".leek"), FileTime.fromMillis(System.currentTimeMillis() + 5000));
	}
}
