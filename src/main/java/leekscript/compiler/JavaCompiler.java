package leekscript.compiler;

import java.io.File;
import java.io.IOException;
import java.io.StringWriter;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.SoftReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import leekscript.common.Error;
import leekscript.compiler.bytecode.BytecodeBackend;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.runner.AI;

import javax.tools.ToolProvider;

public class JavaCompiler {

	private static class AIClassEntry {
		Class<?> clazz;
		long signature;
		long bytecodeSize;
		public AIClassEntry(Class<?> clazz, long signature, long bytecodeSize) {
			this.clazz = clazz;
			this.signature = signature;
			this.bytecodeSize = bytecodeSize;
		}
	}

	// SoftReference avec nom de classe pour le logging
	private static class AIClassSoftReference extends SoftReference<AIClassEntry> {
		final String className;
		public AIClassSoftReference(String className, AIClassEntry entry, ReferenceQueue<AIClassEntry> queue) {
			super(entry, queue);
			this.className = className;
		}
	}

	/** Dossier du cache disque par défaut, relatif au dossier courant (cf setCacheDirectory). */
	public final static String IA_PATH = "ai";
	private static volatile File cacheDirectory = new File(IA_PATH);
	/** Null sur un JRE sans javac : seul le backend bytecode compile alors. */
	private static final javax.tools.JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
	private static final Semaphore compileSemaphore = new Semaphore(4);
	private static String classpath;
	private static List<String> arguments = new ArrayList<>();
	private static ConcurrentHashMap<String, AIClassSoftReference> aiCache = new ConcurrentHashMap<>();
	private static ReferenceQueue<AIClassEntry> refQueue = new ReferenceQueue<>();
	// AIFile contient des champs mutables (errors, tokens, compiledCode) partagés via le cache global
	// DbFileSystem ; sans lock, deux threads compilant le même AI en parallèle racent dessus.
	// Une entrée par classe en cours de compilation, retirée par le dernier qui la tient.
	private static final ConcurrentHashMap<String, CompilationLock> compilationLocks = new ConcurrentHashMap<>();

	/** Verrou de la compilation d'une classe, et combien de compilations le tiennent ou l'attendent. */
	private static final class CompilationLock {
		int users = 1;
	}

	/**
	 * Lâcher l'analyse d'un programme une fois sa classe produite : ses jetons et l'AST qu'ils
	 * retiennent, ses classes, son Java et ses lignes (déjà écrits sur le disque avec le cache). Le
	 * graphe des includes ne garde pas non plus les jetons qu'il lexe : une compilation suivante relexe
	 * (~6 ms par Mo de source), alors que des jetons gardés pèsent ~16 octets par octet de source. Pour
	 * qui ne fait que lancer des IA ; ce qui lit ces champs après coup (éditeur, tests) les garde,
	 * c'est le défaut. Propriété `leekscript.releaseAnalysis=true`.
	 */
	private static volatile boolean releaseAnalysis = Boolean.getBoolean("leekscript.releaseAnalysis");

	public static void setReleaseAnalysis(boolean release) {
		releaseAnalysis = release;
	}

	static boolean releasesAnalysis() {
		return releaseAnalysis;
	}

	/**
	 * Les jetons du programme déliés de l'AST et retirés de ses fichiers. Rien de l'analyse ne lit
	 * l'expression d'un jeton (seul l'éditeur le fait), et qui les lit sans le verrou (graphe des
	 * includes, en-tête d'un package) garde sa propre référence : qu'il les voie à ce moment ne change
	 * rien. Les compilations d'un fichier, elles, se font toutes sous le verrou de son propriétaire.
	 */
	private static void releaseProgram(IACompiler compiler) {
		var main = compiler.getMainBlock();
		if (main != null) main.releaseReadTokens();
	}

	/** Fichier du cache disque de la classe de `file`. */
	private static File cacheFile(AIFile file, String extension) {
		return new File(cacheDirectory, file.getJavaClass() + extension);
	}

	/**
	 * Où se range le cache disque des classes compilées (IA_PATH par défaut). Les classes s'y
	 * rechargent sans recompilation : seul l'utilisateur qui lance les IA doit pouvoir y écrire.
	 */
	public static void setCacheDirectory(File directory) {
		cacheDirectory = directory;
		// Un cache à l'utilisateur survit aux mises à jour du jar : la signature prend aussi le classpath
		// (le serveur, lui, vide le sien quand ses classes changent)
		cacheFingerprint = classpathFingerprint();
	}

	/**
	 * Le dossier de cache de l'utilisateur pour l'application `name` : `$XDG_CACHE_HOME/name`, sinon
	 * `%LOCALAPPDATA%\name` (Windows), `~/Library/Caches/name` (macOS) ou `~/.cache/name`. Créé au
	 * besoin, lisible par l'utilisateur seul quand le système de fichiers a des droits POSIX.
	 */
	public static File userCacheDirectory(String name) throws IOException {
		String base = System.getenv("XDG_CACHE_HOME");
		if (base == null || base.isEmpty() || !Paths.get(base).isAbsolute()) {
			var os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
			var home = System.getProperty("user.home");
			var localAppData = System.getenv("LOCALAPPDATA");
			if (os.startsWith("windows") && localAppData != null && !localAppData.isEmpty()) base = localAppData;
			else if (os.startsWith("mac")) base = Paths.get(home, "Library", "Caches").toString();
			else base = Paths.get(home, ".cache").toString();
		}
		var directory = Paths.get(base, name);
		if (!Files.isDirectory(directory)) {
			Files.createDirectories(directory);
			try {
				Files.setPosixFilePermissions(directory, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
			} catch (UnsupportedOperationException e) {
				// Pas de droits POSIX (Windows) : le profil de l'utilisateur est déjà à lui seul
			}
		}
		return directory.toFile();
	}

	/** Sous-dossier des écritures en cours : sur le même disque que le cache (renommage atomique), à part pour ne lister que lui. */
	private static final String TEMPORARY_DIRECTORY = ".tmp";
	/** Dossier de cache dont les fichiers temporaires abandonnés ont été supprimés. */
	private static volatile File swept = null;

	/**
	 * Supprime, une fois par dossier de cache, les fichiers temporaires de plus d'une heure : ceux
	 * d'un processus arrêté entre l'écriture et le renommage.
	 */
	private static void sweepTemporaryFiles() {
		var directory = cacheDirectory;
		if (directory.equals(swept)) return;
		swept = directory;
		long limit = System.currentTimeMillis() - 3600_000;
		try (var files = Files.newDirectoryStream(new File(directory, TEMPORARY_DIRECTORY).toPath())) {
			for (var file : files) {
				try {
					if (Files.getLastModifiedTime(file).toMillis() < limit) Files.deleteIfExists(file);
				} catch (IOException e) {
					// Supprimé entre-temps ou illisible : laissé
				}
			}
		} catch (IOException e) {
			// Dossier illisible : rien à nettoyer
		}
	}

	/** Écrit `bytes` dans `target` d'un coup : qui le lit voit l'ancien contenu ou le nouveau, jamais un mélange. */
	private static void writeAtomically(File target, byte[] bytes) throws IOException {
		var temporaries = target.toPath().toAbsolutePath().getParent().resolve(TEMPORARY_DIRECTORY);
		Files.createDirectories(temporaries);
		var temporary = Files.createTempFile(temporaries, null, null);
		try {
			Files.write(temporary, bytes);
			try {
				Files.move(temporary, target.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			} catch (java.nio.file.AtomicMoveNotSupportedException e) {
				Files.move(temporary, target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			}
		} finally {
			Files.deleteIfExists(temporary);
		}
	}

	public static int getCacheSize() {
		return aiCache.size();
	}

	static {
		classpath = System.getProperty("java.class.path");
		arguments.addAll(Arrays.asList("-classpath", classpath, "-nowarn"));

		// Thread de monitoring des classes libérées par le GC
		Thread monitor = new Thread(() -> {
			while (true) {
				try {
					// Bloque jusqu'à ce qu'une référence soit collectée
					var ref = (AIClassSoftReference) refQueue.remove();
					System.err.println("[SoftRef GC] Class " + ref.className + " was garbage collected");
					// Nettoie l'entrée orpheline du cache
					aiCache.remove(ref.className);
				} catch (InterruptedException e) {
					break;
				}
			}
		}, "AICache-GC-Monitor");
		monitor.setDaemon(true);
		monitor.start();
	}

	/** Signature du cache disque et taille du bytecode, notée sur la 2e ligne. */
	private record CachedSignature(long signature, long bytecodeSize) {}

	/** Null si le fichier manque, est illisible ou n'a pas la taille du bytecode : le cache disque ne sert pas. */
	private static CachedSignature readSignatureFile(File f) {
		if (!f.exists()) return null;
		try {
			var lines = java.nio.file.Files.readString(f.toPath()).trim().split("\n");
			return lines.length > 1 ? new CachedSignature(Long.parseLong(lines[0].trim()), Long.parseLong(lines[1].trim())) : null;
		} catch (Exception e) {
			return null;
		}
	}

	private static void writeSignatureFile(File f, long sig, long bytecodeSize) {
		try {
			writeAtomically(f, (sig + "\n" + bytecodeSize).getBytes(StandardCharsets.UTF_8));
		} catch (Exception e) {
			// best effort : disk cache won't validate next run, but RAM cache still works
		}
	}

	/**
	 * Empreinte du classpath (chemin, taille et date de chaque entrée) : un autre jar de leekscript
	 * ou du générateur produit d'autres classes pour le même source. 0 avec le cache par défaut.
	 */
	private static volatile long cacheFingerprint = 0;

	private static long classpathFingerprint() {
		long hash = Runtime.version().toString().hashCode();
		for (var entry : System.getProperty("java.class.path", "").split(java.util.regex.Pattern.quote(File.pathSeparator))) {
			var f = new File(entry);
			hash = hash * 31 + entry.hashCode();
			hash = hash * 31 + f.length();
			hash = hash * 31 + f.lastModified();
		}
		return hash;
	}

	/** Le SHA-256 (64 premiers bits) du dernier source haché par classe, tant que ce source est en mémoire. */
	private record SourceHash(java.lang.ref.WeakReference<String> code, long hash) {}
	private static final ConcurrentHashMap<String, SourceHash> sourceHashes = new ConcurrentHashMap<>();

	/** Les 64 premiers bits du SHA-256 du source du fichier ; recalculé seulement quand son texte change. */
	private static long sourceHash(AIFile file) {
		var code = file.getCode();
		if (code == null) return 0;
		var known = sourceHashes.get(file.getJavaClass());
		if (known != null && known.code().get() == code) return known.hash();
		try {
			var digest = java.security.MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8));
			long hash = java.nio.ByteBuffer.wrap(digest).getLong();
			sourceHashes.put(file.getJavaClass(), new SourceHash(new java.lang.ref.WeakReference<>(code), hash));
			return hash;
		} catch (java.security.NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	/**
	 * Signature d'un programme compilé : son mtime, le chemin et le mtime de chacun de ses includes
	 * (transitifs), les options de compilation, et pour un cache de l'utilisateur (cf
	 * setCacheDirectory) le SHA-256 de son source et l'empreinte du classpath. Le cache se
	 * valide par égalité : un mtime qui recule, un include ajouté, supprimé ou renommé, une autre
	 * option ou un autre jar donnent une autre valeur.
	 *
	 * Les includes se demandent toujours au FileSystem : AIFile.includedAIs peut être périmé (vide
	 * quand un include ne se résolvait pas, jamais rafraîchi ensuite).
	 */
	// Les tests d'un module (`options.tests()`) n'ont pas les classes de son IA de combat (les
	// dépendances de test en plus) : chacun sa signature, l'un ne se charge jamais pour l'autre
	private static long signature(AIFile file, Options options) {
		var fs = LeekScript.getFileSystem();
		long sig = file.getTimestamp();
		if (options.tests()) sig = sig * 31 + 1;
		sig = sig * 31 + sourceHash(file);
		sig = CompileFailureCache.signature(sig, file, options);
		// Cache de l'utilisateur : ses fichiers peuvent changer sans changer de date (copie, archive)
		if (cacheFingerprint != 0) sig = (sig * 31 + sourceHash(file)) * 31 + cacheFingerprint;
		var includes = fs != null ? fs.loadIncludedAIs(file) : null;
		if (includes == null || fs == null) return sig;
		// Polynomial hash, position-dependent : un git pull qui pousse main.mtime ==
		// include.mtime ne se cancel pas (XOR le ferait). Sort des includes par path
		// car l'itération d'un Set n'est pas déterministe.
		var sorted = new ArrayList<>(includes);
		sorted.sort(java.util.Comparator.comparing(AIFile::getPath));
		for (var inc : sorted) {
			sig = sig * 31 + inc.getPath().hashCode();
			sig = sig * 31 + fs.getAITimestamp(inc);
		}
		return sig;
	}

	/** Début d'une archive des classes d'un programme (cf writeClasses). */
	private static final int CLASSES_MAGIC = 0x4c57_4331;

	/**
	 * Les classes d'un programme sans package (l'IA et ses classes internes) en un seul fichier,
	 * écrit d'un coup, sa signature en tête. Rechargées toutes ensemble : une recompilation qui le
	 * remplace ne change rien à une IA déjà chargée, et deux noms qui ne diffèrent que par la casse
	 * (`class a`, `class A`) ne se confondent pas sur un disque insensible à la casse.
	 */
	private static void writeClasses(File target, long signature, Map<String, byte[]> classes) throws IOException {
		var bytes = new java.io.ByteArrayOutputStream();
		try (var out = new java.io.DataOutputStream(bytes)) {
			out.writeInt(CLASSES_MAGIC);
			out.writeLong(signature);
			out.writeInt(classes.size());
			for (var entry : new java.util.TreeMap<>(classes).entrySet()) {
				out.writeUTF(entry.getKey());
				out.writeInt(entry.getValue().length);
				out.write(entry.getValue());
			}
		}
		writeAtomically(target, bytes.toByteArray());
	}

	/** Les classes de l'archive `file` si elle a la signature `signature`, sinon null. */
	private static Map<String, byte[]> readClasses(File file, long signature) {
		try (var in = new java.io.DataInputStream(new java.io.BufferedInputStream(Files.newInputStream(file.toPath())))) {
			if (in.readInt() != CLASSES_MAGIC || in.readLong() != signature) return null;
			int count = in.readInt();
			long fileLength = file.length();
			var classes = new java.util.HashMap<String, byte[]>();
			for (int i = 0; i < count; i++) {
				var name = in.readUTF();
				int length = in.readInt();
				if (length < 0 || length > fileLength) return null;
				var bytes = new byte[length];
				in.readFully(bytes);
				classes.put(name, bytes);
			}
			return classes;
		} catch (IOException | RuntimeException e) {
			return null;
		}
	}

	/** Sous-dossier du cache disque où se rangent les groupes compilés des programmes à packages. */
	public static final String PACKAGES_PATH = "p";

	/**
	 * Les classes d'un programme à packages, lues des dossiers de cache que liste son manifeste ;
	 * null si l'un d'eux manque (ménage du cache) : le programme se recompile. Elles sont lues
	 * d'un coup : le ménage peut ensuite supprimer ces dossiers sans rien retirer à une IA chargée.
	 */
	private static Map<String, byte[]> readPackagedClasses(File manifest) {
		try {
			var classes = new java.util.HashMap<String, byte[]>();
			for (var line : java.nio.file.Files.readAllLines(manifest.toPath())) {
				if (!line.isEmpty()) classes.putAll(PackageCache.load(new File(line)));
			}
			return classes;
		} catch (IOException e) {
			return null;
		}
	}

	/**
	 * Note où sont les classes du programme sur le disque : dans les dossiers `packages` (programme
	 * à packages), sinon dans son archive (cf writeClasses). Un programme qui change de sorte ne doit pas retrouver
	 * ses classes de l'autre sorte, périmées. `packages` null : un de ses groupes n'est pas en cache.
	 */
	private static void writeManifest(File manifest, File flatClasses, boolean hasPackages, List<File> packages) throws LeekScriptException {
		try {
			if (hasPackages) Files.deleteIfExists(flatClasses.toPath());
			if (hasPackages && packages != null) {
				writeAtomically(manifest, packages.stream().map(File::getPath).collect(java.util.stream.Collectors.joining("\n")).getBytes(StandardCharsets.UTF_8));
			} else {
				manifest.delete();
			}
		} catch (IOException e) {
			throw new LeekScriptException(Error.CANNOT_WRITE_AI, e.getMessage());
		}
	}

	/** Un chargeur de classes à lui pour chaque IA, qui lit leur bytecode en mémoire. */
	public static ClassLoader inMemoryLoader(Map<String, byte[]> classes) {
		// Le bytecode d'une classe ne sert qu'à la définir : il n'est pas gardé avec elle
		var pending = new java.util.concurrent.ConcurrentHashMap<>(classes);
		return new ClassLoader() {
			@Override
			protected Class<?> findClass(String name) throws ClassNotFoundException {
				var bytes = pending.remove(name);
				if (bytes == null) throw new ClassNotFoundException(name);
				return defineClass(name, bytes, 0, bytes.length);
			}
		};
	}

	/** Les classes compilées d'un programme, les dossiers du cache des packages qui les portent (null hors packages, ou hors cache), les unités compilées cette fois. */
	private record Compiled(Map<String, byte[]> classes, List<File> directories, List<String> units) {}

	/** Le programme par javac : chaque package par le cache des packages, sinon toutes les unités ensemble. */
	private static Compiled compileJavac(AIFile file, Options options) throws LeekScriptException {
		if (file.getCompiledCode().hasPackages()) {
			var result = packageCache(file, options).compile((units, classpath) -> javac(file, units, classpath));
			return new Compiled(result.classes, result.directories, result.compiled);
		}
		var units = allUnits(file);
		return new Compiled(javac(file, units, List.of()), null, units.stream().map(PackageCache.Unit::className).toList());
	}

	/** Le cache des packages du programme compilé par javac, ses groupes posés (cf bytecodePackageCache). */
	private static PackageCache packageCache(AIFile file, Options options) {
		var code = file.getCompiledCode();
		var cache = new PackageCache(new File(cacheDirectory, PACKAGES_PATH), options.useCache());
		cache.add(PackageCache.PROGRAM_GROUP, file.getJavaClass(), code.getJavaCode());
		for (var module : code.getModules()) cache.add(module.group(), module.className(), module.javaCode());
		return cache;
	}

	/**
	 * Le cache des packages d'un programme écrit par le backend bytecode : chaque classe de premier
	 * niveau sous l'empreinte de son bytecode et de celui de ses classes internes (il n'y a pas de Java).
	 * Deux groupes au même bytecode sont interchangeables ; les interfaces lues des autres groupes
	 * restent vérifiées par le cache.
	 */
	private static PackageCache bytecodePackageCache(BytecodeBackend.Result bytecode, Options options) {
		// Les classes de chaque racine (elle et ses classes internes), en un passage
		var byRoot = new java.util.HashMap<String, java.util.TreeMap<String, byte[]>>();
		for (var entry : bytecode.classes().entrySet()) {
			byRoot.computeIfAbsent(PackageCache.topLevel(entry.getKey()), k -> new java.util.TreeMap<>()).put(entry.getKey(), entry.getValue());
		}
		var cache = new PackageCache(new File(cacheDirectory, PACKAGES_PATH), options.useCache(), "bytecode");
		for (var root : bytecode.roots().entrySet()) {
			cache.add(root.getValue(), root.getKey(), PackageCache.fingerprint(byRoot.getOrDefault(root.getKey(), new java.util.TreeMap<>())));
		}
		return cache;
	}

	/** L'unité de la classe de l'IA, puis une par classe de module : compilées ensemble (elles se lisent l'une l'autre). */
	private static List<PackageCache.Unit> allUnits(AIFile file) {
		var code = file.getCompiledCode();
		var units = new ArrayList<PackageCache.Unit>();
		units.add(new PackageCache.Unit(file.getJavaClass(), code.getJavaCode()));
		for (var module : code.getModules()) units.add(new PackageCache.Unit(module.className(), module.javaCode()));
		return units;
	}

	/** Les classes des unités `units` (chacune et ses classes internes), parmi celles d'un programme. */
	private static Map<String, byte[]> ofUnits(Map<String, byte[]> classes, List<PackageCache.Unit> units) {
		var names = new java.util.HashSet<String>();
		for (var unit : units) names.add(unit.className());
		var result = new java.util.HashMap<String, byte[]>();
		for (var entry : classes.entrySet()) {
			if (names.contains(PackageCache.topLevel(entry.getKey()))) result.put(entry.getKey(), entry.getValue());
		}
		return result;
	}

	/**
	 * Compile des sources Java en mémoire, les dossiers de `classpath` en plus du classpath du
	 * compilateur : nom de classe -> bytecode. Une erreur de javac est rapportée sur la ligne
	 * LeekScript de la première classe fautive, qu'elle soit celle de l'IA ou celle d'un module.
	 */
	private static Map<String, byte[]> javac(AIFile file, List<PackageCache.Unit> units, List<File> classpath) throws LeekScriptException {
		if (compiler == null) {
			throw new LeekScriptException(Error.COMPILE_JAVA, "No Java compiler (javac) in this runtime: run with a JDK, not a JRE");
		}
		SimpleFileManager fileManager;
		var output = new StringWriter();
		boolean result;
		try {
			compileSemaphore.acquire();
			try {
				fileManager = new SimpleFileManager(compiler.getStandardFileManager(null, null, null));
				var compilationUnits = new ArrayList<SimpleSourceFile>();
				for (var unit : units) {
					compilationUnits.add(new SimpleSourceFile(unit.className() + ".java", unit.javaCode()));
				}
				var options = arguments;
				if (!classpath.isEmpty()) {
					var path = new StringBuilder(JavaCompiler.classpath);
					for (var directory : classpath) path.append(File.pathSeparator).append(directory.getPath());
					options = new ArrayList<>(arguments);
					options.set(arguments.indexOf("-classpath") + 1, path.toString());
				}
				var task = compiler.getTask(output, fileManager, null, options, null, compilationUnits);
				result = task.call();
			} finally {
				compileSemaphore.release();
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new LeekScriptException(Error.COMPILE_JAVA, "Compilation interrupted");
		}

		if (!result) {
			var errors = output.toString();
			int javaLine = -1;
			// La première erreur, dans la classe de l'IA ou dans celle d'un de ses modules
			var javaCode = file.getCompiledCode().getJavaCode();
			var linesMap = file.getCompiledCode().getLinesMap();
			Pattern r = Pattern.compile("(" + Pattern.quote(file.getJavaClass()) + "\\w*|" + JavaWriter.PACKAGE_CLASS_PREFIX + "\\w+)\\.java:(\\d+):");
			Matcher m = r.matcher(errors);
			if (m.find()) {
				javaLine = Integer.parseInt(m.group(2));
				for (var module : file.getCompiledCode().getModules()) {
					if (module.className().equals(m.group(1))) {
						javaCode = module.javaCode();
						linesMap = module.lines();
					}
				}
			}
			var mapping = linesMap.get(javaLine);
			String location = null;
			if (mapping != null) {
				location = file.getCompiledCode().getFiles().get(mapping.getAI()) + ":" + mapping.getLeekScriptLine();
			}

			var error = JVM_LIMIT_ERRORS.stream().anyMatch(errors::contains)
				? new LeekScriptException(Error.CODE_TOO_LARGE, errors, location)
				: new LeekScriptException(Error.COMPILE_JAVA, errors, location).details(javaExcerpt(javaCode, javaLine));
			// Une erreur de javac sur une ligne du programme, pas une panne de javac lui-même (mémoire, pile)
			if (javaLine > 0 && !errors.contains(JAVAC_CRASH)) error.deterministic();
			throw error;
		}
		var classes = new java.util.HashMap<String, byte[]>();
		for (var compiledClass : fileManager.getCompiled().values()) {
			classes.put(compiledClass.getName(), compiledClass.getCompiledBinaries());
		}
		return classes;
	}

	private static AI loadFromRamCache(AIFile file, File lines, Options options) throws LeekScriptException {
		var ref = aiCache.get(file.getJavaClass());
		var entry = ref != null ? ref.get() : null;
		if (ref != null && entry == null) {
			System.err.println("[SoftRef] Class " + file.getJavaClass() + " was garbage collected, reloading");
		}
		if (entry == null || file.getTimestamp() <= 0 || entry.signature != signature(file, options)) {
			return null;
		}
		try {
			var ai = (AI) entry.clazz.getDeclaredConstructor().newInstance();
			ai.setId(file.getId());
			ai.setFile(file);
			ai.setLinesFile(lines);
			ai.chargeCodeRAM(entry.bytecodeSize);
			return ai;
		} catch (Exception e) {
			throw new LeekScriptException(Error.CANNOT_LOAD_AI, e.getMessage());
		}
	}

	/** Début du message de javac quand il plante (mémoire, pile) : rien à voir avec le programme. */
	private static final String JAVAC_CRASH = "An exception has occurred in the compiler";

	/**
	 * Limites de la JVM atteintes par le code du joueur, dans les messages de javac : méthode de plus de
	 * 64 Ko, fonction de plus de 255 emplacements de paramètres (un integer ou un real en prend deux),
	 * classe de plus de 65 535 constantes, chaîne littérale de plus de 65 535 caractères ou octets en
	 * UTF-8. Une erreur de l'IA (CODE_TOO_LARGE), pas du serveur.
	 */
	private static final List<String> JVM_LIMIT_ERRORS = List.of("code too large", "too many parameters",
			"too many constants", "constant string too long", "too long for the constant pool");

	/** Nombre de lignes de Java généré conservées de part et d'autre de la ligne fautive. */
	private static final int EXCERPT_CONTEXT = 12;
	private static final int EXCERPT_MAX_LINE = 4000;

	/**
	 * Extrait numéroté du Java généré autour de la ligne rejetée par javac. Joint au
	 * rapport d'erreur : sans lui, un COMPILE_JAVA n'est pas diagnosticable après coup
	 * (le message javac ne montre que la ligne fautive, et le source LeekScript stocké
	 * avec l'erreur est re-téléchargé donc potentiellement différent de ce qui a été
	 * compilé). Les lignes générées peuvent être très longues : on les tronque.
	 */
	public static String javaExcerpt(String javaCode, int javaLine) {
		if (javaCode == null || javaLine <= 0) return null;
		var lines = javaCode.split("\n", -1);
		if (javaLine > lines.length) return null;
		int from = Math.max(0, javaLine - 1 - EXCERPT_CONTEXT);
		int to = Math.min(lines.length, javaLine + EXCERPT_CONTEXT);
		var sb = new StringBuilder("Java généré (lignes " + (from + 1) + "-" + to + ", `>` = ligne rejetée par javac) :\n");
		for (int i = from; i < to; i++) {
			var line = lines[i];
			if (line.length() > EXCERPT_MAX_LINE) line = line.substring(0, EXCERPT_MAX_LINE) + " […]";
			sb.append(i + 1 == javaLine ? "> " : "  ").append(i + 1).append(": ").append(line).append('\n');
		}
		return sb.toString();
	}

	public static AI compile(AIFile file, Options options) throws LeekScriptException, LeekCompilerException {

		if (options.useCache()) {
			if (!cacheDirectory.exists()) cacheDirectory.mkdirs();
			sweepTemporaryFiles();
		}

		AI cached = loadFromRamCache(file, cacheFile(file, ".lines"), options);
		if (cached != null) return cached;

		var lock = compilationLocks.compute(file.getJavaClass(), (k, l) -> {
			if (l == null) return new CompilationLock();
			l.users++;
			return l;
		});
		try {
			synchronized (lock) {
				return compileUnderLock(file, options);
			}
		} finally {
			compilationLocks.computeIfPresent(file.getJavaClass(), (k, l) -> --l.users == 0 ? null : l);
		}
	}

	private static AI compileUnderLock(AIFile file, Options options) throws LeekScriptException, LeekCompilerException {
		File compiled = cacheFile(file, ".classes");
		File lines = cacheFile(file, ".lines");
		// Sidecar storing the signature of the source set captured at compile time.
		// Disk cache validity = byte-equal sig file (signature is a non-monotonic
		// hash, can't be compared via lastModified).
		File sigFile = cacheFile(file, ".sig");
		// Programme v5 à packages : les dossiers de cache de ses groupes, un par ligne
		File manifest = cacheFile(file, ".pkgs");
		AI cached = loadFromRamCache(file, lines, options);
		if (cached != null) return cached;

		long sig = signature(file, options);
		boolean diskCache = options.useCache() && file.getTimestamp() > 0;
		// Programme v5 à packages (il a un manifeste) : ses classes sont dans les dossiers de ses
		// groupes, jamais dans une archive
		boolean packaged = options.useCache() && manifest.exists();
		var onDisk = diskCache && (packaged || compiled.exists()) ? readSignatureFile(sigFile) : null;
		var diskClasses = onDisk == null || onDisk.signature() != sig ? null
			: packaged ? readPackagedClasses(manifest) : readClasses(compiled, sig);
		if (diskClasses != null) {
			try {
				// ClassLoader éphémère par AI pour permettre le GC des classes
				var classLoader = inMemoryLoader(diskClasses);
				// Toutes chargées tout de suite, comme après une compilation : aucun bytecode gardé en attente
				for (var name : diskClasses.keySet()) {
					if (!name.equals(file.getJavaClass())) classLoader.loadClass(name);
				}
				var clazz = classLoader.loadClass(file.getJavaClass());
				var entry = new AIClassEntry(clazz, sig, onDisk.bytecodeSize());
				aiCache.put(file.getJavaClass(), new AIClassSoftReference(file.getJavaClass(), entry, refQueue));
				var ai = (AI) entry.clazz.getDeclaredConstructor().newInstance();
				ai.setId(file.getId());
				ai.setFile(file);
				ai.setLinesFile(lines);
				ai.chargeCodeRAM(entry.bytecodeSize);
				return ai;
			} catch (Exception e) {
				throw new LeekScriptException(Error.CANNOT_LOAD_AI, e.getMessage());
			}
		}

		// Un programme refusé (analyse, limite de la JVM, erreur de javac) et inchangé : la même erreur.
		// (Pas un extrait de console : chacun a sa classe, il ne se recompile jamais.)
		boolean failureCache = diskCache && file.getOwner() != LeekScript.SNIPPET_OWNER;
		File failureFile = cacheFile(file, ".err");
		long failureSig = failureCache ? CompileFailureCache.signature(sig, file, options) : 0;
		if (failureCache) {
			var failure = CompileFailureCache.get(file.getJavaClass(), failureFile, failureSig);
			if (failure != null) throw failure;
			var analysisFailure = CompileFailureCache.getAnalysis(file.getJavaClass(), failureSig);
			if (analysisFailure != null) throw analysisFailure;
		}
		try {
			var ai = compileFresh(file, options, sig);
			if (failureCache) CompileFailureCache.remove(file.getJavaClass(), failureFile);
			return ai;
		} catch (LeekScriptException e) {
			if (failureCache) CompileFailureCache.put(file.getJavaClass(), failureFile, failureSig, e);
			throw e;
		} catch (LeekCompilerException e) {
			if (failureCache) CompileFailureCache.putAnalysis(file.getJavaClass(), failureSig, e);
			throw e;
		} finally {
			// (le Java et les lignes sont sur le disque avec le cache ; un programme que javac refuse en garde des Mo)
			if (releaseAnalysis) file.setCompiledCode(null);
		}
	}

	/** Analyse, écriture et chargement des classes d'un programme absent des caches ; sous le verrou de sa compilation. */
	private static AI compileFresh(AIFile file, Options options, long sig) throws LeekScriptException, LeekCompilerException {
		File compiled = cacheFile(file, ".classes");
		File java = cacheFile(file, ".java");
		File lines = cacheFile(file, ".lines");
		File sigFile = cacheFile(file, ".sig");
		File manifest = cacheFile(file, ".pkgs");
		long t = System.nanoTime();
		var lsCompiler = new IACompiler();
		// Le Java n'est écrit que si javac compile : backend désactivé ou en comparaison, repli du backend
		boolean deferJava = BytecodeBackend.enabled() && !BytecodeBackend.comparing();
		AICode javaCode;
		long analyze_time;
		// Backend bytecode : la classe directement depuis l'AST, sans javac, quand il sait tout le programme
		BytecodeBackend.Result bytecode = null;
		// Mode `compare` : la compilation par javac (cache des packages compris), contre laquelle celle du
		// backend se vérifie, et qui sert telle quelle si elles diffèrent
		Compiled javacCompiled = null;
		long compareTime = 0;
		// De l'analyse à l'écriture des classes : un module partagé ne doit pas être réanalysé entre-temps
		synchronized (IACompiler.lock(file)) {
			try {
				javaCode = lsCompiler.compile(file, options, !deferJava);
				file.setCompiledCode(javaCode != null ? javaCode : new AICode("", "", new java.util.TreeMap<>(), new ArrayList<>()));
				analyze_time = System.nanoTime() - t;

				if (BytecodeBackend.enabled()) {
					t = System.nanoTime();
					bytecode = BytecodeBackend.compile(lsCompiler.getMainBlock(), file, file.getJavaClass(), options);
					analyze_time += System.nanoTime() - t;
					if (bytecode != null && BytecodeBackend.comparing()) {
						t = System.nanoTime();
						javacCompiled = compileJavac(file, options);
						if (BytecodeBackend.differs(file, javacCompiled.classes(), bytecode)) bytecode = null;
						compareTime = System.nanoTime() - t;
					}
				}
				if (bytecode == null && javaCode == null) {
					// Repli du backend : javac compile, sur le Java de la même analyse. Sans comptage par groupe
					// (cf OpsGroups) : seul le backend vérifie le code des expressions dites muettes
					t = System.nanoTime();
					var groups = OpsGroups.override.get();
					OpsGroups.override.set(false);
					try {
						javaCode = lsCompiler.writeJava(file, options);
					} finally {
						if (groups == null) OpsGroups.override.remove();
						else OpsGroups.override.set(groups);
					}
					file.setCompiledCode(javaCode);
					analyze_time += System.nanoTime() - t;
				}
			} finally {
				if (releaseAnalysis) releaseProgram(lsCompiler);
			}
		}
		boolean javaWritten = javaCode != null;
		if (javaWritten && javaCode.getJavaCode().isEmpty()) {
			throw new LeekScriptException(Error.TRANSPILE_TO_JAVA, "No java generated!");
		}

		if (options.useCache()) {
			// (le Java seulement s'il a été écrit ; un ancien fichier d'une compilation javac ne doit pas rester)
			try {
				if (javaWritten) {
					writeAtomically(java, file.getCompiledCode().getJavaCode().getBytes(StandardCharsets.UTF_8));
					for (var module : file.getCompiledCode().getModules()) {
						// (le Java d'un module de package s'écrit avec ses classes, dans le cache des packages)
						if (!module.group().equals(PackageCache.PROGRAM_GROUP)) continue;
						writeAtomically(new File(cacheDirectory, module.className() + ".java"), module.javaCode().getBytes(StandardCharsets.UTF_8));
					}
				} else {
					// (celui de l'IA et ceux de ses modules hors package, qu'une compilation javac a pu laisser)
					for (var className : bytecode.roots().keySet()) Files.deleteIfExists(new File(cacheDirectory, className + ".java").toPath());
				}
			} catch (IOException e) {
				throw new LeekScriptException(Error.CANNOT_WRITE_AI, e.getMessage());
			}

			// Les lignes du Java ; celles du backend sont dans ses classes (cf SourceLines)
			try {
				if (bytecode == null) {
					writeAtomically(lines, file.getCompiledCode().getLines().getBytes(StandardCharsets.UTF_8));
				} else {
					Files.deleteIfExists(lines.toPath());
				}
			} catch (IOException e) {
				throw new LeekScriptException(Error.CANNOT_WRITE_AI, e.getMessage());
			}
		}

		t = System.nanoTime();
		var code = file.getCompiledCode();
		boolean hasPackages = bytecode != null ? bytecode.hasPackages() : code.hasPackages();
		// Les classes du backend telles quelles, déjà vérifiées : sans package, ou sans cache disque
		// (le cache des packages ne servirait qu'à les hacher pour rien)
		boolean direct = bytecode != null && (!hasPackages || !options.useCache());
		Map<String, byte[]> classes;
		List<File> packageDirectories = null;
		code.setBytecode(bytecode != null);
		if (direct) {
			classes = bytecode.classes();
			code.setJavacUnits(new ArrayList<>(classes.keySet().stream().filter(name -> !name.contains("$")).toList()));
		} else if (bytecode != null) {
			// v5 : chaque package se compile et se cache à part (cf PackageCache) ; le backend a déjà
			// écrit toutes les classes, le cache prend celles des groupes à refaire
			var written = bytecode;
			var result = bytecodePackageCache(written, options).compile((units, classpath) -> ofUnits(written.classes(), units));
			classes = result.classes;
			packageDirectories = result.directories;
			code.setJavacUnits(result.compiled);
		} else {
			// (déjà compilé par javac en mode `compare`)
			var compiledByJavac = javacCompiled != null ? javacCompiled : compileJavac(file, options);
			classes = compiledByJavac.classes();
			packageDirectories = compiledByJavac.directories();
			code.setJavacUnits(compiledByJavac.units());
		}
		long compile_time = System.nanoTime() - t + compareTime;

		t = System.nanoTime();
		// (le backend bytecode a déjà défini et vérifié ses classes dans un chargeur : réutilisé, sauf
		// si des groupes viennent du cache des packages)
		ClassLoader classLoader = direct && bytecode.loader() != null ? bytecode.loader() : inMemoryLoader(classes);

		long bytecodeSize = 0;
		for (var compiledClass : classes.entrySet()) {
			bytecodeSize += compiledClass.getValue().length;
		}
		// (les classes d'un programme à packages sont déjà dans les dossiers de ses groupes)
		if (options.useCache() && !hasPackages) {
			try {
				writeClasses(compiled, sig, classes);
			} catch (IOException e) {
				throw new LeekScriptException(Error.CANNOT_WRITE_AI, e.getMessage());
			}
		}
		for (var compiledClass : classes.entrySet()) {
			if (compiledClass.getKey().equals(file.getJavaClass())) continue;
			try {
				classLoader.loadClass(compiledClass.getKey());
			} catch (Exception e) {
				throw new LeekScriptException(Error.CANNOT_LOAD_AI, e.getMessage());
			}
		}
		if (options.useCache()) writeManifest(manifest, compiled, hasPackages, packageDirectories);

		try {
			var clazz = classLoader.loadClass(file.getJavaClass());
			var ai = (AI) clazz.getDeclaredConstructor().newInstance();
			long load_time = System.nanoTime() - t;

			ai.setFile(file);
			ai.setId(file.getId());
			ai.setAnalyzeTime(analyze_time);
			ai.setCompileTime(compile_time);
			ai.setLoadTime(load_time);
			ai.setLinesFile(lines);
			ai.chargeCodeRAM(bytecodeSize);

			// (la signature d'avant l'analyse : un source modifié pendant la compilation se recompilera)
			if (options.useCache()) {
				writeSignatureFile(sigFile, sig, bytecodeSize);
				aiCache.put(file.getJavaClass(), new AIClassSoftReference(file.getJavaClass(), new AIClassEntry(clazz, sig, bytecodeSize), refQueue));
			}
			return ai;
		} catch (Exception e) {
			throw new LeekScriptException(Error.CANNOT_LOAD_AI, e.getMessage());
		}
	}
}
