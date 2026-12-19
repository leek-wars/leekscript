package leekscript.compiler.bytecode;

import leekscript.compiler.JavaWriter;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.OperatorInstruction;
import java.lang.classfile.instruction.SwitchCase;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import leekscript.compiler.AIFile;
import leekscript.compiler.LineMapping;
import leekscript.compiler.Location;
import leekscript.common.Type.CastType;
import leekscript.common.CompoundType;
import leekscript.common.LanguageFeature;
import leekscript.common.Type;
import leekscript.compiler.Options;
import leekscript.compiler.OpsGroups;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.instruction.LeekVariableDeclarationInstruction;
import leekscript.compiler.expression.Expression;
import leekscript.compiler.expression.LeekArrayAccess;
import leekscript.compiler.expression.ZeroReads;

/**
 * Émetteur de bytecode d'une méthode, l'équivalent de {@link leekscript.compiler.JavaWriter}
 * pour le backend bytecode. Les nœuds de l'AST construisent des {@link JExpr} ; celui-ci les
 * type comme javac (JLS 15) et les émet. Les numéros de ligne sont des repères, remplacés par
 * les lignes LeekScript une fois la classe écrite (cf LineTable).
 */
public class BytecodeWriter {

	/** Une variable du Java : locale de la méthode ou champ de la classe générée. */
	public sealed interface Slot permits LocalVar, FieldVar, MemberVar, StaticVar {
		Class<?> type();
		String name();
		/** Le type générique de la variable (`Wrapper<FunctionLeekValue<String>>`…), null s'il n'en a pas. */
		default GType generic() {
			return null;
		}
	}

	/**
	 * Variable locale : son emplacement, son type Java, son nom LeekScript, la méthode qui la
	 * déclare (null : celle en cours d'écriture) et le paramètre de type de sa boîte.
	 */
	public record LocalVar(int slot, Class<?> type, String name, Object method, GType generic) implements Slot {
		public LocalVar(int slot, Class<?> type, String name) {
			this(slot, type, name, null, null);
		}
	}

	/** Champ public `name` d'un objet quelconque (`o.f`), déclaré dans `owner`. */
	public record MemberVar(JExpr receiver, Class<?> owner, String name, Class<?> type, GType generic) implements Slot {
		public MemberVar(JExpr receiver, Class<?> owner, String name, Class<?> type) {
			this(receiver, owner, name, type, null);
		}
	}

	/** Champ statique d'une classe générée, en lecture seule (`$contentN` d'une classe racine, écrit par son <clinit>). */
	public record StaticVar(ClassDesc owner, String name, Class<?> type) implements Slot {}

	/** Champ d'instance d'une classe générée (globale de l'IA, champ d'une classe utilisateur…). */
	public record FieldVar(ClassContext owner, String name, Class<?> type, GType generic) implements Slot {
		public FieldVar(ClassContext owner, String name, Class<?> type) {
			this(owner, name, type, null);
		}
	}

	/**
	 * Une classe en cours d'écriture : celle de l'IA, une classe utilisateur `u_X` ou une classe
	 * anonyme, interne à `outer` (champ `this$0`). `type` type son `this` ; `members` est la classe où
	 * se cherchent ses membres pour un nom non qualifié (la classe du runtime pour l'IA, le talon sinon).
	 */
	public static final class ClassContext {
		public final ClassDesc desc;
		public final Class<?> type;
		public final Class<?> members;
		public final ClassContext outer;
		java.lang.classfile.ClassBuilder builder;
		final java.util.HashMap<String, FieldVar> fields = new java.util.HashMap<>();
		/** Champs déclarés avant que la classe ne s'écrive (v5, une classe par module) : posés à son ouverture. */
		final ArrayList<java.util.function.Consumer<java.lang.classfile.ClassBuilder>> pendingFields = new ArrayList<>();
		/** Les méthodes d'accès à ses `super.m()` demandées par ses classes internes (cf superCallTarget). */
		final java.util.LinkedHashMap<Method, String> superAccessors = new java.util.LinkedHashMap<>();
		/** Classe anonyme : les locales des méthodes englobantes qu'elle lit, chacune dans son champ `val$x`. */
		java.util.LinkedHashMap<LocalVar, FieldVar> captures = null;

		public ClassContext(ClassDesc desc, Class<?> type, Class<?> members, ClassContext outer) {
			this.desc = desc;
			this.type = type;
			this.members = members;
			this.outer = outer;
		}

		public java.lang.classfile.ClassBuilder builder() {
			return builder;
		}
	}

	/** L'état de la méthode en cours d'écriture, mis de côté le temps d'écrire une classe anonyme. */
	private static final class MethodState {
		// Mémos de typeOf et constant() : par méthode, pour rester petits (une table pour toute l'IA
		// grossissait sans fin, ses agrandissements et ses défauts de cache pesaient ~13 % du backend)
		final IdentityHashMap<JExpr, Class<?>> types = new IdentityHashMap<>();
		final IdentityHashMap<JExpr, Object> constants = new IdentityHashMap<>();
		int nextSlot;
		final ArrayList<Integer> scopes = new ArrayList<>();
		final ArrayList<Loop> loops = new ArrayList<>();
		Class<?> returnType;
		boolean alive = true;
		String name;
		MethodTypeDesc type;
		/** Émis avant chaque return de la méthode (runIA de la console : export des variables de la session). */
		Runnable beforeReturn;
		/** Repère posé sans ligne LeekScript, que la prochaine instruction reprend (cf pendingLine). */
		int pendingLine = 0;
		/** Repère sans ligne LeekScript en cours (cf noLine) : un appel de fonction lui donne la sienne. */
		int unmappedLine = 0;
		/** Le dernier repère posé : la ligne du code qui suit (cf opsGroup, qui la rétablit après lui). */
		int currentLine = 0;
		/** Les étiquettes visées par un goto (cf jumpedTo), créé au premier. */
		java.util.Set<Label> jumped;

		void jumped(Label label) {
			if (jumped == null) jumped = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
			jumped.add(label);
		}
	}

	public final Options options;
	public final int version;
	/**
	 * La classe racine de cet écrivain (celle de l'IA, ou en v5 celle d'un module, qui a chacune son
	 * écrivain), et la classe en cours d'écriture : la racine ou une de ses classes internes.
	 */
	public final ClassContext aiContext;
	private ClassContext context;

	/**
	 * v5, une classe Java par module : l'écrivain de la classe de l'IA (lui-même pour celle-ci), qui
	 * tient l'état commun au programme, et le module de cette classe-ci (null pour l'IA).
	 */
	private final BytecodeWriter entry;
	public final leekscript.compiler.bloc.Module module;
	// (dans l'écrivain de l'IA) ceux des modules, par module puis par classe racine
	private java.util.LinkedHashMap<leekscript.compiler.bloc.Module, BytecodeWriter> moduleWriters = null;
	private final java.util.HashMap<ClassContext, BytecodeWriter> rootWriters = new java.util.HashMap<>();
	// Les champs qui tiennent l'instance d'une autre classe racine (`$<module>`, `$main`)
	private final java.util.LinkedHashMap<ClassContext, FieldVar> references = new java.util.LinkedHashMap<>();
	// Module : son champ `ai`, l'IA sous le type de sa classe racine
	private FieldVar aiField;
	/** La classe racine est écrite : elle ne reçoit plus de champ. */
	private boolean built = false;

	private MethodState method = new MethodState();
	private CodeBuilder cb;
	private final IdentityHashMap<Object, LocalVar> locals = new IdentityHashMap<>();
	// Locales des variables capturées par valeur, et si leur unique écriture (la déclaration) a eu lieu :
	// une autre, que l'analyse aurait manquée, copierait une valeur périmée dans les closures (cf store)
	private final IdentityHashMap<LocalVar, Boolean> finalLocals = new IdentityHashMap<>();

	/** Cibles de break / continue des boucles englobantes. */
	public record Loop(Label breakLabel, Label continueLabel) {}

	// Enveloppes génériques des fonctions système (JavaWriter.generateGenericFunction), écrites après runIA
	private final java.util.LinkedHashMap<String, List<leekscript.runner.CallableVersion>> genericFunctions = new java.util.LinkedHashMap<>();
	private final java.util.HashSet<String> strictGenericFunctions = new java.util.HashSet<>();

	// Lignes de la classe racine et de ses classes internes : repère -> ligne LeekScript. Les fichiers,
	// communs au programme, dans l'ordre de leur première ligne. Les repères sont remplacés par les
	// lignes une fois la classe racine écrite (cf LineTable).
	private final TreeMap<Integer, LineMapping> lines = new TreeMap<>();
	private final ArrayList<AIFile> files;
	private int nextLine = 1;
	private LineTable lineTable;

	public BytecodeWriter(Options options, int version, ClassContext aiContext, java.lang.classfile.ClassFile classFile, Map<ClassDesc, ClassDesc> hierarchy) {
		this.classFile = classFile;
		this.hierarchy = hierarchy;
		this.options = options;
		this.version = version;
		this.aiContext = aiContext;
		this.context = aiContext;
		this.entry = this;
		this.module = null;
		this.classes = new java.util.LinkedHashMap<>();
		this.innerClasses = new java.util.HashMap<>();
		this.files = new ArrayList<>();
		rootWriters.put(aiContext, this);
	}

	private BytecodeWriter(BytecodeWriter entry, leekscript.compiler.bloc.Module module, ClassContext root) {
		this.classFile = entry.classFile;
		this.hierarchy = entry.hierarchy;
		this.options = entry.options;
		this.version = entry.version;
		this.aiContext = root;
		this.context = root;
		this.entry = entry;
		this.module = module;
		this.classes = entry.classes;
		this.innerClasses = entry.innerClasses;
		this.files = entry.files;
	}

	public ClassContext context() {
		return context;
	}

	/** Le bloc de la méthode de classe en cours (JavaWriter.currentBlock). */
	public leekscript.compiler.bloc.AbstractLeekBlock currentBlock = null;

	public boolean inInstanceContext() {
		return currentBlock != null && !currentBlock.isInStaticMethod();
	}

	// Classes écrites à côté de celle de l'IA (classes utilisateur, anonymes), leur hiérarchie pour
	// les stack maps, et les attributs InnerClasses / NestMembers de chaque classe englobante
	private final java.util.LinkedHashMap<String, byte[]> classes;
	private final Map<ClassDesc, ClassDesc> hierarchy;
	private final java.lang.classfile.ClassFile classFile;
	private final java.util.HashMap<ClassDesc, ArrayList<java.lang.classfile.attribute.InnerClassInfo>> innerClasses;
	private final ArrayList<ClassDesc> nestMembers = new ArrayList<>();
	private int anonymousCount = 0;

	public Map<String, byte[]> getClasses() {
		return classes;
	}

	public void addClass(ClassDesc desc, byte[] bytes) {
		classes.put(desc.displayName(), bytes);
	}

	/** Le talon de la classe de l'IA (type du paramètre d'instance englobante des classes internes). */
	public Class<?> aiStub() {
		var stub = entry.stubs.get(aiContext.desc.displayName());
		if (stub == null) throw new Unsupported("talon de l'IA");
		return stub;
	}

	public java.lang.classfile.ClassFile classFile() {
		return classFile;
	}

	/** Une classe interne de l'IA : sa hiérarchie, et sa place dans le nid et dans les InnerClasses de `outer`. */
	public void registerInnerClass(ClassDesc desc, ClassDesc superDesc, ClassDesc outer, String simpleName, int flags) {
		hierarchy.put(desc, superDesc);
		nestMembers.add(desc);
		var info = java.lang.classfile.attribute.InnerClassInfo.of(desc, simpleName == null ? java.util.Optional.empty() : java.util.Optional.of(outer),
			java.util.Optional.ofNullable(simpleName), flags);
		innerClasses.computeIfAbsent(outer, k -> new ArrayList<>()).add(info);
		innerClasses.computeIfAbsent(desc, k -> new ArrayList<>()).add(info);
	}

	/**
	 * Les FunctionLeekValue sans capture de la classe racine (enveloppes des méthodes de classe, valeurs
	 * des fonctions) : chacune est un cas du `run` d'une classe `<racine>$Fn<k>` partagée, choisi par son
	 * numéro, plutôt qu'une classe anonyme à elle (cf SharedFunctions pour le découpage en groupes).
	 */
	private final leekscript.compiler.SharedFunctions<Runnable> sharedFunctions = new leekscript.compiler.SharedFunctions<>();
	private final ArrayList<ClassDesc> sharedFunctionClasses = new ArrayList<>();
	/** Les classes partagées sont écrites : plus de valeur fonction partagée après. */
	private boolean sharedFunctionsWritten = false;

	/** Les paramètres de `FunctionLeekValue.run(ai, thiz, values)`. */
	private static final List<Class<?>> RUN_PARAMETERS = List.of(leekscript.runner.AI.class, Object.class, Object[].class);

	/**
	 * Une FunctionLeekValue `(count, name)` dont `run(ai, thiz, values)` est `body`, qui ne lit que ses
	 * paramètres : un cas d'une classe partagée de la classe racine (`cost` estime sa taille en octets de
	 * bytecode, cf SharedFunctions). JavaWriter partage les mêmes valeurs : hors de la classe racine, ou
	 * après l'écriture des classes partagées, le backend renonce (le programme passe par javac).
	 */
	public JExpr functionValue(int count, String name, int cost, Runnable body) {
		if (context != aiContext || sharedFunctionsWritten) throw new Unsupported("valeur fonction partagée hors de la classe racine");
		var slot = sharedFunctions.add(cost, body);
		if (slot.group() == sharedFunctionClasses.size()) {
			var desc = ClassDesc.of(aiContext.desc.displayName() + "$" + leekscript.compiler.SharedFunctions.className(slot.group()));
			sharedFunctionClasses.add(desc);
			registerInnerClass(desc, JTypes.desc(leekscript.runner.values.FunctionLeekValue.class), aiContext.desc,
				leekscript.compiler.SharedFunctions.className(slot.group()), java.lang.classfile.ClassFile.ACC_FINAL);
		}
		return new JExpr.NewInner(sharedFunctionClasses.get(slot.group()), List.of(int.class, String.class, int.class), List.of(JExpr.of(count), JExpr.of(name), JExpr.of(slot.id())), leekscript.runner.values.FunctionLeekValue.class);
	}

	/** Une FunctionLeekValue `(count, name)` dans sa propre classe anonyme, dont `run(ai, thiz, values)` est `body`. */
	public JExpr anonymousFunctionValue(int count, String name, Runnable body) {
		return anonymous(leekscript.runner.values.FunctionLeekValue.class, List.of(JExpr.of(count), JExpr.of(name)),
			List.of(new AnonymousMethod("run", java.lang.classfile.ClassFile.ACC_PUBLIC | java.lang.classfile.ClassFile.ACC_VARARGS, RUN_PARAMETERS, Object.class, body)));
	}

	/**
	 * Écrit les classes partagées de functionValue, juste après le constructeur de la classe racine (qui
	 * crée les dernières valeurs fonction) : avant les tables qui se remplissent en écrivant du code
	 * (constantes en cache de <clinit>, accesseurs, enveloppes génériques, `$link`).
	 */
	public void writeSharedFunctions() {
		sharedFunctionsWritten = true;
		var superclass = leekscript.runner.values.FunctionLeekValue.class;
		var superDesc = JTypes.desc(superclass);
		var groups = sharedFunctions.take();
		for (int k = 0; k < groups.size(); k++) {
			var group = groups.get(k);
			var desc = sharedFunctionClasses.get(k);
			var shared = new ClassContext(desc, superclass, superclass, aiContext);
			shared.captures = new java.util.LinkedHashMap<>();
			var bytes = classFile.build(desc, clb -> inClass(shared, clb, () -> {
				clb.withFlags(java.lang.classfile.ClassFile.ACC_SUPER | java.lang.classfile.ClassFile.ACC_FINAL);
				clb.withSuperclass(superDesc);
				clb.withField("this$0", aiContext.desc, java.lang.classfile.ClassFile.ACC_FINAL | java.lang.classfile.ClassFile.ACC_SYNTHETIC);
				clb.withField("id", ConstantDescs.CD_int, java.lang.classfile.ClassFile.ACC_PRIVATE | java.lang.classfile.ClassFile.ACC_FINAL);
				writeMethod("run", java.lang.classfile.ClassFile.ACC_PUBLIC | java.lang.classfile.ClassFile.ACC_VARARGS, RUN_PARAMETERS, Object.class, () -> {
					var cases = new ArrayList<SwitchCase>();
					for (int i = 0; i < group.size(); i++) cases.add(SwitchCase.of(i, newLabel()));
					var otherwise = newLabel();
					cb.aload(0);
					cb.getfield(desc, "id", ConstantDescs.CD_int);
					intSwitch(cases, otherwise);
					for (int i = 0; i < group.size(); i++) {
						bind(cases.get(i).target());
						group.get(i).run();
						if (method.alive) throw new Unsupported("fin d'une fonction partagée atteignable");
					}
					bind(otherwise);
					emitReturn(JExpr.nul(), Object.class);
				});
				if (!shared.captures.isEmpty()) throw new Unsupported("capture dans une fonction partagée");
				clb.withMethodBody(ConstantDescs.INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void, aiContext.desc, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_int), 0, code -> {
					code.aload(0);
					code.aload(1);
					code.putfield(desc, "this$0", aiContext.desc);
					code.aload(0);
					code.iload(4);
					code.putfield(desc, "id", ConstantDescs.CD_int);
					code.aload(0);
					code.iload(2);
					code.aload(3);
					code.invokespecial(superDesc, ConstantDescs.INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_String));
					code.return_();
				});
				finishClass(clb, desc);
			}));
			classes.put(desc.displayName(), bytes);
		}
	}

	/** Les attributs de nid et de classes internes de la classe `desc`, à la fin de son écriture. */
	public void finishClass(java.lang.classfile.ClassBuilder builder, ClassDesc desc) {
		var inner = innerClasses.get(desc);
		if (inner != null) builder.with(java.lang.classfile.attribute.InnerClassesAttribute.of(inner));
		if (desc.equals(aiContext.desc)) {
			// Classe racine : ses lignes et celles de ses classes internes sont toutes posées
			lineTable = new LineTable(lines, files, nextLine);
			var description = lineTable.description;
			builder.withMethodBody(leekscript.runner.SourceLines.METHOD, MethodTypeDesc.of(ConstantDescs.CD_String), java.lang.classfile.ClassFile.ACC_PUBLIC | java.lang.classfile.ClassFile.ACC_STATIC | java.lang.classfile.ClassFile.ACC_SYNTHETIC, code -> {
				code.loadConstant(description);
				code.areturn();
			});
			if (!nestMembers.isEmpty()) {
				var members = new ArrayList<java.lang.constant.ClassDesc>(nestMembers);
				builder.with(java.lang.classfile.attribute.NestMembersAttribute.ofSymbols(members));
			}
		} else {
			builder.with(java.lang.classfile.attribute.NestHostAttribute.of(aiContext.desc));
		}
	}

	/** Un type générique à un paramètre, tel que javac le suit : `raw<arg>`. */
	public record GType(Class<?> raw, GType arg) {}

	private static final java.util.Set<Class<?>> GENERIC_CLASSES = java.util.Set.of(leekscript.runner.values.Box.class, leekscript.runner.Wrapper.class, leekscript.runner.values.FunctionLeekValue.class);

	/** Le type générique d'un nom écrit par JavaWriter (`FunctionLeekValue<String>`), null hors des classes suivies. */
	public GType genericNamed(String name) {
		int lt = name.indexOf('<');
		if (lt < 0) return null;
		if (!name.endsWith(">")) return null;
		var inner = name.substring(lt + 1, name.length() - 1).trim();
		if (inner.contains(",")) return null;
		var raw = runtimeType(name.substring(0, lt));
		if (!GENERIC_CLASSES.contains(raw)) return null;
		var innerGeneric = genericNamed(inner);
		return new GType(raw, innerGeneric != null ? innerGeneric : new GType(typeNamed(inner), null));
	}

	/** `Box<T>` / `Wrapper<T>` d'une variable capturée dont T s'écrit `elementJavaName`. */
	public GType boxGeneric(Class<?> box, String elementJavaName) {
		var element = genericNamed(elementJavaName);
		return new GType(box, element != null ? element : new GType(typeNamed(elementJavaName), null));
	}

	/** Le type générique statique d'une expression, quand javac le connaît mieux que son effacement. */
	public GType genericOf(JExpr e) {
		if (e == null) return null;
		return switch (e) {
			case JExpr.Read r -> r.var().generic();
			case JExpr.Assign a -> a.var().generic();
			case JExpr.Cast c -> c.generic();
			case JExpr.Call c -> {
				var g = genericOf(c.receiver());
				yield g != null && g.arg() != null && returnsClassTypeVariable(resolve(c)) ? g.arg() : null;
			}
			default -> null;
		};
	}

	/** `(T) e` vers le type Java d'un type LeekScript, générique compris (`(FunctionLeekValue<String>) e`). */
	public JExpr castTo(Type type, JExpr e) {
		var name = type.getJavaPrimitiveName(version);
		GType generic;
		try {
			generic = genericNamed(name);
		} catch (Unsupported u) {
			generic = null; // argument de type que le backend ne connaît pas : le cast effacé, comme avant
		}
		return new JExpr.Cast(typeNamed(name), e, generic);
	}

	private static boolean returnsClassTypeVariable(Resolver.Resolved r) {
		return r.executable() instanceof Method m && m.getGenericReturnType() instanceof java.lang.reflect.TypeVariable<?> tv && tv.getGenericDeclaration() instanceof Class<?>;
	}

	/** Une méthode d'une classe anonyme. */
	public record AnonymousMethod(String name, int flags, List<Class<?>> parameters, Class<?> returnType, Runnable body) {}

	/**
	 * `new S(superArgs) { méthodes }` : la classe anonyme, interne à la classe en cours, est écrite à
	 * part ; rend l'expression qui l'instancie (typée S). Son constructeur reçoit l'instance
	 * englobante (`this$0`) puis les paramètres du constructeur de S choisi par les arguments.
	 */
	public JExpr anonymous(Class<?> superclass, List<JExpr> superArgs, List<AnonymousMethod> methods) {
		var superCtor = Resolver.constructor(superclass, argTypesOf(superArgs));
		var superParams = List.of(superCtor.parameters());
		var outer = context;
		var desc = ClassDesc.of(aiContext.desc.displayName() + "$" + (++anonymousCount));
		var superDesc = JTypes.desc(superclass);
		registerInnerClass(desc, superDesc, outer.desc, null, 0);
		var enclosingName = method.name;
		var enclosingType = method.type;
		var anonymous = new ClassContext(desc, superclass, superclass, outer);
		anonymous.captures = new java.util.LinkedHashMap<>();
		var bytes = classFile.build(desc, clb -> inClass(anonymous, clb, () -> {
			clb.withFlags(java.lang.classfile.ClassFile.ACC_SUPER);
			clb.withSuperclass(superDesc);
			clb.withField("this$0", outer.desc, java.lang.classfile.ClassFile.ACC_FINAL | java.lang.classfile.ClassFile.ACC_SYNTHETIC);
			// Les méthodes d'abord : elles disent quelles locales englobantes la classe capture
			for (var m : methods) writeMethod(m.name(), m.flags(), m.parameters(), m.returnType(), m.body());
			var captures = new ArrayList<>(anonymous.captures.values());
			var ctorParams = new ClassDesc[1 + superParams.size() + captures.size()];
			ctorParams[0] = outer.desc;
			for (int i = 0; i < superParams.size(); i++) ctorParams[i + 1] = JTypes.desc(superParams.get(i));
			for (int i = 0; i < captures.size(); i++) ctorParams[1 + superParams.size() + i] = JTypes.desc(captures.get(i).type());
			clb.withMethodBody(ConstantDescs.INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void, ctorParams), 0, code -> {
				code.aload(0);
				code.aload(1);
				code.putfield(desc, "this$0", outer.desc);
				int slot = 2;
				var superDescs = new ClassDesc[superParams.size()];
				for (int i = 0; i < superParams.size(); i++) {
					superDescs[i] = JTypes.desc(superParams.get(i));
					slot += kind(superParams.get(i)).slotSize();
				}
				// Les champs des locales capturées, avant super() comme javac
				for (var capture : captures) {
					var k = kind(capture.type());
					code.aload(0);
					code.loadLocal(k, slot);
					code.putfield(desc, capture.name(), JTypes.desc(capture.type()));
					slot += k.slotSize();
				}
				code.aload(0);
				slot = 2;
				for (int i = 0; i < superParams.size(); i++) {
					var k = kind(superParams.get(i));
					code.loadLocal(k, slot);
					slot += k.slotSize();
				}
				code.invokespecial(superDesc, ConstantDescs.INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void, superDescs));
				code.return_();
			});
			if (enclosingName != null) {
				clb.with(java.lang.classfile.attribute.EnclosingMethodAttribute.of(outer.desc, java.util.Optional.of(enclosingName), java.util.Optional.of(enclosingType)));
			}
			finishClass(clb, desc);
		}));
		classes.put(desc.displayName(), bytes);
		// L'instanciation passe aussi les locales capturées (lues dans la méthode englobante, qui peut à son tour les capturer)
		var parameters = new ArrayList<Class<?>>(superParams);
		var args = new ArrayList<JExpr>(superArgs);
		for (var capture : anonymous.captures.entrySet()) {
			parameters.add(capture.getValue().type());
			args.add(new JExpr.Read(capture.getKey()));
		}
		return new JExpr.NewInner(desc, parameters, args, superclass);
	}

	private List<Class<?>> argTypesOf(List<JExpr> args) {
		var r = new ArrayList<Class<?>>(args.size());
		for (var a : args) r.add(typeOf(a));
		return r;
	}

	/** Écrit `body` dans la classe `inner` (une méthode en cours est mise de côté puis reprise). */
	public void inClass(ClassContext inner, java.lang.classfile.ClassBuilder builder, Runnable body) {
		var savedContext = context;
		var savedMethod = method;
		var savedCb = cb;
		inner.builder = builder;
		context = inner;
		method = new MethodState();
		try {
			body.run();
		} finally {
			context = savedContext;
			method = savedMethod;
			cb = savedCb;
		}
	}

	public boolean isOperationsEnabled() {
		return options.enableOperations();
	}

	public void setClassBuilder(java.lang.classfile.ClassBuilder classBuilder) {
		context.builder = classBuilder;
		for (var field : context.pendingFields) field.accept(classBuilder);
		context.pendingFields.clear();
	}

	/**
	 * Écrit une méthode d'instance de la classe générée : `body` émet son code (les paramètres
	 * occupent les emplacements qui suivent `this`). Une fin de méthode atteignable lève
	 * Unsupported, comme javac refuserait une méthode sans return.
	 */
	public void writeMethod(String name, int flags, List<Class<?>> parameters, Class<?> returnType, Runnable body) {
		writeMethod(name, flags, parameters, returnType, List.of(), body);
	}

	/** Idem, avec des annotations visibles à l'exécution (`@Private`, `@Protected` des méthodes de classe). */
	public void writeMethod(String name, int flags, List<Class<?>> parameters, Class<?> returnType, List<Class<?>> annotations, Runnable body) {
		var descs = new ClassDesc[parameters.size()];
		int slot = 1;
		for (int i = 0; i < descs.length; i++) {
			descs[i] = JTypes.desc(parameters.get(i));
			slot += kind(parameters.get(i)).slotSize();
		}
		int firstSlot = slot;
		var methodType = MethodTypeDesc.of(JTypes.desc(returnType), descs);
		var invoked = new boolean[1];
		var recorded = new ArrayList<java.lang.classfile.CodeElement>();
		java.util.function.Consumer<java.lang.classfile.CodeBuilder> emit = code -> {
			var saved = method;
			var savedCb = cb;
			method = new MethodState();
			try {
				begin(code, firstSlot, returnType);
				method.name = name;
				method.type = methodType;
				body.run();
				if (method.alive) {
					if (returnType != void.class) throw new Unsupported("fin de " + name + " atteignable");
					code.return_();
				}
			} finally {
				method = saved;
				cb = savedCb;
			}
		};
		java.util.function.Consumer<java.lang.classfile.CodeBuilder> handler = code -> {
			// L'API Class-File rappelle le corps quand un saut dépasse ±32 Ko (FIX_SHORT_JUMPS), alors que son
			// émission n'est pas rejouable (classes anonymes, champs, lignes déjà posés) : la compilation reprend
			// en enregistrant les corps (cf LongJumps), et le second appel rejoue celui-ci
			if (invoked[0]) {
				if (!entry.recordBodies) throw new LongJumps();
				replay(code, recorded);
				return;
			}
			invoked[0] = true;
			if (entry.recordBodies) {
				code.transforming((b, e) -> {
					recorded.add(e);
					b.with(e);
				}, emit);
			} else {
				emit.accept(code);
			}
		};
		if (annotations.isEmpty()) {
			context.builder.withMethodBody(name, methodType, flags, handler);
		} else {
			context.builder.withMethod(name, methodType, flags, mb -> {
				var list = new ArrayList<java.lang.classfile.Annotation>();
				for (var a : annotations) list.add(java.lang.classfile.Annotation.of(JTypes.desc(a)));
				mb.with(java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute.of(list));
				mb.withCode(handler);
			});
		}
	}

	/** Emplacement du paramètre `index` (0 = premier après this) d'une méthode de paramètres `parameters`. */
	public static int parameterSlot(List<Class<?>> parameters, int index) {
		int slot = 1;
		for (int i = 0; i < index; i++) slot += kind(parameters.get(i)).slotSize();
		return slot;
	}

	/** Une variable LeekScript lue directement dans un emplacement existant (paramètre). */
	public LocalVar alias(Object declaration, int slot, Class<?> type, String name) {
		return alias(declaration, slot, type, name, null);
	}

	public LocalVar alias(Object declaration, int slot, Class<?> type, String name, GType generic) {
		var v = new LocalVar(slot, type, name, method, generic);
		locals.put(declaration, v);
		// Un paramètre est déjà écrit
		if (declaration instanceof LeekVariableDeclarationInstruction d && d.isCapturedByValue()) finalLocals.put(v, true);
		return v;
	}

	/** Repère de ligne sans ligne LeekScript : le code qui suit n'est rattaché à aucune (cadre ignoré). */
	public void noLine() {
		method.unmappedLine = nextLine++;
		cb.lineNumber(method.unmappedLine);
		method.currentLine = method.unmappedLine;
	}

	/**
	 * La position d'un appel de fonction (JavaWriter.addPosition) : sur une ligne sans repère (noLine),
	 * l'appel écrit en dernier, donc le plus extérieur, lui donne sa ligne LeekScript ; ailleurs, rien.
	 */
	public void position(Location location) {
		if (method.unmappedLine == 0 || location == null || location.getFile() == null) return;
		lines.put(method.unmappedLine, new LineMapping(location.getStartLine(), fileIndex(location.getFile())));
	}

	private int fileIndex(AIFile file) {
		int index = files.indexOf(file);
		if (index < 0) {
			index = files.size();
			files.add(file);
		}
		return index;
	}

	/** Début d'une méthode : `firstSlot` = premier emplacement libre après this et les paramètres. */
	public void begin(CodeBuilder cb, int firstSlot, Class<?> returnType) {
		this.cb = cb;
		method.returnType = returnType;
		method.alive = true;
		method.nextSlot = firstSlot;
		method.scopes.clear();
		method.loops.clear();
		method.unmappedLine = 0;
	}

	public CodeBuilder code() {
		return cb;
	}

	public Class<?> returnType() {
		return method.returnType;
	}

	public boolean isAlive() {
		return method.alive;
	}

	public Label newLabel() {
		return cb.newLabel();
	}

	/** Pose une étiquette d'instruction : le code qui la suit redevient atteignable. */
	public void bind(Label label) {
		cb.labelBinding(label);
		method.alive = true;
	}

	/**
	 * `try { <body> } catch (RuntimeException e) { <handler> }` : le gestionnaire reçoit la locale `e` ; le
	 * code qui suit est atteint si le corps se termine normalement (le gestionnaire, lui, doit sortir).
	 */
	public void tryCatchRuntime(Runnable body, java.util.function.Consumer<LocalVar> handler) {
		var start = newLabel();
		var end = newLabel();
		var catcher = newLabel();
		var after = newLabel();
		bind(start);
		body.run();
		boolean continues = isAlive();
		bind(end);
		if (continues) goto_(after);
		bind(catcher);
		var e = declare(new Object(), RuntimeException.class, "e");
		cb.astore(e.slot());
		handler.accept(e);
		cb.exceptionCatch(start, end, catcher, JTypes.desc(RuntimeException.class));
		if (continues) bind(after);
	}

	public void goto_(Label label) {
		cb.goto_(label);
		method.jumped(label);
		method.alive = false;
	}

	/** Un goto vers `label` a-t-il été émis dans la méthode ? (un `break` vers la fin d'un switch) */
	public boolean jumpedTo(Label label) {
		return method.jumped != null && method.jumped.contains(label);
	}

	/**
	 * `switch` Java sur l'int en haut de pile, comme javac (Gen.handleSwitch) : tableswitch si son
	 * coût estimé ne dépasse pas celui d'un lookupswitch, lookupswitch sinon (et sans aucun cas).
	 */
	public void intSwitch(List<SwitchCase> cases, Label defaultTarget) {
		int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
		for (var c : cases) {
			lo = Math.min(lo, c.caseValue());
			hi = Math.max(hi, c.caseValue());
		}
		long n = cases.size();
		long tableCost = 4 + ((long) hi - lo + 1) + 3 * 3;
		long lookupCost = 3 + 2 * n + 3 * n;
		if (n > 0 && tableCost <= lookupCost) {
			cb.tableswitch(lo, hi, defaultTarget, cases);
		} else {
			var sorted = new ArrayList<>(cases);
			sorted.sort(java.util.Comparator.comparingInt(SwitchCase::caseValue));
			cb.lookupswitch(defaultTarget, sorted);
		}
		method.alive = false;
	}

	/** Un cas Java d'un switch sur chaîne (`case "a":`, `label` null pour `default:`, qui compte dans les positions) et son entrée. */
	public record StringCase(String label, Label target) {}

	/**
	 * `switch (selector)` sur une chaîne non nulle, désucré comme javac (Lower.visitStringSwitch) :
	 * `final String s$ = selector; int tmp$ = -1;`, un switch sur `s$.hashCode()` dont chaque groupe
	 * teste ses chaînes par `equals` (la dernière d'abord) et range la position du cas dans `tmp$`,
	 * puis un switch sur `tmp$`. `defaultTarget` : la cible sans `default:`.
	 */
	public void stringSwitch(JExpr selector, List<StringCase> cases, Label defaultTarget) {
		var s = declare(new Object(), String.class, "s$");
		emitStatement(new JExpr.Assign(s, selector));
		var tmp = declare(new Object(), int.class, "tmp$");
		emitStatement(new JExpr.Assign(tmp, JExpr.of(-1)));
		var buckets = new java.util.LinkedHashMap<Integer, List<Integer>>();
		for (int i = 0; i < cases.size(); i++) {
			if (cases.get(i).label() != null) buckets.computeIfAbsent(cases.get(i).label().hashCode(), k -> new ArrayList<>()).add(i);
		}
		emitValue(new JExpr.Call(new JExpr.Read(s), "hashCode", List.of()));
		var mapped = newLabel();
		var hashes = new ArrayList<SwitchCase>();
		for (var hash : buckets.keySet()) hashes.add(SwitchCase.of(hash, newLabel()));
		intSwitch(hashes, mapped);
		int b = 0;
		for (var positions : buckets.values()) {
			bind(hashes.get(b++).target());
			for (int k = positions.size() - 1; k >= 0; k--) {
				int position = positions.get(k);
				var next = k == 0 ? mapped : newLabel();
				jump(new JExpr.Call(new JExpr.Read(s), "equals", List.of(JExpr.of(cases.get(position).label()))), false, next);
				emitStatement(new JExpr.Assign(tmp, JExpr.of(position)));
				// javac retire le goto vers l'instruction qui le suit (Code.resolve)
				if (k > 0 || b < hashes.size()) goto_(mapped);
				if (k > 0) bind(next);
			}
		}
		bind(mapped);
		emitValue(new JExpr.Read(tmp));
		var positions = new ArrayList<SwitchCase>();
		Label otherwise = defaultTarget;
		for (int i = 0; i < cases.size(); i++) {
			if (cases.get(i).label() == null) otherwise = cases.get(i).target();
			else positions.add(SwitchCase.of(i, cases.get(i).target()));
		}
		intSwitch(positions, otherwise);
	}

	/** `ops(n);` de JavaWriter.addCounter. */
	public void counter(int count) {
		if (isOperationsEnabled()) emitStatement(JExpr.call("ops", JExpr.of(count)));
	}

	/** Comptage par groupe (cf leekscript.compiler.OpsGroups) : l'état de l'écriture en cours. */
	public final OpsGroups.State opsState = new OpsGroups.State();

	/** Comptage par groupe pour ce writer (ops activées et coupe-circuit levé). */
	public boolean groupsOps() {
		return isOperationsEnabled() && OpsGroups.enabled();
	}

	/**
	 * Garde-fou du comptage par groupe : une expression que l'analyse dit muette (Expression.isSilent) doit
	 * s'écrire en code qui ne peut ni lever, ni écrire hors des variables locales, ni appeler quoi que ce soit.
	 */
	public void checkSilent(Expression source, JExpr e) {
		if (!isSilentCode(e)) throw new OpsGroups.Mismatch("Expression dite muette mais pas son code : " + source + " → " + e);
	}

	private boolean isSilentCode(JExpr e) {
		return switch (e) {
			case JExpr.Lit l -> true;
			// `∞`, `-∞` (cf LeekNumber.toBytecode)
			case JExpr.GetStatic g -> g.owner() == Double.class;
			case JExpr.Read r -> r.var() instanceof LocalVar;
			// Sur des primitifs (un Long déballé peut être null), sauf == et != qui comparent aussi des références
			case JExpr.Binary b -> isSilentCode(b.left()) && isSilentCode(b.right()) && (b.op().equals("==") || b.op().equals("!=") || typeOf(b.left()).isPrimitive() && typeOf(b.right()).isPrimitive()) && !mayDivideByZero(b.op(), typeOf(b.left()), b.right());
			case JExpr.Unary u -> isSilentCode(u.expr()) && typeOf(u.expr()).isPrimitive();
			case JExpr.Assign a -> a.var() instanceof LocalVar && isSilentCode(a.value()) && isSilentStore(a.var().type(), typeOf(a.value()));
			case JExpr.Compound c -> c.var() instanceof LocalVar && c.var().type().isPrimitive() && isSilentCode(c.value()) && typeOf(c.value()).isPrimitive() && !mayDivideByZero(c.op(), c.var().type(), c.value());
			case JExpr.Inc i -> i.var() instanceof LocalVar && i.var().type().isPrimitive();
			case JExpr.Cast c -> isSilentCode(c.expr()) && (c.type().isPrimitive() ? typeOf(c.expr()).isPrimitive() : c.type().isAssignableFrom(typeOf(c.expr())));
			case JExpr.StaticCall c -> (c.owner() == Long.class || c.owner() == Double.class || c.owner() == Boolean.class) && c.name().equals("valueOf") && c.args().size() == 1 && isSilentCode(c.args().get(0));
			default -> false;
		};
	}

	/** Ranger une valeur de type `value` dans une variable de type `target` sans conversion qui puisse lever (déballage, checkcast). */
	private static boolean isSilentStore(Class<?> target, Class<?> value) {
		if (target.isPrimitive()) return value.isPrimitive();
		if (!value.isPrimitive()) return target.isAssignableFrom(value);
		return target == Object.class || target == Number.class || target == JTypes.box(value);
	}

	/** Division ou modulo entier par autre chose qu'une constante non nulle : ArithmeticException possible. */
	private boolean mayDivideByZero(String op, Class<?> left, JExpr right) {
		if (!op.equals("/") && !op.equals("%")) return false;
		// Un opérande réel : l'opération se fait en réels (promotion), sans exception
		var promoted = JTypes.promote(left, typeOf(right));
		if (promoted != long.class && promoted != int.class) return false;
		return !(right instanceof JExpr.Lit l && l.value() instanceof Number n && n.longValue() != 0);
	}

	/** JavaWriter.writeOpsGroup : `if (!opsGroup(total)) { ops(c1); … }`, chaque rejeu à la ligne de son instruction. */
	public void opsGroup(List<OpsGroups.Count> counts, Location next) {
		// Les lignes du code autour restent celles d'avant les groupes : une ligne en attente (`ops(1)` d'entrée
		// d'un corps) prend celle de l'instruction `next`, qui la prenait sans le groupe (aucune en fin de bloc),
		// jamais celle d'un rejeu ; et la ligne courante revient après lui
		if (method.pendingLine != 0) line(next);
		int saved = method.currentLine, unmapped = method.unmappedLine;
		endLine();
		Label skip = null;
		if (counts.size() > 1) {
			skip = newLabel();
			jump(JExpr.call("opsGroup", JExpr.of(OpsGroups.total(counts))), true, skip);
		}
		for (var count : counts) {
			if (count.lineSlot() != 0) {
				cb.lineNumber(count.lineSlot());
				method.unmappedLine = 0;
			} else if (count.location() != null && count.location().getFile() != null) line(count.location());
			else noLine();
			emitStatement(JExpr.call("ops", JExpr.of(count.cost())));
		}
		if (skip != null) bind(skip);
		// (sans repère avant lui, le code n'avait aucune ligne : un repère neuf, sans ligne LeekScript)
		int restored = saved != 0 ? saved : nextLine++;
		cb.lineNumber(restored);
		method.currentLine = restored;
		method.unmappedLine = unmapped;
	}

	/**
	 * Un repère réservé, sans ligne LeekScript tant que {@link #mapLikeCurrent} ne lui donne pas celle du code
	 * en cours : celle que prenait le comptage de l'incrément d'un `for`, écrit après le corps (cf ForBlock).
	 */
	public int reserveLine() {
		return nextLine++;
	}

	/** Le repère réservé prend la ligne LeekScript du code en cours (aucune s'il n'en a pas). */
	public void mapLikeCurrent(int reserved) {
		var mapping = lines.get(method.currentLine);
		if (mapping != null && method.pendingLine != method.currentLine) lines.put(reserved, mapping);
	}

	/** Les numéros de ligne de la classe racine, connus une fois écrite (cf finishClass). */
	LineTable lineTable() {
		return lineTable;
	}

	public List<AIFile> getFiles() {
		return files;
	}

	/** Inscrit un fichier dans la table du programme (ses lignes s'y rapportent par son rang). */
	public void addFile(AIFile file) {
		fileIndex(file);
	}

	// Valeurs fonction à déclarer avant d'écrire les classes (cf Retry)
	private java.util.Set<leekscript.compiler.bloc.FunctionBlock> predeclaredFunctionValues = java.util.Set.of();

	public void setPredeclaredFunctionValues(java.util.Set<leekscript.compiler.bloc.FunctionBlock> functions) {
		entry.predeclaredFunctionValues = functions;
	}

	public java.util.Set<leekscript.compiler.bloc.FunctionBlock> getPredeclaredFunctionValues() {
		return entry.predeclaredFunctionValues;
	}

	/** Enregistre l'enveloppe générique des versions d'une fonction système et rend son nom de clé, comme JavaWriter. */
	public String genericFunction(List<leekscript.runner.CallableVersion> versions, boolean strictNull) {
		String key = leekscript.runner.CallableVersion.genericKey(versions);
		if (strictNull && versions.stream().anyMatch(GenericFunctions::convertsNumberArgument)) {
			key += "_strict";
			strictGenericFunctions.add(key);
		}
		// Invariant : une clé, un jeu de versions (sinon JavaWriter garderait le dernier, dans son ordre à lui)
		var previous = genericFunctions.put(key, versions);
		if (previous != null && !previous.equals(versions)) throw new Unsupported("enveloppes génériques en conflit");
		return key;
	}

	public java.util.Map<String, List<leekscript.runner.CallableVersion>> getGenericFunctions() {
		return genericFunctions;
	}

	// Méthodes d'aiguillage des appels de méthode de bibliothèque sur un receveur non typé (cf StandardDispatch)
	private final java.util.TreeMap<String, leekscript.compiler.StandardDispatch.Dispatch> dispatchFunctions = new java.util.TreeMap<>();

	/** L'appel de la méthode d'aiguillage `dispatch` (receveur, classe appelante, arguments), qu'il enregistre. */
	public JExpr dispatchFunction(leekscript.compiler.StandardDispatch.Dispatch dispatch, List<JExpr> args) {
		dispatchFunctions.put(dispatch.methodName(), dispatch);
		return new JExpr.Self(dispatch.methodName(), DispatchFunctions.parameters(dispatch), Object.class, args);
	}

	public java.util.Collection<leekscript.compiler.StandardDispatch.Dispatch> getDispatchFunctions() {
		return dispatchFunctions.values();
	}

	// Méthodes d'aiguillage des fonctions surchargées appelées avec une union de nombres (cf OverloadDispatch)
	private final java.util.TreeMap<String, leekscript.compiler.OverloadDispatch> overloadFunctions = new java.util.TreeMap<>();

	/** L'appel de la méthode d'aiguillage `dispatch` (arguments en Object), qu'il enregistre. */
	public JExpr overloadFunction(leekscript.compiler.OverloadDispatch dispatch, List<JExpr> args) {
		overloadFunctions.put(dispatch.methodName(), dispatch);
		return new JExpr.Self(dispatch.methodName(), dispatch.parameters(), primitiveClass(dispatch.returnType()), args);
	}

	public java.util.Collection<leekscript.compiler.OverloadDispatch> getOverloadFunctions() {
		return overloadFunctions.values();
	}

	// Lectures `o.x` d'un champ des classes de l'utilisateur sur un receveur non typé, par nom de champ (cf UserDispatch)
	private final java.util.TreeMap<String, List<leekscript.compiler.UserDispatch.FieldBranch>> fieldFunctions = new java.util.TreeMap<>();

	/** L'appel de la méthode de lecture `o.name` (receveur, classe appelante), qu'il enregistre. */
	public JExpr fieldFunction(String name, List<leekscript.compiler.UserDispatch.FieldBranch> branches, JExpr receiver, JExpr fromClass) {
		fieldFunctions.put(name, branches);
		return new JExpr.Self(leekscript.compiler.UserDispatch.fieldMethodName(name), List.of(Object.class, leekscript.runner.values.ClassLeekValue.class), Object.class, List.of(receiver, fromClass));
	}

	public java.util.Map<String, List<leekscript.compiler.UserDispatch.FieldBranch>> getFieldFunctions() {
		return fieldFunctions;
	}

	public boolean isStrictGenericFunction(String key) {
		return strictGenericFunctions.contains(key);
	}

	// ---- Portées et variables locales ----

	public void openScope() {
		method.scopes.add(method.nextSlot);
	}

	public void closeScope() {
		method.nextSlot = method.scopes.remove(method.scopes.size() - 1);
	}

	public LocalVar declare(Object declaration, Class<?> type, String name) {
		return declare(declaration, type, name, null);
	}

	/** Une locale de type générique (`Box<T>`, `Wrapper<T>`, `FunctionLeekValue<T>`) : `generic` le décrit. */
	public LocalVar declare(Object declaration, Class<?> type, String name, GType generic) {
		if (type == void.class || JTypes.isNull(type)) throw new Unsupported("variable de type " + type);
		var v = new LocalVar(method.nextSlot, type, name, method, generic);
		method.nextSlot += TypeKind.from(JTypes.desc(type)).slotSize();
		locals.put(declaration, v);
		if (declaration instanceof LeekVariableDeclarationInstruction d && d.isCapturedByValue()) finalLocals.put(v, false);
		return v;
	}

	/** Déclare un champ d'instance de la classe en cours d'écriture. */
	public FieldVar field(String name, Class<?> type, int flags) {
		return field(name, type, flags, null);
	}

	/** Idem, avec ses annotations (`@Final`, `@Private`… des champs de classe utilisateur). */
	public FieldVar field(String name, Class<?> type, int flags, List<Class<?>> annotations) {
		return field(name, type, flags, annotations, null);
	}

	public FieldVar field(String name, Class<?> type, int flags, List<Class<?>> annotations, GType generic) {
		var f = new FieldVar(context, name, type, generic);
		if (context.fields.putIfAbsent(name, f) != null) throw new Unsupported("champ en double " + name);
		java.util.function.Consumer<java.lang.classfile.ClassBuilder> write;
		if (annotations == null || annotations.isEmpty()) {
			write = builder -> builder.withField(name, JTypes.desc(type), flags);
		} else {
			write = builder -> builder.withField(name, JTypes.desc(type), fb -> {
				fb.withFlags(flags);
				var list = new ArrayList<java.lang.classfile.Annotation>();
				for (var a : annotations) list.add(java.lang.classfile.Annotation.of(JTypes.desc(a)));
				fb.with(java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute.of(list));
			});
		}
		declareField(context, write);
		return f;
	}

	/** Pose un champ dans la classe `c`, ou à son ouverture si elle ne s'écrit pas encore. */
	private void declareField(ClassContext c, java.util.function.Consumer<java.lang.classfile.ClassBuilder> write) {
		if (built && c == aiContext) throw new Unsupported("champ d'une classe déjà écrite");
		if (c.builder != null) write.accept(c.builder);
		else c.pendingFields.add(write);
	}

	// Initialiseurs des champs (`T g_x = <défaut>;`), exécutés par le constructeur après super()
	private final ArrayList<JExpr> fieldInitializers = new ArrayList<>();

	public void initializeField(FieldVar field, JExpr value) {
		fieldInitializers.add(new JExpr.Assign(field, value));
	}


	// Valeurs fonction des fonctions utilisateur (`ufunction_<nom>`), créées à la première référence et
	// initialisées par le constructeur de l'IA (leur classe anonyme a l'IA pour classe englobante)
	private final java.util.LinkedHashMap<String, FieldVar> functionValues = new java.util.LinkedHashMap<>();
	private final ArrayList<java.util.function.Supplier<JExpr>> lazyInitializers = new ArrayList<>();
	private final ArrayList<FieldVar> lazyFields = new ArrayList<>();

	public FieldVar functionValue(String name, java.util.function.Supplier<JExpr> value) {
		var field = functionValues.get(name);
		if (field == null) {
			// Son initialiseur va dans le constructeur : déjà écrit, le champ resterait à null
			if (lazyInitializersTaken) throw new Unsupported("valeur fonction après le constructeur");
			field = new FieldVar(aiContext, name, leekscript.runner.values.FunctionLeekValue.class);
			aiContext.fields.put(name, field);
			int flags = memberFlags();
			declareField(aiContext, builder -> builder.withField(name, JTypes.desc(leekscript.runner.values.FunctionLeekValue.class), flags));
			functionValues.put(name, field);
			lazyFields.add(field);
			lazyInitializers.add(value);
		}
		return field;
	}

	/** Déclare d'avance les fonctions système en valeur du Java de cette classe racine (`<Classe>_<nom>`, cf GenericFunctions.functionValue). */
	public void predeclareSystemFunctionValues(java.util.Collection<leekscript.runner.LeekFunctions> functions) {
		for (var function : functions) {
			// Les enveloppes génériques qu'appelle la valeur, enregistrées avant toute écriture de la classe
			for (var group : leekscript.runner.CallableVersion.valueGroups(function.getVersions())) genericFunction(group, false);
			functionValue(GenericFunctions.valueField(function), () -> GenericFunctions.functionValue(this, function));
		}
	}

	/** Le champ d'une fonction système en valeur : déclaré d'avance depuis le Java s'il a été écrit, sinon ici. */
	public FieldVar systemFunctionValue(leekscript.runner.LeekFunctions function) {
		var field = functionValues.get(GenericFunctions.valueField(function));
		if (field != null) return field;
		predeclareSystemFunctionValues(java.util.List.of(function));
		return functionValues.get(GenericFunctions.valueField(function));
	}

	/**
	 * La valeur fonction de `function` (`ufunction_<nom>`), dans la classe de son module. Celle-ci
	 * déjà écrite ne peut plus recevoir le champ : la compilation reprend en le déclarant d'avance
	 * (cf {@link Retry}).
	 */
	public FieldVar functionValue(leekscript.compiler.bloc.FunctionBlock function, java.util.function.Function<BytecodeWriter, JExpr> value) {
		markBoxedReturnV1(function);
		var owner = writerOf(function.getModule());
		var name = "ufunction_" + function.getInternalName();
		var existing = owner.functionValues.get(name);
		if (existing != null) return existing;
		if (owner.built) throw new Retry(function);
		return owner.functionValue(name, () -> value.apply(owner));
	}

	/** Une valeur fonction demandée à une classe de module déjà écrite : la compilation reprend, la valeur déclarée d'avance. */
	public static final class Retry extends RuntimeException {
		public final transient leekscript.compiler.bloc.FunctionBlock function;

		Retry(leekscript.compiler.bloc.FunctionBlock function) {
			super("valeur fonction " + function.getName(), null, false, false);
			this.function = function;
		}
	}

	/** Dans le constructeur de la classe racine, après super() : les initialiseurs de ses champs, puis ceux des valeurs fonction. */
	public void emitFieldInitializers() {
		for (var initializer : fieldInitializers) emitStatement(initializer);
		for (var initializer : takeLazyInitializers()) emitStatement(initializer);
	}

	/** Les initialiseurs des valeurs fonction, à écrire dans le constructeur de l'IA (après les autres champs). */
	private List<JExpr> takeLazyInitializers() {
		var result = new ArrayList<JExpr>();
		// Une valeur fonction peut en référencer d'autres : la liste grandit pendant qu'on la parcourt
		for (int i = 0; i < lazyInitializers.size(); i++) result.add(new JExpr.Assign(lazyFields.get(i), lazyInitializers.get(i).get()));
		lazyInitializersTaken = true;
		return result;
	}

	private boolean lazyInitializersTaken = false;

	// Corps du constructeur de l'IA après les initialiseurs (defineClass_X()…)
	private final ArrayList<JExpr> constructorStatements = new ArrayList<>();

	public void addConstructorStatement(JExpr statement) {
		constructorStatements.add(statement);
	}

	public List<JExpr> getConstructorStatements() {
		return constructorStatements;
	}

	/** L'instance de la classe `c` (la classe en cours ou une classe qui l'englobe). */
	public JExpr instance(ClassContext c) {
		return c == context ? new JExpr.This() : new JExpr.Outer(c);
	}

	/** `u_X.this` : l'instance de la classe englobante de type `type`. */
	public JExpr thisOf(Class<?> type) {
		for (var c = context; c != null; c = c.outer) {
			if (c.type == type) return instance(c);
		}
		throw new Unsupported("pas d'instance englobante " + type.getSimpleName());
	}

	/**
	 * Un champ lu par son nom simple, comme Java le trouve : dans la classe en cours ou la plus
	 * interne qui l'englobe et l'a, champ déclaré par le backend ou hérité (public ou protégé).
	 */
	public Slot fieldNamed(String name) {
		for (var c = context; c != null; c = c.outer) {
			var f = c.fields.get(name);
			if (f != null) return f;
			var reflected = findField(c.members, name);
			if (reflected != null) {
				// Un membre protégé d'une autre classe englobante : javac passerait par une méthode d'accès
				if (c != context && Modifier.isProtected(reflected.getModifiers())) throw new Unsupported("champ protégé englobant " + name);
				return new MemberVar(instance(c), reflected.getDeclaringClass(), name, reflected.getType(), memberGeneric(reflected));
			}
		}
		throw new Unsupported("champ inconnu " + name);
	}

	private static java.lang.reflect.Field findField(Class<?> owner, String name) {
		for (var k = owner; k != null; k = k.getSuperclass()) {
			for (var f : k.getDeclaredFields()) {
				int mod = f.getModifiers();
				if (f.getName().equals(name) && !Modifier.isStatic(mod) && (Modifier.isPublic(mod) || Modifier.isProtected(mod))) return f;
			}
		}
		return null;
	}

	/** Le champ public `name` de l'objet `receiver`, cherché dans son type statique (classe du runtime ou talon). */
	public MemberVar member(JExpr receiver, String name) {
		var owner = typeOf(receiver);
		try {
			var f = owner.getField(name);
			if (Modifier.isStatic(f.getModifiers())) throw new Unsupported("champ statique " + name);
			return new MemberVar(receiver, owner, name, f.getType(), memberGeneric(f));
		} catch (NoSuchFieldException e) {
			throw new Unsupported("champ " + owner.getSimpleName() + "." + name);
		}
	}

	/** Le champ `name` tel que Java le trouve depuis la classe en cours : la plus interne qui le déclare. */
	public FieldVar field(String name) {
		for (var c = context; c != null; c = c.outer) {
			var f = c.fields.get(name);
			if (f != null) return f;
		}
		throw new Unsupported("champ inconnu " + name);
	}

	/** La locale de `declaration`, null si elle n'est pas (encore) déclarée. */
	public LocalVar localOrNull(Object declaration) {
		return declaration == null ? null : locals.get(declaration);
	}

	public LocalVar local(Object declaration) {
		var v = locals.get(declaration);
		if (v == null) throw new Unsupported("variable locale inconnue");
		return v;
	}

	public void pushLoop(Loop loop) {
		method.loops.add(loop);
	}

	public void popLoop() {
		method.loops.remove(method.loops.size() - 1);
	}

	/** La boucle (ou le switch) qui englobe le code en cours, null hors de toute boucle. */
	public Loop enclosingLoop() {
		return method.loops.isEmpty() ? null : method.loops.get(method.loops.size() - 1);
	}

	public Loop currentLoop() {
		var loop = enclosingLoop();
		if (loop == null) throw new Unsupported("break hors boucle");
		return loop;
	}

	// ---- Lignes ----

	/** Repère de ligne pour l'instruction qui commence, relié à la ligne LeekScript de `location`. */
	/** Diagnostic (cf Unsupported) : l'instruction LeekScript en cours d'émission. */
	static final ThreadLocal<Location> CURRENT_LOCATION = new ThreadLocal<>();

	public void line(Location location) {
		if (location == null || location.getFile() == null) return;
		CURRENT_LOCATION.set(location);
		boolean pending = method.pendingLine != 0;
		int line = pending ? method.pendingLine : nextLine++;
		method.pendingLine = 0;
		method.unmappedLine = 0;
		lines.put(line, new LineMapping(location.getStartLine(), fileIndex(location.getFile())));
		if (!pending) {
			cb.lineNumber(line);
			method.currentLine = line;
		}
	}

	/**
	 * Le code qui suit (le `ops(1)` d'entrée d'un corps) est sur la ligne Java de la prochaine
	 * instruction, comme JavaWriter l'écrit : il en prend la ligne LeekScript, ou aucune si le bloc
	 * se ferme avant (cf endLine).
	 */
	public void pendingLine() {
		method.unmappedLine = 0;
		method.pendingLine = nextLine++;
		cb.lineNumber(method.pendingLine);
		method.currentLine = method.pendingLine;
	}

	/** Fin de bloc (`}`) : une ligne en attente reste sans ligne LeekScript. */
	public void endLine() {
		method.pendingLine = 0;
	}

	// ---- Typage (JLS 15) ----

	public Class<?> typeOf(JExpr e) {
		var t = method.types.get(e);
		if (t == null) {
			t = computeType(e);
			method.types.put(e, t);
		}
		return t;
	}

	private List<Class<?>> argTypes(List<JExpr> args) {
		var r = new ArrayList<Class<?>>(args.size());
		for (var a : args) r.add(typeOf(a));
		return r;
	}

	/** Les `X.class` passés en argument, pour déduire un `T` déclaré `Class<T>`. */
	private static List<Class<?>> classLiterals(List<JExpr> args) {
		List<Class<?>> r = null;
		for (int i = 0; i < args.size(); i++) {
			if (args.get(i) instanceof JExpr.ClassLit c) {
				if (r == null) r = new ArrayList<>(java.util.Collections.nCopies(args.size(), null));
				r.set(i, c.type());
			}
		}
		return r;
	}

	private Resolver.Resolved resolve(JExpr.Call c) {
		var owner = c.receiver() == null ? methodScope(c.name()).members : typeOf(c.receiver());
		if (owner.isPrimitive() || JTypes.isNull(owner)) throw new Unsupported("appel sur " + owner);
		return Resolver.method(owner, c.name(), argTypes(c.args()), classLiterals(c.args()), false);
	}

	/** La classe dont un `super.m()` vise la super-classe : celle de `owner`, qui englobe la classe en cours. */
	private ClassContext superCallTarget(JExpr.SuperCall c) {
		if (c.owner() == null) return context;
		for (var t = context; t != null; t = t.outer) if (t.type == c.owner()) return t;
		throw new Unsupported("super d'une classe non englobante");
	}

	private Resolver.Resolved resolveSuper(JExpr.SuperCall c) {
		return resolveSuper(c, superCallTarget(c));
	}

	private Resolver.Resolved resolveSuper(JExpr.SuperCall c, ClassContext target) {
		var parent = target.members.getSuperclass();
		if (parent == null) throw new Unsupported("super sans parent");
		return Resolver.method(parent, c.name(), argTypes(c.args()), classLiterals(c.args()), false);
	}

	private Resolver.Resolved resolve(JExpr.StaticCall c) {
		return Resolver.method(c.owner(), c.name(), argTypes(c.args()), classLiterals(c.args()), true);
	}

	private Class<?> computeType(JExpr e) {
		return switch (e) {
			case JExpr.Lit l -> l.type();
			case JExpr.Read l -> l.var().type();
			case JExpr.This t -> context.type;
			case JExpr.Outer o -> o.target().type;
			case JExpr.Call c -> {
				var r = resolve(c);
				// T d'un Box<T>, Wrapper<T>, FunctionLeekValue<T> : get(), run()… rendent le type de la variable
				var g = genericOf(c.receiver());
				if (g != null && g.arg() != null && returnsClassTypeVariable(r)) yield g.arg().raw();
				yield r.returnType();
			}
			case JExpr.StaticCall c -> resolve(c).returnType();
			case JExpr.GetStatic g -> field(g).getType();
			case JExpr.Self c -> c.returnType();
			case JExpr.InstanceOf i -> {
				if (typeOf(i.expr()).isPrimitive()) throw new Unsupported("instanceof sur un primitif");
				yield boolean.class;
			}
			case JExpr.ClassLit c -> Class.class;
			case JExpr.New n -> n.type();
			case JExpr.NewArray n -> n.component().arrayType();
			case JExpr.NewInner n -> n.type();
			case JExpr.ArrayGet a -> {
				var t = typeOf(a.array());
				if (!t.isArray()) throw new Unsupported("[] sur " + t);
				yield t.getComponentType();
			}
			case JExpr.ArrayLength a -> {
				if (!typeOf(a.array()).isArray()) throw new Unsupported(".length sur " + typeOf(a.array()));
				yield int.class;
			}
			case JExpr.BindNonNull b -> {
				if (typeOf(b.expr()).isPrimitive()) throw new Unsupported("instanceof sur un primitif");
				yield boolean.class;
			}
			case JExpr.SuperCall c -> resolveSuper(c).returnType();
			case JExpr.Cast c -> c.type();
			case JExpr.Assign a -> a.var().type();
			case JExpr.Compound a -> {
				// Sur un type boxé (Long, Double d'une variable nullable narrowée) : déballé, opéré, remballé (JLS 15.26.2)
				var t = a.var().type();
				var p = JTypes.primitive(t);
				var op = binaryType(new JExpr.Binary(a.op(), new JExpr.Read(a.var()), a.value()));
				if (p == null || op == boolean.class && p != boolean.class) throw new Unsupported("composée sur " + t);
				// Boxé : `(Long) (x + 1.5)` est un cast que javac refuse (pas de conversion rétrécissante avant le boxing)
				if (p != t && op != p && !JTypes.widensPrimitive(op, p)) throw new Unsupported("composée rétrécissante sur " + t);
				yield t;
			}
			case JExpr.Inc i -> {
				var t = i.var().type();
				if (JTypes.numeric(t) == null) throw new Unsupported("++ sur " + t);
				yield t;
			}
			case JExpr.Unary u -> {
				if (u.op().equals("!")) {
					if (JTypes.box(typeOf(u.expr())) != Boolean.class) throw new Unsupported("! sur " + typeOf(u.expr()));
					yield boolean.class;
				}
				var t = JTypes.promote(typeOf(u.expr()));
				if (t == null) throw new Unsupported("unaire " + u.op() + " sur " + typeOf(u.expr()));
				yield t;
			}
			case JExpr.Binary b -> binaryType(b);
			case JExpr.Cond c -> condType(typeOf(c.then()), typeOf(c.otherwise()));
			case JExpr.SwitchYield s -> typeOf(s.value());
		};
	}

	private static java.lang.reflect.Field field(JExpr.GetStatic g) {
		try {
			var f = g.owner().getField(g.name());
			if (!Modifier.isStatic(f.getModifiers())) throw new Unsupported("champ non statique " + g.name());
			return f;
		} catch (NoSuchFieldException ex) {
			throw new Unsupported("champ " + g.owner() + "." + g.name());
		}
	}

	private Class<?> binaryType(JExpr.Binary b) {
		var l = typeOf(b.left());
		var r = typeOf(b.right());
		switch (b.op()) {
			case "+", "-", "*", "/", "%" -> {
				if (l == String.class || r == String.class) throw new Unsupported("concaténation");
				var t = JTypes.promote(l, r);
				if (t == null) throw new Unsupported(b.op() + " sur " + l + ", " + r);
				return t;
			}
			case "&", "|", "^" -> {
				if (JTypes.box(l) == Boolean.class && JTypes.box(r) == Boolean.class) return boolean.class;
				var t = JTypes.promote(l, r);
				if (t != long.class && t != int.class) throw new Unsupported(b.op() + " sur " + l + ", " + r);
				return t;
			}
			case "<<", ">>", ">>>" -> {
				var t = JTypes.promote(l);
				var tr = JTypes.promote(r);
				if ((t != long.class && t != int.class) || (tr != long.class && tr != int.class)) throw new Unsupported("décalage sur " + l + ", " + r);
				return t;
			}
			case "<", ">", "<=", ">=" -> {
				if (JTypes.promote(l, r) == null) throw new Unsupported(b.op() + " sur " + l + ", " + r);
				return boolean.class;
			}
			case "==", "!=" -> {
				equalityKind(l, r);
				return boolean.class;
			}
			case "&&", "||" -> {
				if (JTypes.box(l) != Boolean.class || JTypes.box(r) != Boolean.class) throw new Unsupported(b.op() + " sur " + l + ", " + r);
				return boolean.class;
			}
		}
		throw new Unsupported("opérateur " + b.op());
	}

	/** Nature d'un `==` (JLS 15.21) : le type primitif de la comparaison, ou null pour une comparaison de références. */
	private static Class<?> equalityKind(Class<?> l, Class<?> r) {
		if (l.isPrimitive() || r.isPrimitive()) {
			if (JTypes.box(l) == Boolean.class && JTypes.box(r) == Boolean.class) return boolean.class;
			var t = JTypes.promote(l, r);
			if (t == null) throw new Unsupported("== sur " + l + ", " + r);
			return t;
		}
		if (!JTypes.subtypeRef(l, r) && !JTypes.subtypeRef(r, l) && !l.isInterface() && !r.isInterface()) {
			throw new Unsupported("== entre " + l + " et " + r);
		}
		return null;
	}

	/** Type d'un ternaire (JLS 15.25). */
	private static Class<?> condType(Class<?> a, Class<?> b) {
		if (a == b) return a;
		if (JTypes.box(a) == Boolean.class && JTypes.box(b) == Boolean.class) return boolean.class;
		var na = JTypes.numeric(a);
		var nb = JTypes.numeric(b);
		if (na != null && nb != null) {
			if (a.isPrimitive() && JTypes.unbox(b) == a) return a;
			if (b.isPrimitive() && JTypes.unbox(a) == b) return b;
			return JTypes.promote(a, b);
		}
		if (JTypes.isNull(a) && b.isPrimitive()) return JTypes.box(b);
		if (JTypes.isNull(b) && a.isPrimitive()) return JTypes.box(a);
		if (JTypes.isNull(a)) return b;
		if (JTypes.isNull(b)) return a;
		var ba = JTypes.box(a);
		var bb = JTypes.box(b);
		if (JTypes.subtypeRef(ba, bb)) return bb;
		if (JTypes.subtypeRef(bb, ba)) return ba;
		throw new Unsupported("ternaire entre " + a + " et " + b);
	}

	// ---- Émission ----

	/** Émet `e` et rend le type effacé laissé sur la pile (void pour un appel sans résultat). */
	public Class<?> emit(JExpr e) {
		// Expression constante (JLS 15.29) : sa valeur, que javac calcule à la compilation
		if (!(e instanceof JExpr.Lit)) {
			var value = constant(e);
			if (value != null) {
				loadConstant(value);
				return typeOf(e);
			}
		}
		switch (e) {
			case JExpr.Lit l -> {
				if (l.value() == null) cb.aconst_null();
				else loadConstant(l.value());
				return l.type();
			}
			case JExpr.Read l -> {
				load(l.var());
				return l.var().type();
			}
			case JExpr.This t -> {
				cb.aload(0);
				return context.type;
			}
			case JExpr.Outer o -> {
				loadInstance(o.target());
				return o.target().type;
			}
			case JExpr.Call c -> {
				var m = resolve(c);
				Class<?> owner;
				ClassDesc ownerDesc;
				boolean isStatic = Modifier.isStatic(m.executable().getModifiers());
				if (c.receiver() == null) {
					// Appel non qualifié : qualifié par la classe où Java trouve la méthode
					var scope = methodScope(c.name());
					if (scope != context && Modifier.isProtected(m.executable().getModifiers())) {
						// Méthode protégée de l'IA appelée d'une classe interne : par une méthode d'accès, comme javac
						if (scope != aiContext || isStatic) throw new Unsupported("méthode protégée englobante " + c.name());
						loadInstance(scope);
						emitArgs(m, c.args());
						cb.invokestatic(aiContext.desc, accessor(m), accessorDesc(m), false);
						return m.erasedReturn();
					}
					owner = scope.members;
					ownerDesc = scope.desc;
					if (!isStatic) loadInstance(scope);
				} else {
					if (isStatic) throw new Unsupported("méthode statique sur une instance");
					owner = typeOf(c.receiver());
					ownerDesc = JTypes.desc(owner);
					emitAs(c.receiver(), owner);
				}
				emitArgs(m, c.args());
				var desc = methodDesc(m);
				if (isStatic) cb.invokestatic(ownerDesc, c.name(), desc, owner.isInterface());
				else if (owner.isInterface()) cb.invokeinterface(ownerDesc, c.name(), desc);
				else cb.invokevirtual(ownerDesc, c.name(), desc);
				return m.erasedReturn();
			}
			case JExpr.StaticCall c -> {
				var m = resolve(c);
				emitArgs(m, c.args());
				cb.invokestatic(JTypes.desc(c.owner()), c.name(), methodDesc(m), c.owner().isInterface());
				return m.erasedReturn();
			}
			case JExpr.Self c -> {
				var owner = c.owner() != null ? c.owner() : aiContext;
				loadInstance(owner);
				for (int i = 0; i < c.args().size(); i++) emitAs(c.args().get(i), c.parameters().get(i));
				var params = new ClassDesc[c.parameters().size()];
				for (int i = 0; i < params.length; i++) params[i] = JTypes.desc(c.parameters().get(i));
				cb.invokevirtual(owner.desc, c.name(), MethodTypeDesc.of(JTypes.desc(c.returnType()), params));
				return c.returnType();
			}
			case JExpr.InstanceOf i -> {
				emitValue(i.expr());
				cb.instanceOf(JTypes.desc(i.type()));
				return boolean.class;
			}
			case JExpr.ClassLit c -> {
				cb.ldc(JTypes.desc(c.type()));
				return Class.class;
			}
			case JExpr.GetStatic g -> {
				// (une constante d'enveloppe, Double.NaN…, s'est chargée par constant() en tête)
				var f = field(g);
				cb.getstatic(JTypes.desc(g.owner()), g.name(), JTypes.desc(f.getType()));
				return f.getType();
			}
			case JExpr.New n -> {
				var m = Resolver.constructor(n.type(), argTypes(n.args()));
				var d = JTypes.desc(n.type());
				cb.new_(d);
				cb.dup();
				emitArgs(m, n.args());
				cb.invokespecial(d, ConstantDescs.INIT_NAME, methodDesc(m));
				return n.type();
			}
			case JExpr.ArrayLength a -> {
				emitValue(a.array());
				cb.arraylength();
				return int.class;
			}
			case JExpr.BindNonNull b -> {
				emitAs(b.expr(), Object.class);
				cb.dup();
				cb.astore(b.temp().slot());
				cb.instanceOf(ConstantDescs.CD_Object);
				return boolean.class;
			}
			case JExpr.ArrayGet a -> {
				var t = typeOf(a.array());
				emitAs(a.array(), t);
				emitAs(a.index(), int.class);
				cb.arrayLoad(kind(t.getComponentType()));
				return t.getComponentType();
			}
			case JExpr.SuperCall c -> {
				var target = superCallTarget(c);
				var m = resolveSuper(c, target);
				loadInstance(target);
				emitArgs(m, c.args());
				if (target == context) {
					cb.invokespecial(JTypes.desc(context.members.getSuperclass()), c.name(), methodDesc(m));
				} else {
					// D'une classe interne : par la méthode d'accès que javac écrit dans la classe (access$N01)
					var method = (Method) m.executable();
					var name = target.superAccessors.computeIfAbsent(method, k -> "access$" + target.superAccessors.size() + "01");
					cb.invokestatic(target.desc, name, accessorDesc(target.desc, method));
				}
				return m.erasedReturn();
			}
			case JExpr.NewInner n -> {
				cb.new_(n.desc());
				cb.dup();
				cb.aload(0);
				var params = new ClassDesc[n.parameters().size() + 1];
				params[0] = context.desc;
				for (int i = 0; i < n.args().size(); i++) {
					emitAs(n.args().get(i), n.parameters().get(i));
					params[i + 1] = JTypes.desc(n.parameters().get(i));
				}
				cb.invokespecial(n.desc(), ConstantDescs.INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void, params));
				return n.type();
			}
			case JExpr.NewArray n -> {
				var component = n.component();
				cb.loadConstant(n.elements().size());
				if (component.isPrimitive()) cb.newarray(kind(component));
				else cb.anewarray(JTypes.desc(component));
				for (int i = 0; i < n.elements().size(); i++) {
					cb.dup();
					cb.loadConstant(i);
					emitAs(n.elements().get(i), component);
					cb.arrayStore(kind(component));
				}
				return component.arrayType();
			}
			case JExpr.Cast c -> {
				emitCast(c);
				return c.type();
			}
			case JExpr.Assign a -> {
				storePrepare(a.var());
				emitAs(a.value(), a.var().type());
				store(a.var(), true);
				return a.var().type();
			}
			case JExpr.Compound a -> {
				storePrepare(a.var());
				compound(a);
				store(a.var(), true);
				return a.var().type();
			}
			case JExpr.Inc i -> {
				return increment(i, true);
			}
			case JExpr.Unary u -> {
				if (u.op().equals("!")) return emitBoolean(e);
				var t = typeOf(e);
				emitAs(u.expr(), t);
				switch (kind(t)) {
					case LONG -> cb.lneg();
					case DOUBLE -> cb.dneg();
					case INT -> cb.ineg();
					case FLOAT -> cb.fneg();
					default -> throw new Unsupported("- sur " + t);
				}
				return t;
			}
			case JExpr.Binary b -> {
				return emitBinary(b);
			}
			case JExpr.Cond c -> {
				var t = typeOf(e);
				// Condition constante : seule la branche retenue s'écrit, comme javac
				var known = conditionConstant(c.condition());
				if (known != null) {
					emitAs(known ? c.then() : c.otherwise(), t);
					return t;
				}
				var otherwise = cb.newLabel();
				var end = cb.newLabel();
				jump(c.condition(), false, otherwise);
				emitAs(c.then(), t);
				cb.goto_(end);
				cb.labelBinding(otherwise);
				emitAs(c.otherwise(), t);
				cb.labelBinding(end);
				return t;
			}
			case JExpr.SwitchYield s -> {
				// `switch (0)` à seul `default` : javac garde même le goto du yield vers l'instruction suivante
				var t = typeOf(e);
				var body = cb.newLabel();
				var end = cb.newLabel();
				cb.iconst_0();
				cb.lookupswitch(body, List.of());
				cb.labelBinding(body);
				for (var statement : s.statements()) emitStatement(statement);
				emitAs(s.value(), t);
				cb.goto_(end);
				cb.labelBinding(end);
				return t;
			}
		}
	}

	/** La locale d'une méthode englobante, lue depuis une classe anonyme : son champ `val$x`, créé à la première lecture. */
	private FieldVar captured(LocalVar l) {
		if (context.captures == null) throw new Unsupported("locale d'une autre méthode hors d'une classe anonyme");
		var f = context.captures.get(l);
		if (f == null) {
			f = new FieldVar(context, "val$" + l.name() + "$" + context.captures.size(), l.type(), l.generic());
			context.captures.put(l, f);
			context.builder.withField(f.name(), JTypes.desc(f.type()), java.lang.classfile.ClassFile.ACC_FINAL | java.lang.classfile.ClassFile.ACC_SYNTHETIC);
		}
		return f;
	}

	private boolean isForeign(LocalVar l) {
		return l.method() != null && l.method() != method;
	}

	private void load(Slot v) {
		if (v instanceof LocalVar l && isForeign(l)) {
			load(captured(l));
			return;
		}
		switch (v) {
			case LocalVar l -> cb.loadLocal(kind(l.type()), l.slot());
			case FieldVar f -> {
				loadInstance(f.owner());
				cb.getfield(f.owner().desc, f.name(), JTypes.desc(f.type()));
			}
			case MemberVar m -> {
				emitAs(m.receiver(), m.owner());
				cb.getfield(JTypes.desc(m.owner()), m.name(), JTypes.desc(m.type()));
			}
			case StaticVar s -> cb.getstatic(s.owner(), s.name(), JTypes.desc(s.type()));
		}
	}

	/** Avant la valeur d'une écriture : le receveur d'un champ. */
	private void storePrepare(Slot v) {
		if (v instanceof LocalVar l && isForeign(l)) throw new Unsupported("écriture d'une locale capturée");
		if (v instanceof StaticVar) throw new Unsupported("écriture d'un champ statique");
		if (v instanceof FieldVar f) loadInstance(f.owner());
		if (v instanceof MemberVar m) emitAs(m.receiver(), m.owner());
	}

	/** Lit la variable dont le receveur est déjà sur la pile (storePrepare), sans le consommer. */
	private void loadPrepared(Slot v) {
		switch (v) {
			case LocalVar l -> cb.loadLocal(kind(l.type()), l.slot());
			case FieldVar f -> {
				cb.dup();
				cb.getfield(f.owner().desc, f.name(), JTypes.desc(f.type()));
			}
			case MemberVar m -> {
				cb.dup();
				cb.getfield(JTypes.desc(m.owner()), m.name(), JTypes.desc(m.type()));
			}
			case StaticVar sv -> throw new Unsupported("écriture d'un champ statique");
		}
	}

	/** Range la valeur du sommet de pile ; `keep` : elle y reste aussi, valeur de l'expression. */
	private void store(Slot v, boolean keep) {
		var k = kind(v.type());
		switch (v) {
			case LocalVar l -> {
				if (finalLocals.replace(l, true) == Boolean.TRUE) throw new Unsupported("écriture d'une variable capturée par valeur");
				if (keep) { if (k.slotSize() == 2) cb.dup2(); else cb.dup(); }
				cb.storeLocal(k, l.slot());
			}
			case FieldVar f -> {
				if (keep) { if (k.slotSize() == 2) cb.dup2_x1(); else cb.dup_x1(); }
				cb.putfield(f.owner().desc, f.name(), JTypes.desc(f.type()));
			}
			case MemberVar m -> {
				if (keep) { if (k.slotSize() == 2) cb.dup2_x1(); else cb.dup_x1(); }
				cb.putfield(JTypes.desc(m.owner()), m.name(), JTypes.desc(m.type()));
			}
			case StaticVar sv -> throw new Unsupported("écriture d'un champ statique");
		}
	}

	/** Laisse `(T) (x op e)` sur la pile. */
	private void compound(JExpr.Compound a) {
		var v = a.var();
		loadPrepared(v);
		var binary = new JExpr.Binary(a.op(), new JExpr.Read(v), a.value());
		var t = emitBinary(binary, true);
		var target = JTypes.primitive(v.type());
		if (t != target) primitiveConversion(t, target);
		if (target != v.type()) box(target);
	}

	/** `x++` & co ; `used` : la valeur de l'expression reste sur la pile. */
	private Class<?> increment(JExpr.Inc i, boolean used) {
		var v = i.var();
		if (v instanceof LocalVar l && isForeign(l)) throw new Unsupported("incrément d'une locale capturée");
		if (!v.type().isPrimitive()) return boxedIncrement(i, used);
		var k = kind(v.type());
		if (k == TypeKind.INT && v instanceof LocalVar l) {
			if (used && !i.prefix()) cb.iload(l.slot());
			cb.iinc(l.slot(), i.increment() ? 1 : -1);
			if (used && i.prefix()) cb.iload(l.slot());
			return v.type();
		}
		storePrepare(v);
		loadPrepared(v);
		if (used && !i.prefix()) {
			// L'ancienne valeur, sous le receveur d'un champ
			if (!(v instanceof LocalVar)) { if (k.slotSize() == 2) cb.dup2_x1(); else cb.dup_x1(); }
			else { if (k.slotSize() == 2) cb.dup2(); else cb.dup(); }
		}
		stepOne(k, i.increment(), v.type());
		store(v, used && i.prefix());
		return v.type();
	}

	/** `+ 1` ou `- 1` sur la valeur en haut de pile, de genre `k`. */
	private void stepOne(TypeKind k, boolean increment, Class<?> type) {
		switch (k) {
			case LONG -> { cb.lconst_1(); if (increment) cb.ladd(); else cb.lsub(); }
			case DOUBLE -> { cb.dconst_1(); if (increment) cb.dadd(); else cb.dsub(); }
			case INT -> { cb.iconst_1(); if (increment) cb.iadd(); else cb.isub(); }
			default -> throw new Unsupported("++ sur " + type);
		}
	}

	/**
	 * `x++` sur un Long/Double (javac Lower.lowerBoxedPostop) : `tmp = x; x = valueOf(x.longValue() + 1); tmp`,
	 * temporaire compris en instruction ; préfixe : `x = valueOf(x.longValue() + 1)`, sa valeur gardée si utilisée.
	 */
	private Class<?> boxedIncrement(JExpr.Inc i, boolean used) {
		var v = i.var();
		var p = JTypes.unbox(v.type());
		LocalVar tmp = null;
		if (!i.prefix()) {
			tmp = declare(new Object(), v.type(), "tmp");
			load(v);
			cb.astore(tmp.slot());
		}
		storePrepare(v);
		loadPrepared(v);
		unbox(v.type());
		stepOne(kind(p), i.increment(), v.type());
		box(p);
		store(v, used && i.prefix());
		if (tmp != null) {
			cb.aload(tmp.slot());
			if (!used) cb.pop();
		}
		return v.type();
	}

	/**
	 * Lie `value` dans une nouvelle locale Object `name` (une instruction de `statements`, pour un
	 * JExpr.SwitchYield) et rend sa lecture.
	 */
	public JExpr bind(List<JExpr> statements, String name, JExpr value) {
		var local = declare(new Object(), Object.class, name);
		statements.add(new JExpr.Assign(local, value));
		return new JExpr.Read(local);
	}

	/** Un saut de plus de 32 Ko : la compilation reprend en enregistrant les corps des méthodes, pour les rejouer. */
	public static final class LongJumps extends RuntimeException {
		LongJumps() {
			super("saut de plus de 32 Ko", null, false, false);
		}
	}

	private boolean recordBodies = false;

	/** Enregistrer les corps des méthodes (cf LongJumps). */
	public void recordBodies() {
		recordBodies = true;
	}

	/** Les éléments d'un corps déjà émis, dans un nouveau builder : ses étiquettes refaites (l'API refuse celles d'un autre). */
	private static void replay(CodeBuilder code, List<java.lang.classfile.CodeElement> elements) {
		var labels = new IdentityHashMap<Label, Label>();
		java.util.function.Function<Label, Label> map = l -> labels.computeIfAbsent(l, k -> code.newLabel());
		java.util.function.Function<List<SwitchCase>, List<SwitchCase>> cases = list -> list.stream().map(c -> SwitchCase.of(c.caseValue(), map.apply(c.target()))).toList();
		for (var e : elements) {
			switch (e) {
				case java.lang.classfile.instruction.LabelTarget t -> code.labelBinding(map.apply(t.label()));
				case java.lang.classfile.instruction.BranchInstruction b -> code.branch(b.opcode(), map.apply(b.target()));
				case java.lang.classfile.instruction.LookupSwitchInstruction s -> code.lookupswitch(map.apply(s.defaultTarget()), cases.apply(s.cases()));
				case java.lang.classfile.instruction.TableSwitchInstruction s -> code.tableswitch(s.lowValue(), s.highValue(), map.apply(s.defaultTarget()), cases.apply(s.cases()));
				case java.lang.classfile.instruction.ExceptionCatch c -> code.exceptionCatch(map.apply(c.tryStart()), map.apply(c.tryEnd()), map.apply(c.handler()), c.catchType());
				// (tables de débogage, que le backend n'écrit pas)
				case java.lang.classfile.instruction.LocalVariable _, java.lang.classfile.instruction.LocalVariableType _, java.lang.classfile.instruction.CharacterRange _ -> throw new Unsupported("table de débogage rejouée");
				default -> code.with(e);
			}
		}
	}

	/** Le descripteur de la méthode ou du constructeur résolu. */
	public static MethodTypeDesc methodDesc(Resolver.Resolved m) {
		var params = m.parameters();
		var descs = new ClassDesc[params.length];
		for (int i = 0; i < params.length; i++) descs[i] = JTypes.desc(params[i]);
		var ret = m.executable() instanceof Method method ? JTypes.desc(method.getReturnType()) : ConstantDescs.CD_void;
		return MethodTypeDesc.of(ret, descs);
	}

	private void emitArgs(Resolver.Resolved m, List<JExpr> args) {
		var params = m.parameters();
		if (!m.varargs()) {
			var generic = m.executable().getGenericParameterTypes();
			for (int i = 0; i < args.size(); i++) {
				// Paramètre `T` de la méthode : javac y vérifie l'argument contre son type déduit, celui de
				// l'argument (le résultat effacé d'un autre appel générique y est casté)
				var stat = typeOf(args.get(i));
				boolean typeVariable = generic.length == params.length && generic[i] instanceof java.lang.reflect.TypeVariable<?> tv && tv.getGenericDeclaration().equals(m.executable());
				emitAs(args.get(i), typeVariable && !stat.isPrimitive() && !JTypes.isNull(stat) ? stat : params[i]);
			}
			return;
		}
		int fixed = params.length - 1;
		for (int i = 0; i < fixed; i++) emitAs(args.get(i), params[i]);
		var component = params[fixed].getComponentType();
		cb.loadConstant(args.size() - fixed);
		if (component.isPrimitive()) cb.newarray(kind(component));
		else cb.anewarray(JTypes.desc(component));
		for (int i = fixed; i < args.size(); i++) {
			cb.dup();
			cb.loadConstant(i - fixed);
			emitAs(args.get(i), component);
			cb.arrayStore(kind(component));
		}
	}

	public static TypeKind kind(Class<?> c) {
		return TypeKind.from(JTypes.desc(c));
	}

	/** Une valeur constante (Long, Integer, Double, String… ; un booléen en 0 / 1). */
	private void loadConstant(Object value) {
		if (value instanceof Boolean bool) cb.loadConstant(bool ? 1 : 0);
		else cb.loadConstant((java.lang.constant.ConstantDesc) value);
	}

	/** Émet `e` converti vers `target` par conversion d'affectation (JLS 5.2) ou d'invocation (5.3). */
	public void emitAs(JExpr e, Class<?> target) {
		var stat = typeOf(e);
		// Constante élargie vers un autre primitif (`1` vers double) : sa valeur convertie, comme javac
		if (target != null && stat != target && JTypes.widensPrimitive(stat, target)) {
			var value = constant(e);
			if (value != null) {
				loadConstant(convertConstant(value, target));
				return;
			}
		}
		// Constante entière ou réelle boxée : lue dans un champ statique plutôt qu'allouée à chaque passage
		if (target != null && (stat == long.class || stat == double.class) && JTypes.subtypeRef(JTypes.box(stat), target)) {
			var value = constant(e);
			if (value != null && loadBoxedConstant(convertConstant(value, stat))) return;
		}
		var stack = emit(e);
		try {
			convert(stack, stat, target);
		} catch (Unsupported u) {
			if (Unsupported.tracing()) System.out.println("  expression : " + String.valueOf(e).substring(0, Math.min(600, String.valueOf(e).length())));
			throw u;
		}
	}

	/** Émet `e` et laisse sa valeur sur la pile avec son type statique. */
	public Class<?> emitValue(JExpr e) {
		var stat = typeOf(e);
		convert(emit(e), stat, stat);
		return stat;
	}

	/** Émet `e` comme une instruction : sa valeur, s'il en a une, est dépilée (ou jamais calculée, comme javac). */
	public void emitStatement(JExpr e) {
		switch (e) {
			case JExpr.Assign a -> {
				typeOf(e);
				storePrepare(a.var());
				emitAs(a.value(), a.var().type());
				store(a.var(), false);
				return;
			}
			case JExpr.Compound a -> {
				typeOf(e);
				storePrepare(a.var());
				compound(a);
				store(a.var(), false);
				return;
			}
			case JExpr.Inc i -> {
				typeOf(e);
				increment(i, false);
				return;
			}
			default -> {}
		}
		var stack = emit(e);
		if (stack == void.class) return;
		if (kind(stack).slotSize() == 2) cb.pop2(); else cb.pop();
	}

	private void convert(Class<?> stack, Class<?> stat, Class<?> target) {
		if (stack == void.class) throw new Unsupported("valeur void utilisée");
		// Résultat effacé d'une méthode générique : casté seulement si la cible l'exige, vers la cible
		// quand c'est un type référence (javac TransTypes.retype : `f(w.get())` caste vers le paramètre
		// de f), vers le type déduit sinon (receveur, déballage)
		if (!stat.isPrimitive() && stack != stat && !JTypes.isNull(stat) && !(target != null && !target.isPrimitive() && JTypes.subtypeRef(stack, target))) {
			cb.checkcast(JTypes.desc(target != null && !target.isPrimitive() ? target : stat));
		}
		if (target == null || target == stat) return;
		if (stat.isPrimitive() && target.isPrimitive()) {
			if (!JTypes.widensPrimitive(stat, target)) throw new Unsupported("conversion " + stat + " -> " + target);
			primitiveConversion(stat, target);
		} else if (stat.isPrimitive()) {
			var box = JTypes.box(stat);
			if (!JTypes.subtypeRef(box, target)) throw new Unsupported("boxing " + stat + " -> " + target);
			box(stat);
		} else if (target.isPrimitive()) {
			var p = JTypes.unbox(stat);
			if (p == null || !JTypes.widensPrimitive(p, target)) throw new Unsupported("unboxing " + stat + " -> " + target);
			unbox(stat);
			primitiveConversion(p, target);
		} else if (!JTypes.subtypeRef(stat, target)) {
			throw new Unsupported("conversion " + stat + " -> " + target);
		}
	}

	private void box(Class<?> primitive) {
		var box = JTypes.box(primitive);
		cb.invokestatic(JTypes.desc(box), "valueOf", MethodTypeDesc.of(JTypes.desc(box), JTypes.desc(primitive)));
	}

	private void unbox(Class<?> boxed) {
		var p = JTypes.unbox(boxed);
		cb.invokevirtual(JTypes.desc(boxed), p.getName() + "Value", MethodTypeDesc.of(JTypes.desc(p)));
	}

	private void primitiveConversion(Class<?> from, Class<?> to) {
		if (from == to) return;
		var a = kind(from);
		var b = kind(to);
		// byte, short, char : des int sur la pile
		if (a == TypeKind.BYTE || a == TypeKind.SHORT || a == TypeKind.CHAR) a = TypeKind.INT;
		if (a == b) return;
		if (b == TypeKind.BYTE || b == TypeKind.SHORT || b == TypeKind.CHAR) {
			if (a != TypeKind.INT) cb.conversion(a, TypeKind.INT);
			cb.conversion(TypeKind.INT, b);
			return;
		}
		cb.conversion(a, b);
	}

	/** Cast Java (JLS 5.5). */
	private void emitCast(JExpr.Cast c) {
		var target = c.type();
		var stat = typeOf(c.expr());
		if (stat.isPrimitive() && target.isPrimitive()) {
			emitAs(c.expr(), stat);
			if (stat == boolean.class || target == boolean.class) {
				if (stat != target) throw new Unsupported("cast " + stat + " -> " + target);
				return;
			}
			primitiveConversion(stat, target);
		} else if (stat.isPrimitive()) {
			// Boxing puis élargissement de référence
			if (!JTypes.subtypeRef(JTypes.box(stat), target)) throw new Unsupported("cast " + stat + " -> " + target);
			emitAs(c.expr(), stat);
			box(stat);
		} else if (target.isPrimitive()) {
			var p = JTypes.unbox(stat);
			if (p != null) {
				// Unboxing puis élargissement
				if (!JTypes.widensPrimitive(p, target)) throw new Unsupported("cast " + stat + " -> " + target);
				emitAs(c.expr(), target);
			} else {
				// Object, Number… : checkcast vers la boîte du primitif, puis unboxing
				var box = JTypes.box(target);
				if (!JTypes.subtypeRef(box, stat)) throw new Unsupported("cast " + stat + " -> " + target);
				emitAs(c.expr(), stat);
				cb.checkcast(JTypes.desc(box));
				unbox(box);
			}
		} else {
			// Cast de référence : checkcast sauf s'il est redondant, comme javac (qui en écrit un pour
			// `(T) null`, sauf vers Object)
			var stack = emit(c.expr());
			if (JTypes.isNull(stat) ? target != Object.class : !JTypes.subtypeRef(stack, target)) cb.checkcast(JTypes.desc(target));
		}
	}

	private Class<?> emitBinary(JExpr.Binary b) {
		return emitBinary(b, false);
	}

	/** `leftOnStack` : l'opérande gauche (de son type statique) est déjà sur la pile. */
	private Class<?> emitBinary(JExpr.Binary b, boolean leftOnStack) {
		var t = typeOf(b);
		switch (b.op()) {
			case "<", ">", "<=", ">=", "==", "!=", "&&", "||" -> {
				return emitBoolean(b);
			}
			case "<<", ">>", ">>>" -> {
				emitLeft(b.left(), t, leftOnStack);
				var distance = constant(b.right());
				if (distance instanceof Integer || distance instanceof Long) {
					// Distance constante (`x << (2 + 3)`, `x >> 1l`) : javac la charge calculée, en int
					loadConstant(convertConstant(distance, int.class));
				} else {
					var tr = JTypes.promote(typeOf(b.right()));
					emitAs(b.right(), tr);
					if (tr == long.class) cb.l2i();
				}
				var op = switch (b.op()) {
					case "<<" -> t == long.class ? Opcode.LSHL : Opcode.ISHL;
					case ">>" -> t == long.class ? Opcode.LSHR : Opcode.ISHR;
					default -> t == long.class ? Opcode.LUSHR : Opcode.IUSHR;
				};
				cb.with(OperatorInstruction.of(op));
				return t;
			}
		}
		var operand = t == boolean.class ? boolean.class : t;
		emitLeft(b.left(), operand, leftOnStack);
		emitAs(b.right(), operand);
		var k = kind(t);
		if (k == TypeKind.BOOLEAN) k = TypeKind.INT;
		cb.with(OperatorInstruction.of(arithmetic(b.op(), k)));
		return t;
	}

	private void emitLeft(JExpr left, Class<?> target, boolean onStack) {
		if (!onStack) {
			emitAs(left, target);
			return;
		}
		var stat = typeOf(left);
		convert(stat, stat, target);
	}

	private static Opcode arithmetic(String op, TypeKind k) {
		return switch (k) {
			case LONG -> switch (op) { case "+" -> Opcode.LADD; case "-" -> Opcode.LSUB; case "*" -> Opcode.LMUL; case "/" -> Opcode.LDIV; case "%" -> Opcode.LREM; case "&" -> Opcode.LAND; case "|" -> Opcode.LOR; case "^" -> Opcode.LXOR; default -> throw new Unsupported(op); };
			case INT -> switch (op) { case "+" -> Opcode.IADD; case "-" -> Opcode.ISUB; case "*" -> Opcode.IMUL; case "/" -> Opcode.IDIV; case "%" -> Opcode.IREM; case "&" -> Opcode.IAND; case "|" -> Opcode.IOR; case "^" -> Opcode.IXOR; default -> throw new Unsupported(op); };
			case DOUBLE -> switch (op) { case "+" -> Opcode.DADD; case "-" -> Opcode.DSUB; case "*" -> Opcode.DMUL; case "/" -> Opcode.DDIV; case "%" -> Opcode.DREM; default -> throw new Unsupported(op); };
			case FLOAT -> switch (op) { case "+" -> Opcode.FADD; case "-" -> Opcode.FSUB; case "*" -> Opcode.FMUL; case "/" -> Opcode.FDIV; case "%" -> Opcode.FREM; default -> throw new Unsupported(op); };
			default -> throw new Unsupported(op + " sur " + k);
		};
	}

	/** Valeur booléenne d'une condition, comme javac : sauts puis 1 ou 0. */
	private Class<?> emitBoolean(JExpr e) {
		var no = cb.newLabel();
		var end = cb.newLabel();
		jump(e, false, no);
		cb.iconst_1();
		cb.goto_(end);
		cb.labelBinding(no);
		cb.iconst_0();
		cb.labelBinding(end);
		return boolean.class;
	}

	/** Saute à `target` quand la condition `e` vaut `when`, continue sinon. */
	public void jump(JExpr e, boolean when, Label target) {
		if (typeOf(e) != boolean.class && typeOf(e) != Boolean.class) throw new Unsupported("condition de type " + typeOf(e));
		if (constant(e) instanceof Boolean v) {
			if (v == when) {
				cb.goto_(target);
				method.jumped(target);
			}
			return;
		}
		switch (e) {
			case JExpr.Cond c when typeOf(c) == boolean.class -> {
				// `c ? a : b` booléen : un saut par branche, sans en calculer la valeur (javac genCond)
				var known = conditionConstant(c.condition());
				if (known != null) {
					jump(known ? c.then() : c.otherwise(), when, target);
					return;
				}
				var otherwise = cb.newLabel();
				var end = cb.newLabel();
				jump(c.condition(), false, otherwise);
				jump(c.then(), when, target);
				cb.goto_(end);
				cb.labelBinding(otherwise);
				jump(c.otherwise(), when, target);
				cb.labelBinding(end);
				return;
			}
			case JExpr.Unary u when u.op().equals("!") -> {
				jump(u.expr(), !when, target);
				return;
			}
			case JExpr.Binary b when b.op().equals("&&") || b.op().equals("||") -> {
				boolean and = b.op().equals("&&");
				if (and != when) {
					// && qui saute sur faux, || qui saute sur vrai : chaque opérande peut décider seul
					jump(b.left(), when, target);
					jump(b.right(), when, target);
				} else {
					var skip = cb.newLabel();
					jump(b.left(), !when, skip);
					jump(b.right(), when, target);
					cb.labelBinding(skip);
				}
				return;
			}
			case JExpr.Binary b when isComparison(b.op()) -> {
				compareJump(b, when, target);
				return;
			}
			default -> {}
		}
		emitAs(e, boolean.class);
		if (when) cb.ifne(target); else cb.ifeq(target);
	}

	/**
	 * La valeur d'une expression constante au sens du JLS (15.29) : littéraux primitifs et chaînes,
	 * casts vers un primitif, opérateurs unaires et binaires entre constantes ; null sinon (une
	 * division entière par zéro n'en est pas une). Rendue dans le type de l'expression (Long, Integer…).
	 */
	private Object constant(JExpr e) {
		// Mémorisée par nœud : emit() la demande à chaque niveau d'une chaîne d'opérateurs
		var known = method.constants.get(e);
		if (known != null) return known == NOT_CONSTANT ? null : known;
		var value = computeConstant(e);
		method.constants.put(e, value == null ? NOT_CONSTANT : value);
		return value;
	}

	private static final Object NOT_CONSTANT = new Object();

	private Object computeConstant(JExpr e) {
		return switch (e) {
			case JExpr.Lit l -> l.value() instanceof Number || l.value() instanceof Boolean || l.value() instanceof String ? l.value() : null;
			case JExpr.GetStatic g -> {
				// Constante d'une classe enveloppe (Double.POSITIVE_INFINITY…), comme à l'émission
				if (JTypes.unbox(g.owner()) == null) yield null;
				var f = field(g);
				if (!f.getType().isPrimitive() || !Modifier.isFinal(f.getModifiers())) yield null;
				try {
					yield f.get(null);
				} catch (IllegalAccessException inaccessible) {
					yield null;
				}
			}
			case JExpr.Cast c -> {
				var v = constant(c.expr());
				if (v == null) yield null;
				if (c.type() == String.class) yield v instanceof String ? v : null;
				yield c.type().isPrimitive() ? convertConstant(v, c.type()) : null;
			}
			case JExpr.Unary u -> {
				var v = constant(u.expr());
				if (u.op().equals("!")) yield v instanceof Boolean b ? !b : null;
				if (!u.op().equals("-") || !(v instanceof Number n)) yield null;
				var t = JTypes.promote(typeOf(u.expr()));
				if (t == long.class) yield -n.longValue();
				if (t == int.class) yield -n.intValue();
				if (t == double.class) yield -n.doubleValue();
				if (t == float.class) yield -n.floatValue();
				yield null;
			}
			case JExpr.Binary b -> {
				var l = constant(b.left());
				if (l == null) yield null;
				var r = constant(b.right());
				if (r == null) yield null;
				yield binaryConstant(b.op(), l, r, typeOf(b.left()), typeOf(b.right()));
			}
			default -> null;
		};
	}

	/**
	 * La valeur de la condition d'un ternaire connue à la compilation : une constante, ou `null == null`
	 * / `null != null`, que javac tranche là (pas en valeur : `return null == null` se calcule).
	 */
	private Boolean conditionConstant(JExpr e) {
		if (e instanceof JExpr.Binary b && (b.op().equals("==") || b.op().equals("!="))
				&& b.left() instanceof JExpr.Lit l && l.value() == null && b.right() instanceof JExpr.Lit r && r.value() == null) {
			return b.op().equals("==");
		}
		return constant(e) instanceof Boolean v ? v : null;
	}

	private static Object convertConstant(Object v, Class<?> target) {
		if (v instanceof Boolean) return target == boolean.class ? v : null;
		if (!(v instanceof Number n)) return null;
		if (target == long.class) return n.longValue();
		if (target == int.class) return n.intValue();
		if (target == double.class) return n.doubleValue();
		if (target == float.class) return n.floatValue();
		if (target == short.class) return (int) n.shortValue();
		if (target == byte.class) return (int) n.byteValue();
		return null;
	}

	private static Object binaryConstant(String op, Object l, Object r, Class<?> lt, Class<?> rt) {
		if (l instanceof Boolean a && r instanceof Boolean b) {
			return switch (op) {
				case "&&", "&" -> a && b;
				case "||", "|" -> a || b;
				case "^", "!=" -> a ^ b;
				case "==" -> a == b;
				default -> null;
			};
		}
		if (!(l instanceof Number a) || !(r instanceof Number b)) return null;
		if (op.equals("<<") || op.equals(">>") || op.equals(">>>")) {
			var t = JTypes.promote(lt);
			// (javac calcule tous les décalages constants sauf `long >>> distance long`, dont il ne
			// convertit que la distance)
			if (op.equals(">>>") && t == long.class && JTypes.promote(rt) == long.class) return null;
			int d = b.intValue();
			if (t == long.class) return op.equals("<<") ? a.longValue() << d : op.equals(">>") ? a.longValue() >> d : a.longValue() >>> d;
			if (t == int.class) return op.equals("<<") ? a.intValue() << d : op.equals(">>") ? a.intValue() >> d : a.intValue() >>> d;
			return null;
		}
		var t = JTypes.promote(lt, rt);
		if (t == double.class || t == float.class) {
			if (t == float.class) return null;
			double x = a.doubleValue(), y = b.doubleValue();
			return switch (op) {
				case "+" -> x + y; case "-" -> x - y; case "*" -> x * y; case "/" -> x / y; case "%" -> x % y;
				case "<" -> x < y; case ">" -> x > y; case "<=" -> x <= y; case ">=" -> x >= y; case "==" -> x == y; case "!=" -> x != y;
				default -> null;
			};
		}
		if (t == long.class) {
			long x = a.longValue(), y = b.longValue();
			if ((op.equals("/") || op.equals("%")) && y == 0) return null;
			return switch (op) {
				case "+" -> x + y; case "-" -> x - y; case "*" -> x * y; case "/" -> x / y; case "%" -> x % y;
				case "&" -> x & y; case "|" -> x | y; case "^" -> x ^ y;
				case "<" -> x < y; case ">" -> x > y; case "<=" -> x <= y; case ">=" -> x >= y; case "==" -> x == y; case "!=" -> x != y;
				default -> null;
			};
		}
		if (t == int.class) {
			int x = a.intValue(), y = b.intValue();
			if ((op.equals("/") || op.equals("%")) && y == 0) return null;
			return switch (op) {
				case "+" -> x + y; case "-" -> x - y; case "*" -> x * y; case "/" -> x / y; case "%" -> x % y;
				case "&" -> x & y; case "|" -> x | y; case "^" -> x ^ y;
				case "<" -> x < y; case ">" -> x > y; case "<=" -> x <= y; case ">=" -> x >= y; case "==" -> x == y; case "!=" -> x != y;
				default -> null;
			};
		}
		return null;
	}

	private static boolean isComparison(String op) {
		return switch (op) { case "<", ">", "<=", ">=", "==", "!=" -> true; default -> false; };
	}

	private static String negate(String op) {
		return switch (op) { case "<" -> ">="; case ">" -> "<="; case "<=" -> ">"; case ">=" -> "<"; case "==" -> "!="; default -> "=="; };
	}

	private void compareJump(JExpr.Binary b, boolean when, Label target) {
		var l = typeOf(b.left());
		var r = typeOf(b.right());
		// Condition du saut : l'opérateur tel quel pour sauter sur vrai, sa négation pour sauter sur faux
		var op = when ? b.op() : negate(b.op());
		Class<?> t;
		if (b.op().equals("==") || b.op().equals("!=")) {
			t = equalityKind(l, r);
			if (t == null) {
				// Égalité de références : opérandes en Object (l'opérateur ==(Object, Object) de javac), sans
				// caster le résultat effacé d'un générique (`box.get() == null`)
				if (b.right() instanceof JExpr.Lit lit && lit.value() == null) {
					emitAs(b.left(), Object.class);
					if (op.equals("==")) cb.ifnull(target); else cb.ifnonnull(target);
				} else if (b.left() instanceof JExpr.Lit lit && lit.value() == null) {
					emitAs(b.right(), Object.class);
					if (op.equals("==")) cb.ifnull(target); else cb.ifnonnull(target);
				} else {
					emitAs(b.left(), Object.class);
					emitAs(b.right(), Object.class);
					if (op.equals("==")) cb.if_acmpeq(target); else cb.if_acmpne(target);
				}
				return;
			}
		} else {
			t = JTypes.promote(l, r);
		}
		var k = kind(t);
		// Un int comparé à la constante 0, ou un booléen à false : sans la charger (if<cond>), comme javac
		var right = constant(b.right());
		if (k == TypeKind.INT && right instanceof Number zero && zero.intValue() == 0 || k == TypeKind.BOOLEAN && Boolean.FALSE.equals(right)) {
			emitAs(b.left(), t);
			ifZero(op, target);
			return;
		}
		emitAs(b.left(), t);
		emitAs(b.right(), t);
		if (k == TypeKind.INT || k == TypeKind.BOOLEAN) {
			switch (op) {
				case "<" -> cb.if_icmplt(target);
				case ">" -> cb.if_icmpgt(target);
				case "<=" -> cb.if_icmple(target);
				case ">=" -> cb.if_icmpge(target);
				case "==" -> cb.if_icmpeq(target);
				default -> cb.if_icmpne(target);
			}
			return;
		}
		// long : lcmp ; double/float : NaN rend toute comparaison fausse, comme javac (cmpg pour < et <=)
		boolean lessFamily = b.op().equals("<") || b.op().equals("<=");
		switch (k) {
			case LONG -> cb.lcmp();
			case DOUBLE -> { if (lessFamily) cb.dcmpg(); else cb.dcmpl(); }
			case FLOAT -> { if (lessFamily) cb.fcmpg(); else cb.fcmpl(); }
			default -> throw new Unsupported("comparaison sur " + t);
		}
		ifZero(op, target);
	}

	/** Le saut de `op` sur l'int du sommet de pile comparé à 0 (if<cond>). */
	private void ifZero(String op, Label target) {
		switch (op) {
			case "<" -> cb.iflt(target);
			case ">" -> cb.ifgt(target);
			case "<=" -> cb.ifle(target);
			case ">=" -> cb.ifge(target);
			case "==" -> cb.ifeq(target);
			default -> cb.ifne(target);
		}
	}

	/** `emit` avant chaque return de la méthode en cours (un seul par méthode). */
	public void beforeReturn(Runnable emit) {
		if (method.beforeReturn != null) throw new IllegalStateException("beforeReturn déjà posé dans " + method.name);
		method.beforeReturn = emit;
	}

	/** Retour d'une méthode de type `returnType` avec la valeur de `e` (null : `return;`). */
	public void emitReturn(JExpr e, Class<?> returnType) {
		if (method.beforeReturn != null) method.beforeReturn.run();
		if (e == null) {
			cb.return_();
		} else {
			emitAs(e, returnType);
			cb.return_(kind(returnType));
		}
		method.alive = false;
	}


	// ---- Conversions LeekScript, portées de JavaWriter (mêmes noms, même Java) ----

	// Talons des classes générées (`u_X` → AI_N$u_X), pour typer comme javac
	private java.util.Map<String, Class<?>> stubs = java.util.Map.of();
	// Le type générique des champs des classes utilisateur (`FunctionLeekValue<u_V> cb`), que les
	// talons n'ont pas : javac le lit dans le source, et run() d'un tel champ rend alors un u_V
	private final java.util.Map<java.lang.reflect.Field, GType> memberGenerics = new java.util.HashMap<>();

	public void setStubs(java.util.Map<String, Class<?>> stubs, List<ClassStubs.ClassSpec> specs) {
		entry.stubs = stubs;
		for (var spec : specs) {
			var stub = stubs.get(spec.typeName());
			for (var field : spec.fields()) {
				try {
					var generic = genericNamed(field.javaType());
					if (generic != null) entry.memberGenerics.put(stub.getField(field.name()), generic);
				} catch (Unsupported | NoSuchFieldException e) {
					// un nom que la racine en cours ne connaît pas : le champ reste effacé
				}
			}
		}
	}

	private GType memberGeneric(java.lang.reflect.Field f) {
		return entry.memberGenerics.get(f);
	}

	/**
	 * La classe d'un nom de type écrit par JavaWriter : talon d'une classe générée, sinon classe du
	 * runtime. Les talons des classes utilisateur sont rangés sous leur classe racine (`AI_N.u_X`,
	 * `AI_N_<module>.u_X`) : un nom simple est celui d'une classe de la racine en cours, comme en Java.
	 */
	public Class<?> typeNamed(String name) {
		var stubs = entry.stubs;
		var stub = stubs.get(name);
		if (stub == null && name.startsWith("u_")) stub = stubs.get(aiContext.desc.displayName() + "." + name);
		return stub != null ? stub : runtimeType(name);
	}

	/**
	 * Une classe du runtime par son nom simple, comme javac le résout dans la classe de l'IA : une
	 * classe membre héritée (NativeObjectLeekValue d'AI) passe avant les imports.
	 */
	public Class<?> runtimeType(String name) {
		// FunctionLeekValue<T> : effacé ; run() rend alors Object là où javac connaît T, et les
		// conversions que javac n'écrit pas (T vers un primitif…) font repasser le programme par lui
		if (name.startsWith("FunctionLeekValue<")) return leekscript.runner.values.FunctionLeekValue.class;
		if (!name.contains(".") && !name.contains("<")) {
			// (un module les importe d'AI : AIModule n'en déclare pas)
			var member = memberClasses(entry.aiContext.members).get(name);
			if (member != null) return member;
		}
		return JTypes.forName(name);
	}

	// Classes membres publiques ou protégées de la classe de l'IA et de ses parents, par nom simple
	private static final ClassValue<Map<String, Class<?>>> MEMBER_CLASSES = new ClassValue<>() {
		@Override
		protected Map<String, Class<?>> computeValue(Class<?> type) {
			var members = new java.util.HashMap<String, Class<?>>();
			for (var c = type; c != null; c = c.getSuperclass()) {
				for (var member : c.getDeclaredClasses()) {
					if (Modifier.isPublic(member.getModifiers()) || Modifier.isProtected(member.getModifiers())) members.putIfAbsent(member.getSimpleName(), member);
				}
			}
			return members;
		}
	};

	private static Map<String, Class<?>> memberClasses(Class<?> type) {
		return MEMBER_CLASSES.get(type);
	}

	/** Classe Java du type LeekScript, telle que JavaWriter l'écrit (getJavaPrimitiveName). */
	public Class<?> primitiveClass(Type type) {
		return typeNamed(type.getJavaPrimitiveName(version));
	}

	/** Classe de l'emplacement d'une locale ou d'un paramètre hors Box (cf LeekVariableDeclarationInstruction.getSlotJavaName). */
	public Class<?> slotClass(LeekVariableDeclarationInstruction declaration) {
		return typeNamed(declaration.getSlotJavaName(version));
	}

	/** Classe Java boxée du type LeekScript (getJavaName). */
	public Class<?> javaClass(Type type) {
		return typeNamed(type.getJavaName(version));
	}

	private static Type codegenType(Expression expression) {
		return JavaWriter.codegenType(expression);
	}

	/** L'IA, telle que JavaWriter.getAIThis() la désigne (`AI_N.this`, `AI_N_<module>.this.ai` dans un module). */
	public JExpr aiThis() {
		if (aiField != null) return new JExpr.Read(aiField);
		return context == aiContext ? new JExpr.This() : new JExpr.Outer(aiContext);
	}

	/**
	 * Charge l'instance de `target` : la classe en cours ou une classe qui l'englobe (`this$0`…), ou
	 * la racine d'un autre module, par le champ de la racine en cours qui la tient.
	 */
	private void loadInstance(ClassContext target) {
		cb.aload(0);
		for (var c = context; c != target; c = c.outer) {
			if (c.outer == null) {
				if (c != aiContext) throw new Unsupported("instance englobante introuvable");
				var reference = reference(target);
				cb.getfield(c.desc, reference.name(), JTypes.desc(reference.type()));
				return;
			}
			cb.getfield(c.desc, "this$0", c.outer.desc);
		}
	}

	// ---- v5 : une classe Java par module ----

	/** Vrai quand le programme s'écrit en plusieurs classes racines (v5, avec un module importé). */
	public boolean isMultiClass() {
		return entry.moduleWriters != null;
	}

	/**
	 * Accès d'un membre de premier niveau (fonction, globale, méthode d'initialisation) :
	 * privé dans la classe unique d'une IA, visible des autres classes du programme sinon (JavaWriter.privateMember).
	 */
	public int memberFlags() {
		return isMultiClass() ? 0 : java.lang.classfile.ClassFile.ACC_PRIVATE;
	}

	/** Crée l'écrivain de la classe de `module` (`desc`, de talon `stub`), qui étend AIModule. */
	public BytecodeWriter addModule(leekscript.compiler.bloc.Module module, ClassDesc desc, Class<?> stub) {
		if (entry != this) throw new IllegalStateException("addModule hors de l'écrivain de l'IA");
		if (moduleWriters == null) moduleWriters = new java.util.LinkedHashMap<>();
		var root = new ClassContext(desc, stub, leekscript.runner.AIModule.class, null);
		var writer = new BytecodeWriter(this, module, root);
		moduleWriters.put(module, writer);
		rootWriters.put(root, writer);
		hierarchy.put(desc, JTypes.desc(leekscript.runner.AIModule.class));
		// Son champ `ai`, l'IA sous le type de la classe de l'IA (`final AI ai = (AI) super.ai;`)
		var rootType = aiContext.members;
		writer.aiField = writer.field("ai", rootType, java.lang.classfile.ClassFile.ACC_FINAL);
		writer.initializeField(writer.aiField, new JExpr.Cast(rootType, new JExpr.Read(new MemberVar(new JExpr.This(), leekscript.runner.AIModule.class, "ai", leekscript.runner.AI.class))));
		return writer;
	}

	public java.util.Collection<BytecodeWriter> getModuleWriters() {
		return moduleWriters == null ? List.of() : moduleWriters.values();
	}

	/** L'écrivain de la classe qui porte les symboles de `owner` (celle de l'IA pour le module principal). */
	public BytecodeWriter writerOf(leekscript.compiler.bloc.Module owner) {
		if (!isMultiClass() || owner == null || owner.isMain()) return entry;
		var writer = entry.moduleWriters.get(owner);
		if (writer == null) throw new Unsupported("module sans classe");
		return writer;
	}

	/** La classe racine qui porte les symboles de `owner`. */
	public ClassContext rootOf(leekscript.compiler.bloc.Module owner) {
		return writerOf(owner).aiContext;
	}

	/** L'appel `owner.name(args)` d'une méthode de premier niveau du module `owner`, de signature connue. */
	public JExpr.Self self(leekscript.compiler.bloc.Module owner, String name, List<Class<?>> parameters, Class<?> returnType, List<JExpr> args) {
		return new JExpr.Self(rootOf(owner), name, parameters, returnType, args);
	}

	/**
	 * Le champ `name` d'un symbole de premier niveau de `owner` (globale, valeur de classe…) : par
	 * son nom simple dans sa propre classe (JavaWriter.ref vide), sinon dans la racine de son module.
	 */
	public FieldVar field(leekscript.compiler.bloc.Module owner, String name) {
		var root = rootOf(owner);
		if (root == aiContext) return field(name);
		var f = root.fields.get(name);
		if (f == null) throw new Unsupported("champ inconnu " + name);
		return f;
	}

	/** Module : son champ `ai` (l'IA sous le type de la classe de l'IA) ; null dans l'IA. */
	public FieldVar aiField() {
		return aiField;
	}

	/** Le champ de la racine en cours qui tient l'instance de la racine `target` (JavaWriter.ownerField). */
	public FieldVar reference(ClassContext target) {
		var reference = references.get(target);
		if (reference != null) return reference;
		// L'IA crée les siens d'avance (declareModuleFields) ; un module les reçoit de $link
		if (module == null) throw new Unsupported("classe racine sans champ");
		var other = entry.rootWriters.get(target);
		var name = other.module == null ? "$main" : "$" + other.module.tag();
		// Typé par le talon de la classe (celle de l'IA n'a pas le sien pour type de contexte)
		var type = entry.stubs.getOrDefault(target.desc.displayName(), target.type);
		var field = new FieldVar(aiContext, name, type);
		aiContext.fields.put(name, field);
		declareField(aiContext, builder -> builder.withField(name, target.desc, 0));
		references.put(target, field);
		return field;
	}

	/** Dans l'IA : `final AI_N_<module> $<module> = new AI_N_<module>(this);` par module, dans l'ordre des classes Java. */
	public void declareModuleFields() {
		for (var writer : getModuleWriters()) {
			var root = writer.aiContext;
			var name = "$" + writer.module.tag();
			var field = field(name, root.type, java.lang.classfile.ClassFile.ACC_FINAL);
			references.put(root, field);
			// (le talon d'un module a le constructeur `(AI ai)` de la vraie classe)
			initializeField(field, new JExpr.New(root.type, List.of(new JExpr.This())));
		}
	}

	/** `$link()` d'un module : les champs des autres classes racines qu'il lit, pris dans le registre de l'IA. */
	public void writeLink() {
		writeMethod("$link", java.lang.classfile.ClassFile.ACC_PUBLIC, List.of(), void.class, () -> {
			for (var e : references.entrySet()) {
				var other = entry.rootWriters.get(e.getKey());
				var type = e.getValue().type();
				JExpr value = other.module == null
					? new JExpr.Cast(type, new JExpr.Cast(leekscript.runner.AI.class, aiThis()))
					: new JExpr.Cast(type, new JExpr.Call(aiThis(), "getModule", List.of(JExpr.of(other.module.tag()))));
				emitStatement(new JExpr.Assign(e.getValue(), value));
			}
		});
	}

	/** La classe racine est écrite : plus de champ (cf functionValue). */
	public void markBuilt() {
		built = true;
	}

	// Méthodes d'accès aux méthodes protégées de l'IA depuis ses classes internes (`access$N`), écrites à la fin
	private final java.util.LinkedHashMap<Method, String> accessors = new java.util.LinkedHashMap<>();

	private String accessor(Resolver.Resolved m) {
		return accessors.computeIfAbsent((Method) m.executable(), k -> "access$" + accessors.size());
	}

	private MethodTypeDesc accessorDesc(Resolver.Resolved m) {
		return accessorDesc(aiContext.desc, (Method) m.executable());
	}

	/** `(Self self, params) -> R` d'une méthode d'accès à `method`. */
	private static MethodTypeDesc accessorDesc(ClassDesc self, Method method) {
		var params = new ArrayList<ClassDesc>();
		params.add(self);
		for (var p : method.getParameterTypes()) params.add(JTypes.desc(p));
		return MethodTypeDesc.of(JTypes.desc(method.getReturnType()), params);
	}

	/** Les accès aux `super.m()` de la classe en cours : `static R access$N01(X self, params) { return self.super.m(params); }`. */
	public void writeSuperAccessors(java.lang.classfile.ClassBuilder builder) {
		if (context.superAccessors.isEmpty()) return;
		var parent = JTypes.desc(context.members.getSuperclass());
		for (var entry : context.superAccessors.entrySet()) writeAccessor(builder, entry.getValue(), context.desc, entry.getKey(), parent, true);
	}

	/** Les méthodes d'accès demandées : `static R access$N(AI_N self, params) { return self.m(params); }`. */
	public void writeAccessors(java.lang.classfile.ClassBuilder builder) {
		for (var entry : accessors.entrySet()) writeAccessor(builder, entry.getValue(), aiContext.desc, entry.getKey(), aiContext.desc, false);
	}

	/** `static R name(Self self, params) { return self.m(params); }`, par invokespecial (`super.m`) ou invokevirtual. */
	private static void writeAccessor(java.lang.classfile.ClassBuilder builder, String name, ClassDesc self, Method method, ClassDesc owner, boolean special) {
		builder.withMethodBody(name, accessorDesc(self, method), java.lang.classfile.ClassFile.ACC_STATIC | java.lang.classfile.ClassFile.ACC_SYNTHETIC, code -> {
			code.aload(0);
			int slot = 1;
			for (var p : method.getParameterTypes()) {
				code.loadLocal(kind(p), slot);
				slot += kind(p).slotSize();
			}
			var own = new ClassDesc[method.getParameterCount()];
			for (int i = 0; i < own.length; i++) own[i] = JTypes.desc(method.getParameterTypes()[i]);
			var type = MethodTypeDesc.of(JTypes.desc(method.getReturnType()), own);
			if (special) code.invokespecial(owner, method.getName(), type); else code.invokevirtual(owner, method.getName(), type);
			if (method.getReturnType() == void.class) code.return_(); else code.return_(kind(method.getReturnType()));
		});
	}

	/** La classe englobante (ou courante) où Java trouve la méthode `name` appelée sans receveur. */
	private ClassContext methodScope(String name) {
		for (var c = context; c != null; c = c.outer) {
			if (Resolver.hasMethod(c.members, name)) return c;
		}
		throw new Unsupported("méthode inconnue " + name);
	}

	public List<JExpr> exprs(MainLeekBlock mainblock, List<? extends Expression> list) {
		var r = new ArrayList<JExpr>(list.size());
		for (var e : list) r.add(expr(mainblock, e));
		return r;
	}

	public JExpr expr(MainLeekBlock mainblock, Expression e) {
		return e.toBytecode(mainblock, this);
	}

	public JExpr getBoolean(MainLeekBlock mainblock, Expression expression) {
		var type = codegenType(expression);
		if (type == Type.BOOL) return expr(mainblock, expression);
		if (type == Type.INT) return new JExpr.Binary("!=", expr(mainblock, expression), JExpr.of(0l));
		if (LeekArrayAccess.primitiveReadV4(mainblock, expression, Type.BOOL) instanceof LeekArrayAccess access) return access.primitiveReadV4(mainblock, this, false);
		return JExpr.call("bool", expr(mainblock, expression));
	}

	public JExpr getString(MainLeekBlock mainblock, Expression expression) {
		if (codegenType(expression) == Type.STRING) return expr(mainblock, expression);
		// Dans une classe, `string(` nu viserait celle de NativeObjectLeekValue : celle de l'IA
		if (mainblock.getWordCompiler().getCurrentClass() != null) return new JExpr.Call(aiThis(), "string", List.of(expr(mainblock, expression)));
		return JExpr.call("string", expr(mainblock, expression));
	}

	/** La classe courante passée aux accès dynamiques (getCurrentClassVariable) : null hors d'une classe. */
	public JExpr classVariable(MainLeekBlock mainblock) {
		var name = mainblock.getWordCompiler().getCurrentClassVariable();
		return name == null ? JExpr.nul() : new JExpr.Read(fieldNamed(name));
	}

	/**
	 * Le début d'un foreach : `final var $ar = ops(<conteneur>, n); if (isIterable($ar)) {` ; rend
	 * l'emplacement de `$ar`, et `end` reçoit le saut quand le conteneur n'est pas itérable.
	 */
	public LocalVar foreachContainer(JExpr container, int operations, Label end) {
		JExpr value = JExpr.call("ops", container, JExpr.of(operations));
		var ar = declare(new Object(), typeOf(value), "$ar");
		emitStatement(new JExpr.Assign(ar, value));
		jump(JExpr.call("isIterable", new JExpr.Read(ar)), false, end);
		return ar;
	}

	/** `var $i = iterator($ar);` */
	public LocalVar foreachIterator(LocalVar ar) {
		var it = declare(new Object(), java.util.Iterator.class, "$i");
		emitStatement(new JExpr.Assign(it, JExpr.call("iterator", new JExpr.Read(ar))));
		return it;
	}

	/** `while ($i.hasNext()) { var $v = $i.next();` : le test (étiquette `test`) puis l'entrée courante. */
	public LocalVar foreachNext(LocalVar it, Label test, Label end) {
		bind(test);
		jump(new JExpr.Call(new JExpr.Read(it), "hasNext", List.of()), false, end);
		var v = declare(new Object(), java.util.Map.Entry.class, "$v");
		emitStatement(new JExpr.Assign(v, new JExpr.Cast(java.util.Map.Entry.class, new JExpr.Call(new JExpr.Read(it), "next", List.of()))));
		return v;
	}

	/** Les locales d'un parcours indexé de foreach (cf AI.foreachIterator) : l'itérateur, ou le tableau lui-même, et l'index. */
	public record IndexedForeach(LocalVar iterator, LocalVar index) {}

	/** `var $i = foreachIterator($ar); int $k = 0;` */
	public IndexedForeach foreachIndexed(LocalVar ar) {
		var it = declare(new Object(), Object.class, "$i");
		emitStatement(new JExpr.Assign(it, JExpr.call("foreachIterator", new JExpr.Read(ar))));
		var index = declare(new Object(), int.class, "$k");
		emitStatement(new JExpr.Assign(index, JExpr.of(0)));
		return new IndexedForeach(it, index);
	}

	/** `while (foreachHasNext($i, $k)) {` : le test, sous l'étiquette `test`. */
	public void foreachIndexedTest(IndexedForeach f, Label test, Label end) {
		bind(test);
		jump(JExpr.call("foreachHasNext", new JExpr.Read(f.iterator), new JExpr.Read(f.index)), false, end);
	}

	/** `$k++` */
	private static JExpr foreachStep(IndexedForeach f) {
		return new JExpr.Inc(f.index, true, false);
	}

	/** `foreachValue($i, $k++)` : la valeur suivante. */
	public JExpr foreachIndexedValue(IndexedForeach f) {
		return JExpr.call("foreachValue", new JExpr.Read(f.iterator), foreachStep(f));
	}

	/** `var $v = foreachEntry($i);` : l'entrée suivante, ou le tableau. */
	public LocalVar foreachIndexedEntry(IndexedForeach f) {
		var v = declare(new Object(), Object.class, "$v");
		emitStatement(new JExpr.Assign(v, JExpr.call("foreachEntry", new JExpr.Read(f.iterator))));
		return v;
	}

	/** `foreachKey($v, $k)` */
	public JExpr foreachIndexedKey(IndexedForeach f, LocalVar entry) {
		return JExpr.call("foreachKey", new JExpr.Read(entry), new JExpr.Read(f.index));
	}

	/** `foreachEntryValue($v, $k++)` : incrémente `$k`, donc à lire APRÈS {@link #foreachIndexedKey}. */
	public JExpr foreachIndexedEntryValue(IndexedForeach f, LocalVar entry) {
		return JExpr.call("foreachEntryValue", new JExpr.Read(entry), foreachStep(f));
	}

	/** openCastObject : `realBox(x)` vers Double, un cast sinon. */
	public JExpr castObject(String javaType, JExpr e) {
		if (javaType.equals("Double")) return JExpr.call("realBox", e);
		return new JExpr.Cast(typeNamed(javaType), e);
	}

	public JExpr getInt(MainLeekBlock mainblock, Expression expression) {
		if (codegenType(expression) == Type.INT) return expr(mainblock, expression);
		return JExpr.call("longint", expr(mainblock, expression));
	}

	public JExpr compileTyped(MainLeekBlock mainblock, Expression expression) {
		return compileTyped(mainblock, expression, expression.getType());
	}

	/** cf JavaWriter.writeCastReceiver. */
	public JExpr castReceiver(MainLeekBlock mainblock, Expression receiver) {
		var e = expr(mainblock, receiver);
		return leekscript.compiler.expression.LeekFunctionCall.callsArrayElement(receiver) ? new JExpr.Cast(javaClass(receiver.getType()), e) : e;
	}

	public JExpr compileTyped(MainLeekBlock mainblock, Expression expression, Type type) {
		if (JavaWriter.convertsForTypedDestination(mainblock, expression, type)) return compileConvertTyped(mainblock, 0, expression, type);
		return expr(mainblock, expression);
	}

	public JExpr compileClone(MainLeekBlock mainblock, Expression e) {
		var t = e.getType();
		if (t == Type.NULL || t == Type.BOOL || t.isNumber() || t == Type.STRING) return expr(mainblock, e);
		return JExpr.call("copy", expr(mainblock, e));
	}

	public JExpr compileLoad(MainLeekBlock mainblock, Expression e) {
		var t = e.getType();
		if (t == Type.NULL || t == Type.BOOL || t.isNumber() || t == Type.STRING || t.isArray()) return expr(mainblock, e);
		return JExpr.call("load", expr(mainblock, e));
	}

	/** compileDefaultValue : la valeur par défaut d'un paramètre ; `null` reste null, casté pour être typé. */
	public JExpr compileDefaultValue(MainLeekBlock mainblock, int index, Expression value, Type type) {
		if (value.getType() == Type.NULL) {
			var e = expr(mainblock, value);
			return type != Type.ANY && !type.isPrimitive() ? new JExpr.Cast(primitiveClass(type), e) : e;
		}
		return compileConvertTyped(mainblock, index, value, type);
	}

	public JExpr compileConvert(MainLeekBlock mainblock, int index, Expression value, Type type) {
		return compileConvert(mainblock, index, value, type, false);
	}

	public JExpr compileConvertTyped(MainLeekBlock mainblock, int index, Expression value, Type type) {
		return compileConvert(mainblock, index, value, type, true);
	}

	private static boolean convertsAsIs(Type valueType, Type type) {
		return type != Type.BIG_INT && type.accepts(valueType) == CastType.EQUALS;
	}

	private JExpr compileConvert(MainLeekBlock mainblock, int index, Expression value, Type type, boolean typed) {
		JavaWriter.setLiteralTarget(value, type);
		// big_integer (#bigint) : un cast s'il l'est déjà (le Java d'une opération rend Number/Object), valueOf sinon
		if (type == Type.BIG_INT) {
			if (value.getType() == Type.BIG_INT) return new JExpr.Cast(leekscript.runner.values.BigIntegerValue.class, expr(mainblock, value));
			return bigIntegerValueOf(expr(mainblock, value));
		}
		if (value.getType() == Type.BIG_INT && (type == Type.INT || type == Type.REAL)) {
			return new JExpr.Call(new JExpr.Cast(Number.class, expr(mainblock, value)), type == Type.INT ? "longValue" : "doubleValue", List.of());
		}
		// v5 non strict : calcul réel sur des cases converti en nombre (cf JavaWriter.compileConvert)
		if (ZeroReads.converts(mainblock, value, type)) {
			var tree = ZeroReads.bytecode(mainblock, this, value);
			return type == Type.INT ? new JExpr.Cast(long.class, tree) : tree;
		}
		if (type == Type.REAL && value.getType().isIntOrReal()) {
			return new JExpr.Call(new JExpr.Cast(Number.class, expr(mainblock, value)), "doubleValue", List.of());
		}
		if (type == Type.INT && value.getType().isIntOrReal()) {
			return new JExpr.Call(new JExpr.Cast(Number.class, expr(mainblock, value)), "longValue", List.of());
		}
		if (convertsAsIs(value.getType(), type) && !(typed && JavaWriter.convertsForTypedDestination(mainblock, value, type))) {
			return expr(mainblock, value);
		}
		// v5 non strict : case lue `T | null` vers son genre (cf JavaWriter.compileConvert)
		var primitiveRead = LeekArrayAccess.primitiveReadV4(mainblock, value, type);
		if (primitiveRead != null) return primitiveRead.primitiveReadV4(mainblock, this, false);
		var converter = containerConverter(type);
		if (converter != null) {
			JExpr converted = JExpr.call(converter, JExpr.of(index), expr(mainblock, value));
			// v5, valeur any : `checkContent(<conversion>, $contentN)`, le ContentType du type déclaré
			var code = leekscript.compiler.JavaWriter.contentCheckCode(value.getType(), type, version);
			if (code != null) converted = JExpr.call("checkContent", converted, new JExpr.Read(contentType(code, type.assertNotNull())));
			return converted;
		}
		if (type == Type.INT) {
			if (value.getType() == Type.REAL) return new JExpr.Cast(long.class, new JExpr.Cast(double.class, expr(mainblock, value)));
			return JExpr.call(numberConversion(mainblock, value, "longint"), expr(mainblock, value));
		}
		if (type == Type.REAL) {
			if (value.getType() == Type.INT) return new JExpr.Cast(double.class, new JExpr.Cast(long.class, expr(mainblock, value)));
			return JExpr.call(numberConversion(mainblock, value, "real"), expr(mainblock, value));
		}
		if (type == Type.BOOL) return getBoolean(mainblock, value);
		// int?, real?
		if (type instanceof CompoundType ct && ct.getTypes().size() == 2 && ct.containsNull()) {
			for (var t : ct.getTypes()) {
				if (t == Type.NULL) continue;
				if (t == Type.REAL && value.getType() == Type.INT) return new JExpr.Cast(double.class, new JExpr.Cast(long.class, expr(mainblock, value)));
				if (t == Type.INT && value.getType() == Type.REAL) return new JExpr.Cast(long.class, new JExpr.Cast(double.class, expr(mainblock, value)));
				if (t == Type.INT) return JExpr.call("longintOrNull", expr(mainblock, value));
				if (t == Type.REAL) return JExpr.call("realOrNull", expr(mainblock, value));
			}
		}
		if (type != Type.ANY) {
			var v = expr(mainblock, value);
			if (!type.isPrimitive()) v = new JExpr.Cast(Object.class, v);
			return castTo(type, v);
		}
		return expr(mainblock, value);
	}

	// Champs statiques de la classe racine et leur valeur, posée par son <clinit> : les ContentType des
	// contrôles de contenu (JavaWriter.contentTypeFields), les contenus de fichiers trop longs pour une constante
	private final java.util.LinkedHashMap<StaticVar, JExpr> staticInitializers = new java.util.LinkedHashMap<>();
	private final java.util.LinkedHashMap<String, StaticVar> contentTypes = new java.util.LinkedHashMap<>();
	private final java.util.LinkedHashMap<String, StaticVar> fileFields = new java.util.LinkedHashMap<>();

	/** Un champ statique final de la classe racine, de valeur `value`. */
	private StaticVar staticField(String name, Class<?> type, int flags, JExpr value) {
		var field = new StaticVar(aiContext.desc, name, type);
		declareField(aiContext, builder -> builder.withField(name, JTypes.desc(type), flags | java.lang.classfile.ClassFile.ACC_STATIC | java.lang.classfile.ClassFile.ACC_FINAL));
		staticInitializers.put(field, value);
		return field;
	}

	/**
	 * Le contenu d'un fichier lu à la compilation (LeekFileContent), porté par le champ `field` de
	 * l'IA : en une constante comme javac l'inline, sinon par un champ de la classe racine (celui de
	 * l'IA, ou dans un module sa copie `file_N`, cf JavaWriter.fileField), `String.join` de ses morceaux.
	 */
	public JExpr fileContent(String field, String content) {
		var value = longString(content);
		if (value instanceof JExpr.Lit) return value;
		var f = fileFields.get(field);
		if (f == null) {
			var name = module == null ? field : "file_" + fileFields.size();
			f = staticField(name, String.class, module == null ? java.lang.classfile.ClassFile.ACC_PRIVATE : 0, value);
			fileFields.put(field, f);
		}
		return new JExpr.Read(f);
	}

	/** Une chaîne quelconque comme LeekFileContent.javaString l'écrit : le littéral, ou `String.join` de ses morceaux s'il dépasse une constante. */
	public static JExpr longString(String content) {
		var chunks = leekscript.compiler.expression.LeekFileContent.chunks(content);
		if (chunks.size() == 1) return JExpr.of(content);
		var args = new ArrayList<JExpr>();
		args.add(JExpr.of(""));
		for (var chunk : chunks) args.add(JExpr.of(chunk));
		return new JExpr.StaticCall(String.class, "join", args);
	}

	/** Le champ `$contentN` du ContentType de code Java `code` (celui de `container`), créé à la première demande. */
	private StaticVar contentType(String code, Type container) {
		var field = contentTypes.get(code);
		if (field != null) return field;
		field = staticField("$content" + contentTypes.size(), leekscript.runner.ContentType.class, java.lang.classfile.ClassFile.ACC_PRIVATE, contentTypeValue(container));
		contentTypes.put(code, field);
		return field;
	}

	/** Le ContentType d'un type déclaré, comme JavaWriter.contentTypeCode l'écrit ; null : il accepte toute valeur. */
	private JExpr contentTypeValue(Type type) {
		var ct = leekscript.runner.ContentType.class;
		if (type == Type.INT) return new JExpr.GetStatic(ct, "INT");
		if (type == Type.REAL) return new JExpr.GetStatic(ct, "REAL");
		if (type == Type.BIG_INT) return new JExpr.GetStatic(ct, "BIG_INT");
		if (type == Type.BOOL) return new JExpr.GetStatic(ct, "BOOL");
		if (type == Type.STRING) return new JExpr.GetStatic(ct, "STRING");
		if (type == Type.NULL) return new JExpr.GetStatic(ct, "NULL");
		if (type instanceof leekscript.common.ArrayType at) return new JExpr.StaticCall(ct, "array", List.of(contentTypeOrAny(at.element())));
		if (type instanceof leekscript.common.SetType st) return new JExpr.StaticCall(ct, "set", List.of(contentTypeOrAny(st.element())));
		if (type instanceof leekscript.common.MapType mt) return new JExpr.StaticCall(ct, "map", List.of(contentTypeOrAny(mt.key()), contentTypeOrAny(mt.element())));
		if (type instanceof leekscript.common.IntervalType) return new JExpr.GetStatic(ct, "INTERVAL");
		if (type instanceof leekscript.common.FunctionType) return new JExpr.GetStatic(ct, "FUNCTION");
		if (type instanceof leekscript.common.ClassValueType) return new JExpr.GetStatic(ct, "CLASS");
		if (type instanceof leekscript.common.ClassType c) {
			return new JExpr.StaticCall(ct, "instance", List.of(new JExpr.ClassLit(typeNamed(c.getJavaName(version))), JExpr.of(c.getClassDeclaration().getName())));
		}
		if (type instanceof CompoundType compound && !(type instanceof leekscript.common.VersionsType)) {
			// Les membres dans l'ordre de leur code Java, comme JavaWriter
			var members = new java.util.TreeMap<String, JExpr>();
			for (var member : compound.getTypes()) {
				var code = leekscript.compiler.JavaWriter.contentTypeCode(member, version);
				if (code == null) return null;
				members.put(code, contentTypeValue(member));
			}
			if (members.size() != compound.getTypes().size()) throw new Unsupported("union de membres de même code");
			var args = new ArrayList<JExpr>();
			args.add(JExpr.of(type.toString()));
			args.addAll(members.values());
			return new JExpr.StaticCall(ct, "union", args);
		}
		return null;
	}

	private JExpr contentTypeOrAny(Type type) {
		var value = contentTypeValue(type);
		return value != null ? value : new JExpr.GetStatic(leekscript.runner.ContentType.class, "ANY");
	}

	// Constantes boxées (Long, Double) : un champ statique final de la classe racine par valeur, rempli par
	// son <clinit> (un `Long.valueOf(1000)` alloue à chaque passage hors du cache -128..127)
	private final java.util.LinkedHashMap<Object, StaticVar> boxedConstants = new java.util.LinkedHashMap<>();
	private boolean staticInitWritten = false;
	// Plafond : 9 octets de <clinit> et ~4 entrées du pool de constantes par champ. Sans lui, une IA à
	// quelques milliers de constantes distinctes (tableaux de données) dépasse les 64 Ko du <clinit>.
	private static final int MAX_BOXED_CONSTANTS = 2048;

	/** Charge la constante boxée `value` depuis son champ ; faux (rien d'émis) si le <clinit> est déjà écrit ou plein. */
	private boolean loadBoxedConstant(Object value) {
		var field = boxedConstants.get(value);
		if (field == null) {
			if (staticInitWritten || boxedConstants.size() >= MAX_BOXED_CONSTANTS) return false;
			var name = "$k" + boxedConstants.size();
			var type = value.getClass();
			field = new StaticVar(aiContext.desc, name, type);
			declareField(aiContext, builder -> builder.withField(name, JTypes.desc(type), java.lang.classfile.ClassFile.ACC_STATIC | java.lang.classfile.ClassFile.ACC_FINAL | java.lang.classfile.ClassFile.ACC_SYNTHETIC));
			boxedConstants.put(value, field);
		}
		cb.getstatic(field.owner(), field.name(), JTypes.desc(field.type()));
		return true;
	}

	// v1 : cf JavaWriter.rawReturnFlagV1 ; les drapeaux rr_, posés par le <clinit>
	private final java.util.LinkedHashMap<leekscript.compiler.bloc.FunctionBlock, StaticVar> rawReturnFlags = new java.util.LinkedHashMap<>();

	/** v1 : cf JavaWriter.markBoxedReturnV1. */
	public void markBoxedReturnV1(leekscript.compiler.bloc.FunctionBlock function) {
		if (function != null && function.markBoxedReturnV1() && staticInitWritten && rawReturnFlags.containsKey(function)) {
			throw new IllegalStateException("appel de " + function.getName() + " écrit après son drapeau rr_");
		}
	}

	/** v1 : cf JavaWriter.rawReturnFlagV1 ; le champ statique `rr_<nom>`. */
	public StaticVar rawReturnFlagV1(leekscript.compiler.bloc.FunctionBlock function) {
		return rawReturnFlags.computeIfAbsent(function, f -> {
			var name = "rr_" + f.getInternalName();
			declareField(aiContext, builder -> builder.withField(name, JTypes.desc(boolean.class), java.lang.classfile.ClassFile.ACC_PRIVATE | java.lang.classfile.ClassFile.ACC_STATIC | java.lang.classfile.ClassFile.ACC_FINAL));
			return new StaticVar(aiContext.desc, name, boolean.class);
		});
	}

	/** `<clinit>` de la classe racine : ses champs statiques (cf staticField, loadBoxedConstant). Rien sans eux. */
	public void writeStaticInit(java.lang.classfile.ClassBuilder builder) {
		staticInitWritten = true;
		if (staticInitializers.isEmpty() && boxedConstants.isEmpty() && rawReturnFlags.isEmpty()) return;
		builder.withMethodBody(ConstantDescs.CLASS_INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void), java.lang.classfile.ClassFile.ACC_STATIC, code -> {
			var saved = method;
			var savedCb = cb;
			method = new MethodState();
			try {
				begin(code, 0, void.class);
				for (var e : boxedConstants.entrySet()) {
					var field = e.getValue();
					code.loadConstant((java.lang.constant.ConstantDesc) e.getKey());
					box(JTypes.unbox(field.type()));
					code.putstatic(field.owner(), field.name(), JTypes.desc(field.type()));
				}
				for (var e : staticInitializers.entrySet()) {
					var field = e.getKey();
					emitAs(e.getValue(), field.type());
					code.putstatic(field.owner(), field.name(), JTypes.desc(field.type()));
				}
				for (var e : rawReturnFlags.entrySet()) {
					var field = e.getValue();
					code.loadConstant(e.getKey().hasBoxedReturnV1() ? 0 : 1);
					code.putstatic(field.owner(), field.name(), JTypes.desc(field.type()));
				}
				code.return_();
			} finally {
				method = saved;
				cb = savedCb;
			}
		});
	}

	private String containerConverter(Type type) {
		if (type.isArray()) return version >= 4 ? "toArray" : "toLegacyArray";
		if (type.isArrayOrNull()) return version >= 4 ? "toArrayOrNull" : "toLegacyArrayOrNull";
		if (type.isMap()) return "toMap";
		if (type.isMapOrNull()) return "toMapOrNull";
		if (type.isSet()) return "toSet";
		if (type.isSetOrNull()) return "toSetOrNull";
		return null;
	}

	private static String numberConversion(MainLeekBlock mainblock, Expression value, String function) {
		if (LanguageFeature.NULL_TO_NUMBER_ERROR.enabledIn(mainblock.getVersion()) && value.getType().canBeNull()) return function + "NotNull";
		return function;
	}

	/** Conversion du résultat Object d'une opération (add, sub…) vers `castType` (openResultConversion). */
	public JExpr resultConversion(Type castType, JExpr call) {
		var c = callConversion(castType.assertNotNull() == Type.BIG_INT ? Type.BIG_INT : castType, call);
		if (c != null) return c;
		if (castType != Type.ANY) return new JExpr.Cast(primitiveClass(castType), call);
		return call;
	}

	/** openFieldResultConversion. */
	public JExpr fieldResultConversion(Type castType, JExpr call) {
		if (castType == Type.BOOL) return JExpr.call("bool", call);
		var c = callConversion(castType, call);
		return c != null ? c : call;
	}

	/** `longint`/`real`/`BigIntegerValue.valueOf` de `call` vers `castType`, null sans conversion (cf JavaWriter.callConversionPrefix). */
	public JExpr callConversion(Type castType, JExpr call) {
		if (castType == Type.INT) return JExpr.call("longint", call);
		if (castType == Type.REAL) return JExpr.call("real", call);
		// `/` d'un big_integer rend un double : valueOf convertit, et rend un big_integer tel quel
		if (castType == Type.BIG_INT) return bigIntegerValueOf(call);
		return null;
	}

	/** `BigIntegerValue.valueOf(ai, e)` : e converti en big_integer (rendu tel quel s'il l'est déjà). */
	public JExpr bigIntegerValueOf(JExpr e) {
		return new JExpr.StaticCall(leekscript.runner.values.BigIntegerValue.class, "valueOf", List.of(aiThis(), e));
	}

	private static final leekscript.compiler.JavaWriter DEFAULT_PROBE = new leekscript.compiler.JavaWriter(false, "PROBE", true);
	private static final java.util.regex.Pattern NEW_DEFAULT = java.util.regex.Pattern.compile("new (\\w+)\\(PROBE\\.this\\)");

	/** La valeur par défaut d'un type, lue du Java de Type.getDefaultValue : un littéral ou `new X(ai)`. */
	public JExpr defaultValue(Type type) {
		var java = type.getDefaultValue(DEFAULT_PROBE, version);
		switch (java) {
			case "null": return JExpr.nul();
			case "0l": return JExpr.of(0l);
			case "0.0": return JExpr.of(0.0);
			case "false": return JExpr.of(false);
			case "\"\"": return JExpr.of("");
			case "new BigIntegerValue(PROBE.this, 0)": return new JExpr.New(leekscript.runner.values.BigIntegerValue.class, List.of(aiThis(), JExpr.of(0)));
		}
		var m = NEW_DEFAULT.matcher(java);
		if (m.matches()) return new JExpr.New(typeNamed(m.group(1)), List.of(aiThis()));
		throw new Unsupported("valeur par défaut " + java);
	}

	/** JavaWriter.writeCoercedElement. */
	public JExpr coercedElement(MainLeekBlock mainblock, Type elementType, Expression value) {
		if (elementType.isPrimitiveNumber()) return compileConvert(mainblock, 0, value, elementType);
		if (leekscript.compiler.JavaWriter.convertsToBigInt(elementType, value)) return compileConvert(mainblock, 0, value, Type.BIG_INT);
		return element(mainblock, elementType, value);
	}

	/** writeElement : une valeur insérée dans un conteneur d'élément typé, contrôlée non nulle si besoin. */

	public JExpr element(MainLeekBlock mainblock, Type elementType, Expression value) {
		if (leekscript.compiler.JavaWriter.checksNullElement(mainblock, elementType, value)) {
			var name = JTypes.javaStringValue(leekscript.compiler.expression.LeekFileContent.javaString(elementType.toString()));
			return JExpr.call("nonNullElement", expr(mainblock, value), JExpr.of(name));
		}
		return expr(mainblock, value);
	}
}
