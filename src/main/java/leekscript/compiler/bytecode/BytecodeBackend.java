package leekscript.compiler.bytecode;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.CodeBuilder;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

import leekscript.compiler.AIFile;
import leekscript.compiler.LeekScriptException;
import leekscript.compiler.Options;
import leekscript.compiler.bloc.MainLeekBlock;

/**
 * Backend bytecode : la classe de l'IA écrite directement avec l'API Class-File du JDK, sans
 * passer par le Java et javac. Il ne traite encore qu'une partie du langage ; pour le reste,
 * {@link #compile} rend null et le programme se compile par javac comme avant.
 *
 * Activé par la propriété système `leekscript.bytecode` : `true` (le bytecode seul, repli sur javac
 * pour ce qu'il ne couvre pas), `check` (une erreur interne du backend, autre qu'une construction non
 * gérée, est levée), ou `compare` : javac compile aussi le programme, et ses classes ne servent que si
 * l'empreinte des deux diffère (cf {@link BytecodeCompare}). Un écart, ou une erreur interne (qui
 * repasse le programme par javac), va à {@link #reporter}.
 */
public final class BytecodeBackend {

	private BytecodeBackend() {}

	private static final String MODE = System.getProperty("leekscript.bytecode", "");

	/** Choix du backend pour le fil courant, au-dessus de la propriété (mode différentiel des tests). */
	public static final ThreadLocal<Boolean> override = new ThreadLocal<>();

	public static boolean enabled() {
		var forced = override.get();
		if (forced != null) return forced;
		return MODE.equals("true") || MODE.equals("check") || MODE.equals("compare");
	}

	/** Mode `compare` : chaque programme compilé aussi par javac, les deux comparés. */
	public static boolean comparing() {
		return MODE.equals("compare") && !forced();
	}

	/** Le backend imposé au fil par un test (mode différentiel) : ni comparaison ni signalement. */
	private static boolean forced() {
		return override.get() != null;
	}

	/**
	 * Où va un écart avec javac (mode `compare`) ou une erreur interne du backend (tous modes, hors
	 * backend forcé par un test) ; le programme se joue alors avec les classes de javac. Le générateur
	 * y branche son ErrorManager.
	 */
	public static volatile java.util.function.BiConsumer<AIFile, String> reporter = (file, problem) ->
		System.err.println("[bytecode] " + (file != null ? file.getPath() : "?") + " : " + problem);

	/** Mode `compare` : programmes comparés, et ceux dont l'empreinte diffère de javac. */
	public static final LongAdder compared = new LongAdder(), mismatched = new LongAdder();

	/** Mode `compare` : l'écart entre les classes de javac et celles du backend, signalé ; vrai s'il y en a un. */
	public static boolean differs(AIFile file, Map<String, byte[]> javac, Result bytecode) {
		compared.increment();
		String difference;
		try {
			difference = BytecodeCompare.difference(javac, bytecode.classes());
		} catch (RuntimeException e) {
			difference = "comparaison impossible : " + e;
		}
		if (difference == null) return false;
		mismatched.increment();
		report(file, "classes différentes de javac, " + difference);
		return true;
	}

	private static void report(AIFile file, String problem) {
		try {
			reporter.accept(file, problem);
		} catch (RuntimeException e) {
			System.err.println("[bytecode] signalement impossible : " + e);
		}
	}

	/**
	 * Hiérarchie des classes du runtime (AI, valeurs…), lue une fois pour toutes les compilations.
	 * Son cache est partagé par les compilations parallèles : `cached()` seul le tiendrait dans une HashMap.
	 */
	private static final ClassHierarchyResolver RUNTIME_HIERARCHY = ClassHierarchyResolver.defaultResolver()
		.orElse(ClassHierarchyResolver.ofClassLoading(BytecodeBackend.class.getClassLoader())).cached(ConcurrentHashMap::new);

	/** Les classes compilées, avec leurs lignes LeekScript (cf LineTable). */
	/** `loader` : les classes déjà définies et vérifiées par la JVM, à réutiliser (null en mode check). */
	/**
	 * `roots` : chaque classe de premier niveau (l'IA, puis une par module) et son groupe du cache des
	 * packages (cf PackageCache) : le package de son module, ou le groupe du programme.
	 */
	public record Result(Map<String, byte[]> classes, ClassLoader loader, Map<String, String> roots) {

		/** Le programme a un module dans un package : ses classes passent par le cache des packages. */
		public boolean hasPackages() {
			return roots.values().stream().anyMatch(group -> !group.equals(leekscript.compiler.PackageCache.PROGRAM_GROUP));
		}
	}

	// Statistiques des compilations (tests, bancs) : nombre de programmes émis, et des replis par raison
	public static final LongAdder compiled = new LongAdder();
	/** Dont les programmes v5 à modules (une classe par module). */
	public static final LongAdder compiledModules = new LongAdder();
	/** Temps passé (ns) : construction des classes, vérification. */
	public static final LongAdder buildNanos = new LongAdder(), verifyNanos = new LongAdder();
	public static final ConcurrentHashMap<String, LongAdder> fallbacks = new ConcurrentHashMap<>();
	/** Un programme par raison de repli (le plus court), pour choisir et tester la construction suivante. */
	public static final ConcurrentHashMap<String, String> examples = new ConcurrentHashMap<>();

	// Des raisons en nombre borné (un message peut porter un nom du programme) ; les exemples, qui
	// gardent le code d'une IA, seulement pour les tests et les bancs (mode check)
	private static final int MAX_REASONS = 256;

	private static void fallback(String reason, AIFile file) {
		var counter = fallbacks.get(reason);
		if (counter == null) {
			if (fallbacks.size() >= MAX_REASONS) reason = "(autres raisons)";
			counter = fallbacks.computeIfAbsent(reason, k -> new LongAdder());
		}
		counter.increment();
		var code = file.getCode();
		if (code != null && MODE.equals("check")) examples.merge(reason, code, (a, b) -> b.length() < a.length() ? b : a);
	}

	/**
	 * Le bytecode du programme, ou null s'il contient une construction que le backend ne sait pas émettre.
	 * Un programme au-delà d'une limite de la JVM est refusé (CODE_TOO_LARGE), situé à l'instruction en cours.
	 */
	public static Result compile(MainLeekBlock main, AIFile file, String className, Options options) throws LeekScriptException {
		var groups = leekscript.compiler.OpsGroups.override.get();
		try {
			// Une valeur fonction demandée à une classe de module déjà écrite : on recommence en la
			// déclarant d'avance (une par reprise, autant que le programme en a)
			var predeclared = new java.util.LinkedHashSet<leekscript.compiler.bloc.FunctionBlock>();
			// Un saut de plus de 32 Ko : on recommence en enregistrant les corps (cf BytecodeWriter.LongJumps)
			boolean record = false;
			while (true) {
				try {
					var result = build(main, file, className, options, predeclared, record);
					if (leekscript.compiler.OpsGroups.enabled()) {
						int huge = hugeMethods(result);
						if (huge > 0) {
							// Au-delà de 8 000 octets, la JVM ne compile pas une méthode (DontCompileHugeMethods) : les
							// groupes, qui grossissent le code, ne doivent pas en faire franchir le seuil à une méthode
							leekscript.compiler.OpsGroups.override.set(false);
							var without = build(main, file, className, options, predeclared, record);
							if (hugeMethods(without) < huge) result = without;
						}
					}
					compiled.increment();
					return result;
				} catch (BytecodeWriter.Retry retry) {
					if (!predeclared.add(retry.function)) throw new IllegalStateException("valeur fonction redemandée " + retry.function.getName());
				} catch (BytecodeWriter.LongJumps jumps) {
					if (record) throw new Unsupported("saut long hors d'une méthode enregistrée");
					record = true;
				} catch (leekscript.compiler.OpsGroups.Mismatch mismatch) {
					// Une expression dite muette dont le code ne l'est pas : le programme s'écrit sans groupes
					if (!leekscript.compiler.OpsGroups.enabled() || MODE.equals("check")) throw mismatch;
					if (!forced()) report(file, mismatch.getMessage());
					leekscript.compiler.OpsGroups.override.set(false);
				} catch (RuntimeException | LinkageError e) {
					// Les groupes grossissent le code : au-delà d'une limite de la JVM, on réessaie sans eux
					if (jvmLimit(e) == null || !leekscript.compiler.OpsGroups.enabled()) throw e;
					leekscript.compiler.OpsGroups.override.set(false);
				}
			}
		} catch (Unsupported e) {
			fallback(e.getMessage(), file);
			return null;
		} catch (StackOverflowError e) {
			// Le backend empile plus de cadres par nœud que JavaWriter : une expression très imbriquée
			// que javac compile encore se compile par lui
			fallback("pile du backend", file);
			return null;
		} catch (RuntimeException | LinkageError e) {
			// Limite de la JVM (méthode de plus de 64 Ko, plus de 255 emplacements de paramètres, plus de
			// 65 535 constantes) : l'IA est refusée. C'est la taille du bytecode du backend qui compte, plus celle
			// de javac (presque la même : une IA pile au seuil peut passer d'un côté et pas de l'autre)
			var limit = jvmLimit(e);
			if (limit != null) throw tooLarge(limit);
			fallback("ERREUR " + e.getClass().getName(), file);
			if (MODE.equals("check")) throw new IllegalStateException("backend bytecode : " + file.getPath(), e);
			if (!forced()) report(file, "erreur interne, " + e);
			return null;
		} finally {
			leekscript.compiler.OpsGroups.restore(groups);
			// (la dernière position émise retiendrait l'AIFile, son source et son Java, dans le fil)
			BytecodeWriter.CURRENT_LOCATION.remove();
		}
	}

	/** Le nombre de méthodes du programme que la JVM ne compile pas par défaut (plus de 8 000 octets de bytecode). */
	private static int hugeMethods(Result result) {
		int huge = 0;
		for (var bytes : result.classes().values()) {
			for (var method : java.lang.classfile.ClassFile.of().parse(bytes).methods()) {
				var code = method.findAttribute(java.lang.classfile.Attributes.code());
				if (code.isPresent() && code.get().codeLength() > 8000) huge++;
			}
		}
		return huge;
	}

	/** CODE_TOO_LARGE situé à l'instruction en cours d'émission. */
	private static LeekScriptException tooLarge(String limit) {
		var at = BytecodeWriter.CURRENT_LOCATION.get();
		return new LeekScriptException(leekscript.common.Error.CODE_TOO_LARGE, limit, at != null ? at.getFile() + ":" + at.getStartLine() : null).deterministic();
	}

	private static String jvmLimit(Throwable e) {
		for (var t = e; t != null; t = t.getCause()) {
			if (t instanceof JvmLimit) return t.getMessage();
			var message = String.valueOf(t.getMessage());
			if (message.startsWith("Code length")) return "méthode de plus de 64 Ko";
			if (message.contains("Too many arguments in method signature")) return "plus de 255 emplacements de paramètres";
			if (message.contains("is not a valid index")) return "plus de 65 535 constantes";
		}
		return null;
	}

	private static Result build(MainLeekBlock main, AIFile file, String className, Options options, java.util.Set<leekscript.compiler.bloc.FunctionBlock> predeclared, boolean recordBodies) {
		var root = JTypes.forName(file.getRootClass());
		var thisDesc = ClassDesc.of(className);
		var rootDesc = JTypes.desc(root);
		int version = main.getWordCompiler().getVersion();
		// Hiérarchie des classes générées, remplie au fil de l'écriture (stack maps, vérification)
		var hierarchy = new ConcurrentHashMap<ClassDesc, ClassDesc>();
		hierarchy.put(thisDesc, rootDesc);
		ClassHierarchyResolver generated = desc -> {
			var parent = hierarchy.get(desc);
			return parent == null ? null : ClassHierarchyResolver.ClassHierarchyInfo.ofClass(parent);
		};
		var resolver = generated.orElse(RUNTIME_HIERARCHY);
		var classFile = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(resolver));
		var writer = new BytecodeWriter(options, version, new BytecodeWriter.ClassContext(thisDesc, root, root, null), classFile, hierarchy);
		if (recordBodies) writer.recordBodies();
		writer.setPredeclaredFunctionValues(predeclared);

		long t0 = System.nanoTime();
		byte[] bytes = classFile.build(thisDesc, clb -> {
			clb.withFlags(AccessFlag.PUBLIC, AccessFlag.SUPER);
			clb.withSuperclass(rootDesc);

			writer.setClassBuilder(clb);
			// Champs, fonctions et runIA de l'IA
			main.writeBytecode(writer, options);

			// Le constructeur : super(instructions, version), puis les initialiseurs des champs
			writer.writeMethod(ConstantDescs.INIT_NAME, ClassFile.ACC_PUBLIC, List.of(), void.class, () -> {
				var cb = writer.code();
				cb.aload(0);
				cb.loadConstant(main.getInstructionCount());
				cb.loadConstant(version);
				cb.invokespecial(rootDesc, ConstantDescs.INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));
				writer.emitFieldInitializers();
				for (var statement : writer.getConstructorStatements()) writer.emitStatement(statement);
			});

			writer.writeSharedFunctions();
			GenericFunctions.write(clb, writer);
			DispatchFunctions.write(clb, writer);
			DispatchFunctions.writeOverloads(clb, writer);
			DispatchFunctions.writeFields(clb, writer);


			var files = writer.getFiles();
			clb.withMethodBody("getErrorFiles", MethodTypeDesc.of(ConstantDescs.CD_String.arrayType()), ClassFile.ACC_PROTECTED, cb -> {
				newArray(cb, files.size(), ConstantDescs.CD_String);
				for (int i = 0; i < files.size(); i++) {
					cb.dup();
					cb.loadConstant(i);
					cb.loadConstant(LineTable.errorPath(files.get(i)));
					cb.aastore();
				}
				cb.areturn();
			});
			clb.withMethodBody("getErrorFilesID", MethodTypeDesc.of(ConstantDescs.CD_int.arrayType()), ClassFile.ACC_PROTECTED, cb -> {
				cb.loadConstant(files.size());
				cb.newarray(java.lang.classfile.TypeKind.INT);
				for (int i = 0; i < files.size(); i++) {
					cb.dup();
					cb.loadConstant(i);
					cb.loadConstant(files.get(i).getId());
					cb.iastore();
				}
				cb.areturn();
			});
			writer.writeAccessors(clb);
			writer.writeStaticInit(clb);
			writer.finishClass(clb, thisDesc);
		});
		writer.markBuilt();
		// v5 : les classes des modules importés
		main.writeModulesBytecode(writer, options);
		if (writer.isMultiClass()) compiledModules.increment();

		long t1 = System.nanoTime();
		buildNanos.add(t1 - t0);
		var classes = new java.util.LinkedHashMap<String, byte[]>();
		classes.put(className, bytes);
		classes.putAll(writer.getClasses());
		// Les repères de ligne de chaque classe racine et de ses classes internes deviennent ses lignes LeekScript
		var rootWriters = new java.util.LinkedHashMap<String, BytecodeWriter>();
		var roots = new java.util.LinkedHashMap<String, String>();
		rootWriters.put(className, writer);
		roots.put(className, leekscript.compiler.PackageCache.PROGRAM_GROUP);
		for (var module : writer.getModuleWriters()) {
			var name = module.aiContext.desc.displayName();
			rootWriters.put(name, module);
			roots.put(name, module.module.group());
		}
		for (var entry : classes.entrySet()) {
			var owner = rootWriters.get(leekscript.runner.SourceLines.rootClass(entry.getKey()));
			if (owner == null || owner.lineTable() == null) throw new IllegalStateException("classe sans racine écrite : " + entry.getKey());
			owner.lineTable().apply(entry.getValue());
		}
		ClassLoader verified = null;
		if (MODE.equals("check")) {
			// Vérificateur de l'API Class-File : des messages précis, mais lent
			for (var entry : classes.entrySet()) {
				var errors = classFile.verify(entry.getValue());
				if (!errors.isEmpty()) throw new IllegalStateException("bytecode invalide (" + entry.getKey() + ") : " + errors.get(0).getMessage());
			}
		} else {
			// Celui de la JVM, natif : chaque classe définie dans un chargeur jetable puis liée, pour
			// qu'une VerifyError fasse repasser le programme par javac au lieu d'éclater en combat
			var loader = leekscript.compiler.JavaCompiler.inMemoryLoader(classes);
			verified = loader;
			for (var name : classes.keySet()) {
				try {
					// Initialisée pour être liée (vérifiée) : un initialiseur statique ne fait que créer des ContentType
					Class.forName(name, true, loader);
				} catch (ClassNotFoundException | LinkageError e) {
					throw new IllegalStateException("bytecode refusé par la JVM (" + name + ") : " + e);
				}
			}
		}
		verifyNanos.add(System.nanoTime() - t1);

		return new Result(classes, verified, roots);
	}

	private static void newArray(CodeBuilder cb, int size, ClassDesc component) {
		cb.loadConstant(size);
		cb.anewarray(component);
	}
}
