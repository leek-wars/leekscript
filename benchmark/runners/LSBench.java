import java.io.File;
import java.util.Arrays;

import leekscript.compiler.LeekScript;
import leekscript.compiler.Options;
import leekscript.compiler.resolver.NativeFileSystem;
import leekscript.runner.AI;

/**
 * Lanceur de mesure d'un programme LeekScript.
 *
 *   java -cp leekscript.jar:benchmark/runners LSBench prog.leek [--version 4] [--strict] [--no-ops] [--runs 1] [--json]
 *
 * Compile le fichier une fois, puis l'exécute `runs` fois, chaque fois sur une instance neuve de la
 * classe compilée (état global remis à zéro). Le premier passage est « à froid » : c'est ce que voit
 * une IA au premier tour d'un combat. Les suivants profitent du JIT de la JVM déjà chaud.
 *
 * Sortie : la valeur rendue par le programme sur stdout (pour vérifier le résultat), puis une ligne
 * de mesures sur stderr (JSON avec --json).
 */
public class LSBench {

	public static void main(String[] args) throws Exception {
		String path = null;
		int version = LeekScript.LATEST_VERSION;
		boolean ops = true;
		boolean strict = false;
		int runs = 1;
		boolean json = false;
		for (int i = 0; i < args.length; i++) {
			switch (args[i]) {
				case "--version" -> version = Integer.parseInt(args[++i]);
				case "--no-ops" -> ops = false;
				case "--strict" -> strict = true;
				case "--runs" -> runs = Integer.parseInt(args[++i]);
				case "--json" -> json = true;
				default -> {
					if (args[i].startsWith("-") || path != null) usage("argument inconnu : " + args[i]);
					path = args[i];
				}
			}
		}
		if (runs < 1) usage("--runs : au moins 1");
		if (path == null) usage("fichier manquant");

		// Une version pas encore publique (v5) ne s'ouvre qu'aux éleveurs autorisés : ici, à tous
		LeekScript.setUnreleasedAccess(owner -> true);

		var file = new File(path).toPath().toAbsolutePath().normalize();
		var root = file.getParent();
		LeekScript.setFileSystem(new NativeFileSystem(root.toString(), 0));
		var relative = NativeFileSystem.relativePath(root, file);

		long t0 = System.nanoTime();
		AI ai = LeekScript.compileFile(relative, "AI", new Options(version, strict, false, ops, null, true));
		long compile = System.nanoTime() - t0;
		// Deuxième compilation dans la même JVM : le compilateur est chargé et chauffé, comme dans un
		// serveur de combats qui compile des IA à la chaîne.
		long t1 = System.nanoTime();
		LeekScript.compileFile(relative, "AI", new Options(version, strict, false, ops, null, true));
		long compileWarm = System.nanoTime() - t1;

		long[] times = new long[runs];
		long operations = 0;
		String result = null;
		for (int r = 0; r < runs; r++) {
			// Une instance neuve de la classe déjà compilée, sans ce que le compilateur pose sur la
			// première (fichier, lignes, RAM du code) : sans effet sur un programme qui ne lit ni sa RAM ni
			// ses erreurs, comme ceux du banc
			AI instance = r == 0 ? ai : ai.getClass().getDeclaredConstructor().newInstance();
			instance.maxOperations = Long.MAX_VALUE;
			instance.setMaxRAM(Integer.MAX_VALUE);
			long t = System.nanoTime();
			instance.init();
			instance.staticInit();
			var v = instance.runIA(null);
			times[r] = System.nanoTime() - t;
			String s = instance.string(v);
			if (result == null) result = s;
			else if (!result.equals(s)) throw new IllegalStateException("résultat différent au passage " + r + " : " + s);
			operations = instance.operations();
		}
		System.out.println(result);

		long first = times[0];
		long[] warm = runs > 1 ? Arrays.copyOfRange(times, 1, runs) : times;
		Arrays.sort(warm);
		long median = warm[warm.length / 2];
		long min = warm[0];
		if (json) {
			System.err.printf("{\"compile_ns\":%d,\"compile_warm_ns\":%d,\"first_ns\":%d,\"warm_median_ns\":%d,\"warm_min_ns\":%d,\"runs\":%d,\"operations\":%d}%n",
				compile, compileWarm, first, median, min, runs, operations);
		} else {
			System.err.printf("compile %.1f ms (à chaud %.1f ms) | 1er passage %.1f ms | à chaud médiane %.1f ms (min %.1f, %d passages) | %,d ops%n",
				compile / 1e6, compileWarm / 1e6, first / 1e6, median / 1e6, min / 1e6, runs, operations);
		}
	}

	private static void usage(String message) {
		System.err.println(message);
		System.err.println("usage: LSBench fichier.leek [--version N] [--strict] [--no-ops] [--runs N] [--json]");
		System.exit(2);
	}
}
