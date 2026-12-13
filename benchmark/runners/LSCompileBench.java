import java.io.File;
import java.util.Arrays;

import leekscript.compiler.LeekScript;
import leekscript.compiler.Options;
import leekscript.compiler.resolver.NativeFileSystem;

/**
 * Temps de compilation LeekScript en régime établi : des IA compilées à la chaîne, avec un compilateur
 * déjà chargé et chauffé par le JIT.
 *
 *   java [-Dleekscript.bytecode=true] -cp leekscript.jar:benchmark/runners LSCompileBench [--version 5] [--rounds 15] [--skip 5] a.leek b.leek…
 *
 * Une seule JVM compile tous les fichiers à tour de rôle, `rounds` fois, sans cache. Les `skip`
 * premiers tours (chargement du compilateur, JIT) sont écartés ; sortie : une ligne JSON, la médiane
 * en ns des tours suivants pour chaque fichier, dans l'ordre des arguments ([m1, m2, …]).
 */
public class LSCompileBench {

	public static void main(String[] args) throws Exception {
		int version = LeekScript.LATEST_VERSION, rounds = 15, skip = 5;
		var files = new java.util.ArrayList<File>();
		for (int i = 0; i < args.length; i++) {
			switch (args[i]) {
				case "--version" -> version = Integer.parseInt(args[++i]);
				case "--rounds" -> rounds = Integer.parseInt(args[++i]);
				case "--skip" -> skip = Integer.parseInt(args[++i]);
				default -> files.add(new File(args[i]).getAbsoluteFile());
			}
		}
		if (files.isEmpty() || skip < 0 || rounds <= skip) {
			System.err.println("usage : LSCompileBench [--version N] [--rounds R] [--skip S < R] fichier.leek…");
			System.exit(2);
		}
		LeekScript.setUnreleasedAccess(owner -> true);
		var options = new Options(version, false, false, true, null, true);
		long[][] times = new long[files.size()][rounds - skip];
		for (int r = 0; r < rounds; r++) {
			for (int f = 0; f < files.size(); f++) {
				var file = files.get(f).toPath().normalize();
				// Système de fichiers neuf : rien de la compilation précédente (jetons, analyse) n'est repris
				LeekScript.setFileSystem(new NativeFileSystem(file.getParent().toString(), 0));
				long t = System.nanoTime();
				LeekScript.compileFile(file.getFileName().toString(), "AI", options);
				if (r >= skip) times[f][r - skip] = System.nanoTime() - t;
			}
		}
		long[] medians = new long[files.size()];
		for (int f = 0; f < files.size(); f++) {
			Arrays.sort(times[f]);
			medians[f] = times[f][times[f].length / 2];
		}
		System.out.println(Arrays.toString(medians));
	}
}
