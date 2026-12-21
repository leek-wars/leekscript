package leekscript.compiler.expression;

import leekscript.compiler.AnalyzeError;
import leekscript.compiler.Hover;
import leekscript.compiler.Token;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.Location;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.AnalyzeError.AnalyzeErrorLevel;
import leekscript.compiler.bloc.AnonymousFunctionBlock;
import leekscript.compiler.bloc.ClassMethodBlock;
import leekscript.compiler.bloc.FunctionBlock;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.instruction.ClassDeclarationInstruction;
import leekscript.compiler.instruction.LeekGlobalDeclarationInstruction;
import leekscript.compiler.instruction.LeekVariableDeclarationInstruction;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;
import leekscript.compiler.bytecode.Unsupported;
import leekscript.runner.AI;
import leekscript.runner.LeekConstants;
import leekscript.runner.LeekFunctions;

import leekscript.common.Annotation;
import leekscript.common.CompoundType;
import leekscript.common.Error;
import leekscript.common.LanguageFeature;
import leekscript.common.Type;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class LeekVariable extends Expression {

	public static enum VariableType {
		LOCAL, GLOBAL, ARGUMENT, FIELD, STATIC_FIELD, THIS, THIS_CLASS, CLASS, SUPER, METHOD, STATIC_METHOD, SYSTEM_CONSTANT, SYSTEM_FUNCTION, FUNCTION, ITERATOR, MODULE_NAMESPACE
	}

	private final Token token;
	private VariableType type;
	private Type variableType = Type.ANY;
	private LeekVariableDeclarationInstruction declaration = null;
	private ClassDeclarationInstruction classDeclaration = null;
	private FunctionBlock functionDeclaration = null;
	// Variable en position d'appel, `f(...)` : une fonction à argument fichier n'est valable que là.
	private boolean called = false;
	private boolean box = false;
	private boolean isFinal = false;
	private LeekVariable variable;
	// Préfixe module du champ pour le codegen GLOBAL (`g_<prefix><name>`). "" = module
	// principal (byte-identique). Renseigné depuis la backing var en preAnalyze.
	// Module aliasé quand cette variable est un namespace `import * as Ns`.
	private leekscript.compiler.bloc.Module namespaceModule = null;
	private Type declaredType = null;
	private Type lastAssignedType = null;
	// Variable suivie (cf trackNarrowing) : instant de son dernier affinage, ou de sa dernière
	// affectation (cf getLastAssignedType) ; -1 tant qu'il n'y en a pas eu
	private MainLeekBlock narrowingMain = null;
	private int narrowingTick = -1;
	// Suivi d'une variable pour NarrowingInfo (cases de map), posé au preAnalyze. Drapeaux dans un
	// octet : LeekVariable est instanciée des milliers de fois (références comprises).
	private static final byte REASSIGNED = 1; // cf setReassigned
	private static final byte NULL_FREE_LITERAL = 2; // cf initializedBy
	private static final byte CELLS_MAY_BE_NULL = 4; // cf setCellsMayBeNull
	private byte flags = 0;
	private int entryPreservingUses = 0; // cf mayLoseEntries
	private int usageCount = 0;
	private LeekGlobalDeclarationInstruction globalDeclaration = null; // cf slotType
	// Lazy : la grande majorité des LeekVariable n'ont aucune annotation. Une
	// EnumSet.noneOf alloue un RegularEnumSet pour chaque variable construite,
	// ce qui se voit dans le profile sur Quantum (~milliers de LeekVariable).
	private EnumSet<Annotation> annotations = null;

	public LeekVariable(Token token, VariableType type) {
		this.token = token;
		token.setExpression(this);
		this.type = type;
	}

	/**
	 * Le nom d'un `import { nom }`, lié à ce qu'il importe : l'éditeur y trouve le survol, la
	 * définition et une référence de plus, comme sur un usage du nom. Reprend de la cible ce que
	 * preAnalyze reprend d'une variable trouvée, pour ce que lit hover().
	 */
	public static void importName(Token token, LeekVariable target) {
		var name = new LeekVariable(token, target.type); // le jeton garde la variable (Token.setExpression)
		name.variableType = target.variableType;
		name.classDeclaration = target.classDeclaration;
		name.functionDeclaration = target.functionDeclaration;
		name.variable = target;
	}

	public LeekVariable(Token token, VariableType variableType, Type type, boolean isFinal) {
		this(token, variableType);
		this.variableType = type;
		this.declaredType = type;
		this.isFinal = isFinal;
	}

	public LeekVariable(Token token, VariableType variableType, Type type, boolean isFinal, ClassDeclarationInstruction classDeclaration) {
		this(token, variableType, type, isFinal);
		this.classDeclaration = classDeclaration;
	}

	public LeekVariable(WordCompiler compiler, Token token, VariableType variableType) {
		this(token, variableType);
		this.box = compiler.getVersion() <= 1;
	}

	public LeekVariable(WordCompiler compiler, Token token, VariableType variableType, Type type) {
		this(token, variableType);
		this.variableType = type;
		this.declaredType = type;
		this.box = compiler.getVersion() <= 1;
	}

	public LeekVariable(Token token, VariableType type, boolean box) {
		this(token, type);
		this.box = box;
	}

	public LeekVariable(Token token, VariableType type, LeekVariableDeclarationInstruction declaration) {
		this(token, type);
		this.declaration = declaration;
		this.box = declaration.isCaptured();
	}

	public LeekVariable(Token token, VariableType variableType, Type type, LeekVariableDeclarationInstruction declaration) {
		this(token, variableType);
		this.declaration = declaration;
		this.box = declaration.isCaptured();
		this.variableType = type;
	}

	public LeekVariable(Token token, VariableType type, Type variableType, ClassDeclarationInstruction classDeclaration) {
		this(token, type);
		this.classDeclaration = classDeclaration;
		this.variableType = variableType;
	}

	public LeekVariable(Token token, VariableType type, Type variableType, FunctionBlock functionDeclaration) {
		this(token, type);
		this.functionDeclaration = functionDeclaration;
		this.variableType = variableType;
	}

	@Override
	public int getNature() {
		return VARIABLE;
	}

	@Override
	public Type getType() {
		// v5 : affinage périmé par un appel ou une écriture (cf MainLeekBlock.isNarrowingStale), on
		// revient au type déclaré
		if (narrowingMain != null) {
			var declared = getDeclaredType();
			if (variableType != declared && isNarrowingStale()) return declared;
		}
		return variableType;
	}

	/**
	 * Variable qu'un appel peut réassigner (champ, locale réaffectée et capturée par une closure) :
	 * son type affiné ne survit pas à l'appel.
	 */
	public void trackNarrowing(MainLeekBlock main) {
		if (main.hasSafeFieldNarrowing()) this.narrowingMain = main;
	}

	public boolean isNarrowingTracked() {
		return narrowingMain != null;
	}

	/** Calcule `supplier` sous le type déclaré de la variable, sans son affinage en cours. */
	public <T> T underDeclaredType(java.util.function.Supplier<T> supplier) {
		var narrowed = variableType;
		variableType = getDeclaredType();
		try {
			return supplier.get();
		} finally {
			variableType = narrowed;
		}
	}

	/** Affine la variable en `type`, qui vaut à partir de maintenant. */
	public void narrow(Type type) {
		setType(type);
		markNarrowed();
	}

	/** Le type (affiné, ou affecté) qu'on vient de poser vaut à partir de maintenant. */
	public void markNarrowed() {
		if (narrowingMain != null) narrowingTick = narrowingMain.getNarrowingTick();
	}

	private boolean isNarrowingStale() {
		return narrowingMain != null && narrowingTick >= 0 && narrowingMain.isNarrowingStale(narrowingTick, getName());
	}

	/**
	 * Returns the Java declaration type: the type used for the Java variable declaration.
	 * For narrowed variables, this may differ from getType() (which returns the narrowed type).
	 * This is needed during code generation to avoid calling methods that don't exist on Object.
	 */
	public Type getJavaDeclarationType() {
		if (this.variable != null) {
			return this.variable.getDeclaredType();
		}
		return variableType;
	}

	@Override
	public String toString() {
		return token.getWord();
	}

	@Override
	public boolean validExpression(WordCompiler compiler, MainLeekBlock mainblock) throws LeekExpressionException {
		return true;
	}

	public boolean isLeftValue() {
		if (type == VariableType.CLASS || type == VariableType.THIS || type == VariableType.THIS_CLASS || type == VariableType.SUPER || type == VariableType.SYSTEM_CONSTANT) {
			return false;
		}
		return true;
	}

	@Override
	public boolean nullable() {
		// return type != VariableType.CLASS && type != VariableType.THIS && type != VariableType.THIS_CLASS;
		return false;
	}

	public void setCalled() {
		called = true;
	}

	public VariableType getVariableType() {
		return type;
	}

	public void setVariableType(VariableType type) {
		this.type = type;
	}

	public String getName() {
		return token.getWord();
	}

	/** Nom du champ Java émis pour une variable GLOBAL (préfixé par module). */
	public String globalName() {
		return "g_" + token.getWord();
	}

	/** Le champ de la globale tel qu'il se lit depuis la classe en cours d'écriture. */
	public String globalName(JavaWriter writer) {
		return writer.ref(globalModule) + globalName();
	}

	private leekscript.compiler.bloc.Module globalModule;

	public void setGlobalModule(leekscript.compiler.bloc.Module module) {
		this.globalModule = module;
	}

	// Une fois par référence résolue : mayLoseEntries en dépend
	public void addUsage() {
		usageCount++;
	}

	public int getUsageCount() {
		return usageCount;
	}

	public void addAnnotation(Annotation a) {
		if (annotations == null) annotations = EnumSet.noneOf(Annotation.class);
		annotations.add(a);
	}

	public boolean hasAnnotation(Annotation a) {
		return annotations != null && annotations.contains(a);
	}

	@Override
	public void preAnalyze(WordCompiler compiler) throws LeekCompilerException {
		if (this.type == VariableType.SUPER) {
			return; // Déjà OK
		}
		// Cache locale du nom : token.getWord() était appelé jusqu'à 5× dans la
		// cascade de lookups, et getMainBlock() 2×.
		final String name = token.getWord();
		// Local variables first.
		var v = compiler.getCurrentBlock().getVariable(name, true);
		// Dans un module importé, une variable de type FUNCTION trouvée dans le bloc
		// partagé est une fonction du module PRINCIPAL qui « fuit » via la chaîne de
		// blocs (toutes les FunctionBlock sont parentées au bloc principal). On
		// l'ignore : la résolution doit passer par le module (fonctions propres +
		// imports). Les vraies locales/params (LOCAL/ARGUMENT) ne sont pas concernées.
		// TODO 3c (classes/globales) : envisager une vraie hiérarchie de blocs par
		// module (la chaîne ne remonterait pas au principal) plutôt que ce filtre.
		if (v != null && compiler.getModule() != null && !compiler.getModule().isMain()) {
			var vt = v.getVariableType();
			// Fuite via le bloc partagé : fonction/globale/classe-USER du module PRINCIPAL.
			// Les classes INTERNES (Array/Map/...) ne fuient pas (visibles partout).
			boolean leaked = vt == VariableType.FUNCTION || vt == VariableType.GLOBAL
					|| (vt == VariableType.CLASS && v.getClassDeclaration() != null && !v.getClassDeclaration().internal);
			if (leaked) {
				v = null;
				// Le nom fuité avait devancé un membre de la classe en cours (la chaîne de blocs est
				// parcourue avant les membres) : `cache` dans une méthode reste le champ de sa classe,
				// même si le point d'entrée a une fonction `cache`.
				for (var block = compiler.getCurrentBlock(); block != null; block = block.getParent()) {
					if (block instanceof ClassMethodBlock method) {
						v = method.getClassMember(name, true);
						break;
					}
				}
			}
		}
		if (v != null) {
			this.type = v.getVariableType();
			this.variableType = v.getType();
			this.globalModule = v.globalModule;
			this.declaration = v.getDeclaration();
			this.classDeclaration = v.getClassDeclaration();
			this.functionDeclaration = v.getFunctionDeclaration();
			this.isFinal = v.isFinal();
			this.box = v.box;
			this.variable = v;
			v.addUsage();
			var inference = compiler.getMainBlock().varInference(compiler);
			inference.reference(this);
			if (this.type == VariableType.FUNCTION && functionDeclaration instanceof FunctionBlock f) inference.functionRead(f);
			if (v.hasAnnotation(Annotation.DEPRECATED)) {
				compiler.addError(new AnalyzeError(token, AnalyzeErrorLevel.WARNING, Error.ANNOTATION_DEPRECATED_CALL, new String[] { v.getName() }));
			}
			// Lue dans sa propre valeur (`var f = function() { … f() … }`) : la closure la lit avant qu'elle soit posée
			if (declaration != null && declaration.isInitializing()) declaration.setSharedBox();
			if (declaration != null && declaration.getFunction() != compiler.getCurrentFunction()) {
				declaration.setCaptured();
				// Chaque fonction anonyme entre l'usage et la déclaration retient la variable
				for (var block = compiler.getCurrentFunction(); block != null && block != declaration.getFunction(); block = block.getParent()) {
					if (block instanceof AnonymousFunctionBlock anonymous) anonymous.addCapture(declaration);
				}
				if (v.isReassigned()) v.trackNarrowing(compiler.getMainBlock());
			}
			if (this.type == VariableType.FIELD) {
				operations += 1;
			}
			return;
		}
		final var mainBlock = compiler.getMainBlock();
		// Global user functions — résolution module-aware (imports + fonctions du
		// module courant ; privacy pour les modules importés). Cache le bloc résolu
		// pour que le codegen émette le bon nom interne (préfixé par module).
		var f = mainBlock.getUserFunction(name, compiler.getModule());
		if (f != null) {
			this.type = VariableType.FUNCTION;
			this.variableType = f.getType();
			this.functionDeclaration = f;
			f.getVariable().addUsage();
			if (f.hasAnnotation(Annotation.DEPRECATED)) {
				compiler.addError(new AnalyzeError(token, AnalyzeErrorLevel.WARNING, Error.ANNOTATION_DEPRECATED_CALL, new String[] { f.getName() }));
			}
			return;
		}
		// Variables de niveau module importées (et champs propres d'un module importé,
		// hors bloc partagé) — résolution module-aware via le registre des champs.
		// Gardé v5 (modules) : en v1-4, une classe/globale du bloc principal non trouvée
		// ci-dessus (ex. classe d'un include lu en LS1, sans valeur de classe) doit rester
		// une variable inconnue, comme avant les modules.
		final boolean modules = leekscript.common.LanguageFeature.MODULES.enabledIn(compiler.getVersion());
		var gv = modules ? mainBlock.getGlobal(name, compiler.getModule()) : null;
		if (gv != null) {
			this.type = VariableType.GLOBAL;
			this.variableType = gv.getType();
			this.globalModule = gv.globalModule;
			this.variable = gv;
			gv.addUsage();
			return;
		}
		// Classes importées (et classes propres d'un module importé, hors bloc partagé).
		var clazz = modules ? mainBlock.getDeclaredClass(name, compiler.getModule()) : null;
		if (clazz != null) {
			this.type = VariableType.CLASS;
			this.classDeclaration = clazz;
			this.variableType = clazz.classValueType;
			return;
		}
		// Namespace de module `import * as Ns` : Ns seul n'a pas de valeur, il sert
		// uniquement de receveur à `Ns.membre` (résolu par LeekObjectAccess).
		if (compiler.getModule() != null) {
			var ns = compiler.getModule().getNamespaceImport(name);
			if (ns != null) {
				this.type = VariableType.MODULE_NAMESPACE;
				this.namespaceModule = ns;
				this.variableType = Type.ANY;
				return;
			}
		}
		// LS constants
		var constant = LeekConstants.get(name, compiler.getVersion());
		if (constant != null) {
			this.type = VariableType.SYSTEM_CONSTANT;
			this.variableType = constant.getType();
			return;
		}
		// Redefined function — skip carrément si aucune redef dans tout le programme.
		if (mainBlock.hasRedefinedFunctions() && mainBlock.isRedefinedFunction(name)) {
			this.variableType = Type.ANY;
			return;
		}
		// LS functions
		var lf = LeekFunctions.getValue(name, compiler.getOptions().useExtra(), compiler.getVersion());
		if (lf != null) {
			// Son fichier est lu à la compilation, d'après le littéral de l'appel : prise comme
			// valeur, elle recevrait au combat un chemin au lieu du contenu.
			if (lf.hasFileArgument() && !called) {
				compiler.addError(new AnalyzeError(token, AnalyzeErrorLevel.ERROR, Error.FILE_PATH_EXPECTED));
			}
			this.type = VariableType.SYSTEM_FUNCTION;
			// v1-4 : signature sans génériques, comme avant qu'elles le deviennent
			boolean generics = leekscript.common.LanguageFeature.GENERICS.enabledIn(compiler.getVersion());
			this.variableType = generics ? lf.getVersions()[0].getType() : lf.getVersions()[0].getErasedType();
			for (int i = 1; i < lf.getVersions().length; ++i) {
				this.variableType = Type.versions(this.variableType, generics ? lf.getVersions()[i].getType() : lf.getVersions()[i].getErasedType());
			}
			return;
		}
		compiler.addError(new AnalyzeError(token, AnalyzeErrorLevel.ERROR, Error.UNKNOWN_VARIABLE_OR_FUNCTION, new String[] {
			name
		}));
	}

	@Override
	public void analyze(WordCompiler compiler) {
		if (this.variable != null) {
			this.variableType = constantValue != null ? constantValue.getType() : this.variable.getType();
		}
		// Court-circuit pour les variables THIS/THIS_CLASS/SUPER : check par type
		// avant d'appeler getCurrentClass() qui n'a de sens que pour ces variantes.
		// Pour SUPER, on cache getCurrentClass() pour éviter 3 appels.
		if (this.type == VariableType.THIS) {
			var currentClass = compiler.getCurrentClass();
			// Dans une enum, `this` est la valeur de la constante (cf writeJavaCode)
			if (currentClass.isEnum()) {
				this.enumThis = currentClass;
				this.variableType = currentClass.getEnumValueType();
			} else {
				this.variableType = currentClass.getType();
			}
		} else if (this.type == VariableType.THIS_CLASS) {
			this.variableType = compiler.getCurrentClass().classValueType;
		} else if (this.type == VariableType.SUPER) {
			var currentClass = compiler.getCurrentClass();
			var parent = currentClass != null ? currentClass.getParent() : null;
			if (parent != null) {
				this.variableType = parent.getClassValueType();
			}
		}
		// Redefined function — skip carrément si aucune redef dans tout le programme
		// (cas majoritaire). Le précédent isEmpty fast-path est dans le call ; ici
		// on évite aussi le compiler.getMainBlock() + l'appel.
		var mainBlock = compiler.getMainBlock();
		if (mainBlock.hasRedefinedFunctions() && mainBlock.isRedefinedFunction(token.getWord())) {
			this.variableType = Type.ANY;
			return;
		}
	}

	public ClassDeclarationInstruction getClassDeclaration() {
		return classDeclaration;
	}

	// v5 : `this` dans une méthode d'enum, qui désigne la valeur de la constante
	private ClassDeclarationInstruction enumThis = null;

	// v1-v4 : lecture d'une globale jamais réécrite, écrite comme son littéral et de son type (cf VarInference.global)
	private Expression constantValue = null;
	// v2-v4 : la lecture constante se déclare primitive (cf hasObjectJavaResult) ; la v1 garde son Java d'avant
	private boolean constantPrimitive = false;

	public void setConstantValue(Expression literal, boolean primitive) {
		constantValue = literal;
		constantPrimitive = primitive;
	}

	/** La déclaration de la globale que désigne cette variable, null sinon. */
	public LeekGlobalDeclarationInstruction getGlobalDeclaration() {
		return global();
	}

	private LeekGlobalDeclarationInstruction global() {
		if (globalDeclaration != null) return globalDeclaration;
		return variable != null && variable != this ? variable.globalDeclaration : null;
	}

	/** Le type écrit d'une locale, d'un paramètre ou d'une globale, null s'il est inféré ou `var`. */
	public Type getWrittenType() {
		if (declaration != null) return declaration.getWrittenType();
		var global = global();
		return global != null && global.isTyped() ? global.getLeekType().getType() : null;
	}

	/** Une globale au type écrit (pour une locale ou un paramètre, cf LeekVariableDeclarationInstruction.hasExplicitType). */
	public boolean hasExplicitType() {
		var global = global();
		return global != null && global.isTyped();
	}

	@Override
	public ClassDeclarationInstruction getEnum() {
		if (type == VariableType.THIS) return enumThis;
		if (declaration != null) return declaration.getEnum();
		var global = global();
		if (global != null) return global.isTyped() ? global.getLeekType().getEnum() : null;
		if (variable != null && variable != this) return variable.getEnum();
		// `RED` dans une méthode de l'enum
		if (type == VariableType.STATIC_FIELD && classDeclaration != null && classDeclaration.isEnum() && classDeclaration.getEnumConstants().containsKey(token.getWord())) return classDeclaration;
		return null;
	}

	public LeekVariableDeclarationInstruction getDeclaration() {
		return declaration;
	}

	/**
	 * Returns the original declared type, unaffected by narrowing.
	 * For local/argument variables: uses declaration.getType().
	 * For field/static field variables: uses the stored declaredType.
	 */
	public Type getDeclaredType() {
		if (declaration != null) return declaration.getType();
		return declaredType != null ? declaredType : variableType;
	}

	public Type getLastAssignedType() {
		// v5 : une affectation suivie d'un appel ne dit plus rien du type (cf markNarrowed)
		if (lastAssignedType != null && isNarrowingStale()) return null;
		return lastAssignedType;
	}
	public void setLastAssignedType(Type type) { this.lastAssignedType = type; }
	public void clearLastAssignedType() { this.lastAssignedType = null; }

	/**
	 * Variable déclarée, réécrite quelque part après sa déclaration (affectation, incrément,
	 * itérateur d'un foreach sans `var`). Posé au preAnalyze, donc connu de toute l'analyse.
	 */
	public void setReassigned() {
		flags |= REASSIGNED;
		if (declaration != null) declaration.setSharedBox();
	}
	public boolean isReassigned() { return (flags & REASSIGNED) != 0; }

	/**
	 * `expression` utilise la map d'une variable sans pouvoir lui retirer de clé : case lue ou
	 * écrite (`m[k]`), natif qui ne fait que lire, foreach. Cf mayLoseEntries.
	 */
	public static void addEntryPreservingUse(Expression expression) {
		if (expression.trim() instanceof LeekVariable reference && reference.variable != null) {
			reference.variable.entryPreservingUses++;
		}
	}

	/**
	 * La map de cette variable peut-elle perdre une clé par elle ? Oui dès qu'une utilisation
	 * n'est pas comptée par addEntryPreservingUse : mapRemove, mapClear, passage à une fonction,
	 * alias `var b = m`, `return m`…
	 */
	public boolean mayLoseEntries() { return usageCount > entryPreservingUses; }

	/** Déclaration de cette variable, initialisée par `value` : un littéral de map sans null ? */
	public void initializedBy(Expression value) {
		if (value != null && value.trim() instanceof LeekMap literal && literal.valuesAreNullFree()) flags |= NULL_FREE_LITERAL;
	}

	/** Écriture d'une case de la map de `tabular` qui peut y ranger null (NarrowingInfo.writesNullFree). */
	public static void setCellsMayBeNull(Expression tabular) {
		if (tabular.trim() instanceof LeekVariable reference && reference.variable != null) {
			reference.variable.flags |= CELLS_MAY_BE_NULL;
		}
	}

	/**
	 * Une case de la map de cette variable peut-elle valoir null ? Oui sauf si elle est initialisée
	 * par un littéral et que ses valeurs, comme toutes celles qu'on y écrit, ne valent jamais null
	 * par construction : un type non nullable ne suffit pas (NarrowingInfo.isNullFree).
	 */
	public boolean cellsMayBeNull() {
		return (flags & NULL_FREE_LITERAL) == 0 || (flags & CELLS_MAY_BE_NULL) != 0;
	}

	public FunctionBlock getFunctionDeclaration() {
		return functionDeclaration;
	}

	public leekscript.compiler.bloc.Module getNamespaceModule() {
		return namespaceModule;
	}

	/** FunctionBlock à émettre pour une variable de type FUNCTION : le bloc résolu et
	 * caché en preAnalyze (module-aware), sinon résolution main-context de secours. */
	public FunctionBlock getResolvedFunction(MainLeekBlock mainblock) {
		return functionDeclaration != null ? functionDeclaration : mainblock.getUserFunction(token.getWord());
	}

	public Token getToken() {
		return token;
	}

	/**
	 * L'expression désigne-t-elle une classe connue à la compilation ? Une classe nommée, ou `class`
	 * dans une méthode statique, écrit comme la classe englobante (cf writeThisClass).
	 */
	public static boolean isStaticClassReference(Expression expression, BytecodeWriter writer) {
		if (!(expression.trim() instanceof LeekVariable v)) return false;
		if (v.getVariableType() == VariableType.CLASS) return true;
		return v.getVariableType() == VariableType.THIS_CLASS && !writer.inInstanceContext();
	}

	public static boolean isStaticClassReference(Expression expression, JavaWriter writer) {
		if (!(expression.trim() instanceof LeekVariable v)) return false;
		if (v.getVariableType() == VariableType.CLASS) return true;
		return v.getVariableType() == VariableType.THIS_CLASS && !writer.inInstanceContext();
	}

	/** Lecture du champ statique `x` par son nom nu, dans la classe courante : sa boîte, ou getField. Valeur en Object. */
	private String staticFieldRead(MainLeekBlock mainblock, JavaWriter writer) {
		var current = mainblock.getWordCompiler().getCurrentClass();
		var box = current == null ? null : current.staticFieldBox(token.getWord(), current, writer);
		if (box != null) return box + ".get()";
		return mainblock.getWordCompiler().getCurrentClassVariable() + ".getField(\"" + token.getWord() + "\")";
	}

	/** v1 : une variable locale ou un paramètre dont la Box n'est tenue que par elle (cf LeekVariableDeclarationInstruction.isPrivateBox). */
	public static boolean hasPrivateBoxV1(Expression expression) {
		return expression.trim() instanceof LeekVariable v && (v.type == VariableType.LOCAL || v.type == VariableType.ARGUMENT)
			&& v.declaration != null && v.declaration.isPrivateBox();
	}

	/** v1 : une variable rangée sans Box (cf LeekVariableDeclarationInstruction.unboxIfPrivateV1). */
	public static boolean isUnboxedV1(Expression expression) {
		return expression.trim() instanceof LeekVariable v && v.declaration != null && v.declaration.isUnboxedV1();
	}

	public boolean isBox() {
		return this.box || (declaration != null && declaration.isBox());
	}

	public boolean isWrapper() {
		return declaration != null && declaration.isWrapper();
	}

	/**
	 * Une fonction système redéfinie (`count = 0` en v1, cf. MainLeekBlock) vit dans un
	 * `Box rfunction_<nom>`, pas dans un `u_<nom>` : ce dernier n'est jamais déclaré.
	 * writeJavaCode/compileL/compileSet le savaient déjà, mais AUCUNE des méthodes de
	 * mutation (+=, -=, ++, --, ...) ne le savait, et émettait `u_<nom>` → « cannot find
	 * symbol » à la compilation Java, donc combat ingénérable (remonté en prod 08/2026).
	 * Le Box supportant toutes ces opérations, on route simplement ces variables vers le
	 * chemin Box déjà en place, avec le bon préfixe.
	 */
	private boolean isRedefinedFunction(MainLeekBlock mainblock) {
		return mainblock.hasRedefinedFunctions() && mainblock.isRedefinedFunction(token.getWord());
	}

	private boolean isBoxLike(MainLeekBlock mainblock) {
		return isBox() || isRedefinedFunction(mainblock);
	}

	/**
	 * La boîte `Box rfunction_<nom>` d'une fonction redéfinie (`abs = …` en v1-3, cf MainLeekBlock), là où le
	 * Java la lit (une variable de fonction, pas un champ, une globale ou une méthode du même nom) ; null sinon.
	 */
	public BytecodeWriter.FieldVar bytecodeRedefinedBox(MainLeekBlock mainblock, BytecodeWriter writer) {
		if (!isRedefinedFunction(mainblock)) return null;
		switch (type) {
			case FIELD, STATIC_FIELD, GLOBAL, THIS, THIS_CLASS, SUPER, METHOD, STATIC_METHOD: return null;
			default: return writer.field(MainLeekBlock.redefinedField(token.getWord()));
		}
	}

	/** Nom Java de la variable locale : `rfunction_x` si fonction redéfinie, `u_x` sinon. */
	private String localName(MainLeekBlock mainblock) {
		return (isRedefinedFunction(mainblock) ? "rfunction_" : "u_") + token.getWord();
	}

	/** La variable vit dans un Box ou un Wrapper, champs exclus : lue par `.get()`, écrite par ses méthodes. */
	boolean isBoxSlot() {
		return isBox() && type != VariableType.FIELD && type != VariableType.STATIC_FIELD;
	}

	/**
	 * Lue par `u_x.get()` d'un Box ou d'un Wrapper (cf writeJavaCode) : un Long pour un integer.
	 * Idem pour un itérateur de foreach, déclaré boxé (cf hasBoxedSlot). Sauf narrowing, que
	 * writeNarrowed convertit ; narrowée depuis `T?` et lue telle quelle (cf
	 * readsNarrowedRaw), la lecture reste boxée.
	 */
	@Override
	public boolean hasBoxedJavaResult() {
		// Une globale constante s'écrit comme son littéral, primitif
		if (constantPrimitive) return constantValue.hasBoxedJavaResult();
		if (this.variable != null) {
			var slot = slotType();
			if (slot != this.variableType) return readsNarrowedRaw() && slot.boxedPrimitive() == this.variableType;
		}
		return isBoxSlot() || declaration != null && declaration.hasBoxedSlot();
	}

	/**
	 * Lecture narrowée laissée telle quelle (cf readsNarrowedRaw) sur un emplacement Object (any,
	 * union) narrowé par `instanceof` : le consommateur la convertit comme une valeur any (cf
	 * JavaWriter.codegenType).
	 */
	@Override
	public boolean hasObjectJavaResult() {
		if (constantPrimitive) return constantValue.hasObjectJavaResult();
		return this.variable != null && readsNarrowedRaw() && !slotType().assertNotNull().isPrimitive();
	}

	/**
	 * Lecture narrowée vers un primitif que rien ne convertit : une globale (lue sans
	 * writeNarrowed) ou un boolean (writeNarrowed ne convertit qu'integer et real, un champ
	 * statique est casté). Pas de conversion à la lecture : null s'y lirait false ou 0 si la
	 * variable est remise à null sous le narrowing.
	 */
	private boolean readsNarrowedRaw() {
		return this.variableType.isPrimitive() && (type == VariableType.GLOBAL || this.variableType == Type.BOOL && type != VariableType.STATIC_FIELD);
	}

	/**
	 * Type avec lequel l'emplacement Java est déclaré. Il doit rester stable pendant l'analyse,
	 * où le narrowing réécrit en place le type de la variable et où LeekFunctionCall consulte
	 * hasObjectJavaResult : pour une globale, celui de sa déclaration (inféré de sa valeur en
	 * strict, cf MainLeekBlock) ; sinon le type déclaré. Exception : un itérateur, dont
	 * l'emplacement suit le type de sa variable (cf getIteratorJavaName), narrowé pendant
	 * l'analyse. À distinguer de javaSlotType, qui lit pour une globale le type courant de sa
	 * variable (codegen des écritures).
	 */
	private Type slotType() {
		if (this.variable.globalDeclaration != null) return this.variable.globalDeclaration.getType();
		if (declaration != null && declaration.isIterator()) return this.variable.getType();
		return getJavaDeclarationType();
	}

	public void setGlobalDeclaration(LeekGlobalDeclarationInstruction globalDeclaration) {
		this.globalDeclaration = globalDeclaration;
	}

	/**
	 * Primitif dont l'emplacement Java de la variable est la boîte : déclaration `T?` (locale,
	 * paramètre, globale, champ) ou itérateur de foreach typé. Une affectation native
	 * (`u_x = v`, `u_x += v`, `++u_x`) y rend ce type boxé. Null pour un emplacement primitif ou
	 * Object, pour une variable en Box (écrite par ses méthodes) et pour un champ statique.
	 */
	public Type boxedSlotType() {
		if (this.variable == null || isBox() || type == VariableType.STATIC_FIELD) return null;
		var slot = slotType();
		return declaration != null && declaration.hasBoxedSlot() ? slot : slot.boxedPrimitive();
	}

	/**
	 * `x <op>= v`, `x = v` ou `x++` sur une variable en Box passe par une méthode du Box (ou du
	 * Wrapper d'une variable capturée) qui renvoie un Object, quel que soit le type de la variable :
	 * add_eq, set, coalesce_eq… Sauf `/=` hors v1 (div_eq rend un double, mais pas arithmetic_eq,
	 * cf compileConvertedArithmetic) et les incréments d'un Box<T>, qui rendent T.
	 */
	public boolean writesObjectThroughBox(int operator, int version) {
		if (!isBoxSlot()) return false;
		if (operator == Operators.DIVIDEASSIGN) return version == 1 || JavaWriter.arithmeticConversion(javaSlotType(), Type.REAL, AI.ArithmeticOperation.DIV) != null;
		if (Operators.isIncrement(operator)) return inUntypedBox(version);
		return true;
	}

	/**
	 * La variable vit dans un Wrapper ou un Box brut, dont les incréments rendent un Object (un
	 * Box<T> les rend en T) : locale capturée, argument capturé en v1, argument d'une fonction
	 * anonyme (en Box, il est capturé ou en v1) (cf FunctionBlock, AnonymousFunctionBlock),
	 * paramètre par référence ou à valeur par défaut en v1 et itérateur de foreach en v1
	 * (cf isUntypedBox).
	 */
	private boolean inUntypedBox(int version) {
		if (declaration == null) return false;
		if (type == VariableType.ARGUMENT && declaration.getFunction() instanceof AnonymousFunctionBlock) return true;
		if (declaration.isUntypedBox()) return true;
		return declaration.isCaptured() && (type == VariableType.LOCAL || version == 1);
	}

	// Émet le mot-clé `class`. Dans une méthode d'instance (ou un constructeur), il
	// doit désigner la classe *runtime* de l'objet courant — sinon un `class` hérité
	// d'une classe parente renverrait toujours la classe parente (bug :
	// class.name affichait "A" au lieu de "B"). On le résout donc comme `this.class`
	// via classOf(...). Dans une méthode statique il n'y a pas de `this` : on garde la
	// classe englobante (compile-time).
	private void writeThisClass(MainLeekBlock mainblock, JavaWriter writer) {
		var classVariable = mainblock.getWordCompiler().getCurrentClassVariable();
		if (writer.inInstanceContext()) {
			writer.addCode("classOf(" + classVariable + ".this)");
		} else {
			writer.addCode(classVariable);
		}
	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		if (constantValue != null) {
			constantValue.writeJavaCode(mainblock, writer, parenthesis);
			return;
		}
		if (type == VariableType.THIS && enumThis != null) {
			// La valeur de la constante, receveur de la méthode (cf AI.EnumObject)
			var value = mainblock.getWordCompiler().getCurrentClassVariable() + ".this.$v";
			writer.addCode(variableType == Type.STRING ? "((String) " + value + ")" : "((long) (Long) " + value + ")");
		} else if (type == VariableType.THIS) {
			writer.addCode(mainblock.getWordCompiler().getCurrentClassVariable() + ".this");
		} else if (type == VariableType.THIS_CLASS) {
			writeThisClass(mainblock, writer);
		} else if (type == VariableType.SUPER) {
			writer.addCode(writer.ref(classDeclaration.getParent().getModule()) + "u_" + classDeclaration.getParent().getInternalName());
		} else if (type == VariableType.FIELD) {
			// Le champ Java garde son type déclaré : sans cast, `if (m instanceof B) m.doStuff()`
			// cherche la méthode de B sur une variable de type A → « cannot find symbol ».
			writeNarrowed(mainblock, writer, javaField(mainblock));
		} else if (type == VariableType.STATIC_FIELD && mainblock.getWordCompiler().getCurrentClassVariable() != null) {
			// Champ static final à initialiseur littéral : inliné, comme les
			// constantes moteur (SYSTEM_CONSTANT ci-dessous). Cf ConstantFolder.
			var constant = ConstantFolder.staticFinalLiteral(classDeclaration, token.getWord(), mainblock.getWordCompiler().getCurrentClass());
			if (constant != null) {
				writer.addCode("(");
				constant.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
				return;
			}
			// Un champ statique est stocké en Object : une valeur rangée par un chemin
			// dynamique (`/=`, `??=`…) peut être un Long ou un Double. Pour big_integer
			// on convertit au lieu de caster, sinon la lecture jette une
			// ClassCastException (IMPOSSIBLE_CAST).
			var read = staticFieldRead(mainblock, writer);
			if (variableType == Type.BIG_INT) {
				writer.addCode("BigIntegerValue.valueOf(" + writer.getAIThis() + ", " + read + ")");
				return;
			}
			// Idem pour integer et real : une opération composée peut avoir rangé
			// l'autre type numérique (`b /= 4` range un Double, `b \= 2` un Long).
			// On convertit comme le fait openResultConversion pour les variables
			// locales, au lieu d'un cast Java qui jetterait une ClassCastException.
			if (variableType == Type.INT || variableType == Type.REAL) {
				writer.addCode("((Number) " + read + ")." + (variableType == Type.INT ? "longValue()" : "doubleValue()"));
				return;
			}
			if (variableType != Type.ANY) {
				if (parenthesis) writer.addCode("(");
				if (variableType.isPrimitive()) {
					writer.addCode("(" + variableType.getJavaPrimitiveName(mainblock.getVersion()) + ") ");
				}
				writer.addCode("(" + variableType.getJavaName(mainblock.getVersion()) + ") ");
			}
			writer.addCode(read);
			if (variableType != Type.ANY) {
				if (parenthesis) writer.addCode(")");
			}
		} else if (type == VariableType.METHOD && mainblock.getWordCompiler().getCurrentClassVariable() != null) {
			writer.addCode(mainblock.getWordCompiler().getCurrentClassVariable() + ".getField(\"" + token.getWord() + "\")");
		} else if (type == VariableType.STATIC_METHOD && mainblock.getWordCompiler().getCurrentClassVariable() != null) {
			writer.addCode(mainblock.getWordCompiler().getCurrentClassVariable() + ".getField(\"" + token.getWord() + "\")");
		} else if (mainblock.isRedefinedFunction(token.getWord())) {
			writer.addCode("rfunction_" + token.getWord() + ".get()");
		} else if (type == VariableType.FUNCTION) {
			FunctionBlock user_function = getResolvedFunction(mainblock);
			writer.generateAnonymousUserFunction(user_function);
			writer.addCode(writer.ref(user_function.getModule()) + "ufunction_" + user_function.getInternalName());
		} else if (type == VariableType.SYSTEM_CONSTANT) {
			var constant = LeekConstants.get(token.getWord());
			if (constant.getType() == Type.INT) writer.addCode(String.valueOf(constant.getIntValue()) + "l");
			else if (constant.getType() == Type.REAL) {
				if (constant == LeekConstants.NaN) {
					writer.addCode("Double.NaN");
				} else if (constant == LeekConstants.Infinity) {
					writer.addCode("Double.POSITIVE_INFINITY");
				} else {
					writer.addCode(String.valueOf(constant.getValue()));
				}
			}
			else writer.addCode("null");
		} else if (type == VariableType.SYSTEM_FUNCTION) {
			FunctionBlock user_function = mainblock.getUserFunction(token.getWord());
			if (user_function != null) {
				writer.generateAnonymousUserFunction(user_function);
				writer.addCode(writer.ref(user_function.getModule()) + "ufunction_" + user_function.getInternalName());
			} else {
				var system_function = LeekFunctions.getValue(token.getWord(), writer.getOptions().useExtra(), mainblock.getVersion());
				writer.generateAnonymousSystemFunction(system_function);
				// String namespace = LeekFunctions.getNamespace(token.getWord());
				writer.addCode(system_function.getStandardClass() + "_" + token.getWord());
				// writer.addCode("LeekValueManager.getFunction(" + namespace + "." + token.getWord() + ")");
			}
		} else if (type == VariableType.GLOBAL) {
			if (mainblock.getWordCompiler().getVersion() <= 1) {
				writer.addCode(globalName(writer) + ".get()");
			} else {
				writer.addCode(globalName(writer));
			}
		} else if (type == VariableType.CLASS) {
			if (classDeclaration.internal) {
				if (token.getWord().equals("Array") && mainblock.getVersion() <= 3) {
					writer.addCode("legacyArrayClass");
				} else {
					writer.addCode(token.getWord().toLowerCase() + "Class");
				}
			} else {
				writer.addCode(writer.ref(classDeclaration.getModule()) + "u_" + classDeclaration.getInternalName());
			}
		} else {
			// Check if the variable was narrowed during analysis: if the expression's type
			// differs from the declaration variable's Java type, emit a cast so that
			// methods like .get(), .doubleValue() work on the narrowed type.
			if (isWrapper() || isBox()) {
				writeNarrowed(mainblock, writer, "u_" + token.getWord() + ".get()");
			} else {
				writeNarrowed(mainblock, writer, "u_" + token.getWord());
			}
		}
	}

	// ---- Backend bytecode : variables locales (ni Box ni Wrapper), globales v2+, constantes ----

	private boolean isBytecodeGlobal(MainLeekBlock mainblock) {
		return type == VariableType.GLOBAL && mainblock.getVersion() >= 2 && !isBox() && !mainblock.isRedefinedFunction(token.getWord());
	}

	/** Le champ `g_x` de la globale, dans la classe de son module (globalName(writer)). */
	public BytecodeWriter.FieldVar bytecodeGlobalField(BytecodeWriter writer) {
		return writer.field(globalModule, globalName());
	}

	/** La variable Java lue ou écrite telle quelle : `u_x` d'une locale ou d'un paramètre, champ `g_x` d'une globale. */
	private BytecodeWriter.Slot bytecodeSlot(MainLeekBlock mainblock, BytecodeWriter writer) {
		if (isBytecodeGlobal(mainblock)) return bytecodeGlobalField(writer);
		// Champ d'instance : le champ Java `x`, trouvé comme javac depuis la classe en cours
		if (type == VariableType.FIELD) return bytecodeField(mainblock, writer, token.getWord());
		if ((type != VariableType.LOCAL && type != VariableType.ARGUMENT) || declaration == null || mainblock.isRedefinedFunction(token.getWord()) || isWrapper() || isBox()) {
			throw new Unsupported("variable " + type);
		}
		return writer.local(declaration);
	}

	/** La boîte (Box / Wrapper) d'une variable d'itération capturée, null si elle s'écrit directement. */
	public BytecodeWriter.Slot bytecodeIteratorBox(MainLeekBlock mainblock, BytecodeWriter writer) {
		// (une globale v1 est une Box : `g_x.set(…)`)
		var box = bytecodeBox(mainblock, writer);
		return box != null ? box : bytecodeGlobalBox(mainblock, writer);
	}

	/** La variable d'itération d'un foreach, écrite telle quelle (pas de Box). */
	public BytecodeWriter.Slot bytecodeIteratorSlot(MainLeekBlock mainblock, BytecodeWriter writer) {
		if (isBox()) throw new Unsupported("itérateur en Box");
		return bytecodeSlot(mainblock, writer);
	}

	/** Variable locale ou paramètre vivant dans un Box ou un Wrapper (capturé) : l'emplacement de la boîte, null sinon. */
	private BytecodeWriter.Slot bytecodeBox(MainLeekBlock mainblock, BytecodeWriter writer) {
		if ((type != VariableType.LOCAL && type != VariableType.ARGUMENT) || mainblock.isRedefinedFunction(token.getWord())) return null;
		if (!isWrapper() && !isBox()) return null;
		// (une variable de la console n'a pas de déclaration : sa Box est rangée sous la variable)
		if (declaration == null) return writer.localOrNull(variable != null ? variable : this);
		return writer.local(declaration);
	}

	/** compileL d'une variable : sa boîte (getVariable d'un Wrapper), la valeur d'une variable directe. */
	@Override
	public JExpr bytecodeL(MainLeekBlock mainblock, BytecodeWriter writer) {
		if (constantValue != null) return writer.expr(mainblock, constantValue);
		var redefined = bytecodeRedefinedBox(mainblock, writer);
		if (redefined != null) return new JExpr.Read(redefined);
		var box = bytecodeBox(mainblock, writer);
		if (box != null) {
			if (isWrapper()) return new JExpr.Call(new JExpr.Read(box), "getVariable", List.of());
			return new JExpr.Read(box);
		}
		switch (type) {
			case LOCAL, ARGUMENT -> { return new JExpr.Read(bytecodeSlot(mainblock, writer)); }
			case GLOBAL -> { return new JExpr.Read(bytecodeGlobalField(writer)); }
			case FIELD -> { return new JExpr.Call(new JExpr.This(), "getFieldL", List.of(JExpr.of(token.getWord()))); }
			case STATIC_FIELD -> { return new JExpr.Call(writer.classVariable(mainblock), "getFieldL", List.of(JExpr.of(token.getWord()))); }
			case THIS, THIS_CLASS, SUPER, SYSTEM_FUNCTION, SYSTEM_CONSTANT, FUNCTION, CLASS -> { return toBytecode(mainblock, writer); }
			default -> throw new Unsupported("compileL de " + type);
		}
	}

	/** Globale v1 : un champ `Box<T> g_x`, lu par get() et écrit par les méthodes de la boîte. */
	private BytecodeWriter.Slot bytecodeGlobalBox(MainLeekBlock mainblock, BytecodeWriter writer) {
		if (type != VariableType.GLOBAL || mainblock.getVersion() >= 2 || mainblock.isRedefinedFunction(token.getWord())) return null;
		return bytecodeGlobalField(writer);
	}

	@Override
	public JExpr bytecodeSetCopy(MainLeekBlock mainblock, BytecodeWriter writer, Expression expr) {
		var redefined = bytecodeRedefinedBox(mainblock, writer);
		if (redefined != null) return new JExpr.Call(new JExpr.Read(redefined), "set", List.of(writer.expr(mainblock, expr)));
		if (type == VariableType.FIELD || type == VariableType.STATIC_FIELD || mainblock.isRedefinedFunction(token.getWord())) throw new Unsupported("copie dans " + type);
		var global = bytecodeGlobalBox(mainblock, writer);
		if (global != null) return new JExpr.Call(new JExpr.Read(global), "set", List.of(expr.bytecodeL(mainblock, writer)));
		if (type == VariableType.GLOBAL) return new JExpr.Assign(bytecodeSlot(mainblock, writer), writer.expr(mainblock, expr));
		var box = bytecodeBox(mainblock, writer);
		if (box != null) return new JExpr.Call(new JExpr.Read(box), "set", List.of(writer.compileConvert(mainblock, 0, expr, this.variableType)));
		return new JExpr.Assign(bytecodeSlot(mainblock, writer), writer.expr(mainblock, expr));
	}

	/** Les affectations d'une variable en boîte : méthodes du Box / Wrapper (set, increment, add_eq…). */
	private JExpr bytecodeBoxAssign(MainLeekBlock mainblock, BytecodeWriter writer, BytecodeWriter.Slot box, int operator, Expression value) {
		var boxValue = new JExpr.Read(box);
		switch (operator) {
			case Operators.ASSIGN: {
				if (isWrapper()) {
					// La valeur par compileL comme le Java : une l-value partage sa boîte (setBox en v1),
					// un appel any de v1 passe sans load() (setBoxOrValue déballe lui-même)
					var method = !value.isLeftValue() ? "setBoxOrValue" : mainblock.getVersion() <= 1 ? "setBox" : "set";
					return new JExpr.Call(boxValue, method, List.of(value.bytecodeL(mainblock, writer)));
				}
				var assignType = (this.declaration != null) ? this.declaration.getType() : this.variableType;
				return new JExpr.Call(boxValue, "set", List.of(writer.compileConvert(mainblock, 0, value, assignType)));
			}
			case Operators.INCREMENT: return new JExpr.Call(boxValue, "increment", List.of());
			case Operators.DECREMENT: return new JExpr.Call(boxValue, "decrement", List.of());
			case Operators.PRE_INCREMENT: return new JExpr.Call(boxValue, "pre_increment", List.of());
			case Operators.PRE_DECREMENT: return new JExpr.Call(boxValue, "pre_decrement", List.of());
		}
		AI.ArithmeticOperation arithmetic = switch (operator) {
			case Operators.ADDASSIGN -> AI.ArithmeticOperation.ADD;
			case Operators.MINUSASSIGN -> AI.ArithmeticOperation.SUB;
			case Operators.MULTIPLIEASSIGN -> AI.ArithmeticOperation.MUL;
			case Operators.DIVIDEASSIGN -> AI.ArithmeticOperation.DIV;
			case Operators.MODULUSASSIGN -> AI.ArithmeticOperation.MOD;
			case Operators.POWERASSIGN -> AI.ArithmeticOperation.POW;
			default -> null;
		};
		if (arithmetic != null) {
			// La conversion vers le type déclaré d'abord (compileConvertedArithmetic), même en v1
			var target = JavaWriter.arithmeticConversion(javaSlotType(), value.getType(), arithmetic);
			if (target != null) return bytecodeContainerOperation(writer, boxValue, "arithmetic_eq", writer.expr(mainblock, value), arithmetic, target);
			if (mainblock.getVersion() == 1 && arithmetic == AI.ArithmeticOperation.DIV) return new JExpr.Call(boxValue, "div_eq_v1", List.of(writer.expr(mainblock, value)));
			var method = switch (arithmetic) { case ADD -> "add_eq"; case SUB -> "sub_eq"; case MUL -> "mul_eq"; case DIV -> "div_eq"; case MOD -> "mod_eq"; default -> "pow_eq"; };
			return new JExpr.Call(boxValue, method, List.of(writer.expr(mainblock, value)));
		}
		AI.BitOperation bit = switch (operator) {
			case Operators.INTEGER_DIVISION_EQ -> AI.BitOperation.INTDIV;
			case Operators.BITOR_ASSIGN -> AI.BitOperation.BOR;
			case Operators.BITAND_ASSIGN -> AI.BitOperation.BAND;
			case Operators.BITXOR_ASSIGN -> AI.BitOperation.BXOR;
			case Operators.SHIFT_LEFT_ASSIGN -> AI.BitOperation.SHL;
			case Operators.SHIFT_RIGHT_ASSIGN -> AI.BitOperation.SHR;
			case Operators.SHIFT_UNSIGNED_RIGHT_ASSIGN -> AI.BitOperation.USHR;
			default -> throw new Unsupported("affectation de boîte " + operator);
		};
		var target = JavaWriter.containerBitConversion(javaSlotType());
		if (target != null) return bytecodeContainerOperation(writer, boxValue, "bit_eq", writer.expr(mainblock, value), bit, target);
		return new JExpr.Call(boxValue, bit.name().toLowerCase(Locale.ROOT) + "_eq", List.of(writer.expr(mainblock, value)));
	}

	/** writeContainerOperation sur une boîte : `box.<méthode>(e, Opération.X, Type.Y)`. */
	private static JExpr bytecodeContainerOperation(BytecodeWriter writer, JExpr box, String method, JExpr value, Enum<?> operation, Type target) {
		String typeName = target == Type.BOOL ? "BOOL" : target == Type.INT ? "INT" : target == Type.REAL ? "REAL" : "BIG_INT";
		return new JExpr.Call(box, method, List.of(value, new JExpr.GetStatic(operation.getDeclaringClass(), operation.name()), new JExpr.GetStatic(Type.class, typeName)));
	}

	/** Le type vers lequel convertir le résultat d'une opération rangée dans la variable (globalCastType pour une globale). */
	private Type bytecodeCastType(MainLeekBlock mainblock) {
		return isBytecodeGlobal(mainblock) ? globalCastType() : this.variableType;
	}

	@Override
	public JExpr toBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		if (constantValue != null) return writer.expr(mainblock, constantValue);
		if (type == VariableType.SYSTEM_CONSTANT) {
			var constant = LeekConstants.get(token.getWord());
			if (constant.getType() == Type.INT) return JExpr.of((long) constant.getIntValue());
			if (constant.getType() == Type.REAL) {
				if (constant == LeekConstants.NaN) return new JExpr.GetStatic(Double.class, "NaN");
				if (constant == LeekConstants.Infinity) return new JExpr.GetStatic(Double.class, "POSITIVE_INFINITY");
				return JExpr.of(constant.getValue());
			}
			return JExpr.nul();
		}
		// Une globale se lit telle quelle (sans writeNarrowed)
		if (isBytecodeGlobal(mainblock)) return new JExpr.Read(bytecodeSlot(mainblock, writer));
		var currentClass = mainblock.getWordCompiler().getCurrentClass();
		var redefined = bytecodeRedefinedBox(mainblock, writer);
		if (redefined != null) return new JExpr.Call(new JExpr.Read(redefined), "get", List.of());
		// Fonction utilisateur comme valeur : le champ `ufunction_<nom>` de l'IA
		FunctionBlock valueFunction = type == VariableType.FUNCTION ? getResolvedFunction(mainblock)
			: type == VariableType.SYSTEM_FUNCTION ? mainblock.getUserFunction(token.getWord()) : null;
		if (valueFunction != null) {
			final var function = valueFunction;
			return new JExpr.Read(writer.functionValue(function, w -> function.bytecodeFunctionValue(mainblock, w)));
		}
		// Fonction système comme valeur : le champ `<Classe>_<nom>` de la classe en cours
		if (type == VariableType.SYSTEM_FUNCTION) {
			return new JExpr.Read(writer.systemFunctionValue(LeekFunctions.getValue(token.getWord(), writer.options.useExtra(), mainblock.getVersion())));
		}
		if (type == VariableType.THIS_CLASS) {
			if (currentClass == null) throw new Unsupported("class hors classe");
			var classVariable = mainblock.getWordCompiler().getCurrentClassVariable();
			if (writer.inInstanceContext()) return JExpr.call("classOf", writer.thisOf(writer.typeNamed(classVariable)));
			return new JExpr.Read(writer.fieldNamed(classVariable));
		}
		if (type == VariableType.THIS) {
			if (currentClass == null) throw new Unsupported("this hors classe");
			var selfClass = writer.typeNamed(mainblock.getWordCompiler().getCurrentClassVariable());
			var self = writer.thisOf(selfClass);
			if (enumThis == null) return self;
			// La valeur de la constante, receveur de la méthode (cf AI.EnumObject), lue comme javac par la classe de l'enum
			JExpr value = new JExpr.Read(new BytecodeWriter.MemberVar(self, selfClass, "$v", Object.class));
			if (variableType == Type.STRING) return new JExpr.Cast(String.class, value);
			return new JExpr.Call(new JExpr.Cast(Long.class, value), "longValue", List.of());
		}
		if (type == VariableType.SUPER) return new JExpr.Read(writer.field(classDeclaration.getParent().getModule(), "u_" + classDeclaration.getParent().getInternalName()));
		if (type == VariableType.CLASS) {
			if (classDeclaration.internal) {
				var name = token.getWord().equals("Array") && mainblock.getVersion() <= 3 ? "legacyArrayClass" : token.getWord().toLowerCase() + "Class";
				return new JExpr.Read(writer.fieldNamed(name));
			}
			return new JExpr.Read(writer.field(classDeclaration.getModule(), "u_" + classDeclaration.getInternalName()));
		}
		if ((type == VariableType.METHOD || type == VariableType.STATIC_METHOD) && currentClass != null) {
			return new JExpr.Call(writer.classVariable(mainblock), "getField", List.of(JExpr.of(token.getWord())));
		}
		if (type == VariableType.STATIC_FIELD && currentClass != null) {
			var constant = ConstantFolder.staticFinalLiteral(classDeclaration, token.getWord(), currentClass);
			if (constant != null) return writer.expr(mainblock, constant);
			JExpr read;
			if (currentClass.hasStaticFieldBox(token.getWord(), currentClass)) {
				read = new JExpr.Call(new JExpr.Read(writer.field(currentClass.staticFieldBoxField(token.getWord()))), "get", List.of());
			} else {
				read = new JExpr.Call(writer.classVariable(mainblock), "getField", List.of(JExpr.of(token.getWord())));
			}
			if (variableType == Type.BIG_INT) return new JExpr.StaticCall(leekscript.runner.values.BigIntegerValue.class, "valueOf", List.of(writer.aiThis(), read));
			if (variableType == Type.INT || variableType == Type.REAL) {
				return new JExpr.Call(new JExpr.Cast(Number.class, read), variableType == Type.INT ? "longValue" : "doubleValue", List.of());
			}
			if (variableType != Type.ANY) {
				read = new JExpr.Cast(writer.javaClass(variableType), read);
				if (variableType.isPrimitive()) read = new JExpr.Cast(writer.primitiveClass(variableType), read);
			}
			return read;
		}
		if (type == VariableType.FIELD) {
			JExpr field = new JExpr.Read(bytecodeSlot(mainblock, writer));
			if (needsNarrowingCast(mainblock.getVersion())) return new JExpr.Cast(writer.primitiveClass(this.variableType), field);
			if (needsPrimitiveNarrowingConversion(mainblock.getVersion())) {
				if (this.variableType == Type.INT) return JExpr.call("longint", field);
				if (this.variableType == Type.REAL) return JExpr.call("real", field);
			}
			return field;
		}
		var globalBox = bytecodeGlobalBox(mainblock, writer);
		if (globalBox != null) return new JExpr.Call(new JExpr.Read(globalBox), "get", List.of());
		var box = bytecodeBox(mainblock, writer);
		JExpr base = box != null ? new JExpr.Call(new JExpr.Read(box), "get", List.of()) : new JExpr.Read(bytecodeSlot(mainblock, writer));
		if (needsNarrowingCast(mainblock.getVersion())) {
			return new JExpr.Cast(writer.primitiveClass(this.variableType), base);
		} else if (needsPrimitiveNarrowingConversion(mainblock.getVersion())) {
			if (this.variableType == Type.INT) return JExpr.call("longint", base);
			if (this.variableType == Type.REAL) return JExpr.call("real", base);
		}
		return base;
	}

	@Override
	public JExpr bytecodeAssign(MainLeekBlock mainblock, BytecodeWriter writer, int operator, Expression value) {
		var redefined = bytecodeRedefinedBox(mainblock, writer);
		if (redefined != null) {
			// compileSet : `rfunction_x.set(valeur)` ; les autres affectations, par la boîte (isBoxLike)
			if (operator == Operators.ASSIGN) return new JExpr.Call(new JExpr.Read(redefined), "set", List.of(writer.expr(mainblock, value)));
			if (operator != Operators.COALESCE_ASSIGN) return bytecodeBoxAssign(mainblock, writer, redefined, operator, value);
		}
		// (??= d'une fonction redéfinie : sa boîte, dans bytecodeCoalesceEq)
		if (operator == Operators.COALESCE_ASSIGN) return bytecodeCoalesceEq(mainblock, writer, value);
		if (type == VariableType.FIELD) return bytecodeFieldAssign(mainblock, writer, operator, value);
		if (type == VariableType.STATIC_FIELD) return bytecodeStaticFieldAssign(mainblock, writer, operator, value);
		var globalBox = bytecodeGlobalBox(mainblock, writer);
		if (globalBox != null) {
			// compileSet d'une globale v1 : la valeur telle quelle dans la boîte
			if (operator == Operators.ASSIGN) return new JExpr.Call(new JExpr.Read(globalBox), "set", List.of(writer.expr(mainblock, value)));
			return bytecodeBoxAssign(mainblock, writer, globalBox, operator, value);
		}
		var box = bytecodeBox(mainblock, writer);
		if (box != null) return bytecodeBoxAssign(mainblock, writer, box, operator, value);
		switch (operator) {
			case Operators.ASSIGN: return bytecodeSet(mainblock, writer, value);
			case Operators.INCREMENT: return bytecodeIncDec(mainblock, writer, true, true);
			case Operators.DECREMENT: return bytecodeIncDec(mainblock, writer, false, true);
			case Operators.PRE_INCREMENT: return bytecodeIncDec(mainblock, writer, true, false);
			case Operators.PRE_DECREMENT: return bytecodeIncDec(mainblock, writer, false, false);
			case Operators.ADDASSIGN: return bytecodeArithmeticEq(mainblock, writer, value, "+", isBytecodeGlobal(mainblock) ? addEqMethod(mainblock) : "add_eq");
			case Operators.MINUSASSIGN: return bytecodeArithmeticEq(mainblock, writer, value, "-", "sub");
			case Operators.MULTIPLIEASSIGN: return bytecodeArithmeticEq(mainblock, writer, value, "*", "mul");
			case Operators.DIVIDEASSIGN: return bytecodeOperationEq(mainblock, writer, value, "div", divTarget(bytecodeCastType(mainblock)));
			case Operators.MODULUSASSIGN: return bytecodeModEq(mainblock, writer, value);
			case Operators.POWERASSIGN: return bytecodeOperationEq(mainblock, writer, value, "pow", bytecodeCastType(mainblock));
			case Operators.INTEGER_DIVISION_EQ: return bytecodeBitAssign(mainblock, writer, value, AI.BitOperation.INTDIV, null);
			case Operators.BITOR_ASSIGN: return bytecodeBitAssign(mainblock, writer, value, AI.BitOperation.BOR, "|");
			case Operators.BITAND_ASSIGN: return bytecodeBitAssign(mainblock, writer, value, AI.BitOperation.BAND, "&");
			case Operators.BITXOR_ASSIGN: return bytecodeBitAssign(mainblock, writer, value, AI.BitOperation.BXOR, "^");
			case Operators.SHIFT_LEFT_ASSIGN: return bytecodeBitAssign(mainblock, writer, value, AI.BitOperation.SHL, "<<");
			case Operators.SHIFT_RIGHT_ASSIGN: return bytecodeBitAssign(mainblock, writer, value, AI.BitOperation.SHR, ">>");
			case Operators.SHIFT_UNSIGNED_RIGHT_ASSIGN: return bytecodeBitAssign(mainblock, writer, value, AI.BitOperation.USHR, ">>>");
		}
		throw new Unsupported("affectation " + operator);
	}

	/** compileCoalesceEq : `a ??= b`, par la boîte de la variable, setField d'un champ statique ou `a = a != null ? a : b`. */
	private JExpr bytecodeCoalesceEq(MainLeekBlock mainblock, BytecodeWriter writer, Expression expr) {
		var redefined = bytecodeRedefinedBox(mainblock, writer);
		// (le Java prend rfunction_x même sur une globale du même nom : cas laissé à javac)
		if (redefined == null && isRedefinedFunction(mainblock)) throw new Unsupported("fonctions redéfinies");
		if (redefined != null || isBoxSlot()) {
			// `b` n'est évaluée que si la variable est null ; fonction redéfinie : sa boîte rfunction_x
			BytecodeWriter.Slot box = redefined != null ? redefined : type == VariableType.GLOBAL ? bytecodeGlobalField(writer) : bytecodeBox(mainblock, writer);
			if (box == null) throw new Unsupported("??= sur une boîte " + type);
			boolean lazy = !ConstantFolder.isHarmlessValue(expr, mainblock.getWordCompiler().getCurrentClass());
			JExpr needed = lazy ? new JExpr.Binary("==", new JExpr.Call(new JExpr.Read(box), "get", List.of()), JExpr.nul()) : null;
			JExpr value = writer.expr(mainblock, expr);
			if (lazy) value = new JExpr.Cond(needed, value, JExpr.nul());
			return new JExpr.Call(new JExpr.Read(box), "coalesce_eq", List.of(value));
		}
		if (type == VariableType.STATIC_FIELD) {
			if (mainblock.getWordCompiler().getCurrentClassVariable() == null) throw new Unsupported("champ statique hors classe");
			var name = JExpr.of(token.getWord());
			JExpr read = new JExpr.Call(writer.classVariable(mainblock), "getField", List.of(name));
			JExpr value = new JExpr.Cond(new JExpr.Binary("!=", read, JExpr.nul()), read, writer.expr(mainblock, expr));
			if (this.variableType == Type.BIG_INT) value = writer.bigIntegerValueOf(value);
			return writer.fieldResultConversion(this.variableType, new JExpr.Call(writer.classVariable(mainblock), "setField", List.of(name, value)));
		}
		var slot = bytecodeSlot(mainblock, writer);
		// Emplacement primitif : jamais null, `b` n'est pas évaluée (`x = x`, comme le Java)
		if (javaSlotType().isPrimitive()) return new JExpr.Assign(slot, new JExpr.Read(slot));
		var read = new JExpr.Read(slot);
		JExpr value = new JExpr.Cond(new JExpr.Binary("!=", read, JExpr.nul()), read, writer.expr(mainblock, expr));
		if (this.variableType != Type.ANY) value = writer.castTo(this.variableType, value);
		return new JExpr.Assign(slot, value);
	}

	/** Les affectations d'un champ statique `x` dans sa classe : méthodes de la ClassLeekValue (setField, field_add_eq…). */
	private JExpr bytecodeStaticFieldAssign(MainLeekBlock mainblock, BytecodeWriter writer, int operator, Expression value) {
		if (mainblock.getWordCompiler().getCurrentClassVariable() == null) throw new Unsupported("champ statique hors classe");
		var classValue = writer.classVariable(mainblock);
		var name = JExpr.of(token.getWord());
		switch (operator) {
			case Operators.ASSIGN: {
				var fieldType = getJavaDeclarationType();
				var v = fieldType == Type.BIG_INT ? writer.compileConvert(mainblock, 0, value, fieldType) : writer.expr(mainblock, value);
				return writer.fieldResultConversion(this.variableType, new JExpr.Call(classValue, "setField", List.of(name, v)));
			}
			case Operators.INCREMENT: return writer.fieldResultConversion(this.variableType, new JExpr.Call(classValue, "field_inc", List.of(name)));
			case Operators.DECREMENT: return writer.fieldResultConversion(this.variableType, new JExpr.Call(classValue, "field_dec", List.of(name)));
			case Operators.PRE_INCREMENT: return writer.fieldResultConversion(this.variableType, new JExpr.Call(classValue, "field_pre_inc", List.of(name)));
			case Operators.PRE_DECREMENT: return writer.fieldResultConversion(this.variableType, new JExpr.Call(classValue, "field_pre_dec", List.of(name)));
		}
		AI.ArithmeticOperation arithmetic = switch (operator) {
			case Operators.ADDASSIGN -> AI.ArithmeticOperation.ADD;
			case Operators.MINUSASSIGN -> AI.ArithmeticOperation.SUB;
			case Operators.MULTIPLIEASSIGN -> AI.ArithmeticOperation.MUL;
			case Operators.DIVIDEASSIGN -> AI.ArithmeticOperation.DIV;
			case Operators.MODULUSASSIGN -> AI.ArithmeticOperation.MOD;
			case Operators.POWERASSIGN -> AI.ArithmeticOperation.POW;
			default -> null;
		};
		var expr = writer.expr(mainblock, value);
		if (arithmetic != null) {
			var target = JavaWriter.staticFieldArithmeticConversion(javaSlotType(), value.getType(), arithmetic);
			if (target != null) return bytecodeContainerCall(classValue, "field_arithmetic_eq", name, expr, arithmetic, target);
			var helper = "field_" + switch (arithmetic) { case ADD -> "add"; case SUB -> "sub"; case MUL -> "mul"; case DIV -> "div"; case MOD -> "mod"; default -> "pow"; } + "_eq";
			JExpr call = new JExpr.Call(classValue, helper, List.of(name, expr));
			// `/=` et `%=` rendent le résultat tel quel, les autres le convertissent comme setField
			return arithmetic == AI.ArithmeticOperation.DIV || arithmetic == AI.ArithmeticOperation.MOD ? call : writer.fieldResultConversion(this.variableType, call);
		}
		AI.BitOperation bit = switch (operator) {
			case Operators.INTEGER_DIVISION_EQ -> AI.BitOperation.INTDIV;
			case Operators.BITOR_ASSIGN -> AI.BitOperation.BOR;
			case Operators.BITAND_ASSIGN -> AI.BitOperation.BAND;
			case Operators.BITXOR_ASSIGN -> AI.BitOperation.BXOR;
			case Operators.SHIFT_LEFT_ASSIGN -> AI.BitOperation.SHL;
			case Operators.SHIFT_RIGHT_ASSIGN -> AI.BitOperation.SHR;
			case Operators.SHIFT_UNSIGNED_RIGHT_ASSIGN -> AI.BitOperation.USHR;
			default -> throw new Unsupported("affectation de champ statique " + operator);
		};
		var target = JavaWriter.containerBitConversion(javaSlotType());
		if (target != null) return bytecodeContainerCall(classValue, "field_bit_eq", name, expr, bit, target);
		return new JExpr.Call(classValue, "field_" + bit.name().toLowerCase(Locale.ROOT) + "_eq", List.of(name, expr));
	}

	private static JExpr bytecodeContainerCall(JExpr owner, String method, JExpr name, JExpr value, Enum<?> operation, Type target) {
		String typeName = target == Type.BOOL ? "BOOL" : target == Type.INT ? "INT" : target == Type.REAL ? "REAL" : "BIG_INT";
		return new JExpr.Call(owner, method, List.of(name, value, new JExpr.GetStatic(operation.getDeclaringClass(), operation.name()), new JExpr.GetStatic(Type.class, typeName)));
	}

	/** Les affectations d'un champ d'instance `x` (branches FIELD de compileSet, compileAddEq…) : jamais d'opérateur Java natif. */
	private JExpr bytecodeFieldAssign(MainLeekBlock mainblock, BytecodeWriter writer, int operator, Expression value) {
		var slot = bytecodeSlot(mainblock, writer);
		switch (operator) {
			case Operators.ASSIGN: return new JExpr.Assign(slot, writer.compileConvertTyped(mainblock, 0, value, getJavaDeclarationType()));
			case Operators.INCREMENT: case Operators.DECREMENT: case Operators.PRE_INCREMENT: case Operators.PRE_DECREMENT: {
				boolean increment = operator == Operators.INCREMENT || operator == Operators.PRE_INCREMENT;
				boolean suffix = operator == Operators.INCREMENT || operator == Operators.DECREMENT;
				var slotType = javaSlotType();
				JExpr op = JExpr.call(increment ? "add" : "sub", new JExpr.Read(slot), JExpr.of(1l));
				if (slotType != Type.INT) op = bytecodeOperationResult(writer, slotType, Type.INT, op);
				JExpr assign = new JExpr.Assign(slot, op);
				return suffix ? JExpr.call(increment ? "sub" : "add", assign, JExpr.of(1l)) : assign;
			}
			case Operators.ADDASSIGN: return bytecodeOperationEq(mainblock, writer, value, addEqMethod(mainblock), variableType);
			case Operators.MINUSASSIGN: return bytecodeOperationEq(mainblock, writer, value, "sub", variableType);
			case Operators.MULTIPLIEASSIGN: return bytecodeOperationEq(mainblock, writer, value, "mul", variableType);
			case Operators.DIVIDEASSIGN: return bytecodeOperationEq(mainblock, writer, value, "div", divTarget(variableType));
			case Operators.MODULUSASSIGN: return bytecodeOperationEq(mainblock, writer, value, "mod", variableType);
			case Operators.POWERASSIGN: return bytecodeOperationEq(mainblock, writer, value, "pow", variableType);
		}
		AI.BitOperation operation = switch (operator) {
			case Operators.INTEGER_DIVISION_EQ -> AI.BitOperation.INTDIV;
			case Operators.BITOR_ASSIGN -> AI.BitOperation.BOR;
			case Operators.BITAND_ASSIGN -> AI.BitOperation.BAND;
			case Operators.BITXOR_ASSIGN -> AI.BitOperation.BXOR;
			case Operators.SHIFT_LEFT_ASSIGN -> AI.BitOperation.SHL;
			case Operators.SHIFT_RIGHT_ASSIGN -> AI.BitOperation.SHR;
			case Operators.SHIFT_UNSIGNED_RIGHT_ASSIGN -> AI.BitOperation.USHR;
			default -> throw new Unsupported("affectation de champ " + operator);
		};
		var converted = javaSlotType().assertNotNull() == Type.BOOL ? Type.BOOL : boxedSlotType() == Type.REAL ? Type.REAL : null;
		JExpr call = JExpr.call(bitOpMethod(operation.name().toLowerCase(Locale.ROOT)), new JExpr.Read(slot), writer.expr(mainblock, value));
		if (converted != null) call = writer.fieldResultConversion(converted, call);
		if (operation == AI.BitOperation.BOR) {
			// Cast historique du seul `|=` sur un champ
			var castType = variableType == Type.NULL ? javaSlotType() : variableType;
			if (castType != Type.ANY) call = new JExpr.Cast(writer.primitiveClass(castType), call);
		}
		return new JExpr.Assign(slot, call);
	}

	private JExpr bytecodeSet(MainLeekBlock mainblock, BytecodeWriter writer, Expression expr) {
		var slot = bytecodeSlot(mainblock, writer);
		Type assignType;
		if (isBytecodeGlobal(mainblock)) assignType = globalAssignType(mainblock, expr);
		else assignType = (this.declaration != null) ? this.declaration.getType() : this.variableType;
		return new JExpr.Assign(slot, writer.compileConvertTyped(mainblock, 0, expr, assignType));
	}

	private JExpr bytecodeIncDec(MainLeekBlock mainblock, BytecodeWriter writer, boolean increment, boolean suffix) {
		var slot = bytecodeSlot(mainblock, writer);
		if (hasPrimitiveJavaSlot(mainblock.getVersion())) return new JExpr.Inc(slot, increment, !suffix);
		// writeIncrement : `sub(x = add(x, 1l), 1l)` en suffixe, `x = add(x, 1l)` en préfixe
		var slotType = javaSlotType();
		JExpr op = JExpr.call(increment ? "add" : "sub", new JExpr.Read(slot), JExpr.of(1l));
		if (slotType != Type.INT) op = bytecodeOperationResult(writer, slotType, Type.INT, op);
		JExpr assign = new JExpr.Assign(slot, op);
		return suffix ? JExpr.call(increment ? "sub" : "add", assign, JExpr.of(1l)) : assign;
	}

	/** `+=`, `-=`, `*=` : opérateur Java natif sur un primitif, add_eq / sub / mul sinon. */
	private JExpr bytecodeArithmeticEq(MainLeekBlock mainblock, BytecodeWriter writer, Expression expr, String javaOperator, String method) {
		var slot = bytecodeSlot(mainblock, writer);
		if (this.variableType.isPrimitiveNumber() && expr.getType().isPrimitiveNumber() && !hasNarrowingMismatch(mainblock.getVersion()) && !(expr instanceof LeekVariable lve && lve.hasNarrowingMismatch(mainblock.getVersion()))) {
			return new JExpr.Compound(slot, javaOperator, writer.compileTyped(mainblock, expr));
		}
		if (!javaOperator.equals("*") && ZeroReads.accumulates(mainblock, this, expr)) {
			return new JExpr.Compound(slot, javaOperator, ZeroReads.bytecode(mainblock, writer, expr));
		}
		return bytecodeOperationEq(mainblock, writer, expr, method, bytecodeCastType(mainblock));
	}

	/** `x = method(x, e)` converti vers `castType` (`/=`, `**=`, et les formes non natives). */
	private JExpr bytecodeOperationEq(MainLeekBlock mainblock, BytecodeWriter writer, Expression expr, String method, Type castType) {
		var slot = bytecodeSlot(mainblock, writer);
		if (mainblock.getVersion() == 1) throw new Unsupported("affectation composée v1");
		var call = JExpr.call(method, new JExpr.Read(slot), writer.expr(mainblock, expr));
		return new JExpr.Assign(slot, bytecodeOperationResult(writer, castType, expr.getType(), call));
	}

	/** `%=` : `%=` Java sur un emplacement primitif, `mod` sinon. */
	private JExpr bytecodeModEq(MainLeekBlock mainblock, BytecodeWriter writer, Expression expr) {
		var slot = bytecodeSlot(mainblock, writer);
		if (hasPrimitiveJavaSlot(mainblock.getVersion()) && expr.getType().isPrimitiveNumber()) {
			return new JExpr.Compound(slot, "%", writer.compileTyped(mainblock, expr));
		}
		return bytecodeOperationEq(mainblock, writer, expr, "mod", bytecodeCastType(mainblock));
	}

	/** compileBitAssign : `|=`, `&=`, `^=`, décalages et `\\=`. */
	private JExpr bytecodeBitAssign(MainLeekBlock mainblock, BytecodeWriter writer, Expression expr, AI.BitOperation operation, String operator) {
		var slot = bytecodeSlot(mainblock, writer);
		if (operator != null && hasNativeBitSlot(mainblock.getVersion())) {
			boolean typed = isBytecodeGlobal(mainblock) && (expr.hasObjectJavaResult() || writtenType(mainblock, expr).assertNotNull() == Type.INT);
			return new JExpr.Compound(slot, operator, typed ? writer.compileTyped(mainblock, expr, Type.INT) : writer.getInt(mainblock, expr));
		}
		var converted = javaSlotType().assertNotNull() == Type.BOOL ? Type.BOOL : boxedSlotType() == Type.REAL ? Type.REAL : null;
		JExpr call = JExpr.call(bitOpMethod(operation.name().toLowerCase(Locale.ROOT)), new JExpr.Read(slot), writer.expr(mainblock, expr));
		if (converted != null) call = writer.fieldResultConversion(converted, call);
		return new JExpr.Assign(slot, call);
	}

	/** openOperationResult du backend bytecode. */
	private JExpr bytecodeOperationResult(BytecodeWriter writer, Type castType, Type operand, JExpr call) {
		if (castType.assertNotNull() == Type.BOOL) {
			var slot = javaSlotType();
			if (slot.assertNotNull() == Type.BOOL) return writer.fieldResultConversion(Type.BOOL, call);
			castType = slot;
		}
		var boxed = castType.boxedPrimitive();
		if ((boxed == Type.INT || boxed == Type.REAL) && operand.assertNotNull() != boxed) castType = boxed;
		return writer.resultConversion(castType, call);
	}

	/** Le champ (type FIELD) tel qu'écrit en Java sans receveur, cf qualifiedField. */
	private String javaField(MainLeekBlock mainblock) {
		return qualifiedField(mainblock, token.getWord());
	}

	/**
	 * Champ de l'objet courant écrit sans receveur. Il est qualifié par sa classe quand une variable Java
	 * peut le masquer : une locale `x` s'appelle `u_x`, et dans une fonction anonyme les paramètres `ai`,
	 * `thiz` et `values`. Le bytecode est le même, seul le nom est résolu autrement. En v5 seulement : jusqu'à
	 * la v4, les IA existantes gardent la valeur qu'elles lisaient.
	 */
	public static String qualifiedField(MainLeekBlock mainblock, String field) {
		if (mainblock.getVersion() < 5) return field;
		return shadowable(mainblock, field) ? mainblock.getWordCompiler().getCurrentClassVariable() + ".this." + field : field;
	}

	/** Une variable Java du code généré peut masquer ce champ écrit sans receveur (cf qualifiedField). */
	private static boolean shadowable(MainLeekBlock mainblock, String field) {
		return field.startsWith("u_")
			|| ((field.equals("ai") || field.equals("thiz") || field.equals("values"))
				&& mainblock.getWordCompiler().getCurrentFunction() instanceof AnonymousFunctionBlock);
	}

	/**
	 * Le champ de l'objet courant pour le backend bytecode. Jusqu'à la v4, le Java de qualifiedField l'écrit sans
	 * receveur : une variable Java homonyme (la locale `x` s'appelle `u_x`, `ai`, `thiz`, `values` de run) peut le
	 * masquer, javac seul tranche alors.
	 */
	public static BytecodeWriter.Slot bytecodeField(MainLeekBlock mainblock, BytecodeWriter writer, String field) {
		if (mainblock.getVersion() < 5 && shadowable(mainblock, field)) throw new Unsupported("champ " + field + " masquable par une variable Java");
		return writer.fieldNamed(field);
	}

	/**
	 * Émet la référence Java `base`, en l'adaptant au type narrowé quand la déclaration
	 * Java est plus large que ce que l'analyse a déduit (`if (x instanceof B)`, `x != null`…).
	 * Sans cela le code généré appelle une méthode du type narrowé sur une variable
	 * déclarée avec le type d'origine, et javac refuse.
	 */
	private void writeNarrowed(MainLeekBlock mainblock, JavaWriter writer, String base) {
		// Pas de garde sur `this.variable` : hasNarrowingMismatch, en tête des deux prédicats,
		// répond déjà false quand il est null.
		if (needsNarrowingCast(mainblock.getVersion())) {
			writer.addCode("((" + this.variableType.getJavaPrimitiveName(mainblock.getVersion()) + ") " + base + ")");
		} else if (needsPrimitiveNarrowingConversion(mainblock.getVersion())) {
			// Variable narrowed to a primitive type (e.g., Cell|integer → integer),
			// but declared as Object in Java. Use safe conversion helpers.
			if (this.variableType == Type.INT) {
				writer.addCode("longint(" + base + ")");
			} else if (this.variableType == Type.REAL) {
				writer.addCode("real(" + base + ")");
			} else {
				writer.addCode(base);
			}
		} else {
			writer.addCode(base);
		}
	}

	/**
	 * Returns true if this variable was narrowed during analysis and the Java
	 * declaration type differs from the narrowed type. This means the narrowed
	 * type cannot be used directly in Java code without a cast or safe helper.
	 * For example: a variable declared as Map|integer (Object in Java) narrowed
	 * to integer cannot be used in arithmetic without conversion.
	 */
	/**
	 * Comptage par groupe (cf OpsGroups) : une variable locale ou un paramètre lu directement dans son
	 * emplacement Java (ni boîte, ni affinage qui demande une conversion). v1 : toute variable est une boîte.
	 */
	public boolean isSilentLocal(int version) {
		if (version < 2 || this.variable == null) return false;
		if (type != VariableType.LOCAL && type != VariableType.ARGUMENT) return false;
		if (isBoxSlot() || declaration != null && declaration.hasBoxedSlot()) return false;
		return !hasNarrowingMismatch(version) && !readsNarrowedRaw();
	}

	@Override
	public boolean isSilent(MainLeekBlock mainblock) {
		return isSilentLocal(mainblock.getVersion());
	}

	/**
	 * Le type déclaré d'une variable qu'on peut écrire sans rien qui lève (cf isSilentLocal), null sinon :
	 * celui vers lequel bytecodeSet convertit la valeur.
	 */
	public Type silentStoreType(int version) {
		if (!isSilentLocal(version)) return null;
		return this.declaration != null ? this.declaration.getType() : this.variableType;
	}

	public boolean hasNarrowingMismatch(int version) {
		if (this.variable == null || this.variableType == null) return false;
		Type declType = this.variable.getType();
		if (declType == this.variableType) return false;
		String javaType = this.variableType.getJavaPrimitiveName(version);
		String javaDeclType = declType.getJavaPrimitiveName(version);
		return !javaType.equals(javaDeclType);
	}

	/**
	 * Check if this variable reference needs a narrowing cast in Java code.
	 * Only for non-primitive narrowed types (e.g., Map, Array) where a Java
	 * cast like ((MapLSClass) u_var) is valid. For primitive narrowed types
	 * (e.g., integer → long), the caller must use a safe helper instead.
	 *
	 * Dernière condition : le cast doit aussi être LÉGAL depuis le type déclaré. Une condition
	 * toujours fausse (`Array m; if (m instanceof Map) { ... }`) narrowe vers un type sans lien, et
	 * le cast ferait échouer javac (« incompatible types ») sur du code mort qui compilait très
	 * bien avant. Réponse « non » dans ce cas, donc émission sans cast, comme avant le narrowing.
	 */
	private boolean needsNarrowingCast(int version) {
		return hasNarrowingMismatch(version) && !this.variableType.isPrimitive()
			&& this.variable.getType().castableFrom(this.variableType);
	}

	/**
	 * Check if this variable reference needs a primitive narrowing conversion.
	 * For primitive narrowed types (e.g., Cell|integer narrowed to integer),
	 * a Java cast is not valid (can't cast Object to long), so we need
	 * safe conversion helpers like longint() or real().
	 */
	private boolean needsPrimitiveNarrowingConversion(int version) {
		return hasNarrowingMismatch(version) && this.variableType.isPrimitive();
	}

	@Override
	public void compileL(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		// Une globale constante : son littéral, en l-value aussi (la lecture de sa Box rendait la même valeur)
		if (constantValue != null) {
			constantValue.writeJavaCode(mainblock, writer, parenthesis);
			return;
		}
		if (type == VariableType.THIS) {
			writer.addCode(mainblock.getWordCompiler().getCurrentClassVariable() + ".this");
		} else if (type == VariableType.THIS_CLASS) {
			writeThisClass(mainblock, writer);
		} else if (type == VariableType.SUPER) {
			writer.addCode(writer.ref(classDeclaration.getParent().getModule()) + "u_" + classDeclaration.getParent().getInternalName());
		} else if (type == VariableType.FIELD) {
			writer.addCode("this.getFieldL(\"" + token.getWord() + "\")");
		} else if (type == VariableType.STATIC_FIELD) {
			writer.addCode(mainblock.getWordCompiler().getCurrentClassVariable() + ".getFieldL(\"" + token.getWord() + "\")");
		} else if (type == VariableType.GLOBAL) {
			writer.addCode(globalName(writer));
		} else if (mainblock.isRedefinedFunction(token.getWord())) {
			writer.addCode("rfunction_" + token.getWord());
		} else if (type == VariableType.SYSTEM_FUNCTION) {
			FunctionBlock user_function = mainblock.getUserFunction(token.getWord());
			if (user_function != null) {
				writer.generateAnonymousUserFunction(user_function);
				writer.addCode(writer.ref(user_function.getModule()) + "ufunction_" + user_function.getInternalName());
			} else {
				var system_function = LeekFunctions.getValue(token.getWord(), writer.getOptions().useExtra(), mainblock.getVersion());
				writer.generateAnonymousSystemFunction(system_function);
				// String namespace = LeekFunctions.getNamespace(token.getWord());
				writer.addCode(system_function.getStandardClass() + "_" + token.getWord());
				// writer.addCode("LeekValueManager.getFunction(" + namespace + "." + token.getWord() + ")");
			}
		} else if (type == VariableType.SYSTEM_CONSTANT) {
			var constant = LeekConstants.get(token.getWord());
			if (constant.getType() == Type.INT) writer.addCode(String.valueOf(constant.getIntValue()) + "l");
			else if (constant.getType() == Type.REAL) {
				if (constant == LeekConstants.NaN) {
					writer.addCode("Double.NaN");
				} else if (constant == LeekConstants.Infinity) {
					writer.addCode("Double.POSITIVE_INFINITY");
				} else {
					writer.addCode(String.valueOf(constant.getValue()));
				}
			}
			else writer.addCode("null");
		} else if (type == VariableType.FUNCTION) {
			FunctionBlock user_function = getResolvedFunction(mainblock);
			writer.generateAnonymousUserFunction(user_function);
			writer.addCode(writer.ref(user_function.getModule()) + "ufunction_" + user_function.getInternalName());
		} else if (type == VariableType.CLASS) {
			if (classDeclaration.internal) {
				writer.addCode(token.getWord().toLowerCase() + "Class");
			} else {
				writer.addCode(writer.ref(classDeclaration.getModule()) + "u_" + classDeclaration.getInternalName());
			}
		} else {
			if (isWrapper()) {
				writer.addCode("u_" + token.getWord() + ".getVariable()");
			} else {
				writer.addCode("u_" + token.getWord());
			}
		}
	}

	@Override
	public void compileSet(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		if (type == VariableType.FIELD) {
			if (parenthesis) writer.addCode("(");
			writer.addCode(javaField(mainblock) + " = ");
			writer.compileConvertTyped(mainblock, 0, expr, getJavaDeclarationType(), false);
			if (parenthesis) writer.addCode(")");
		} else if (type == VariableType.STATIC_FIELD) {
			var close = writer.openFieldResultConversion(this.variableType);
			writer.addCode(mainblock.getWordCompiler().getCurrentClassVariable() + ".setField(\"" + token.getWord() + "\", ");
			writeStaticFieldValue(mainblock, writer, expr);
			writer.addCode(")" + close);
		} else if (mainblock.isRedefinedFunction(token.getWord())) {
			writer.addCode("rfunction_" + token.getWord() + ".set(");
			expr.writeJavaCode(mainblock, writer, false);
			writer.addCode(")");
		} else if (type == VariableType.GLOBAL) {
			if (mainblock.getWordCompiler().getVersion() >= 2) {
				if (parenthesis) writer.addCode("(");
				writer.addCode(globalName(writer) + " = ");
				writer.compileConvertTyped(mainblock, 0, expr, globalAssignType(mainblock, expr), false);
			if (parenthesis) writer.addCode(")");
			} else {
				writer.addCode(globalName(writer) + ".set(");
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			}
		} else {
			// Use declared type for assignments (not narrowed type)
			var assignType = (this.declaration != null) ? this.declaration.getType() : this.variableType;
			if (isWrapper()) {
				if (expr.isLeftValue()) {
					if (mainblock.getWordCompiler().getVersion() <= 1) {
						writer.addCode("u_" + token.getWord() + ".setBox(");
					} else {
						writer.addCode("u_" + token.getWord() + ".set(");
					}
					expr.compileL(mainblock, writer, false);
					writer.addCode(")");
				} else {
					writer.addCode("u_" + token.getWord() + ".setBoxOrValue(");
					expr.compileL(mainblock, writer, false);
					writer.addCode(")");
				}
			} else if (isBox()) {
				writer.addCode("u_" + token.getWord() + ".set(");
				writer.compileConvert(mainblock, 0, expr, assignType, false);
				writer.addCode(")");
			} else {
				if (parenthesis) writer.addCode("(");
				writer.addCode("u_" + token.getWord() + " = ");
				writer.compileConvertTyped(mainblock, 0, expr, assignType, false);
				if (parenthesis) writer.addCode(")");
			}
		}
	}

	@Override
	public void compileSetCopy(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		if (type == VariableType.FIELD) {
			if (parenthesis) writer.addCode("(");
			writer.addCode(javaField(mainblock) + " = ");
			expr.writeJavaCode(mainblock, writer, false);
			if (parenthesis) writer.addCode(")");
		} else if (type == VariableType.STATIC_FIELD) {
			var close = writer.openFieldResultConversion(this.variableType);
			writer.addCode(mainblock.getWordCompiler().getCurrentClassVariable() + ".setField(\"" + token.getWord() + "\", ");
			writeStaticFieldValue(mainblock, writer, expr);
			writer.addCode(")" + close);
		} else if (mainblock.isRedefinedFunction(token.getWord())) {
			writer.addCode("rfunction_" + token.getWord() + ".set(");
			expr.writeJavaCode(mainblock, writer, false);
			writer.addCode(")");
		} else if (type == VariableType.GLOBAL) {
			if (mainblock.getWordCompiler().getVersion() >= 2) {
			if (parenthesis) writer.addCode("(");
				writer.addCode(globalName(writer) + " = ");
				expr.writeJavaCode(mainblock, writer, false);
			if (parenthesis) writer.addCode(")");
			} else {
				writer.addCode(globalName(writer) + ".set(");
				expr.compileL(mainblock, writer, false);
				writer.addCode(")");
			}
		} else {
			if (isWrapper() || isBox()) {
				writer.addCode("u_" + token.getWord() + ".set(");
				writer.compileConvert(mainblock, 0, expr, this.variableType, false);
				writer.addCode(")");
			} else {
			if (parenthesis) writer.addCode("(");
				writer.addCode("u_" + token.getWord() + " = ");
				expr.writeJavaCode(mainblock, writer, false);
			if (parenthesis) writer.addCode(")");
			}
		}
	}

	/**
	 * Valeur écrite dans un champ statique (`setField`, qui stocke un Object sans
	 * connaître le type déclaré du champ). Un champ `big_integer` doit recevoir un
	 * BigIntegerValue : sans conversion, `b = 5` y range un Long et la lecture
	 * suivante, castée en BigIntegerValue par le code généré, jette une
	 * ClassCastException. Limité à big_integer : les autres types ont toujours été
	 * stockés tels quels par ce chemin.
	 */
	private void writeStaticFieldValue(MainLeekBlock mainblock, JavaWriter writer, Expression expr) {
		var fieldType = getJavaDeclarationType();
		if (fieldType == Type.BIG_INT) {
			writer.compileConvert(mainblock, 0, expr, fieldType, false);
		} else {
			expr.writeJavaCode(mainblock, writer, false);
		}
	}

	/**
	 * `x++`, `x--`, `++x` et `--x` sur un emplacement que Java ne déclare pas comme un
	 * nombre primitif : la réaffectation passe par add()/sub(), qui renvoient un Object.
	 * Sans conversion vers le type déclaré, `integer | real x = 5; x++` émettait
	 * `u_x = add(u_x, 1l)` sur un `Number u_x`, rejeté par javac (« Object cannot be
	 * converted to Number ») et donc COMPILE_JAVA : l'IA ne compilait plus du tout.
	 * On applique la même conversion que `x += 1` (cf compileAddEq).
	 *
	 * La forme suffixe renvoie l'ancienne valeur en défaisant l'opération à l'extérieur
	 * de l'affectation, d'où l'opérateur inverse autour. `parenthesis` ne concerne que la
	 * forme préfixe : la forme suffixe est déjà délimitée par son sub()/add() extérieur.
	 *
	 * La cible de la conversion est le type DÉCLARÉ de l'emplacement (javaSlotType), jamais
	 * le type narrowé de cette référence : `Map | string x` narrowée vers Map reste déclarée
	 * `Object` en Java, et convertir vers MapLeekValue ferait un IMPOSSIBLE_CAST là où le
	 * code tournait.
	 */
	private void writeIncrement(MainLeekBlock mainblock, JavaWriter writer, String name, boolean increment, boolean suffix, boolean parenthesis) {
		var slotType = javaSlotType();
		if (suffix) {
			writer.addCode(increment ? "sub(" : "add(");
		} else if (parenthesis) {
			writer.addCode("(");
		}
		writer.addCode(name + " = ");
		// Sur un emplacement `integer` la conversion serait l'identité : add(long, long) et
		// sub(Long, Long) renvoient déjà un long. On l'économise, sinon chaque incrément boxe
		// le résultat pour le repasser à longint() (+12 % mesuré sur un champ `integer`).
		// `real` en a besoin, lui : il n'existe pas de surcharge add(double, ...), le résultat
		// arriverait en Object.
		var close = slotType == Type.INT ? "" : openOperationResult(mainblock, writer, slotType, Type.INT);
		writer.addCode((increment ? "add(" : "sub(") + name + ", 1l)" + close);
		if (suffix) {
			writer.addCode(", 1l)");
		} else if (parenthesis) {
			writer.addCode(")");
		}
	}

	/**
	 * Nom de la méthode runtime pour une assignation composée de bits
	 * (|=, &=, ^=, <<=, >>=, >>>=, \=). Sur une variable big_integer il faut la
	 * variante bigOr/bigAnd/bigXor/bigShl/bigShr/bigIntdiv qui renvoie un BigIntegerValue :
	 * les variantes long (bor/band/bxor/shl/shr/ushr/intdiv) renvoient un long et
	 * casseraient la réaffectation (« long cannot be converted to
	 * BigIntegerValue »).
	 *
	 * L'emplacement compte autant que la valeur : `big_integer?` est déclaré
	 * BigIntegerValue en Java (cf CompoundType.getJavaName), sans être BIG_INT.
	 */
	private String bitOpMethod(String longMethod) {
		if (this.variableType != Type.BIG_INT && javaSlotType().assertNotNull() != Type.BIG_INT) {
			// Peut-être un big_integer (any, union) : la promotion se décide au runtime,
			// sinon un big_integer rangé dans une globale ou un champ `any` est tronqué
			// à 64 bits par longint(). Pas sur un champ Java integer ou real,
			// qui ne recevrait pas l'Object rendu : en strict, la référence à une globale non
			// typée analysée avant l'inférence de son type, ou après une affectation, est any.
			var slot = type == VariableType.GLOBAL && this.variable != null ? slotType() : javaSlotType();
			return mayBeBigInt(this.variableType) && !slot.isPrimitiveNumber() ? longMethod + "Any" : longMethod;
		}
		switch (longMethod) {
			case "bor": return "bigOr";
			case "band": return "bigAnd";
			case "bxor": return "bigXor";
			case "shl": return "bigShl";
			case "shr": case "ushr": return "bigShr";
			case "intdiv": return "bigIntdiv";
			default: return longMethod;
		}
	}

	/**
	 * `x |= v` sur un any passe par la variante any dans toutes les versions ; `x | v` seulement
	 * depuis la v5 (LeekExpression.bitResultType), il reste sur 64 bits avant.
	 */
	static boolean mayBeBigInt(Type type) {
		return type == Type.ANY || type instanceof CompoundType ct && ct.getTypes().contains(Type.BIG_INT);
	}

	/**
	 * Type cible pour la conversion sur une globale. Une référence à une globale
	 * fige son `variableType` lors de son analyse, qui a lieu AVANT l'inférence du
	 * type de la globale depuis sa valeur d'initialisation (les fonctions sont
	 * analysées avant les globales). Le champ Java de la globale est pourtant
	 * déclaré avec le type inféré : on lit le type canonique (`this.variable`)
	 * pour rester cohérent et éviter un COMPILE_JAVA "Object cannot be converted
	 * to long".
	 */
	private Type globalCastType() {
		return this.variable != null ? this.variable.getType() : this.variableType;
	}

	/** Types Java d'une valeur que reçoit un champ `Number` (cf globalAssignType). */
	private static final Set<String> NUMBER_JAVA_TYPES = Set.of("long", "Long", "double", "Double", "Number");
	/** Types Java qu'un champ d'un autre type référence ne reçoit pas : un Object, un nombre ou un booléen. */
	private static final Set<String> NON_REFERENCE_JAVA_TYPES = Set.of("Object", "Number", "long", "Long", "double", "Double", "boolean", "Boolean");

	/**
	 * Cible de la conversion de `g = v` (v2+) : le type de la variable de la globale. En strict,
	 * une globale non typée prend le type de sa valeur, avec lequel son champ Java est déclaré
	 * (cf slotType), mais une affectation remet sa variable à any (LeekExpression, ASSIGN) : `v`
	 * s'écrivait alors tel quel, et `g = f()` rangeait un Object dans un `long`. Le type
	 * du champ devient la cible quand javac n'y accepterait pas `v` : un Object, un autre
	 * primitif. Une valeur que le champ reçoit déjà s'écrit comme avant. C'est la règle de javac
	 * et non celle de JavaWriter (types égaux) : un `long` entre tel quel dans un champ `double`.
	 */
	private Type globalAssignType(MainLeekBlock mainblock, Expression expr) {
		var type = this.variable.getType();
		if (type != Type.ANY) return type;
		var slot = slotType();
		var slotJava = slot.getJavaPrimitiveName(mainblock.getVersion());
		if (slotJava.equals("Object")) return type;
		var value = writtenType(mainblock, expr);
		if (value == Type.NULL) return slot.isPrimitive() ? slot : type;
		var valueJava = expr.hasObjectJavaResult() || LeekFunctionCall.callsArrayElement(expr) ? "Object" : value.getJavaPrimitiveName(mainblock.getVersion());
		var fits = switch (slotJava) {
			case "long", "Long" -> valueJava.equals("long") || valueJava.equals("Long");
			case "double" -> valueJava.equals("double") || valueJava.equals("Double") || valueJava.equals("long") || valueJava.equals("Long");
			case "Double" -> valueJava.equals("double") || valueJava.equals("Double");
			case "boolean", "Boolean" -> valueJava.equals("boolean") || valueJava.equals("Boolean");
			case "Number" -> NUMBER_JAVA_TYPES.contains(valueJava);
			// Autre type référence
			default -> valueJava.equals(slotJava) || !NON_REFERENCE_JAVA_TYPES.contains(valueJava);
		};
		return fits ? type : slot;
	}

	/**
	 * Type du Java que `expr` émet (v2+) : le sien, sauf un appel remplacé par le littéral rendu
	 * par la fonction (cf LeekFunctionCall.getWrittenType) et une globale, lue dans son champ.
	 */
	private static Type writtenType(MainLeekBlock mainblock, Expression expr) {
		var trimmed = expr.trim();
		if (trimmed instanceof LeekFunctionCall call) return call.getWrittenType(mainblock);
		if (trimmed instanceof LeekVariable v && v.type == VariableType.GLOBAL && v.variable != null && v.variable.globalDeclaration != null) return v.variable.globalDeclaration.getType();
		return expr.getType();
	}

	/**
	 * Type avec lequel l'emplacement Java de cette variable est DÉCLARÉ — jamais le type
	 * narrowé de cette référence. Une globale lit son type canonique (cf globalCastType),
	 * un champ et une locale leur type de déclaration (même règle que compileSet).
	 */
	private Type javaSlotType() {
		return type == VariableType.GLOBAL ? globalCastType() : getJavaDeclarationType();
	}

	/**
	 * L'emplacement Java accepte-t-il l'opérateur natif `++` / `--` ? Il y faut un nombre
	 * primitif déclaré avec ce type, ou avec son type boîte (`Long`/`Double`), que javac
	 * incrémente aussi. Une variable narrowée vers integer mais déclarée `Object`
	 * (`Array | integer`) ne l'accepte pas : `ops(u_x++, 1)` donne « bad operand type
	 * Object for unary operator '++' », le même COMPILE_JAVA que pour `+=`.
	 */
	private boolean hasPrimitiveJavaSlot(int version) {
		if (!this.variableType.isPrimitiveNumber()) return false;
		if (!hasNarrowingMismatch(version)) return true;
		return javaSlotType().getJavaPrimitiveName(version).equals(this.variableType.getJavaName(version));
	}

	@Override
	public void compileIncrement(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		compileIncDec(mainblock, writer, true, true, parenthesis, "increment", "field_inc");
	}

	@Override
	public void compileDecrement(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		compileIncDec(mainblock, writer, false, true, parenthesis, "decrement", "field_dec");
	}

	@Override
	public void compilePreIncrement(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		compileIncDec(mainblock, writer, true, false, parenthesis, "pre_increment", "field_pre_inc");
	}

	@Override
	public void compilePreDecrement(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		compileIncDec(mainblock, writer, false, false, parenthesis, "pre_decrement", "field_pre_dec");
	}

	/**
	 * Les quatre incréments ne diffèrent que par deux booléens et le nom du helper runtime
	 * appelé sur un Box (`increment`, `pre_decrement`, ...) ou sur un champ statique
	 * (`field_inc`, `field_pre_dec`, ...) : ces noms restent passés en littéral, pour qu'un
	 * grep les retrouve depuis ClassLeekValue.
	 */
	private void compileIncDec(MainLeekBlock mainblock, JavaWriter writer, boolean increment, boolean suffix, boolean parenthesis, String boxMethod, String fieldHelper) {
		var javaOperator = increment ? "++" : "--";
		if (type == VariableType.FIELD) {
			writeIncrement(mainblock, writer, javaField(mainblock), increment, suffix, parenthesis);
		} else if (type == VariableType.STATIC_FIELD) {
			var close = writer.openFieldResultConversion(this.variableType);
			writer.addCode(mainblock.getWordCompiler().getCurrentClassVariable() + "." + fieldHelper + "(\"" + token.getWord() + "\")" + close);
		} else if (type == VariableType.GLOBAL) {
			var name = globalName(writer);
			if (isBox()) {
				writer.addCode(name + "." + boxMethod + "()");
			} else if (hasPrimitiveJavaSlot(mainblock.getVersion())) {
				writer.addCode(suffix ? name + javaOperator : javaOperator + name);
			} else {
				writeIncrement(mainblock, writer, name, increment, suffix, parenthesis);
			}
		} else {
			var name = "u_" + token.getWord();
			if (isBoxLike(mainblock)) {
				writer.addCode(localName(mainblock) + "." + boxMethod + "()");
			} else if (hasPrimitiveJavaSlot(mainblock.getVersion())) {
				writer.addCode(suffix ? name + javaOperator : javaOperator + name);
			} else {
				writeIncrement(mainblock, writer, name, increment, suffix, parenthesis);
			}
		}
	}

	/**
	 * `x += y` sur un champ ou une globale non boxée : `add` (copie) jusqu'à la v4, `add_eq` (un
	 * conteneur étendu en place, comme une locale) en v5 quand l'emplacement peut tenir un conteneur.
	 */
	private String addEqMethod(MainLeekBlock mainblock) {
		// Un emplacement qui ne peut pas tenir de conteneur garde `add` et ses surcharges typées
		if (!LanguageFeature.IN_PLACE_ADD_EQ.enabledIn(mainblock.getVersion()) || !variableType.canBeIterable()) return "add";
		// Le type de l'emplacement Java, pas celui de cette lecture : une globale `integer` reste un long
		var slot = type == VariableType.GLOBAL && this.variable != null ? slotType() : getJavaDeclarationType();
		return slot.canBeIterable() ? "add_eq" : "add";
	}

	@Override
	public void compileAddEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, Type t, boolean parenthesis) {
		if (compileConvertedArithmetic(mainblock, writer, expr, AI.ArithmeticOperation.ADD)) return;
		if (type == VariableType.FIELD) {
			if (parenthesis) writer.addCode("(");
			writer.addCode(javaField(mainblock) + " = ");
			var close = openOperationResult(mainblock, writer, variableType, expr.getType());
			writer.addCode(addEqMethod(mainblock) + "(" + javaField(mainblock) + ", ");
			expr.writeJavaCode(mainblock, writer, false);
			writer.addCode(")" + close);
			if (parenthesis) writer.addCode(")");
		} else if (type == VariableType.STATIC_FIELD) {
			var close = writer.openFieldResultConversion(this.variableType);
			writer.addCode(mainblock.getWordCompiler().getCurrentClassVariable() + ".field_add_eq(\"" + token.getWord() + "\", ");
			expr.writeJavaCode(mainblock, writer, false);
			writer.addCode(")" + close);
		} else if (type == VariableType.GLOBAL) {
			if (isBox()) {
				writer.addCode(globalName(writer) + ".add_eq(");
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			} else if (this.variableType.isPrimitiveNumber() && expr.getType().isPrimitiveNumber() && !hasNarrowingMismatch(mainblock.getVersion()) && !(expr instanceof LeekVariable lve && lve.hasNarrowingMismatch(mainblock.getVersion()))) {
				if (parenthesis) writer.addCode("(");
				writer.addCode(globalName(writer) + " += ");
				writer.compileTyped(mainblock, expr, false);
				if (parenthesis) writer.addCode(")");
			} else {
				if (parenthesis) writer.addCode("(");
				writer.addCode(globalName(writer) + " = ");
				var close = openOperationResult(mainblock, writer, globalCastType(), expr.getType());
				writer.addCode(addEqMethod(mainblock) + "(" + globalName(writer) + ", ");
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")" + close);
				if (parenthesis) writer.addCode(")");
			}
		} else {
			if (isBoxLike(mainblock)) {
				writer.addCode(localName(mainblock) + ".add_eq(");
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			} else if (this.variableType.isPrimitiveNumber() && expr.getType().isPrimitiveNumber() && !hasNarrowingMismatch(mainblock.getVersion()) && !(expr instanceof LeekVariable lve && lve.hasNarrowingMismatch(mainblock.getVersion()))) {
				if (parenthesis) writer.addCode("(");
				writer.addCode("u_" + token.getWord() + " += ");
				writer.compileTyped(mainblock, expr, false);
				if (parenthesis) writer.addCode(")");
			} else if (ZeroReads.accumulates(mainblock, this, expr)) {
				if (parenthesis) writer.addCode("(");
				writer.addCode("u_" + token.getWord() + " += ");
				ZeroReads.write(mainblock, writer, expr);
				if (parenthesis) writer.addCode(")");
			} else {
				if (parenthesis) writer.addCode("(");
				writer.addCode("u_" + token.getWord() + " = ");
				var close = openOperationResult(mainblock, writer, this.variableType, expr.getType());
				writer.addCode("add_eq(u_" + token.getWord() + ", ");
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")" + close);
				if (parenthesis) writer.addCode(")");
			}
		}
	}

	/**
	 * Variable locale au Java primitif (integer ou real), où `x += v` s'écrit `u_x += v` quand v est un
	 * nombre primitif (cf compileAddEq) : ZeroReads y accumule aussi un calcul sur des cases lues.
	 */
	boolean takesNativeArithmetic(MainLeekBlock mainblock) {
		return type != VariableType.FIELD && type != VariableType.STATIC_FIELD && type != VariableType.GLOBAL
			&& !isBoxLike(mainblock) && variableType.isPrimitiveNumber() && !hasNarrowingMismatch(mainblock.getVersion());
	}

	@Override
	public void compileSubEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		if (compileConvertedArithmetic(mainblock, writer, expr, AI.ArithmeticOperation.SUB)) return;
		if (type == VariableType.FIELD) {
			if (parenthesis) writer.addCode("(");
			writer.addCode(javaField(mainblock) + " = ");
			var close = openOperationResult(mainblock, writer, variableType, expr.getType());
			writer.addCode("sub(" + javaField(mainblock) + ", ");
			expr.writeJavaCode(mainblock, writer, false);
			writer.addCode(")" + close);
			if (parenthesis) writer.addCode(")");
		} else if (type == VariableType.STATIC_FIELD) {
			var close = writer.openFieldResultConversion(this.variableType);
			writer.addCode(mainblock.getWordCompiler().getCurrentClassVariable() + ".field_sub_eq(\"" + token.getWord() + "\", ");
			expr.writeJavaCode(mainblock, writer, false);
			writer.addCode(")" + close);
		} else if (type == VariableType.GLOBAL) {
			if (isBox()) {
				writer.addCode(globalName(writer) + ".sub_eq(");
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			} else if (this.variableType.isPrimitiveNumber() && expr.getType().isPrimitiveNumber() && !hasNarrowingMismatch(mainblock.getVersion()) && !(expr instanceof LeekVariable lve && lve.hasNarrowingMismatch(mainblock.getVersion()))) {
				if (parenthesis) writer.addCode("(");
				writer.addCode(globalName(writer) + " -= ");
				writer.compileTyped(mainblock, expr, false);
				if (parenthesis) writer.addCode(")");
			} else {
				if (parenthesis) writer.addCode("(");
				writer.addCode(globalName(writer) + " = ");
				var close = openOperationResult(mainblock, writer, globalCastType(), expr.getType());
				writer.addCode("sub(" + globalName(writer) + ", ");
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")" + close);
				if (parenthesis) writer.addCode(")");
			}
		} else {
			if (isBoxLike(mainblock)) {
				writer.addCode(localName(mainblock) + ".sub_eq(");
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			} else if (this.variableType.isPrimitiveNumber() && expr.getType().isPrimitiveNumber() && !hasNarrowingMismatch(mainblock.getVersion()) && !(expr instanceof LeekVariable lve && lve.hasNarrowingMismatch(mainblock.getVersion()))) {
				if (parenthesis) writer.addCode("(");
				writer.addCode("u_" + token.getWord() + " -= ");
				writer.compileTyped(mainblock, expr, false);
				if (parenthesis) writer.addCode(")");
			} else if (ZeroReads.accumulates(mainblock, this, expr)) {
				if (parenthesis) writer.addCode("(");
				writer.addCode("u_" + token.getWord() + " -= ");
				ZeroReads.write(mainblock, writer, expr);
				if (parenthesis) writer.addCode(")");
			} else {
				if (parenthesis) writer.addCode("(");
				writer.addCode("u_" + token.getWord() + " = ");
				var close = openOperationResult(mainblock, writer, this.variableType, expr.getType());
				writer.addCode("sub(u_" + token.getWord() + ", ");
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")" + close);
				if (parenthesis) writer.addCode(")");
			}
		}
	}

	@Override
	public void compileMulEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, Type resultType, boolean parenthesis) {
		if (compileConvertedArithmetic(mainblock, writer, expr, AI.ArithmeticOperation.MUL)) return;
		if (type == VariableType.FIELD) {
			if (parenthesis) writer.addCode("(");
			writer.addCode(javaField(mainblock) + " = ");
			var close = openOperationResult(mainblock, writer, variableType, expr.getType());
			writer.addCode("mul(" + javaField(mainblock) + ", ");
			expr.writeJavaCode(mainblock, writer, false);
			writer.addCode(")" + close);
			if (parenthesis) writer.addCode(")");
		} else if (type == VariableType.STATIC_FIELD) {
			var close = writer.openFieldResultConversion(this.variableType);
			writer.addCode(mainblock.getWordCompiler().getCurrentClassVariable() + ".field_mul_eq(\"" + token.getWord() + "\", ");
			expr.writeJavaCode(mainblock, writer, false);
			writer.addCode(")" + close);
		} else if (type == VariableType.GLOBAL) {
			if (isBox()) {
				writer.addCode(globalName(writer) + ".mul_eq(");
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			} else if (this.variableType.isPrimitiveNumber() && expr.getType().isPrimitiveNumber() && !hasNarrowingMismatch(mainblock.getVersion()) && !(expr instanceof LeekVariable lve && lve.hasNarrowingMismatch(mainblock.getVersion()))) {
				if (parenthesis) writer.addCode("(");
				writer.addCode(globalName(writer) + " *= ");
				writer.compileTyped(mainblock, expr, false);
				if (parenthesis) writer.addCode(")");
			} else {
				if (parenthesis) writer.addCode("(");
				writer.addCode(globalName(writer) + " = ");
				var close = openOperationResult(mainblock, writer, globalCastType(), expr.getType());
				writer.addCode("mul(" + globalName(writer) + ", ");
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")" + close);
				if (parenthesis) writer.addCode(")");
			}
		} else {
			if (isBoxLike(mainblock)) {
				writer.addCode(localName(mainblock) + ".mul_eq(");
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			} else if (this.variableType.isPrimitiveNumber() && expr.getType().isPrimitiveNumber() && !hasNarrowingMismatch(mainblock.getVersion()) && !(expr instanceof LeekVariable lve && lve.hasNarrowingMismatch(mainblock.getVersion()))) {
			if (parenthesis) writer.addCode("(");
				writer.addCode("u_" + token.getWord() + " *= ");
				writer.compileTyped(mainblock, expr, false);
			if (parenthesis) writer.addCode(")");
			} else {
				if (parenthesis) writer.addCode("(");
				writer.addCode("u_" + token.getWord() + " = ");
				var close = openOperationResult(mainblock, writer, this.variableType, expr.getType());
				writer.addCode("mul(u_" + token.getWord() + ", ");
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")" + close);
				if (parenthesis) writer.addCode(")");
			}
		}
	}


	@Override
	public void compilePowEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, Type resultType, boolean parenthesis) {
		if (compileConvertedArithmetic(mainblock, writer, expr, AI.ArithmeticOperation.POW)) return;
		if (type == VariableType.FIELD) {
			if (parenthesis) writer.addCode("(");
			writer.addCode(javaField(mainblock) + " = ");
			var close = openOperationResult(mainblock, writer, variableType, expr.getType());
			writer.addCode("pow(" + javaField(mainblock) + ", ");
			expr.writeJavaCode(mainblock, writer, false);
			writer.addCode(")" + close);
			if (parenthesis) writer.addCode(")");
		} else if (type == VariableType.STATIC_FIELD) {
			var close = writer.openFieldResultConversion(this.variableType);
			writer.addCode(mainblock.getWordCompiler().getCurrentClassVariable() + ".field_pow_eq(\"" + token.getWord() + "\", ");
			expr.writeJavaCode(mainblock, writer, false);
			writer.addCode(")" + close);
		} else if (type == VariableType.GLOBAL) {
			if (isBox()) {
				writer.addCode(globalName(writer) + ".pow_eq(");
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			} else {
				if (parenthesis) writer.addCode("(");
				writer.addCode(globalName(writer) + " = ");
				var close = openOperationResult(mainblock, writer, globalCastType(), expr.getType());
				writer.addCode("pow(" + globalName(writer) + ", ");
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")" + close);
				if (parenthesis) writer.addCode(")");
			}
		} else {
			if (isBoxLike(mainblock)) {
				writer.addCode(localName(mainblock) + ".pow_eq(");
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			} else {
				if (parenthesis) writer.addCode("(");
				writer.addCode("u_" + token.getWord() + " = ");
				var close = openOperationResult(mainblock, writer, this.variableType, expr.getType());
				writer.addCode("pow(u_" + token.getWord() + ", ");
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")" + close);
				if (parenthesis) writer.addCode(")");
			}
		}
	}

	/**
	 * Cible de la conversion du résultat de `/=`, toujours un réel : sur un `integer?`, le cast
	 * `(Long)` ne compile pas, et le résultat n'étant jamais null, il se convertit en integer.
	 */
	private static Type divTarget(Type slot) {
		return slot.boxedPrimitive() == Type.INT ? Type.INT : slot;
	}

	/**
	 * Ouvre la conversion du résultat d'une opération composée (add, sub, mul, pow, div, mod)
	 * vers l'emplacement, `castType` étant le type visé, `operand` celui de l'opérande :
	 * - un emplacement booléen (non strict : refusé à l'analyse en strict) reçoit la vérité du
	 *   nombre, comme `b = 1` ; narrowé vers boolean sur un autre emplacement, le nombre y est
	 *   rangé tel quel ;
	 * - sur un `integer?` / `real?`, le cast vers la boîte ne tient que si l'opération rend ce
	 *   type, ce que garantit un opérande du même type. Sinon on convertit : `real? r = null;
	 *   r += 5` rend un Long, `integer? h; h += 1.5` un Double.
	 */
	private String openOperationResult(MainLeekBlock mainblock, JavaWriter writer, Type castType, Type operand) {
		if (castType.assertNotNull() == Type.BOOL) {
			var slot = javaSlotType();
			if (slot.assertNotNull() == Type.BOOL) return writer.openFieldResultConversion(Type.BOOL);
			castType = slot;
		}
		var boxed = castType.boxedPrimitive();
		if ((boxed == Type.INT || boxed == Type.REAL) && operand.assertNotNull() != boxed) castType = boxed;
		return writer.openResultConversion(mainblock.getVersion(), castType);
	}

	@Override
	public void compileDivEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		if (compileConvertedArithmetic(mainblock, writer, expr, AI.ArithmeticOperation.DIV)) return;
		if (type == VariableType.FIELD) {
			if (parenthesis) writer.addCode("(");
			writer.addCode(javaField(mainblock) + " = ");
			var close = openOperationResult(mainblock, writer, divTarget(variableType), expr.getType());
			writer.addCode("div(" + javaField(mainblock) + ", ");
			expr.writeJavaCode(mainblock, writer, false);
			writer.addCode(")" + close);
			if (parenthesis) writer.addCode(")");
		} else if (type == VariableType.STATIC_FIELD) {
			writer.addCode(mainblock.getWordCompiler().getCurrentClassVariable() + ".field_div_eq(\"" + token.getWord() + "\", ");
			expr.writeJavaCode(mainblock, writer, false);
			writer.addCode(")");
		} else if (type == VariableType.GLOBAL) {
			if (isBox()) {
				if (mainblock.getVersion() == 1) {
					writer.addCode(globalName(writer) + ".div_eq_v1(");
				} else {
					writer.addCode(globalName(writer) + ".div_eq(");
				}
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			} else {
				if (parenthesis) writer.addCode("(");
				writer.addCode(globalName(writer) + " = ");
				var close = openOperationResult(mainblock, writer, divTarget(globalCastType()), expr.getType());
				if (mainblock.getVersion() == 1) {
					writer.addCode("div_v1(" + globalName(writer) + ", ");
				} else {
					writer.addCode("div(" + globalName(writer) + ", ");
				}
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")" + close);
				if (parenthesis) writer.addCode(")");
			}
		} else {
			if (isBoxLike(mainblock)) {
				if (mainblock.getVersion() == 1) {
					writer.addCode(localName(mainblock) + ".div_eq_v1(");
				} else {
					writer.addCode(localName(mainblock) + ".div_eq(");
				}
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			} else {
				if (parenthesis) writer.addCode("(");
				if (mainblock.getVersion() == 1) {
					writer.addCode("u_" + token.getWord() + " = div_v1(u_" + token.getWord() + ", ");
					expr.writeJavaCode(mainblock, writer, false);
					writer.addCode(")");
				} else {
					writer.addCode("u_" + token.getWord() + " = ");
					var close = openOperationResult(mainblock, writer, divTarget(this.variableType), expr.getType());
					writer.addCode("div(u_" + token.getWord() + ", ");
					expr.writeJavaCode(mainblock, writer, false);
					writer.addCode(")" + close);
				}
				if (parenthesis) writer.addCode(")");
			}
		}
	}

	@Override
	public void compileIntDivEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compileBitAssign(mainblock, writer, expr, parenthesis, AI.BitOperation.INTDIV, "field_intdiv_eq", "intdiv_eq", null);
	}

	@Override
	public void compileModEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		if (compileConvertedArithmetic(mainblock, writer, expr, AI.ArithmeticOperation.MOD)) return;
		if (type == VariableType.FIELD) {
			if (parenthesis) writer.addCode("(");
			writer.addCode(javaField(mainblock) + " = ");
			var close = openOperationResult(mainblock, writer, variableType, expr.getType());
			writer.addCode("mod(" + javaField(mainblock) + ", ");
			expr.writeJavaCode(mainblock, writer, false);
			writer.addCode(")" + close);
			if (parenthesis) writer.addCode(")");
		} else if (type == VariableType.STATIC_FIELD) {
			writer.addCode(mainblock.getWordCompiler().getCurrentClassVariable() + ".field_mod_eq(\"" + token.getWord() + "\", ");
			expr.writeJavaCode(mainblock, writer, false);
			writer.addCode(")");
		} else if (type == VariableType.GLOBAL) {
			if (isBox()) {
				writer.addCode(globalName(writer) + ".mod_eq(");
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			} else if (hasPrimitiveJavaSlot(mainblock.getVersion()) && expr.getType().isPrimitiveNumber()) {
				if (parenthesis) writer.addCode("(");
				writer.addCode(globalName(writer) + " %= ");
				writer.compileTyped(mainblock, expr, false);
				if (parenthesis) writer.addCode(")");
			} else {
				if (parenthesis) writer.addCode("(");
				writer.addCode(globalName(writer) + " = ");
				var close = openOperationResult(mainblock, writer, globalCastType(), expr.getType());
				writer.addCode("mod(" + globalName(writer) + ", ");
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")" + close);
				if (parenthesis) writer.addCode(")");
			}
		} else {
			if (isBoxLike(mainblock)) {
				writer.addCode(localName(mainblock) + ".mod_eq(");
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			} else if (hasPrimitiveJavaSlot(mainblock.getVersion()) && expr.getType().isPrimitiveNumber()) {
				if (parenthesis) writer.addCode("(");
				writer.addCode("u_" + token.getWord() + " %= ");
				writer.compileTyped(mainblock, expr, false);
				if (parenthesis) writer.addCode(")");
			} else {
				if (parenthesis) writer.addCode("(");
				writer.addCode("u_" + token.getWord() + " = ");
				var close = openOperationResult(mainblock, writer, this.variableType, expr.getType());
				writer.addCode("mod(u_" + token.getWord() + ", ");
				expr.writeJavaCode(mainblock, writer, false);
				writer.addCode(")" + close);
				if (parenthesis) writer.addCode(")");
			}
		}
	}

	@Override
	public void compileBitOrEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compileBitAssign(mainblock, writer, expr, parenthesis, AI.BitOperation.BOR, "field_bor_eq", "bor_eq", "|");
	}

	@Override
	public void compileBitAndEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compileBitAssign(mainblock, writer, expr, parenthesis, AI.BitOperation.BAND, "field_band_eq", "band_eq", "&");
	}

	@Override
	public void compileBitXorEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compileBitAssign(mainblock, writer, expr, parenthesis, AI.BitOperation.BXOR, "field_bxor_eq", "bxor_eq", "^");
	}

	@Override
	public void compileShiftLeftEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compileBitAssign(mainblock, writer, expr, parenthesis, AI.BitOperation.SHL, "field_shl_eq", "shl_eq", "<<");
	}

	@Override
	public void compileShiftRightEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compileBitAssign(mainblock, writer, expr, parenthesis, AI.BitOperation.SHR, "field_shr_eq", "shr_eq", ">>");
	}

	@Override
	public void compileShiftUnsignedRightEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compileBitAssign(mainblock, writer, expr, parenthesis, AI.BitOperation.USHR, "field_ushr_eq", "ushr_eq", ">>>");
	}

	/**
	 * `x <op>= v` pour les six opérateurs de bits et `\=` : `fieldHelper` et `boxMethod` sont
	 * les méthodes runtime d'un champ statique et d'un Box, `operator` l'opérateur Java natif,
	 * null s'il n'y en a pas. Un champ statique ou un Box booléen, réel ou `big_integer?` passe
	 * par field_bit_eq / bit_eq, qui convertissent le résultat (cf JavaWriter.containerBitConversion).
	 */
	private void compileBitAssign(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis, AI.BitOperation operation, String fieldHelper, String boxMethod, String operator) {
		String name = token.getWord();
		String box = boxName(mainblock);
		if (type == VariableType.STATIC_FIELD || box != null) {
			var target = JavaWriter.containerBitConversion(javaSlotType());
			writeContainerOperation(mainblock, writer, expr, box, target != null ? "field_bit_eq" : fieldHelper, target != null ? "bit_eq" : boxMethod, operation, target);
			return;
		}
		String slot = type == VariableType.FIELD ? javaField(mainblock) : type == VariableType.GLOBAL ? globalName(writer) : "u_" + name;
		if (parenthesis) writer.addCode("(");
		if (operator != null && type != VariableType.FIELD && hasNativeBitSlot(mainblock.getVersion())) {
			writer.addCode(slot + " " + operator + "= ");
			// Opérande entier (Long compris, que javac déboxe) ou Object converti : Java inchangé.
			// Un any, un real… passent par longint() comme sur une locale.
			if (type == VariableType.GLOBAL && (expr.hasObjectJavaResult() || writtenType(mainblock, expr).assertNotNull() == Type.INT)) {
				writer.compileTyped(mainblock, expr, Type.INT, false);
			} else {
				writer.getInt(mainblock, expr, false);
			}
		} else {
			writer.addCode(slot + " = ");
			if (type == VariableType.FIELD && operation == AI.BitOperation.BOR) {
				// Cast historique du seul `|=` sur un champ. Narrowé vers null, variableType
				// donnerait `(Object)`, qui ne rentre pas dans un `T?`.
				var castType = variableType == Type.NULL ? javaSlotType() : variableType;
				if (castType != Type.ANY) {
					writer.addCode("(" + castType.getJavaPrimitiveName(mainblock.getVersion()) + ") ");
				}
			}
			// Le résultat est un long, un BigIntegerValue ou un Object : un booléen ou une boîte
			// Double ne le reçoit pas tel quel. Un booléen garde la vérité du résultat, comme
			// `this.f |= v` (setField).
			var converted = javaSlotType().assertNotNull() == Type.BOOL ? Type.BOOL : boxedSlotType() == Type.REAL ? Type.REAL : null;
			var close = converted != null ? writer.openFieldResultConversion(converted) : "";
			writer.addCode(bitOpMethod(operation.name().toLowerCase(Locale.ROOT)) + "(" + slot + ", ");
			expr.writeJavaCode(mainblock, writer, false);
			writer.addCode(")" + close);
		}
		if (parenthesis) writer.addCode(")");
	}

	/**
	 * L'emplacement accepte-t-il l'opérateur de bits natif (`u_x |= v`) ? Il y faut un integer
	 * déclaré `long` ou `Long` : sur un `double`, un `Number` ou un `Object`, javac refuse.
	 */
	private boolean hasNativeBitSlot(int version) {
		return this.variableType == Type.INT && hasPrimitiveJavaSlot(version);
	}

	/** Nom Java du Box de la variable (globale en Box, variable capturée, fonction redéfinie), null sans Box. */
	private String boxName(MainLeekBlock mainblock) {
		// Globale en Box : v1 seulement, donc jamais dans un module
		if (type == VariableType.GLOBAL) return isBox() ? globalName() : null;
		return type != VariableType.FIELD && type != VariableType.STATIC_FIELD && isBoxLike(mainblock) ? localName(mainblock) : null;
	}

	/**
	 * `x <op>= v` (+=…) sur un champ statique ou un Box dont add() & co rangeraient un autre type
	 * que celui déclaré (cf JavaWriter.staticFieldArithmeticConversion / arithmeticConversion) :
	 * par field_arithmetic_eq / arithmetic_eq, qui rangent le résultat converti. Rend false, sans
	 * rien écrire, sinon.
	 */
	private boolean compileConvertedArithmetic(MainLeekBlock mainblock, JavaWriter writer, Expression expr, AI.ArithmeticOperation operation) {
		String box = boxName(mainblock);
		if (type != VariableType.STATIC_FIELD && box == null) return false;
		var target = type == VariableType.STATIC_FIELD
			? JavaWriter.staticFieldArithmeticConversion(javaSlotType(), expr.getType(), operation)
			: JavaWriter.arithmeticConversion(javaSlotType(), expr.getType(), operation);
		if (target == null) return false;
		writeContainerOperation(mainblock, writer, expr, box, "field_arithmetic_eq", "arithmetic_eq", operation, target);
		return true;
	}

	/**
	 * `Classe.fieldMethod("x", v[, opération, cible])` sur un champ statique, `box.boxMethod(v[,
	 * opération, cible])` sinon ; sans cible, les helpers du runtime qui rangent le résultat brut.
	 */
	private void writeContainerOperation(MainLeekBlock mainblock, JavaWriter writer, Expression expr, String box, String fieldMethod, String boxMethod, Enum<?> operation, Type target) {
		if (type == VariableType.STATIC_FIELD) {
			writer.addCode(mainblock.getWordCompiler().getCurrentClassVariable() + "." + fieldMethod + "(\"" + token.getWord() + "\", ");
		} else {
			writer.addCode(box + "." + boxMethod + "(");
		}
		expr.writeJavaCode(mainblock, writer, false);
		writer.addCode((target != null ? JavaWriter.operationArguments(operation, target) : "") + ")");
	}

	@Override
	public void compileCoalesceEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		// a ??= b  =>  a = (a != null) ? a : b
		// Variable dans un Box (Wrapper si une closure la capture), argument compris comme pour
		// `+=` : Box.coalesce_eq. Fonction système redéfinie : Box `rfunction_<nom>`,
		// quel que soit le VariableType (cf. isRedefinedFunction).
		var box = isRedefinedFunction(mainblock) ? localName(mainblock)
			: isBoxSlot() ? (type == VariableType.GLOBAL ? globalName(writer) : "u_" + token.getWord())
			: null;
		if (box != null) {
			// `b` n'est évaluée que si la variable est null
			boolean lazy = !ConstantFolder.isHarmlessValue(expr, mainblock.getWordCompiler().getCurrentClass());
			writer.addCode(box + ".coalesce_eq(" + (lazy ? box + ".get() == null ? " : ""));
			expr.writeJavaCode(mainblock, writer, false);
			writer.addCode((lazy ? " : null" : "") + ")");
			return;
		}

		// Un champ statique n'est pas un champ Java de la ClassLeekValue : il faut
		// passer par getField/setField. Sans ça le Java généré ne compile pas
		// (« cannot find symbol: variable b »), pour tous les types.
		if (type == VariableType.STATIC_FIELD) {
			var clazz = mainblock.getWordCompiler().getCurrentClassVariable();
			var read = clazz + ".getField(\"" + token.getWord() + "\")";
			var close = writer.openFieldResultConversion(this.variableType);
			writer.addCode(clazz + ".setField(\"" + token.getWord() + "\", ");
			if (this.variableType == Type.BIG_INT) {
				writer.addCode("BigIntegerValue.valueOf(" + writer.getAIThis() + ", ");
			}
			writer.addCode("(" + read + " != null ? " + read + " : ");
			expr.writeJavaCode(mainblock, writer, false);
			writer.addCode(")");
			if (this.variableType == Type.BIG_INT) {
				writer.addCode(")");
			}
			writer.addCode(")" + close);
			return;
		}

		// Fallback: explicit ternary assignment on the underlying storage
		String varName;
		if (type == VariableType.FIELD) {
			varName = javaField(mainblock);
		} else if (type == VariableType.GLOBAL) {
			varName = globalName(writer);
		} else {
			// LOCAL or others
			varName = "u_" + token.getWord();
		}

		if (parenthesis) writer.addCode("(");
		if (javaSlotType().isPrimitive()) {
			// Emplacement Java primitif (integer, real, boolean) : jamais null, `b` n'est pas
			// évaluée. `x != null` n'y compilerait pas : on garde l'affectation, à l'identique.
			writer.addCode(varName + " = " + varName);
		} else {
			writer.addCode(varName + " = ");
			if (this.variableType != Type.ANY) {
				writer.addCode("(" + this.variableType.getJavaPrimitiveName(mainblock.getVersion()) + ") ");
			}
			writer.addCode("(" + varName + " != null ? " + varName + " : ");
			expr.writeJavaCode(mainblock, writer, false);
			writer.addCode(")");
		}
		if (parenthesis) writer.addCode(")");
	}

	@Override
	public Location getLocation() {
		return token.getLocation();
	}

	@Override
	public Hover hover(Token token) {
		if (classDeclaration != null) {
			return new Hover(getType(), getLocation(), classDeclaration.getLocation());
		}
		if (declaration != null) {
			return new Hover(getType(), getLocation(), declaration.getLocation());
		}
		if (functionDeclaration != null) {
			return new Hover(getType(), getLocation(), functionDeclaration.getLocation());
		}
		if (this.variable != null) {
			return new Hover(getType(), getLocation(), this.variable.getToken().getLocation());
		}
		return new Hover(getType(), getLocation());
	}

	public boolean isFinal() {
		return isFinal;
	}

	public LeekVariable getVariable() {
		return variable;
	}

	public void setType(Type type) {
		this.variableType = type;
	}
}
