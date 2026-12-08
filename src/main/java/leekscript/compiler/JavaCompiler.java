package leekscript.compiler;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.StringWriter;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.SoftReference;
import java.net.URL;
import java.net.URLClassLoader;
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

	public final static String IA_PATH = "ai";
	private static javax.tools.JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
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
	 * Lâcher l'analyse d'un programme une fois sa classe produite : l'AST que retiennent les jetons
	 * de ses fichiers, ses classes, son Java et ses lignes (déjà écrits sur le disque avec le cache).
	 * Les jetons restent : une compilation suivante les relit tels quels. Pour qui ne fait que lancer
	 * des IA ; ce qui lit ces champs après coup (éditeur, tests) les garde, c'est le défaut.
	 * Propriété `leekscript.releaseAnalysis=true`.
	 */
	private static volatile boolean releaseAnalysis = Boolean.getBoolean("leekscript.releaseAnalysis");

	public static void setReleaseAnalysis(boolean release) {
		releaseAnalysis = release;
	}

	/**
	 * L'AST délié des jetons du programme. Rien de l'analyse ne lit l'expression d'un jeton (seul
	 * l'éditeur le fait) : qu'une autre lecture du fichier, sous le verrou ou non (graphe des
	 * includes), le voie à ce moment ne change rien.
	 */
	private static void releaseProgram(IACompiler compiler) {
		var main = compiler.getMainBlock();
		if (main != null) main.clearReadTokensAnalysis();
	}

	/** Fichier du cache disque de la classe de `file`. */
	private static File cacheFile(AIFile file, String extension) {
		return Paths.get(IA_PATH, file.getJavaClass() + extension).toFile();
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
					System.out.println("[SoftRef GC] Class " + ref.className + " was garbage collected");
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

	/**
	 * Hash stable de (entrypoint mtime, transitively-included [path, mtime]). Toute
	 * modification — mtime forward, mtime backward, fichier ajouté, fichier supprimé,
	 * include renommé — produit une valeur différente, donc le cache se valide par
	 * égalité plutôt que par max-comparaison. Un max() perd l'info quand un include
	 * disparaît ou recule en mtime alors que l'entrypoint domine déjà le max.
	 *
	 * Always asks the FileSystem for the include set rather than reusing
	 * AIFile.includedAIs : that field can be stale (set to {} when an include was
	 * unresolvable, then never refreshed) which silently wedges cache invalidation.
	 */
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
			java.nio.file.Files.writeString(f.toPath(), sig + "\n" + bytecodeSize);
		} catch (Exception e) {
			// best effort : disk cache won't validate next run, but RAM cache still works
		}
	}

	// Les tests d'un module (`options.tests()`) n'ont pas les classes de son IA de combat (les
	// dépendances de test en plus) : chacun sa signature, l'un ne se charge jamais pour l'autre
	private static long signature(AIFile file, Options options) {
		var fs = LeekScript.getFileSystem();
		long sig = file.getTimestamp();
		if (options.tests()) sig = sig * 31 + 1;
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

	/** Sous-dossier d'IA_PATH où se rangent les groupes compilés des programmes à packages. */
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
	 * à packages), sinon à plat dans IA_PATH. Un programme qui change de sorte ne doit pas retrouver
	 * ses classes de l'autre sorte, périmées. `packages` null : un de ses groupes n'est pas en cache.
	 */
	private static void writeManifest(File manifest, File flatClass, boolean hasPackages, List<File> packages) throws LeekScriptException {
		try {
			if (hasPackages) flatClass.delete();
			if (hasPackages && packages != null) {
				java.nio.file.Files.writeString(manifest.toPath(), packages.stream().map(File::getPath).collect(java.util.stream.Collectors.joining("\n")));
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
		var cache = new PackageCache(new File(IA_PATH, PACKAGES_PATH), options.useCache());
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
		var cache = new PackageCache(new File(IA_PATH, PACKAGES_PATH), options.useCache(), "bytecode");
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
			System.out.println("[SoftRef] Class " + file.getJavaClass() + " was garbage collected, reloading");
		}
		if (entry == null || file.getTimestamp() <= 0 || entry.signature != signature(file, options)) {
			return null;
		}
		try {
			var ai = (AI) entry.clazz.getDeclaredConstructor().newInstance();
			ai.setId(file.getId());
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

		var root = new File(IA_PATH);
		if (!root.exists()) root.mkdir();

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
		File compiled = cacheFile(file, ".class");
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
		// groupes, jamais à plat dans IA_PATH
		boolean packaged = options.useCache() && manifest.exists();
		var onDisk = diskCache && (packaged || compiled.exists() && compiled.length() != 0) ? readSignatureFile(sigFile) : null;
		var packagedClasses = packaged && onDisk != null && onDisk.signature() == sig ? readPackagedClasses(manifest) : null;
		if (onDisk != null && onDisk.signature() == sig && (!packaged || packagedClasses != null)) {
			try {
				// ClassLoader éphémère par AI pour permettre le GC des classes ;
				// ne pas le close, ça invaliderait la classe chargée.
				@SuppressWarnings("resource")
				var classLoader = packaged ? inMemoryLoader(packagedClasses)
					: new URLClassLoader(new URL[] { new File(IA_PATH).toURI().toURL() }, JavaCompiler.class.getClassLoader());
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
			var ai = compileFresh(file, options);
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
	private static AI compileFresh(AIFile file, Options options) throws LeekScriptException, LeekCompilerException {
		File compiled = cacheFile(file, ".class");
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
					// Repli du backend : javac compile, sur le Java de la même analyse
					t = System.nanoTime();
					javaCode = lsCompiler.writeJava(file, options);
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
					FileOutputStream javaOutput = new FileOutputStream(java);
					javaOutput.write(file.getCompiledCode().getJavaCode().getBytes(StandardCharsets.UTF_8));
					javaOutput.close();
					for (var module : file.getCompiledCode().getModules()) {
						// (le Java d'un module de package s'écrit avec ses classes, dans le cache des packages)
						if (!module.group().equals(PackageCache.PROGRAM_GROUP)) continue;
						try (var moduleOutput = new FileOutputStream(Paths.get(IA_PATH, module.className() + ".java").toFile())) { moduleOutput.write(module.javaCode().getBytes(StandardCharsets.UTF_8)); }
					}
				} else {
					// (celui de l'IA et ceux de ses modules hors package, qu'une compilation javac a pu laisser)
					for (var className : bytecode.roots().keySet()) Files.deleteIfExists(Paths.get(IA_PATH, className + ".java"));
				}
			} catch (IOException e) {
				throw new LeekScriptException(Error.CANNOT_WRITE_AI, e.getMessage());
			}

			// Les lignes du Java ; celles du backend sont dans ses classes (cf SourceLines)
			try {
				if (bytecode == null) {
					FileOutputStream javaOutput = new FileOutputStream(lines);
					javaOutput.write(file.getCompiledCode().getLines().getBytes(StandardCharsets.UTF_8));
					javaOutput.close();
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

			var bytes = compiledClass.getValue();
			bytecodeSize += bytes.length;
			// (les classes d'un programme à packages sont déjà dans les dossiers de ses groupes)
			if (options.useCache() && !hasPackages) {
				try {
					var classFile = new FileOutputStream(Paths.get(IA_PATH, compiledClass.getKey() + ".class").toFile());
					classFile.write(bytes);
					classFile.close();
				} catch (IOException e) {
					throw new LeekScriptException(Error.CANNOT_WRITE_AI, e.getMessage());
				}
			}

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

			if (options.useCache()) {
				long currentSig = signature(file, options);
				writeSignatureFile(sigFile, currentSig, bytecodeSize);
				aiCache.put(file.getJavaClass(), new AIClassSoftReference(file.getJavaClass(), new AIClassEntry(clazz, currentSig, bytecodeSize), refQueue));
			}
			return ai;
		} catch (Exception e) {
			throw new LeekScriptException(Error.CANNOT_LOAD_AI, e.getMessage());
		}
	}
}
