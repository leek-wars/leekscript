using System;
using System.Diagnostics;
using System.IO;
using System.Reflection;

/**
 * Lanceur de mesure d'un programme C#, symétrique de JavaBench.
 *
 *   dotnet CSBench.dll <programme.dll> [--runs 1] [--json]
 *
 * Charge l'assemblage du programme, puis appelle `Program.Main` `runs` fois dans le même processus. Le
 * premier appel est « à froid » (méthodes compilées par le JIT au premier passage, puis recompilées à
 * chaud par la compilation étagée), les suivants profitent du code déjà optimisé. Comme pour la JVM,
 * soustraire le démarrage d'un processus vide serait trompeur pour les programmes courts.
 *
 * Sortie : ce que le programme affiche (la dernière ligne sert de résultat de contrôle), puis une ligne
 * de mesures sur stderr (JSON avec --json).
 */
public static class CSBench {

	public static int Main(string[] args) {
		string path = null;
		int runs = 1;
		bool json = false;
		for (int i = 0; i < args.Length; i++) {
			switch (args[i]) {
				case "--runs": runs = int.Parse(args[++i]); break;
				case "--json": json = true; break;
				default:
					if (args[i].StartsWith("-") || path != null) return Usage("argument inconnu : " + args[i]);
					path = args[i];
					break;
			}
		}
		if (runs < 1) return Usage("--runs : au moins 1");
		if (path == null) return Usage("programme manquant");

		long t0 = Stopwatch.GetTimestamp();
		// Délégué créé une fois : chaque appel mesuré est un appel direct, sans réflexion
		var main = Assembly.LoadFrom(Path.GetFullPath(path)).GetType("Program").GetMethod("Main", BindingFlags.Public | BindingFlags.Static).CreateDelegate<Action<string[]>>();
		string[] noArgs = [];
		long load = Nanos(Stopwatch.GetTimestamp() - t0);

		TextWriter output = Console.Out;
		long[] times = new long[runs];
		long allocated = 0;
		string result = null;
		for (int r = 0; r < runs; r++) {
			// La sortie du programme est retenue pendant la mesure, puis vérifiée d'un passage à l'autre
			var buffer = new StringWriter();
			Console.SetOut(buffer);
			long a = r == 0 ? GC.GetAllocatedBytesForCurrentThread() : 0;
			long t = Stopwatch.GetTimestamp();
			main(noArgs);
			times[r] = Nanos(Stopwatch.GetTimestamp() - t);
			if (r == 0) allocated = GC.GetAllocatedBytesForCurrentThread() - a;
			Console.SetOut(output);
			string s = buffer.ToString().Trim();
			if (result == null) result = s;
			else if (result != s) throw new InvalidOperationException("résultat différent au passage " + r + " : " + s);
		}
		Console.WriteLine(result);

		long first = times[0];
		long[] warm = runs > 1 ? times[1..] : times;
		Array.Sort(warm);
		long median = warm[warm.Length / 2];
		long min = warm[0];
		if (json) {
			Console.Error.WriteLine($"{{\"load_ns\":{load},\"first_ns\":{first},\"warm_median_ns\":{median},\"warm_min_ns\":{min},\"runs\":{runs},\"allocated_bytes\":{allocated}}}");
		} else {
			Console.Error.WriteLine($"chargement {load / 1e6:F1} ms | 1er appel {first / 1e6:F1} ms, {allocated:N0} octets alloués | à chaud médiane {median / 1e6:F1} ms (min {min / 1e6:F1}, {runs} appels)");
		}
		return 0;
	}

	static long Nanos(long ticks) => (long) (ticks * (1e9 / Stopwatch.Frequency));

	static int Usage(string message) {
		Console.Error.WriteLine(message);
		Console.Error.WriteLine("usage: CSBench programme.dll [--runs N] [--json]");
		return 2;
	}
}
