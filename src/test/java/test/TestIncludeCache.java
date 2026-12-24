package test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import leekscript.common.Error;
import leekscript.compiler.AIFile;
import leekscript.compiler.Folder;
import leekscript.compiler.IACompiler;
import leekscript.compiler.JavaCompiler;
import leekscript.compiler.LeekScript;
import leekscript.compiler.LexicalParser;
import leekscript.compiler.Options;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.resolver.FileSystem;
import leekscript.runner.AI;

/**
 * Couverture exhaustive du cache d'inclusions LeekScript et de son invalidation.
 *
 * Modifier un fichier inclus sans toucher l'entrypoint doit faire
 * recompiler l'entrypoint au prochain run. Cas courants à couvrir : éditeur web
 * (mtime poussé par le daemon), git pull (mtimes simultanés ou non-monotones),
 * includes transitifs, structures en diamant, etc.
 *
 * @Isolated : LeekScript.setFileSystem est un singleton statique. Sans isolation
 * vis-à-vis des autres classes de tests, leur LeekScript.compileFile() résolvent
 * via notre TmpFileSystem et échouent en cascade.
 */
@Isolated
public class TestIncludeCache {

	static {
		TestCommon.openUnreleasedVersions();
	}


	@TempDir Path tmpRoot;
	private TmpFileSystem fs;
	// Nom d'entrypoint unique par test : aiCache RAM et le .class disque sont
	// keyés par Objects.hash(owner, path), partagés entre tests JUnit malgré
	// tmpRoots distincts.
	private static final AtomicLong UNIQUE = new AtomicLong();
	private String uniqueId;
	// include() est une feature v≤4 (supprimée en v5 au profit de import/export),
	// donc tout ce harness compile en v4.
	private static final int INCLUDE_VERSION = 4;

	@BeforeEach
	void setUp() {
		uniqueId = Long.toHexString(System.nanoTime()) + "_" + UNIQUE.incrementAndGet();
		fs = new TmpFileSystem(tmpRoot);
		LeekScript.setFileSystem(fs);
	}

	@AfterEach
	void tearDown() {
		LeekScript.resetFileSystem();
	}

	// =========================================================================
	// Cas direct : Main → sub
	// =========================================================================

	@Test
	public void fileReadModified() throws Exception {
		// Fichier lu à la compilation par une fonction à argument fichier : une dépendance du cache.
		write("data/cfg.json", "{\"n\": 1}");
		String main = writeMain("return jsonDecode(fileRead('data/cfg.json')).n;");
		assertEquals("1", run(main));

		write("data/cfg.json", "{\"n\": 2}");
		bumpMtime("data/cfg.json", 1000);

		assertEquals("2", run(main), "modif d'un fichier lu par fileRead doit invalider le cache de Main");
	}

	@Test
	public void fileReadersOfADataFile() throws Exception {
		// Les IA à ré-analyser quand un fichier de données change : ses lecteurs LeekScript.
		write("data/cfg.json", "{}");
		String main = writeMain("return fileRead('data/cfg.json');");
		write("lib.leek", "function f() { return fileRead('data/cfg.json'); }");
		write("other.leek", "return 1;");
		write("notes.md", "Exemple : fileRead('data/cfg.json')");
		write("lib.leek.spec", "Exemple : fileRead('data/cfg.json')");
		var readers = fs.getFileReaders(0, "data/cfg.json").stream().map(f -> f.getPath()).sorted().toList();
		assertEquals(java.util.List.of(main, "lib"), readers);
	}

	@Test
	public void fileReadersOfAMissingFileOnceCreatedOrRenamed() throws Exception {
		String main = writeMain("return fileRead('cfg.json');");
		assertTrue(compileAndCollectErrors(main).contains(Error.FILE_NOT_FOUND));
		assertTrue(fs.getFileReaders(0, "cfg.json").isEmpty());

		// Renommage vers le nom attendu : autant de fichiers qu'avant, le lecteur doit être revu.
		write("tmp.json", "{}");
		assertTrue(fs.getFileReaders(0, "cfg.json").isEmpty());
		Files.move(tmpRoot.resolve("tmp.json"), tmpRoot.resolve("cfg.json"));
		assertEquals(java.util.List.of(main), fs.getFileReaders(0, "cfg.json").stream().map(f -> f.getPath()).toList());
	}

	@Test
	public void fileReadFromIncludedFile() throws Exception {
		write("conf.leek", "function conf() { return jsonDecode(fileRead('conf.json')); }");
		write("conf.json", "{\"name\": \"a\\\"b\", \"list\": [1, 2.5], \"deep\": {\"x\": true}}");
		String main = writeMain("include('conf');\nvar c = conf();\npush(c.list, 3);\nreturn [c.name, c.list, c.deep.x, conf().list];");
		assertEquals("[\"a\"b\", [1, 2.5, 3], true, [1, 2.5]]", run(main));
	}

	/** Une globale d'un include typée par une classe du fichier principal, définie après l'include. */
	@Test
	public void includedGlobalTypedByLaterClass() throws Exception {
		write("lib.leek", "global Array<Entity> list;");
		String main = writeMain("include('lib');\nglobal Set<Entity> set;\nclass Entity {}\nreturn [list, set];");
		assertEquals("[[], <>]", run(main));
	}

	@Test
	public void colorConstantDeclaredInInclude() throws Exception {
		// Avant la v5, COLOR_BLACK n'est pas une constante : la globale d'un include garde sa valeur
		write("colors.leek", "global COLOR_BLACK = 66051;\nfunction black() { return COLOR_BLACK; }");
		String main = writeMain("include('colors');\nreturn [COLOR_BLACK, black()];");
		assertEquals("[66051, 66051]", run(main));
	}

	@Test
	public void getSourceLineInIncludedFile() throws Exception {
		write("sub.leek", "\n\nfunction f() {\n\treturn getSourceLine();\n}\nfunction g() { return getSourceLine; }");
		// Prise comme valeur : la ligne de l'instruction qui l'appelle
		String main = writeMain("include('sub');\nvar h = g();\nvar m = arrayMap([1, 2], getSourceLine);\nreturn [getSourceLine(), f(), h(), m];");
		assertEquals("[4, 4, 4, [3, 3]]", run(main));
	}

	@Test
	public void getSourceFileInIncludedFile() throws Exception {
		write("lib/sub.leek", "function f() { return getSourceFile(); }\nfunction g() { return getSourceFile; }");
		// Prise comme valeur : le fichier de l'instruction qui l'appelle
		String main = writeMain("include('lib/sub');\nvar h = g();\nreturn [getSourceFile(), f(), h()];");
		String self = "\"/" + main + "\"";
		assertEquals("[" + self + ", \"/lib/sub\", " + self + "]", run(main));
	}

	@Test
	public void fileReadRawText() throws Exception {
		write("notes.txt", "ligne 1\n\tligne \"2\" \\ é 🔥");
		String main = writeMain("return fileRead('notes.txt') == 'ligne 1\\n\\tligne \"2\" \\\\ é 🔥';");
		assertEquals("true", run(main));
	}

	@Test
	public void fileReadComputedPath() throws Exception {
		write("data/a.json", "A");
		write("data/b.json", "B");
		write("top.json", "T");
		assertBothBackends("[\"A\", \"B\", \"T\", \"A\"]", "var names = ['a', 'b'];\nreturn [fileRead('data/' + names[0] + '.json'), fileRead('data/' + names[1] + '.json'), fileRead('/top' + '.json'), fileRead('data/' + names[0] + '.json')];");
	}

	@Test
	public void fileReadComputedPathRelativeToIncludedFile() throws Exception {
		write("lib/conf.leek", "function conf(name) { return fileRead(name + '.json'); }");
		write("lib/x.json", "X");
		write("x.json", "racine");
		assertBothBackends("[\"X\", \"racine\"]", "include('lib/conf');\nreturn [conf('x'), conf('../x')];");
	}

	@Test
	public void fileReadComputedPathMissingOrOutside() throws Exception {
		write("big.json", "x".repeat(70_000));
		assertBothBackends("[null, null, null, null]", "var p = 'nope';\nreturn [fileRead(p + '.json'), fileRead('../../' + p), fileRead('/../' + p), fileRead(p.substring(0, 0) + 'big.json')];");
	}

	@Test
	public void fileReadComputedPathCostsItsLength() throws Exception {
		write("data/n.txt", "x".repeat(5000));
		// Le même fichier relu, même sous une autre écriture du chemin, n'est pas repayé
		String main = writeMain("var p = 'data/n.txt';\nvar a = getOperations();\nfileRead(p);\nvar b = getOperations();\nfileRead(p);\nfileRead('./' + p);\nreturn [b - a >= 6000, getOperations() - b < 5000];");
		assertEquals("[true, true]", run(main));
	}

	@Test
	public void fileReadComputedPathsAreNormalized() throws Exception {
		write("data/n.txt", "N");
		// Trois écritures du même fichier : une seule place sur les 100, une seule recherche payée
		String main = writeMain("var a = getOperations();\nvar r = [fileRead('data/' + 'n.txt'), fileRead('./data/' + 'n.txt'), fileRead('data/x/../' + 'n.txt')];\nreturn [r, getOperations() - a < 2 * 1000];");
		assertEquals("[[\"N\", \"N\", \"N\"], true]", run(main));
	}

	@Test
	public void fileReadComputedPathsAreCapped() throws Exception {
		write("ok.txt", "ok");
		write("ok2.txt", "ok2");
		// Au-delà de 100 chemins différents, refusés sans recherche, même un fichier qui existe ; ceux déjà lus restent
		String main = writeMain("var first = fileRead('o' + 'k.txt');\nfor (var i = 0; i < 100; i++) { fileRead('nope' + i) }\nreturn [first, fileRead('o' + 'k.txt'), fileRead('o' + 'k2.txt')];");
		assertEquals("[\"ok\", \"ok\", null]", run(main));
	}

	@Test
	public void fileReadTooLarge() throws Exception {
		write("big.json", "x".repeat(70_000));
		assertTrue(compileAndCollectErrors(writeMain("return fileRead('big.json');")).contains(Error.FILE_TOO_LARGE));
	}

	@Test
	public void directIncludeModified() throws Exception {
		write("sub.leek", "function f() { return 1; }");
		String main = writeMain("include(\"sub\");\nreturn f();");

		assertEquals("1", run(main));

		write("sub.leek", "function f() { return 2; }");
		bumpMtime("sub.leek", 1000);

		assertEquals("2", run(main), "modif d'un include direct doit invalider le cache de Main");
	}

	@Test
	public void directIncludeModifiedWithEntrypointTouched() throws Exception {
		write("sub.leek", "function f() { return 1; }");
		String main = writeMain("include(\"sub\");\nreturn f();");
		assertEquals("1", run(main));

		// Comportement du daemon prod après commit f0902cb2 : invalidateFile bump
		// la mtime de l'entrypoint en plus de celle de l'include.
		long ts = System.currentTimeMillis() + 1000;
		write("sub.leek", "function f() { return 2; }");
		setMtime("sub.leek", ts);
		setMtime(mainName(main), ts);

		assertEquals("2", run(main));
	}

	/** sub n'existe pas au moment du premier scan, créé après. */
	@Test
	public void includeCreatedAfterFirstScanThenModified() throws Exception {
		String main = writeMain("include(\"sub\");\nreturn f();");
		try {
			run(main); // throw : sub introuvable
		} catch (Throwable expected) {}

		write("sub.leek", "function f() { return 42; }");
		assertEquals("42", run(main), "include nouvellement créé non détecté");

		write("sub.leek", "function f() { return 100; }");
		bumpMtime("sub.leek", 2000);
		assertEquals("100", run(main), "modif après création non détectée (cache figé sur include non-résolu)");
	}

	// =========================================================================
	// Includes transitifs : Main → A → B
	// =========================================================================

	@Test
	public void importedModuleModified() throws Exception {
		// v5 : un module importé est une dépendance du cache, comme un include
		write("mod.leek", "// @version:5\nexport function f() { return 1; }");
		String main = writeMain("// @version:5\nimport { f } from \"mod\";\nreturn f();");
		assertEquals("1", run(main, 5));

		write("mod.leek", "// @version:5\nexport function f() { return 2; }");
		bumpMtime("mod.leek", 1000);

		assertEquals("2", run(main, 5), "modif d'un module importé doit invalider le cache de Main");
	}

	@Test
	public void transitiveImportedModuleModified() throws Exception {
		write("MB.leek", "// @version:5\nexport function g() { return 7; }");
		write("MA.leek", "// @version:5\nimport { g } from \"MB\";\nexport function f() { return g(); }");
		String main = writeMain("// @version:5\nimport { f } from \"MA\";\nreturn f();");
		assertEquals("7", run(main, 5));

		write("MB.leek", "// @version:5\nexport function g() { return 9; }");
		bumpMtime("MB.leek", 1000);

		assertEquals("9", run(main, 5), "modif d'un module importé transitivement non propagée");
	}

	@Test
	public void packageModified() throws Exception {
		// `import … from "@lib"` : la racine du package déclaré par `depends` est une dépendance
		write("lib/package.leek", "// @version:5\npackage lib\nexport function f() -> integer { return 1; }");
		String main = writeMain("// @version:5\ndepends lib from \"lib\"\nimport { f } from \"@lib\";\nreturn f();");
		assertEquals("1", run(main, 5));

		write("lib/package.leek", "// @version:5\npackage lib\nexport function f() -> integer { return 2; }");
		bumpMtime("lib/package.leek", 1000);

		assertEquals("2", run(main, 5), "modif d'un package importé par @lib doit invalider le cache de Main");
	}

	@Test
	public void reexportedModuleModified() throws Exception {
		write("RB.leek", "// @version:5\nexport function g() { return 7; }");
		write("RA.leek", "// @version:5\nexport { g } from \"RB\";");
		String main = writeMain("// @version:5\nimport { g } from \"RA\";\nreturn g();");
		assertEquals("7", run(main, 5));

		write("RB.leek", "// @version:5\nexport function g() { return 9; }");
		bumpMtime("RB.leek", 1000);

		assertEquals("9", run(main, 5), "modif d'un module ré-exporté non propagée");
	}

	@Test
	public void transitiveIncludeModified() throws Exception {
		write("B.leek", "function g() { return 7; }");
		write("A.leek", "include(\"B\");\nfunction f() { return g(); }");
		String main = writeMain("include(\"A\");\nreturn f();");
		assertEquals("7", run(main));

		write("B.leek", "function g() { return 9; }");
		bumpMtime("B.leek", 1000);

		assertEquals("9", run(main), "modif d'un include transitif (B inclus par A inclus par Main) non propagée");
	}

	@Test
	public void intermediateIncludeModified() throws Exception {
		write("B.leek", "function g() { return 7; }");
		write("A.leek", "include(\"B\");\nfunction f() { return g() + 1; }");
		String main = writeMain("include(\"A\");\nreturn f();");
		assertEquals("8", run(main));

		write("A.leek", "include(\"B\");\nfunction f() { return g() + 2; }");
		bumpMtime("A.leek", 1000);

		assertEquals("9", run(main), "modif de l'intermédiaire A non propagée à Main");
	}

	// =========================================================================
	// Diamant : Main → A et Main → B, A et B → C
	// =========================================================================

	@Test
	public void diamondCommonIncludeModified() throws Exception {
		write("C.leek", "function k() { return 3; }");
		write("A.leek", "include(\"C\");\nfunction a() { return k(); }");
		write("B.leek", "include(\"C\");\nfunction b() { return k() * 2; }");
		String main = writeMain("include(\"A\");\ninclude(\"B\");\nreturn a() + b();");
		assertEquals("9", run(main));

		write("C.leek", "function k() { return 5; }");
		bumpMtime("C.leek", 1000);

		assertEquals("15", run(main), "modif d'un include partagé en diamant non propagée");
	}

	// =========================================================================
	// Multi-includes : Main → A, B, C, modifier C
	// =========================================================================

	@Test
	public void oneOfManyIncludesModified() throws Exception {
		write("A.leek", "function a() { return 1; }");
		write("B.leek", "function b() { return 2; }");
		write("C.leek", "function c() { return 3; }");
		String main = writeMain("include(\"A\");\ninclude(\"B\");\ninclude(\"C\");\nreturn a() + b() + c();");
		assertEquals("6", run(main));

		write("C.leek", "function c() { return 30; }");
		bumpMtime("C.leek", 1000);

		assertEquals("33", run(main), "modif d'un include parmi plusieurs non détectée");
	}

	// =========================================================================
	// Chaîne profonde : Main → A → B → C → D
	// =========================================================================

	@Test
	public void deepChainLeafModified() throws Exception {
		write("D.leek", "function d() { return 1; }");
		write("C.leek", "include(\"D\");\nfunction c() { return d(); }");
		write("B.leek", "include(\"C\");\nfunction b() { return c(); }");
		write("A.leek", "include(\"B\");\nfunction a() { return b(); }");
		String main = writeMain("include(\"A\");\nreturn a();");
		assertEquals("1", run(main));

		write("D.leek", "function d() { return 100; }");
		bumpMtime("D.leek", 1000);

		assertEquals("100", run(main), "modif de la feuille D (4 niveaux de profondeur) non propagée");
	}

	// =========================================================================
	// Git pull : mtimes simultanées, non-monotones
	// =========================================================================

	@Test
	public void gitPullSimultaneousMtimes() throws Exception {
		write("sub.leek", "function f() { return 1; }");
		String main = writeMain("include(\"sub\");\nreturn f();");
		assertEquals("1", run(main));

		// Simule git pull : tous les fichiers modifiés ont la même mtime exacte.
		long ts = System.currentTimeMillis() + 1000;
		write("sub.leek", "function f() { return 2; }");
		setMtime("sub.leek", ts);
		setMtime(mainName(main), ts);

		assertEquals("2", run(main), "git pull avec mtimes simultanées : modif non détectée");
	}

	@Test
	public void gitPullMtimeBackwards() throws Exception {
		write("sub.leek", "function f() { return 1; }");
		String main = writeMain("include(\"sub\");\nreturn f();");
		assertEquals("1", run(main));

		// Simule git checkout d'une ancienne révision : mtime du sub recule. Le
		// cache du Folder utilisait `<=` ce qui rendait le AIFile cached valide
		// "tant que le mtime disque ≤ celui qu'on a chargé", masquant le rollback.
		write("sub.leek", "function f() { return 2; }");
		setMtime("sub.leek", System.currentTimeMillis() - 86_400_000L); // 24h en arrière

		assertEquals("2", run(main), "git checkout vers ancien (mtime backwards) non détecté");
	}

	@Test
	public void gitPullChainModified() throws Exception {
		write("B.leek", "function g() { return 1; }");
		write("A.leek", "include(\"B\");\nfunction f() { return g(); }");
		String main = writeMain("include(\"A\");\nreturn f();");
		assertEquals("1", run(main));

		// Simule git pull qui modifie A et B en même temps avec la même mtime.
		long ts = System.currentTimeMillis() + 1000;
		write("B.leek", "function g() { return 5; }");
		write("A.leek", "include(\"B\");\nfunction f() { return g() * 2; }");
		setMtime("A.leek", ts);
		setMtime("B.leek", ts);

		assertEquals("10", run(main), "git pull modifiant A + B simultanément non détecté");
	}

	// =========================================================================
	// Ajout d'une directive include à un Main existant
	// =========================================================================

	@Test
	public void includeDirectiveAddedToExistingMain() throws Exception {
		String main = writeMain("return 1;");
		assertEquals("1", run(main));

		// L'utilisateur ajoute un include à Main et crée le sub.
		write("sub.leek", "function f() { return 42; }");
		long ts = System.currentTimeMillis() + 1000;
		write(mainName(main), "include(\"sub\");\nreturn f();");
		setMtime(mainName(main), ts);

		assertEquals("42", run(main), "ajout d'une directive include non détecté");

		// Maintenant on modifie juste le sub : le mtime de Main n'a pas bougé,
		// mais le cache doit être invalidé via la chaîne d'includes.
		write("sub.leek", "function f() { return 100; }");
		bumpMtime("sub.leek", 2000);

		assertEquals("100", run(main), "modif du sub après ajout de directive include non détectée");
	}

	// =========================================================================
	// Sous-fichiers
	// =========================================================================

	@Test
	public void subInSubFolderModified() throws Exception {
		Files.createDirectories(tmpRoot.resolve("Class"));
		write("Class/util.leek", "function u() { return 1; }");
		String main = writeMain("include(\"Class/util\");\nreturn u();");
		assertEquals("1", run(main));

		write("Class/util.leek", "function u() { return 2; }");
		bumpMtime("Class/util.leek", 1000);

		assertEquals("2", run(main), "include via sous-dossier non détecté");
	}

	// =========================================================================
	// Multi-entrypoints partageant un include
	// =========================================================================

	@Test
	public void multipleEntrypointsShareIncludeAllInvalidated() throws Exception {
		write("shared.leek", "function s() { return 1; }");
		String main1Name = "Main1_" + uniqueId;
		String main2Name = "Main2_" + uniqueId;
		write(main1Name + ".leek", "include(\"shared\");\nreturn s();");
		write(main2Name + ".leek", "include(\"shared\");\nreturn s() + 10;");

		assertEquals("1", run(main1Name));
		assertEquals("11", run(main2Name));

		write("shared.leek", "function s() { return 5; }");
		bumpMtime("shared.leek", 1000);

		assertEquals("5", run(main1Name), "Main1 doit voir la nouvelle version de shared");
		assertEquals("15", run(main2Name), "Main2 doit voir la nouvelle version de shared");
	}

	// =========================================================================
	// Cas pathologiques : cycles d'include
	// =========================================================================

	/**
	 * Inclusion circulaire A → B → A. Le compilateur LeekScript a un guard
	 * (mIncluded.contains check) qui évite la récursion infinie. On vérifie que
	 * IncludeGraph.getTransitivelyIncluded ne tourne pas en boucle non plus.
	 */
	@Test
	public void circularIncludeDoesNotHang() throws Exception {
		write("A.leek", "include(\"B\");\nfunction a() { return 1; }");
		write("B.leek", "include(\"A\");\nfunction b() { return 2; }");
		String main = writeMain("include(\"A\");\nreturn a();");

		// Doit compiler sans hang ni StackOverflow.
		try {
			run(main);
		} catch (Throwable t) {
			// Rejet du compiler acceptable, on vérifie juste l'absence de hang.
		}

		// Modifier B doit invalider le cache de Main via la chaîne A → B sans
		// hanger sur le cycle B → A.
		write("B.leek", "include(\"A\");\nfunction b() { return 99; }");
		bumpMtime("B.leek", 1000);

		try {
			run(main);
		} catch (Throwable t) {
			// idem
		}
	}

	// =========================================================================
	// Suppression et recréation d'un include
	// =========================================================================

	@Test
	public void includeDeletedThenRecreated() throws Exception {
		write("sub.leek", "function f() { return 1; }");
		String main = writeMain("include(\"sub\");\nreturn f();");
		assertEquals("1", run(main));

		// Supprimer le sub : le prochain compile doit échouer (include introuvable).
		Files.delete(tmpRoot.resolve("sub.leek"));
		try {
			run(main);
			throw new AssertionError("compile devrait échouer après suppression du sub");
		} catch (AssertionError e) {
			throw e;
		} catch (Throwable expected) {
			// attendu
		}

		// Recréer le sub avec un nouveau contenu.
		write("sub.leek", "function f() { return 99; }");
		assertEquals("99", run(main), "recréation du sub après suppression non détectée");
	}

	// =========================================================================
	// Renommage d'un sous-fichier
	// =========================================================================

	@Test
	public void includeRenamed() throws Exception {
		write("sub.leek", "function f() { return 1; }");
		String main = writeMain("include(\"sub\");\nreturn f();");
		assertEquals("1", run(main));

		// L'utilisateur renomme sub → sub2 et adapte Main.
		Files.move(tmpRoot.resolve("sub.leek"), tmpRoot.resolve("sub2.leek"));
		long ts = System.currentTimeMillis() + 1000;
		write(mainName(main), "include(\"sub2\");\nreturn f();");
		setMtime(mainName(main), ts);

		assertEquals("1", run(main), "renommage de sub en sub2 + adaptation de Main non détectés");

		// Modifier sub2 doit invalider Main.
		write("sub2.leek", "function f() { return 7; }");
		bumpMtime("sub2.leek", 2000);

		assertEquals("7", run(main), "modif de sub2 après renommage non propagée");
	}

	// =========================================================================
	// Restart simulé : aiCache vidé entre runs (SoftRef GC), .class disque
	// présent, AIFile re-construit
	// =========================================================================

	@Test
	public void simulatedWorkerRestartReusesDiskCacheCorrectly() throws Exception {
		write("sub.leek", "function f() { return 1; }");
		String main = writeMain("include(\"sub\");\nreturn f();");
		assertEquals("1", run(main));

		// Best-effort : forcer GC pour évincer la SoftRef du aiCache RAM. Au prochain
		// compile, le worker doit charger depuis le .class disque, pas re-compiler.
		// On modifie sub avant le GC pour bien tester l'invalidation post-restart.
		write("sub.leek", "function f() { return 2; }");
		bumpMtime("sub.leek", 1000);

		System.gc();
		Thread.sleep(100);
		System.gc();

		assertEquals("2", run(main), "post-restart simulé, modif du sub non détectée");
	}

	// =========================================================================
	// Modification du contenu sans changement structurel : valide-t-on que les
	// tokens ré-extraits donnent le bon graph ?
	// =========================================================================

	/**
	 * L'IncludeGraph cache le tokenStream sur l'AIFile via setTokenStream. Si le
	 * fichier change (mtime updated) mais que l'AIFile sous-jacent est réutilisé
	 * sans être rechargé, le tokenStream cached pourrait fournir l'ancien set
	 * d'includes. On vérifie que l'ajout d'une directive include (= changement
	 * d'une directive include, mais elle apparaît) est bien pris en compte.
	 */
	@Test
	public void includeDirectiveChangedInExistingFile() throws Exception {
		write("subA.leek", "function fa() { return 1; }");
		write("subB.leek", "function fb() { return 99; }");
		String main = writeMain("include(\"subA\");\nreturn fa();");
		assertEquals("1", run(main));

		// L'utilisateur change subA pour subB dans Main.
		long ts = System.currentTimeMillis() + 1000;
		write(mainName(main), "include(\"subB\");\nreturn fb();");
		setMtime(mainName(main), ts);

		assertEquals("99", run(main), "changement de cible d'include non détecté");

		// Modifier subB doit invalider Main, modifier subA ne doit PLUS l'invalider.
		write("subB.leek", "function fb() { return 7; }");
		bumpMtime("subB.leek", 2000);
		assertEquals("7", run(main), "modif de subB (nouvel include) non propagée");

		write("subA.leek", "function fa() { return 99999; }");
		bumpMtime("subA.leek", 3000);
		assertEquals("7", run(main), "modif de subA (ancien include) ne devrait PAS invalider");
	}

	// =========================================================================
	// Multi-include du même fichier (idempotence)
	// =========================================================================

	@Test
	public void sameIncludeListedTwice() throws Exception {
		write("sub.leek", "function f() { return 3; }");
		String main = writeMain("include(\"sub\");\ninclude(\"sub\");\nreturn f();");
		assertEquals("3", run(main));

		write("sub.leek", "function f() { return 5; }");
		bumpMtime("sub.leek", 1000);

		assertEquals("5", run(main), "double include du même fichier : modif non détectée");
	}

	// =========================================================================
	// Pragma version vs token cache : extractIncludes ne doit pas figer les tokens
	// à une version pré-pragma. Sinon un fichier avec `// @version:2` qui utilise
	// un keyword version-dependent (ex. AND, case-insensitive en v≤2 uniquement)
	// plante en CLOSING_PARENTHESIS_EXPECTED parce que les tokens cached en v=4
	// (file.getVersion() par défaut côté DbFileSystem) traitent AND comme identifier.
	// =========================================================================

	@Test
	public void pragmaVersion2KeywordCompiles() throws Exception {
		// Repro du crash Valoutre : "// @version:2" + AND. Sans la fix, le lexer
		// d'extractIncludes parse à v=4 (file.getVersion() par défaut), cache les
		// tokens AND-as-identifier sur l'AIFile, et IACompiler.compile les réutilise
		// après avoir résolu @version:2 → erreur de parsing au premier AND.
		String main = writeMain("// @version:2\nvar a = 1; var b = 2; if (a == 1 AND b == 2) { return 1; } else { return 0; }");
		assertEquals("1", run(main), "@version:2 + AND : tokens stale en v=4 si extractIncludes parse avant PragmaParser");
	}

	@Test
	public void pragmaVersion2InIncludeCompiles() throws Exception {
		// Même bug mais l'AND est dans un include avec son propre @version:2.
		// extractIncludes scanne TOUS les fichiers du graph (pas que l'entrypoint),
		// donc l'include se fait également cacher des tokens à la mauvaise version.
		write("sub.leek", "// @version:2\nfunction f() { var a = 1; var b = 2; if (a == 1 AND b == 2) { return 42; } return 0; }");
		String main = writeMain("// @version:2\ninclude(\"sub\");\nreturn f();");
		assertEquals("42", run(main));
	}

	@Test
	public void includeLexedInItsOwnVersionWhateverTheCachedTokens() throws Exception {
		// Une bibliothèque `@version:2` qui écrit `AND` (mot-clé insensible à la casse jusqu'à la v2),
		// incluse par une IA v4 : lexée dans sa version, comme le fait le graphe des includes, même si
		// le fichier porte déjà des jetons d'une autre version (laissés par un includer passé avant)
		write("Lib_" + uniqueId + ".leek", "// @version:2\nfunction f() { var a = 1; var b = 2; if (a == 1 AND b == 2) { return 42; } return 0; }");
		String main = writeMain("include(\"Lib_" + uniqueId + "\");\nreturn f();");
		var lib = fs.getRoot(0).resolve("Lib_" + uniqueId);
		lib.setTokenStream(new LexicalParser(lib, 4).parse(e -> {}));
		assertEquals("42", run(main));
		assertEquals(2, lib.getTokenStream().getVersion());
	}

	@Test
	public void pragmaVersion2WithModification() throws Exception {
		// Une fois la fix appliquée, les tokens cachés sont à la bonne version.
		// On vérifie qu'une modification (mtime bumped) recompile bien et que les
		// nouveaux tokens sont aussi cachés à la bonne version.
		String main = writeMain("// @version:2\nreturn 1;");
		assertEquals("1", run(main));

		write(mainName(main), "// @version:2\nvar a = 1; if (a == 1 AND true) { return 7; } return 0;");
		bumpMtime(mainName(main), 1000);
		assertEquals("7", run(main));
	}

	// =========================================================================
	// Reporting d'erreurs à travers la frontière d'include : les LeekCompilerException
	// levées dans firstPass/secondPass d'un include étaient silencieusement avalées,
	// l'utilisateur ne voyait qu'un UNKNOWN_VARIABLE_OR_FUNCTION trompeur en aval.
	// =========================================================================

	@Test
	public void duplicateFunctionInIncludeReportsErrorFromInclude() throws Exception {
		write("lib.leek",
			"function f() { return 1; }\n" +
			"function dup() { return 2; }\n" +
			"function dup() { return 3; }\n" +
			"function g() { return 4; }\n");
		String main = writeMain("include(\"lib\");\nreturn f() + g();");

		var errors = compileAndCollectErrors(main);
		assertTrue(errors.contains(Error.FUNCTION_NAME_UNAVAILABLE), "got: " + errors);
	}

	@Test
	public void duplicateClassInIncludeReportsErrorFromInclude() throws Exception {
		write("lib.leek", "class Foo {}\nclass Foo {}\n");
		String main = writeMain("include(\"lib\");\nreturn 0;");

		var errors = compileAndCollectErrors(main);
		assertTrue(errors.contains(Error.VARIABLE_NAME_UNAVAILABLE), "got: " + errors);
	}

	@Test
	public void errorInDeepIncludeChainStillReported() throws Exception {
		// Main → A → B : un doublon dans B doit remonter jusqu'à Main.
		write("B.leek",
			"function dup() { return 1; }\n" +
			"function dup() { return 2; }\n");
		write("A.leek", "include(\"B\");\nfunction h() { return 0; }");
		String main = writeMain("include(\"A\");\nreturn h();");

		var errors = compileAndCollectErrors(main);
		assertTrue(errors.contains(Error.FUNCTION_NAME_UNAVAILABLE), "got: " + errors);
	}

	// =========================================================================
	// Éviction du cache de fichiers pendant une compilation : la dédup d'include
	// (mIncluded/mIncludedFirstPass) se fait par référence d'AIFile. Si le cache
	// du FileSystem évince un fichier au milieu de la compilation, le résoudre à
	// nouveau fabrique une DEUXIÈME instance pour le même chemin, la dédup rate,
	// et le fichier est parsé deux fois → sa classe est déclarée deux fois.
	// =========================================================================

	@Test
	public void evictedIncludeIsNotParsedTwice() throws Exception {
		// Les fichiers sont dans un sous-dossier : les Folder du worker sont
		// recréés à chaque resolve (getFolderTimestamp = Long.MAX_VALUE), donc
		// leur cache interne ne rattrape pas l'éviction, contrairement à la racine.
		write("lib/C.leek", "class Foo { }");
		write("lib/A.leek", "include(\"C\");\nfunction a() { return 1; }");
		write("lib/B.leek", "include(\"C\");\nfunction b() { return 2; }");
		String main = writeMain("include(\"lib/A\");\ninclude(\"lib/B\");\nreturn a() + b();");

		fs.maxCachedFiles = 1; // C est évincé entre l'include par A et celui par B

		var errors = compileAndCollectErrors(main);
		assertFalse(errors.contains(Error.VARIABLE_NAME_UNAVAILABLE),
				"un include évincé du cache ne doit pas redéclarer sa classe, got: " + errors);
		// Et dans l'autre sens : une dédup trop large avalerait le second include
		// sans lever d'erreur de déclaration. On vérifie que tout est bien inclus.
		assertEquals(0, errors.size(), "got: " + errors);
		assertEquals("3", run(main));
	}

	@Test
	public void sameFileNameInTwoFoldersBothIncluded() throws Exception {
		// Deux fichiers de même nom de feuille dans deux dossiers : la dédup
		// d'include doit les distinguer, y compris quand le FileSystem ne met
		// que le nom de feuille dans AIFile.path (NativeFileSystem).
		write("a/utils.leek", "function ua() { return 1; }");
		write("b/utils.leek", "function ub() { return 2; }");
		String main = writeMain("include(\"a/utils\");\ninclude(\"b/utils\");\nreturn ua() + ub();");

		var errors = compileAndCollectErrors(main);
		assertEquals(0, errors.size(), "got: " + errors);
		assertEquals("3", run(main));
	}

	@Test
	public void cleanIncludeProducesNoSpuriousErrors() throws Exception {
		write("lib.leek", "function f() { return 1; }\nfunction g() { return 2; }\n");
		String main = writeMain("include(\"lib\");\nreturn f() + g();");

		var errors = compileAndCollectErrors(main);
		assertEquals(0, errors.size(), "got: " + errors);
		assertEquals("3", run(main));
	}

	@Test
	public void globalInIncludeUsedInMainNoFalseUnusedWarning() throws Exception {
		write("util.leek", "global EPSILON = 0.000000001;\n");
		String main = writeMain("// @strict\ninclude(\"util\");\nreturn (0.5 < EPSILON) ? 1 : 0;");
		assertFalse(compileAndCollectErrors(main).contains(Error.UNUSED_VARIABLE), "false UNUSED_VARIABLE for global used in main");
	}

	@Test
	public void globalInIncludeUsedInFunctionNoFalseUnusedWarning() throws Exception {
		write("util.leek", "global EPSILON = 0.000000001;\n");
		String main = writeMain("// @strict\ninclude(\"util\");\nfunction isNear(x) { return x < EPSILON; }\nreturn isNear(0.5) ? 1 : 0;");
		assertFalse(compileAndCollectErrors(main).contains(Error.UNUSED_VARIABLE), "false UNUSED_VARIABLE for global used in function");
	}

	@Test
	public void globalInIncludeUsedOnlyInIncludedFileFunction() throws Exception {
		write("util.leek", "global EPSILON = 0.000000001;\nfunction isNear(x) { return x < EPSILON; }\n");
		String main = writeMain("// @strict\ninclude(\"util\");\nreturn isNear(0.5) ? 1 : 0;");
		assertFalse(compileAndCollectErrors(main).contains(Error.UNUSED_VARIABLE), "false UNUSED_VARIABLE for global used in included function");
	}

	@Test
	public void unusedGlobalInIncludeGeneratesWarning() throws Exception {
		write("util.leek", "global EPSILON = 0.000000001;\n");
		String main = writeMain("// @strict\ninclude(\"util\");\nreturn 0;");
		assertTrue(compileAndCollectErrors(main).contains(Error.UNUSED_VARIABLE), "expected UNUSED_VARIABLE for unused global in included file");
	}

	@Test
	public void unusedGlobalInEntrypointGeneratesWarning() throws Exception {
		String main = writeMain("// @strict\nglobal EPSILON = 0.000000001;\nreturn 0;");
		assertTrue(compileAndCollectErrors(main).contains(Error.UNUSED_VARIABLE), "expected UNUSED_VARIABLE for unused global in entrypoint");
	}

	@Test
	public void unusedFunctionInEntrypointGeneratesWarning() throws Exception {
		String main = writeMain("// @strict\nfunction helper() { return 42; }\nreturn 0;");
		assertTrue(compileAndCollectErrors(main).contains(Error.UNUSED_FUNCTION), "expected UNUSED_FUNCTION for unused function in entrypoint");
	}

	@Test
	public void unusedFunctionInIncludeGeneratesWarning() throws Exception {
		write("util.leek", "function helper() { return 42; }\n");
		String main = writeMain("// @strict\ninclude(\"util\");\nreturn 0;");
		assertTrue(compileAndCollectErrors(main).contains(Error.UNUSED_FUNCTION), "expected UNUSED_FUNCTION for unused function in included file");
	}

	@Test
	public void globalInTransitiveIncludeUsedInIntermediateFile() throws Exception {
		write("util.leek", "global EPSILON = 0.000000001;\n");
		write("combat.leek", "include(\"util\");\nfunction isNear(x) { return x < EPSILON; }\n");
		String main = writeMain("// @strict\ninclude(\"combat\");\nreturn isNear(0.5) ? 1 : 0;");
		assertFalse(compileAndCollectErrors(main).contains(Error.UNUSED_VARIABLE), "false UNUSED_VARIABLE in transitive include");
	}

	@Test
	public void globalUsedInClassMethodOfIncludedFile() throws Exception {
		write("util.leek", "global EPSILON = 0.000000001;\n");
		write("multi-function.leek",
			"include(\"util\");\n" +
			"class MultiFunction {\n" +
			"  private real val\n" +
			"  public constructor(real v) { this.val = v }\n" +
			"  public boolean isNear(real x) { return abs(this.val - x) < EPSILON }\n" +
			"}\n");
		String main = writeMain(
			"// @strict\n" +
			"include(\"util\");\n" +
			"include(\"multi-function\");\n" +
			"var mf = new MultiFunction(1.0)\n" +
			"return mf.isNear(1.0) ? 1 : 0;");
		assertFalse(compileAndCollectErrors(main).contains(Error.UNUSED_VARIABLE),
			"false UNUSED_VARIABLE for global used in class method of included file");
	}

	// =========================================================================
	// Déduplication multi-entrypoints : analyzeWithIncludes
	// =========================================================================

	@Test
	public void unusedFunctionInSharedInclude_usedInOneEntrypoint_noWarning() throws Exception {
		// shared.leek définit helper(). main1 l'utilise, main2 non.
		// → pas de UNUSED_FUNCTION car utilisé dans au moins un entrypoint.
		write("shared.leek", "function helper() { return 42; }\n");
		write("Main1_" + uniqueId + ".leek", "// @version:4\n// @strict\ninclude(\"shared\");\nreturn helper();");
		write("Main2_" + uniqueId + ".leek", "// @version:4\n// @strict\ninclude(\"shared\");\nreturn 0;");

		var shared = fs.getRoot(0).resolve("shared");
		var result = IACompiler.analyzeWithIncludes(shared);

		assertFalse(collectErrors(result.merged).contains(Error.UNUSED_FUNCTION),
			"helper() utilisé dans Main1 → pas de UNUSED_FUNCTION");
	}

	@Test
	public void unusedFunctionInSharedInclude_unusedInAllEntrypoints_warning() throws Exception {
		// shared.leek définit helper(). Ni main1 ni main2 ne l'utilisent.
		// → UNUSED_FUNCTION doit apparaître (intersection = présent dans tous).
		write("shared.leek", "function helper() { return 42; }\n");
		write("Main1_" + uniqueId + ".leek", "// @version:4\n// @strict\ninclude(\"shared\");\nreturn 0;");
		write("Main2_" + uniqueId + ".leek", "// @version:4\n// @strict\ninclude(\"shared\");\nreturn 0;");

		var shared = fs.getRoot(0).resolve("shared");
		var result = IACompiler.analyzeWithIncludes(shared);

		assertTrue(collectErrors(result.merged).contains(Error.UNUSED_FUNCTION),
			"helper() inutilisé dans tous les entrypoints → UNUSED_FUNCTION attendu");
	}

	@Test
	public void syntaxErrorInSharedInclude_deduplicatedAcrossEntrypoints() throws Exception {
		// shared.leek a une vraie erreur de syntaxe (variable inconnue).
		// Deux entrypoints l'incluent → l'erreur doit apparaître UNE seule fois.
		write("shared.leek", "function bad() { return unknown_var; }\n");
		write("Main1_" + uniqueId + ".leek", "// @version:4\ninclude(\"shared\");\nreturn bad();");
		write("Main2_" + uniqueId + ".leek", "// @version:4\ninclude(\"shared\");\nreturn bad();");

		var shared = fs.getRoot(0).resolve("shared");
		var result = IACompiler.analyzeWithIncludes(shared);

		var errors = collectErrors(result.merged);
		long count = errors.stream().filter(e -> e == Error.UNKNOWN_VARIABLE_OR_FUNCTION).count();
		assertEquals(1, count, "l'erreur dans shared.leek doit apparaître une seule fois après déduplication");
	}

	@Test
	public void siblingsAreNotCompiledWithoutUnusedWarningInSharedFiles() throws Exception {
		// Les frères ne servent qu'à l'intersection des UNUSED_* de la compilation principale : sans
		// aucun de ces avertissements dans les fichiers partagés, ils ne peuvent rien changer.
		write("shared.leek", "function s() { return 1; }\n");
		write("Main1_" + uniqueId + ".leek", "// @version:4\n// @strict\ninclude(\"shared\");\nreturn s();");
		write("Main2_" + uniqueId + ".leek", "// @version:4\n// @strict\ninclude(\"shared\");\nvar inutilisee = 1;\nreturn s();");

		var main1 = fs.getRoot(0).resolve("Main1_" + uniqueId);
		var result = IACompiler.analyzeWithIncludes(main1);

		assertEquals(1, result.perEntrypoint.size(), "aucun UNUSED_* dans shared : Main2 n'est pas compilé");
		assertTrue(result.merged.success);
		assertTrue(result.merged.includedAIs.stream().anyMatch(f -> f.getPath().equals("shared")));
	}

	@Test
	public void unusedInTransitiveInclude_siblingIsCompiled() throws Exception {
		// L'avertissement est dans un fichier inclus par un include : le frère qui inclut ce
		// fichier (directement) compte quand même.
		write("leaf.leek", "function s() { return 1; }\nfunction t() { return 2; }\n");
		write("mid.leek", "include(\"leaf\");\nfunction m() { return s(); }\n");
		write("Main1_" + uniqueId + ".leek", "// @version:4\n// @strict\ninclude(\"mid\");\nreturn m();");
		write("Main2_" + uniqueId + ".leek", "// @version:4\n// @strict\ninclude(\"leaf\");\nreturn s() + t();");

		var main1 = fs.getRoot(0).resolve("Main1_" + uniqueId);
		var result = IACompiler.analyzeWithIncludes(main1);

		assertEquals(2, result.perEntrypoint.size(), "Main2 inclut leaf, où Main1 signale t()");
		assertFalse(collectErrors(result.merged).contains(Error.UNUSED_FUNCTION));
	}

	@Test
	public void nonStrictSiblingIsNotCompiled() throws Exception {
		// Une compilation non stricte n'émet aucun UNUSED_* et ne compte pas dans le dénominateur
		write("shared.leek", "function s() { return 1; }\nfunction t() { return 2; }\n");
		write("Main1_" + uniqueId + ".leek", "// @version:4\n// @strict\ninclude(\"shared\");\nreturn s();");
		write("Main2_" + uniqueId + ".leek", "// @version:4\ninclude(\"shared\");\nreturn s() + t();");

		var main1 = fs.getRoot(0).resolve("Main1_" + uniqueId);
		var result = IACompiler.analyzeWithIncludes(main1);

		assertEquals(1, result.perEntrypoint.size());
		assertTrue(collectErrors(result.merged).contains(Error.UNUSED_FUNCTION), "comme avant : Main2 non strict ne retire rien");
	}

	@Test
	public void siblingsOfManyIncludes_folderListedOnce() throws Exception {
		// Une IA qui inclut beaucoup de fichiers : chercher les entrypoints frères ne relit pas le
		// dossier une fois par include (une sauvegarde de grosse IA coûtait des secondes).
		var main = new StringBuilder("// @version:4\n");
		for (int i = 0; i < 20; i++) {
			write("lib" + i + ".leek", "function f" + i + "() { return " + i + "; }\n");
			main.append("include(\"lib").append(i).append("\");\n");
		}
		write("Main1_" + uniqueId + ".leek", main + "return f0();");
		write("Main2_" + uniqueId + ".leek", "// @version:4\ninclude(\"lib7\");\nreturn f7();");

		var main1 = fs.getRoot(0).resolve("Main1_" + uniqueId);
		fs.listings = 0;
		var result = IACompiler.analyzeWithIncludes(main1);

		assertTrue(fs.listings <= 2, "dossier listé " + fs.listings + " fois");
		assertEquals(1, result.perEntrypoint.size(), "Main1 non strict : aucun frère à compiler");
	}

	@Test
	public void includedByManyEntrypoints_onlyTheMostRecentAreCompiled() throws Exception {
		// Une bibliothèque incluse par beaucoup d'IA : seules les plus récemment modifiées sont compilées
		// avec elle, et l'intersection des UNUSED_* n'ayant pas tous ses includers, elle n'en rend aucun
		// (Main1, sautée, est peut-être celle qui utilise la fonction).
		write("shared.leek", "function helper() { return 42; }\nreturn unknown_var;\n");
		int count = IACompiler.MAX_OTHER_ENTRYPOINTS + 2;
		long base = System.currentTimeMillis() - 100_000;
		for (int i = 0; i < count; i++) {
			write("Main" + i + "_" + uniqueId + ".leek", "// @version:4\n// @strict\ninclude(\"shared\");\nreturn 0;");
			setMtime("Main" + i + "_" + uniqueId + ".leek", base + i * 1000);
		}

		// La plus ancienne est équipée : elle combat, elle passe avant les autres
		fs.equipped.add("Main0_" + uniqueId);

		var shared = fs.getRoot(0).resolve("shared");
		var result = IACompiler.analyzeWithIncludes(shared);

		var compiled = result.perEntrypoint.keySet().stream().map(f -> f.getPath()).toList();
		assertEquals(IACompiler.MAX_OTHER_ENTRYPOINTS, compiled.size());
		assertEquals("Main0_" + uniqueId, compiled.get(0), "l'équipée d'abord");
		assertEquals("Main" + (count - 1) + "_" + uniqueId, compiled.get(1), "puis la plus récente");
		assertFalse(compiled.contains("Main1_" + uniqueId));
		assertFalse(compiled.contains("Main2_" + uniqueId));
		var errors = collectErrors(result.merged);
		assertFalse(errors.contains(Error.UNUSED_FUNCTION), "dénominateur incomplet : pas d'UNUSED_*");
		assertTrue(errors.contains(Error.UNKNOWN_VARIABLE_OR_FUNCTION), "les autres problèmes restent");
	}

	@Test
	public void manySiblings_capped_ownUnusedWarningsKept() throws Exception {
		// Fichier racine : ses frères sont plafonnés aussi. Les UNUSED_* des fichiers qu'un frère sauté
		// inclut ne sont plus rendus, ceux de son propre code (qu'aucun frère ne lit) restent.
		write("shared.leek", "function helper() { return 42; }\n");
		int count = IACompiler.MAX_OTHER_ENTRYPOINTS + 3;
		for (int i = 0; i < count; i++) {
			write("Sib" + i + "_" + uniqueId + ".leek", "// @version:4\n// @strict\ninclude(\"shared\");\nreturn 0;");
		}
		String main = writeMain("// @version:4\n// @strict\ninclude(\"shared\");\nvar inutilisee = 1;\nreturn 0;");

		var result = IACompiler.analyzeWithIncludes(fs.getRoot(0).resolve(main));

		assertEquals(1 + IACompiler.MAX_OTHER_ENTRYPOINTS, result.perEntrypoint.size());
		var unused = new ArrayList<String>();
		for (var problem : result.merged.informations) {
			int ordinal = problem.get(6).intValue();
			if (ordinal == Error.UNUSED_FUNCTION.ordinal() || ordinal == Error.UNUSED_VARIABLE.ordinal()) unused.add(problem.get(1).stringValue());
		}
		assertEquals(List.of(main), unused, "inutilisee reste signalée, helper() (dans shared) non");
	}

	@Test
	public void ownUnusedWarningsKeptWhenSiblingsAreCompiled() throws Exception {
		// Le programme figure dans ses propres includedAIs : il ne doit compter qu'une fois au dénominateur
		write("shared.leek", "function helper() { return 42; }\n");
		write("Sib_" + uniqueId + ".leek", "// @version:4\n// @strict\ninclude(\"shared\");\nreturn helper();");
		String main = writeMain("// @version:4\n// @strict\ninclude(\"shared\");\nvar inutilisee = 1;\nreturn 0;");

		var result = IACompiler.analyzeWithIncludes(fs.getRoot(0).resolve(main));

		assertEquals(2, result.perEntrypoint.size());
		var errors = collectErrors(result.merged);
		assertTrue(errors.contains(Error.UNUSED_VARIABLE), "inutilisee, dans le code du programme analysé");
		assertFalse(errors.contains(Error.UNUSED_FUNCTION), "helper() est utilisée par le frère");
	}

	@Test
	public void requestDeadlinePassed_othersNotCompiled() throws Exception {
		// Une requête qui borne ses analyses (withDeadline) : passé l'échéance, aucun includer n'est commencé
		write("shared.leek", "function helper() { return 42; }\n");
		write("Main1_" + uniqueId + ".leek", "// @version:4\n// @strict\ninclude(\"shared\");\nreturn 0;");
		write("Main2_" + uniqueId + ".leek", "// @version:4\n// @strict\ninclude(\"shared\");\nreturn 0;");
		var shared = fs.getRoot(0).resolve("shared");

		var result = IACompiler.withDeadline(System.currentTimeMillis() - 1, () -> IACompiler.analyzeWithIncludes(shared));

		assertTrue(result.perEntrypoint.isEmpty());
		assertFalse(collectErrors(result.merged).contains(Error.UNUSED_FUNCTION), "aucun includer lu : pas d'UNUSED_*");
		assertEquals(2, IACompiler.analyzeWithIncludes(shared).perEntrypoint.size(), "échéance levée après la requête");
	}

	@Test
	public void compilationLockIsPerOwner() throws Exception {
		write("a.leek", "return 1;");
		write("b.leek", "return 2;");
		var a = fs.getRoot(0).resolve("a");
		var b = fs.getRoot(0).resolve("b");
		var other = new AIFile("a", "return 1;", 0, INCLUDE_VERSION, new Folder(1, fs), 1, 1, false);
		assertTrue(IACompiler.lock(a) == IACompiler.lock(b), "un propriétaire : un verrou");
		for (int owner = 2; owner < 600; owner++) {
			var file = new AIFile("a", "return 1;", 0, INCLUDE_VERSION, new Folder(owner, fs), owner, owner, false);
			assertFalse(IACompiler.lock(file) == IACompiler.lock(a), "propriétaire " + owner + " : verrou à part");
		}
		assertFalse(IACompiler.lock(other) == IACompiler.lock(a));
	}

	@Test
	public void selfEntrypoint_analyzeWithIncludes_sameAsDirectAnalyze() throws Exception {
		// Fichier sans includer : analyzeWithIncludes doit se comporter
		// comme une analyse directe et retourner l'erreur normalement.
		String main = writeMain("// @strict\nfunction unused() { return 1; }\nreturn 0;");
		var file = fs.getRoot(0).resolve(main);
		var result = IACompiler.analyzeWithIncludes(file);

		assertTrue(collectErrors(result.merged).contains(Error.UNUSED_FUNCTION),
			"entrypoint seul : UNUSED_FUNCTION attendu");
		assertEquals(1, result.perEntrypoint.size(), "un seul entrypoint");
		assertTrue(result.perEntrypoint.containsKey(file), "l'entrypoint doit être le fichier lui-même");
	}

	@Test
	public void siblingEntrypoint_errorsDoNotLeakIntoAnalyzedEntrypoint() throws Exception {
		// Deux IA racines indépendantes partagent un utilitaire, et déclarent chacune un
		// global de même nom dans un fichier qui lui est propre. Analyser l'une compilait
		// aussi l'autre (frère partageant un include) et fusionnait TOUS ses problèmes :
		// le joueur voyait, sur l'IA ouverte, un faux doublon signalé dans un fichier
		// absent de ses propres include.
		// onlyB, utilisée par EntryB seul : inutilisée dans la compilation d'EntryA, elle fait
		// compiler le frère pour l'intersection des UNUSED_*.
		write("sharedUtil.leek", "function su() { return 1; }\nfunction onlyB() { return 2; }\n");
		// LibB n'appartient qu'à EntryB et contient une vraie erreur.
		write("LibB_" + uniqueId + ".leek", "function libB() { return variableQuiNexistePas_" + uniqueId + "; }\n");
		write("EntryA_" + uniqueId + ".leek", "// @version:4\n// @strict\ninclude(\"sharedUtil\");\nreturn su();");
		write("EntryB_" + uniqueId + ".leek", "// @version:4\n// @strict\ninclude(\"sharedUtil\");\ninclude(\"LibB_" + uniqueId + "\");\nreturn su() + onlyB() + libB();");

		var entryA = fs.getRoot(0).resolve("EntryA_" + uniqueId);
		var result = IACompiler.analyzeWithIncludes(entryA);

		assertTrue(result.perEntrypoint.size() > 1, "EntryA + EntryB frères partageant sharedUtil");
		for (var node : result.merged.informations) {
			assertFalse(node.get(1).stringValue().startsWith("LibB_"),
				"aucun problème d'un fichier propre au frère ne doit remonter : " + node);
		}
		assertFalse(collectErrors(result.merged).contains(Error.UNKNOWN_VARIABLE_OR_FUNCTION),
			"l'erreur de LibB appartient à EntryB seul, elle ne doit pas apparaître sur EntryA");
	}

	@Test
	public void includeDeclaringVersion_mismatchedIncluderErrorsDoNotLeakIntoIncludedFile() throws Exception {
		// Un fichier `@version:4` à syntaxe objet, inclus par une IA moderne (LS4) ET par une
		// vieille IA `@version:1`. Un include est compilé dans la version de son includer :
		// l'IA LS1 lit donc le fichier avec la grammaire LS1 (`class` inconnu, `new` refusé...).
		// Ces erreurs sont les siennes ; elles ne doivent pas s'afficher sur le fichier inclus,
		// dont la vue fusionnait jusqu'ici tous les includers.
		write("Lib_" + uniqueId + ".leek", "// @version:4\nclass Foo { x = 1; }\nfunction lib() { return new Foo(); }\n");
		write("Modern_" + uniqueId + ".leek", "// @version:4\ninclude(\"Lib_" + uniqueId + "\");\nreturn lib();");
		write("Legacy_" + uniqueId + ".leek", "// @version:1\ninclude(\"Lib_" + uniqueId + "\");\nreturn lib();");

		var lib = fs.getRoot(0).resolve("Lib_" + uniqueId);
		var result = IACompiler.analyzeWithIncludes(lib);

		assertEquals(2, result.perEntrypoint.size(), "les deux includers sont compilés");
		var legacy = result.perEntrypoint.entrySet().stream()
			.filter(e -> e.getKey().getPath().startsWith("Legacy_")).findFirst().orElseThrow();
		assertEquals(1, legacy.getKey().getVersion());
		assertFalse(legacy.getValue().success, "l'IA LS1 reste compilée, et invalide, pour l'état de l'arbre");
		assertTrue(result.merged.success, "la vue du fichier inclus ignore l'includer LS1 : " + result.merged.informations);
		assertTrue(result.merged.informations.valueStream().noneMatch(p -> p.get(0).intValue() == 0), "aucune erreur");
	}

	@Test
	public void includeDeclaringVersion_onlyMismatchedIncluders_keepsTheirErrors() throws Exception {
		// Sans aucun includer de la version déclarée, le fichier n'est jamais compilé dans
		// cette version : on montre les erreurs de ses vrais includers plutôt que rien.
		write("Lib_" + uniqueId + ".leek", "// @version:4\nclass Foo { x = 1; }\nfunction lib() { return new Foo(); }\n");
		write("Legacy_" + uniqueId + ".leek", "// @version:1\ninclude(\"Lib_" + uniqueId + "\");\nreturn lib();");

		var lib = fs.getRoot(0).resolve("Lib_" + uniqueId);
		var result = IACompiler.analyzeWithIncludes(lib);

		assertEquals(1, result.perEntrypoint.size());
		assertFalse(result.merged.success);
		assertTrue(result.merged.informations.valueStream().anyMatch(p -> p.get(0).intValue() == 0 && p.get(1).stringValue().startsWith("Lib_")),
			"les erreurs de la lecture LS1 restent visibles sur la lib : " + result.merged.informations);
	}

	@Test
	public void includeDeclaringVersion_otherVersionIncluderThatCompiles_isKept() throws Exception {
		// Une lib `@version:4` à la syntaxe sage est lue sans erreur par une IA v3 : cette
		// lecture est légitime, elle compte pour l'intersection des UNUSED_* (helper() n'est
		// utilisé QUE par l'IA v3 : pas de faux avertissement) et ses problèmes remontent.
		write("Lib_" + uniqueId + ".leek", "// @version:4\nfunction helper() { return 1; }\nfunction other() { return 2; }\n");
		write("Modern_" + uniqueId + ".leek", "// @version:4\n// @strict\ninclude(\"Lib_" + uniqueId + "\");\nreturn other();");
		write("Older_" + uniqueId + ".leek", "// @version:3\n// @strict\ninclude(\"Lib_" + uniqueId + "\");\nreturn helper() + other();");

		var lib = fs.getRoot(0).resolve("Lib_" + uniqueId);
		var result = IACompiler.analyzeWithIncludes(lib);

		assertEquals(2, result.perEntrypoint.size());
		assertTrue(result.perEntrypoint.values().stream().allMatch(r -> r.success), "les deux includers compilent");
		assertFalse(collectErrors(result.merged).contains(Error.UNUSED_FUNCTION),
			"helper() est utilisé par l'IA v3, qui doit compter : " + result.merged.informations);
	}

	@Test
	public void includeDeclaringOlderVersion_brokenLegacyIncluderIsDropped_whenAModernOneCompiles() throws Exception {
		// Lib `@version:3` (posé quand 3 était la dernière version) incluse par un main sans
		// pragma (donc LATEST, qui la compile très bien) et par une vieille IA `@version:1`
		// qui échoue : aucun includer n'a exactement la version déclarée, mais le bruit LS1
		// doit quand même disparaître de la vue de la lib.
		write("Lib_" + uniqueId + ".leek", "// @version:3\nclass Foo { x = 1; }\nfunction lib() { return new Foo(); }\n");
		write("Main_" + uniqueId + ".leek", "// @version:4\ninclude(\"Lib_" + uniqueId + "\");\nreturn lib();");
		write("Legacy_" + uniqueId + ".leek", "// @version:1\ninclude(\"Lib_" + uniqueId + "\");\nreturn lib();");

		var lib = fs.getRoot(0).resolve("Lib_" + uniqueId);
		var result = IACompiler.analyzeWithIncludes(lib);

		assertEquals(2, result.perEntrypoint.size());
		assertTrue(result.merged.success, "seule la lecture du main moderne compte : " + result.merged.informations);
	}

	@Test
	public void declaredVersion_followsApplyRules_withoutSideEffects() {
		var file = new AIFile("p", "// @version:abc\n// @version:2\nreturn 1;", 0, LeekScript.MAX_VERSION, 0, false);
		assertEquals(2, leekscript.compiler.PragmaParser.declaredVersion(file), "valeur invalide ignorée, le pragma valide suivant compte");
		assertEquals(0, file.getErrors().size(), "aucune erreur ajoutée");
		assertEquals(LeekScript.MAX_VERSION, file.getVersion(), "version du fichier inchangée");
		assertEquals(null, leekscript.compiler.PragmaParser.declaredVersion(new AIFile("p", "return 1;", 0, 4, 0, false)));
		assertEquals(null, leekscript.compiler.PragmaParser.declaredVersion(new AIFile("p", "// @version:99\nreturn 1;", 0, 4, 0, false)));
	}

	@Test
	public void includeWithoutPragma_keepsUnionOfAllIncluders() throws Exception {
		// Sans pragma, le fichier n'a pas de version propre : chaque includer est une lecture
		// légitime et l'union des problèmes est conservée (comportement historique).
		write("Lib_" + uniqueId + ".leek", "class Foo { x = 1; }\nfunction lib() { return new Foo(); }\n");
		write("Modern_" + uniqueId + ".leek", "// @version:4\ninclude(\"Lib_" + uniqueId + "\");\nreturn lib();");
		write("Legacy_" + uniqueId + ".leek", "// @version:1\ninclude(\"Lib_" + uniqueId + "\");\nreturn lib();");

		var lib = fs.getRoot(0).resolve("Lib_" + uniqueId);
		var result = IACompiler.analyzeWithIncludes(lib);

		assertEquals(2, result.perEntrypoint.size());
		assertFalse(result.merged.success, "l'includer LS1 compte toujours pour un fichier sans version déclarée");
	}

	@Test
	public void equippedFile_isAnalyzedAsItsOwnRoot_evenWhenIncluded() throws Exception {
		// Un fichier équipé sur un poireau est compilé seul par le worker : sa validité vient
		// de sa propre compilation, pas de la lecture qu'en fait une vieille IA LS1 qui l'inclut.
		write("Equipped_" + uniqueId + ".leek", "class Foo { x = 1; }\nreturn new Foo();\n");
		write("Legacy_" + uniqueId + ".leek", "// @version:1\ninclude(\"Equipped_" + uniqueId + "\");\nreturn 1;");
		var file = fs.getRoot(0).resolve("Equipped_" + uniqueId);

		// Non équipé et sans pragma : seule lecture = l'IA LS1, ses erreurs remontent.
		var before = IACompiler.analyzeWithIncludes(file);
		assertFalse(before.perEntrypoint.containsKey(file));
		assertFalse(before.merged.success);

		fs.equipped.add("Equipped_" + uniqueId);
		var result = IACompiler.analyzeWithIncludes(file);
		assertTrue(result.perEntrypoint.containsKey(file), "compilé comme racine");
		assertEquals(2, result.perEntrypoint.size(), "l'IA LS1 est compilée aussi, en frère");
		assertTrue(result.merged.success, "sa propre compilation fait foi : " + result.merged.informations);
		var legacy = result.perEntrypoint.entrySet().stream()
			.filter(e -> e.getKey().getPath().startsWith("Legacy_")).findFirst().orElseThrow();
		assertFalse(legacy.getValue().success, "l'IA LS1 garde son propre verdict");
	}

	@Test
	public void equippedFile_includerCountsForUnusedIntersection() throws Exception {
		// helper() n'est pas utilisé par le fichier équipé lui-même, mais par l'IA qui l'inclut :
		// cet includer compte dans l'intersection des UNUSED_*, pas de faux avertissement.
		write("Equipped_" + uniqueId + ".leek", "// @strict\nfunction helper() { return 1; }\nreturn 0;\n");
		write("User_" + uniqueId + ".leek", "// @strict\ninclude(\"Equipped_" + uniqueId + "\");\nreturn helper();");
		fs.equipped.add("Equipped_" + uniqueId);

		var file = fs.getRoot(0).resolve("Equipped_" + uniqueId);
		var alone = new IACompiler().analyze(file);
		assertTrue(collectErrors(alone).contains(Error.UNUSED_FUNCTION), "seul, helper() est bien inutilisé");

		var result = IACompiler.analyzeWithIncludes(file);
		assertTrue(result.perEntrypoint.containsKey(file));
		assertFalse(collectErrors(result.merged).contains(Error.UNUSED_FUNCTION),
			"helper() est utilisé par l'IA qui l'inclut : " + result.merged.informations);
	}

	// =========================================================================
	// Survol et références de l'éditeur : jetons lexés par le graphe ≠ analysés
	// =========================================================================

	@Test
	public void lexedByTheIncludeGraph_isNotAnalyzed() throws Exception {
		// Le graphe des includes lexe et garde les jetons des fichiers qu'aucune compilation n'a
		// encore lus. Ces jetons ne portent aucune expression : le survol d'un appel à une fonction
		// d'un fichier inclus n'y trouve pas sa définition, il faut d'abord analyser le fichier.
		String lib = "Lib_" + uniqueId;
		write(lib + ".leek", "function maFonction() {\n\treturn 1;\n}\n");
		String main = writeMain("include(\"" + lib + "\");\nmaFonction();\n");
		var file = fs.getRoot(0).resolve(main);
		var libFile = fs.getRoot(0).resolve(lib);

		fs.getIncluders(libFile);
		assertTrue(file.hasBeenParsed(), "le graphe a posé les jetons de Main");
		assertFalse(file.hasBeenAnalyzed());
		assertTrue(file.needsAnalysis());
		assertNull(file.hover(2, 2).defined, "jetons seulement lexés : aucune définition");
		assertTrue(file.references(2, 2, java.util.Set.of(file, libFile)).isEmpty(), "ni aucune référence");

		new IACompiler().analyze(file);
		assertTrue(file.hasBeenAnalyzed());
		assertTrue(libFile.hasBeenAnalyzed(), "l'include est lu par la même analyse");
		var defined = file.hover(2, 2).defined;
		assertNotNull(defined);
		assertEquals(lib, defined.getFile().getPath());
		assertEquals(1, defined.getStartLine());
		// Les usages, depuis l'appel comme depuis la déclaration (qui n'en fait pas partie)
		var files = java.util.Set.of(file, libFile);
		for (var location : List.of(file.references(2, 2, files), libFile.references(1, 12, files))) {
			assertEquals(List.of(main + ":2"), location.stream().map(l -> l.getFile().getPath() + ":" + l.getStartLine()).toList());
		}
	}

	@Test
	public void analyzedState_followsTheTokens() throws Exception {
		String main = writeMain("var x = 1;\nreturn x;\n");
		var file = fs.getRoot(0).resolve(main);
		new IACompiler().analyze(file);
		assertTrue(file.hasBeenAnalyzed());

		// Compilation qui délie l'AST des jetons
		file.getTokenStream().clearAnalysis();
		assertTrue(file.hasBeenParsed());
		assertFalse(file.hasBeenAnalyzed());

		new IACompiler().analyze(file);
		assertTrue(file.hasBeenAnalyzed());
		// Jetons retirés (cache de l'éditeur) ou code changé : plus rien d'analysé
		file.setTokenStream(null);
		assertFalse(file.hasBeenAnalyzed());
		new IACompiler().analyze(file);
		file.setCode("return 2;");
		assertFalse(file.hasBeenAnalyzed());

		// Une analyse en échec ordinaire compte : la refaire sur les mêmes jetons ne poserait rien de plus
		file.setCode("return (;");
		assertFalse(new IACompiler().analyze(file).success);
		assertTrue(file.hasBeenAnalyzed());
	}

	@Test
	public void aCombatCompilation_replacesTheEditorAnalysis() throws Exception {
		// Une compilation de combat réanalyse les mêmes jetons sans lier ce que lit le survol
		String lib = "Lib_" + uniqueId;
		write(lib + ".leek", "function f() { return 1; }\n");
		String main = writeMain("include(\"" + lib + "\");\nreturn f();\n");
		var file = fs.getRoot(0).resolve(main);
		var libFile = fs.getRoot(0).resolve(lib);
		new IACompiler().analyze(file);
		assertTrue(file.hasBeenAnalyzed());
		assertTrue(libFile.hasBeenAnalyzed());

		assertEquals("1", run(main));
		assertTrue(file.hasBeenParsed());
		assertFalse(file.hasBeenAnalyzed());
		assertFalse(libFile.hasBeenAnalyzed());
	}

	@Test
	public void anInterruptedAnalysis_isNotAnalyzed() throws Exception {
		// Trop d'erreurs : l'analyse s'arrête en route, elle se retentera
		String main = writeMain("inconnue\n".repeat(10_010));
		var file = fs.getRoot(0).resolve(main);
		var result = new IACompiler().analyze(file);
		assertNotNull(result.tooMuchErrors);
		assertTrue(file.hasBeenParsed());
		assertFalse(file.hasBeenAnalyzed());
		// Mais tentée : le survol ne la refait pas sur ces jetons, qui la couperaient encore...
		assertFalse(file.needsAnalysis());
		// ...même après une compilation de combat qui les relit
		new IACompiler().merge(file);
		assertFalse(file.needsAnalysis());
		// De nouveaux jetons la relancent
		file.setCode("return 1;");
		assertTrue(file.needsAnalysis());
		new IACompiler().analyze(file);
		assertTrue(file.hasBeenAnalyzed());
		assertFalse(file.needsAnalysis());
	}

	@Test
	public void anIncludeCutShort_unmarksTheWholeProgram() throws Exception {
		// L'erreur d'un include coupé est rattrapée et le programme continue : ni l'include ni ses
		// voisins, réécrits en partie, ne passent pour analysés, même s'ils l'étaient avant.
		String lib = "Lib_" + uniqueId;
		write(lib + ".leek", "function f() { return 1; }\n");
		String main = writeMain("include(\"" + lib + "\");\nreturn f();\n");
		var file = fs.getRoot(0).resolve(main);
		new IACompiler().analyze(file);
		assertTrue(file.hasBeenAnalyzed());

		write(lib + ".leek", "inconnue\n".repeat(10_010));
		bumpMtime(lib + ".leek", 1000);
		new IACompiler().analyze(file);
		assertTrue(file.hasBeenParsed());
		assertFalse(file.hasBeenAnalyzed());
		var libFile = fs.getRoot(0).resolve(lib);
		assertTrue(libFile.hasBeenParsed());
		assertFalse(libFile.hasBeenAnalyzed());
		// Tous deux tentés : ni l'un ni l'autre n'est réanalysé au survol
		assertFalse(file.needsAnalysis());
		assertFalse(libFile.needsAnalysis());
	}

	@Test
	public void nonLeekScriptFile_isNeverTheRootOfAnAnalysis() throws Exception {
		// Une doc Markdown cite `include("Lib")` dans un exemple : elle n'est jamais compilée
		// seule, analyser Lib ne doit donc pas compiler toute la doc comme du LeekScript.
		String lib = "Lib_" + uniqueId;
		write(lib + ".leek", "function lib() { return 1; }\nreturn lib();\n");
		write("Doc_" + uniqueId + ".md.leek", "# Doc\n\nExemple : include(\"" + lib + "\");\n\nDu texte libre, pas du code.\n");
		var file = fs.getRoot(0).resolve(lib);
		Supplier<List<String>> roots = () -> fs.getIncluders(file).stream().map(AIFile::getPath).toList();

		assertEquals(List.of(), roots.get(), "la doc n'est pas une racine");
		var result = IACompiler.analyzeWithIncludes(file);
		assertEquals(List.of(file), new ArrayList<>(result.perEntrypoint.keySet()), "Lib est sa propre racine");
		assertTrue(result.merged.success, "" + result.merged.informations);

		// Une vraie IA qui inclut Lib reste, elle, sa racine.
		String user = "User_" + uniqueId;
		write(user + ".leek", "include(\"" + lib + "\");\nreturn lib();");
		assertEquals(List.of(user), roots.get());

		// Même quand une doc la cite à son tour : la doc n'en devient pas l'includer.
		write("Guide_" + uniqueId + ".md.leek", "## Guide\n\nPoint de départ : include(\"" + user + "\");\n");
		assertEquals(List.of(user), roots.get());
	}

	@Test
	public void nonLeekScriptFile_notIncluded_isNotLexed() throws Exception {
		// Le graphe ne lexe une doc ou des données que si un fichier les inclut
		String lib = "Lib_" + uniqueId;
		write(lib + ".leek", "function lib() { return 1; }");
		String main = writeMain("include(\"" + lib + "\");\nreturn lib();");
		write("Doc_" + uniqueId + ".md", "Exemple : include(\"" + lib + "\");");
		write("data_" + uniqueId + ".json", "{\"include\": [1, 2]}");
		var libFile = fs.getRoot(0).resolve(lib);

		assertEquals(List.of(main), fs.getIncluders(libFile).stream().map(AIFile::getPath).toList());
		assertFalse(fs.getRoot(0).resolve("Doc_" + uniqueId + ".md").hasBeenParsed());
		assertFalse(fs.getRoot(0).resolve("data_" + uniqueId + ".json").hasBeenParsed());
	}

	@Test
	public void nonLeekScriptFile_included_countsWithItsIncludes() throws Exception {
		// Inclus, il se compile comme du LeekScript : ses includes comptent, à chaque niveau
		String lib = "Lib_" + uniqueId;
		write(lib + ".leek", "function lib() { return 1; }");
		write("b_" + uniqueId + ".txt", "include(\"" + lib + "\");");
		write("a_" + uniqueId + ".txt", "include(\"b_" + uniqueId + ".txt\");");
		String main = writeMain("include(\"a_" + uniqueId + ".txt\");\nreturn lib();");
		var libFile = fs.getRoot(0).resolve(lib);

		assertEquals(List.of(main), fs.getIncluders(libFile).stream().map(AIFile::getPath).toList());
		assertTrue(fs.getRoot(0).resolve("a_" + uniqueId + ".txt").hasBeenParsed());
		assertEquals("1", run(main));
	}

	@Test
	public void sharedInclude_mergedKeepsIncludedAIs_forTransitiveStats() throws Exception {
		// Régression total_lines : deux entrypoints partagent un include. Analyser l'un
		// d'eux passe par mergeResults() (perEntrypoint.size() > 1), qui ne propageait pas
		// includedAIs → GeneratorAPI.addStats comptait total_lines = lignes du fichier seul,
		// ignorant les include(). merged doit conserver les includes du fichier analysé.
		// t(), utilisée par Main2 seul, fait compiler le frère (intersection des UNUSED_*)
		write("shared.leek", "function s() { return 1; }\nfunction t() { return 2; }\n");
		write("Main1_" + uniqueId + ".leek", "// @version:4\n// @strict\ninclude(\"shared\");\nreturn s();");
		write("Main2_" + uniqueId + ".leek", "// @version:4\n// @strict\ninclude(\"shared\");\nreturn s() + t();");

		var main1 = fs.getRoot(0).resolve("Main1_" + uniqueId);
		var result = IACompiler.analyzeWithIncludes(main1);

		assertTrue(result.perEntrypoint.size() > 1, "Main1 + Main2 frères partageant shared → chemin mergeResults");
		assertNotNull(result.merged.includedAIs, "merged doit conserver includedAIs pour les stats transitives");
		assertTrue(result.merged.includedAIs.stream().anyMatch(f -> f.getPath().equals("shared")),
			"shared doit figurer dans includedAIs du fichier analysé");
		assertFalse(collectErrors(result.merged).contains(Error.UNUSED_FUNCTION), "t() utilisée par Main2 : pas d'avertissement");
	}

	// =========================================================================
	// Erreurs d'un fichier inclus : une seule fois sur l'entrée, quelle que soit la profondeur
	// =========================================================================

	@Test
	public void includedFileErrors_reportedOnce_atAnyDepth() throws Exception {
		// Erreurs de première passe (caractère invalide, globale en double) et d'analyse au fond
		// d'une chaîne d'include : chacune une seule fois sur l'entrée. Elles étaient recopiées
		// à chaque passe et à chaque niveau, profondeur + 1 fois (TOO_MUCH_ERRORS sur une
		// grosse IA).
		String bottom = "global g = 1\nglobal g = 2\nvar s = 1 \u00a7 2\nfunction f() { return unknownVar }\n";
		for (int depth = 1; depth <= 5; depth++) {
			String prefix = "chain" + depth + "_" + uniqueId + "_";
			for (int i = 1; i < depth; i++) write(prefix + i + ".leek", "include(\"" + prefix + (i + 1) + "\")\n");
			write(prefix + depth + ".leek", bottom);
			write(prefix + "entry.leek", "include(\"" + prefix + "1\")\nreturn 1");
			var entry = fs.getRoot(0).resolve(prefix + "entry");
			new IACompiler().analyze(entry);
			var errors = new java.util.TreeMap<String, Integer>();
			for (var e : entry.getErrors()) {
				errors.merge(e.location.getFile().getPath().substring(prefix.length()) + ":" + e.location.getStartLine() + ":" + e.location.getStartColumn() + ":" + e.error, 1, Integer::sum);
			}
			String file = String.valueOf(depth);
			assertEquals(Map.of(
				file + ":2:7:" + Error.VARIABLE_NAME_UNAVAILABLE, 1,
				file + ":3:10:" + Error.INVALID_CHAR, 1,
				file + ":4:22:" + Error.UNKNOWN_VARIABLE_OR_FUNCTION, 1
			), errors, "profondeur " + depth);
		}
	}

	private List<Error> collectErrors(IACompiler.AnalyzeResult result) {
		var errors = new ArrayList<Error>();
		if (result == null || result.informations == null) return errors;
		for (var node : result.informations) {
			int ordinal = node.get(6).intValue();
			try { errors.add(Error.values()[ordinal]); } catch (ArrayIndexOutOfBoundsException ignored) {}
		}
		return errors;
	}

	// =========================================================================
	// Helpers
	// =========================================================================

	private Path write(String relative, String content) throws IOException {
		var p = tmpRoot.resolve(relative);
		Files.createDirectories(p.getParent());
		Files.writeString(p, content);
		return p;
	}

	/** Le programme `content` joué par javac puis par le backend bytecode, chacun sous son propre fichier (pas de cache partagé). */
	private void assertBothBackends(String expected, String content) throws Exception {
		for (boolean bytecode : new boolean[] { false, true }) {
			String name = (bytecode ? "MainB_" : "MainJ_") + uniqueId;
			write(name + ".leek", content);
			assertEquals(expected, BackendDiff.withBackend(bytecode, () -> run(name)), bytecode ? "bytecode" : "javac");
		}
	}

	private String writeMain(String content) throws IOException {
		String name = "Main_" + uniqueId;
		write(name + ".leek", content);
		return name;
	}

	private String mainName(String main) {
		return main + ".leek";
	}

	private void setMtime(String relative, long millis) throws IOException {
		Files.setLastModifiedTime(tmpRoot.resolve(relative), FileTime.fromMillis(millis));
	}

	private void bumpMtime(String relative, long offsetMs) throws IOException {
		setMtime(relative, System.currentTimeMillis() + offsetMs);
	}

	private String run(String name) throws Exception {
		return run(name, INCLUDE_VERSION);
	}

	private String run(String name, int version) throws Exception {
		var file = fs.getRoot(0).resolve(name);
		file.setJavaClass("AI_" + file.getId());
		file.setRootClass("AI");
		var options = new Options(version, false, true, true, null, true);
		AI ai = JavaCompiler.compile(file, options);
		ai.init();
		ai.staticInit();
		ai.resetCounter();
		return ai.string(ai.runIA());
	}

	/** Union des codes d'erreur accumulés sur l'AIFile et de l'éventuelle exception
	 *  terminale levée par le compile. */
	private List<Error> compileAndCollectErrors(String name) throws Exception {
		var file = fs.getRoot(0).resolve(name);
		file.setJavaClass("AI_" + file.getId());
		file.setRootClass("AI");
		var options = new Options(INCLUDE_VERSION, false, true, true, null, true);
		var errors = new ArrayList<Error>();
		try {
			JavaCompiler.compile(file, options);
		} catch (LeekCompilerException e) {
			errors.add(e.getError());
		}
		file.getErrors().forEach(e -> errors.add(e.error));
		return errors;
	}

	// =========================================================================
	// FileSystem mimant le worker DbFileSystem (filesystem-backed, per-owner
	// cache, listAllFiles via Files.walk) sans dépendance sur le serveur.
	// =========================================================================

	static class TmpFileSystem extends FileSystem {
		private final Path root;
		/** Chemins « équipés sur un poireau » : analysés en racine même s'ils sont inclus. */
		final java.util.Set<String> equipped = new java.util.HashSet<>();

		@Override
		public boolean isEquipped(AIFile file) {
			return equipped.contains(file.getPath());
		}
		private final Map<Integer, Folder> rootFolders = new HashMap<>();
		/** Borne LRU du cache, comme MAX_CACHED_FILES du DbFileSystem worker/daemon. */
		int maxCachedFiles = Integer.MAX_VALUE;
		private final Map<String, AIFile> filesByPath = new java.util.LinkedHashMap<>(16, 0.75f, true) {
			private static final long serialVersionUID = 1L;
			@Override
			protected boolean removeEldestEntry(Map.Entry<String, AIFile> eldest) {
				return size() > maxCachedFiles;
			}
		};

		TmpFileSystem(Path root) {
			this.root = root;
		}

		/** Nombre de parcours du dossier. */
		int listings = 0;

		@Override
		public synchronized Iterable<AIFile> listAllFiles(int owner) {
			listings++;
			var list = new ArrayList<AIFile>();
			if (!Files.exists(root)) return list;
			try (var walk = Files.walk(root)) {
				walk.filter(Files::isRegularFile).forEach(p -> {
					var rel = root.relativize(p).toString().replace(java.io.File.separatorChar, '/');
					// Une IA est rangée en .leek et nommée sans extension ; un fichier de données garde la sienne.
					if (rel.endsWith(".leek")) rel = rel.substring(0, rel.length() - ".leek".length());
					var f = getFileByPath(rel, owner);
					if (f != null) list.add(f);
				});
			} catch (Exception e) {
				e.printStackTrace();
			}
			return list;
		}

		synchronized AIFile getFileByPath(String filePath, int owner) {
			var key = owner + ":" + filePath;
			var cached = filesByPath.get(key);
			if (cached != null && getAITimestamp(cached) == cached.getTimestamp()) return cached;
			var fsPath = diskPath(filePath);
			try {
				var code = Files.readString(fsPath);
				long mtime = Files.getLastModifiedTime(fsPath).toMillis();
				var rootFolder = getRoot(owner);
				var folder = resolveParent(filePath, rootFolder);
				var file = new AIFile(filePath, code, mtime, INCLUDE_VERSION, folder, owner,
						Objects.hash(owner, filePath) & 0xfffffff, false);
				folder.addFile(file);
				filesByPath.put(key, file);
				return file;
			} catch (Exception e) {
				return null;
			}
		}

		private Folder resolveParent(String filePath, Folder rootFolder) {
			var parts = filePath.split("/");
			var current = rootFolder;
			for (int i = 0; i < parts.length - 1; i++) {
				var sub = current.getFolder(parts[i]);
				if (sub == null) return current;
				current = sub;
			}
			return current;
		}

		@Override public Folder getRoot() { return null; }

		@Override
		public synchronized Folder getRoot(int owner) {
			var f = rootFolders.get(owner);
			if (f != null) return f;
			f = new Folder(owner, this);
			f.setParent(f);
			f.setRoot(f);
			rootFolders.put(owner, f);
			return f;
		}

		@Override public Folder getRoot(int owner, int farmer) { return null; }

		@Override
		public synchronized Folder findFolder(String name, Folder current) {
			var path = buildChild(current, name);
			if (!Files.isDirectory(root.resolve(path))) return null;
			return new Folder(name.hashCode(), current.getOwner(), name, current, getRoot(current.getOwner()), this,
					System.currentTimeMillis());
		}

		@Override
		public synchronized AIFile findFile(String name, Folder folder) throws FileNotFoundException {
			var filePath = buildChild(folder, name);
			var key = folder.getOwner() + ":" + filePath;
			var cached = filesByPath.get(key);
			if (cached != null && getAITimestamp(cached) == cached.getTimestamp()) return cached;
			var fsPath = diskPath(filePath);
			try {
				var code = Files.readString(fsPath);
				long mtime = Files.getLastModifiedTime(fsPath).toMillis();
				var file = new AIFile(filePath, code, mtime, INCLUDE_VERSION, folder, folder.getOwner(),
						Objects.hash(folder.getOwner(), filePath) & 0xfffffff, false);
				filesByPath.put(key, file);
				return file;
			} catch (IOException e) {
				throw new FileNotFoundException(filePath);
			}
		}

		/** Une IA s'écrit sans extension et se range en .leek ; un fichier de données garde la sienne. */
		private Path diskPath(String filePath) {
			var name = filePath.substring(filePath.lastIndexOf('/') + 1);
			return root.resolve(name.contains(".") ? filePath : filePath + ".leek");
		}

		private String buildChild(Folder folder, String name) {
			var parts = new ArrayList<String>();
			parts.add(name);
			var c = folder;
			while (c != null && c.getParent() != c) {
				parts.add(0, c.getName());
				c = c.getParent();
			}
			return String.join("/", parts);
		}

		@Override public AIFile getFileById(int id, int farmer) { return null; }
		@Override public Folder getFolderById(int id, int farmer) { return getRoot(farmer); }

		@Override
		public long getAITimestamp(AIFile ai) {
			try {
				return Files.getLastModifiedTime(diskPath(ai.getPath())).toMillis();
			} catch (Exception e) {
				return Long.MAX_VALUE;
			}
		}

		@Override public void loadDependencies(AIFile ai) {}
		@Override public long getFolderTimestamp(Folder folder) { return Long.MAX_VALUE; }
	}
}
