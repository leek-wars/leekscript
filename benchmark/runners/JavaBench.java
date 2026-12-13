import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.util.Arrays;

/**
 * Lanceur de mesure d'un programme Java, symétrique de LSBench.
 *
 *   java -cp benchmark/runners:<classes> JavaBench Main [--runs 1] [--json]
 *
 * Charge la classe, puis appelle son `main` `runs` fois dans la même JVM. Le premier appel est « à
 * froid » (interprété, puis compilé par le JIT en cours de route), les suivants profitent du JIT déjà
 * chaud. Mesurer dans le processus évite de soustraire le démarrage d'une JVM vide mesuré à part,
 * trompeur pour les programmes de quelques dizaines de millisecondes.
 *
 * Sortie : ce que le programme affiche (la dernière ligne sert de résultat de contrôle), puis une ligne
 * de mesures sur stderr (JSON avec --json).
 */
public class JavaBench {

	public static void main(String[] args) throws Exception {
		String name = null;
		int runs = 1;
		boolean json = false;
		for (int i = 0; i < args.length; i++) {
			switch (args[i]) {
				case "--runs" -> runs = Integer.parseInt(args[++i]);
				case "--json" -> json = true;
				default -> {
					if (args[i].startsWith("-") || name != null) usage("argument inconnu : " + args[i]);
					name = args[i];
				}
			}
		}
		if (runs < 1) usage("--runs : au moins 1");
		if (name == null) usage("classe manquante");

		long t0 = System.nanoTime();
		Method main = Class.forName(name).getMethod("main", String[].class);
		long load = System.nanoTime() - t0;

		var threads = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
		PrintStream out = System.out;
		long[] times = new long[runs];
		long allocated = 0;
		String result = null;
		for (int r = 0; r < runs; r++) {
			// La sortie du programme est retenue pendant la mesure, puis vérifiée d'un passage à l'autre
			var buffer = new ByteArrayOutputStream();
			System.setOut(new PrintStream(buffer, false));
			long a = r == 0 ? threads.getCurrentThreadAllocatedBytes() : 0;
			long t = System.nanoTime();
			main.invoke(null, (Object) new String[0]);
			times[r] = System.nanoTime() - t;
			if (r == 0) allocated = threads.getCurrentThreadAllocatedBytes() - a;
			System.out.flush();
			System.setOut(out);
			String s = buffer.toString().strip();
			if (result == null) result = s;
			else if (!result.equals(s)) throw new IllegalStateException("résultat différent au passage " + r + " : " + s);
		}
		System.out.println(result);

		long first = times[0];
		long[] warm = runs > 1 ? Arrays.copyOfRange(times, 1, runs) : times;
		Arrays.sort(warm);
		long median = warm[warm.length / 2];
		long min = warm[0];
		if (json) {
			System.err.printf("{\"load_ns\":%d,\"first_ns\":%d,\"warm_median_ns\":%d,\"warm_min_ns\":%d,\"runs\":%d,\"allocated_bytes\":%d}%n",
				load, first, median, min, runs, allocated);
		} else {
			System.err.printf("chargement %.1f ms | 1er appel %.1f ms, %,d octets alloués | à chaud médiane %.1f ms (min %.1f, %d appels)%n",
				load / 1e6, first / 1e6, allocated, median / 1e6, min / 1e6, runs);
		}
	}

	private static void usage(String message) {
		System.err.println(message);
		System.err.println("usage: JavaBench Classe [--runs N] [--json]");
		System.exit(2);
	}
}
