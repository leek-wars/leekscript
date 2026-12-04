package test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.FileNotFoundException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import leekscript.compiler.resolver.NativeFileSystem;

public class TestFolderResolve {

	@TempDir
	Path dir;

	@Test
	public void prefixesAndSubfolders() throws Exception {
		Files.createDirectories(dir.resolve("sub"));
		Files.writeString(dir.resolve("a.leek"), "return 1");
		Files.writeString(dir.resolve("sub/b.leek"), "return 2");
		var root = new NativeFileSystem(dir.toString(), 0).getRoot();
		assertEquals("return 1", root.resolve("a.leek").getCode());
		assertEquals("return 1", root.resolve("./a.leek").getCode());
		assertEquals("return 2", root.resolve("sub/b.leek").getCode());
		assertEquals("return 2", root.resolve("./sub/./b.leek").getCode());
		assertEquals("return 1", root.resolve("sub/../a.leek").getCode());
		assertEquals("return 1", root.resolve("sub//a.leek").getCode());
		assertThrows(FileNotFoundException.class, () -> root.resolve("nope/b.leek"));
	}

	@Test
	public void longPathIsLinear() throws Exception {
		Files.writeString(dir.resolve("a.leek"), "return 1");
		var root = new NativeFileSystem(dir.toString(), 0).getRoot();
		assertEquals("return 1", root.resolve("/".repeat(500_000) + "./".repeat(250_000) + "a.leek").getCode());
		assertThrows(FileNotFoundException.class, () -> root.resolve("../".repeat(300_000) + "nope"));
	}
}
