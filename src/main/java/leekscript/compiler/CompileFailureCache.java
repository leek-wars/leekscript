package leekscript.compiler;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.lang.ref.SoftReference;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import leekscript.common.Error;
import leekscript.compiler.bytecode.BytecodeBackend;
import leekscript.compiler.exceptions.LeekCompilerException;

/**
 * Programmes que javac ou le backend bytecode refusent (limite de la JVM, erreur de javac) : un
 * programme inchangé rend la même erreur sans être réanalysé ni recompilé. Comme le cache des
 * classes, par nom de classe et signature des sources (le fichier et ses includes), plus ce qui
 * change la compilation (options, classe racine, backend, JDK). En mémoire, et sur le disque à côté
 * des classes (`.err`) ; comme celui des classes, l'embarqueur vide le dossier quand le compilateur change. L'exception rendue est celle de la compilation, sérialisée : type, message,
 * position, détails et pile.
 *
 * Les erreurs d'analyse aussi, en mémoire seulement (leur position tient le fichier) : type,
 * paramètres et position. Le délai d'analyse dépassé (AI_TIMEOUT) dépend aussi de la charge de
 * la machine : il n'est gardé que {@link #TIMEOUT_RETRY_MS}, puis l'analyse se retente.
 */
final class CompileFailureCache {

	private CompileFailureCache() {}

	/** La signature et l'exception sérialisée, comme dans le fichier `.err`. */
	private record Failure(long signature, byte[] exception) {}

	// (en SoftReference : le message de javac cite des lignes du Java généré, parfois très longues)
	private static final ConcurrentHashMap<String, SoftReference<Failure>> failures = new ConcurrentHashMap<>();

	/** Une erreur d'analyse (sans l'exception ni sa pile), et quand elle s'est produite (System.nanoTime). */
	private record AnalysisFailure(long signature, Location location, Error error, String[] parameters, long time) {

		boolean expired() {
			return error == Error.AI_TIMEOUT && System.nanoTime() - time > TIMEOUT_RETRY_MS * 1_000_000;
		}
	}

	private static final ConcurrentHashMap<String, SoftReference<AnalysisFailure>> analysisFailures = new ConcurrentHashMap<>();

	static final long TIMEOUT_RETRY_MS = 10 * 60 * 1000;

	private static final String JDK = Runtime.version().toString();

	/** Rien d'autre qu'une LeekScriptException et ce qu'elle contient ne se relit. */
	private static final ObjectInputFilter FILTER = ObjectInputFilter.Config.createFilter(
		"maxdepth=8;leekscript.compiler.LeekScriptException;leekscript.common.Error;java.lang.*;java.util.*;!*");

	/** La signature des sources, avec les options, le backend et le JDK (javac) de la compilation. */
	static long signature(long sourceSignature, AIFile file, Options options) {
		return sourceSignature * 31 + Objects.hash(options.version(), options.strict(), options.enableOperations(), options.useExtra(),
			file.getRootClass(), BytecodeBackend.enabled(), BytecodeBackend.comparing(), JDK);
	}

	/** L'erreur de la compilation précédente du même programme (une instance neuve), ou null. */
	static LeekScriptException get(String className, File disk, long signature) {
		var ref = failures.get(className);
		var failure = ref != null ? ref.get() : null;
		if (failure == null) {
			failure = read(disk);
			if (failure != null) failures.put(className, new SoftReference<>(failure));
			else if (ref != null) failures.remove(className, ref);
		}
		return failure != null && failure.signature == signature ? deserialize(failure.exception) : null;
	}

	/** Seule une erreur du programme (LeekScriptException#isDeterministic) : pas une écriture ou un chargement raté, ni javac interrompu ou en panne. */
	static void put(String className, File disk, long signature, LeekScriptException e) {
		if (!e.isDeterministic()) return;
		var bytes = new ByteArrayOutputStream();
		try (var out = new ObjectOutputStream(bytes)) {
			out.writeObject(e);
		} catch (IOException ex) {
			return;
		}
		var failure = new Failure(signature, bytes.toByteArray());
		failures.put(className, new SoftReference<>(failure));
		write(disk, failure);
	}

	/** L'erreur d'analyse précédente du même programme, ou null. */
	static LeekCompilerException getAnalysis(String className, long signature) {
		var ref = analysisFailures.get(className);
		var failure = ref != null ? ref.get() : null;
		if (failure == null || failure.signature != signature || failure.expired()) {
			if (ref != null) analysisFailures.remove(className, ref);
			return null;
		}
		return new LeekCompilerException(failure.location, failure.error, failure.parameters);
	}

	static void putAnalysis(String className, long signature, LeekCompilerException e) {
		analysisFailures.put(className, new SoftReference<>(new AnalysisFailure(signature, e.getLocation(), e.getError(), e.getParameters(), System.nanoTime())));
	}

	/** Le programme a compilé : son ancienne erreur ne sert plus. */
	static void remove(String className, File disk) {
		failures.remove(className);
		analysisFailures.remove(className);
		try {
			Files.deleteIfExists(disk.toPath());
		} catch (IOException e) {
			// (une signature différente l'écarte de toute façon)
		}
	}

	private static LeekScriptException deserialize(byte[] exception) {
		try (var in = new ObjectInputStream(new ByteArrayInputStream(exception))) {
			in.setObjectInputFilter(FILTER);
			return (LeekScriptException) in.readObject();
		} catch (Exception e) {
			return null;
		}
	}

	private static void write(File disk, Failure failure) {
		try {
			// (écrit à côté puis renommé : un autre processus sur le même dossier ne lit jamais un fichier à moitié écrit)
			var temporary = Files.createTempFile(disk.getParentFile().toPath(), disk.getName(), ".tmp");
			try {
				try (var out = new DataOutputStream(Files.newOutputStream(temporary))) {
					out.writeLong(failure.signature);
					out.write(failure.exception);
				}
				Files.move(temporary, disk.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} finally {
				Files.deleteIfExists(temporary);
			}
		} catch (IOException e) {
			// (sans le fichier, la compilation suivante dans un autre processus refait l'erreur)
		}
	}

	/** Null si le fichier manque ou est illisible : on recompile. */
	private static Failure read(File disk) {
		// (la plupart des programmes n'ont jamais échoué : pas d'exception pour un fichier absent)
		if (!disk.exists()) return null;
		try (var in = new DataInputStream(Files.newInputStream(disk.toPath()))) {
			return new Failure(in.readLong(), in.readAllBytes());
		} catch (IOException e) {
			return null;
		}
	}
}
