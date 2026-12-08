package test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.FileTime;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import leekscript.common.Error;
import leekscript.compiler.AIFile;
import leekscript.compiler.JavaCompiler;
import leekscript.compiler.LeekScript;
import leekscript.compiler.LeekScriptException;
import leekscript.compiler.Options;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.runner.AI;

/**
 * Un programme que javac ou le backend refusent rend, tant qu'il ne change pas, la même erreur
 * sans être réanalysé : depuis la mémoire comme depuis le disque (`.err`). Un fichier ou un
 * include modifié, d'autres options, le recompilent.
 *
 * @Isolated : LeekScript.setFileSystem est global.
 */
@Isolated
public class TestCompileFailureCache {

	@TempDir Path tmpRoot;
	private RamFileSystem fs;
	private static final AtomicLong UNIQUE = new AtomicLong();
	private String uniqueId;

	/** Trop grand pour une méthode de la JVM, ligne 2 : CODE_TOO_LARGE. */
	private static final String TOO_LARGE = "var x = 1\nreturn \"" + "a".repeat(70_000) + "\"";

	/** Refusé par javac : la valeur d'une affectation dans une map typée, rendue telle quelle. */
	private static final String JAVAC_ERROR = "// @version:4\nclass A {}\nclass S {\n\tpublic Map<A, S?> cache = [:]\n\tpublic S? f(A a) {\n\t\tvar n = null\n\t\tn = new S()\n\t\treturn this.cache[a] = n\n\t}\n}\nreturn new S().f(new A())";

	@BeforeEach
	void setUp() {
		uniqueId = Long.toHexString(System.nanoTime()) + "_" + UNIQUE.incrementAndGet();
		fs = new RamFileSystem(tmpRoot, LeekScript.MAX_VERSION);
		LeekScript.setFileSystem(fs);
	}

	@AfterEach
	void tearDown() {
		LeekScript.resetFileSystem();
	}

	@Test
	public void sameErrorWithoutRecompiling() throws Exception {
		String main = write("Main_" + uniqueId, TOO_LARGE);
		var first = compileError(main, LeekScript.MAX_VERSION);
		assertEquals(Error.CODE_TOO_LARGE, first.getType());
		assertTrue(errFile(main).exists());

		var file = resolve(main);
		file.setCompiledCode(null);
		var second = compileError(main, LeekScript.MAX_VERSION);
		// (une compilation aurait reposé le code compilé du fichier)
		assertNull(file.getCompiledCode());
		assertSameError(first, second);
	}

	// Une erreur de javac (COMPILE_JAVA) et ses détails, l'extrait du Java généré
	@Test
	public void javacErrorWithDetails() throws Exception {
		String main = write("Main_" + uniqueId, JAVAC_ERROR);
		var first = compileError(main, 4);
		assertEquals(Error.COMPILE_JAVA, first.getType());
		assertNotNull(first.getDetails());
		clearMemory();

		var file = resolve(main);
		file.setCompiledCode(null);
		var second = compileError(main, 4);
		assertNull(file.getCompiledCode());
		assertSameError(first, second);
	}

	@Test
	public void sameErrorFromDisk() throws Exception {
		String main = write("Main_" + uniqueId, TOO_LARGE);
		var first = compileError(main, LeekScript.MAX_VERSION);
		clearMemory();

		var file = resolve(main);
		file.setCompiledCode(null);
		var second = compileError(main, LeekScript.MAX_VERSION);
		assertNull(file.getCompiledCode());
		assertSameError(first, second);
	}

	@Test
	public void changedFileIsRecompiled() throws Exception {
		String main = write("Main_" + uniqueId, TOO_LARGE);
		compileError(main, LeekScript.MAX_VERSION);

		Files.writeString(tmpRoot.resolve(main + ".leek"), "return 12");
		touch(main);
		AI ai = load(main, LeekScript.MAX_VERSION);
		assertEquals("12", ai.string(ai.runIA()));
		assertFalse(errFile(main).exists());
	}

	@Test
	public void changedIncludeIsRecompiled() throws Exception {
		String sub = write("sub_" + uniqueId, "// @version:4\nfunction f() { return \"" + "a".repeat(70_000) + "\" }");
		String main = write("Main_" + uniqueId, "// @version:4\ninclude('" + sub + "');\nreturn f();");
		assertEquals(Error.CODE_TOO_LARGE, compileError(main, 4).getType());

		Files.writeString(tmpRoot.resolve(sub + ".leek"), "// @version:4\nfunction f() { return 5 }");
		touch(sub);
		AI ai = load(main, 4);
		assertEquals("5", ai.string(ai.runIA()));
	}

	@Test
	public void otherOptionsAreRecompiled() throws Exception {
		String main = write("Main_" + uniqueId, TOO_LARGE);
		compileError(main, LeekScript.MAX_VERSION);

		var file = resolve(main);
		file.setCompiledCode(null);
		compileError(main, 4);
		assertNotNull(file.getCompiledCode());
	}

	// Une erreur d'analyse : la même erreur (une copie), sans réanalyse, jusqu'à ce que le fichier change
	@Test
	public void analysisErrorWithoutReanalysis() throws Exception {
		String main = write("Main_" + uniqueId, "var a = \nreturn b");
		var first = assertThrows(LeekCompilerException.class, () -> load(main, 4));
		var file = resolve(main);
		file.getErrors().clear();
		var second = assertThrows(LeekCompilerException.class, () -> load(main, 4));
		assertNotSame(first, second);
		assertEquals(first.getMessage(), second.getMessage());
		assertSame(first.getLocation(), second.getLocation());
		// (une analyse aurait reposé les erreurs du fichier)
		assertTrue(file.getErrors().isEmpty());

		Files.writeString(tmpRoot.resolve(main + ".leek"), "return 7");
		touch(main);
		AI ai = load(main, 4);
		assertEquals("7", ai.string(ai.runIA()));
	}

	/** Ce que voient le joueur et le rapport d'erreur : type, message, position, détails, pile. */
	private static void assertSameError(LeekScriptException expected, LeekScriptException actual) {
		assertEquals(expected.getType(), actual.getType());
		assertEquals(expected.getMessage(), actual.getMessage());
		assertEquals(expected.getLocation(), actual.getLocation());
		assertEquals(expected.getDetails(), actual.getDetails());
		assertArrayEquals(trace(expected), trace(actual));
	}

	private static String[] trace(Throwable e) {
		return java.util.Arrays.stream(e.getStackTrace()).map(StackTraceElement::toString).toArray(String[]::new);
	}

	/** Le cache en mémoire vidé, comme dans un autre processus : reste le disque. */
	@SuppressWarnings("unchecked")
	private static void clearMemory() throws Exception {
		var field = Class.forName("leekscript.compiler.CompileFailureCache").getDeclaredField("failures");
		field.setAccessible(true);
		((Map<String, ?>) field.get(null)).clear();
	}

	private java.io.File errFile(String name) throws Exception {
		return Paths.get(JavaCompiler.IA_PATH, resolve(name).getJavaClass() + ".err").toFile();
	}

	private LeekScriptException compileError(String name, int version) {
		return assertThrows(LeekScriptException.class, () -> load(name, version));
	}

	private AIFile resolve(String name) throws Exception {
		var file = fs.getRoot(0).resolve(name);
		file.setJavaClass("AI_" + file.getId());
		file.setRootClass("AI");
		return file;
	}

	private AI load(String name, int version) throws Exception {
		AI ai = JavaCompiler.compile(resolve(name), new Options(version, false, true, true, null, true));
		ai.init();
		ai.staticInit();
		ai.resetCounter();
		return ai;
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
