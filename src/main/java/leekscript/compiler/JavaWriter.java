package leekscript.compiler;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.TreeMap;
import java.util.stream.Collectors;

import leekscript.util.Json;

import leekscript.compiler.bloc.AbstractLeekBlock;
import leekscript.compiler.bloc.FunctionBlock;
import leekscript.common.ArrayType;
import leekscript.common.ClassType;
import leekscript.common.ClassValueType;
import leekscript.common.IntervalType;
import leekscript.common.MapType;
import leekscript.common.SetType;
import leekscript.common.VersionsType;
import leekscript.common.CompoundType;
import leekscript.common.FunctionType;
import leekscript.common.LanguageFeature;
import leekscript.common.Type;
import leekscript.common.Type.CastType;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.bloc.Module;
import leekscript.compiler.expression.Expression;
import leekscript.compiler.expression.LeekArray;
import leekscript.compiler.expression.LeekArrayAccess;
import leekscript.compiler.expression.ZeroReads;
import leekscript.compiler.expression.LeekMap;
import leekscript.compiler.expression.LeekAnonymousFunction;
import leekscript.compiler.expression.LeekFileContent;
import leekscript.compiler.expression.LeekExpression;
import leekscript.compiler.expression.LeekFunctionCall;
import leekscript.compiler.expression.LeekVariable;
import leekscript.compiler.expression.LeekVariable.VariableType;
import leekscript.compiler.expression.Operators;
import leekscript.runner.AI;
import leekscript.runner.CallableVersion;
import leekscript.runner.LeekFunctions;

public class JavaWriter {

	private final StringBuilder mCode;
	private final StringBuilder mLinesFile;
	private int mLine;
	private final TreeMap<Integer, LineMapping> mLines = new TreeMap<>();
	private final HashMap<AIFile, Integer> mFiles = new HashMap<>();
	private final ArrayList<AIFile> mFilesList = new ArrayList<>();
	private final boolean mWithDebug;
	private final String className;
	public AbstractLeekBlock currentBlock = null;
	public HashMap<String, ArrayList<CallableVersion>> genericFunctions = new HashMap<>();
	// Enveloppes générées pour un appel depuis un fichier strict (cf generateGenericFunction)
	private final HashSet<String> strictGenericFunctions = new HashSet<>();
	// Méthodes `dispatch_<m>_<n>` des appels de méthode de bibliothèque sur un receveur non typé, par nom
	private final TreeMap<String, StandardDispatch.Dispatch> dispatchFunctions = new TreeMap<>();
	// Lectures `o.x` d'un champ des classes de l'utilisateur sur un receveur non typé, par nom de champ (cf UserDispatch)
	private final TreeMap<String, java.util.List<UserDispatch.FieldBranch>> fieldFunctions = new TreeMap<>();
	public LinkedHashSet<LeekFunctions> anonymousSystemFunctions = new LinkedHashSet<>();
	public LinkedHashSet<FunctionBlock> anonymousUserFunctions = new LinkedHashSet<>();
	// champs temporaires des expressions `match` (un par match, déclarés au niveau classe
	// pour permettre l'évaluation unique du sujet via une assignation-expression en position d'expression).
	private final HashSet<Integer> matchTemps = new HashSet<>();
	private boolean operationsEnabled = true;
	public boolean lastInstruction = false;
	public Options options;

	// Une classe Java par module (v5) : l'écrivain de la classe de l'IA (`entry`, lui-même pour
	// celle-ci) tient ceux des classes de module. `module` est null pour la classe de l'IA.
	private final JavaWriter entry;
	private final Module module;
	private LinkedHashMap<Module, JavaWriter> moduleWriters = null;
	// Modules dont cette classe lit un symbole : un champ chacun, câblé par l'IA
	private final LinkedHashSet<Module> referencedModules = new LinkedHashSet<>();
	private boolean referencesEntry = false;

	public JavaWriter(boolean debug, String className, boolean enableOperations) {
		mCode = new StringBuilder();
		mLinesFile = new StringBuilder();
		mLine = 1;
		mWithDebug = debug;
		this.className = className;
		this.operationsEnabled = enableOperations;
		this.entry = this;
		this.module = null;
	}

	private JavaWriter(JavaWriter entry, Module module) {
		mCode = new StringBuilder();
		mLinesFile = entry.mLinesFile; // jamais écrit : les lignes d'un module vont dans le fichier de l'IA
		mLine = 1;
		mWithDebug = entry.mWithDebug;
		this.className = moduleClassName(entry.className, module);
		this.operationsEnabled = entry.operationsEnabled;
		this.options = entry.options;
		this.entry = entry;
		this.module = module;
	}

	/**
	 * Nom de la classe Java du module `module` dans le programme de classe `entryClass`. Celle d'un
	 * module de package ne porte pas le nom du programme : son Java est le même pour tous les
	 * programmes qui importent le package.
	 */
	public static String moduleClassName(String entryClass, Module module) {
		return (module.isInPackage() ? PACKAGE_CLASS_PREFIX : entryClass + "_") + module.tag();
	}

	/** Les classes d'IA s'appellent `AI_<empreinte en base 36>` : pas de majuscule, pas de heurt. */
	public static final String PACKAGE_CLASS_PREFIX = "AI_P_";

	/** Vrai tant que le programme s'écrit en une seule classe Java (v1-4, ou v5 sans import). */
	private boolean singleClass() {
		return entry.moduleWriters == null;
	}

	/** Passe en mode « une classe par module » et rend l'écrivain de la classe de `module`. */
	public JavaWriter addModule(Module module) {
		if (moduleWriters == null) moduleWriters = new LinkedHashMap<>();
		return moduleWriters.computeIfAbsent(module, m -> new JavaWriter(this, m));
	}

	/** L'écrivain de la classe qui porte les symboles de `owner` : celui-ci hors mode module. */
	public JavaWriter of(Module owner) {
		if (singleClass() || owner == null || owner.isMain()) return entry;
		return entry.moduleWriters.get(owner);
	}

	public java.util.Collection<JavaWriter> getModuleWriters() {
		return moduleWriters == null ? java.util.List.of() : moduleWriters.values();
	}

	// Numéros des noms temporaires du Java (`$arN`, `$matchN`…). Le compteur du programme sert tant
	// qu'il n'a qu'une classe ; une classe de module compte les siens, pour que son Java ne dépende
	// ni des autres modules ni de l'ordre des imports.
	private int nextId = 0;
	private HashMap<Integer, Integer> localIds = null;

	/** Un numéro neuf pour un nom temporaire de la classe en cours d'écriture. */
	public int nextId(MainLeekBlock mainblock) {
		return singleClass() ? mainblock.getCount() : nextId++;
	}

	/** Le numéro, dans cette classe, d'un nom temporaire numéroté à la lecture du source. */
	public int localId(int id) {
		if (singleClass()) return id;
		if (localIds == null) localIds = new HashMap<>();
		return localIds.computeIfAbsent(id, k -> nextId++);
	}

	/**
	 * Visibilité d'un membre de premier niveau (fonction, globale, méthode d'initialisation) :
	 * privé dans la classe unique d'une IA, visible des autres classes du programme sinon.
	 */
	public String privateMember() {
		return singleClass() ? "private " : "";
	}

	public Module getModule() {
		return module;
	}

	/**
	 * Ce qui précède, dans la classe en cours d'écriture, un symbole de premier niveau (fonction,
	 * globale, valeur de classe) déclaré par `owner` : rien dans sa propre classe, sinon le champ
	 * qui tient l'instance de sa classe. Les classes utilisateur, internes à la classe de leur
	 * module, voient ses champs comme elle.
	 */
	public String ref(Module owner) {
		var field = ownerField(owner);
		return field == null ? "" : field + ".";
	}

	/** Le champ de cette classe qui tient l'instance de la classe de `owner` ; null si c'est elle. */
	public String ownerField(Module owner) {
		if (singleClass()) return null;
		if (owner != null && owner.isMain()) owner = null;
		if (owner == module) return null;
		if (owner == null) {
			referencesEntry = true;
			return ENTRY_FIELD;
		}
		referencedModules.add(owner);
		return moduleField(owner);
	}

	private static final String ENTRY_FIELD = "$main";

	/** Champ qui tient l'instance de la classe de `module`, dans l'IA comme dans les autres modules. */
	public static String moduleField(Module module) {
		return "$" + module.tag();
	}

	/**
	 * Fin d'une classe de module : ses contenus de fichiers, les champs des modules qu'elle lit et
	 * la méthode qui les câble, appelée par l'IA une fois tous ses modules créés. Un module se
	 * retrouve par son nom dans le registre de l'IA (AI.getModule), pas par un champ de la classe du
	 * programme : la classe d'un module de package ne connaît pas le programme.
	 */
	public void writeModuleEnd(MainLeekBlock mainblock) {
		writeContentTypeFields();
		if (module == null) return;
		writeFileFields(mainblock);
		if (referencesEntry) addLine(entry.className + " " + ENTRY_FIELD + ";");
		for (var other : referencedModules) {
			addLine(moduleClassName(entry.className, other) + " " + moduleField(other) + ";");
		}
		addLine("public void $link() {");
		if (referencesEntry) addLine(ENTRY_FIELD + " = (" + entry.className + ") (AI) ai;");
		for (var other : referencedModules) {
			addLine(moduleField(other) + " = (" + moduleClassName(entry.className, other) + ") ai.getModule(\"" + other.tag() + "\");");
		}
		addLine("}");
	}

	public boolean hasDebug() {
		return mWithDebug;
	}

	public void addLine(String datas, int line, AIFile ai) {
		mCode.append(datas).append("\n");
		int fileIndex = getFileIndex(ai);
		mLines.put(mLine, new LineMapping(line, fileIndex));
		mLine++;
	}

	public void addLine(String datas, Location location) {
		mCode.append(datas).append("\n");
		int fileIndex = getFileIndex(location.getFile());
		mLines.put(mLine, new LineMapping(location.getStartLine(), fileIndex));
		mLine++;
	}

	private int getFileIndex(AIFile ai) {
		// Une seule table des fichiers par programme, tenue par la classe de l'IA
		if (entry != this) return entry.getFileIndex(ai);
		var index = mFiles.get(ai);
		if (index != null) return index;
		var new_index = mFiles.size();
		mFiles.put(ai, new_index);
		mFilesList.add(ai);
		return new_index;
	}

	public void addLine(String datas) {
		mCode.append(datas).append("\n");
		mLine++;
	}

	public void addLine() {
		mCode.append("\n");
		mLine++;
	}

	public void addCode(String datas) {
		mCode.append(datas);
	}

	// Les FunctionLeekValue sans capture de la classe : le Java du corps de chacune (cf SharedFunctions)
	private final SharedFunctions<String> sharedFunctions = new SharedFunctions<>();

	/**
	 * `new Fn<k>(count, name, id)` : une FunctionLeekValue dont `run(ai, thiz, values)` est le Java que
	 * `body` écrit (instructions qui se terminent toutes par un return, sur une ligne sans repère) ;
	 * `cost` estime la taille de son cas en octets de bytecode.
	 */
	public void addSharedFunction(int count, String name, int cost, Runnable body) {
		int start = mCode.length(), line = mLine;
		body.run();
		if (mLine != line) throw new IllegalStateException("fonction partagée sur plusieurs lignes");
		var slot = sharedFunctions.add(cost, mCode.substring(start));
		mCode.setLength(start);
		addCode("new " + SharedFunctions.className(slot.group()) + "(" + count + ", \"" + name + "\", " + slot.id() + ")");
	}

	/** Les classes `Fn<k>` de addSharedFunction, en fin de classe. */
	public void writeSharedFunctions() {
		var groups = sharedFunctions.take();
		for (int k = 0; k < groups.size(); k++) {
			var name = SharedFunctions.className(k);
			addLine("final class " + name + " extends FunctionLeekValue {");
			addLine("private final int id;");
			addLine(name + "(int count, String name, int id) { super(count, name); this.id = id; }");
			addLine("public Object run(AI ai, Object thiz, Object... values) throws LeekRunException {");
			addLine("switch (id) {");
			var group = groups.get(k);
			for (int i = 0; i < group.size(); i++) {
				addLine("case " + i + ": { " + group.get(i) + " }");
			}
			addLine("}");
			addLine("return null;");
			addLine("}}");
		}
	}

	public AICode getCode() {
		var code = new AICode(mCode.toString(), mLinesFile.toString(), mLines, mFilesList);
		for (var writer : getModuleWriters()) {
			code.addModule(writer.className, writer.mCode.toString(), writer.mLines, writer.module.group());
		}
		return code;
	}

	public void writeErrorFunction(IACompiler comp, String ai) {
		appendLines(mLines);
		// Les lignes d'une classe de module suivent son nom : un cadre de la trace se lit par sa classe
		for (var writer : getModuleWriters()) {
			mLinesFile.append(AI.LINES_CLASS_MARK + " " + writer.className + "\n");
			appendLines(writer.mLines);
		}

		mCode.append("protected String[] getErrorFiles() { return new String[] {");
		for (var f : mFilesList) {
			// Seuls les caractères que javac refuse dans un littéral sont échappés : le Java d'un chemin sans fin
			// de ligne reste le même (les accents restent tels quels)
			mCode.append("\"" + f.getPath().replace("\\/", "/").replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r") + "\"");
			mCode.append(", ");
		}
		mCode.append("};}\n\n");

		mCode.append("protected int[] getErrorFilesID() { return new int[] {");
		for (var f : mFilesList) {
			mCode.append(f.getId());
			mCode.append(", ");
		}
		mCode.append("};}\n\n");
	}

	private void appendLines(TreeMap<Integer, LineMapping> lines) {
		for (var e : lines.entrySet()) {
			var line = e.getValue();
			mLinesFile.append(e.getKey() + " " + line.getAI() + " " + line.getLeekScriptLine() + "\n");
		}
	}

	/**
	 * Conversion d'une valeur Object (élément de collection, variable de foreach) vers le type
	 * Java d'un emplacement typé : un `real` passe par AI.realBox, qui accepte aussi un entier.
	 */
	public static String castObject(String javaType, String expression) {
		if (javaType.equals("Double")) return "realBox(" + expression + ")";
		return "(" + javaType + ") " + expression;
	}

	/**
	 * {@link #castObject} d'une expression que l'appelant écrit ensuite dans le writer : écrit le
	 * début de la conversion et renvoie le suffixe qui la referme.
	 */
	public String openCastObject(String javaType) {
		if (javaType.equals("Double")) {
			addCode("realBox(");
			return ")";
		}
		addCode("(" + javaType + ") ");
		return "";
	}

	public void addCounter(int count) {
		if (operationsEnabled) {
			addCode("ops(" + count + ");");
		}
	}

	/** Comptage par groupe (cf OpsGroups) : l'état de l'écriture en cours. */
	public final OpsGroups.State opsState = new OpsGroups.State();

	/**
	 * Les comptages groupés comme les décrit OpsGroups, une ligne par comptage rejoué. `next` : l'instruction
	 * qui suit le groupe (null en fin de bloc) ; ce qui précède sur la ligne en cours (le `ops(1)` d'entrée
	 * écrit par un conteneur) en prend la ligne, comme quand cette instruction le suivait sur sa ligne.
	 */
	public void writeOpsGroup(java.util.List<OpsGroups.Count> counts, Location next) {
		if (mCode.length() > 0 && mCode.charAt(mCode.length() - 1) != '\n') addLineAt("", next);
		if (counts.size() > 1) addLine("if (!opsGroup(" + OpsGroups.total(counts) + ")) {");
		for (var count : counts) addLineAt("ops(" + count.cost() + ");", count.location());
		if (counts.size() > 1) addLine("}");
	}

	/** addLine reliée à `location`, ou sans ligne LeekScript s'il n'y en a pas. */
	private void addLineAt(String datas, Location location) {
		if (location != null && location.getFile() != null) addLine(datas, location);
		else addLine(datas);
	}

	/** Comptage par groupe pour ce writer (ops activées et coupe-circuit levé). */
	public boolean groupsOps() {
		return operationsEnabled && OpsGroups.enabled();
	}

	public int getCurrentLine() {
		return mLine;
	}

	public void addPosition(Token token) {
		var index = getFileIndex(token.getLocation().getFile());
		mLines.put(mLine, new LineMapping(token.getLocation().getStartLine(), index));
	}

	/** L'IA, depuis n'importe où dans la classe en cours d'écriture (classe interne comprise). */
	public String getAIThis() {
		return module == null ? className + ".this" : className + ".this.ai";
	}

	// Contenus de fichiers lus par cette classe de module (champ de l'IA -> champ de cette classe)
	private final LinkedHashMap<String, String> fileFields = new LinkedHashMap<>();
	private static final String FILE_FIELD = "file_";

	/**
	 * Le champ qui porte un contenu de fichier embarqué (`field` : celui de la classe de l'IA). Une
	 * classe de module en garde sa copie, pour ne rien lire de la classe de l'IA qui l'importe.
	 */
	public String fileField(String field) {
		if (module == null) return field;
		return fileFields.computeIfAbsent(field, f -> FILE_FIELD + fileFields.size());
	}

	private void writeFileFields(MainLeekBlock mainblock) {
		for (var field : fileFields.entrySet()) {
			addLine("static final String " + field.getValue() + " = " + leekscript.compiler.expression.LeekFileContent.javaString(mainblock.getFileContent(field.getKey())) + ";");
		}
	}

	/** L'IA, là où la classe de l'IA écrit `this` : hors de toute classe interne. */
	public String getAI() {
		return module == null ? "this" : "ai";
	}

	public String getClassName() {
		return className;
	}

	/**
	 * Le type qui décide du chemin Java d'une expression : le sien, sauf quand son Java est un
	 * Object (cf hasObjectJavaResult), qui se traite alors comme une valeur any.
	 */
	public static Type codegenType(Expression expression) {
		// `t[i](x)` aussi (executeArrayAccess, un Object) : getBoolean, getInt et getString seuls le lisent,
		// là où son Object brut ne compilait pas (condition, `!`, `obj != 0l`…)
		if (expression.hasObjectJavaResult() || LeekFunctionCall.callsArrayElement(expression)) return Type.ANY;
		return expression.getType();
	}

	public void getBoolean(MainLeekBlock mainblock, Expression expression, boolean parenthesis) {
		var type = codegenType(expression);
		if (type == Type.BOOL) {
			expression.writeJavaCode(mainblock, this, parenthesis);
		} else if (type == Type.INT) {
			if (parenthesis) {
				addCode("(");
			}
			expression.writeJavaCode(mainblock, this, true);
			addCode(" != 0l");
			if (parenthesis) {
				addCode(")");
			}
		} else if (LeekArrayAccess.primitiveReadV4(mainblock, expression, Type.BOOL) instanceof LeekArrayAccess access) {
			access.writePrimitiveReadV4(mainblock, this, false);
		} else {
			addCode("bool(");
			expression.writeJavaCode(mainblock, this, false);
			addCode(")");
		}
	}

	public void getString(MainLeekBlock mainblock, Expression expression, boolean parenthesis) {
		if (codegenType(expression) == Type.STRING) {
			expression.writeJavaCode(mainblock, this, parenthesis);
		} else {
			// Dans une méthode de classe, `string(` nu viserait la méthode string de la classe
			// Java englobante (NativeObjectLeekValue), pas celle de l'IA : javac refuse.
			addCode(mainblock.getWordCompiler().getCurrentClass() != null ? getAIThis() + ".string(" : "string(");
			expression.writeJavaCode(mainblock, this, false);
			addCode(")");
		}
	}

	public void getInt(MainLeekBlock mainblock, Expression expression, boolean parenthesis) {
		if (codegenType(expression) == Type.INT) {
			expression.writeJavaCode(mainblock, this, parenthesis);
		} else {
			addCode("longint(");
			expression.writeJavaCode(mainblock, this, false);
			addCode(")");
		}
	}

	/**
	 * Écrit `expression` là où le Java attend la valeur de son propre type : opérande d'un
	 * opérateur natif (`+`, `<`…) ou d'une affectation composée native.
	 */
	public void compileTyped(MainLeekBlock mainblock, Expression expression, boolean parenthesis) {
		compileTyped(mainblock, expression, expression.getType(), parenthesis);
	}

	/**
	 * Écrit `expression` là où le Java attend `type`. Un résultat Java en Object y est converti
	 * comme une valeur any ; toute autre expression s'écrit telle quelle, big_integer compris
	 * (que compileConvert casterait).
	 */
	public void compileTyped(MainLeekBlock mainblock, Expression expression, Type type, boolean parenthesis) {
		if (convertsForTypedDestination(mainblock, expression, type)) {
			compileConvertTyped(mainblock, 0, expression, type, parenthesis);
		} else {
			expression.writeJavaCode(mainblock, this, parenthesis);
		}
	}

	/** Receveur d'un accès direct (`.get(`, `.put(`, `.x`, `.u_m(`) : `t[i](x)`, un Object, y est casté vers son type. */
	public void writeCastReceiver(MainLeekBlock mainblock, Expression receiver) {
		if (LeekFunctionCall.callsArrayElement(receiver)) {
			addCode("((" + receiver.getType().getJavaName(mainblock.getVersion()) + ") ");
			receiver.writeJavaCode(mainblock, this, false);
			addCode(")");
		} else {
			receiver.writeJavaCode(mainblock, this, true);
		}
	}

	public void compileLoad(MainLeekBlock mainblock, Expression expr, boolean parenthesis) {
		if (expr.getType() == Type.NULL || expr.getType() == Type.BOOL || expr.getType().isNumber() || expr.getType() == Type.STRING || expr.getType().isArray()) {
			expr.writeJavaCode(mainblock, this, parenthesis);
		} else {
			addCode("load(");
			expr.writeJavaCode(mainblock, this, false);
			addCode(")");
		}
	}

	public void compileClone(MainLeekBlock mainblock, Expression expr, boolean parenthesis) {
		if (expr.getType() == Type.NULL || expr.getType() == Type.BOOL || expr.getType().isNumber() || expr.getType() == Type.STRING) {
			expr.writeJavaCode(mainblock, this, parenthesis);
		} else {
			addCode("copy(");
			expr.writeJavaCode(mainblock, this, false);
			addCode(")");
		}
	}

	/**
	 * Ouvre la conversion du résultat d'une opération qui renvoie un Object là où
	 * l'expression a un type précis : opérateurs runtime add()/sub()/mul()/pow()/
	 * div()/mod(). Renvoie le suffixe à écrire après l'appel pour refermer.
	 *
	 * Pour integer/real on passe par longint()/real() et non par un cast Java :
	 * celui-ci déboxe au type exact et crashe (ClassCastException Double → Long)
	 * quand l'opération a renvoyé l'autre type numérique, ex.
	 * `integer a; a *= (b ? 1 : 0.5)`. Un `big_integer?` aussi, le résultat d'une
	 * opération n'étant jamais null : `h = null; h += 5` rend un Long, que le cast refuse.
	 */
	public String openResultConversion(int version, Type castType) {
		var call = openCallConversion(castType.assertNotNull() == Type.BIG_INT ? Type.BIG_INT : castType);
		if (call != null) {
			return call;
		}
		if (castType != Type.ANY) {
			addCode("(" + castType.getJavaPrimitiveName(version) + ") ");
		}
		return "";
	}

	/**
	 * Comme {@link #openResultConversion}, mais pour le résultat d'un helper de champ
	 * (setField(), field_*_eq()) : une écriture de champ est aussi une instruction à
	 * part entière, dont la valeur est alors ignorée. On se limite donc aux
	 * conversions qui sont des appels — un cast Java nu ne compile pas comme
	 * instruction (« error: not a statement »), et il déboxerait au type exact là où
	 * un type nullable (`integer|null`) peut légitimement porter l'autre type
	 * numérique. Les types référence gardent donc leur résultat en Object.
	 */
	public String openFieldResultConversion(Type castType) {
		if (castType == Type.BOOL) {
			addCode("bool(");
			return ")";
		}
		var call = openCallConversion(castType);
		return call != null ? call : "";
	}

	/**
	 * Type vers lequel convertir le résultat d'une opération de bits rangé dans un contenant
	 * qui ne connaît pas le type déclaré de sa valeur (case de tableau ou de map, champ
	 * statique, Box d'une variable capturée) : la variante any rend un integer, qu'une lecture
	 * booléenne, réelle ou big_integer (depuis null) refuserait. Null si rien à convertir. Un
	 * champ statique integer, real ou big_integer est aussi converti à la lecture (cf
	 * LeekVariable.writeJavaCode).
	 */
	public static Type containerBitConversion(Type declared) {
		var type = declared.assertNotNull();
		if (type == Type.BOOL || type == Type.REAL) return type;
		return type == Type.BIG_INT && declared.canBeNull() ? Type.BIG_INT : null;
	}

	/**
	 * Type vers lequel convertir le résultat d'une opération arithmétique composée (`+=`…)
	 * rangé dans un contenant qui ne connaît pas le type déclaré de sa valeur (cf
	 * containerBitConversion), quand add() & co peuvent y rendre un autre type. Jamais face à
	 * un opérande any, comme ailleurs : le Java de ces IA ne change pas.
	 */
	public static Type arithmeticConversion(Type declared, Type operand, AI.ArithmeticOperation operation) {
		var type = declared.assertNotNull();
		var value = operand.assertNotNull();
		if (type == Type.BOOL) return type;
		if (operation == AI.ArithmeticOperation.DIV) return type == Type.INT || type == Type.BIG_INT ? type : null;
		if (type == Type.INT) return mayNotBeInteger(value) ? type : null;
		// Depuis null, add() & co rendent le type de l'opérande
		return (type == Type.REAL || type == Type.BIG_INT) && declared.canBeNull() && value != type && value != Type.ANY ? type : null;
	}

	/** arithmeticConversion d'un champ statique : integer, real et big_integer y sont convertis à la lecture. */
	public static Type staticFieldArithmeticConversion(Type declared, Type operand, AI.ArithmeticOperation operation) {
		return declared.isNumber() ? null : arithmeticConversion(declared, operand, operation);
	}

	private static boolean mayNotBeInteger(Type type) {
		if (type == Type.REAL || type == Type.BIG_INT) return true;
		return type instanceof CompoundType ct && (ct.getTypes().contains(Type.REAL) || ct.getTypes().contains(Type.BIG_INT));
	}

	/** Arguments `, BitOperation.BOR, Type.BOOL` (ou ArithmeticOperation…) des helpers *_bit_eq / *_arithmetic_eq. */
	public static String operationArguments(Enum<?> operation, Type target) {
		String type = target == Type.BOOL ? "BOOL" : target == Type.INT ? "INT" : target == Type.REAL ? "REAL" : "BIG_INT";
		return ", " + operation.getDeclaringClass().getSimpleName() + "." + operation.name() + ", Type." + type;
	}

	/**
	 * Les conversions qui prennent la forme d'un appel, donc utilisables partout, y
	 * compris là où le Java généré doit rester une instruction valide. Renvoie null
	 * quand le type n'en a pas.
	 */
	private String openCallConversion(Type castType) {
		var prefix = callConversionPrefix(castType);
		if (prefix == null) return null;
		addCode(prefix);
		return ")";
	}

	/** Le début de l'appel de conversion vers `castType` (cf openCallConversion), à fermer par `)` ; null sans conversion. */
	public String callConversionPrefix(Type castType) {
		if (castType == Type.INT) return "longint(";
		if (castType == Type.REAL) return "real(";
		// big_integer : `/` renvoie un double, un cast Java échouerait à la compilation
		// (« double cannot be converted to BigIntegerValue »). valueOf convertit, et
		// rend la valeur telle quelle quand l'opérateur a déjà renvoyé un big_integer.
		if (castType == Type.BIG_INT) return "BigIntegerValue.valueOf(" + getAIThis() + ", ";
		return null;
	}

	/**
	 * Écrit la valeur par défaut d'un paramètre typé `type`, à l'initialisation de
	 * la variable `u_<param>` de l'arité qui ne reçoit pas cet argument.
	 *
	 * Les valeurs par défaut ne sont pas type-checkées (elles ne doivent pas
	 * l'être) : rien n'interdit `Set<integer> s = [1, 2]`, qui émettait
	 * `SetLeekValue u_s = <ArrayLeekValue>` — rejeté par javac, donc COMPILE_JAVA et
	 * l'IA qui ne compile plus du tout. Le défaut passe donc par la
	 * conversion commune, qui lui applique le même traitement qu'au même argument passé
	 * explicitement (cf LeekFunctionCall).
	 *
	 * Seul `null` est émis tel quel, avec un cast pour être typé : c'est la RÉGRESSION
	 * Régression à ne jamais réintroduire, `Array t = null` doit rester `null` et non devenir
	 * le tableau vide de `toArray`. Passer par un type cible `T|null` (toArrayOrNull & co)
	 * rendrait ce cas inutile, mais CompoundType rapporte `Object` comme nom Java : le
	 * cast émis ne serait plus assignable pour les autres types référence.
	 */
	public void compileDefaultValue(MainLeekBlock mainblock, int index, Expression value, Type type) {
		if (value.getType() == Type.NULL) {
			if (type != Type.ANY && !type.isPrimitive()) {
				addCode("(" + type.getJavaPrimitiveName(mainblock.getVersion()) + ") ");
			}
			value.writeJavaCode(mainblock, this, true);
			return;
		}
		compileConvertTyped(mainblock, index, value, type, true);
	}

	/**
	 * Convertit `value` vers `type`. Quand les types coïncident, la valeur s'écrit telle quelle,
	 * même si son Java est un Object (cf hasObjectJavaResult) : la destination l'accepte (put,
	 * setField, Box, valeur castée par l'appelant) ou le passe-plat le signale (keepsObject).
	 */
	public void compileConvert(MainLeekBlock mainblock, int index, Expression value, Type type, boolean parenthesis) {
		compileConvert(mainblock, index, value, type, parenthesis, false);
	}

	/**
	 * Comme compileConvert, pour une destination dont le Java a le type de `type` (variable,
	 * paramètre, retour ou champ typés) : un résultat Java en Object y est converti comme une
	 * valeur any, là où javac le refuserait.
	 */
	public void compileConvertTyped(MainLeekBlock mainblock, int index, Expression value, Type type, boolean parenthesis) {
		compileConvert(mainblock, index, value, type, parenthesis, true);
	}

	/**
	 * compileConvert laisse-t-il `value` en Object vers `type` ?
	 */
	public static boolean keepsObject(Expression value, Type type) {
		return convertsAsIs(value.getType(), type) && value.hasObjectJavaResult();
	}

	/**
	 * compileConvert laisse-t-il `value` boxée (cf Expression.hasBoxedJavaResult) vers le
	 * primitif `type` ?
	 */
	public static boolean keepsBoxed(Expression value, Type type) {
		return type.isPrimitive() && convertsAsIs(value.getType(), type) && value.hasBoxedJavaResult();
	}

	/**
	 * compileConvert écrit-il une valeur de type `valueType` telle quelle vers `type` ? Oui quand
	 * les types coïncident, sauf vers big_integer, qui reçoit toujours un cast.
	 */
	private static boolean convertsAsIs(Type valueType, Type type) {
		return type != Type.BIG_INT && type.accepts(valueType) == CastType.EQUALS;
	}

	/**
	 * Une destination Java typée `type` (variable, paramètre, retour, champ, opérande natif) doit-elle
	 * convertir `value`, écrite en Object quoique typée ? Oui pour hasObjectJavaResult, et vers une
	 * destination qui n'est pas un Object, pour une méthode lue comme valeur par son nom nu dans sa
	 * classe (`u_X.getField("m")`) ou un appel d'un élément de tableau (`executeArrayAccess`). Ces deux
	 * derniers ne passent pas par hasObjectJavaResult : ses autres consommateurs (ternaire, argument
	 * natif) changeraient le résultat d'un élément mal typé dans du code qui compile déjà.
	 */
	public static boolean convertsForTypedDestination(MainLeekBlock mainblock, Expression value, Type type) {
		if (value.hasObjectJavaResult()) return true;
		return (LeekFunctionCall.callsArrayElement(value) || value.trim() instanceof LeekVariable v
				&& (v.getVariableType() == VariableType.METHOD || v.getVariableType() == VariableType.STATIC_METHOD)
				&& mainblock.getWordCompiler().getCurrentClassVariable() != null)
			&& !type.getJavaPrimitiveName(mainblock.getVersion()).equals("Object");
	}

	private void compileConvert(MainLeekBlock mainblock, int index, Expression value, Type type, boolean parenthesis, boolean typed) {
		setLiteralTarget(value, type);

		// System.out.println("convert " + value.getType() + " to " + type);
		// Conversions impliquant big_integer (#bigint)
		if (type == Type.BIG_INT) {
			if (value.getType() == Type.BIG_INT) {
				// Déjà un big_integer, mais le type Java de l'expression peut être
				// Number/Object (ex résultat de minus()/add()) : cast explicite pour
				// satisfaire un paramètre Java typé BigIntegerValue.
				if (parenthesis) addCode("(");
				addCode("(BigIntegerValue) ");
				value.writeJavaCode(mainblock, this, true);
				if (parenthesis) addCode(")");
			} else {
				addCode("BigIntegerValue.valueOf(" + getAIThis() + ", ");
				value.writeJavaCode(mainblock, this, false);
				addCode(")");
			}
			return;
		}
		if (value.getType() == Type.BIG_INT && (type == Type.INT || type == Type.REAL)) {
			addCode("((Number) ");
			value.writeJavaCode(mainblock, this, true);
			addCode(type == Type.INT ? ").longValue()" : ").doubleValue()");
			return;
		}
		// v5 non strict : calcul réel sur des cases de tableaux (cf ZeroReads) converti en nombre. Le générique
		// `((Number) v).doubleValue()` y rend le réel du calcul natif, l'entier 0 de cases toutes null compris
		if (ZeroReads.converts(mainblock, value, type)) {
			boolean cast = type == Type.INT && parenthesis;
			if (cast) addCode("(");
			if (type == Type.INT) addCode("(long) ");
			ZeroReads.write(mainblock, this, value);
			if (cast) addCode(")");
			return;
		}
		if (type == Type.REAL && value.getType().isIntOrReal()) {
			// Cast via (Number) to keep this safe when value emits a primitive
			// (e.g. a `?? 0` ternary that unboxes Double + long to primitive double)
			addCode("((Number) ");
			value.writeJavaCode(mainblock, this, true);
			addCode(").doubleValue()");
			return;
		}
		if (type == Type.INT && value.getType().isIntOrReal()) {
			addCode("((Number) ");
			value.writeJavaCode(mainblock, this, true);
			addCode(").longValue()");
			return;
		}
		// Types identiques : la valeur s'écrit telle quelle, sauf un résultat Java en Object vers
		// une destination typée, converti plus bas comme une valeur any.
		if (convertsAsIs(value.getType(), type) && !(typed && convertsForTypedDestination(mainblock, value, type))) {
			value.writeJavaCode(mainblock, this, parenthesis);
			return;
		}
		// v5 non strict : case lue `T | null` vers son genre, par array_*_getv4 (même conversion NotNull ou bool)
		var primitiveRead = LeekArrayAccess.primitiveReadV4(mainblock, value, type);
		if (primitiveRead != null) {
			primitiveRead.writePrimitiveReadV4(mainblock, this, false);
			return;
		}
		var converter = containerConverter(mainblock, type);
		if (converter != null) {
			var content = contentCheck(mainblock, value, type);
			if (content != null) addCode("checkContent(");
			addCode(converter + "(" + index + ", ");
			value.writeJavaCode(mainblock, this, false);
			addCode(")");
			if (content != null) addCode(", " + content + ")");
			return;
		}
		else if (type == Type.INT) {
			if (value.getType() == Type.REAL) {
				if (parenthesis) {
					addCode("(");
				}
				addCode("(long)(double) ");
				value.writeJavaCode(mainblock, this, true);
				if (parenthesis) {
					addCode(")");
				}
				return;
			} else {
				addCode(numberConversion(mainblock, value, "longint"));
				value.writeJavaCode(mainblock, this, false);
				addCode(")");
				return;
			}
		} else if (type == Type.REAL) {
			if (value.getType() == Type.INT) {
				if (parenthesis) {
					addCode("(");
				}
				addCode("(double)(long) ");
				value.writeJavaCode(mainblock, this, true);
				if (parenthesis) {
					addCode(")");
				}
				return;
			} else {
				addCode(numberConversion(mainblock, value, "real"));
				value.writeJavaCode(mainblock, this, false);
				addCode(")");
				return;
			}
		} else if (type == Type.BOOL) {
			// Symétrique de longint()/real() : un cast Java nu `(boolean) <ArrayLeekValue>`
			// est rejeté par javac (COMPILE_JAVA). Le fast-path EQUALS ci-dessus a déjà
			// traité les valeurs déjà booléennes : on n'arrive ici que sur une valeur que
			// le cast aurait fait échouer, à la compilation ou à l'exécution.
			getBoolean(mainblock, value, parenthesis);
			return;
		}
		// int?, real?
		if (type instanceof CompoundType ct) {
			if (ct.getTypes().size() == 2) {
				if (ct.containsNull()) {
					for (var t : ct.getTypes()) {
						if (t != Type.NULL) {
							if (t == Type.REAL && value.getType() == Type.INT) { // int -> Double
								if (parenthesis) {
									addCode("(");
								}
								addCode("(double)(long) ");
								value.writeJavaCode(mainblock, this, true);
								if (parenthesis) {
									addCode(")");
								}
								return;
							}
							if (t == Type.INT && value.getType() == Type.REAL) { // double -> Integer
								if (parenthesis) {
									addCode("(");
								}
								addCode("(long)(double) ");
								value.writeJavaCode(mainblock, this, true);
								if (parenthesis) {
									addCode(")");
								}
								return;
							}
							if (t == Type.INT) { // any -> Long?
								addCode("longintOrNull(");
								value.writeJavaCode(mainblock, this, false);
								addCode(")");
								return;
							}
							if (t == Type.REAL) { // any -> Double?
								addCode("realOrNull(");
								value.writeJavaCode(mainblock, this, false);
								addCode(")");
								return;
							}
						}
					}
				}
			}
		}
		if (type != Type.ANY) {
			if (parenthesis) addCode("(");
			addCode("(" + type.getJavaPrimitiveName(mainblock.getVersion()) + ") ");
			// Un cast Java direct vers un type référence peut être rejeté par javac quand le
			// type Java de la valeur est sans lien avec la cible : primitif → référence
			// (ex. `EntityBuildType foo() { return obj.champBoolean }`), mais aussi référence →
			// référence sans hiérarchie commune (ex. `Long` → classe utilisateur, quand un
			// `integer?` est assigné à un champ `Entity?`, rapport #11806855). Ces conversions ne
			// sont qu'un warning en mode non strict : on passe par (Object) pour produire du Java
			// compilable et une erreur runtime propre, sinon la compilation Java du worker crashe
			// (COMPILE_JAVA).
			if (!type.isPrimitive()) {
				addCode("(Object) ");
			}
			addCode("(");
			value.writeJavaCode(mainblock, this, false);
			addCode(")");
			if (parenthesis) addCode(")");
		} else {
			value.writeJavaCode(mainblock, this, parenthesis);
		}
	}

	/**
	 * Ouverture de l'appel qui convertit `value` vers integer (`longint`) ou real (`real`). En v5,
	 * une valeur qui peut être null passe par la variante NotNull, qui lève IMPOSSIBLE_CAST là où
	 * longint() / real() rendent 0 ; les autres gardent l'appel v1-4.
	 */
	private String numberConversion(MainLeekBlock mainblock, Expression value, String function) {
		if (LanguageFeature.NULL_TO_NUMBER_ERROR.enabledIn(mainblock.getVersion()) && value.getType().canBeNull()) {
			return function + "NotNull(";
		}
		return function + "(";
	}

	/**
	 * v5 : `value`, insérée dans un conteneur typé d'élément (ou de clé) `elementType`, doit-elle
	 * passer par nonNullElement() ? Oui quand le type exclut null et que la valeur peut
	 * l'être au runtime. Un type statique non nullable ne le garantit pas (`x!`, conversion
	 * depuis any) : seuls les littéraux et les primitifs Java sont sûrs. Rien pour `Array`,
	 * `Array<any>`, `Array<A?>` ni un type générique effacé.
	 */
	public static boolean checksNullElement(MainLeekBlock mainblock, Type elementType, Expression value) {
		if (!LanguageFeature.NON_NULL_ELEMENTS.enabledIn(mainblock.getVersion())) return false;
		if (elementType == Type.ANY || elementType == Type.VOID || elementType.canBeNull()
			|| elementType.isWarning() || elementType == Type.ERROR || elementType.containsTypeVariable()) return false;
		if (writesPrimitive(value)) return false;
		return !(NarrowingInfo.isNullFree(value) || value.trim() instanceof LeekAnonymousFunction);
	}

	/**
	 * v5 : un entier (au Java primitif) rangé dans un tableau de réels (littéral, push, unshift, insert,
	 * fill) y devient un réel, comme `real r = 3`. Pas dans une map ni un ensemble : `Map<real, …>` et
	 * `Set<real>` comparent leurs clés par equals, `1` et `1.0` y restent distincts.
	 */
	public static boolean arrayIntToReal(int version, Type element, Expression value) {
		return version >= 5 && element == Type.REAL && value.getType() == Type.INT && writesPrimitive(value);
	}

	/** v5 : `value` s'écrit-elle en primitif du genre `element` d'une case (un entier vers real compris, cf arrayIntToReal) ? */
	public static boolean storesPrimitive(int version, Type element, Expression value) {
		return writesPrimitiveOf(element, value) || arrayIntToReal(version, element, value);
	}

	/** `value` s'écrit-elle en primitif Java, de type exactement `type` (sans conversion) ? */
	public static boolean writesPrimitiveOf(Type type, Expression value) {
		return value.getType() == type && writesPrimitive(value);
	}

	/**
	 * Le littéral `value` (tableau, ou map dont les valeurs sont des littéraux de tableau) est écrit pour
	 * une destination de type `type` : cf LeekArray.setTarget.
	 */
	public static void setLiteralTarget(Expression value, Type type) {
		var literal = value.trim();
		// `new Array(n, valeur)` : l'appel sous le `new`
		if (literal instanceof LeekExpression e && e.getOperator() == Operators.NEW) literal = e.getExpression2().trim();
		if (literal instanceof LeekArray array) array.setTarget(type);
		else if (literal instanceof LeekMap map && type.assertNotNull() instanceof MapType mt) map.setValueTarget(mt.element());
		else if (literal instanceof LeekFunctionCall call) call.setArrayTarget(type);
	}

	/** Le Java de `value` est-il un primitif (ni boîte ni Object, qui peuvent valoir null) ? */
	public static boolean writesPrimitive(Expression value) {
		return value.getType().isPrimitive() && !value.hasBoxedJavaResult() && !value.hasObjectJavaResult();
	}

	/** `value` rangée dans une case d'élément `elementType` : convertie (nombre, big_integer) ou contrôlée non null (cf writeElement). */
	public void writeCoercedElement(MainLeekBlock mainblock, Type elementType, Expression value) {
		if (elementType.isPrimitiveNumber()) {
			compileConvert(mainblock, 0, value, elementType, false);
		} else if (convertsToBigInt(elementType, value)) {
			compileConvert(mainblock, 0, value, Type.BIG_INT, false);
		} else {
			writeElement(mainblock, elementType, value);
		}
	}

	/**
	 * Un integer/real rangé tel quel dans une case big_integer(?) y resterait un Long/Double : cast impossible
	 * à la lecture, et en strict javac refuse (BigIntegerValue) m.set(k, long). Les autres valeurs (null, any,
	 * integer?) restent écrites telles quelles.
	 */
	public static boolean convertsToBigInt(Type elementType, Expression value) {
		return elementType.assertNotNull() == Type.BIG_INT && (value.getType().isPrimitiveNumber() || value.getType().isIntOrReal());
	}

	/** Écrit `value` à insérer dans un conteneur d'élément `elementType`, contrôlée non null si besoin (cf checksNullElement). */
	public void writeElement(MainLeekBlock mainblock, Type elementType, Expression value) {
		if (checksNullElement(mainblock, elementType, value)) {
			addCode("nonNullElement(");
			value.writeJavaCode(mainblock, this, false);
			addCode(", " + LeekFileContent.javaString(elementType.toString()) + ")");
		} else {
			value.writeJavaCode(mainblock, this, false);
		}
	}

	/** Convertisseur runtime d'une valeur vers le conteneur `type` (toArray, toMapOrNull…), null si ce n'en est pas un. */
	private static String containerConverter(MainLeekBlock mainblock, Type type) {
		if (type.isArray()) return mainblock.getVersion() >= 4 ? "toArray" : "toLegacyArray";
		if (type.isArrayOrNull()) return mainblock.getVersion() >= 4 ? "toArrayOrNull" : "toLegacyArrayOrNull";
		if (type.isMap()) return "toMap";
		if (type.isMapOrNull()) return "toMapOrNull";
		if (type.isSet()) return "toSet";
		if (type.isSetOrNull()) return "toSetOrNull";
		return null;
	}

	// ContentType des conversions de cette classe (code Java -> champ), construits une fois
	private final LinkedHashMap<String, String> contentTypeFields = new LinkedHashMap<>();

	private void writeContentTypeFields() {
		for (var field : contentTypeFields.entrySet()) {
			addLine("private static final leekscript.runner.ContentType " + field.getValue() + " = " + field.getKey() + ";");
		}
	}

	/**
	 * v5 : le ContentType (code Java) à vérifier sur le contenu de `value` convertie vers le
	 * conteneur typé `type`, null s'il n'y a rien à vérifier. Seulement depuis une valeur
	 * any : le contrôle est O(n), une affectation déjà typée n'en a pas besoin.
	 */
	private String contentCheck(MainLeekBlock mainblock, Expression value, Type type) {
		var code = contentCheckCode(value.getType(), type, mainblock.getVersion());
		if (code == null) return null;
		return contentTypeFields.computeIfAbsent(code, c -> "$content" + contentTypeFields.size());
	}

	/** Le code Java du ContentType à vérifier sur une valeur de type `valueType` convertie vers `type` (cf contentCheck), null sinon. */
	public static String contentCheckCode(Type valueType, Type type, int version) {
		if (!LanguageFeature.TYPED_CONTENT_CHECK.enabledIn(version) || valueType != Type.ANY) return null;
		var container = type.assertNotNull();
		boolean checked;
		if (container instanceof MapType mt) {
			checked = contentTypeCode(mt.key(), version) != null || contentTypeCode(mt.element(), version) != null;
		} else if (container instanceof ArrayType || container instanceof SetType) {
			checked = contentTypeCode(container.element(), version) != null;
		} else {
			return null;
		}
		return checked ? contentTypeCode(container, version) : null;
	}

	/** Code Java du ContentType d'un type déclaré, null pour un type qui accepte toute valeur (cf ContentType). */
	public static String contentTypeCode(Type type, int version) {
		if (type == Type.INT) return "ContentType.INT";
		if (type == Type.REAL) return "ContentType.REAL";
		if (type == Type.BIG_INT) return "ContentType.BIG_INT";
		if (type == Type.BOOL) return "ContentType.BOOL";
		if (type == Type.STRING) return "ContentType.STRING";
		if (type == Type.NULL) return "ContentType.NULL";
		if (type instanceof ArrayType at) return "ContentType.array(" + contentTypeOrAny(at.element(), version) + ")";
		if (type instanceof SetType st) return "ContentType.set(" + contentTypeOrAny(st.element(), version) + ")";
		if (type instanceof MapType mt) return "ContentType.map(" + contentTypeOrAny(mt.key(), version) + ", " + contentTypeOrAny(mt.element(), version) + ")";
		if (type instanceof IntervalType) return "ContentType.INTERVAL";
		if (type instanceof FunctionType) return "ContentType.FUNCTION";
		if (type instanceof ClassValueType) return "ContentType.CLASS";
		if (type instanceof ClassType ct) {
			return "ContentType.instance(" + ct.getJavaName(version) + ".class, " + LeekFileContent.javaString(ct.getClassDeclaration().getName()) + ")";
		}
		if (type instanceof CompoundType ct && !(type instanceof VersionsType)) {
			var members = new ArrayList<String>();
			for (var member : ct.getTypes()) {
				var code = contentTypeCode(member, version);
				if (code == null) return null;
				members.add(code);
			}
			// HashSet : ordre trié pour un Java stable (clé du cache de compilation)
			members.sort(null);
			return "ContentType.union(" + LeekFileContent.javaString(type.toString()) + ", " + String.join(", ", members) + ")";
		}
		return null;
	}

	private static String contentTypeOrAny(Type type, int version) {
		var code = contentTypeCode(type, version);
		return code == null ? "ContentType.ANY" : code;
	}

	public String generateGenericFunction(ArrayList<CallableVersion> versions) {
		return generateGenericFunction(versions, false);
	}

	/**
	 * Enveloppe générique des versions d'une fonction système, nom de la méthode Java rendu.
	 * `strictNull` (v5, appel depuis un fichier strict) : un null vers un paramètre integer/real
	 * y est une erreur, au lieu d'un avertissement et de la valeur par défaut de l'appel.
	 */
	public String generateGenericFunction(ArrayList<CallableVersion> versions, boolean strictNull) {
		String key = CallableVersion.genericKey(versions);
		// Seule une enveloppe qui convertit un integer/real change en strict : pas de doublon sinon
		if (strictNull && versions.stream().anyMatch(JavaWriter::convertsNumberArgument)) {
			key += "_strict";
			strictGenericFunctions.add(key);
		}
		genericFunctions.put(key, versions);
		return key;
	}

	private static boolean convertsNumberArgument(CallableVersion version) {
		for (int a = 0; a < version.arguments.length; a++) {
			if ((version.arguments[a] == Type.INT || version.arguments[a] == Type.REAL) && !version.keepsNull(a)) return true;
		}
		return false;
	}

	public void generateAnonymousUserFunction(FunctionBlock function) {
		markBoxedReturnV1(function);
		of(function.getModule()).anonymousUserFunctions.add(function);
	}

	// v1 : les fonctions dont un `return` lit son drapeau `rr_<nom>` (cf LeekReturnInstruction, writeRawReturnFlags)
	private final LinkedHashSet<FunctionBlock> rawReturnFlags = new LinkedHashSet<>();
	private boolean rawReturnFlagsWritten = false;

	/** v1 : un appel de `function` garde son résultat tel quel (cf FunctionBlock.markBoxedReturnV1). */
	public void markBoxedReturnV1(FunctionBlock function) {
		if (function != null && function.markBoxedReturnV1() && rawReturnFlagsWritten && rawReturnFlags.contains(function)) {
			throw new IllegalStateException("appel de " + function.getName() + " écrit après son drapeau rr_");
		}
	}

	/** v1 : le drapeau qui dit si les `return x` de `function` peuvent rendre la valeur sans Box. */
	public String rawReturnFlagV1(FunctionBlock function) {
		rawReturnFlags.add(function);
		return "rr_" + function.getInternalName();
	}

	/** Les drapeaux rr_, une fois tous les appels écrits. */
	public void writeRawReturnFlags() {
		rawReturnFlagsWritten = true;
		if (rawReturnFlags.isEmpty()) return;
		// Posés par le bloc static et non en constantes : javac lit le champ comme le backend bytecode, qui
		// l'écrit dans son <clinit> (le mode compare compare les deux)
		var init = new StringBuilder("static {");
		for (var function : rawReturnFlags) {
			var name = "rr_" + function.getInternalName();
			addLine("private static final boolean " + name + ";");
			init.append(' ').append(name).append(" = ").append(!function.hasBoxedReturnV1()).append(";");
		}
		addLine(init.append(" }").toString());
	}

	/**
	 * L'ordre d'écriture d'un ensemble de membres générés. La classe unique d'une IA garde celui de
	 * l'ensemble, comme avant ; une classe de module les trie par nom : son Java, qui est la clé du
	 * cache des packages, ne doit pas changer d'une compilation à l'autre.
	 */
	public <T> java.util.Collection<T> stableOrder(java.util.Collection<T> members, java.util.function.Function<T, String> name) {
		if (singleClass()) return members;
		var sorted = new ArrayList<>(members);
		sorted.sort(java.util.Comparator.comparing(name));
		return sorted;
	}

	/** Enregistre le champ temporaire d'une expression match (déclaré par {@link #writeMatchTempFields}). */
	public void registerMatchTemp(int id) {
		matchTemps.add(id);
	}

	/** Déclare les champs temporaires des expressions match au niveau de la classe AI générée. */
	public void writeMatchTempFields() {
		for (var id : stableOrder(matchTemps, i -> String.format("%09d", i))) {
			addLine("private Object $match" + id + ";");
		}
	}

	public void generateAnonymousSystemFunction(LeekFunctions system_function) {
		if (!anonymousSystemFunctions.add(system_function)) return;
		for (var group : CallableVersion.valueGroups(system_function.getVersions())) generateGenericFunction(new ArrayList<>(group));
	}

	/**
	 * Writes generic functions (generate checks), example :
	 * var x = unknown(...)
	 * cos(x)
	 * Generates cos_1(Object x)
	 */
	public void writeGenericFunctions(MainLeekBlock block) {

		for (var entry : stableOrder(genericFunctions.entrySet(), e -> e.getKey())) {

			var signature = entry.getKey();
			var versions = entry.getValue();
			var first_version = versions.get(0);
			var function = first_version.function;
			var return_type = Type.compound(versions.stream().map(v -> v.return_type).collect(Collectors.toCollection(HashSet::new)));

			addCode("private " + return_type.getJavaPrimitiveName(block.getVersion()) + " " + function.getStandardClass() + "_" + signature + "(");
			for (int a = 0; a < first_version.arguments.length; ++a) {
				if (a > 0) addCode(", ");
				addCode("Object a" + a);
			}
			addLine(") throws LeekRunException {");

			// Conflicting versions ? On teste chaque version (sauf la première qui
			// sert de fallback) par instanceof, et on appelle la première qui matche.
			// La boucle gère N>2 versions (ex: REAL/INT/BIG_INT).
			if (versions.size() > 1) {
				for (int vi = 1; vi < versions.size(); vi++) {
					var other_version = versions.get(vi);
					addCode("if (");
					for (int a = 0; a < other_version.arguments.length; ++a) {
						if (a > 0) addCode(" && ");
						addCode("a" + a + " instanceof " + other_version.arguments[a].getJavaName(block.getVersion()) + " x" + a);
					}
					addLine(") {");
					writeFunctionCall(block, other_version, true);
					addLine("}");
				}
			}

			int a = 0;
			for (var argument : first_version.arguments) {
				if (argument != Type.ANY && !first_version.keepsNull(a)) {
					addLine(argument.getJavaPrimitiveName(block.getVersion()) + " x" + a + "; try { x" + a + " = " + convert(a + 1, "a" + a, argument, block.getVersion(), strictGenericFunctions.contains(signature)) + "; } catch (ClassCastException e) { return " + first_version.return_type.getDefaultValue(this, block.getVersion()) + "; }");
				}
				a++;
			}
			writeFunctionCall(block, first_version, false);
			addLine("}");
			addLine();
		}
	}

	private final TreeMap<String, OverloadDispatch> overloadFunctions = new TreeMap<>();

	/** Enregistre la méthode d'aiguillage d'une fonction surchargée (cf {@link OverloadDispatch}), son nom rendu. */
	public String overloadFunction(OverloadDispatch dispatch) {
		overloadFunctions.put(dispatch.methodName(), dispatch);
		return dispatch.methodName();
	}

	public void writeOverloadFunctions(int version) {
		for (var dispatch : overloadFunctions.values()) dispatch.writeJava(this, version);
	}

	/** Enregistre la méthode d'aiguillage `dispatch` (cf {@link StandardDispatch}), son nom rendu. */
	public String dispatchFunction(StandardDispatch.Dispatch dispatch) {
		dispatchFunctions.put(dispatch.methodName(), dispatch);
		return dispatch.methodName();
	}

	/**
	 * Les méthodes d'aiguillage (cf {@link StandardDispatch}), exemple pour `x.push(v)` :
	 * if (r instanceof ArrayLeekValue) { ops(1); try { return ((ArrayLeekValue) r).push(this, a0); } catch (RuntimeException e) { … } }
	 * return callObjectAccess(r, "push", "u_push", c, a0);
	 * Une exception de la méthode est journalisée comme quand callObjectAccess l'appelle par réflexion.
	 */
	public void writeDispatchFunctions() {
		for (var dispatch : dispatchFunctions.values()) {
			addCode("private Object " + dispatch.methodName() + "(Object r, leekscript.runner.values.ClassLeekValue c");
			for (int i = 0; i < dispatch.arity(); i++) addCode(", Object a" + i);
			addLine(") throws LeekRunException {");
			// Classes de l'utilisateur d'abord : la méthode que callObjectAccess trouverait, sans ops (il n'en compte pas)
			for (var branch : dispatch.user()) {
				var type = branch.owner().getJavaTypeName();
				var checks = UserDispatch.javaChecks(branch.params());
				addLine("if (r instanceof " + type + (checks == null ? "" : " && " + checks) + ") {");
				var call = "((" + type + ") r).u_" + branch.name() + "(" + UserDispatch.javaArguments(branch.params()) + ")";
				addLine("try { " + (branch.returnType().equals("void") ? call + "; return null;" : "return " + call + ";")
					+ " } catch (RuntimeException e) { addSystemLog(" + leekscript.AILog.ERROR + ", e); return null; }");
				addLine("}");
			}
			for (var branch : dispatch.branches()) {
				addCode("if (r instanceof " + branch.receiver().getCanonicalName());
				for (int i = 0; i < dispatch.arity(); i++) {
					if (branch.checks()[i] != null) addCode(" && a" + i + " instanceof " + branch.checks()[i].getCanonicalName());
				}
				addLine(") {");
				addLine("ops(" + branch.operations() + ");");
				var method = branch.method();
				var params = method.getParameterTypes();
				var args = new ArrayList<String>();
				args.add(getAI());
				int p = 1;
				if (branch.receiverArgument()) args.add(dispatchArgument("r", branch.receiver(), params[p++]));
				for (int i = 0; i < dispatch.arity(); i++) args.add(dispatchArgument("a" + i, branch.checks()[i], params[p++]));
				var target = branch.isStatic() ? branch.owner().getCanonicalName() : "((" + branch.receiver().getCanonicalName() + ") r)";
				var call = target + "." + method.getName() + "(" + String.join(", ", args) + ")";
				addLine("try { " + (method.getReturnType() == void.class ? call + "; return null;" : "return " + call + ";")
					+ " } catch (RuntimeException e) { addSystemLog(" + leekscript.AILog.ERROR + ", e); return null; }");
				addLine("}");
			}
			addCode("return callObjectAccess(r, \"" + dispatch.name() + "\", \"u_" + dispatch.name() + "\", c");
			for (int i = 0; i < dispatch.arity(); i++) addCode(", a" + i);
			addLine(");");
			addLine("}");
			addLine();
		}
	}

	/** Enregistre la lecture `o.name` par les branches `branches` (cf {@link UserDispatch}), le nom de sa méthode rendu. */
	public String fieldFunction(String name, java.util.List<UserDispatch.FieldBranch> branches) {
		fieldFunctions.put(name, branches);
		return UserDispatch.fieldMethodName(name);
	}

	/**
	 * Les méthodes de lecture d'un champ sur un receveur non typé, exemple pour `o.x` :
	 * if (r instanceof u_A) return ((u_A) r).x;
	 * return getField(r, "x", c);
	 */
	public void writeFieldFunctions() {
		for (var entry : fieldFunctions.entrySet()) {
			addLine("private Object " + UserDispatch.fieldMethodName(entry.getKey()) + "(Object r, leekscript.runner.values.ClassLeekValue c) throws LeekRunException {");
			for (var branch : entry.getValue()) {
				var type = branch.owner().getJavaTypeName();
				addLine("if (r instanceof " + type + ") return ((" + type + ") r)." + branch.name() + ";");
			}
			addLine("return getField(r, \"" + entry.getKey() + "\", c);");
			addLine("}");
			addLine();
		}
	}

	private static String dispatchArgument(String name, Class<?> value, Class<?> param) {
		var code = name;
		for (var cast : StandardDispatch.casts(value, param)) code = "(" + cast.getCanonicalName() + ") " + code;
		return code;
	}

	private void writeFunctionCall(MainLeekBlock block, CallableVersion version, boolean cast) {
		var function_name = version.function.getJavaName();
		if ((version.return_type.isArray() || version.return_type.isArrayOrNull()) && block.getVersion() <= 3) {
			function_name += "_v1_3";
		}
		if (version.function.isStatic()) {
			addCode("return " + version.function.getStandardClass() + "Class." + function_name + "(");
		} else {
			addCode("return x0." + function_name + "(");
		}
		ArrayList<String> args = new ArrayList<>();
		args.add(getAI());
		int start_index = version.function.isStatic() ? 0 : 1;
		for (int a = start_index; a < version.arguments.length; ++a) {
			if (cast) {
				args.add("(" + version.arguments[a].getJavaName(block.getVersion()) + ") a" + a);
			} else if (version.arguments[a] != Type.ANY && !version.keepsNull(a)) {
				args.add("x" + a);
			} else {
				args.add("a" + a);
			}
		}
		addCode(String.join(", ", args));
		addLine(");");
	}

	/**
	 * Write anonymous functions, example :
	 * var a = [ sin, cos ]
	 * a[x](y)
	 */
	public void writeAnonymousSystemFunctions(MainLeekBlock block) {

		for (var function : stableOrder(anonymousSystemFunctions, f -> f.getStandardClass() + "_" + f.getName())) {
			// Une enveloppe par groupe de versions (cf CallableVersion.valueGroups), choisie par le nombre d'arguments
			var groups = CallableVersion.valueGroups(function.getVersions());
			addCode("private FunctionLeekValue " + function.getStandardClass() + "_" + function.getName() + " = ");
			addSharedFunction(function.getVersions()[0].arguments.length, "#Function " + function.getName(), leekscript.compiler.bytecode.GenericFunctions.valueBytes(groups), () -> {
				if (operationsEnabled && function.getOperations() >= 0) {
					addCode("ops(" + function.getOperations() + "); ");
				}
				if (groups.size() > 1) {
					for (var group : groups) {
						addCode("if (values.length == " + group.get(0).arguments.length + ") return " + function.getStandardClass() + "_" + CallableVersion.genericKey(group) + "(");
						writeValueArguments(block, group.get(0).arguments.length);
						addCode("); ");
					}
				}
				var first = groups.get(0);
				addCode("if (values.length < " + first.get(0).arguments.length + ") return null; ");
				addCode("return " + function.getStandardClass() + "_" + CallableVersion.genericKey(first) + "(");
				writeValueArguments(block, first.get(0).arguments.length);
				addCode(");");
			});
			addLine(";");
			addLine();
		}
	}

	/** `values[0], values[1]…` d'une valeur fonction, chacun par `load()` en v1. */
	private void writeValueArguments(MainLeekBlock block, int count) {
		for (var a = 0; a < count; ++a) {
			if (a > 0) addCode(", ");
			addCode(block.getVersion() == 1 ? "load(values[" + a + "])" : "values[" + a + "]");
		}
	}

	public void writeAnonymousUserFunctions(MainLeekBlock block) {
		for (var function : stableOrder(anonymousUserFunctions, FunctionBlock::getInternalName)) {
			addCode(privateMember() + "FunctionLeekValue ufunction_" + function.getInternalName() + " = ");
			function.compileAnonymousFunction(block, this);
			addLine(";");
			addLine();
		}
	}

	private String convert(int index, String v, Type type, int version, boolean strictNull) {
		if (type.isArray()) {
			if (version >= 4) return "toArray(" + index + ", " + v + ")";
			else return "toLegacyArray(" + index + ", " + v + ")";
		}
		if (type.isMap()) {
			return "toMap(" + index + ", " + v + ")";
		}
		if (type instanceof FunctionType) {
			return "toFunction(" + index + ", " + v + ")";
		}
		// v5 : null vers un paramètre integer/real d'une fonction système n'est plus 0 (une vraie
		// entité, une vraie case…) : avertissement et valeur par défaut de l'appel, erreur en strict
		boolean nullNotZero = LanguageFeature.NULL_ARGUMENT_NOT_ZERO.enabledIn(version);
		if (type == Type.INT) {
			return nullNotZero ? "longintArgument(" + v + ", " + index + ", " + strictNull + ")" : "longint(" + v + ")";
		}
		if (type == Type.BIG_INT) {
			// Conversion vers big_integer dans les wrappers de fonctions système
			// génériques : promotion via valueOf (un cast brut `(BigIntegerValue) v`
			// échouerait pour un Long/Double et retomberait sur la valeur par défaut). #bigint
			return "BigIntegerValue.valueOf(" + getAIThis() + ", " + v + ")";
		}
		if (type == Type.REAL) {
			return nullNotZero ? "realArgument(" + v + ", " + index + ", " + strictNull + ")" : "real(" + v + ")";
		}
		if (type == Type.STRING) {
			return "string(" + v + ")";
		}
		if (type instanceof CompoundType ct) {
			if (ct.getTypes().size() == 2 && ct.containsNull()) {
				for (var t : ct.getTypes()) {
					if (t != Type.NULL) {
						if (t == Type.INT) return "toLongOrNull(" + v + ")";
					}
				}
			}
		}
		// Une classe simple : castArgument, dont l'échec ne remplit pas de pile (cf AI.DEFAULT_VALUE)
		var javaName = type.getJavaName(version);
		if (!javaName.equals("Object") && javaName.matches("[A-Z]\\w*")) {
			return "castArgument(" + v + ", " + javaName + ".class)";
		}
		return "(" + javaName + ") (" + v + ")";
	}

	public boolean isInConstructor() {
		return currentBlock != null && currentBlock.isInConstructor();
	}

	/** Ni hors de tout bloc, ni dans une méthode statique : dans une classe, `this` y existe. */
	public boolean inInstanceContext() {
		return currentBlock != null && !currentBlock.isInStaticMethod();
	}

	public boolean isOperationsEnabled() {
		return operationsEnabled;
	}

	public Options getOptions() {
		return options;
	}
}
