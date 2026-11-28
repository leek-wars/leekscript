package test;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import leekscript.compiler.IACompiler;
import leekscript.compiler.LeekScript;
import leekscript.compiler.Options;

/**
 * Des programmes différents du même éleveur qui importent le même package se compilent en même
 * temps (ses combats et sa suite de tests, juste après un pull qui a touché le package) : le système
 * de fichiers leur rend le même AIFile pour chaque module, son flux de jetons compris.
 *
 * @Isolated : LeekScript.setFileSystem est un singleton statique.
 */
@Isolated
public class TestConcurrentModuleCompile {

	private static final int MODULES = 6;
	private static final int PROGRAMS = 4;
	private static final int ROUNDS = 30;

	@TempDir Path tmpRoot;
	private RamFileSystem fs;

	@BeforeEach
	void setUp() throws Exception {
		fs = new RamFileSystem(tmpRoot, LeekScript.MAX_VERSION);
		LeekScript.setFileSystem(fs);
		var pkg = new StringBuilder("package meca\n");
		for (int n = 0; n < MODULES; n++) {
			write("meca/outil" + n, module(n));
			pkg.append("export { Outil").append(n).append(" } from \"./outil").append(n).append("\"\n");
		}
		write("meca/package", pkg.toString());
		for (int p = 0; p < PROGRAMS; p++) {
			var main = new StringBuilder("depends meca from \"meca\"\n");
			for (int n = 0; n < MODULES; n++) main.append("import { Outil").append(n).append(" } from \"@meca\"\n");
			main.append("var total = 0\n");
			for (int n = 0; n < MODULES; n++) main.append("total += new Outil").append(n).append("().calcul").append(p).append("(").append(p).append(")\n");
			main.append("return total\n");
			write("Main" + p, main.toString());
		}
		// Seuls, les programmes compilent
		for (int p = 0; p < PROGRAMS; p++) compile(p, "");
	}

	@AfterEach
	void tearDown() {
		LeekScript.resetFileSystem();
	}

	private void write(String relative, String content) throws Exception {
		var p = tmpRoot.resolve(relative + ".leek");
		Files.createDirectories(p.getParent());
		Files.writeString(p, content);
	}

	private static String module(int n) {
		var sb = new StringBuilder();
		sb.append("export class Outil").append(n).append(" {\n");
		sb.append("\tpublic integer base = ").append(n).append("\n");
		for (int m = 0; m < 12; m++) {
			sb.append("\tinteger calcul").append(m).append("(integer x) {\n");
			sb.append("\t\tvar b = base\n");
			sb.append("\t\tvar f = function(y) { return y * b + (y - ").append(m).append(") }\n");
			sb.append("\t\tvar g = function(y) { return f(f(y)) + ").append(m).append(" }\n");
			sb.append("\t\treturn g(f(x)) + x * 2\n");
			sb.append("\t}\n");
		}
		sb.append("}\n");
		return sb.toString();
	}

	/** Lecture du programme `MainN` en Java, comme JavaCompiler avant javac. */
	private void compile(int program, String suffix) throws Exception {
		var file = fs.getRoot(0).resolve("Main" + program);
		file.setJavaClass("AI_conc_" + program + suffix);
		file.setRootClass("AI");
		new IACompiler().compile(file, file.getJavaClass(), new Options(LeekScript.MAX_VERSION, false, false, true, null, true));
	}

	/** Les programmes compilés ensemble, ROUNDS fois, partis au même instant ; `during` tourne à côté. Rend les échecs. */
	private List<String> compileTogether(Runnable during) throws Exception {
		var failures = new ConcurrentLinkedQueue<String>();
		var stop = new AtomicBoolean();
		// Une exception du fil d'à côté fait échouer le test : sinon il passerait sans l'avoir fait tourner
		var sideError = new AtomicReference<Throwable>();
		var side = new Thread(() -> {
			try {
				while (!stop.get()) during.run();
			} catch (Throwable e) {
				sideError.set(e);
			}
		});
		side.start();
		var pool = Executors.newFixedThreadPool(PROGRAMS);
		try {
			for (int round = 0; round < ROUNDS; round++) {
				var barrier = new CyclicBarrier(PROGRAMS);
				var tasks = new ArrayList<Callable<Void>>();
				for (int p = 0; p < PROGRAMS; p++) {
					final int program = p;
					final String suffix = "_" + round;
					tasks.add(() -> {
						barrier.await();
						try {
							compile(program, suffix);
						} catch (Throwable e) {
							failures.add("Main" + program + suffix + " : " + e);
						}
						return null;
					});
				}
				for (var future : pool.invokeAll(tasks)) future.get();
			}
		} finally {
			stop.set(true);
			side.join();
			pool.shutdown();
			pool.awaitTermination(1, TimeUnit.MINUTES);
		}
		if (sideError.get() != null) throw new AssertionError("fil d'à côté", sideError.get());
		return new ArrayList<>(failures);
	}

	private static void assertNoFailure(List<String> failures) {
		assertEquals(0, failures.size(), failures.size() + " échecs, dont : " + failures.subList(0, Math.min(5, failures.size())));
	}

	@Test
	public void programsImportingTheSamePackageCompileInParallel() throws Exception {
		assertNoFailure(compileTogether(() -> {}));
	}

	// Le graphe des includes relit les jetons d'un fichier modifié (signature du cache des IA
	// compilées), hors de toute compilation : il ne doit pas déplacer le curseur d'une lecture en cours.
	@Test
	public void includeGraphRefreshDuringCompilation() throws Exception {
		var main = fs.getRoot(0).resolve("Main0");
		long[] date = { System.currentTimeMillis() };
		assertNoFailure(compileTogether(() -> {
			try {
				date[0] += 1000;
				for (int n = 0; n < MODULES; n++) Files.setLastModifiedTime(tmpRoot.resolve("meca/outil" + n + ".leek"), FileTime.fromMillis(date[0]));
				fs.getIncluders(List.of(main));
			} catch (Exception e) {
				throw new RuntimeException(e);
			}
		}));
	}
}
