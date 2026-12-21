package leekscript.runner;

import leekscript.AILog;
import leekscript.Util;
import leekscript.compiler.AIFile;
import leekscript.compiler.LineMapping;
import leekscript.compiler.RandomGenerator;
import leekscript.runner.values.LegacyArrayLeekValue;
import leekscript.runner.values.MapLeekValue;
import leekscript.runner.classes.StandardClass;
import leekscript.runner.classes.StringClass;
import leekscript.runner.values.ArrayLeekValue;
import leekscript.runner.values.BooleanArrayLeekValue;
import leekscript.runner.values.LongArrayLeekValue;
import leekscript.runner.values.PrimitiveArrayLeekValue;
import leekscript.runner.values.PrimitiveArrayLeekValue.Update;
import leekscript.runner.values.RealArrayLeekValue;
import leekscript.runner.values.ClassLeekValue;
import leekscript.runner.values.FunctionLeekValue;
import leekscript.runner.values.GenericArrayLeekValue;
import leekscript.runner.values.GenericMapLeekValue;
import leekscript.runner.values.IntegerIntervalLeekValue;
import leekscript.runner.values.BigIntegerValue;
import leekscript.runner.values.IntervalLeekValue;
import leekscript.runner.values.RealIntervalLeekValue;
import leekscript.runner.values.SetLeekValue;
import leekscript.runner.values.LeekValue;
import leekscript.runner.values.LeekValueType;
import leekscript.runner.values.ObjectLeekValue;
import leekscript.runner.values.Box;
import leekscript.common.LanguageFeature;
import leekscript.common.AccessLevel;
import leekscript.common.Error;
import leekscript.common.Type;

import java.io.File;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.SplittableRandom;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.Map.Entry;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import leekscript.util.Json;

public abstract class AI {

	public static final int DOUBLE = 1;
	public static final int INT = 2;
	public static final int BOOLEAN = 3;
	public static final int STRING = 4;
	public static final int NULL = 5;
	public static final int LEGACY_ARRAY = 6;
	public static final int NUMBER = 7;
	public static final int FUNCTION = 8;
	public static final int ARRAY = 9;
	public static final int MAP = 10;
	public static final int INTERVAL = 11;
	public static final int SET = 12;

	public static final int ERROR_LOG_COST = 10000;

	// Shared StackWalker — getInstance() lookup is non-trivial per call.
	private static final StackWalker STACK_WALKER = StackWalker.getInstance();

	/**
	 * Stack frames of compiled user code (class names starting with "AI_"), up to 51
	 * — matches the truncation in {@link #getErrorMessage(StackTraceElement[])}.
	 */
	protected static StackTraceElement[] captureAITrace() {
		return STACK_WALKER.walk(s -> s
			.filter(f -> f.getClassName().startsWith("AI_"))
			.limit(51)
			.map(StackWalker.StackFrame::toStackTraceElement)
			.toArray(StackTraceElement[]::new));
	}

	protected long mOperations = 0;
	public final static int MAX_OPERATIONS = 20_000_000;
	public long maxOperations = MAX_OPERATIONS;
	// Console : ligne d'une session dont les opérations sont prises sur le plafond de la ligne courante
	Session operationsPool;

	// Pas volatile : lu et écrit par le seul fil de l'IA (pollFreedRAM y rend les RamUsage ramassés) ;
	// une écriture volatile à chaque allocation coûtait une barrière mémoire.
	protected long mRAM = 0;

	public final static int MAX_RAM = 12_500_000; // in 64 bits "quads" = 100 Mo
	// Borne des chaînes fabriquées par join, string, jsonEncode, facturés au nombre d'éléments et non à la longueur
	public final static int MAX_STRING_LENGTH = 1 << 25;
	/** Coût d'un nœud de l'arbre JSON : celui d'un caractère du texte, qui en compte au moins un par nœud. */
	public final static int JSON_NODE_OPERATIONS = 10;
	/** Caractères comparés ou copiés par opération (égalité de chaînes, chaînes fabriquées) : rien sous ce seuil. */
	public final static int STRING_CHARS_PER_OPERATION = 64;
	/** Bits d'un big_integer comparés par opération : rien sous ce seuil. */
	public final static int BIG_BITS_PER_OPERATION = 512;
	public long maxRAM = MAX_RAM;
	/** Taille d'une case de RAM, en octets : une valeur de 64 bits. */
	public static final long BYTES_PER_RAM_UNIT = 8;
	/** Mémoire que la JVM garde par octet de bytecode chargé (métadonnées de la classe, code compilé à la volée), en octets. */
	public static final long CODE_BYTES_PER_BYTECODE_BYTE = 2;
	// Part du code compilé dans mRAM, et taille de son bytecode
	private long codeRAM = 0;
	private long bytecodeSize = 0;
	// Coût d'une instance de classe sans champ, en cases : l'objet et son RamUsage. Hors de
	// NativeObjectLeekValue, dont les champs publics sont ceux de l'objet (keys, fields)
	public static final int INSTANCE_BASE_RAM = 9;

	// Référence faible vers un objet neuf, posée à chaque parcours des RamUsage : effacée, un GC a
	// tourné depuis (cf pollFreedRAMAfterGC)
	private WeakReference<Object> gcSentinel = null;
	// Les RamUsage vivants, gardés joignables jusqu'à leur libération. Tableau compact : chaque
	// RamUsage connaît sa case, le retrait y déplace le dernier (ajout et retrait en O(1), sans
	// hachage). Un HashSet coûtait ~10 % du temps d'une IA qui crée beaucoup d'objets.
	private RamUsage[] ramUsages = new RamUsage[256];
	private int ramUsagesCount = 0;
	// Suivi de la RAM coupé (Options#enableRAM) : allocateRAM rend UNTRACKED, qui ne suit ni ne compte rien
	private static final RamUsage UNTRACKED = new RamUsage(0, null);
	private boolean ramTracking = true;
	// Libération des instances de classe suivie par échantillonnage (cf allocateInstanceRAM) : chaque instance
	// d'au plus SAMPLED_INSTANCE_MAX_RAM cases l'est avec une probabilité 1 / INSTANCE_SAMPLING. Générateur créé
	// à la première instance v5 ; instanceRAM : RAM des instances échantillonnées comptée et pas encore rendue
	public static final int INSTANCE_SAMPLING = 256;
	public static final int SAMPLED_INSTANCE_MAX_RAM = 64;
	private static final double LOG_NOT_SAMPLED = Math.log(1 - 1.0 / INSTANCE_SAMPLING);
	private SplittableRandom ramSampling;
	// 1 : la première instance passe par le tirage, qui crée le générateur
	private long instancesBeforeSample = 1;
	private long instanceRAM = 0;

	// ClassValue ties cached metadata to the Class lifetime so a recompiled AI's
	// orphan Class can be GC'd. A plain Map<Class<?>, ...> would leak via the
	// strong refs from cached Method/Field back to their declaring Class.
	private static <T> ClassValue<T> classValue(java.util.function.Function<Class<?>, T> fn) {
		return new ClassValue<>() {
			@Override protected T computeValue(Class<?> clazz) { return fn.apply(clazz); }
		};
	}
	private static final ClassValue<Map<String, List<Method>>> methodCache = classValue(clazz -> {
		var cache = new HashMap<String, List<Method>>();
		for (var m : clazz.getMethods()) {
			Util.skipAccessCheck(m);
			cache.computeIfAbsent(m.getName(), k -> new ArrayList<>()).add(m);
		}
		return cache;
	});
	private static final ClassValue<java.lang.reflect.Field[]> fieldCache = classValue(Class::getFields);
	// Champs déclarés d'une classe utilisateur, des ancêtres vers la classe (affichage de string(o))
	private static final ClassValue<List<Field>> declaredFieldsCache = classValue(clazz -> {
		var classes = new ArrayList<Class<?>>();
		for (Class<?> current = clazz; current != null && current != NativeObjectLeekValue.class; current = current.getSuperclass()) {
			classes.add(0, current);
		}
		var fields = new ArrayList<Field>();
		for (var c : classes) {
			for (var f : c.getDeclaredFields()) {
				if (!f.isSynthetic()) fields.add(f);
			}
		}
		return List.copyOf(fields);
	});
	// Noms des champs publics (ni `private` ni `protected`) d'une classe utilisateur
	private static final ClassValue<List<String>> publicFieldNamesCache = classValue(clazz -> Arrays.stream(fieldCache.get(clazz))
		.filter(f -> ClassLeekValue.memberLevel(f) == AccessLevel.PUBLIC).map(Field::getName).toList());


	// Niveau d'accès (@Private, @Protected) des méthodes d'une classe utilisateur, lu une fois par méthode
	private static final ClassValue<Map<Method, AccessLevel>> methodAccessCache = classValue(clazz -> new java.util.concurrent.ConcurrentHashMap<>());
	private static final ClassValue<Map<String, Object>> singleFieldCache = classValue(clazz -> new java.util.concurrent.ConcurrentHashMap<>());
	private static final Object FIELD_NOT_FOUND = new Object();

	protected TreeMap<Integer, LineMapping> mLinesMapping = new TreeMap<>();
	/** Dans le fichier des lignes, ouvre celles d'une classe de module : `C <classe Java>`. */
	public static final String LINES_CLASS_MARK = "C";

	protected int id;
	protected int version;
	protected AILog logs;
	protected int mInstructions;
	protected RandomGenerator randomGenerator;
	private long analyzeTime;
	private long compileTime;
	private long loadTime;
	private File filesLines;
	private AIFile file;
	private int objectID = 0;

	public final ClassLeekValue valueClass;
	public final ClassLeekValue nullClass;
	public final ClassLeekValue booleanClass;
	public final ClassLeekValue integerClass;
	public final ClassLeekValue realClass;
	public final ClassLeekValue numberClass;
	public final ClassLeekValue bigintegerClass;
	public final ClassLeekValue arrayClass;
	public final ClassLeekValue legacyArrayClass;
	public final ClassLeekValue mapClass;
	public final ClassLeekValue intervalClass;
	public final ClassLeekValue setClass;
	public final ClassLeekValue stringClass;
	public final ClassLeekValue objectClass;
	public final ClassLeekValue functionClass;
	public final ClassLeekValue classClass;
	public final ClassLeekValue jsonClass;
	public final ClassLeekValue systemClass;
	public final ClassLeekValue mathClass;

	public static class RamUsage extends WeakReference<Object> {
		private int value;
		private int slot = -1;

		// Sans ReferenceQueue : son verrou, disputé au fil Reference Handler, coûtait cher (cf pollFreedRAM)
		public RamUsage(int value, Object referent) {
			super(referent);
			this.value = value;
		}

		public void add(int ram) {
			value += ram;
		}

		public void remove(int ram) {
			value -= ram;
		}

		public int getValue() {
			return value;
		}

		public void free(AI ai) {
			if (slot < 0) return; // déjà libéré
			ai.mRAM -= released(ai);
			ai.untrackRAM(this);
		}

		/** RAM rendue à la libération. */
		protected long released(AI ai) {
			return value;
		}
	}

	public class NativeObjectLeekValue implements LeekValue {

		private int id;

		public NativeObjectLeekValue() throws LeekRunException {
			this.id = AI.this.getNextObjectID();
		}

		@Override
		public int hashCode() {
			return this.id;
		}

		public Object u_keys() throws LeekRunException {
			// v5 : les champs lisibles de l'extérieur, comme `"x" in o`, même appelé depuis la classe
			// (la méthode ne connaît pas l'appelant). Jusqu'à la v4, tous
			if (version >= 5) {
				var names = publicFieldNamesCache.get(this.getClass());
				ops(1 + names.size());
				return new ArrayLeekValue(AI.this, names.toArray());
			}
			var fields = getFieldsCached(this.getClass());
			ops(1 + fields.length);
			var result = new ArrayLeekValue(AI.this);
			for (var field : fields) {
				result.push(AI.this, field.getName());
			}
			return result;
		}

		public int size() {
			return getFieldsCached(this.getClass()).length;
		}

		public String string(AI ai, Set<Object> visited) throws LeekRunException {
			return getStringBase(visited, false);
		}

		public String export(Set<Object> visited) throws LeekRunException {
			return getStringBase(visited, true);
		}

		public String getStringBase(Set<Object> visited, boolean export) throws LeekRunException {
			visited.add(this);

			var string_method = findMethod(getClass(), "u_string", 0);
			if (string_method != null) {
				try {
					var result = string_method.invoke(this);
					if (!(result instanceof String)) {
						AI.this.addSystemLog(AILog.ERROR, Error.STRING_METHOD_MUST_RETURN_STRING, new String[] { userClassName(getClass()) });
					} else {
						return AI.this.string(result, visited);
					}
				} catch (IllegalAccessException | IllegalArgumentException | InvocationTargetException e) {
					// Une erreur du string() de l'utilisateur retombe sur l'affichage des champs
					rethrowJvmError(e);
				}
			}

			var fields = declaredFieldsCache.get(getClass());

			AI.this.ops(1 + fields.size() * 2);

			var sb = new StringBuilder();
			if (!getClass().getSimpleName().equals("Object")) {
				sb.append(userClassName(getClass())).append(" ");
			}
			sb.append("{");
			boolean first = true;
			for (var field : fields) {
				if (first) first = false;
				else sb.append(", ");
				sb.append(field.getName());
				sb.append(": ");
				Object v = null;
				try {
					v = field.get(this);
				} catch (IllegalArgumentException | IllegalAccessException e) {}
				if (visited.contains(v)) {
					sb.append("<...>");
				} else {
					if (!AI.this.isPrimitive(v)) {
						visited.add(v);
					}
					if (export) {
						sb.append(AI.this.export(v, visited));
					} else {
						sb.append(AI.this.string(v, visited));
					}
				}
				AI.this.checkStringLength(sb.length());
			}
			sb.append("}");
			return AI.this.builtString(sb);
		}

		public Object toJSON(AI ai, HashSet<Object> visited) throws LeekRunException {
			if (!visited.add(this)) return null;
			try {
				var fields = new ArrayList<Field>();
				Class<?> current = getClass();
				// Les champs de l'utilisateur, sans l'identifiant interne de l'objet ; v5 : publics seulement
				while (current != null && current != NativeObjectLeekValue.class) {
					for (var f : current.getDeclaredFields()) {
						if (f.isSynthetic()) continue;
						if (version >= 5 && ClassLeekValue.memberLevel(f) != AccessLevel.PUBLIC) continue;
						fields.add(f);
					}
					current = current.getSuperclass();
				}

				var o = Json.createObject();
				for (var field : fields) {
					Object v;
					try {
						v = field.get(this);
					} catch (IllegalArgumentException | IllegalAccessException e) {
						v = null;
					}
					o.putPOJO(ai.string(field.getName()), ai.toJSON(v, visited));
				}
				return o;
			} finally {
				visited.remove(this);
			}
		}
	}

	/**
	 * Receveur interne des méthodes d'une enum (v5). Une constante d'enum est sa valeur, un entier ou
	 * une chaîne : un appel `c.m()` passe par l'objet unique de sa valeur (ClassLeekValue.enumObject),
	 * instance de la classe Java `u_<Enum>` qui étend celle-ci, et `this` y désigne `$v`. Cet objet ne
	 * sort jamais du code généré.
	 */
	public class EnumObject extends NativeObjectLeekValue {

		/** La valeur de la constante : Long ou String. */
		public Object $v;

		public EnumObject() throws LeekRunException {
			super();
		}
	}

	public AI(int instructions, int version) {
		this(instructions, version, new BasicAILog());
	}

	public AI(int instructions, int version, AILog logs) {
		this.logs = logs;
		this.mInstructions = instructions;
		this.version = version;
		this.inPlaceAddEq = LanguageFeature.IN_PLACE_ADD_EQ.enabledIn(version);

		randomGenerator = new JavaRandomGenerator();

		// MIROIR RUNTIME des classes internes. Toute classe/constante interne déclarée ici
		// DOIT l'être aussi côté compile (MainLeekBlock, pour le typage) et vice-versa,
		// sinon un `getField(xxxClass, ...)` généré ne résout pas (cf. bug Math.PI). Les
		// constantes Math viennent de la source unique LeekConstants.MATH_NAMESPACE.
		valueClass = new ClassLeekValue(this, "Value");
		nullClass = new ClassLeekValue(this, "Null", valueClass);
		booleanClass = new ClassLeekValue(this, "Boolean", valueClass);
		numberClass = new ClassLeekValue(this, "Number", valueClass);
		realClass = new ClassLeekValue(this, "Real", numberClass);
		integerClass = new ClassLeekValue(this, "Integer", realClass);
		bigintegerClass = new ClassLeekValue(this, "BigInteger", numberClass);
		arrayClass = new ClassLeekValue(this, "Array", valueClass);
		legacyArrayClass = new ClassLeekValue(this, "Array", valueClass);
		mapClass = new ClassLeekValue(this, "Map", valueClass);
		intervalClass = new ClassLeekValue(this, "Interval", valueClass);
		setClass = new ClassLeekValue(this, "Set", valueClass);
		stringClass = new ClassLeekValue(this, "String", valueClass);
		objectClass = new ClassLeekValue(this, "Object", valueClass);
		functionClass = new ClassLeekValue(this, "Function", valueClass);
		classClass = new ClassLeekValue(this, "Class", valueClass);
		jsonClass = new ClassLeekValue(this, "JSON");
		systemClass = new ClassLeekValue(this, "System");
		mathClass = new ClassLeekValue(this, "Math");

		try {
			integerClass.addStaticField(this, "MIN_VALUE", Type.INT, Long.MIN_VALUE, AccessLevel.PUBLIC, true);
			integerClass.addStaticField(this, "MAX_VALUE", Type.INT, Long.MAX_VALUE, AccessLevel.PUBLIC, true);
			realClass.addStaticField(this, "MIN_VALUE", Type.REAL, Double.MIN_VALUE, AccessLevel.PUBLIC, true);
			realClass.addStaticField(this, "MAX_VALUE", Type.REAL, Double.MAX_VALUE, AccessLevel.PUBLIC, true);
			// Constantes du namespace Math (v5) : même source LeekConstants.MATH_NAMESPACE
			// que le côté compile (MainLeekBlock), pour ne pas diverger.
			for (var c : LeekConstants.MATH_NAMESPACE) {
				mathClass.addStaticField(this, c.name(), c.getType(), c.getValue(), AccessLevel.PUBLIC, true);
			}
		} catch (LeekRunException e) {
			// No exception possible for LS2+
		}

	}

	public void setId(int id) {
		this.id = id;
	}

	public int getId() {
		return id;
	}

	// Framework de test : ce que le test en cours vérifie (null hors d'un lancement de tests)
	private leekscript.testing.TestRecorder testRecorder = null;

	public void setTestRecorder(leekscript.testing.TestRecorder recorder) {
		this.testRecorder = recorder;
	}

	public leekscript.testing.TestRecorder getTestRecorder() {
		return testRecorder;
	}

	/**
	 * Table des tests d'un module de test compilé comme point d'entrée (JSON : fonctions `@test`,
	 * `@before`, `@after`, dans l'ordre du fichier), null pour toute autre IA. Générée.
	 */
	public String getTestTable() { return null; }

	/** Appelle la fonction d'indice `index` de la table des tests. Générée. */
	public void callTestFunction(int index) throws LeekRunException {}

	// Method that can be overriden in each AI
	public void init() throws Exception {}

	// Method that can be overriden in each AI
	public void staticInit() throws Exception {}

	public int getInstructions() {
		return mInstructions;
	}

	public long operations() {
		return mOperations;
	}

	public long getOperations() {
		return mOperations;
	}

	public long getMaxOperations() {
		// Console : le plafond partagé de la session, pas la tranche de la ligne
		return operationsPool != null ? operationsPool.getMaxOperations() : maxOperations;
	}

	public long getUsedRAM() {
		pollFreedRAMAfterGC();
		return mRAM;
	}

	/**
	 * Rend la RAM des objets que le GC a déjà ramassés : libère les RamUsage dont la référence est
	 * effacée. Un parcours plutôt qu'une ReferenceQueue : le fil de l'IA disputait le verrou de la file
	 * au fil Reference Handler, qui y range chaque objet ramassé (jusqu'à 30 % du temps d'une IA qui
	 * crée beaucoup d'objets).
	 */
	private void pollFreedRAM() {
		gcSentinel = new WeakReference<>(new Object());
		for (int i = 0; i < ramUsagesCount; ) {
			var usage = ramUsages[i];
			if (usage.refersTo(null)) {
				usage.free(this); // le dernier RamUsage prend la case i
			} else {
				i++;
			}
		}
	}

	/**
	 * pollFreedRAM, seulement si un GC a tourné depuis le dernier parcours : seul un GC efface une
	 * référence faible, et getUsedRAM (1 opération) en boucle ne doit pas coûter un parcours par appel.
	 * La sentinelle, neuve, est effacée par tout GC jeune ou complet ; une fin de cycle concurrent qui
	 * n'efface que de vieux objets attend le GC suivant (checkRamOverflow parcourt alors sans condition).
	 */
	private void pollFreedRAMAfterGC() {
		if (gcSentinel == null || gcSentinel.refersTo(null)) pollFreedRAM();
	}

	public long getMaxRAM() {
		return maxRAM;
	}

	public void setMaxRAM(int maxRAM) {
		this.maxRAM = maxRAM;
	}

	public void setMaxOperations(int maxOperations) {
		this.maxOperations = maxOperations;
	}

	public AILog getLogs() {
		return logs;
	}

	public void ops(int nb) throws LeekRunException {
		// System.out.println("ops " + nb);
		mOperations += nb;
		if (mOperations >= maxOperations && (operationsPool == null || !operationsPool.grantOperations(this))) {
			throw tooMuchOperations();
		}
	}

	// Les frames de réflexion (Method.invoke…) sont dans la pile de fillInStackTrace : elles comptent dans sa limite
	private static final StackWalker OPERATIONS_STACK_WALKER = StackWalker.getInstance(StackWalker.Option.SHOW_REFLECT_FRAMES);
	// Frames que fillInStackTrace garde au plus. Lu au chargement de la classe et pas au premier TOO_MUCH_OPERATIONS,
	// qui tombe souvent au bord de la pile.
	private static final int MAX_JAVA_STACK_TRACE_DEPTH = maxJavaStackTraceDepth();

	private static int maxJavaStackTraceDepth() {
		try {
			var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean.class);
			int depth = Integer.parseInt(bean.getVMOption("MaxJavaStackTraceDepth").getValue());
			return depth > 0 ? depth : Integer.MAX_VALUE; // 0 : toute la pile
		} catch (Throwable e) {
			return 1024; // valeur par défaut de l'option
		}
	}

	/**
	 * TOO_MUCH_OPERATIONS arrive souvent une fois par tour, au fond d'une récursion : remplir
	 * puis matérialiser toute la pile Java coûtait plus cher que le reste de l'interruption.
	 * La pile de l'exception ne garde que ce que lit {@link #getErrorMessage(StackTraceElement[])} :
	 * les frames du code compilé (AI_*) parmi les MAX_JAVA_STACK_TRACE_DEPTH frames qu'aurait
	 * gardées fillInStackTrace, jusqu'à la dernière ligne LeekScript qu'il affiche. Le message
	 * est donc le même.
	 */
	private LeekRunException tooMuchOperations() {
		// Une IA qui n'est pas du LeekScript compilé (polyglotte, tests) n'a aucune frame AI_* à garder
		if (!getClass().getName().startsWith("AI_")) return new LeekRunException(Error.TOO_MUCH_OPERATIONS);
		try {
			return new TooMuchOperationsException(OPERATIONS_STACK_WALKER.walk(new OperationsTrace(this)));
		} catch (StackOverflowError | LinkageError e) {
			// Le parcours demande plus de pile que fillInStackTrace : au bord de la pile, on revient à la pile complète
			return new LeekRunException(Error.TOO_MUCH_OPERATIONS);
		}
	}

	/** Le parcours de {@link #tooMuchOperations()} : une classe et pas une lambda, liée d'avance (cf plus bas). */
	private static final class OperationsTrace implements java.util.function.Function<Stream<StackWalker.StackFrame>, StackTraceElement[]> {
		private final AI ai;

		OperationsTrace(AI ai) {
			this.ai = ai;
		}

		@Override
		public StackTraceElement[] apply(Stream<StackWalker.StackFrame> stack) {
			var frames = new ArrayList<StackTraceElement>();
			int located = 0;
			// La pile de fillInStackTrace commence à ops : on saute tooMuchOperations
			var it = stack.skip(1).limit(MAX_JAVA_STACK_TRACE_DEPTH).iterator();
			while (located < ERROR_TRACE_LINES && it.hasNext()) {
				var frame = it.next();
				if (!frame.getClassName().startsWith("AI_")) continue;
				frames.add(frame.toStackTraceElement());
				// Lignes pas encore lues (au premier message d'erreur) : pas de lecture ici, au fond de la
				// pile, toutes les frames AI_* sont gardées
				if (ai != null && ai.position(frame.getClassName(), frame.getLineNumber(), false) != null) located++;
			}
			return frames.toArray(new StackTraceElement[0]);
		}
	}

	// Le premier TOO_MUCH_OPERATIONS tombe souvent au bord de la pile : y charger les classes du parcours
	// (ou y lier une lambda) pourrait échouer, et la JVM garderait l'échec. On le fait ici, une fois.
	static {
		try {
			OPERATIONS_STACK_WALKER.walk(new OperationsTrace(null));
			new TooMuchOperationsException(new StackTraceElement[0]);
		} catch (Throwable e) {}
	}

	private static final class TooMuchOperationsException extends LeekRunException {
		private static final long serialVersionUID = 1L;

		TooMuchOperationsException(StackTraceElement[] trace) {
			super(Error.TOO_MUCH_OPERATIONS);
			setStackTrace(trace);
		}

		// La pile est posée par le constructeur
		@Override
		public synchronized Throwable fillInStackTrace() { return this; }
	}

	/**
	 * Long overload for cost computed from products of two user-controlled sizes
	 * (e.g. {@code (long) string.length() * replace.length()}). Saturates to
	 * Integer.MAX_VALUE — any cost beyond exhausts the entire budget regardless.
	 * Prefer this whenever an operand size is user-controlled to avoid silent int
	 * overflow.
	 */
	public void ops(long nb) throws LeekRunException {
		ops((int) Math.min(nb, Integer.MAX_VALUE));
	}

	public <T> T ops(T x, int nb) throws LeekRunException {
		ops(nb);
		return x;
	}

	/**
	 * ops(T, int) sans surcharge, pour un argument dont javac déduit le type : il n'a aucune
	 * candidate à départager (cf LeekTernaire.writeBranch).
	 */
	public <T> T opsAny(T x, int nb) throws LeekRunException {
		ops(nb);
		return x;
	}

	public long ops(long x, int nb) throws LeekRunException {
		ops(nb);
		return x;
	}

	public double ops(double x, int nb) throws LeekRunException {
		ops(nb);
		return x;
	}

	public boolean ops(boolean x, int nb) throws LeekRunException {
		ops(nb);
		return x;
	}

	/**
	 * Les comptages d'un groupe (cf compiler.OpsGroups), d'un coup : ajoute `total` et rend vrai si le
	 * compteur reste sous la limite. Sinon ne touche à rien et rend faux : le code compilé rejoue alors
	 * les comptages un par un, chacun à la ligne de son instruction, pour dépasser au même endroit.
	 */
	public boolean opsGroup(int total) {
		long operations = mOperations + total;
		if (operations >= maxOperations) return false;
		mOperations = operations;
		return true;
	}

	public void opsNoCheck(int nb) {
		mOperations += nb;
	}

	public void resetCounter() {
		mOperations = 0;
	}

	public void increaseRAMDirect(int ram) {
		mRAM += ram;
	}

	/** Le code compilé de l'IA, compté dans sa RAM d'après la taille de son bytecode. */
	public void chargeCodeRAM(long bytecodeSize) {
		this.bytecodeSize = bytecodeSize;
		codeRAM = bytecodeSize * CODE_BYTES_PER_BYTECODE_BYTE / BYTES_PER_RAM_UNIT;
		mRAM += codeRAM;
	}

	/** RAM comptée pour le code compilé de l'IA. */
	public long getCodeRAM() {
		return codeRAM;
	}

	/** Code chargé une fois et exécuté par {@code count} entités : chacune n'en compte qu'une part. */
	public void shareCodeRAM(int count) {
		long share = codeRAM / count;
		mRAM -= codeRAM - share;
		codeRAM = share;
	}

	/** Taille du bytecode de l'IA, en octets. */
	public long getBytecodeSize() {
		return bytecodeSize;
	}

	private void trackRAM(RamUsage usage) {
		if (ramUsagesCount == ramUsages.length) {
			// Avant d'agrandir, rendre la place des objets déjà ramassés par le GC : sans ça, une IA
			// qui crée beaucoup d'objets temporaires sous sa limite de RAM garde tous leurs RamUsage
			// jusqu'au premier dépassement. Le parcours coûte autant que la copie qui suivrait.
			pollFreedRAM();
			// Encore aux trois quarts plein : on agrandit quand même, plutôt que revider à chaque ajout
			if (ramUsagesCount > ramUsages.length * 3 / 4) {
				ramUsages = Arrays.copyOf(ramUsages, ramUsages.length * 2);
			}
		}
		usage.slot = ramUsagesCount;
		ramUsages[ramUsagesCount++] = usage;
	}

	private void untrackRAM(RamUsage usage) {
		int slot = usage.slot;
		var last = ramUsages[--ramUsagesCount];
		ramUsages[slot] = last;
		last.slot = slot;
		ramUsages[ramUsagesCount] = null;
		usage.slot = -1;
	}

	/**
	 * Travail sur `length` caractères (comparés, copiés, parcourus) : 1 op par tranche de
	 * STRING_CHARS_PER_OPERATION, rien en dessous (et pas d'ops(0), qui lèverait à la limite).
	 */
	public final void stringOps(int length) throws LeekRunException {
		int n = length / STRING_CHARS_PER_OPERATION;
		if (n > 0) ops(n);
	}

	/** Opérations d'une égalité de chaînes : seules deux chaînes distinctes de même longueur sont comparées. */
	private static int stringEqualsCost(String a, String b) {
		return a != b && a.length() == b.length() ? a.length() / STRING_CHARS_PER_OPERATION : 0;
	}

	/** Opérations d'une comparaison de big_integer : à la taille du plus petit. */
	private static int bigCompareCost(java.math.BigInteger a, java.math.BigInteger b) {
		return Math.min(a.bitLength(), b.bitLength()) / BIG_BITS_PER_OPERATION;
	}

	/** Égalité de chaînes facturée au contenu réellement comparé (même longueur, objets distincts). */
	public final boolean stringEquals(String a, String b) throws LeekRunException {
		int n = stringEqualsCost(a, b);
		if (n > 0) ops(n);
		return a.equals(b);
	}

	/** Comparaison de deux big_integer facturée à la taille du plus petit. */
	public final void bigCompareOps(java.math.BigInteger a, java.math.BigInteger b) throws LeekRunException {
		int n = bigCompareCost(a, b);
		if (n > 0) ops(n);
	}

	/**
	 * Recherche d'une clé dans une table de hachage (map, ensemble) : le hash puis l'égalité avec
	 * la clé trouvée parcourent toute la clé. Seules les longues chaînes et les grands big_integer
	 * coûtent. Sans contrôle de la limite : appelé depuis les méthodes de Map/Set de Java.
	 */
	public final void keyOps(Object key) {
		if (key instanceof String s) {
			opsNoCheck(s.length() / STRING_CHARS_PER_OPERATION);
		} else if (key instanceof BigIntegerValue b) {
			opsNoCheck((int) (b.bitLength() / BIG_BITS_PER_OPERATION));
		}
	}

	/** `a.equals(b)` de Java (search, removeAll, contains) facturé comme `==`, sans contrôle de la limite. */
	public final boolean valueEquals(Object a, Object b) {
		if (a == b) return true;
		if (a == null || b == null) return false;
		if (a instanceof String sa && b instanceof String sb) {
			opsNoCheck(stringEqualsCost(sa, sb));
		} else if (a instanceof BigIntegerValue x && b instanceof BigIntegerValue y) {
			opsNoCheck(bigCompareCost(x.getValue(), y.getValue()));
		}
		return a.equals(b);
	}

	/** Chaîne fabriquée par un join, un string ou un export : facturée à sa longueur. */
	public final String builtString(StringBuilder sb) throws LeekRunException {
		stringOps(sb.length());
		return sb.toString();
	}

	public final void checkStringLength(int length) throws LeekRunException {
		if (length > MAX_STRING_LENGTH) {
			getLogs().addLog(AILog.WARNING, "Chaîne trop longue : plus de " + MAX_STRING_LENGTH + " caractères");
			throw new LeekRunException(Error.OUT_OF_MEMORY);
		}
	}

	/**
	 * Coupe le suivi de la RAM (Options#enableRAM) : plus de référence faible par conteneur, plus de
	 * compte ni de limite (pas même pour ce que le constructeur de l'IA a déjà suivi). Pour une
	 * exécution locale ou une mesure, jamais en combat.
	 */
	public void disableRamTracking() {
		ramTracking = false;
		maxRAM = Long.MAX_VALUE;
	}

	/** Compte la RAM d'une closure (cf AnonymousFunctionBlock#closureRAM) comme une instance de classe, et la rend. */
	public final FunctionLeekValue closureRAM(FunctionLeekValue closure, int ram) throws LeekRunException {
		if (getVersion() >= 5) allocateInstanceRAM(closure, ram);
		else allocateRAM(closure, ram);
		return closure;
	}

	/**
	 * Instances de classe (v5), de RAM fixe. Chacune compte exactement sa RAM à la création, et la limite est
	 * vérifiée ; seule la libération des petites instances est échantillonnée : chacune reçoit une référence
	 * faible avec une probabilité 1 / INSTANCE_SAMPLING, et son ramassage rend INSTANCE_SAMPLING fois sa RAM.
	 * Même RAM rendue en moyenne, bien moins de références faibles, que le GC doit chacune traiter.
	 * - Tirage sans mémoire (écart géométrique entre deux instances suivies) : une instance a la même chance
	 *   d'être suivie quoi qu'il se soit passé avant, aucune stratégie d'une IA ne biaise le compte en moyenne.
	 * - Une instance suivie ne vaut au plus que INSTANCE_SAMPLING * SAMPLED_INSTANCE_MAX_RAM cases : au-delà,
	 *   suivi exact.
	 * - Ce qui est rendu ne dépasse jamais la RAM des instances encore comptée (instanceRAM).
	 * Le tirage, par un générateur à part, ne touche pas à l'aléatoire de l'IA.
	 */
	public void allocateInstanceRAM(Object obj, int ram) throws LeekRunException {
		if (!ramTracking) return;
		if (ram > SAMPLED_INSTANCE_MAX_RAM) {
			allocateRAM(obj, ram);
			return;
		}
		if (--instancesBeforeSample == 0) {
			if (ramSampling == null) {
				ramSampling = new SplittableRandom();
			} else {
				trackRAM(new SampledRamUsage(ram * INSTANCE_SAMPLING, obj));
			}
			instancesBeforeSample = nextSampleGap();
		}
		instanceRAM += ram;
		mRAM += ram;
		checkRamOverflow();
	}

	/** Nombre d'instances jusqu'à la prochaine suivie : loi géométrique de paramètre 1 / INSTANCE_SAMPLING. */
	private long nextSampleGap() {
		return 1 + (long) (Math.log(1 - ramSampling.nextDouble()) / LOG_NOT_SAMPLED);
	}

	/** Suivi d'une instance échantillonnée : rend sa part, bornée par la RAM des instances encore comptée. */
	private static class SampledRamUsage extends RamUsage {
		SampledRamUsage(int value, Object referent) {
			super(value, referent);
		}

		@Override
		protected long released(AI ai) {
			long released = Math.min(getValue(), ai.instanceRAM);
			ai.instanceRAM -= released;
			return released;
		}
	}

	public RamUsage allocateRAM(Object obj, int ram) throws LeekRunException {
		if (!ramTracking) return UNTRACKED;
		var usage = new RamUsage(ram, obj);
		trackRAM(usage);
		mRAM += ram;
		checkRamOverflow();
		return usage;
	}

	/** > 0 pendant une copie v1 d'origine (cf LeekOperations.cloneV1) : ses sous-tableaux sont copiés de même. */
	public int eagerCopies;

	/** Opérations qu'on peut encore compter sans lever TOO_MUCH_OPERATIONS ; 0 avec un pool d'opérations (console). */
	public long operationsLeft() {
		return operationsPool != null ? 0 : maxOperations - mOperations;
	}

	/** RAM qu'on peut encore compter sans que checkRamOverflow agisse. */
	public long ramLeft() {
		return ramTracking ? maxRAM - mRAM : Long.MAX_VALUE;
	}

	/** Une part de la RAM suivie par from passe à un nouveau suivi, celui de obj (mRAM ne change pas). */
	public RamUsage transferRAM(RamUsage from, Object obj, int ram) {
		if (!ramTracking) return UNTRACKED;
		from.remove(ram);
		var usage = new RamUsage(ram, obj);
		trackRAM(usage);
		return usage;
	}

	public void increaseRAM(RamUsage ram, int value) throws LeekRunException {
		if (!ramTracking) return;
		ram.add(value);
		mRAM += value;
		checkRamOverflow();
	}

	public void decreaseRAM(RamUsage tracker, int value) {
		if (!ramTracking) return;
		tracker.remove(value);
		mRAM -= value;
	}

	private void checkRamOverflow() throws LeekRunException {
		if (mRAM > maxRAM) {

			// Avant d'appeler le GC (très coûteux), ce qu'il a déjà ramassé
			pollFreedRAMAfterGC();

			if (mRAM > maxRAM) {
				// Avec G1 et -XX:+ExplicitGCInvokesConcurrent, un cycle concurrent où seul ce fil attend ;
				// sans cette option, un GC complet qui arrête tous les fils de la JVM
				System.gc();

				for (int i = 100; i > 0 && mRAM > maxRAM; i--) {
					try {
						// wait a bit to let garbage collector run
						Thread.sleep(0, 10);
					} catch (InterruptedException e) {
						e.printStackTrace();
					}
					pollFreedRAMAfterGC();
				}

				// Une fin de cycle concurrent a pu effacer des références sans effacer la sentinelle
				if (mRAM > maxRAM) pollFreedRAM();
				if (mRAM > maxRAM) {
					getLogs().addLog(AILog.WARNING, "[RAM error] RAM used: " + mRAM);
					throw new LeekRunException(Error.OUT_OF_MEMORY);
				}
			}
		}
	}

	protected void nothing(Object obj) {

	}

	/**
	 * L'instruction dont un groupe compte les opérations (cf compiler.OpsGroups) : `deferred(e);` à la place
	 * de `ops(e, n);`, avec les mêmes surcharges, pour que toute expression reste une instruction Java.
	 */
	protected void deferred(Object value) {}

	protected void deferred(long value) {}

	protected void deferred(double value) {}

	protected void deferred(boolean value) {}

	public GenericArrayLeekValue newArray() throws LeekRunException {
		if (version >= 4) {
			return new ArrayLeekValue(this);
		} else {
			return new LegacyArrayLeekValue(this);
		}
	}

	public GenericArrayLeekValue newArray(int capacity) throws LeekRunException {
		if (version >= 4) {
			return new ArrayLeekValue(this, capacity);
		} else {
			return new LegacyArrayLeekValue(this);
		}
	}

	public GenericMapLeekValue newMap(AI ai) throws LeekRunException {
		if (version >= 4) {
			return new MapLeekValue(ai);
		} else {
			return new LegacyArrayLeekValue(ai);
		}
	}

	// Lignes LeekScript au plus dans la trace d'une erreur, suivies de « [...] »
	private static final int ERROR_TRACE_LINES = 52;

	public String getErrorMessage(StackTraceElement[] elements) {
		StringBuilder sb = new StringBuilder();
		int count = 0;
		for (StackTraceElement element : elements) {
			// System.out.println(element.getClassName() + " " + element.getMethodName() + " " + element.getLineNumber());
			if (element.getClassName().startsWith("AI_")) {
				var loc = getErrorLocalisation(element.getClassName(), element.getLineNumber());
				if (loc.isEmpty()) {
					// Frame interne synthétique (runIA, helpers stdlib inlinés Array_count_a...) sans
					// ligne LeekScript : on ne l'expose pas à l'utilisateur (bruit + fuite d'internes)
					continue;
				}
				sb.append(loc);
				if (++count >= ERROR_TRACE_LINES) {
					sb.append("[...]");
					break;
				}
			}
		}
		return sb.toString();
	}

	public record LeekScriptPosition(String file, int line) {}

	public LeekScriptPosition getCurrentLeekScriptPosition() {
		// findFirst on StackWalker avoids materializing a StackTraceElement[] for
		// frames we'll never consume.
		return STACK_WALKER.walk(s -> s
			.filter(f -> f.getClassName().startsWith("AI_"))
			.map(f -> position(f.getClassName(), f.getLineNumber(), true))
			.filter(p -> p != null && p.file() != null)
			.findFirst()
			.orElse(null));
	}

	public String getErrorMessage(Throwable e) {
		return getErrorMessage(e.getStackTrace());
	}

	// v5 : lignes des classes de module du programme, par nom de classe Java
	private HashMap<String, TreeMap<Integer, LineMapping>> mModuleLines = null;

	// (lu une fois : la classe d'une IA dont tout le code est dans ses modules n'a aucune ligne à elle)
	private boolean linesLoaded = false;

	// Lignes du backend bytecode, par classe racine (l'IA, un module) : SourceLines.NONE pour une classe de javac
	private HashMap<String, SourceLines> sourceLines = null;

	/** Les lignes de la classe racine de `javaClass` ; si `load` est faux, seulement celles déjà lues (sinon null). */
	private SourceLines sourceLines(String javaClass, boolean load) {
		var root = SourceLines.rootClass(javaClass);
		var lines = sourceLines != null ? sourceLines.get(root) : null;
		if (lines != null || !load) return lines;
		if (sourceLines == null) sourceLines = new HashMap<>();
		try {
			lines = SourceLines.BY_CLASS.get(root.equals(getClass().getName()) ? getClass() : Class.forName(root, false, getClass().getClassLoader()));
		} catch (ClassNotFoundException | LinkageError e) {
			lines = SourceLines.NONE;
		}
		sourceLines.put(root, lines);
		return lines;
	}

	/**
	 * La position LeekScript d'un cadre de la pile, null pour un cadre interne (ou, sans `load`, dont les
	 * lignes ne sont pas encore lues). Son fichier est null s'il manque à la table des fichiers de javac.
	 */
	private LeekScriptPosition position(String javaClass, int javaLine, boolean load) {
		var lines = sourceLines(javaClass, load);
		if (lines != null && lines != SourceLines.NONE) return lines.position(javaLine);
		// Classe de javac, dont les lignes ne se lisent pas sans `load` (sans `load`, une classe pas encore vue
		// est de javac si ses lignes sont lues : un programme est tout entier d'un même backend)
		if (!load && !linesLoaded) return null;
		return position(getLineMapping(javaClass, javaLine));
	}

	private LeekScriptPosition position(LineMapping mapping) {
		if (mapping == null) return null;
		var files = getErrorFiles();
		int f = mapping.getAI();
		return new LeekScriptPosition(files != null && f < files.length ? files[f] : null, mapping.getLeekScriptLine());
	}

	/** Les lignes d'une classe de javac : le fichier `.lines` du cache disque, sinon celles de la compilation en mémoire. */
	private void loadLineMappings() {
		if (linesLoaded) return;
		if (this.filesLines != null && this.filesLines.exists()) {
			linesLoaded = true;
			try (Stream<String> stream = Files.lines(this.filesLines.toPath())) {
				parseLineMappings(stream);
			} catch (IOException e) {}
		} else {
			var code = file != null ? file.getCompiledCode() : null;
			if (code != null && !code.isBytecode() && code.getLines() != null) {
				linesLoaded = true;
				parseLineMappings(code.getLines().lines());
			}
		}
	}

	private void parseLineMappings(Stream<String> stream) {
		var lines = mLinesMapping;
		for (var l : (Iterable<String>) stream::iterator) {
			if (l.isEmpty()) continue;
			var parts = l.split(" ");
			if (parts[0].equals(LINES_CLASS_MARK)) {
				if (mModuleLines == null) mModuleLines = new HashMap<>();
				lines = new TreeMap<>();
				mModuleLines.put(parts[1], lines);
			} else {
				lines.put(Integer.parseInt(parts[0]), new LineMapping(Integer.parseInt(parts[2]), Integer.parseInt(parts[1])));
			}
		}
	}

	/** La ligne LeekScript d'un cadre de la trace : `javaClass` est la classe de l'IA, celle d'un module, ou une de leurs classes internes. */
	private LineMapping getLineMapping(String javaClass, int javaLine) {
		loadLineMappings();
		if (mModuleLines != null) {
			var lines = mModuleLines.get(SourceLines.rootClass(javaClass));
			if (lines != null) return lines.get(javaLine);
		}
		return mLinesMapping.get(javaLine);
	}

	private String getErrorLocalisation(String javaClass, int javaLine) {
		return getErrorLocalisation(position(javaClass, javaLine, true));
	}

	private static String getErrorLocalisation(LeekScriptPosition position) {
		if (position == null) return "";
		return "\t▶ AI " + (position.file() != null ? position.file() : "?") + ", line " + position.line() + "\n";
	}

	// v5 : classes utilisateur déclarées par un module. Leur classe Java est interne à celle du
	// module, pas à celle de l'IA : leur valeur de classe et l'instance qui les englobe se
	// retrouvent ici plutôt que par un champ de l'IA.
	private HashMap<Class<?>, ClassLeekValue> moduleClasses = null;

	public void registerModuleClass(ClassLeekValue clazz) {
		if (moduleClasses == null) moduleClasses = new HashMap<>();
		moduleClasses.put(clazz.clazz, clazz);
	}

	// v5 : les instances des classes de module du programme, par nom de module
	private HashMap<String, AIModule> modules = null;

	public void registerModule(String name, AIModule module) {
		if (modules == null) modules = new HashMap<>();
		modules.put(name, module);
	}

	public AIModule getModule(String name) {
		return modules.get(name);
	}

	/** La valeur de classe d'une classe utilisateur compilée. */
	private ClassLeekValue userClass(Class<?> javaClass) throws IllegalAccessException, NoSuchFieldException {
		if (moduleClasses != null) {
			var clazz = moduleClasses.get(javaClass);
			if (clazz != null) return clazz;
		}
		return (ClassLeekValue) getFieldCached(this.getClass(), javaClass.getSimpleName()).get(this);
	}

	/** L'instance qui englobe les objets de la classe utilisateur `javaClass` : l'IA, ou son module. */
	public Object userClassOwner(Class<?> javaClass) {
		if (moduleClasses != null) {
			var clazz = moduleClasses.get(javaClass);
			if (clazz != null) return clazz.owner;
		}
		return this;
	}

	private boolean unknownErrorPrinted = false;

	public LeekError throwableToError(Throwable throwable) {

		throwable = unwrapThrowable(throwable);

		LeekError error = new LeekError();

		if (throwable instanceof ClassCastException) {
			error.type = Error.IMPOSSIBLE_CAST;

			Pattern r = Pattern.compile("class (.*) cannot be cast to class (.*) \\(");
			Matcher m = r.matcher(throwable.getMessage() != null ? throwable.getMessage() : "");
			if (m.find()) {
				error.parameters = new Object[] { javaTypeToLS(m.group(1)), javaTypeToLS(m.group(2)) };
			} else {
				error.parameters = new Object[] { "?", "?" };
			}
		} else if (throwable instanceof IllegalArgumentException) {
			error.type = Error.IMPOSSIBLE_CAST;

			Pattern r = Pattern.compile("Can not set (.*) field .* to (.*)");
			Matcher m = r.matcher(throwable.getMessage() != null ? throwable.getMessage() : "");
			if (m.find()) {
				error.parameters = new Object[] { javaTypeToLS(m.group(2)), javaTypeToLS(m.group(1)) };
			} else {
				error.parameters = new Object[] { "?", "?" };
			}
		} else if (throwable instanceof NullPointerException) {
			error.type = Error.IMPOSSIBLE_CAST;

			Pattern r = Pattern.compile("Cannot invoke \"(.*)\" because \".*\" is null");
			Matcher m = r.matcher(throwable.getMessage() != null ? throwable.getMessage() : "");
			if (m.find()) {
				error.parameters = new Object[] { "null", javaTypeToLS(methodOwner(m.group(1))) };
			} else {
				Pattern r2 = Pattern.compile("Cannot invoke \"(.*)\" because the return value of \".*\" is null");
				Matcher m2 = r2.matcher(throwable.getMessage() != null ? throwable.getMessage() : "");
				if (m2.find()) {
					error.parameters = new Object[] { "null", javaTypeToLS(methodOwner(m2.group(1))) };
				} else {
					// Lire ou écrire un champ d'un objet null (`Test t; t.x = 1`) : même erreur
					// que le chemin dynamique, plutôt qu'une conversion impossible illisible.
					Pattern r3 = Pattern.compile("Cannot (?:read|assign) field \"(.*)\" because \".*\" is null");
					Matcher m3 = r3.matcher(throwable.getMessage() != null ? throwable.getMessage() : "");
					if (m3.find()) {
						error.type = Error.UNKNOWN_FIELD;
						error.parameters = new Object[] { "null", javaTypeToLS(m3.group(1)) };
					} else {
						error.parameters = new Object[] { "null", throwable.toString() };
					}
				}
			}
		} else if (version >= 5 && throwable instanceof ArithmeticException && throwable.getMessage() != null && throwable.getMessage().contains("by zero")) {
			// v5 : division entière ou reste par zéro (`7 \ 0`, `7 % 0`, big_integer). Jusqu'à la v4, erreur inconnue comme avant
			error.type = Error.DIVISION_BY_ZERO;
		} else {
			// Erreur inconnue : la pile une seule fois par IA, l'erreur pouvant se répéter à chaque appel
			if (!unknownErrorPrinted) {
				unknownErrorPrinted = true;
				System.out.println("[AI] Unknown error");
				if (throwable != null) throwable.printStackTrace(System.out);
			}
			error.parameters = throwable == null ? null : new Object[] { throwable.toString() };
		}
		return error;
	}

	private Throwable unwrapThrowable(Throwable throwable) {
		int depth = 0;
		while (depth++ < 20) {
			if (throwable instanceof InvocationTargetException || (throwable instanceof RuntimeException && throwable.getCause() != null)) {
				throwable = throwable.getCause();
			} else {
				break;
			}
		}
		return throwable;
	}

	public void addSystemLog(int type, Throwable throwable) throws LeekRunException {

		var unwrapped = unwrapThrowable(throwable);
		var error = throwableToError(unwrapped);

		addSystemLog(type, error.type.ordinal(), error.parameters, unwrapped);
	}

	// Extrait la classe porteuse d'une signature de méthode d'un message de NPE,
	// ex : "a.b.SetLeekValue.setPut(a.b.AI, Object)" -> "a.b.SetLeekValue".
	// Les points de la liste d'arguments ne doivent pas être pris pour le séparateur.
	private String methodOwner(String signature) {
		var paren = signature.indexOf('(');
		var name = paren >= 0 ? signature.substring(0, paren) : signature;
		var dot = name.lastIndexOf('.');
		return dot >= 0 ? name.substring(0, dot) : name;
	}

	private String javaTypeToLS(String type) {
		switch (type) {
			case "boolean":
			case "java.lang.Boolean":
			case "java.lang.Boolean.booleanValue()":
				return "boolean";
			case "long":
			case "java.lang.Long":
			case "java.lang.Long.longValue()":
			case "java.lang.Number.longValue()":
				return "integer";
			case "double":
			case "java.lang.Double":
			case "java.lang.Double.doubleValue()":
			case "java.lang.Number.doubleValue()":
				return "real";
			case "java.lang.String": return "string";
			case "leekscript.runner.values.MapLeekValue": return "Map";
			case "leekscript.runner.values.SetLeekValue": return "Set";
			case "leekscript.runner.values.BigIntegerValue": return "big_integer";
			case "leekscript.runner.values.ArrayLeekValue":
			case "leekscript.runner.values.LongArrayLeekValue":
			case "leekscript.runner.values.RealArrayLeekValue":
			case "leekscript.runner.values.BooleanArrayLeekValue":
			case "leekscript.runner.values.LegacyArrayLeekValue": return "Array";
			case "leekscript.runner.values.RealIntervalLeekValue": return "Interval<real>";
			case "leekscript.runner.values.IntegerIntervalLeekValue": return "Interval<integer>";
			case "leekscript.runner.values.ObjectLeekValue": return "Object";
			case "leekscript.runner.values.FunctionLeekValue": return "Function";
		}
		// Classe du joueur, imbriquée dans celle de l'IA : <classe de l'IA>$u_Strategy
		var prefix = getClass().getName() + "$u_";
		if (type.startsWith(prefix)) return type.substring(prefix.length());

		return type;
	}

	public void addSystemLog(int type, Error error) throws LeekRunException {
		addSystemLog(type, error.ordinal(), null, null);
	}

	public void addSystemLog(int type, int error) throws LeekRunException {
		addSystemLog(type, error, null, null);
	}

	public void addSystemLog(int type, Error error, Object[] parameters) throws LeekRunException {
		addSystemLog(type, error.ordinal(), parameters, null);
	}

	public void addSystemLog(int type, Error error, Object[] parameters, Throwable cause) throws LeekRunException {
		addSystemLog(type, error.ordinal(), parameters, cause);
	}

	public void addSystemLog(int type, int error, Object[] parameters, Throwable cause) throws LeekRunException {
		ops(AI.ERROR_LOG_COST);
		// Une erreur journalisée sans arrêter le code fait échouer le test en cours
		if (testRecorder != null && type == AILog.ERROR) testRecorder.loggedError(this, error, parameters);
		if (type == AILog.WARNING)
			type = AILog.SWARNING;
		else if (type == AILog.ERROR)
			type = AILog.SERROR;
		else if (type == AILog.STANDARD)
			type = AILog.SSTANDARD;

		String stacktrace;
		if (cause == null) {
			stacktrace = getErrorMessage(captureAITrace());
		} else {
			stacktrace = getErrorMessage(cause.getStackTrace());
		}
		logs.addSystemLog(this, type, stacktrace, error, parameters);
	}

	protected String[] getErrorFiles() { return null; }

	protected int[] getErrorFilesID() { return null; }

	public Object runIA() throws LeekRunException {
		return runIA(null);
	}

	public abstract Object runIA(Session session) throws LeekRunException;

	public RandomGenerator getRandom() {
		return randomGenerator;
	}

	public int getVersion() { return this.version; }

	/** Nom LeekScript d'une classe utilisateur, depuis sa classe Java `u_<Nom>`. */
	public static String userClassName(Class<?> clazz) {
		return clazz.getSimpleName().substring(2);
	}

	public static Object load(Object value) {
		if (value instanceof Box) {
			return ((Box) value).get();
		}
		return value;
	}

	/**
	 * Lecture d'une valeur rangée sans type Java dans un emplacement typé `real` (élément
	 * d'un Array<real> ou d'une Map<K, real>, variable typée d'un foreach). integer -> real
	 * est un élargissement accepté par le typage, sans conversion des éléments : `[1]` affecté
	 * à un Array<real> garde un Long, sur lequel un simple (Double) levait une
	 * ClassCastException. null et les Double passent tels quels.
	 */
	public static Double realBox(Object value) {
		if (value instanceof Double d) return d;
		if (value instanceof Long l) return (double) l;
		return (Double) value;
	}

	public boolean eq(Object x, Object y) throws LeekRunException {
		// Fast path : Long == Long (cas dominant — comparaisons d'IDs cellules,
		// life, MP, TP, etc en player AI). Aussi plus précis que doubleValue
		// pour les longs > 2^53.
		if (x instanceof Long lx && y instanceof Long ly) return (long) lx == (long) ly;
		if (x instanceof Double dx && y instanceof Double dy) return (double) dx == (double) dy;
		return eqSlow(x, y);
	}

	private boolean eqSlow(Object x, Object y) throws LeekRunException {
		if (x instanceof Long lx && y instanceof Long ly) return (long) lx == (long) ly;
		if (x == null) return y == null;
		// big_integer : comparaison EXACTE quand les deux côtés sont des entiers
		// (sinon doubleValue() perdrait les chiffres au-delà de 2^53). Face à un
		// réel, on retombe sur la comparaison double (sémantique real).
		if (x instanceof BigIntegerValue bx) {
			if (y instanceof BigIntegerValue by) {
				bigCompareOps(bx.getValue(), by.getValue());
				return bx.getValue().equals(by.getValue());
			}
			if (y instanceof Long ly) return bx.getValue().equals(java.math.BigInteger.valueOf(ly));
			if (y instanceof Boolean by) return bx.getValue().equals(by ? java.math.BigInteger.ONE : java.math.BigInteger.ZERO);
		} else if (y instanceof BigIntegerValue by) {
			if (x instanceof Long lx) return by.getValue().equals(java.math.BigInteger.valueOf(lx));
			if (x instanceof Boolean bx) return by.getValue().equals(bx ? java.math.BigInteger.ONE : java.math.BigInteger.ZERO);
		}
		if (x instanceof Number) {
			var n = ((Number) x).doubleValue();
			if (y instanceof Number) {
				return n == ((Number) y).doubleValue();
			}
			if (y instanceof Boolean) {
				if ((Boolean) y) return n != 0;
				return n == 0;
			}
			if (y instanceof String) {
				var s = (String) y;
				if (s.equals("false") || s.equals("0") || s.equals("")) return n == 0;
				if (s.equals("true")) return n != 0;
				if (s.equals("1") && n == 1) return true;
				if (x instanceof Double) {
					try {
						ops(s.length());
						return NumberSyntax.isReal(s) && n == Double.parseDouble(s);
					} catch (Exception e) {
						return false;
					}
				} else {
					try {
						ops(s.length());
						return NumberSyntax.isInt(s) && n == Integer.parseInt(s);
					} catch (Exception e) {
						return false;
					}
				}
			}
			if (y instanceof LegacyArrayLeekValue) {
				return ((LegacyArrayLeekValue) y).equals(this, (Number) x);
			}
			if (y == null) return false;
			return n == real(y);
		}
		if (x instanceof Boolean) {
			if (y instanceof String) {
				if (((String) y).equals("false") || ((String) y).equals("0") || ((String) y).length() == 0) return ((Boolean) x) == false;
				return ((Boolean) x) == true;
			}
			if (y instanceof LegacyArrayLeekValue) {
				return ((LegacyArrayLeekValue) y).equals(this, (Boolean) x);
			}
			if (y instanceof Number) {
				return (Boolean) x == (((Number) y).doubleValue() != 0);
			}
			if (y instanceof FunctionLeekValue) {
				return (Boolean) x;
			}
		}
		if (x instanceof LegacyArrayLeekValue) {
			var array = (LegacyArrayLeekValue) x;
			if (y instanceof String) {
				if (((String) y).length() == 0) return array.size() == 0 || eq(array.firstValue(), y);
			}
			return ((LegacyArrayLeekValue) x).equals(this, y);
		}
		if (x instanceof ArrayLeekValue ax && y instanceof ArrayLeekValue ay) {
			return ax.eq(ay);
		}
		if (x instanceof MapLeekValue mx && y instanceof MapLeekValue my) {
			return mx.eq(my);
		}
		if (x instanceof SetLeekValue sx && y instanceof SetLeekValue sy) {
			return sx.eq(sy);
		}
		if (x instanceof FunctionLeekValue) {
			if (y instanceof Boolean) {
				return (Boolean) y;
			}
			return ((FunctionLeekValue) x).equals(y);
		}
		if (x instanceof String) {
			var s = (String) x;
			if (y instanceof String) {
				ops(Math.min(s.length(), ((String) y).length()));
				return x.equals(y);
			}
			if (y instanceof Number) {
				var n = ((Number) y).doubleValue();
				if (s.equals("true")) return n != 0;
				if (s.equals("false") || s.equals("0") || s.length() == 0) return n == 0;
				if (s.equals("1") && n == 1) return true;
				try {
					ops(s.length());
					return NumberSyntax.isReal(s) && n == Double.parseDouble(s);
				} catch (Exception e) {
					return false;
				}
			}
			if (y instanceof Boolean) {
				if (s.equals("false") || s.equals("0") || s.length() == 0) return ((Boolean) y) == false;
				return ((Boolean) y) == true;
			}
			if (y instanceof LegacyArrayLeekValue) {
				var array = (LegacyArrayLeekValue) y;
				if (array.size() == 0) return s.length() == 0 || s.equals("false");
				if (array.size() == 1 || s.equals("true")) return eq(((LegacyArrayLeekValue) y).firstValue(), x);
				return false;
			}
		}
		return x.equals(y);
	}

	public boolean neq(Object x, Object y) throws LeekRunException {
		return !eq(x, y);
	}

	public boolean equals_equals(Object x, Object y) throws LeekRunException {
		if (x instanceof Long lx && y instanceof Long ly) return (long) lx == (long) ly;
		if (x instanceof Double dx && y instanceof Double dy) return (double) dx == (double) dy;
		return equals_equalsSlow(x, y);
	}

	private boolean equals_equalsSlow(Object x, Object y) throws LeekRunException {
		if (x == null) return y == null;
		if (y == null) return x == null;
		// Fast paths : mêmes types primitifs (cas largement majoritaire en v4)
		if (x instanceof Long lx && y instanceof Long ly) return (long) lx == (long) ly;
		if (x instanceof String sx && y instanceof String sy) return stringEquals(sx, sy);
		if (x instanceof Boolean bx && y instanceof Boolean by) return (boolean) bx == (boolean) by;
		if (x instanceof Double dx && y instanceof Double dy) return (double) dx == (double) dy;
		if (x instanceof ObjectLeekValue && y instanceof ObjectLeekValue) {
			return x.equals(y);
		}
		// Les instances de classe étendent NativeObjectLeekValue, PAS ObjectLeekValue :
		// sans ce raccourci elles ratent tous les tests ci-dessus et traversent deux
		// cascades LeekValueManager.getType() puis toute celle de eq(), pour aboutir
		// à Object.equals(). Or l'identité est le seul résultat possible : face à un
		// autre objet c'est l'identité, face à toute autre valeur les types diffèrent
		// donc c'est faux — et `x == y` rend faux dans les deux cas.
		if (x instanceof NativeObjectLeekValue || y instanceof NativeObjectLeekValue) {
			return x == y;
		}
		return LeekValueManager.getType(x) == LeekValueManager.getType(y) && eq(x, y);
	}

	public boolean notequals_equals(Object x, Object y) throws LeekRunException {
		return !equals_equals(x, y);
	}

	public boolean less(Object x, Object y) throws LeekRunException {
		if (x instanceof Long lx && y instanceof Long ly) return lx < ly;
		if (x instanceof Double dx && y instanceof Double dy) return dx < dy;
		return lessSlow(x, y);
	}

	private boolean lessSlow(Object x, Object y) throws LeekRunException {
		if (x instanceof Long lx && y instanceof Long ly) return lx < ly;
		if (x instanceof BigIntegerValue || y instanceof BigIntegerValue) {
			if (isIntegerLike(x) && isIntegerLike(y)) return bigCompare(x, y) < 0;
			return real(x) < real(y);
		}
		if (x instanceof Number nx && y instanceof Number ny) return nx.doubleValue() < ny.doubleValue();
		return real(x) < real(y);
	}

	public boolean more(Object x, Object y) throws LeekRunException {
		if (x instanceof Long lx && y instanceof Long ly) return lx > ly;
		if (x instanceof Double dx && y instanceof Double dy) return dx > dy;
		return moreSlow(x, y);
	}

	private boolean moreSlow(Object x, Object y) throws LeekRunException {
		if (x instanceof Long lx && y instanceof Long ly) return lx > ly;
		if (x instanceof BigIntegerValue || y instanceof BigIntegerValue) {
			if (isIntegerLike(x) && isIntegerLike(y)) return bigCompare(x, y) > 0;
			return real(x) > real(y);
		}
		if (x instanceof Number nx && y instanceof Number ny) return nx.doubleValue() > ny.doubleValue();
		return real(x) > real(y);
	}

	/** Vrai si la valeur est un entier exact (Long, big_integer ou booléen). */
	private static boolean isIntegerLike(Object v) {
		return v instanceof Long || v instanceof BigIntegerValue || v instanceof Boolean;
	}

	/** Compare deux entiers exacts via BigInteger (sans perte au-delà de 2^53). */
	private int bigCompare(Object x, Object y) throws LeekRunException {
		var a = bigOperand(x);
		var b = bigOperand(y);
		bigCompareOps(a.getValue(), b.getValue());
		return a.compareTo(b);
	}

	public boolean lessequals(Object x, Object y) throws LeekRunException {
		if (x instanceof Long lx && y instanceof Long ly) return lx <= ly;
		if (x instanceof Double dx && y instanceof Double dy) return dx <= dy;
		return lessequalsSlow(x, y);
	}

	private boolean lessequalsSlow(Object x, Object y) throws LeekRunException {
		if (x instanceof Long lx && y instanceof Long ly) return lx <= ly;
		if (x instanceof BigIntegerValue || y instanceof BigIntegerValue) {
			if (isIntegerLike(x) && isIntegerLike(y)) return bigCompare(x, y) <= 0;
			return real(x) <= real(y);
		}
		if (x instanceof Number nx && y instanceof Number ny) return nx.doubleValue() <= ny.doubleValue();
		return real(x) <= real(y);
	}

	public boolean moreequals(Object x, Object y) throws LeekRunException {
		if (x instanceof Long lx && y instanceof Long ly) return lx >= ly;
		if (x instanceof Double dx && y instanceof Double dy) return dx >= dy;
		return moreequalsSlow(x, y);
	}

	private boolean moreequalsSlow(Object x, Object y) throws LeekRunException {
		if (x instanceof Long lx && y instanceof Long ly) return lx >= ly;
		if (x instanceof BigIntegerValue || y instanceof BigIntegerValue) {
			if (isIntegerLike(x) && isIntegerLike(y)) return bigCompare(x, y) >= 0;
			return real(x) >= real(y);
		}
		if (x instanceof Number nx && y instanceof Number ny) return nx.doubleValue() >= ny.doubleValue();
		return real(x) >= real(y);
	}

	public boolean bool(Object value) {
		// Ordre : Boolean d'abord (cas le plus fréquent : if (cond), if (x > y), …),
		// puis Long (compteurs / valeurs numériques), puis Double, puis containers.
		if (value instanceof Boolean b) return b;
		if (value instanceof Long l) return l != 0;
		if (value instanceof Double d) return d != 0;
		return boolSlow(value);
	}

	private boolean boolSlow(Object value) {
		if (value instanceof Boolean) {
			return (Boolean) value;
		} else if (value instanceof Long) {
			return (Long) value != 0;
		} else if (value instanceof Double) {
			return (Double) value != 0;
		} else if (value instanceof BigIntegerValue big) {
			return !big.isZero();
		} else if (value instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) value).size() != 0;
		} else if (value instanceof NativeObjectLeekValue o) {
			return o.size() != 0;
		} else if (value instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) value).size() != 0;
		} else if (value instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) value).size() != 0;
		} else if (value instanceof SetLeekValue set) {
			return set.size() != 0;
		} else if (value instanceof IntervalLeekValue) {
			return !((IntervalLeekValue) value).intervalIsEmpty(this);
		} else if (value instanceof MapLeekValue) {
			return ((MapLeekValue) value).size() != 0;
		} else if (value instanceof String) {
			var s = (String) value;
			if (s.equals("false") || s.equals("0")) {
				return false;
			}
			return !s.isEmpty();
		} else if (value instanceof FunctionLeekValue) {
			return true;
		} else if (value instanceof ClassLeekValue) {
			return true;
		} else if (value instanceof Box) {
			return bool(((Box) value).get());
		}
		return false;
	}

	/**
	 * Taille d'un conteneur (objet, tableau, map, ensemble), sa valeur numérique, ou -1 pour une
	 * autre valeur. À part des conversions (integer, number, longint, real) : appelées à chaque
	 * opération non typée, elles doivent rester sous le seuil d'inlining de C2 (325 octets).
	 */
	private static int containerSize(Object value) {
		if (value instanceof ArrayLeekValue array) return array.size();
		if (value instanceof MapLeekValue map) return map.size();
		if (value instanceof SetLeekValue set) return set.size();
		if (value instanceof ObjectLeekValue object) return object.size();
		if (value instanceof NativeObjectLeekValue object) return object.size();
		if (value instanceof LegacyArrayLeekValue array) return array.size();
		return -1;
	}

	public int integer(Object value) throws LeekRunException {
		if (value instanceof Long l) return (int) (long) l;
		if (value instanceof Double d) return (int) (double) d;
		return integerSlow(value);
	}

	private int integerSlow(Object value) throws LeekRunException {
		if (value instanceof Double) {
			return (int) (double) value;
		} else if (value instanceof Long) {
			return (int) (long) value;
		} else if (value instanceof Boolean) {
			return ((Boolean) value) ? 1 : 0;
		}
		int size = containerSize(value);
		if (size >= 0) return size;
		if (value instanceof IntegerIntervalLeekValue interval) {
			return (int) interval.intervalSize(this);
		} else if (value instanceof RealIntervalLeekValue interval) {
			return (int) interval.intervalSize(this);
		} else if (value instanceof String) {
			var s = (String) value;
			// ops(2);
			if (s.equals("true")) return 1;
			if (s.equals("false")) return 0;
			if (s.isEmpty()) return 0;
			ops(s.length());
			if (!NumberSyntax.isInt(s)) return s.length();
			try {
				return Integer.parseInt(s);
			} catch (Exception e) {
				return (int) s.length();
			}
		} else if (value instanceof Box) {
			return integer(((Box) value).get());
		} else if (value instanceof FunctionLeekValue) {
			return 0;
		} else if (value == null) {
			return 0;
		}
		throw new RuntimeException("Valeur invalide : " + value);
	}

	public Number number(Object value) throws LeekRunException {
		if (value instanceof Number) {
			return (Number) value;
		} else if (value instanceof Boolean) {
			return ((Boolean) value) ? 1l : 0l;
		}
		int size = containerSize(value);
		if (size >= 0) return (long) size;
		if (value instanceof IntegerIntervalLeekValue interval) {
			return interval.intervalSize(this);
		} else if (value instanceof RealIntervalLeekValue interval) {
			return interval.intervalSize(this);
		} else if (value instanceof String) {
			var s = (String) value;
			if (s.equals("true")) return 1l;
			if (s.equals("false")) return 0l;
			if (s.isEmpty()) return 0l;
			ops(s.length());
			if (!NumberSyntax.isReal(s)) return (long) s.length();
			try {
				return Double.parseDouble(s);
			} catch (Exception e) {
				return (long) s.length();
			}
		} else if (value instanceof Box) {
			return number(((Box) value).get());
		} else if (value instanceof FunctionLeekValue) {
			return 0l;
		} else if (value == null) {
			return 0l;
		}
		throw new RuntimeException("Valeur invalide : " + value);
	}

	public long longint(Object value) throws LeekRunException {
		if (value instanceof Long l) return l;
		if (value instanceof Double d) return (long) (double) d;
		return longintSlow(value);
	}

	private long longintSlow(Object value) throws LeekRunException {
		if (value instanceof Double) {
			return (long) (double) value;
		} else if (value instanceof Long) {
			return (Long) value;
		} else if (value instanceof BigIntegerValue big) {
			return big.longValue();
		} else if (value instanceof Boolean) {
			return ((Boolean) value) ? 1 : 0;
		}
		int size = containerSize(value);
		if (size >= 0) return size;
		if (value instanceof IntegerIntervalLeekValue interval) {
			return interval.intervalSize(this);
		} else if (value instanceof RealIntervalLeekValue interval) {
			return (long) interval.intervalSize(this);
		} else if (value instanceof String) {
			var s = (String) value;
			if (s.equals("true")) return 1;
			if (s.equals("false")) return 0;
			if (s.isEmpty()) return 0;
			ops(s.length());
			if (!NumberSyntax.isLong(s)) return s.length();
			try {
				return Long.parseLong(s);
			} catch (Exception e) {
				return (long) s.length();
			}
		} else if (value instanceof FunctionLeekValue) {
			return 0;
		} else if (value instanceof Box box) {
			return longint(box.get());
		} else if (value == null) {
			return 0;
		}
		throw new RuntimeException("Valeur invalide : " + value);
	}

	public double real(Object value) throws LeekRunException {
		if (value instanceof Double d) return d;
		if (value instanceof Long l) return l;
		return realSlow(value);
	}

	private double realSlow(Object value) throws LeekRunException {
		if (value instanceof Double) {
			return (Double) value;
		} else if (value instanceof Long) {
			return (Long) value;
		} else if (value instanceof BigIntegerValue big) {
			return big.doubleValue();
		} else if (value instanceof Boolean) {
			return ((Boolean) value) ? 1 : 0;
		}
		int size = containerSize(value);
		if (size >= 0) return size;
		if (value instanceof IntegerIntervalLeekValue interval) {
			return (double) interval.intervalSize(this);
		} else if (value instanceof RealIntervalLeekValue interval) {
			return interval.intervalSize(this);
		} else if (value instanceof String) {
			var s = (String) value;
			if (s.equals("true")) return 1l;
			if (s.equals("false")) return 0l;
			if (s.isEmpty()) return 0l;
			ops(s.length());
			if (!NumberSyntax.isReal(s)) return s.length();
			try {
				return Double.parseDouble(s);
			} catch (Exception e) {
				return s.length();
			}
		} else if (value instanceof Box) {
			return real(((Box) value).get());
		} else if (value instanceof FunctionLeekValue) {
			return 0.0;
		} else if (value == null) {
			return 0.0;
		}
		throw new RuntimeException("Valeur invalide : " + value);
	}

	public int signum(Object value) throws LeekRunException {
		// Pour un float, on utile signum sinon ils sont castés en int 0
		if (value instanceof Double) {
			return (int) Math.signum((Double) value);
		}
		return integer(value);
	}

	public boolean not(Object value) throws LeekRunException {
		return !bool(value);
	}

	public Object minus(Object value) throws LeekRunException {
		if (value instanceof Long l) return -(long) l;
		if (value instanceof Double d) return -(double) d;
		if (value instanceof BigIntegerValue big) return big.negate();
		return -longint(value);
	}

	public Number minus(Number value) throws LeekRunException {
		if (value instanceof Long l) return -(long) l;
		if (value instanceof Double d) return -(double) d;
		if (value instanceof BigIntegerValue big) return big.negate();
		return -longint(value);
	}

	public long bnot(Object value) throws LeekRunException {
		return LeekValueManager.bnot(this, value);
	}

	public long bor(Object x, Object y) throws LeekRunException {
		if (x instanceof Long lx && y instanceof Long ly) return (long) lx | (long) ly;
		return longint(x) | longint(y);
	}

	public long band(Object x, Object y) throws LeekRunException {
		if (x instanceof Long lx && y instanceof Long ly) return (long) lx & (long) ly;
		return longint(x) & longint(y);
	}

	public long bxor(Object x, Object y) throws LeekRunException {
		if (x instanceof Long lx && y instanceof Long ly) return (long) lx ^ (long) ly;
		return longint(x) ^ longint(y);
	}

	public long shl(Object x, Object y) throws LeekRunException {
		if (x instanceof Long lx && y instanceof Long ly) return (long) lx << (long) ly;
		return longint(x) << longint(y);
	}

	public long shr(Object x, Object y) throws LeekRunException {
		if (x instanceof Long lx && y instanceof Long ly) return (long) lx >> (long) ly;
		return longint(x) >> longint(y);
	}

	public long ushr(Object x, Object y) throws LeekRunException {
		if (x instanceof Long lx && y instanceof Long ly) return (long) lx >>> (long) ly;
		return longint(x) >>> longint(y);
	}

	// Opérations binaires sur big_integer (#bigint) : division entière `\`, bits
	// `& | ^ ~` et décalages `<< >>`. Les opérandes sont promus en big_integer ;
	// le décalage `>>>` est traité comme `>>` (pas de largeur fixe en précision
	// arbitraire). Le résultat reste un big_integer.
	public BigIntegerValue bigIntdiv(Object x, Object y) throws LeekRunException {
		return bigOperand(x).divide(bigOperand(y));
	}

	public BigIntegerValue bigAnd(Object x, Object y) throws LeekRunException {
		return bigOperand(x).and(bigOperand(y));
	}

	public BigIntegerValue bigOr(Object x, Object y) throws LeekRunException {
		return bigOperand(x).or(bigOperand(y));
	}

	public BigIntegerValue bigXor(Object x, Object y) throws LeekRunException {
		return bigOperand(x).xor(bigOperand(y));
	}

	public BigIntegerValue bigShl(Object x, Object n) throws LeekRunException {
		return bigOperand(x).shiftLeft(intShift(n));
	}

	public BigIntegerValue bigShr(Object x, Object n) throws LeekRunException {
		return bigOperand(x).shiftRight(intShift(n));
	}

	/**
	 * Montant de décalage borné à l'intervalle d'un int (un `(int)` direct
	 * wrapperait un décalage ≥ 2³¹ vers un négatif → résultat silencieusement faux ;
	 * le clamp produit à la place une erreur propre OUT_OF_MEMORY au runtime).
	 */
	private int intShift(Object n) throws LeekRunException {
		long s = longint(n);
		if (s > Integer.MAX_VALUE) return Integer.MAX_VALUE;
		if (s < Integer.MIN_VALUE) return Integer.MIN_VALUE;
		return (int) s;
	}

	public BigIntegerValue bigNot(Object x) throws LeekRunException {
		return bigOperand(x).not();
	}

	/** Null vaut 0 sans erreur, comme pour les opérateurs d'integer (longint). */
	private BigIntegerValue bigOperand(Object x) throws LeekRunException {
		return x == null ? new BigIntegerValue(this, 0L) : BigIntegerValue.valueOf(this, x);
	}

	// Variantes « any » des opérations binaires, pour les emplacements dont le type
	// n'est pas connu à la compilation (case de tableau, valeur de map, champ, box) :
	// la promotion en big_integer s'y décide au runtime. Les variantes long
	// tronqueraient le big_integer à 64 bits (longint()), et réécrire ce long dans un
	// emplacement déclaré big_integer casse la lecture suivante, qui est castée en
	// BigIntegerValue.
	private boolean anyBig(Object x, Object y) {
		return x instanceof BigIntegerValue || y instanceof BigIntegerValue;
	}

	public Object borAny(Object x, Object y) throws LeekRunException {
		return anyBig(x, y) ? bigOr(x, y) : bor(x, y);
	}

	public Object bandAny(Object x, Object y) throws LeekRunException {
		return anyBig(x, y) ? bigAnd(x, y) : band(x, y);
	}

	public Object bxorAny(Object x, Object y) throws LeekRunException {
		return anyBig(x, y) ? bigXor(x, y) : bxor(x, y);
	}

	public Object shlAny(Object x, Object y) throws LeekRunException {
		return anyBig(x, y) ? bigShl(x, y) : shl(x, y);
	}

	public Object shrAny(Object x, Object y) throws LeekRunException {
		return anyBig(x, y) ? bigShr(x, y) : shr(x, y);
	}

	// `>>>` n'a pas de sens en précision arbitraire (pas de largeur fixe) : même
	// traitement que `>>`, comme la variante typée bigShr.
	public Object ushrAny(Object x, Object y) throws LeekRunException {
		return anyBig(x, y) ? bigShr(x, y) : ushr(x, y);
	}

	public Object intdivAny(Object x, Object y) throws LeekRunException {
		return anyBig(x, y) ? bigIntdiv(x, y) : intdiv(x, y);
	}

	public Object bnotAny(Object x) throws LeekRunException {
		return x instanceof BigIntegerValue ? bigNot(x) : bnot(x);
	}

	public long add(long x, long y) throws LeekRunException {
		return x + y;
	}

	public long add(long x, Long y) throws LeekRunException {
		return x + longint(y);
	}

	public long add(Long x, long y) throws LeekRunException {
		return longint(x) + y;
	}

	public long add(Long x, Long y) throws LeekRunException {
		return longint(x) + longint(y);
	}

	/*
	 * Les opérations génériques les plus appelées par le code généré ont un chemin rapide : les cas
	 * courants (Long, Double, tableaux) en quelques octets de bytecode, que le JIT inline et où il peut
	 * supprimer l'emballage des résultats intermédiaires. Le reste passe par `<nom>Slow`, la méthode
	 * complète inchangée (TestFastPaths vérifie que les deux rendent la même chose).
	 */
	public Object add(Object x, Object y) throws LeekRunException {
		if (x instanceof Long a && y instanceof Long b) return a + b;
		if (x instanceof Double a && y instanceof Double b) return a + b;
		return addSlow(x, y);
	}

	private Object addSlow(Object x, Object y) throws LeekRunException {
		if (x instanceof String || y instanceof String) {
			var v1_string = string(x);
			var v2_string = string(y);
			ops(v1_string.length() + v2_string.length());
			return v1_string + v2_string;
		}

		if (x instanceof ArrayLeekValue) {
			var array1 = (ArrayLeekValue) x;
			if (y instanceof ArrayLeekValue) {
				var array2 = (ArrayLeekValue) y;
				return array1.arrayConcat(this, array2);
			}

			ops(array1.size() * 2);
			var result = array1.copyArray(this, 1);
			result.push(this, y);
			return result;
		}

		if (x instanceof MapLeekValue) {
			var map1 = (MapLeekValue) x;
			if (y instanceof MapLeekValue) {
				var map2 = (MapLeekValue) y;

				return map1.mapMerge(this, map2);
			}
		}

		// Concatenate arrays
		if (x instanceof LegacyArrayLeekValue array1) {
			if (y instanceof LegacyArrayLeekValue array2) {
				ops((array1.size() + array2.size()) * 2);
				var retour = new LegacyArrayLeekValue(this);
				copyLegacyEntriesTo(retour, array1);
				copyLegacyEntriesTo(retour, array2);
				return retour;
			}
			ops(array1.size() * 2);
			var retour = new LegacyArrayLeekValue(this);
			copyLegacyEntriesTo(retour, array1);
			retour.push(this, y);
			return retour;
		}

		if (y instanceof LegacyArrayLeekValue array2) {
			ops(array2.size() * 2);
			var retour = new LegacyArrayLeekValue(this);
			retour.push(this, x);
			copyLegacyEntriesTo(retour, array2);
			return retour;
		}

		// Comme un tableau : union avec un ensemble, copie augmentée sinon. Après les tableaux v1-v3,
		// qui concatènent : `<1> + [2]` vaut `[<1>, 2]`.
		if (x instanceof SetLeekValue set1) {
			if (y instanceof SetLeekValue set2) {
				return set1.setUnion(this, set2);
			}
			ops(set1.size() * 2);
			var result = new SetLeekValue(this, set1, 1);
			result.setPut(this, y);
			return result;
		}

		if (x instanceof BigIntegerValue || y instanceof BigIntegerValue) {
			return bigOperand(x).add(bigOperand(y));
		}
		if (x instanceof Double || y instanceof Double) {
			return real(x) + real(y);
		}
		return longint(x) + longint(y);
	}

	/**
	 * Copie les entrées d'un LegacyArray dans un autre, en préservant les clés
	 * String (associatives) et en re-numérotant les clés numériques (push).
	 */
	private void copyLegacyEntriesTo(LegacyArrayLeekValue dest, LegacyArrayLeekValue source) throws LeekRunException {
		var iterator = source.iterator();
		while (iterator.hasNext()) {
			if (iterator.key() instanceof String) {
				dest.setForSet(dest.getOrCreateForSet(this, iterator.getKey(this)), iterator.getValue(this));
			} else {
				dest.push(this, iterator.getValue(this));
			}
			iterator.next();
		}
	}

	public long sub(Long x, Long y) throws LeekRunException {
		return longint(x) - longint(y);
	}

	public double sub(Double x, Double y) throws LeekRunException {
		return real(x) - real(y);
	}

	public Object sub(Object x, Object y) throws LeekRunException {
		if (x instanceof BigIntegerValue || y instanceof BigIntegerValue) {
			return bigOperand(x).subtract(bigOperand(y));
		}
		if (x instanceof Double || y instanceof Double) {
			return real(x) - real(y);
		}
		return longint(x) - longint(y);
	}

	public Object mul(Object x, Object y) throws LeekRunException {
		if (x instanceof BigIntegerValue || y instanceof BigIntegerValue) {
			return bigOperand(x).multiply(bigOperand(y));
		}
		if (x instanceof Double || y instanceof Double) {
			return real(x) * real(y);
		}
		return longint(x) * longint(y);
	}

	public Object div_v1(Object x, Object y) throws LeekRunException {
		double real_y = real(y);
		if (version == 1 && real_y == 0) {
			addSystemLog(AILog.ERROR, Error.DIVISION_BY_ZERO);
			return null;
		}
		return real(x) / real_y;
	}

	public double div(Object x, Object y) throws LeekRunException {
		return real(x) / real(y);
	}

	public long intdiv(Object x, Object y) throws LeekRunException {
		if (x instanceof Long lx && y instanceof Long ly) return (long) lx / (long) ly;
		return longint(x) / longint(y);
	}

	public Object mod(Object x, Object y) throws LeekRunException {
		// Diviseur nul : chemin lent (erreur en v1, exception Java ensuite)
		if (x instanceof Long a && y instanceof Long b && b != 0) return a % b;
		if (x instanceof Double a && y instanceof Double b) return a % b;
		return modSlow(x, y);
	}

	private Object modSlow(Object x, Object y) throws LeekRunException {
		if (x instanceof BigIntegerValue || y instanceof BigIntegerValue) {
			// `%` = reste (signe du dividende), comme l'opérateur entier
			return bigOperand(x).remainder(bigOperand(y));
		}
		if (x instanceof Double || y instanceof Double) {
			return real(x) % real(y);
		}
		long y_int = (y instanceof Long ly) ? ly : longint(y);
		if (version == 1 && y_int == 0) {
			addSystemLog(AILog.ERROR, Error.DIVISION_BY_ZERO);
			return null;
		}
		long x_int = (x instanceof Long lx) ? lx : longint(x);
		return x_int % y_int;
	}

	public long pow(long x, long y) throws LeekRunException {
		return intPow(x, y);
	}

	/** Jusqu'à la v4, `(long) Math.pow`, arrondi au double au-delà de 2^53 : les IA existantes gardent leurs résultats. */
	private long intPow(long x, long y) {
		return version >= 5 ? longPow(x, y) : (long) Math.pow(x, y);
	}

	/**
	 * Puissance entière : Math.pow, exact tant que le résultat tient sur 53 bits, et au-delà le calcul
	 * exact s'il tient dans un long. Un débordement garde la saturation de `(long) Math.pow`.
	 */
	private static long longPow(long x, long y) {
		double d = Math.pow(x, y);
		// Au-delà de 2^63, le résultat déborde : saturé comme avant
		if (y < 0 || Math.abs(d) < 0x1p53 || Math.abs(d) >= 0x1p63) return (long) d;
		long result = 1, base = x;
		try {
			while (true) {
				if ((y & 1) != 0) result = Math.multiplyExact(result, base);
				y >>= 1;
				if (y == 0) return result;
				base = Math.multiplyExact(base, base);
			}
		} catch (ArithmeticException e) {
			return (long) d;
		}
	}

	public double pow(double x, double y) throws LeekRunException {
		return Math.pow(x, y);
	}

	public double pow(Double x, long y) throws LeekRunException {
		return Math.pow(real(x), y);
	}

	public long pow(Long x, long y) throws LeekRunException {
		return intPow(longint(x), y);
	}

	public Number pow(Object x, Object y) throws LeekRunException {
		if (x instanceof BigIntegerValue || y instanceof BigIntegerValue) {
			var base = bigOperand(x);
			long exp = longint(y);
			// Exposant négatif : résultat fractionnaire tronqué à 0 (comme la
			// puissance entière `Math.pow` castée en long).
			if (exp < 0) return BigIntegerValue.valueOf(this, 0L);
			return base.pow(version >= 5 ? BigIntegerValue.intExponent(exp) : (int) exp);
		}
		if (x instanceof Double || y instanceof Double) {
			return Math.pow(real(x), real(y));
		}
		return intPow(longint(x), longint(y));
	}

	/** v5 strict, `m[k] op= v` : une clé absente d'une map est une erreur au lieu de partir de null (cf LeekArrayAccess). */
	public void requireMapKey(Object map, Object key) throws LeekRunException {
		if (map instanceof MapLeekValue m && !m.containsKey(key)) {
			throw new LeekRunException(Error.MAP_KEY_NOT_FOUND, new String[] { export(key) });
		}
	}

	/** v5 : `x += y` étend un conteneur en place quel que soit l'emplacement, tranché une fois par IA. */
	private boolean inPlaceAddEq;

	/** `x += y` sur un emplacement autre qu'une locale : en place en v5, une copie avant. */
	public Object addAssign(Object x, Object y) throws LeekRunException {
		return inPlaceAddEq ? add_eq(x, y) : add(x, y);
	}

	public boolean isInPlaceAddEq() {
		return inPlaceAddEq;
	}

	public Object add_eq(Object x, Object y) throws LeekRunException {
		if (x instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) x).add_eq(this, y);
		}
		if (x instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) x).add_eq(this, y);
		}
		if (x instanceof MapLeekValue) {
			return ((MapLeekValue) x).add_eq(this, y);
		}
		if (x instanceof SetLeekValue set) {
			return set.add_eq(this, y);
		}
		return add(x, y);
	}

	public Object sub_eq(Object x, Object y) throws LeekRunException {
		if (x instanceof Box) {
			return ((Box) x).sub_eq(y);
		}
		return null;
	}

	public Object mul_eq(Object x, Object y) throws LeekRunException {
		if (x instanceof Box) {
			return ((Box) x).mul_eq(y);
		}
		return null;
	}

	public double div_eq(Object x, Object y) throws LeekRunException {
		if (x instanceof Box) {
			return ((Box) x).div_eq(y);
		}
		return 0.0;
	}

	public Object div_eq_v1(Object x, Object y) throws LeekRunException {
		if (x instanceof Box) {
			return ((Box) x).div_eq_v1(y);
		}
		return null;
	}

	public Object intdiv_eq(Object x, Object y) throws LeekRunException {
		if (x instanceof Box) {
			return ((Box) x).intdiv_eq(y);
		}
		return null;
	}

	public Object mod_eq(Object x, Object y) throws LeekRunException {
		if (x instanceof Box) {
			return ((Box) x).mod_eq(y);
		}
		return null;
	}

	public Object bor_eq(Object x, Object y) throws LeekRunException {
		if (x instanceof Box) {
			return ((Box) x).bor_eq(y);
		}
		return 0l;
	}

	public Object band_eq(Object x, Object y) throws LeekRunException {
		if (x instanceof Box) {
			return ((Box) x).band_eq(y);
		}
		return 0l;
	}

	public Object bxor_eq(Object x, Object y) throws LeekRunException {
		if (x instanceof Box) {
			return ((Box) x).bxor_eq(y);
		}
		return 0l;
	}

	public Object increment(Object x) throws LeekRunException {
		if (x instanceof Box) {
			return ((Box) x).increment();
		}
		return null;
	}

	public int intOrNull(Object value) throws LeekRunException {
		if (value == null)
			return -1;
		return integer(value);
	}

	public long longOrNull(Object value) throws LeekRunException {
		if (value == null)
			return -1;
		return longint(value);
	}

	public Long longintOrNull(Object value) throws LeekRunException {
		if (value == null)
			return null;
		return longint(value);
	}

	public Double realOrNull(Object value) throws LeekRunException {
		if (value == null)
			return null;
		return real(value);
	}

	/**
	 * v5 : conversion vers integer d'une valeur qui peut être null. null n'est pas un entier :
	 * IMPOSSIBLE_CAST, là où longint() rend 0. Le reste suit longint().
	 */
	public long longintNotNull(Object value) throws LeekRunException {
		if (value instanceof Box<?> box) value = box.get();
		if (value == null) throw new LeekRunException(Error.IMPOSSIBLE_CAST, new String[] { "null", "integer" });
		return longint(value);
	}

	/**
	 * v5 : valeur insérée dans un conteneur typé dont l'élément `type` exclut null (`Array<A>`,
	 * `Set<string>`, valeur ou clé d'une `Map`) : null y est refusé à l'insertion plutôt qu'à la
	 * lecture, loin de sa cause. Gratuit en opérations, comme les autres conversions.
	 */
	public Object nonNullElement(Object value, String type) throws LeekRunException {
		if (value == null) throw new LeekRunException(Error.IMPOSSIBLE_CAST, new String[] { "null", type });
		return value;
	}

	/**
	 * v5 : une valeur any convertie en Array / Map / Set typés (`Array<integer> a = f()`) : son
	 * contenu doit avoir le type déclaré, sinon IMPOSSIBLE_CAST ici plutôt qu'à la lecture de
	 * l'élément fautif. Une opération par élément parcouru (cf ContentType).
	 */
	public <T> T checkContent(T value, ContentType type) throws LeekRunException {
		if (value != null) type.check(this, value);
		return value;
	}

	/**
	 * v5 : argument integer d'une fonction système appelée par son enveloppe générique. Null n'y
	 * vaut plus 0 (une vraie entité, une vraie case) : erreur journalisée et ClassCastException, que
	 * l'enveloppe change en valeur par défaut de l'appel ; erreur depuis un fichier strict.
	 */
	public long longintArgument(Object value, int argument, boolean strict) throws LeekRunException {
		if (value instanceof Box<?> box) value = box.get();
		if (value == null) nullArgument(argument, Type.INT, strict);
		return longint(value);
	}

	/** v5 : comme {@link #longintArgument}, vers real. */
	public double realArgument(Object value, int argument, boolean strict) throws LeekRunException {
		if (value instanceof Box<?> box) value = box.get();
		if (value == null) nullArgument(argument, Type.REAL, strict);
		return real(value);
	}

	private void nullArgument(int argument, Type type, boolean strict) throws LeekRunException {
		if (strict) throw new LeekRunException(Error.WRONG_ARGUMENT_TYPE, new String[] { String.valueOf(argument), "null", "null", type.toString() });
		logWrongType(argument, null, type, "");
		throw DEFAULT_VALUE;
	}

	// Signal « valeur par défaut » pour l'enveloppe générique, qui le rattrape toujours : préalloué,
	// sans pile d'appels (la remplir à chaque argument du mauvais type coûterait des microsecondes)
	private static final ClassCastException DEFAULT_VALUE = new ClassCastException() {
		@Override
		public synchronized Throwable fillInStackTrace() { return this; }
	};

	/** v5 : comme {@link #longintNotNull}, vers real. */
	public double realNotNull(Object value) throws LeekRunException {
		if (value instanceof Box<?> box) value = box.get();
		if (value == null) throw new LeekRunException(Error.IMPOSSIBLE_CAST, new String[] { "null", "real" });
		return real(value);
	}

	/**
	 * Argument integer|null d'une fonction système : un réel ou un big_integer est tronqué,
	 * null reste null. Tout autre type lève DEFAULT_VALUE, et l'appel rend sa valeur par défaut.
	 */
	public static Long toLongOrNull(Object value) {
		if (value == null || value instanceof Long) return (Long) value;
		if (value instanceof Double d) return (long) (double) d;
		if (value instanceof BigIntegerValue big) return big.longValue();
		throw DEFAULT_VALUE;
	}

	/**
	 * Argument d'une fonction système appelée par son enveloppe générique : la valeur si elle est
	 * null ou du type attendu, comme un cast. Tout autre type lève DEFAULT_VALUE.
	 */
	@SuppressWarnings("unchecked")
	public static <T> T castArgument(Object value, Class<T> type) {
		if (value == null || type.isInstance(value)) return (T) value;
		throw DEFAULT_VALUE;
	}

	/**
	 * v1 : `return x` d'une variable dont la Box n'est tenue que par elle (cf
	 * LeekVariableDeclarationInstruction.isPrivateBox). Une Box neuve qui contient la même valeur,
	 * sans opération : l'appelant reçoit toujours une Box, qu'il lit, copie ou garde en référence
	 * comme celle de la variable (qui n'existe plus après le retour), et la Box de la variable ne
	 * quitte pas la fonction.
	 */
	public Object returnV1(Object variable) throws LeekRunException {
		return variable instanceof Box ? returnValueV1(variable) : variable;
	}

	/** v1 : une Box neuve de la valeur (d'une Box, la valeur qu'elle tient), sans opération : `return x` d'une variable, avec ou sans Box (cf LeekVariableDeclarationInstruction.unboxIfPrivateV1). */
	public Object returnValueV1(Object value) throws LeekRunException {
		var copy = new Box<Object>(this);
		copy.setRef(value);
		return copy;
	}

	public Object copy(Object value) throws LeekRunException {
		return LeekOperations.clone(this, value);
	}

	public Object copy(Object value, int level) throws LeekRunException {
		return LeekOperations.clone(this, value, level);
	}

	public String string(Object value) throws LeekRunException {
		if (value instanceof Double) {
			return doubleToString(this, (Double) value);
		} else if (value instanceof Long) {
			this.ops(3);
			return String.valueOf((Long) value);
		} else if (value instanceof Boolean) {
			return String.valueOf((Boolean) value);
		} else if (value instanceof String) {
			return (String) value;
		} else if (value instanceof LeekValue leekValue) {
			return leekValue.string(this, new HashSet<Object>());
		} else if (value instanceof Box box) {
			return string(box.get());
		} else if (value == null) {
			return "null";
		}
		throw new RuntimeException("Valeur invalide : " + value);
	}

	public String string(Object value, Set<Object> visited) throws LeekRunException {
		if (value instanceof Double) {
			return doubleToString(this, (Double) value);
		} else if (value instanceof Long) {
			this.ops(3);
			return String.valueOf((Long) value);
		} else if (value instanceof Boolean) {
			return String.valueOf((Boolean) value);
		} else if (value instanceof String) {
			return (String) value;
		} else if (value instanceof LeekValue leekValue) {
			return leekValue.string(this, visited);
		} else if (value instanceof Box) {
			return string(((Box) value).get());
		} else if (value == null) {
			return "null";
		}
		throw new RuntimeException("Valeur invalide : " + value);
	}

	public static String doubleToString(AI ai, double value) {
		ai.opsNoCheck(3);
		if (ai.getVersion() >= 2) {
			if (value == Double.POSITIVE_INFINITY) return "∞";
			if (value == Double.NEGATIVE_INFINITY) return "-∞";
			return String.valueOf((Double) value);
		} else {
			DecimalFormat df = new DecimalFormat();
			df.setMinimumFractionDigits(0);
			return df.format((Double) value);
		}
	}

	public String export(Object value) throws LeekRunException {
		if (value instanceof Double) {
			return doubleToString(this, (Double) value);
		} else if (value instanceof Long) {
			this.opsNoCheck(3);
			return String.valueOf((Long) value);
		} else if (value instanceof Boolean) {
			return String.valueOf((Boolean) value);
		} else if (value instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) value).export(this, new HashSet<Object>());
		} else if (value instanceof NativeObjectLeekValue o) {
			return o.export(new HashSet<Object>());
		} else if (value instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) value).export(this, new HashSet<Object>());
		} else if (value instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) value).string(this, new HashSet<Object>());
		} else if (value instanceof MapLeekValue) {
			return ((MapLeekValue) value).string(this, new HashSet<Object>());
		} else if (value instanceof SetLeekValue set) {
			return set.string(this, new HashSet<Object>());
		} else if (value instanceof IntervalLeekValue interval) {
			return interval.string(this, new HashSet<Object>());
		} else if (value instanceof BigIntegerValue big) {
			return big.string(this, new HashSet<Object>());
		} else if (value instanceof String) {
			return "\"" + value + "\"";
		} else if (value instanceof ClassLeekValue) {
			return ((ClassLeekValue) value).string(this);
		} else if (value instanceof FunctionLeekValue function) {
			return function.toString();
		} else if (value instanceof Box) {
			return export(((Box) value).get());
		} else if (value == null) {
			return "null";
		}
		throw new RuntimeException("Valeur invalide : " + value + " class=" + value.getClass());
	}

	public String export(Object value, Set<Object> visited) throws LeekRunException {
		if (value instanceof Double) {
			return doubleToString(this, (Double) value);
		} else if (value instanceof Long) {
			this.ops(3);
			return String.valueOf((Long) value);
		} else if (value instanceof Boolean) {
			return String.valueOf((Boolean) value);
		} else if (value instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) value).export(this, visited);
		} else if (value instanceof NativeObjectLeekValue o) {
			return o.export(visited);
		} else if (value instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) value).export(this, visited);
		} else if (value instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) value).string(this, visited);
		} else if (value instanceof MapLeekValue) {
			return ((MapLeekValue) value).string(this, visited);
		} else if (value instanceof SetLeekValue) {
			return ((SetLeekValue) value).string(this, visited);
		} else if (value instanceof IntervalLeekValue) {
			return ((IntervalLeekValue) value).string(this, visited);
		} else if (value instanceof BigIntegerValue) {
			return ((BigIntegerValue) value).string(this, visited);
		} else if (value instanceof String) {
			return "\"" + value + "\"";
		} else if (value instanceof ClassLeekValue) {
			return ((ClassLeekValue) value).string(this);
		} else if (value instanceof FunctionLeekValue) {
			return ((FunctionLeekValue) value).toString();
		} else if (value instanceof Box) {
			return export(((Box) value).get());
		} else if (value == null) {
			return "null";
		}
		throw new RuntimeException("Valeur invalide : " + value + " class=" + value.getClass());
	}

	/** Nœuds JSON construits depuis le début de l'IA (cf toJSON), compteur qui ne fait que croître. */
	private long jsonNodes = 0;

	public long getJsonNodes() {
		return jsonNodes;
	}

	public Object toJSON(Object v) throws LeekRunException {
		return toJSON(v, new HashSet<>());
	}

	public Object toJSON(Object v, HashSet<Object> visited) throws LeekRunException {
		// Facturé par nœud pendant la construction : une référence partagée se ré-encode à
		// chaque occurrence, l'arbre peut être bien plus gros que la valeur en RAM.
		jsonNodes++;
		ops(JSON_NODE_OPERATIONS);
		if (v instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) v).toJSON(this, visited);
		}
		if (v instanceof MapLeekValue) {
			return ((MapLeekValue) v).toJSON(this, visited);
		}
		if (v instanceof RealIntervalLeekValue) {
			// TODO
			return Json.createObject();
		}
		if (v instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) v).toJSON(this, visited);
		}
		if (v instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) v).toJSON(this, visited);
		}
		if (v instanceof NativeObjectLeekValue o) {
			return o.toJSON(this, visited);
		}
		if (v instanceof BigIntegerValue big) {
			// Le BigIntegerValue.toString() tronque les grands nombres (affichage) :
			// pour le JSON il faut la valeur entière COMPLÈTE, sinon le JSON est
			// invalide. On passe le java.math.BigInteger. #bigint
			return big.getValue();
		}
		return v;
	}

	public boolean isPrimitive(Object value) {
		// Fast path : Long/Double/Boolean/String/null/FunctionLeekValue/ClassLeekValue
		// sont tous primitifs et largement majoritaires en sérialisation.
		if (value == null) return true;
		if (value instanceof Number || value instanceof Boolean || value instanceof String) return true;
		// Les containers mutables (qui peuvent former des cycles).
		// IntegerInterval/RealInterval sont immuables donc primitifs.
		return !(value instanceof ArrayLeekValue || value instanceof MapLeekValue || value instanceof LegacyArrayLeekValue || value instanceof SetLeekValue || value instanceof ObjectLeekValue || value instanceof NativeObjectLeekValue);
	}

	public boolean isIterable(Object value) throws LeekRunException {
		boolean ok = value instanceof LegacyArrayLeekValue || value instanceof ArrayLeekValue || value instanceof MapLeekValue || value instanceof SetLeekValue || value instanceof IntervalLeekValue;
		if (!ok && version >= 2) {
			addSystemLog(AILog.ERROR, Error.NOT_ITERABLE, new Object[] { value });
		}
		return ok;
	}

	public Iterator<Entry<Object, Object>> iterator(Object value) {
		return containerIterator(value);
	}

	private static Iterator<Entry<Object, Object>> containerIterator(Object value) {
		if (value instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) value).iterator();
		} else if (value instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) value).genericIterator();
		} else if (value instanceof MapLeekValue) {
			return ((MapLeekValue) value).entrySet().iterator();
		} else if (value instanceof SetLeekValue set) {
			return set.genericIterator();
		} else if (value instanceof IntervalLeekValue interval) {
			return interval.iterator();
		}
		return null;
	}

	/*
	 * Parcours d'un foreach compilé (cf ForeachBlock.isIndexed). Un ArrayLeekValue se parcourt par
	 * index, sans allouer d'itérateur : foreachIterator rend le tableau lui-même à la place de
	 * l'itérateur, et l'index courant vit dans une locale int du code généré, passée à chaque appel
	 * puis incrémentée. Même parcours qu'ArrayLeekValue.ArrayIterator : taille relue à chaque tour,
	 * lecture par ArrayList.get(int) (sans opérations), clé en Long. Les autres conteneurs passent par
	 * leur itérateur. Ces méthodes servent toutes les boucles de toutes les IA : les itérateurs connus
	 * sont testés un par un pour que chaque appel reste monomorphe pour le JIT (le dernier, générique,
	 * ne voit en pratique que ceux des maps).
	 */

	public static Object foreachIterator(Object value) {
		return value instanceof ArrayLeekValue ? value : containerIterator(value);
	}

	@SuppressWarnings("unchecked")
	public static boolean foreachHasNext(Object iterator, int index) {
		if (iterator instanceof ArrayLeekValue array) return index < array.size();
		if (iterator instanceof SetLeekValue.SetIterator set) return set.hasNext();
		if (iterator instanceof IntegerIntervalLeekValue.IntervalIterator interval) return interval.hasNext();
		if (iterator instanceof RealIntervalLeekValue.IntervalIterator interval) return interval.hasNext();
		return ((Iterator<Entry<Object, Object>>) iterator).hasNext();
	}

	/** L'entrée suivante, ou le tableau lui-même : sa clé et sa valeur se lisent par foreachKey et foreachEntryValue. */
	@SuppressWarnings("unchecked")
	public static Object foreachEntry(Object iterator) {
		if (iterator instanceof ArrayLeekValue) return iterator;
		if (iterator instanceof SetLeekValue.SetIterator set) return set.next();
		if (iterator instanceof IntegerIntervalLeekValue.IntervalIterator interval) return interval.next();
		if (iterator instanceof RealIntervalLeekValue.IntervalIterator interval) return interval.next();
		return ((Iterator<Entry<Object, Object>>) iterator).next();
	}

	@SuppressWarnings("unchecked")
	public static Object foreachKey(Object entry, int index) {
		if (entry instanceof ArrayLeekValue) return (long) index;
		if (entry instanceof SetLeekValue.SetIterator set) return set.getKey();
		if (entry instanceof IntegerIntervalLeekValue.IntervalIterator interval) return interval.getKey();
		if (entry instanceof RealIntervalLeekValue.IntervalIterator interval) return interval.getKey();
		return ((Entry<Object, Object>) entry).getKey();
	}

	@SuppressWarnings("unchecked")
	public static Object foreachEntryValue(Object entry, int index) {
		if (entry instanceof ArrayLeekValue array) return array.get(index);
		if (entry instanceof SetLeekValue.SetIterator set) return set.getValue();
		if (entry instanceof IntegerIntervalLeekValue.IntervalIterator interval) return interval.getValue();
		if (entry instanceof RealIntervalLeekValue.IntervalIterator interval) return interval.getValue();
		return ((Entry<Object, Object>) entry).getValue();
	}

	/** La valeur suivante, quand seule la valeur est lue. */
	@SuppressWarnings("unchecked")
	public static Object foreachValue(Object iterator, int index) {
		if (iterator instanceof ArrayLeekValue array) return array.get(index);
		if (iterator instanceof SetLeekValue.SetIterator set) return set.next().getValue();
		if (iterator instanceof IntegerIntervalLeekValue.IntervalIterator interval) return interval.next().getValue();
		if (iterator instanceof RealIntervalLeekValue.IntervalIterator interval) return interval.next().getValue();
		return ((Iterator<Entry<Object, Object>>) iterator).next().getValue();
	}

	/**
	 * Accès optionnel `obj?.field` : retourne null si l'objet est null,
	 * sinon délègue à {@link #getField}. L'objet n'est évalué qu'une fois (argument).
	 */
	public Object getFieldNullSafe(Object value, String field, ClassLeekValue fromClass) throws LeekRunException {
		if (value == null) return null;
		return getField(value, field, fromClass);
	}

	/**
	 * Appel de méthode optionnel `obj?.method()` : retourne null si l'objet
	 * est null, sinon délègue à {@link #callObjectAccess}.
	 */
	public Object callObjectAccessNullSafe(Object value, String field, String method, ClassLeekValue fromClass, Object... args) throws LeekRunException {
		if (value == null) return null;
		return callObjectAccess(value, field, method, fromClass, args);
	}

	public Object getField(Object value, String field, ClassLeekValue fromClass) throws LeekRunException {
		if (field.equals("class")) {
			return classOf(value);
		}
		if (value instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) value).getField(field, fromClass);
		}
		if (value instanceof ClassLeekValue) {
			return ((ClassLeekValue) value).getField(field, fromClass);
		}
		if (value instanceof NativeObjectLeekValue object) {
			Class<?> valueClass = value.getClass();
			try {
				var cached = accessibleField(valueClass, field, fromClass);
				if (cached == null) return null;
				var f = cached.field();
				return f.get(value);
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				// Method ?
				try {
					var clazz = userClass(valueClass);
					// Méthode utilisée comme valeur (`obj.m`) : liée à son receveur
					var method = clazz.readMethod(value, field, fromClass);
					if (method == ClassLeekValue.ACCESS_DENIED) return null;
					if (method == null) method = clazz.genericMethods.get(field);
					if (method != null) return method;
				} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e1) {
					addSystemLog(AILog.ERROR, e1);
				}
			}
		}
		addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new Object[] { value, field });
		return null;
	}

	private Field getWriteableField(Object object, String field, ClassLeekValue fromClass) throws LeekRunException, NoSuchFieldException, SecurityException {
		return getWriteableField(object, field, fromClass, false);
	}

	/** javaClassName : nom de classe Java brut dans l'erreur (field_* et initField) au lieu du nom LeekScript. */
	private Field getWriteableField(Object object, String field, ClassLeekValue fromClass, boolean javaClassName) throws LeekRunException, NoSuchFieldException, SecurityException {
		var cached = accessibleField(object.getClass(), field, fromClass);
		if (cached == null) return null;
		if (cached.isFinal()) {
			var className = javaClassName ? object.getClass().getName() : userClassName(object.getClass());
			this.addSystemLog(AILog.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD, new String[] { className, field });
			return null;
		}
		return cached.field();
	}

	/**
	 * Écriture d'un champ d'objet natif via le chemin dynamique (objet manipulé en `any`).
	 * Applique les mêmes conversions que le code généré statiquement (compileConvert) :
	 * un champ `integer` reçoit longint(value), un champ `real` reçoit real(value), etc.
	 * Sans ça, Field.set() jette IllegalArgumentException (ex : null ou un real assigné
	 * à un long) et l'échec était remonté à tort en UNKNOWN_FIELD alors que le champ
	 * existe. Retourne la valeur réellement affectée (valeur de l'expression d'assignation).
	 */
	private Object setFieldConverted(Object object, Field f, Object value) throws LeekRunException {
		var type = f.getType();
		try {
			// v5 : null vers un champ integer / real est une erreur, comme sur le chemin statique
			if (type == long.class) {
				long v = LanguageFeature.NULL_TO_NUMBER_ERROR.enabledIn(version) ? longintNotNull(value) : longint(value);
				f.setLong(object, v);
				return v;
			}
			if (type == double.class) {
				double v = LanguageFeature.NULL_TO_NUMBER_ERROR.enabledIn(version) ? realNotNull(value) : real(value);
				f.setDouble(object, v);
				return v;
			}
			if (type == boolean.class) {
				boolean v = bool(value);
				f.setBoolean(object, v);
				return v;
			}
			if (type == Long.class) {
				var v = longintOrNull(value);
				f.set(object, v);
				return v;
			}
			if (type == Double.class) {
				var v = realOrNull(value);
				f.set(object, v);
				return v;
			}
			// Un champ big_integer accepte n'importe quel nombre : sans cette
			// conversion, Field.set() jette IllegalArgumentException pour un Long
			// (`obj.big = 5`) et l'affectation était silencieusement perdue. (#bigint)
			if (type == BigIntegerValue.class) {
				var v = value == null ? null : BigIntegerValue.valueOf(this, value);
				f.set(object, v);
				return v;
			}
			f.set(object, value);
			return value;
		} catch (IllegalArgumentException | IllegalAccessException e) {
			// Type incompatible non convertible (ex : un string dans un champ de classe) :
			// même sémantique que le cast du chemin statique
			addSystemLog(AILog.ERROR, Error.IMPOSSIBLE_CAST, new Object[] {
				value == null ? "null" : javaTypeToLS(value.getClass().getName()),
				javaTypeToLS(type.getName()) });
			return null;
		}
	}

	/** Le champ en cache, ou null après avoir journalisé l'erreur s'il est privé ou protégé et hors de portée de fromClass. */
	private CachedField accessibleField(Class<?> clazz, String name, ClassLeekValue fromClass) throws LeekRunException, NoSuchFieldException {
		var cached = getCachedField(clazz, name);
		var field = cached.field();
		// Classe déclarante (pas celle de l'instance) : une méthode héritée définie dans A
		// doit garder l'accès à ses champs même si l'instance runtime est une sous-classe.
		var declaring = field.getDeclaringClass();
		if (cached.isPrivate()) {
			if (fromClass == null || declaring != fromClass.clazz) {
				addSystemLog(AILog.ERROR, Error.PRIVATE_FIELD, new Object[] { userClassName(declaring), field.getName() });
				return null;
			}
		} else if (cached.isProtected()) {
			if (fromClass == null || !declaring.isAssignableFrom(fromClass.clazz)) {
				addSystemLog(AILog.ERROR, Error.PROTECTED_FIELD, new Object[] { userClassName(declaring), field.getName() });
				return null;
			}
		}
		return cached;
	}

	public Object initField(Object object, String field, Object value) throws LeekRunException {
		if (object instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) object).initField(field, value);
		}
		try {
			return setFieldConverted(object, getFieldCached(object.getClass(), field), value);
		} catch (NoSuchFieldException | SecurityException e) {
			// Champ réellement inexistant
		}
		addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new Object[] { object, field });
		return null;
	}

	public Object setField(Object object, String field, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (object instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) object).setField(field, value);
		}
		if (object instanceof ClassLeekValue) {
			if (!((ClassLeekValue) object).canWriteStaticField(field, fromClass)) return null;
			return ((ClassLeekValue) object).setField(field, value);
		}
		if (object instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(object, field, fromClass, true);
				if (f == null) return null;
				return setFieldConverted(object, f, value);
			} catch (NoSuchFieldException | SecurityException e) {
				// Champ réellement inexistant
			}
		}
		addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new Object[] { object, field });
		return null;
	}

	public Object field_inc(Object object, String field, ClassLeekValue fromClass) throws LeekRunException {
		if (object instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) object).field_inc(field);
		}
		if (object instanceof ClassLeekValue) {
			if (!((ClassLeekValue) object).canWriteStaticField(field, fromClass)) return null;
			return ((ClassLeekValue) object).getFieldL(field).increment();
		}
		try {
			var f = getWriteableField(object, field, fromClass, true);
			if (f == null) return null;
			var previous = f.get(object);
			setFieldConverted(object, f, add(previous, 1l));
			return previous;
		} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
			addSystemLog(AILog.ERROR, e);
		}

		addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new Object[] { object, field });
		return null;
	}

	public Object field_pre_inc(Object object, String field, ClassLeekValue fromClass) throws LeekRunException {
		if (object instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) object).field_pre_inc(field);
		}
		if (object instanceof ClassLeekValue) {
			if (!((ClassLeekValue) object).canWriteStaticField(field, fromClass)) return null;
			return ((ClassLeekValue) object).getFieldL(field).pre_increment();
		}
		try {
			var f = getWriteableField(object, field, fromClass, true);
			if (f == null) return null;
			return setFieldConverted(object, f, add(f.get(object), 1l));
		} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
			addSystemLog(AILog.ERROR, e);
		}
		addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new Object[] { object, field });
		return null;
	}

	public Object field_dec(Object object, String field, ClassLeekValue fromClass) throws LeekRunException {
		if (object instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) object).field_dec(field);
		}
		if (object instanceof ClassLeekValue) {
			if (!((ClassLeekValue) object).canWriteStaticField(field, fromClass)) return null;
			return ((ClassLeekValue) object).getFieldL(field).decrement();
		}
		try {
			var f = getWriteableField(object, field, fromClass, true);
			if (f == null) return null;
			var previous = f.get(object);
			setFieldConverted(object, f, sub(previous, 1l));
			return previous;
		} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
			addSystemLog(AILog.ERROR, e);
		}
		addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new Object[] { object, field });
		return null;
	}

	public Object field_pre_dec(Object object, String field, ClassLeekValue fromClass) throws LeekRunException {
		if (object instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) object).field_pre_dec(field);
		}
		if (object instanceof ClassLeekValue) {
			if (!((ClassLeekValue) object).canWriteStaticField(field, fromClass)) return null;
			return ((ClassLeekValue) object).getFieldL(field).pre_decrement();
		}
		try {
			var f = getWriteableField(object, field, fromClass, true);
			if (f == null) return null;
			return setFieldConverted(object, f, sub(f.get(object), 1l));
		} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
			addSystemLog(AILog.ERROR, e);
		}
		addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new Object[] { object, field });
		return null;
	}

	public Object field_add_eq(Object object, String field, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (object instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) object).field_add_eq(field, value);
		}
		if (object instanceof ClassLeekValue) {
			if (!((ClassLeekValue) object).canWriteStaticField(field, fromClass)) return null;
			return ((ClassLeekValue) object).getFieldL(field).add_eq(value);
		}
		try {
			var f = getWriteableField(object, field, fromClass, true);
			if (f == null) return null;
			return setFieldConverted(object, f, addAssign(f.get(object), value));
		} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
			addSystemLog(AILog.ERROR, e);
		}
		addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new Object[] { object, field });
		return null;
	}

	public Object field_coalesce_eq(Object object, String field, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (object instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) object).field_coalesce_eq(field, value);
		}
		if (object instanceof ClassLeekValue) {
			if (!((ClassLeekValue) object).canWriteStaticField(field, fromClass)) return null;
			return ((ClassLeekValue) object).field_coalesce_eq(field, value);
		}
		try {
			var f = getWriteableField(object, field, fromClass, true);
			if (f == null) return null;
			var current = f.get(object);
			if (current != null) return current;
			return setFieldConverted(object, f, value);
		} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
			addSystemLog(AILog.ERROR, e);
		}
		addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new Object[] { object, field });
		return null;
	}

	public Object field_sub_eq(Object object, String field, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (object instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) object).field_sub_eq(field, value);
		}
		if (object instanceof ClassLeekValue) {
			if (!((ClassLeekValue) object).canWriteStaticField(field, fromClass)) return null;
			return ((ClassLeekValue) object).getFieldL(field).sub_eq(value);
		}
		try {
			var f = getWriteableField(object, field, fromClass, true);
			if (f == null) return null;
			return setFieldConverted(object, f, sub(f.get(object), value));
		} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
			addSystemLog(AILog.ERROR, e);
		}
		addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new Object[] { object, field });
		return null;
	}

	public Object field_mul_eq(Object object, String field, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (object instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) object).field_mul_eq(field, value);
		}
		if (object instanceof ClassLeekValue) {
			if (!((ClassLeekValue) object).canWriteStaticField(field, fromClass)) return null;
			return ((ClassLeekValue) object).getFieldL(field).mul_eq(value);
		}
		try {
			var f = getWriteableField(object, field, fromClass, true);
			if (f == null) return null;
			return setFieldConverted(object, f, mul(f.get(object), value));
		} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
			addSystemLog(AILog.ERROR, e);
		}
		addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new Object[] { object, field });
		return null;
	}

	public Object field_pow_eq(Object object, String field, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (object instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) object).field_pow_eq(field, value);
		}
		if (object instanceof ClassLeekValue) {
			if (!((ClassLeekValue) object).canWriteStaticField(field, fromClass)) return null;
			return ((ClassLeekValue) object).getFieldL(field).pow_eq(value);
		}
		try {
			var f = getWriteableField(object, field, fromClass, true);
			if (f == null) return null;
			return setFieldConverted(object, f, pow(f.get(object), value));
		} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
			addSystemLog(AILog.ERROR, e);
		}
		addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new Object[] { object, field });
		return null;
	}

	public Object field_div_eq(Object object, String field, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (object instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) object).field_div_eq(field, value);
		}
		if (object instanceof ClassLeekValue) {
			if (!((ClassLeekValue) object).canWriteStaticField(field, fromClass)) return null;
			return ((ClassLeekValue) object).getFieldL(field).div_eq(value);
		}
		try {
			var f = getWriteableField(object, field, fromClass, true);
			if (f == null) return null;
			return setFieldConverted(object, f, div(f.get(object), value));
		} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
			addSystemLog(AILog.ERROR, e);
		}
		addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new Object[] { object, field });
		return null;
	}

	public Object field_intdiv_eq(Object object, String field, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (object instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) object).field_intdiv_eq(field, value);
		}
		if (object instanceof ClassLeekValue) {
			if (!((ClassLeekValue) object).canWriteStaticField(field, fromClass)) return null;
			return ((ClassLeekValue) object).getFieldL(field).intdiv_eq(value);
		}
		try {
			var f = getWriteableField(object, field, fromClass, true);
			if (f == null) return null;
			return setFieldConverted(object, f, intdivAny(f.get(object), value));
		} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
			addSystemLog(AILog.ERROR, e);
		}
		addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new Object[] { object, field });
		return null;
	}

	public Object field_mod_eq(Object object, String field, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (object instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) object).field_mod_eq(field, value);
		}
		if (object instanceof ClassLeekValue) {
			if (!((ClassLeekValue) object).canWriteStaticField(field, fromClass)) return null;
			return ((ClassLeekValue) object).getFieldL(field).mod_eq(value);
		}
		try {
			var f = getWriteableField(object, field, fromClass, true);
			if (f == null) return null;
			return setFieldConverted(object, f, mod(f.get(object), value));
		} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
			addSystemLog(AILog.ERROR, e);
		}
		addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new Object[] { object, field });
		return null;
	}

	public Object field_bor_eq(Object object, String field, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (object instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) object).field_bor_eq(field, value);
		}
		if (object instanceof ClassLeekValue) {
			if (!((ClassLeekValue) object).canWriteStaticField(field, fromClass)) return null;
			return ((ClassLeekValue) object).getFieldL(field).bor_eq(value);
		}
		try {
			var f = getWriteableField(object, field, fromClass);
			if (f == null) return null;
			return setFieldConverted(object, f, borAny(f.get(object), value));
		} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
			addSystemLog(AILog.ERROR, e);
		}
		addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new Object[] { object, field });
		return null;
	}

	public Object field_band_eq(Object object, String field, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (object instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) object).field_band_eq(field, value);
		}
		if (object instanceof ClassLeekValue) {
			if (!((ClassLeekValue) object).canWriteStaticField(field, fromClass)) return null;
			return ((ClassLeekValue) object).getFieldL(field).band_eq(value);
		}
		try {
			var f = getWriteableField(object, field, fromClass);
			if (f == null) return null;
			return setFieldConverted(object, f, bandAny(f.get(object), value));
		} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
			addSystemLog(AILog.ERROR, e);
		}
		addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new Object[] { object, field });
		return null;
	}

	public Object field_bxor_eq(Object object, String field, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (object instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) object).field_bxor_eq(field, value);
		}
		if (object instanceof ClassLeekValue) {
			if (!((ClassLeekValue) object).canWriteStaticField(field, fromClass)) return null;
			return ((ClassLeekValue) object).getFieldL(field).bxor_eq(value);
		}
		try {
			var f = getWriteableField(object, field, fromClass);
			if (f == null) return null;
			return setFieldConverted(object, f, bxorAny(f.get(object), value));
		} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
			addSystemLog(AILog.ERROR, e);
		}
		addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new Object[] { object, field });
		return null;
	}

	public Object field_shl_eq(Object object, String field, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (object instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) object).field_shl_eq(field, value);
		}
		if (object instanceof ClassLeekValue) {
			if (!((ClassLeekValue) object).canWriteStaticField(field, fromClass)) return null;
			return ((ClassLeekValue) object).getFieldL(field).shl_eq(value);
		}
		try {
			var f = getWriteableField(object, field, fromClass);
			if (f == null) return null;
			return setFieldConverted(object, f, shlAny(f.get(object), value));
		} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
			addSystemLog(AILog.ERROR, e);
		}
		addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new Object[] { object, field });
		return null;
	}

	public Object field_shr_eq(Object object, String field, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (object instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) object).field_shr_eq(field, value);
		}
		if (object instanceof ClassLeekValue) {
			if (!((ClassLeekValue) object).canWriteStaticField(field, fromClass)) return null;
			return ((ClassLeekValue) object).getFieldL(field).shr_eq(value);
		}
		if (object instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(object, field, fromClass);
			if (f == null) return null;
				return setFieldConverted(object, f, shrAny(f.get(object), value));
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				addSystemLog(AILog.ERROR, e);
			}
		}
		addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new Object[] { object, field });
		return null;
	}

	public Object field_ushr_eq(Object object, String field, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (object instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) object).field_ushr_eq(field, value);
		}
		if (object instanceof ClassLeekValue) {
			if (!((ClassLeekValue) object).canWriteStaticField(field, fromClass)) return null;
			return ((ClassLeekValue) object).getFieldL(field).ushr_eq(value);
		}
		if (object instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(object, field, fromClass);
				if (f == null) return null;
				return setFieldConverted(object, f, ushrAny(f.get(object), value));
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				addSystemLog(AILog.ERROR, e);
			}
		}
		addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new Object[] { object, field });
		return null;
	}
	/**
	 * v2-v4 : `t[i] = v` avec un indice entier Java (cf LeekArrayAccess.indexed) : écrit sans emballer l'indice ;
	 * le reste comme putv4(Object, Object, …). Un nom à part, comme putLong.
	 */
	public Object putv4Long(Object array, long key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof ArrayLeekValue a) return a.putv4At(key, value);
		if (array instanceof LegacyArrayLeekValue a) return a.putLong(key, value);
		return putv4(array, (Object) key, value, fromClass);
	}

	public Object putv4(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof ArrayLeekValue a) return a.putv4(key, value);
		if (array instanceof LegacyArrayLeekValue a) return a.put(key, value);
		return putv4Slow(array, key, value, fromClass);
	}

	private Object putv4Slow(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) array).put(key, value);
		}
		if (array instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) array).putv4(key, value);
		}
		if (array instanceof MapLeekValue) {
			return ((MapLeekValue) array).set(key, value);
		}
		if (array instanceof ObjectLeekValue) {
			var field = string(key);
			return ((ObjectLeekValue) array).setField(field, value);
		}
		if (array instanceof ClassLeekValue) {
			var field = string(key);
			return setField(array, field, value, fromClass);
		}
		if (array instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(array, string(key), fromClass);
				if (f == null) return null;
				f.set(array, value);
				return value;
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				addSystemLog(AILog.ERROR, e);
			}
		}
		addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { array });
		return null;
	}

	/**
	 * v1 : `t[i] = v` avec `i` une variable entière sans Box (cf LeekArrayAccess.indexed) : un tableau v1-v3
	 * l'écrit sans emballer l'indice ; le reste comme put(Object, Object, …). Un nom à part : une surcharge de put
	 * rendrait ambigus pour javac les appels où l'indice et la valeur demandent chacun une conversion.
	 */
	public Object putLong(Object array, long key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof LegacyArrayLeekValue a) return a.putLong(key, value);
		return put(array, (Object) key, value, fromClass);
	}

	public Object put(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof ArrayLeekValue a) return a.put(key, value);
		if (array instanceof LegacyArrayLeekValue a) return a.put(key, value);
		return putSlow(array, key, value, fromClass);
	}

	private Object putSlow(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) array).put(key, value);
		}
		if (array instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) array).put(key, value);
		}
		if (array instanceof MapLeekValue) {
			return ((MapLeekValue) array).set(key, value);
		}
		if (array instanceof ObjectLeekValue) {
			var field = string(key);
			return ((ObjectLeekValue) array).setField(field, value);
		}
		if (array instanceof ClassLeekValue) {
			var field = string(key);
			return setField(array, field, value, fromClass);
		}
		if (array instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(array, string(key), fromClass);
				if (f == null) return null;
				f.set(array, value);
				return value;
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				addSystemLog(AILog.ERROR, e);
			}
		}
		addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { array });
		return null;
	}

	public Object put_inc(Object array, Object key, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof ArrayLeekValue a) return a.put_inc(this, key);
		if (array instanceof LegacyArrayLeekValue a) return a.put_inc(this, key);
		return put_incSlow(array, key, fromClass);
	}

	private Object put_incSlow(Object array, Object key, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) array).put_inc(this, key);
		}
		if (array instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) array).put_inc(this, key);
		}
		if (array instanceof MapLeekValue) {
			return ((MapLeekValue) array).put_inc(this, key);
		}
		if (array instanceof ObjectLeekValue) {
			var field = string(key);
			return ((ObjectLeekValue) array).field_inc(field);
		}
		if (array instanceof ClassLeekValue) {
			var field = string(key);
			return field_inc(array, field, fromClass);
		}
		if (array instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(array, string(key), fromClass);
				if (f == null) return null;
				var v = f.get(array);
				f.set(array, add(v, 1l));
				return v;
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				addSystemLog(AILog.ERROR, e);
			}
		}
		if (version >= 3)
			addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { array });
		return null;
	}

	public Object put_pre_inc(Object array, Object key, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof ArrayLeekValue a) return a.put_pre_inc(this, key);
		if (array instanceof LegacyArrayLeekValue a) return a.put_pre_inc(this, key);
		return put_pre_incSlow(array, key, fromClass);
	}

	private Object put_pre_incSlow(Object array, Object key, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) array).put_pre_inc(this, key);
		}
		if (array instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) array).put_pre_inc(this, key);
		}
		if (array instanceof MapLeekValue) {
			return ((MapLeekValue) array).put_pre_inc(this, key);
		}
		if (array instanceof ObjectLeekValue) {
			var field = string(key);
			return ((ObjectLeekValue) array).field_pre_inc(field);
		}
		if (array instanceof ClassLeekValue) {
			var field = string(key);
			return field_pre_inc(array, field, fromClass);
		}
		if (array instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(array, string(key), fromClass);
				if (f == null) return null;
				var v = add(f.get(array), 1l);
				f.set(array, v);
				return v;
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				addSystemLog(AILog.ERROR, e);
			}
		}
		if (version >= 3)
			addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { array });
		return null;
	}

	public Object put_dec(Object array, Object key, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof ArrayLeekValue a) return a.put_dec(this, key);
		if (array instanceof LegacyArrayLeekValue a) return a.put_dec(this, key);
		return put_decSlow(array, key, fromClass);
	}

	private Object put_decSlow(Object array, Object key, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) array).put_dec(this, key);
		}
		if (array instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) array).put_dec(this, key);
		}
		if (array instanceof MapLeekValue) {
			return ((MapLeekValue) array).put_dec(this, key);
		}
		if (array instanceof ObjectLeekValue) {
			var field = string(key);
			return ((ObjectLeekValue) array).field_dec(field);
		}
		if (array instanceof ClassLeekValue) {
			var field = string(key);
			return field_dec(array, field, fromClass);
		}
		if (array instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(array, string(key), fromClass);
				if (f == null) return null;
				var v = f.get(array);
				f.set(array, sub(v, 1l));
				return v;
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				addSystemLog(AILog.ERROR, e);
			}
		}
		if (version >= 3)
			addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { array });
		return null;
	}

	public Object put_pre_dec(Object array, Object key, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof ArrayLeekValue a) return a.put_pre_dec(this, key);
		if (array instanceof LegacyArrayLeekValue a) return a.put_pre_dec(this, key);
		return put_pre_decSlow(array, key, fromClass);
	}

	private Object put_pre_decSlow(Object array, Object key, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) array).put_pre_dec(this, key);
		}
		if (array instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) array).put_pre_dec(this, key);
		}
		if (array instanceof MapLeekValue) {
			return ((MapLeekValue) array).put_pre_dec(this, key);
		}
		if (array instanceof ObjectLeekValue) {
			var field = string(key);
			return ((ObjectLeekValue) array).field_pre_dec(field);
		}
		if (array instanceof ClassLeekValue) {
			var field = string(key);
			return field_pre_dec(array, field, fromClass);
		}
		if (array instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(array, string(key), fromClass);
				if (f == null) return null;
				var v = sub(f.get(array), 1l);
				f.set(array, v);
				return v;
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				addSystemLog(AILog.ERROR, e);
			}
		}
		if (version >= 3)
			addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { array });
		return null;
	}

	public Object put_add_eq(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof ArrayLeekValue a) return a.put_add_eq(this, key, value);
		if (array instanceof LegacyArrayLeekValue a) return a.put_add_eq(this, key, value);
		return put_add_eqSlow(array, key, value, fromClass);
	}

	private Object put_add_eqSlow(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) array).put_add_eq(this, key, value);
		}
		if (array instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) array).put_add_eq(this, key, value);
		}
		if (array instanceof MapLeekValue) {
			return ((MapLeekValue) array).put_add_eq(this, key, value);
		}
		if (array instanceof ObjectLeekValue) {
			var field = string(key);
			return ((ObjectLeekValue) array).field_add_eq(field, value);
		}
		if (array instanceof ClassLeekValue) {
			var field = string(key);
			return field_add_eq(array, field, value, fromClass);
		}
		if (array instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(array, string(key), fromClass);
				if (f == null) return null;
				var v = add(f.get(array), value);
				f.set(array, v);
				return v;
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				addSystemLog(AILog.ERROR, e);
			}
		}
		if (version >= 3)
			addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { array });
		return null;
	}

	public Object put_sub_eq(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof ArrayLeekValue a) return a.put_sub_eq(this, key, value);
		if (array instanceof LegacyArrayLeekValue a) return a.put_sub_eq(this, key, value);
		return put_sub_eqSlow(array, key, value, fromClass);
	}

	private Object put_sub_eqSlow(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) array).put_sub_eq(this, key, value);
		}
		if (array instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) array).put_sub_eq(this, key, value);
		}
		if (array instanceof MapLeekValue) {
			return ((MapLeekValue) array).put_sub_eq(this, key, value);
		}
		if (array instanceof ObjectLeekValue) {
			var field = string(key);
			return ((ObjectLeekValue) array).field_sub_eq(field, value);
		}
		if (array instanceof ClassLeekValue) {
			var field = string(key);
			return field_sub_eq(array, field, value, fromClass);
		}
		if (array instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(array, string(key), fromClass);
				if (f == null) return null;
				var v = sub(f.get(array), value);
				f.set(array, v);
				return v;
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				addSystemLog(AILog.ERROR, e);
			}
		}
		if (version >= 3)
			addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { array });
		return null;
	}

	public Object put_mul_eq(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof ArrayLeekValue a) return a.put_mul_eq(this, key, value);
		if (array instanceof LegacyArrayLeekValue a) return a.put_mul_eq(this, key, value);
		return put_mul_eqSlow(array, key, value, fromClass);
	}

	private Object put_mul_eqSlow(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) array).put_mul_eq(this, key, value);
		}
		if (array instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) array).put_mul_eq(this, key, value);
		}
		if (array instanceof MapLeekValue) {
			return ((MapLeekValue) array).put_mul_eq(this, key, value);
		}
		if (array instanceof ObjectLeekValue) {
			var field = string(key);
			return ((ObjectLeekValue) array).field_mul_eq(field, value);
		}
		if (array instanceof ClassLeekValue) {
			var field = string(key);
			return field_mul_eq(array, field, value, fromClass);
		}
		if (array instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(array, string(key), fromClass);
				if (f == null) return null;
				var v = mul(f.get(array), value);
				f.set(array, v);
				return v;
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				addSystemLog(AILog.ERROR, e);
			}
		}
		if (version >= 3)
			addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { array });
		return null;
	}

	public Object put_pow_eq(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) array).put_pow_eq(this, key, value);
		}
		if (array instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) array).put_pow_eq(this, key, value);
		}
		if (array instanceof MapLeekValue) {
			return ((MapLeekValue) array).put_pow_eq(this, key, value);
		}
		if (array instanceof ObjectLeekValue) {
			var field = string(key);
			return ((ObjectLeekValue) array).field_pow_eq(field, value);
		}
		if (array instanceof ClassLeekValue) {
			var field = string(key);
			return field_pow_eq(array, field, value, fromClass);
		}
		if (array instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(array, string(key), fromClass);
				if (f == null) return null;
				var v = pow(f.get(array), value);
				f.set(array, v);
				return v;
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				addSystemLog(AILog.ERROR, e);
			}
		}
		if (version >= 3)
			addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { array });
		return null;
	}

	public Object put_mod_eq(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof ArrayLeekValue a) return a.put_mod_eq(this, key, value);
		if (array instanceof LegacyArrayLeekValue a) return a.put_mod_eq(this, key, value);
		return put_mod_eqSlow(array, key, value, fromClass);
	}

	private Object put_mod_eqSlow(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) array).put_mod_eq(this, key, value);
		}
		if (array instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) array).put_mod_eq(this, key, value);
		}
		if (array instanceof MapLeekValue) {
			return ((MapLeekValue) array).put_mod_eq(this, key, value);
		}
		if (array instanceof ObjectLeekValue) {
			var field = string(key);
			return ((ObjectLeekValue) array).field_mod_eq(field, value);
		}
		if (array instanceof ClassLeekValue) {
			var field = string(key);
			return field_mod_eq(array, field, value, fromClass);
		}
		if (array instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(array, string(key), fromClass);
				if (f == null) return null;
				var v = mod(f.get(array), value);
				f.set(array, v);
				return v;
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				addSystemLog(AILog.ERROR, e);
			}
		}
		if (version >= 3)
			addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { array });
		return null;
	}

	public Object put_div_eq(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof ArrayLeekValue a) return a.put_div_eq(this, key, value);
		if (array instanceof LegacyArrayLeekValue a) return a.put_div_eq(this, key, value);
		return put_div_eqSlow(array, key, value, fromClass);
	}

	private Object put_div_eqSlow(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) array).put_div_eq(this, key, value);
		}
		if (array instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) array).put_div_eq(this, key, value);
		}
		if (array instanceof MapLeekValue) {
			return ((MapLeekValue) array).put_div_eq(this, key, value);
		}
		if (array instanceof ObjectLeekValue) {
			var field = string(key);
			return ((ObjectLeekValue) array).field_div_eq(field, value);
		}
		if (array instanceof ClassLeekValue) {
			var field = string(key);
			return field_div_eq(array, field, value, fromClass);
		}
		if (array instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(array, string(key), fromClass);
				if (f == null) return null;
				var v = div(f.get(array), value);
				f.set(array, v);
				return v;
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				addSystemLog(AILog.ERROR, e);
			}
		}
		if (version >= 3)
			addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { array });
		return null;
	}

	public Object put_intdiv_eq(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof ArrayLeekValue a) return a.put_intdiv_eq(this, key, value);
		if (array instanceof LegacyArrayLeekValue a) return a.put_intdiv_eq(this, key, value);
		return put_intdiv_eqSlow(array, key, value, fromClass);
	}

	private Object put_intdiv_eqSlow(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) array).put_intdiv_eq(this, key, value);
		}
		if (array instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) array).put_intdiv_eq(this, key, value);
		}
		if (array instanceof MapLeekValue) {
			return ((MapLeekValue) array).put_intdiv_eq(this, key, value);
		}
		if (array instanceof ObjectLeekValue) {
			var field = string(key);
			return ((ObjectLeekValue) array).field_intdiv_eq(field, value);
		}
		if (array instanceof ClassLeekValue) {
			var field = string(key);
			return field_intdiv_eq(array, field, value, fromClass);
		}
		if (array instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(array, string(key), fromClass);
				if (f == null) return 0l;
				var v = intdivAny(f.get(array), value);
				f.set(array, v);
				return v;
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				addSystemLog(AILog.ERROR, e);
			}
		}
		if (version >= 3)
			addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { array });
		return 0l;
	}

	/**
	 * Opération de bits d'une affectation composée sur un contenant qui ne connaît pas le type
	 * déclaré de sa valeur (cf JavaWriter.containerBitConversion) : les helpers *_bit_eq rangent
	 * et rendent le résultat converti (convertTo), comme `b |= v` sur une variable.
	 */
	public enum BitOperation { BOR, BAND, BXOR, SHL, SHR, USHR, INTDIV }

	/**
	 * Opération arithmétique, cf JavaWriter.arithmeticConversion. Les helpers *_arithmetic_eq
	 * rangent le résultat converti mais rendent le résultat brut : `x += 1.5` est typé real, et
	 * la valeur de l'expression doit le rester.
	 */
	public enum ArithmeticOperation { ADD, SUB, MUL, DIV, MOD, POW }

	/** `operation` dans sa variante any (borAny…). */
	public Object bitAny(BitOperation operation, Object x, Object y) throws LeekRunException {
		return switch (operation) {
			case BOR -> borAny(x, y);
			case BAND -> bandAny(x, y);
			case BXOR -> bxorAny(x, y);
			case SHL -> shlAny(x, y);
			case SHR -> shrAny(x, y);
			case USHR -> ushrAny(x, y);
			case INTDIV -> intdivAny(x, y);
		};
	}

	/** `operation` comme add() & co. */
	public Object arithmetic(ArithmeticOperation operation, Object x, Object y) throws LeekRunException {
		return switch (operation) {
			case ADD -> add(x, y);
			case SUB -> sub(x, y);
			case MUL -> mul(x, y);
			case DIV -> div(x, y);
			case MOD -> mod(x, y);
			case POW -> pow(x, y);
		};
	}

	/** Valeur rangée par les helpers *_bit_eq / *_arithmetic_eq : convertie vers `target`. */
	public Object convertTo(Object value, Type target) throws LeekRunException {
		if (target == Type.REAL) return value instanceof Double ? value : (Object) real(value);
		if (target == Type.INT) return value instanceof Long ? value : (Object) longint(value);
		if (target == Type.BOOL) return value instanceof Boolean ? value : (Object) bool(value);
		return BigIntegerValue.valueOf(this, value);
	}

	/** `a[k] <op>= v` converti vers `target` (cf BitOperation) : la clé n'est évaluée qu'une fois. */
	public Object put_bit_eq(Object array, Object key, Object value, BitOperation operation, Type target, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof ArrayLeekValue a) {
			return a.put_bit_eq(this, key, value, operation, target);
		}
		if (array instanceof MapLeekValue m) {
			return m.put_bit_eq(this, key, value, operation, target);
		}
		return put(array, key, convertTo(bitAny(operation, get(array, key, fromClass), value), target), fromClass);
	}

	public Object put_arithmetic_eq(Object array, Object key, Object value, ArithmeticOperation operation, Type target, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof ArrayLeekValue a) {
			return a.put_arithmetic_eq(this, key, value, operation, target);
		}
		if (array instanceof MapLeekValue m) {
			return m.put_arithmetic_eq(this, key, value, operation, target);
		}
		var result = arithmetic(operation, get(array, key, fromClass), value);
		put(array, key, convertTo(result, target), fromClass);
		return result;
	}

	/*
	 * Case d'un Array<integer>, Array<real> ou Array<boolean> (strict, cf LanguageFeature.PRIMITIVE_ARRAYS) d'index entier : lue et écrite
	 * sans emballage quand le tableau est primitif (cf PrimitiveArrayLeekValue). Sinon, et pour un tableau
	 * null, exactement le code générique : mêmes opérations, mêmes erreurs.
	 * Le cas courant (tableau primitif, index positif dans les bornes) est traité ici même, en un seul
	 * appel ; le reste (index négatif, hors bornes, repli) passe par getLong, setLong… des sous-classes.
	 */

	/** `(long) (Long) a.get(i)`. */
	public long array_int_get(ArrayLeekValue a, long i) throws LeekRunException {
		if (a instanceof LongArrayLeekValue l) {
			var data = l.data;
			if (data != null && i >= 0 && i < l.size) {
				mOperations++;
				return data[(int) i];
			}
			return l.getLong(this, i);
		}
		return (long) (Long) a.get(i);
	}

	/** `(double) realBox(a.get(i))`. */
	public double array_real_get(ArrayLeekValue a, long i) throws LeekRunException {
		if (a instanceof RealArrayLeekValue r) {
			var data = r.data;
			if (data != null && i >= 0 && i < r.size) {
				mOperations++;
				return data[(int) i];
			}
			return r.getDouble(this, i);
		}
		return (double) realBox(a.get(i));
	}

	/** `(boolean) (Boolean) a.get(i)`. */
	public boolean array_bool_get(ArrayLeekValue a, long i) throws LeekRunException {
		if (a instanceof BooleanArrayLeekValue b) {
			var data = b.data;
			if (data != null && i >= 0 && i < b.size) {
				mOperations++;
				return data[(int) i];
			}
			return b.getBoolean(this, i);
		}
		return (boolean) (Boolean) a.get(i);
	}

	/** `(long) (Long) a.put(i, x)`. */
	public long array_int_set(ArrayLeekValue a, long i, long x) throws LeekRunException {
		if (a instanceof LongArrayLeekValue l) {
			var data = l.data;
			int j = (int) i;
			if (data != null && j >= 0 && j < l.size) {
				mOperations += 2;
				data[j] = x;
				return x;
			}
			return l.setLong(this, i, x);
		}
		return (long) (Long) a.put(i, x);
	}

	/** `(double) (Double) a.put(i, x)`. */
	public double array_real_set(ArrayLeekValue a, long i, double x) throws LeekRunException {
		if (a instanceof RealArrayLeekValue r) {
			var data = r.data;
			int j = (int) i;
			if (data != null && j >= 0 && j < r.size) {
				mOperations += 2;
				data[j] = x;
				return x;
			}
			return r.setDouble(this, i, x);
		}
		return (double) (Double) a.put(i, x);
	}

	/** `(boolean) (Boolean) a.put(i, x)`. */
	public boolean array_bool_set(ArrayLeekValue a, long i, boolean x) throws LeekRunException {
		if (a instanceof BooleanArrayLeekValue b) {
			var data = b.data;
			int j = (int) i;
			if (data != null && j >= 0 && j < b.size) {
				mOperations += 2;
				data[j] = x;
				return x;
			}
			return b.setBoolean(this, i, x);
		}
		return (boolean) (Boolean) a.put(i, x);
	}

	/** `put_add_eq(a, i, x, null)` & co (x vaut 1 pour ++ et --). */
	public Object array_int_update(ArrayLeekValue a, long i, long x, PrimitiveArrayLeekValue.Update update) throws LeekRunException {
		if (a instanceof LongArrayLeekValue l) {
			var data = l.data;
			int j = (int) i;
			if (data != null && j >= 0 && j < l.size) {
				mOperations += 2;
				long previous = data[j];
				long result = data[j] = array_int_combine(update, previous, x);
				return update.returnsPrevious() ? previous : result;
			}
			return l.update(this, i, x, update);
		}
		return update.generic(this, a, i, x);
	}

	/** `put_add_eq(a, i, x, null)` & co (x vaut 1 pour ++ et --). */
	public Object array_real_update(ArrayLeekValue a, long i, double x, PrimitiveArrayLeekValue.Update update) throws LeekRunException {
		if (a instanceof RealArrayLeekValue r) {
			var data = r.data;
			int j = (int) i;
			if (data != null && j >= 0 && j < r.size) {
				mOperations += 2;
				double previous = data[j];
				double result = data[j] = array_real_combine(update, previous, x);
				return update.returnsPrevious() ? previous : result;
			}
			return r.update(this, i, x, update);
		}
		return update.generic(this, a, i, x);
	}

	/** `array_int_update` dont la valeur est jetée : rien d'emballé, 0 rendu par la forme générique. */
	public long array_int_apply(ArrayLeekValue a, long i, long x, PrimitiveArrayLeekValue.Update update) throws LeekRunException {
		if (a instanceof LongArrayLeekValue l) {
			var data = l.data;
			int j = (int) i;
			if (data != null && j >= 0 && j < l.size) {
				mOperations += 2;
				return data[j] = array_int_combine(update, data[j], x);
			}
			return l.apply(this, i, x, update);
		}
		update.generic(this, a, i, x);
		return 0;
	}

	/** `array_real_update` dont la valeur est jetée : rien d'emballé, 0 rendu par la forme générique. */
	public double array_real_apply(ArrayLeekValue a, long i, double x, PrimitiveArrayLeekValue.Update update) throws LeekRunException {
		if (a instanceof RealArrayLeekValue r) {
			var data = r.data;
			int j = (int) i;
			if (data != null && j >= 0 && j < r.size) {
				mOperations += 2;
				return data[j] = array_real_combine(update, data[j], x);
			}
			return r.apply(this, i, x, update);
		}
		update.generic(this, a, i, x);
		return 0;
	}

	/*
	 * Non strict (cf LanguageFeature.PRIMITIVE_ARRAYS) : la case d'un Array<integer>, Array<real> ou Array<boolean> y est `T | null` (lue
	 * hors bornes, elle vaut null après un log) et une écriture hors bornes est ignorée (putv4). Le même
	 * chemin rapide qu'en strict ; ailleurs, exactement le code générique non strict, conversion comprise.
	 * Les variantes (Object, long, ClassLeekValue) servent une case d'un tableau qui peut être null
	 * (`m[i][j]`), lue et écrite par les helpers statiques get / putv4.
	 */

	/** `longintNotNull((Long) a.get(i))` : la case vers integer. */
	public long array_int_getv4(ArrayLeekValue a, long i) throws LeekRunException {
		if (a instanceof LongArrayLeekValue l) {
			var data = l.data;
			if (data != null && i >= 0 && i < l.size) {
				mOperations++;
				return data[(int) i];
			}
		}
		return longintNotNull((Long) a.get(i));
	}

	/** `longintNotNull((Long) get(a, i, c))`. */
	public long array_int_getv4(Object a, long i, ClassLeekValue c) throws LeekRunException {
		if (a instanceof LongArrayLeekValue l) {
			var data = l.data;
			if (data != null && i >= 0 && i < l.size) {
				mOperations++;
				return data[(int) i];
			}
		}
		return longintNotNull((Long) get(a, i, c));
	}

	/** `longint((Long) a.get(i))` : la case opérande d'un calcul, où null vaut 0. */
	public long array_int_get0(ArrayLeekValue a, long i) throws LeekRunException {
		if (a instanceof LongArrayLeekValue l) {
			var data = l.data;
			if (data != null && i >= 0 && i < l.size) {
				mOperations++;
				return data[(int) i];
			}
		}
		return longint((Long) a.get(i));
	}

	/** `longint((Long) get(a, i, c))`. */
	public long array_int_get0(Object a, long i, ClassLeekValue c) throws LeekRunException {
		if (a instanceof LongArrayLeekValue l) {
			var data = l.data;
			if (data != null && i >= 0 && i < l.size) {
				mOperations++;
				return data[(int) i];
			}
		}
		return longint((Long) get(a, i, c));
	}

	/** `realNotNull(realBox(a.get(i)))` : la case vers real. */
	public double array_real_getv4(ArrayLeekValue a, long i) throws LeekRunException {
		if (a instanceof RealArrayLeekValue r) {
			var data = r.data;
			if (data != null && i >= 0 && i < r.size) {
				mOperations++;
				return data[(int) i];
			}
		}
		return realNotNull(realBox(a.get(i)));
	}

	/** `realNotNull((Double) get(a, i, c))`. */
	public double array_real_getv4(Object a, long i, ClassLeekValue c) throws LeekRunException {
		if (a instanceof RealArrayLeekValue r) {
			var data = r.data;
			if (data != null && i >= 0 && i < r.size) {
				mOperations++;
				return data[(int) i];
			}
		}
		return realNotNull((Double) get(a, i, c));
	}

	/** `real(realBox(a.get(i)))` : la case opérande d'un calcul, où null vaut 0. */
	public double array_real_get0(ArrayLeekValue a, long i) throws LeekRunException {
		if (a instanceof RealArrayLeekValue r) {
			var data = r.data;
			if (data != null && i >= 0 && i < r.size) {
				mOperations++;
				return data[(int) i];
			}
		}
		return real(realBox(a.get(i)));
	}

	/** `real((Double) get(a, i, c))`. */
	public double array_real_get0(Object a, long i, ClassLeekValue c) throws LeekRunException {
		if (a instanceof RealArrayLeekValue r) {
			var data = r.data;
			if (data != null && i >= 0 && i < r.size) {
				mOperations++;
				return data[(int) i];
			}
		}
		return real((Double) get(a, i, c));
	}

	/** `bool((Boolean) a.get(i))` : la case en condition. */
	public boolean array_bool_getv4(ArrayLeekValue a, long i) throws LeekRunException {
		if (a instanceof BooleanArrayLeekValue b) {
			var data = b.data;
			if (data != null && i >= 0 && i < b.size) {
				mOperations++;
				return data[(int) i];
			}
		}
		return bool((Boolean) a.get(i));
	}

	/** `bool((Boolean) get(a, i, c))`. */
	public boolean array_bool_getv4(Object a, long i, ClassLeekValue c) throws LeekRunException {
		if (a instanceof BooleanArrayLeekValue b) {
			var data = b.data;
			if (data != null && i >= 0 && i < b.size) {
				mOperations++;
				return data[(int) i];
			}
		}
		return bool((Boolean) get(a, i, c));
	}

	/** `equals_equals((Long) a.get(i), y)`. */
	public boolean array_int_equals(ArrayLeekValue a, long i, long y) throws LeekRunException {
		if (a instanceof LongArrayLeekValue l) {
			var data = l.data;
			if (data != null && i >= 0 && i < l.size) {
				mOperations++;
				return data[(int) i] == y;
			}
		}
		return equals_equals((Long) a.get(i), y);
	}

	/** `equals_equals((Long) get(a, i, c), y)`. */
	public boolean array_int_equals(Object a, long i, long y, ClassLeekValue c) throws LeekRunException {
		if (a instanceof LongArrayLeekValue l) {
			var data = l.data;
			if (data != null && i >= 0 && i < l.size) {
				mOperations++;
				return data[(int) i] == y;
			}
		}
		return equals_equals((Long) get(a, i, c), y);
	}

	/** `equals_equals(realBox(a.get(i)), y)`. */
	public boolean array_real_equals(ArrayLeekValue a, long i, double y) throws LeekRunException {
		if (a instanceof RealArrayLeekValue r) {
			var data = r.data;
			if (data != null && i >= 0 && i < r.size) {
				mOperations++;
				return data[(int) i] == y;
			}
		}
		return equals_equals(realBox(a.get(i)), y);
	}

	/** `equals_equals((Double) get(a, i, c), y)`. */
	public boolean array_real_equals(Object a, long i, double y, ClassLeekValue c) throws LeekRunException {
		if (a instanceof RealArrayLeekValue r) {
			var data = r.data;
			if (data != null && i >= 0 && i < r.size) {
				mOperations++;
				return data[(int) i] == y;
			}
		}
		return equals_equals((Double) get(a, i, c), y);
	}

	/** `a.putv4(i, x)` dont la valeur est jetée. */
	public long array_int_putv4(ArrayLeekValue a, long i, long x) throws LeekRunException {
		if (a instanceof LongArrayLeekValue l) {
			var data = l.data;
			int j = (int) i;
			if (data != null && j >= 0 && j < l.size) {
				mOperations += 2;
				data[j] = x;
				return x;
			}
		}
		a.putv4(i, x);
		return x;
	}

	/** `putv4(a, i, x, c)` dont la valeur est jetée. */
	public long array_int_putv4(Object a, long i, long x, ClassLeekValue c) throws LeekRunException {
		if (a instanceof LongArrayLeekValue l) {
			var data = l.data;
			int j = (int) i;
			if (data != null && j >= 0 && j < l.size) {
				mOperations += 2;
				data[j] = x;
				return x;
			}
		}
		putv4(a, i, x, c);
		return x;
	}

	/** `a.putv4(i, x)` dont la valeur est jetée. */
	public double array_real_putv4(ArrayLeekValue a, long i, double x) throws LeekRunException {
		if (a instanceof RealArrayLeekValue r) {
			var data = r.data;
			int j = (int) i;
			if (data != null && j >= 0 && j < r.size) {
				mOperations += 2;
				data[j] = x;
				return x;
			}
		}
		a.putv4(i, x);
		return x;
	}

	/** `putv4(a, i, x, c)` dont la valeur est jetée. */
	public double array_real_putv4(Object a, long i, double x, ClassLeekValue c) throws LeekRunException {
		if (a instanceof RealArrayLeekValue r) {
			var data = r.data;
			int j = (int) i;
			if (data != null && j >= 0 && j < r.size) {
				mOperations += 2;
				data[j] = x;
				return x;
			}
		}
		putv4(a, i, x, c);
		return x;
	}

	/** `a.putv4(i, x)` dont la valeur est jetée. */
	public boolean array_bool_putv4(ArrayLeekValue a, long i, boolean x) throws LeekRunException {
		if (a instanceof BooleanArrayLeekValue b) {
			var data = b.data;
			int j = (int) i;
			if (data != null && j >= 0 && j < b.size) {
				mOperations += 2;
				data[j] = x;
				return x;
			}
		}
		a.putv4(i, x);
		return x;
	}

	/** `putv4(a, i, x, c)` dont la valeur est jetée. */
	public boolean array_bool_putv4(Object a, long i, boolean x, ClassLeekValue c) throws LeekRunException {
		if (a instanceof BooleanArrayLeekValue b) {
			var data = b.data;
			int j = (int) i;
			if (data != null && j >= 0 && j < b.size) {
				mOperations += 2;
				data[j] = x;
				return x;
			}
		}
		putv4(a, i, x, c);
		return x;
	}

	/**
	 * La case mise à jour par `update` (x vaut 1 pour ++ et --). L'opération est comparée par référence et
	 * non par un switch : inliné avec une constante, C2 replie ces tests (pas le switch d'une enum, dont
	 * l'ordinal n'est pas une constante pour lui) et ne garde que l'opération du site d'appel.
	 */
	public static long array_int_combine(Update update, long previous, long x) {
		// Division entière : jamais émise (cf LeekArrayAccess.primitiveUpdate)
		if (update == Update.DIV) throw new IllegalArgumentException();
		return update == Update.SUB || update == Update.DEC || update == Update.PRE_DEC ? previous - x
			: update == Update.MUL ? previous * x : previous + x;
	}

	/** array_int_combine des réels. */
	public static double array_real_combine(Update update, double previous, double x) {
		return update == Update.SUB || update == Update.DEC || update == Update.PRE_DEC ? previous - x
			: update == Update.MUL ? previous * x : update == Update.DIV ? previous / x : previous + x;
	}

	public Object put_bor_eq(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) array).put_bor_eq(this, key, value);
		}
		if (array instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) array).put_bor_eq(this, key, value);
		}
		if (array instanceof MapLeekValue) {
			return ((MapLeekValue) array).put_bor_eq(this, key, value);
		}
		if (array instanceof ObjectLeekValue) {
			var field = string(key);
			return ((ObjectLeekValue) array).field_bor_eq(field, value);
		}
		if (array instanceof ClassLeekValue) {
			var field = string(key);
			return field_bor_eq(array, field, value, fromClass);
		}
		if (array instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(array, string(key), fromClass);
				if (f == null) return null;
				var v = borAny(f.get(array), value);
				f.set(array, v);
				return v;
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				addSystemLog(AILog.ERROR, e);
			}
		}
		if (version >= 3)
			addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { array });
		return null;
	}

	public Object put_band_eq(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) array).put_band_eq(this, key, value);
		}
		if (array instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) array).put_band_eq(this, key, value);
		}
		if (array instanceof MapLeekValue) {
			return ((MapLeekValue) array).put_band_eq(this, key, value);
		}
		if (array instanceof ObjectLeekValue) {
			var field = string(key);
			return ((ObjectLeekValue) array).field_band_eq(field, value);
		}
		if (array instanceof ClassLeekValue) {
			var field = string(key);
			return field_band_eq(array, field, value, fromClass);
		}
		if (array instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(array, string(key), fromClass);
				if (f == null) return null;
				var v = bandAny(f.get(array), value);
				f.set(array, v);
				return v;
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				addSystemLog(AILog.ERROR, e);
			}
		}
		if (version >= 3)
			addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { array });
		return null;
	}

	public Object put_shl_eq(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) array).put_shl_eq(this, key, value);
		}
		if (array instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) array).put_shl_eq(this, key, value);
		}
		if (array instanceof MapLeekValue) {
			return ((MapLeekValue) array).put_shl_eq(this, key, value);
		}
		if (array instanceof ObjectLeekValue) {
			var field = string(key);
			return ((ObjectLeekValue) array).field_shl_eq(field, value);
		}
		if (array instanceof ClassLeekValue) {
			var field = string(key);
			return field_shl_eq(array, field, value, fromClass);
		}
		if (array instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(array, string(key), fromClass);
				if (f == null) return null;
				var v = shlAny(f.get(array), value);
				f.set(array, v);
				return v;
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				addSystemLog(AILog.ERROR, e);
			}
		}
		if (version >= 3)
			addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { array });
		return null;
	}

	public Object put_shr_eq(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) array).put_shr_eq(this, key, value);
		}
		if (array instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) array).put_shr_eq(this, key, value);
		}
		if (array instanceof MapLeekValue) {
			return ((MapLeekValue) array).put_shr_eq(this, key, value);
		}
		if (array instanceof ObjectLeekValue) {
			var field = string(key);
			return ((ObjectLeekValue) array).field_shr_eq(field, value);
		}
		if (array instanceof ClassLeekValue) {
			var field = string(key);
			return field_shr_eq(array, field, value, fromClass);
		}
		if (array instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(array, string(key), fromClass);
				if (f == null) return null;
				var v = shrAny(f.get(array), value);
				f.set(array, v);
				return v;
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				addSystemLog(AILog.ERROR, e);
			}
		}
		if (version >= 3)
			addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { array });
		return null;
	}

	public Object put_ushr_eq(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) array).put_ushr_eq(this, key, value);
		}
		if (array instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) array).put_ushr_eq(this, key, value);
		}
		if (array instanceof MapLeekValue) {
			return ((MapLeekValue) array).put_ushr_eq(this, key, value);
		}
		if (array instanceof ObjectLeekValue) {
			var field = string(key);
			return ((ObjectLeekValue) array).field_ushr_eq(field, value);
		}
		if (array instanceof ClassLeekValue) {
			var field = string(key);
			return field_ushr_eq(array, field, value, fromClass);
		}
		if (array instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(array, string(key), fromClass);
				if (f == null) return null;
				var v = ushrAny(f.get(array), value);
				f.set(array, v);
				return v;
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				addSystemLog(AILog.ERROR, e);
			}
		}
		if (version >= 3)
			addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { array });
		return null;
	}

	public Object put_bxor_eq(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) array).put_bxor_eq(this, key, value);
		}
		if (array instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) array).put_bxor_eq(this, key, value);
		}
		if (array instanceof MapLeekValue) {
			return ((MapLeekValue) array).put_bxor_eq(this, key, value);
		}
		if (array instanceof ObjectLeekValue) {
			var field = string(key);
			return ((ObjectLeekValue) array).field_bxor_eq(field, value);
		}
		if (array instanceof ClassLeekValue) {
			var field = string(key);
			return field_bxor_eq(array, field, value, fromClass);
		}
		if (array instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(array, string(key), fromClass);
				if (f == null) return null;
				var v = bxorAny(f.get(array), value);
				f.set(array, v);
				return v;
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				addSystemLog(AILog.ERROR, e);
			}
		}
		if (version >= 3)
			addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { array });
		return null;
	}

	public Object put_coalesce_eq(Object array, Object key, Object value, ClassLeekValue fromClass) throws LeekRunException {
		if (array instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) array).put_coalesce_eq(this, key, value);
		}
		if (array instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) array).put_coalesce_eq(this, key, value);
		}
		if (array instanceof MapLeekValue) {
			return ((MapLeekValue) array).put_coalesce_eq(this, key, value);
		}
		if (array instanceof ObjectLeekValue) {
			var field = string(key);
			return ((ObjectLeekValue) array).field_coalesce_eq(field, value);
		}
		if (array instanceof ClassLeekValue) {
			var field = string(key);
			return field_coalesce_eq(array, field, value, fromClass);
		}
		if (array instanceof NativeObjectLeekValue) {
			try {
				var f = getWriteableField(array, string(key), fromClass);
				if (f == null) return null;
				var current = f.get(array);
				var v = current != null ? current : value;
				f.set(array, v);
				return v;
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				addSystemLog(AILog.ERROR, e);
			}
		}
		if (version >= 3)
			addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { array });
		return null;
	}

	/**
	 * `t[k] ??= v` : faux si l'élément que put_coalesce_eq va lire est déjà non null.
	 * `v` n'est alors pas évaluée, le Java passe null à sa place. Vrai dans le doute. Ni coût
	 * ni erreur : put_coalesce_eq, appelé dans tous les cas, garde les siens.
	 */
	public boolean put_coalesce_needed(Object array, Object key) throws LeekRunException {
		if (array instanceof LegacyArrayLeekValue legacy) {
			return !(key instanceof Long || key instanceof String) || legacy.getWithoutOperations(key) == null;
		}
		if (array instanceof ArrayLeekValue list) {
			return !(key instanceof Long index) || list.arrayGet(this, index) == null;
		}
		if (array instanceof MapLeekValue map) {
			return map.getOrDefault(key, null) == null;
		}
		return !(key instanceof String field) || field_coalesce_needed(array, field);
	}

	/** `o.f ??= v` : idem pour field_coalesce_eq. */
	public boolean field_coalesce_needed(Object object, String field) {
		if (object instanceof ObjectLeekValue o) {
			var box = o.fields.get(field);
			return box == null || box.get() == null;
		}
		if (object instanceof ClassLeekValue clazz) {
			for (var c = clazz; c != null; c = c.parent) {
				var box = c.staticFields.get(field);
				if (box != null) return box.get() == null;
			}
			return true;
		}
		if (object instanceof NativeObjectLeekValue) {
			try {
				return getFieldCached(object.getClass(), field).get(object) == null;
			} catch (NoSuchFieldException | IllegalAccessException e) {
				return true;
			}
		}
		return true;
	}

	public Object set(Object variable, Object value) throws LeekRunException {
		if (variable instanceof Box) {
			return ((Box) variable).set(value);
		}
		return null;
	}

	/**
	 * `t[i]` avec un indice entier Java (cf LeekArrayAccess.indexed) : un tableau le cherche sans l'emballer ; le
	 * reste comme get(Object, Object, …). Un nom à part, comme putLong.
	 */
	public Object getLong(Object value, long index, ClassLeekValue fromClass) throws LeekRunException {
		if (value instanceof ArrayLeekValue array) return array.getAt(this, index);
		if (value instanceof LegacyArrayLeekValue array) return array.getLong(index);
		return get(value, (Object) index, fromClass);
	}

	public Object get(Object value, Object index, ClassLeekValue fromClass) throws LeekRunException {
		// Tableaux d'abord : classes disjointes des autres cas, l'ordre n'y change rien
		if (value instanceof ArrayLeekValue array) return array.get(this, index);
		if (value instanceof LegacyArrayLeekValue array) return array.get(index);
		return getSlow(value, index, fromClass);
	}

	private Object getSlow(Object value, Object index, ClassLeekValue fromClass) throws LeekRunException {
		if (value instanceof String) {
			return getString((String) value, index);
		}
		if (value instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) value).get(index);
		}
		if (value instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) value).get(this, index);
		}
		if (value instanceof MapLeekValue) {
			return ((MapLeekValue) value).get(index);
		}
		if (value instanceof ObjectLeekValue) {
			ops(1);
			return ((ObjectLeekValue) value).getField(string(index), fromClass);
		}
		if (value instanceof ClassLeekValue) {
			ops(1);
			// v5 : droits de l'appelant, `A['s']` comme `A.s`. Jusqu'à la v4 les crochets passent (des IA en dépendent)
			return ((ClassLeekValue) value).getField(string(index), version >= 5 ? fromClass : (ClassLeekValue) value);
		}
		if (value instanceof NativeObjectLeekValue) {
			ops(1);
			var fieldName = string(index);
			Class<?> valueClass = value.getClass();
			try {
				var cached = accessibleField(valueClass, fieldName, fromClass);
				if (cached == null) return null;
				var f = cached.field();
				return f.get(value);
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				// Method ?
				try {
					var clazz = userClass(valueClass);
					// Méthode utilisée comme valeur (`obj["m"]`) : liée à son receveur
					var method = clazz.readMethod(value, fieldName, fromClass);
					if (method == ClassLeekValue.ACCESS_DENIED) return null;
					if (method == null) method = clazz.genericMethods.get(fieldName);
					if (method != null) return method;
				} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e1) {
					addSystemLog(AILog.ERROR, e1);
				}
			}
		}
		if (version >= 3)
			addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { value });
		return null;
	}

	public Box getBox(Object value, Object index) throws LeekRunException {
		if (value instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) value).getBox(this, index);
		}
		if (version >= 3)
			addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { value });
		return null;
	}

	public ArrayLeekValue range(Object value, Object startIndex, Object endIndex) throws LeekRunException {
		return range(value, startIndex, endIndex, 1l);
	}

	public ArrayLeekValue range(Object value, Object start, Object end, Object strideObject) throws LeekRunException {
		if (value instanceof ArrayLeekValue) {
			var stride = longint(strideObject);
			return ((ArrayLeekValue) value).arraySlice(this, start, end, stride);
		}
		if (value instanceof IntervalLeekValue interval) {
			return interval.range(this, start, end, strideObject);
		}
		addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { value });
		return null;
	}

	public ArrayLeekValue range_start(Object value, Object endIndex) throws LeekRunException {
		return range_start(value, endIndex, 1l);
	}

	public ArrayLeekValue range_start(Object value, Object start, Object strideObject) throws LeekRunException {
		if (value instanceof ArrayLeekValue) {
			var array = (ArrayLeekValue) value;
			var stride = longint(strideObject);
			return array.arraySlice(this, start, null, stride);
		}
		if (value instanceof IntervalLeekValue interval) {
			return interval.range(this, start, null, strideObject);
		}
		addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { value });
		return null;
	}

	public ArrayLeekValue range_end(Object value, Object endIndex) throws LeekRunException {
		return range_end(value, endIndex, 1l);
	}

	public ArrayLeekValue range_end(Object value, Object end, Object strideObject) throws LeekRunException {
		if (value instanceof ArrayLeekValue) {
			var array = (ArrayLeekValue) value;
			var stride = longint(strideObject);
			return array.arraySlice(this, null, end, stride);
		}
		if (value instanceof IntervalLeekValue interval) {
			return interval.range(this, null, end, real(strideObject));
		}
		addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { value });
		return null;
	}

	public ArrayLeekValue range_all(Object value) throws LeekRunException {
		return range_all(value, 1l);
	}

	public ArrayLeekValue range_all(Object value, Object strideObject) throws LeekRunException {
		if (value instanceof ArrayLeekValue) {
			var stride = longint(strideObject);
			return ((ArrayLeekValue) value).arraySlice(this, null, null, stride);
		}
		if (value instanceof IntervalLeekValue interval) {
			return interval.range(this, null, null, real(strideObject));
		}
		addSystemLog(AILog.ERROR, Error.VALUE_IS_NOT_AN_ARRAY, new Object[] { value });
		return null;
	}

	/**
	 * Accès indexé sur une chaîne : retourne le caractère à l'index donné sous
	 * forme de chaîne. Les index négatifs comptent depuis la fin (comme les
	 * listes), un index hors-bornes retourne null.
	 */
	public String getString(String string, Object index) throws LeekRunException {
		ops(1);
		long i = longint(index);
		if (i < 0) i += string.length();
		if (i < 0 || i >= string.length()) return null;
		return StringClass.charString(string.charAt((int) i));
	}

	public String stringSlice(String string, Object startValue, Object endValue, long stride) throws LeekRunException {
		int length = string.length();
		stride = ArrayLeekValue.sliceStride(this, stride, length);
		int start, end;
		if (startValue == null) {
			start = stride > 0 ? 0 : length - 1;
		} else {
			start = integer(startValue);
			if (start < 0) start += length;
			if (stride > 0) {
				start = Math.max(0, start);
			} else {
				start = Math.min(length - 1, start);
			}
		}
		if (endValue == null) {
			end = stride > 0 ? length : -1;
		} else {
			end = integer(endValue);
			if (end < 0) end += length;
			if (stride > 0) {
				end = Math.min(length, end);
			} else {
				end = Math.max(-1, end);
			}
		}
		int step = (int) Math.abs(stride);
		int size = Math.max(0, stride > 0 ? (end - start + step - 1) / step : (start - end + step - 1) / step);
		ops(1 + size);
		var result = new StringBuilder(size);
		if (stride > 0) {
			for (int i = start; i < end; i += stride) {
				result.append(string.charAt(i));
			}
		} else {
			for (int i = start; i > end; i += stride) {
				result.append(string.charAt(i));
			}
		}
		return result.toString();
	}

	/**
	 * Dispatch dynamique pour les slices sur une valeur de type ANY : retourne une
	 * sous-chaîne si la valeur est une chaîne, sinon délègue à {@link #range} (tableaux,
	 * intervalles).
	 */
	public Object rangeDynamic(Object value, Object start, Object end) throws LeekRunException {
		if (value instanceof String s) return stringSlice(s, start, end, 1l);
		return range(value, start, end);
	}

	public Object rangeDynamic(Object value, Object start, Object end, Object strideObject) throws LeekRunException {
		if (value instanceof String s) return stringSlice(s, start, end, longint(strideObject));
		return range(value, start, end, strideObject);
	}

	public Object rangeDynamic_start(Object value, Object start) throws LeekRunException {
		if (value instanceof String s) return stringSlice(s, start, null, 1l);
		return range_start(value, start);
	}

	public Object rangeDynamic_start(Object value, Object start, Object strideObject) throws LeekRunException {
		if (value instanceof String s) return stringSlice(s, start, null, longint(strideObject));
		return range_start(value, start, strideObject);
	}

	public Object rangeDynamic_end(Object value, Object end) throws LeekRunException {
		if (value instanceof String s) return stringSlice(s, null, end, 1l);
		return range_end(value, end);
	}

	public Object rangeDynamic_end(Object value, Object end, Object strideObject) throws LeekRunException {
		if (value instanceof String s) return stringSlice(s, null, end, longint(strideObject));
		return range_end(value, end, strideObject);
	}

	public Object rangeDynamic_all(Object value) throws LeekRunException {
		if (value instanceof String s) return stringSlice(s, null, null, 1l);
		return range_all(value);
	}

	public Object rangeDynamic_all(Object value, Object strideObject) throws LeekRunException {
		if (value instanceof String s) return stringSlice(s, null, null, longint(strideObject));
		return range_all(value, strideObject);
	}

	/**
	 * Ajoute une valeur simple à un littéral set en construction et retourne le set
	 * (pour permettre le chaînage). Voir {@link #setLiteralRange}.
	 */
	public SetLeekValue setLiteralAdd(SetLeekValue set, Object value) throws LeekRunException {
		set.setPut(this, value);
		return set;
	}

	/**
	 * Ajoute l'intervalle d'entiers `start..end` (inclus, dans les deux sens) à un
	 * littéral set en construction et retourne le set.
	 */
	public SetLeekValue setLiteralRange(SetLeekValue set, Object startObject, Object endObject) throws LeekRunException {
		long start = longint(startObject);
		long end = longint(endObject);
		// ops par élément : borne l'exécution par le budget d'opérations et évite
		// l'overflow d'un `end - start` sur des bornes extrêmes (ex: <MIN..MAX>).
		ops(1);
		if (start <= end) {
			for (long i = start; i <= end; i++) { ops(1); set.setPut(this, i); }
		} else {
			for (long i = start; i >= end; i--) { ops(1); set.setPut(this, i); }
		}
		return set;
	}

	public String rangeString(String string, Object start, Object end) throws LeekRunException {
		return stringSlice(string, start, end, 1l);
	}

	public String rangeString(String string, Object start, Object end, Object strideObject) throws LeekRunException {
		return stringSlice(string, start, end, longint(strideObject));
	}

	public String rangeString_start(String string, Object start) throws LeekRunException {
		return stringSlice(string, start, null, 1l);
	}

	public String rangeString_start(String string, Object start, Object strideObject) throws LeekRunException {
		return stringSlice(string, start, null, longint(strideObject));
	}

	public String rangeString_end(String string, Object end) throws LeekRunException {
		return stringSlice(string, null, end, 1l);
	}

	public String rangeString_end(String string, Object end, Object strideObject) throws LeekRunException {
		return stringSlice(string, null, end, longint(strideObject));
	}

	public String rangeString_all(String string) throws LeekRunException {
		return stringSlice(string, null, null, 1l);
	}

	public String rangeString_all(String string, Object strideObject) throws LeekRunException {
		return stringSlice(string, null, null, longint(strideObject));
	}

	public static Method findMethod(Class<?> clazz, String methodName, int argsLength) {
		var classMethods = methodCache.get(clazz);

		var candidates = classMethods.get(methodName);
		if (candidates != null) {
			for (var m : candidates) {
				if (m.getParameterCount() == argsLength) {
					return m;
				}
			}
		}
		return null;
	}

	public static java.lang.reflect.Field[] getFieldsCached(Class<?> clazz) {
		return fieldCache.get(clazz);
	}

	public static java.lang.reflect.Field getFieldCached(Class<?> clazz, String fieldName) throws NoSuchFieldException {
		return getCachedField(clazz, fieldName).field();
	}

	/** Un champ public et ses annotations d'accès, lues une fois : isAnnotationPresent coûte à chaque appel. */
	private record CachedField(java.lang.reflect.Field field, boolean isPrivate, boolean isProtected, boolean isFinal) {
		CachedField(java.lang.reflect.Field field) {
			this(field, field.isAnnotationPresent(Private.class), field.isAnnotationPresent(Protected.class), field.isAnnotationPresent(Final.class));
			Util.skipAccessCheck(field);
		}
	}


	private static CachedField getCachedField(Class<?> clazz, String fieldName) throws NoSuchFieldException {
		var field = findCachedField(clazz, fieldName);
		if (field == null) throw new NoSuchFieldException(fieldName);
		return field;
	}

	/** Le champ public en cache, ou null s'il n'existe pas (absence elle aussi mise en cache). */
	private static CachedField findCachedField(Class<?> clazz, String fieldName) {
		Map<String, Object> classCache = singleFieldCache.get(clazz);
		Object cached = classCache.get(fieldName);
		if (cached == null) {
			try {
				cached = new CachedField(clazz.getField(fieldName));
			} catch (NoSuchFieldException e) {
				cached = FIELD_NOT_FOUND;
			}
			classCache.put(fieldName, cached);
		}
		return cached == FIELD_NOT_FOUND ? null : (CachedField) cached;
	}

	/**
	 * Erreur de la JVM (pile, mémoire) levée par une méthode appelée par réflexion : elle remonte
	 * comme d'un appel direct. Avalée, l'IA repartirait d'un point qui dépend de la pile et du JIT.
	 */
	public static void rethrowJvmError(Throwable e) {
		if (e.getCause() instanceof java.lang.Error error) throw error;
	}

	/** Erreur levée par une méthode appelée par réflexion : celles du runtime et de la JVM remontent. */
	public static void rethrowInvocation(Throwable e) throws LeekRunException {
		if (e.getCause() instanceof LeekRunException lre) throw lre;
		rethrowJvmError(e);
	}

	/**
	 * Contrôle `private`/`protected` d'une méthode de classe utilisateur appelée par son nom : false,
	 * erreur loguée, si l'appelant n'y a pas droit. Droits jugés sur la classe qui déclare la méthode
	 * en v5 ; jusqu'à la v4 sur celle du receveur (règle historique, qui refuse à tort l'appel d'une
	 * méthode privée de A sur une instance d'une sous-classe, des IA en dépendent).
	 */
	boolean canCallMethod(Class<?> valueClass, Method m, String name, ClassLeekValue fromClass) throws LeekRunException {
		var owner = version >= 5 ? m.getDeclaringClass() : valueClass;
		var level = methodAccessCache.get(m.getDeclaringClass()).computeIfAbsent(m, ClassLeekValue::memberLevel);
		if (level == AccessLevel.PRIVATE && (fromClass == null || owner != fromClass.clazz)) {
			addSystemLog(AILog.ERROR, Error.PRIVATE_METHOD, new Object[] { userClassName(valueClass), name });
			return false;
		}
		if (level == AccessLevel.PROTECTED && (fromClass == null || !owner.isAssignableFrom(fromClass.clazz))) {
			addSystemLog(AILog.ERROR, Error.PROTECTED_METHOD, new Object[] { userClassName(valueClass), name });
			return false;
		}
		return true;
	}

	public Object callMethod(Object value, String method, ClassLeekValue fromClass, Object... args) throws LeekRunException {
		if (value instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) value).callMethod(method, fromClass, args);
		}
		Class<?> valueClass = value.getClass();
		try {
			Method m = findMethod(valueClass, "u_" + method, args.length);
			if (m == null || !canCallMethod(valueClass, m, method, fromClass)) return null;
			return m.invoke(value, args);
		} catch (IllegalAccessException | IllegalArgumentException | InvocationTargetException | SecurityException e) {
			rethrowInvocation(e);
		}
		return null;
	}

	public Object callObjectAccess(Object value, String field, String method, ClassLeekValue fromClass, Object... args) throws LeekRunException {
		if (value instanceof ClassLeekValue) {
			return ((ClassLeekValue) value).callMethod(method + "_" + args.length, fromClass, args);
		}
		if (value instanceof ObjectLeekValue) {
			return ((ObjectLeekValue) value).callAccess(field, method, fromClass, args);
		}
		if (value instanceof NativeObjectLeekValue) {
			Class<?> valueClass = value.getClass();
			try {
				Method m = findMethod(valueClass, method, args.length);
				if (m == null) {
					try {
						var cached = accessibleField(valueClass, field, fromClass);
						if (cached == null) return null;
						var f = cached.field();
						return execute(f.get(value), args);
					} catch (NoSuchFieldException e1) {
						// Champ inexistant (typo) : deja logge proprement plus bas (Error.UNKNOWN_FIELD).
						// Ne pas re-logger le brut ici : ca passe par "[AI] Unknown error" qui crache la
						// stack sur stdout a chaque tour.
					} catch (IllegalArgumentException | IllegalAccessException | SecurityException e1) {
						addSystemLog(AILog.ERROR, e1);
					}
				} else {
					if (!canCallMethod(valueClass, m, field, fromClass)) return null;
					return m.invoke(value, args);
				}
			} catch (IllegalAccessException | IllegalArgumentException | InvocationTargetException | SecurityException e) {
				rethrowInvocation(e);
				if (e instanceof InvocationTargetException) {
					// La méthode existe et a bien été appelée : l'erreur vient de son corps.
					// On la logge puis on s'arrête là, sans tomber dans le fallback
					// UNKNOWN_FIELD qui ajoutait une erreur parasite « champ inconnu »
					// sur une méthode pourtant trouvée (forum 11320).
					addSystemLog(AILog.ERROR, e);
					return null;
				} else {
					try {
						var cached = accessibleField(valueClass, field, fromClass);
						if (cached == null) return null;
						var f = cached.field();
						return execute(f.get(value), args);
					} catch (NoSuchFieldException e1) {
						// Champ inexistant (typo) : deja logge proprement plus bas (Error.UNKNOWN_FIELD).
						// Ne pas re-logger le brut ici : ca passe par "[AI] Unknown error" qui crache la
						// stack sur stdout a chaque tour.
					} catch (IllegalArgumentException | IllegalAccessException | SecurityException e1) {
						addSystemLog(AILog.ERROR, e1);
					}
				}
			}
		}
		// Méthode de bibliothèque standard sur un type natif (v5, OO stdlib) : le
		// receveur a un type statique `any` (ex. `var x = [...]; x.sort()`), donc la
		// résolution se fait ici, au runtime. Restreint aux vraies méthodes leekscript
		// (pas aux méthodes Java héritées comme ArrayList.add) et aux méthodes prenant
		// l'AI en premier param (désambiguïse ArrayLeekValue.sort(AI) de ArrayList.sort).
		if (version >= 5) {
			var call = resolveStandardCall(value, field, args);
			if (call != null) try {
				// Même coût que la forme libre : le site d'appel a déjà compté 1 op pour
				// l'accès `x.name`, on complète jusqu'au coût déclaré de la fonction.
				ops(call.operations - 1);
				if (call.method == null) {
					// Méthode connue, mais pas de helper ou pas de surcharge pour ces arguments
				} else if (call.isStatic) {
					// Méthode statique d'un helper : StringClass.length(ai, value, args...).
					Object[] full = new Object[args.length + 2];
					full[0] = this;
					full[1] = value;
					System.arraycopy(args, 0, full, 2, args.length);
					return call.method.invoke(null, full);
				} else {
					// Méthode d'instance sur la value class : ((ArrayLeekValue) value).sort(ai, args...).
					Object[] full = new Object[args.length + 1];
					full[0] = this;
					System.arraycopy(args, 0, full, 1, args.length);
					return call.method.invoke(value, full);
				}
			} catch (IllegalAccessException | IllegalArgumentException | InvocationTargetException e) {
				rethrowInvocation(e);
				addSystemLog(AILog.ERROR, e);
				return null;
			}
		}
		addSystemLog(AILog.ERROR, Error.UNKNOWN_FIELD, new Object[] { value, field });
		return null;
	}

	/**
	 * Méthode de bibliothèque résolue pour un receveur et des arguments de ces classes (null : argument
	 * null). `method` null : la méthode existe mais n'a ni helper ni surcharge pour ces arguments ; son coût
	 * est compté quand même, puis l'appel échoue en champ inconnu.
	 */
	private record StandardCall(Class<?> receiver, Class<?>[] args, Method method, boolean isStatic, int operations) {
		boolean matches(Object value, Object[] arguments) {
			if (value.getClass() != receiver || arguments.length != args.length) return false;
			for (int i = 0; i < arguments.length; i++) {
				if ((arguments[i] == null ? null : arguments[i].getClass()) != args[i]) return false;
			}
			return true;
		}
	}
	// Par nom de méthode, les résolutions déjà faites : la méthode et sa surcharge ne dépendent que des
	// classes du receveur et des arguments. Sans ce cache, chaque appel sur un receveur non typé refaisait
	// la recherche de la méthode, du helper et de la surcharge (plus de la moitié du temps d'une IA v5
	// qui appelle des méthodes de chaînes ou de tableaux sur des `var`).
	private final HashMap<String, StandardCall[]> standardCalls = new HashMap<>();

	/**
	 * Méthode de bibliothèque standard sur un type natif (v5, OO stdlib) : le receveur a un type statique
	 * `any` (ex. `var x = [...]; x.sort()`), donc la résolution se fait ici, au runtime. Restreint aux vraies
	 * méthodes leekscript (pas aux méthodes Java héritées comme ArrayList.add) et aux méthodes prenant l'AI
	 * en premier param (désambiguïse ArrayLeekValue.sort(AI) de ArrayList.sort). Null si le receveur n'a
	 * pas de méthode de ce nom.
	 */
	private StandardCall resolveStandardCall(Object value, String field, Object[] args) {
		if (value == null) return null;
		var known = standardCalls.get(field);
		if (known != null) {
			for (var call : known) if (call.matches(value, args)) return call;
		}
		String stdClass = standardClassOfValue(value);
		var builtin = stdClass == null ? null : leekscript.runner.LeekFunctions.getMethod(stdClass, field, version);
		// Miroir runtime du contrôle fait à la compilation (LeekFunctionCall.resolveBuiltinMethod) :
		// une fonction réellement retirée du langage (`subArray`, `removeKey`, `assocSort`... capées
		// en v3) ne doit pas rester atteignable en forme méthode. Sans ce filtre, un receveur `var`
		// — statiquement `any`, donc résolu ici et non à la compilation — la ressuscite silencieusement.
		// Le cap `maxVersion = 4` de la migration OO v5, lui, ne vise que la forme libre : la forme
		// méthode est le remplacement annoncé et doit continuer de passer.
		if (builtin == null || builtin.isRemovedIn(version)) return null;
		Method method;
		boolean isStatic = builtin.isStatic();
		// getJavaName() : le nom leekscript (ex. `map`) peut différer de la méthode Java (`arrayMap`).
		if (isStatic) {
			// Méthode statique d'un helper : StringClass.length(ai, value, args...).
			var helper = LeekFunctions.standardHelper(stdClass);
			if (helper == null) {
				method = null;
			} else {
				Object[] full = new Object[args.length + 2];
				full[0] = this;
				full[1] = value;
				System.arraycopy(args, 0, full, 2, args.length);
				method = pickOverload(methodCache.get(helper).get(builtin.getJavaName()), true, full);
			}
		} else {
			Object[] full = new Object[args.length + 1];
			full[0] = this;
			System.arraycopy(args, 0, full, 1, args.length);
			method = pickOverload(methodCache.get(value.getClass()).get(builtin.getJavaName()), false, full);
		}
		var argClasses = new Class<?>[args.length];
		for (int i = 0; i < args.length; i++) argClasses[i] = args[i] == null ? null : args[i].getClass();
		var call = new StandardCall(value.getClass(), argClasses, method, isStatic, builtin.getOperations());
		var calls = known == null ? new StandardCall[1] : Arrays.copyOf(known, known.length + 1);
		calls[calls.length - 1] = call;
		standardCalls.put(field, calls);
		return call;
	}

	/** Standard-library class of a runtime native value whose methods are instance methods on its Java class. */
	private static String standardClassOfValue(Object value) {
		if (value instanceof ArrayLeekValue) return "Array";
		if (value instanceof MapLeekValue) return "Map";
		if (value instanceof leekscript.runner.values.SetLeekValue) return "Set";
		if (value instanceof IntervalLeekValue) return "Interval";
		if (value instanceof String) return "String";
		if (value instanceof Number) return "Number";
		return null;
	}

	/**
	 * Surcharge d'une méthode native pour des arguments connus seulement au runtime
	 * (`full` = l'IA, puis le receveur pour une méthode statique, puis les arguments).
	 * Une surcharge aux types exacts gagne (`max(long, long)` pour deux entiers rend un
	 * entier) ; à défaut, une qui élargit un entier en réel (`pow` n'existe qu'en
	 * `double, double`), comme le repli de JavaWriter.writeGenericFunctions pour la forme
	 * libre. Method.invoke fait lui-même l'élargissement Long -> double.
	 */
	private static Method pickOverload(List<Method> candidates, boolean isStatic, Object[] full) {
		if (candidates == null) return null;
		Method widened = null;
		next:
		for (var m : candidates) {
			if (isStatic && !java.lang.reflect.Modifier.isStatic(m.getModifiers())) continue;
			var params = m.getParameterTypes();
			if (params.length != full.length || params[0] != AI.class) continue;
			boolean exact = true;
			for (int i = 1; i < full.length; i++) {
				if (argMatches(params[i], full[i])) continue;
				if (params[i] != double.class || !(full[i] instanceof Long)) continue next;
				exact = false;
			}
			if (exact) return m;
			if (widened == null) widened = m;
		}
		return widened;
	}
	private static boolean argMatches(Class<?> param, Object arg) {
		if (param.isPrimitive()) {
			if (param == long.class) return arg instanceof Long;
			if (param == double.class) return arg instanceof Double;
			if (param == boolean.class) return arg instanceof Boolean;
			if (param == int.class) return arg instanceof Integer;
			return false;
		}
		return arg == null || param.isInstance(arg);
	}

	public Object execute(Object function, Object... args) throws LeekRunException {
		// System.out.println("[AI] execute function=" + function + " args=" + Arrays.toString(args));
		if (function instanceof ClassLeekValue) {
			return ((ClassLeekValue) function).run(this, null, args);
		}
		if (function instanceof FunctionLeekValue) {
			return ((FunctionLeekValue) function).run(this, null, args);
		}

		// On ne peux pas exécuter ce type de variable
		addSystemLog(AILog.ERROR, Error.CAN_NOT_EXECUTE_VALUE, new Object[] { function });
		return null;
	}

	public boolean check(String functionName, int[] types, Object... arguments) throws LeekRunException {
		if (verifyParameters(types, arguments)) {
			return true;
		}
		String ret = LeekValueType.getParamString(arguments);
		addSystemLog(AILog.ERROR, Error.UNKNOWN_FUNCTION, new String[] { functionName + "(" + ret + ")" });
		return false;
	}

	public IntervalLeekValue interval(boolean minClosed, Object min, boolean maxClosed, Object max) throws LeekRunException {
		if (min instanceof Long && max instanceof Long) {
			return new IntegerIntervalLeekValue(this, minClosed, min, maxClosed, max);
		}
		return new RealIntervalLeekValue(this, minClosed, min, maxClosed, max);
	}

	/** Index de conversion de l'opérateur `as` (cf logWrongType). */
	public static final int CAST_INDEX = -1;

	/**
	 * Une valeur du mauvais type : argument n°index d'un appel, ou, pour un index négatif
	 * (CAST_INDEX, l'opérateur `as`), conversion explicite de la valeur.
	 */
	private void logWrongType(int index, Object value, Type target, String versionNote) throws LeekRunException {
		var type = StandardClass.getType(this, value).toString();
		if (index == CAST_INDEX) {
			addSystemLog(AILog.ERROR, Error.IMPOSSIBLE_CAST_VALUES, new Object[] { value, type, target.toString() });
		} else {
			addSystemLog(AILog.ERROR, Error.WRONG_ARGUMENT_TYPE, new Object[] { String.valueOf(index), value, type, target + versionNote });
		}
	}

	public ArrayLeekValue toArray(int index, Object value) throws LeekRunException {
		if (value instanceof ArrayLeekValue) {
			return (ArrayLeekValue) value;
		}
		logWrongType(index, value, Type.ARRAY, " (V4+)");
		throw new ClassCastException();
	}

	public ArrayLeekValue toArrayOrNull(int index, Object value) throws LeekRunException {
		if (value == null) return null;
		return toArray(index, value);
	}

	public MapLeekValue toMap(int index, Object value) throws LeekRunException {
		if (value instanceof MapLeekValue map) {
			return map;
		}
		logWrongType(index, value, Type.MAP, "");
		throw new ClassCastException();
	}

	public MapLeekValue toMapOrNull(int index, Object value) throws LeekRunException {
		if (value == null) return null;
		return toMap(index, value);
	}

	public SetLeekValue toSet(int index, Object value) throws LeekRunException {
		if (value instanceof SetLeekValue) {
			return (SetLeekValue) value;
		}
		logWrongType(index, value, Type.SET, "");
		throw new ClassCastException();
	}

	public SetLeekValue toSetOrNull(int index, Object value) throws LeekRunException {
		if (value == null) return null;
		return toSet(index, value);
	}

	public FunctionLeekValue toFunction(int index, Object value) throws LeekRunException {
		if (value instanceof FunctionLeekValue) {
			return (FunctionLeekValue) value;
		}
		logWrongType(index, value, Type.FUNCTION, "");
		throw new ClassCastException();
	}

	public LegacyArrayLeekValue toLegacyArray(int index, Object value) throws LeekRunException {
		if (value instanceof LegacyArrayLeekValue) {
			return (LegacyArrayLeekValue) value;
		}
		logWrongType(index, value, Type.ARRAY, " (V1-3)");
		return new LegacyArrayLeekValue(this);
	}

	public LegacyArrayLeekValue toLegacyArrayOrNull(int index, Object value) throws LeekRunException {
		if (value == null) return null;
		return toLegacyArray(index, value);
	}

	public static boolean verifyParameters(int[] types, Object... parameters) {
		if (types.length != parameters.length) return false;
		for (int i = 0; i < types.length; i++) {
			if (types[i] == -1) continue;
			if (i >= parameters.length || !isType(parameters[i], types[i])) {
				return false;
			}
		}
		return true;
	}

	public static boolean isType(Object value, int type) {
		// value = LeekValueManager.getValue(value);
		switch (type) {
			case BOOLEAN: return value instanceof Boolean;
			case INT: return value instanceof Long;
			case DOUBLE: return value instanceof Double;
			case STRING: return value instanceof String;
			case NULL: return value == null;
			case LEGACY_ARRAY: return value instanceof LegacyArrayLeekValue;
			case ARRAY: return value instanceof LegacyArrayLeekValue || value instanceof ArrayLeekValue;
			case MAP: return value instanceof MapLeekValue;
			case FUNCTION: return value instanceof FunctionLeekValue;
			case NUMBER: return value instanceof Long || value instanceof Double;
			case INTERVAL: return value instanceof IntervalLeekValue;
			case SET: return value instanceof SetLeekValue;
		}
		return true;
	}

	public ClassLeekValue classOf(Object value) {
		if (value == null) return nullClass;
		if (value instanceof Long) return integerClass;
		if (value instanceof BigIntegerValue) return bigintegerClass;
		if (value instanceof Double) return realClass;
		if (value instanceof Boolean) return booleanClass;
		if (value instanceof LegacyArrayLeekValue) return legacyArrayClass;
		if (value instanceof ArrayLeekValue) return arrayClass;
		if (value instanceof MapLeekValue) return mapClass;
		if (value instanceof IntervalLeekValue) return intervalClass;
		if (value instanceof SetLeekValue) return setClass;
		if (value instanceof String) return stringClass;
		if (value instanceof ObjectLeekValue) return ((ObjectLeekValue) value).clazz;
		if (value instanceof NativeObjectLeekValue)
			try {
				// System.out.println("get class " + ((NativeObjectLeekValue) value).getClass().getSimpleName());
				return userClass(value.getClass());
			} catch (IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException e) {
				return valueClass;
			}
		if (value instanceof ClassLeekValue) return classClass;
		if (value instanceof FunctionLeekValue) return functionClass;
		return valueClass;
	}

	public boolean instanceOf(Object value, Object clazz) throws LeekRunException {
		ops(2);
		if (!(clazz instanceof ClassLeekValue)) {
			addSystemLog(AILog.ERROR, Error.INSTANCEOF_MUST_BE_CLASS);
			return false;
		}
		var v = load(value);
		// Enum (v5) : v est-il la valeur d'une de ses constantes ?
		if (((ClassLeekValue) clazz).isEnum()) return ((ClassLeekValue) clazz).enumContains(v);
		var vClass = classOf(v);
		if (vClass.descendsFrom((ClassLeekValue) clazz)) {
			return true;
		}
		return false;
	}

	public boolean operatorIn(Object container, Object value) throws LeekRunException {
		if (container instanceof RealIntervalLeekValue realInterval) {
			return realInterval.operatorIn(value);
		} else if (container instanceof IntegerIntervalLeekValue interval) {
			return interval.operatorIn(value);
		} else if (container instanceof ArrayLeekValue) {
			return ((ArrayLeekValue) container).operatorIn(value);
		} else if (container instanceof LegacyArrayLeekValue) {
			return ((LegacyArrayLeekValue) container).operatorIn(value);
		} else if (container instanceof MapLeekValue) {
			return ((MapLeekValue) container).operatorIn(value);
		} else if (container instanceof SetLeekValue) {
			return ((SetLeekValue) container).operatorIn(value);
		} else if (container instanceof ObjectLeekValue object) {
			return object.operatorIn(value);
		} else if (container instanceof NativeObjectLeekValue) {
			// Comme ObjectLeekValue.operatorIn : un champ public, lisible de l'extérieur sans erreur
			ops(1);
			if (!(value instanceof String name)) return false;
			var field = findCachedField(container.getClass(), name);
			return field != null && !field.isPrivate() && !field.isProtected();
		}

		ops(1);
		addSystemLog(AILog.ERROR, Error.OPERATOR_IN_ON_INVALID_CONTAINER, new Object[] { container });
		return false;
	}

	public long getAnalyzeTime() {
		return analyzeTime;
	}

	public long getCompileTime() {
		return compileTime;
	}

	public void setAnalyzeTime(long analyze_time) {
		this.analyzeTime = analyze_time;
	}

	public void setCompileTime(long compile_time) {
		this.compileTime = compile_time;
	}

	public void setLoadTime(long load_time) {
		this.loadTime = load_time;
	}

	public long getLoadTime() {
		return loadTime;
	}

	public void setLinesFile(File lines) {
		this.filesLines = lines;
	}

	public void setFile(AIFile file) {
		this.file = file;
	}

	public AIFile getFile() {
		return file;
	}

	// Fichiers lus pendant l'exécution (fileRead / getLoadout à chemin calculé, et en JS / Python) : par
	// chemin demandé (null : refusé, signalé une fois), et ceux déjà comptés, quelle que soit l'écriture du chemin
	private Map<String, String> readFiles;
	private Set<String> countedFiles;
	private int readFilesLength;
	private boolean runtimeFilesCapped;
	/** Une recherche dans les fichiers du joueur (accès au disque ou à la base) : chaque nouveau chemin la paie. */
	public static final int FILE_LOOKUP_OPERATIONS = 1000;
	/** Chemins différents qu'une IA peut demander pendant un combat ; au-delà, refusés sans recherche. */
	public static final int MAX_RUNTIME_FILE_PATHS = 100;

	/** Un fichier du joueur trouvé : son identité (le même fichier sous plusieurs chemins) et son contenu. */
	public record PlayerFile(String identity, String content) {}

	/** La recherche d'un fichier du joueur, propre au langage ; null (ou FileNotFoundException) s'il est introuvable. */
	public interface PlayerFileLookup {
		PlayerFile find() throws java.io.FileNotFoundException;
	}

	/**
	 * Contenu d'un fichier du joueur dont le chemin n'est connu qu'à l'exécution (fileRead, getLoadout) :
	 * `callerFolder` est le dossier absolu du fichier qui fait l'appel ; un chemin qui commence par « / »
	 * part de la racine. Les fichiers du propriétaire de l'IA seulement.
	 */
	public String runtimeFileContent(String callerFolder, Object path) throws LeekRunException {
		String name = path instanceof String s ? s : string(path);
		// Une seule écriture par fichier (« ./ », « dossier/.. ») ; null s'il sort de la racine
		String absolute = normalizePath(name.startsWith("/") ? name : callerFolder + name);
		return playerFile(absolute == null ? name : absolute, name, () -> {
			// Code compilé seul (sans dossier) : aucun fichier à lire
			if (file == null || file.getFolder() == null || absolute == null) return null;
			var resolved = file.getFolder().resolve(absolute);
			return resolved == null ? null : new PlayerFile(resolved.getKey(), resolved.getCode());
		});
	}

	/** Chemin absolu sans « . » ni « .. » (les « \/ » d'un nom restent entiers) ; null s'il remonte au-delà de la racine. */
	static String normalizePath(String absolute) {
		var parts = new java.util.ArrayList<String>();
		for (String part : absolute.split("(?<!\\\\)/")) {
			if (part.isEmpty() || part.equals(".")) continue;
			if (part.equals("..")) {
				if (parts.isEmpty()) return null;
				parts.remove(parts.size() - 1);
			} else {
				parts.add(part);
			}
		}
		return "/" + String.join("/", parts);
	}

	/**
	 * Lecture d'un fichier du joueur pendant le combat, commune à LeekScript et à JS / Python : une seule
	 * recherche par chemin (`key`), payée FILE_LOOKUP_OPERATIONS, au plus MAX_RUNTIME_FILE_PATHS chemins ;
	 * mêmes plafonds par fichier qu'à la compilation, et un total propre à l'exécution ; le contenu coûte
	 * sa longueur en opérations, une fois par fichier. Null, avec un avertissement, s'il est introuvable
	 * ou trop gros (une recherche qui échoue, un « .. » qui sort de la racine : introuvable).
	 */
	protected String playerFile(String key, String name, PlayerFileLookup lookup) throws LeekRunException {
		if (readFiles == null) {
			readFiles = new HashMap<>();
			countedFiles = new HashSet<>();
		}
		var cached = readFiles.get(key);
		if (cached != null || readFiles.containsKey(key)) return cached;
		if (readFiles.size() >= MAX_RUNTIME_FILE_PATHS) {
			// Le plafond, dit une fois : un « introuvable » égarerait sur un fichier qui existe
			if (!runtimeFilesCapped) {
				runtimeFilesCapped = true;
				logs.addLog(AILog.WARNING, "fileRead / getLoadout : plus de " + MAX_RUNTIME_FILE_PATHS + " fichiers différents demandés pendant le combat, les suivants sont refusés");
			}
			return null;
		}
		ops(FILE_LOOKUP_OPERATIONS);
		PlayerFile found = null;
		try {
			found = lookup.find();
		} catch (java.io.FileNotFoundException e) {}
		String content = found == null ? null : found.content();
		if (content != null && !countedFiles.contains(found.identity())) {
			if (leekscript.compiler.bloc.MainLeekBlock.fileFits(content.length(), readFilesLength)) {
				ops(content.length());
				readFilesLength += content.length();
				countedFiles.add(found.identity());
			} else {
				playerFileWarning(Error.FILE_TOO_LARGE, name);
				content = null;
			}
		} else if (content == null) {
			playerFileWarning(Error.FILE_NOT_FOUND, name);
		}
		readFiles.put(key, content);
		return content;
	}

	/** Avertissement d'un fichier refusé (le journal et la trace du langage de l'IA). */
	protected void playerFileWarning(Error error, String name) throws LeekRunException {
		addSystemLog(AILog.WARNING, error, new Object[] { name });
	}

	public int getNextObjectID() {
		return objectID++;
	}

	public Object new_nullClass() {
		return null;
	}

	public boolean new_booleanClass() {
		return false;
	}

	public long new_integerClass() {
		return 0l;
	}

	public BigIntegerValue new_bigintegerClass() throws LeekRunException {
		return new BigIntegerValue(this, 0);
	}

	public double new_realClass() {
		return 0;
	}

	public double new_numberClass() {
		return 0.0;
	}

	public String new_stringClass() {
		return "";
	}

	public ArrayLeekValue new_arrayClass() throws LeekRunException {
		return new ArrayLeekValue(this);
	}

	/**
	 * `new Array(n, valeur)` (v5) : n cases `valeur`, rangées en natif pour un integer, un real ou un
	 * boolean. Mêmes opérations, RAM et erreurs que `[].fill(valeur, n)` (n négatif : tableau vide) ; une
	 * taille non entière (hors strict) est convertie comme vers un integer.
	 */
	public ArrayLeekValue new_arrayClass(Object size, Object value) throws LeekRunException {
		long n = size instanceof Long l ? l : longintNotNull(size);
		ArrayLeekValue array = switch (value) {
			case Long x -> new LongArrayLeekValue(this);
			case Double d -> new RealArrayLeekValue(this);
			case Boolean b -> new BooleanArrayLeekValue(this);
			case null, default -> new ArrayLeekValue(this);
		};
		array.fill(this, value, n);
		return array;
	}

	public LegacyArrayLeekValue new_legacyArrayClass() throws LeekRunException {
		return new LegacyArrayLeekValue(this);
	}

	public MapLeekValue new_mapClass() throws LeekRunException {
		return new MapLeekValue(this);
	}

	public SetLeekValue new_setClass() throws LeekRunException {
		return new SetLeekValue(this);
	}

	public IntervalLeekValue new_intervalClass() throws LeekRunException {
		return new RealIntervalLeekValue(this);
	}

	public ObjectLeekValue new_objectClass() throws LeekRunException {
		return new ObjectLeekValue(this, this.objectClass);
	}

	public boolean xor(boolean x, boolean y) {
		return (x && !y) || (!x && y);
	}

	public Date getDate() {
		return new Date();
	}
}
