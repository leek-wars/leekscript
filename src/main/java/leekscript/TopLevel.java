package leekscript;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import leekscript.compiler.LeekScript;
import leekscript.compiler.Options;
import leekscript.compiler.resolver.NativeFileSystem;
import leekscript.runner.AI;
import leekscript.runner.Session;

/**
 * Ligne de commande : `java -jar leekscript.jar fichier.leek` exécute un fichier, `java -jar
 * leekscript.jar "code"` un extrait, et sans argument une console (une ligne = un extrait, les
 * variables restent d'une ligne à l'autre). Les opérations et la RAM sont comptées comme en combat,
 * avec leurs limites. Options, avant le fichier : `--no-operation-counter` (ni comptage ni limite des
 * opérations), `--no-ram-counter` (ni suivi ni limite de la RAM), `--no-counters` (les deux). Le
 * programme va alors plus vite ; les combats, eux, comptent toujours tout.
 */
public class TopLevel {

	private static boolean countOperations = true;
	private static boolean countRAM = true;

	public static void main(String[] args) throws IOException {
		// Seules les options connues sont prises : un extrait peut commencer par `--` (`--a`)
		int first = 0;
		options:
		for (; first < args.length; first++) {
			switch (args[first]) {
				case "--no-operation-counter" -> countOperations = false;
				case "--no-ram-counter" -> countRAM = false;
				case "--no-counters" -> countOperations = countRAM = false;
				default -> { break options; }
			}
		}
		args = java.util.Arrays.copyOfRange(args, first, args.length);
		if (args.length < 1) {
			var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
			var session = new Session();
			System.out.print(">>> ");
			String code;
			while ((code = input.readLine()) != null) {
				executeSnippet(code, session);
				System.out.print(">>> ");
			}
			System.out.println();
		} else {
			File file = new File(args[0]);
			boolean ok = file.isFile() ? executeFile(file) : executeSnippet(args[0], null);
			if (!ok) System.exit(1);
		}
	}

	/** Un extrait : rien n'est écrit sur le disque, chacun a sa propre classe. */
	private static boolean executeSnippet(String code, Session session) {
		var options = options(session);
		return execute(() -> LeekScript.compileSnippet(code, "AI", options), session);
	}

	/** Un fichier, avec ses includes, lus dans son dossier (un include n'en sort pas). */
	private static boolean executeFile(File file) {
		var path = file.toPath().toAbsolutePath().normalize();
		var root = path.getParent();
		LeekScript.setFileSystem(new NativeFileSystem(root.toString(), 0));
		var relative = NativeFileSystem.relativePath(root, path);
		return execute(() -> LeekScript.compileFile(relative, "AI", options(null)), null);
	}

	private static Options options(Session session) {
		return new Options(LeekScript.LATEST_VERSION, false, false, countOperations, session, true, false, countRAM);
	}

	private interface Compilation {
		AI compile() throws Exception;
	}

	private static boolean execute(Compilation compilation, Session session) {
		try {
			long ct = System.currentTimeMillis();
			AI ai = compilation.compile();
			if (!countOperations) ai.maxOperations = Long.MAX_VALUE;
			long compileTime = System.currentTimeMillis() - ct;

			long et = System.currentTimeMillis();
			ai.init();
			ai.staticInit();
			var v = ai.runIA(session);
			long executionTime = System.currentTimeMillis() - et;

			System.out.println(ai.string(v));
			System.out.println("(" + (countOperations ? ai.operations() + " ops, " : "") + compileTime + "ms + " + executionTime + "ms)");
			return true;
		} catch (StackOverflowError e) {
			System.err.println("Stack overflow");
			return false;
		} catch (Exception e) {
			e.printStackTrace();
			return false;
		}
	}
}
