package leekscript;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import leekscript.compiler.LeekScript;
import leekscript.compiler.Options;
import leekscript.compiler.resolver.NativeFileSystem;
import leekscript.runner.AI;
import leekscript.runner.Session;

/**
 * Ligne de commande : `java -jar leekscript.jar fichier.leek` exécute un fichier, `java -jar
 * leekscript.jar "code"` un extrait, et sans argument une console (une ligne = un extrait, les
 * variables restent d'une ligne à l'autre). Les opérations sont comptées comme en combat.
 */
public class TopLevel {

	public static void main(String[] args) throws IOException {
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
		var options = new Options(LeekScript.LATEST_VERSION, false, false, true, session, true);
		return execute(() -> LeekScript.compileSnippet(code, "AI", options), session);
	}

	/**
	 * Un fichier, avec ses includes : depuis le dossier courant s'il y est, sinon depuis son propre
	 * dossier (un include ne sort pas de cette racine).
	 */
	private static boolean executeFile(File file) {
		var path = file.toPath().toAbsolutePath().normalize();
		var current = Path.of("").toAbsolutePath().normalize();
		var root = path.startsWith(current) ? current : path.getParent();
		LeekScript.setFileSystem(new NativeFileSystem(root.toString(), 0));
		var relative = root.relativize(path).toString().replace(File.separatorChar, '/');
		return execute(() -> LeekScript.compileFile(relative, "AI", new Options(true)), null);
	}

	private interface Compilation {
		AI compile() throws Exception;
	}

	private static boolean execute(Compilation compilation, Session session) {
		try {
			long ct = System.currentTimeMillis();
			AI ai = compilation.compile();
			long compileTime = System.currentTimeMillis() - ct;

			long et = System.currentTimeMillis();
			ai.init();
			ai.staticInit();
			var v = ai.runIA(session);
			long executionTime = System.currentTimeMillis() - et;

			System.out.println(ai.string(v));
			System.out.println("(" + ai.operations() + " ops, " + compileTime + "ms + " + executionTime + "ms)");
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
