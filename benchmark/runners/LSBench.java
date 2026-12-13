import java.io.File;
import java.util.Arrays;

import leekscript.compiler.JavaCompiler;
import leekscript.compiler.LeekScript;
import leekscript.compiler.Options;
import leekscript.compiler.resolver.NativeFileSystem;
import leekscript.runner.AI;

/**
 * Lanceur de mesure d'un programme LeekScript.
 *
 *   java -cp leekscript.jar:benchmark/runners LSBench prog.leek [--version 4] [--strict] [--no-operation-counter] [--no-ram-counter] [--no-counters] [--runs 1] [--json]
 *        [--cache dossier [--compile-only]]
 *
 * Compile le fichier une fois, puis l'exécute `runs` fois, chaque fois sur une instance neuve de la
 * classe compilée (état global remis à zéro). Le premier passage est « à froid » : c'est ce que voit
 * une IA au premier tour d'un combat. Les suivants profitent du JIT de la JVM déjà chaud.
 *
 * Avec --cache, l'IA compilée est rangée dans ce dossier et relue depuis lui : --compile-only la
 * compile et s'arrête, un lancement suivant la charge sans compiler (le temps et la mémoire du processus
 * ne comptent alors plus le compilateur, comme ceux d'un programme Java ne comptent pas javac). La
 * compilation se mesure à part, avec LSCompileBench.
 *
 * Sortie : la valeur rendue par le programme sur stdout (pour vérifier le résultat), puis une ligne
 * de mesures sur stderr (JSON avec --json).
 */
public class LSBench {

	public static void main(String[] args) throws Exception {
		String path = null;
		int version = LeekScript.LATEST_VERSION;
		boolean ops = true;
		boolean ram = true;
		boolean strict = false;
		int runs = 1;
		boolean json = false;
		String cache = null;
		boolean compileOnly = false;
		for (int i = 0; i < args.length; i++) {
			switch (args[i]) {
				case "--version" -> version = Integer.parseInt(args[++i]);
				case "--no-operation-counter" -> ops = false;
				case "--no-ram-counter" -> ram = false;
				case "--no-counters" -> { ops = false; ram = false; }
				case "--strict" -> strict = true;
				case "--runs" -> runs = Integer.parseInt(args[++i]);
				case "--json" -> json = true;
				case "--cache" -> cache = args[++i];
				case "--compile-only" -> compileOnly = true;
				default -> {
					if (args[i].startsWith("-") || path != null) usage("argument inconnu : " + args[i]);
					path = args[i];
				}
			}
		}
		if (runs < 1) usage("--runs : au moins 1");
		if (path == null) usage("fichier manquant");
		if (compileOnly && cache == null) usage("--compile-only demande --cache");
		if (cache != null) JavaCompiler.setCacheDirectory(new File(cache));

		// Une version pas encore publique (v5) ne s'ouvre qu'aux éleveurs autorisés : ici, à tous
		LeekScript.setUnreleasedAccess(owner -> true);

		var file = new File(path).toPath().toAbsolutePath().normalize();
		var root = file.getParent();
		LeekScript.setFileSystem(new NativeFileSystem(root.toString(), 0));
		var relative = NativeFileSystem.relativePath(root, file);

		// --no-ram-counter : sans suivi de la RAM (ni référence faible par conteneur, ni compte)
		var options = new Options(version, strict, cache != null, ops, null, true, false, ram);
		// Chargement de l'IA : depuis le cache avec --cache, sinon compilation
		long t0 = System.nanoTime();
		AI ai = LeekScript.compileFile(relative, "AI", options);
		long load = System.nanoTime() - t0;
		if (compileOnly) return;

		long[] times = new long[runs];
		// Octets alloués par le premier passage (fil courant) : le pic de mémoire du processus suit surtout
		// la marge que la JVM prend face au débit d'allocation, ceci suit le travail de l'IA elle-même
		var threads = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
		long allocated = 0;
		long operations = 0;
		String result = null;
		for (int r = 0; r < runs; r++) {
			// Une instance neuve de la classe déjà compilée, sans ce que le compilateur pose sur la
			// première (fichier, lignes, RAM du code) : sans effet sur un programme qui ne lit ni sa RAM ni
			// ses erreurs, comme ceux du banc
			AI instance = r == 0 ? ai : ai.getClass().getDeclaredConstructor().newInstance();
			if (!ram) instance.disableRamTracking();
			instance.maxOperations = Long.MAX_VALUE;
			instance.setMaxRAM(Integer.MAX_VALUE);
			long a = r == 0 ? threads.getCurrentThreadAllocatedBytes() : 0;
			long t = System.nanoTime();
			instance.init();
			instance.staticInit();
			var v = instance.runIA(null);
			times[r] = System.nanoTime() - t;
			if (r == 0) allocated = threads.getCurrentThreadAllocatedBytes() - a;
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
			System.err.printf("{\"load_ns\":%d,\"first_ns\":%d,\"warm_median_ns\":%d,\"warm_min_ns\":%d,\"runs\":%d,\"operations\":%d,\"allocated_bytes\":%d}%n",
				load, first, median, min, runs, operations, allocated);
		} else {
			System.err.printf("chargement %.1f ms | 1er passage %.1f ms, %,d octets alloués | à chaud médiane %.1f ms (min %.1f, %d passages) | %,d ops%n",
				load / 1e6, first / 1e6, allocated, median / 1e6, min / 1e6, runs, operations);
		}
	}

	private static void usage(String message) {
		System.err.println(message);
		System.err.println("usage: LSBench fichier.leek [--version N] [--strict] [--no-operation-counter] [--no-ram-counter] [--no-counters] [--runs N] [--json]");
		System.exit(2);
	}
}
