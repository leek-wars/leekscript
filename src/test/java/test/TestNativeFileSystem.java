package test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.FileNotFoundException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.HashSet;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import leekscript.compiler.AIFile;
import leekscript.compiler.JavaCompiler;
import leekscript.compiler.LeekScript;
import leekscript.compiler.Options;
import leekscript.compiler.resolver.NativeFileSystem;

/** Fichiers du disque (CLI, combats locaux) et cache disque des classes compilées. */
@Isolated
public class TestNativeFileSystem {

	@TempDir Path dir;
	@TempDir Path outside;

	@AfterEach
	public void reset() {
		LeekScript.resetFileSystem();
		JavaCompiler.setCacheDirectory(new File(JavaCompiler.IA_PATH));
	}

	private static void symlinkOrSkip(Path link, Path target) throws Exception {
		try {
			Files.createSymbolicLink(link, target);
		} catch (UnsupportedOperationException | java.io.IOException e) {
			Assumptions.assumeTrue(false, "liens symboliques indisponibles");
		}
	}

	@Test
	public void symlinkOutOfRootIsNotFound() throws Exception {
		Files.writeString(outside.resolve("secret.leek"), "return 42");
		Files.createDirectories(outside.resolve("d"));
		Files.writeString(outside.resolve("d/x.leek"), "return 43");
		symlinkOrSkip(dir.resolve("link.leek"), outside.resolve("secret.leek"));
		symlinkOrSkip(dir.resolve("linkdir"), outside.resolve("d"));
		Files.writeString(dir.resolve("inside.leek"), "return 1");
		symlinkOrSkip(dir.resolve("alias.leek"), dir.resolve("inside.leek"));
		var root = new NativeFileSystem(dir.toString(), 0).getRoot();
		assertThrows(FileNotFoundException.class, () -> root.resolve("link.leek"));
		assertThrows(FileNotFoundException.class, () -> root.resolve("linkdir/x.leek"));
		// Un lien qui reste sous la racine se lit
		assertEquals("return 1", root.resolve("alias.leek").getCode());
	}

	@Test
	public void pathsAreRelativeToTheRoot() throws Exception {
		Files.createDirectories(dir.resolve("sub/deep"));
		Files.writeString(dir.resolve("lib.leek"), "function f() { return 5 }");
		Files.writeString(dir.resolve("sub/deep/main.leek"), "include('../../lib.leek') return f()");
		var fs = new NativeFileSystem(dir.toString(), 0);
		var main = fs.getRoot().resolve("sub/deep/main.leek");
		assertEquals("sub/deep/main.leek", main.getPath());
		assertTrue(fs.getAITimestamp(main) > 0);
		// Un include remonte jusqu'à la racine, jamais au-delà
		LeekScript.setFileSystem(fs);
		assertEquals("5", LeekScript.runFile("sub/deep/main.leek", new Options(true)));
		assertThrows(FileNotFoundException.class, () -> fs.getRoot().resolve("../" + outside.getFileName() + "/x.leek"));
	}

	@Test
	public void listsTheFilesUnderTheRoot() throws Exception {
		Files.createDirectories(dir.resolve("a/b"));
		Files.createDirectories(dir.resolve(".git"));
		Files.createDirectories(dir.resolve(".tools"));
		Files.writeString(dir.resolve("main.leek"), "");
		Files.writeString(dir.resolve("a/b/lib.js"), "");
		Files.writeString(dir.resolve(".tools/util.leek"), "");
		Files.writeString(dir.resolve(".git/HEAD"), "");
		Files.write(dir.resolve("tool.jar"), new byte[] { 1 });
		var paths = new HashSet<String>();
		for (AIFile file : new NativeFileSystem(dir.toString(), 0).listAllFiles(0)) paths.add(file.getPath());
		assertEquals(new HashSet<>(java.util.List.of("main.leek", "a/b/lib.js", ".tools/util.leek")), paths);
	}

	/** Un include modifié fait recompiler le programme qui l'inclut ; le programme lui-même aussi, même à mtime égal. */
	@Test
	public void modifiedIncludeRecompiles() throws Exception {
		JavaCompiler.setCacheDirectory(dir.resolve("cache").toFile());
		Files.createDirectories(dir.resolve("src"));
		var lib = dir.resolve("src/lib.leek");
		Files.writeString(lib, "function f() { return 1 }");
		Files.writeString(dir.resolve("src/main.leek"), "include('lib.leek') return f()");
		var options = new Options(4, false, true, true, null, true);
		LeekScript.setFileSystem(new NativeFileSystem(dir.resolve("src").toString(), 0));
		assertEquals("1", LeekScript.runFile("main.leek", options));
		Files.writeString(lib, "function f() { return 2 }");
		Files.setLastModifiedTime(lib, FileTime.fromMillis(Files.getLastModifiedTime(lib).toMillis() + 5000));
		assertEquals("2", LeekScript.runFile("main.leek", options));
		var main = dir.resolve("src/main.leek");
		var mtime = Files.getLastModifiedTime(main);
		Files.writeString(main, "include('lib.leek') return f() + 1");
		Files.setLastModifiedTime(main, mtime);
		// (un nouveau lancement : le dossier n'a pas gardé l'ancien fichier en mémoire)
		LeekScript.setFileSystem(new NativeFileSystem(dir.resolve("src").toString(), 0));
		assertEquals("3", LeekScript.runFile("main.leek", options));
	}

	/** Les classes d'un programme sont rangées ensemble dans le dossier de cache choisi, aucune à plat. */
	@Test
	public void classesStoredTogetherInTheCacheDirectory() throws Exception {
		var cache = dir.resolve("cache");
		JavaCompiler.setCacheDirectory(cache.toFile());
		Files.createDirectories(dir.resolve("src"));
		Files.writeString(dir.resolve("src/main.leek"), "class a { x = 1 } class A { x = 2 } return new a().x * 10 + new A().x");
		LeekScript.setFileSystem(new NativeFileSystem(dir.resolve("src").toString(), 0));
		assertEquals("12", LeekScript.runFile("main.leek", new Options(4, false, true, true, null, true)));
		String[] names = cache.toFile().list();
		assertTrue(java.util.Arrays.stream(names).anyMatch(n -> n.endsWith(".classes")), String.join(",", names));
		assertFalse(java.util.Arrays.stream(names).anyMatch(n -> n.endsWith(".class") || n.startsWith(".tmp-")), String.join(",", names));
	}

	/** Une marque d'ordre des octets (BOM UTF-8) en tête ne gêne pas l'analyse. */
	@Test
	public void byteOrderMarkIgnored() throws Exception {
		var ai = LeekScript.compileSnippet((char) 0xFEFF + "return 1 + 1", "AI", new Options(true));
		assertEquals("2", ai.string(ai.runIA()));
	}
}
