package leekscript.compiler.bloc;

import java.util.ArrayList;
import java.util.EnumSet;

import leekscript.common.Annotation;
import leekscript.common.Type;
import leekscript.common.Type.CastType;
import leekscript.compiler.Annotatable;
import leekscript.common.Error;
import leekscript.common.FunctionType;
import leekscript.compiler.AnalyzeError;
import leekscript.compiler.AnnotationArgs;
import leekscript.compiler.Token;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.Location;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.AnalyzeError.AnalyzeErrorLevel;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.ConstantFolder;
import leekscript.compiler.expression.Expression;
import leekscript.compiler.expression.LeekExpressionException;
import leekscript.compiler.expression.LeekNull;
import leekscript.compiler.expression.LeekType;
import leekscript.compiler.expression.LeekVariable;
import leekscript.compiler.expression.LeekVariable.VariableType;
import leekscript.compiler.instruction.LeekVariableDeclarationInstruction;
import leekscript.runner.CallableVersion;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;
import leekscript.compiler.bytecode.Unsupported;
import java.util.List;

public class FunctionBlock extends AbstractLeekBlock implements Annotatable, TestEntry, leekscript.compiler.TypeParameterScope {

	private Token token;
	private int mId;
	// Module v5 propriétaire (préfixe le nom de codegen). null = module principal
	// (préfixe vide → byte-identique v1-4).
	private Module module;
	private final ArrayList<String> mParameters = new ArrayList<String>();
	private final ArrayList<LeekType> mParametersTypes = new ArrayList<LeekType>();
	private final ArrayList<LeekVariableDeclarationInstruction> mParameterDeclarations = new ArrayList<>();
	private final ArrayList<Boolean> mReferences = new ArrayList<Boolean>();
	private final ArrayList<Expression> defaultValues = new ArrayList<>();
	private final ArrayList<Type> mTypes = new ArrayList<>();
	private CallableVersion[] versions;
	private FunctionType type = new FunctionType(Type.ANY);
	private int minParameters = 0;
	private int maxParameters = 0;
	private LeekVariable variable;
	// Lazy : la grande majorité des fonctions n'ont aucune annotation.
	private EnumSet<Annotation> annotations = null;
	// Paramètres de type génériques (`function<T> f(...)`, version >= 5). Lazy :
	// la quasi-totalité des fonctions ne sont pas génériques.
	private ArrayList<leekscript.common.TypeVariable> typeParameters = null;
	// @tailrec : appels récursifs collectés pendant l'analyse du corps, validés
	// ensuite (doivent tous être en position terminale). Lazy : seules les
	// fonctions @tailrec qui s'appellent elles-mêmes en collectent.
	private ArrayList<leekscript.compiler.expression.LeekFunctionCall> recursiveCalls = null;
	// Type guard (#42, v5) : `function f(any x) -> p is Type`. La fonction renvoie un
	// booléen ; quand un appel sert de condition, l'argument à `typeGuardParam` est
	// affiné vers `typeGuardType` dans la branche vraie. -1 / null = pas de guard.
	private int typeGuardParam = -1;
	private Type typeGuardType = null;
	// #43 (v5) : le type de retour vient-il d'une annotation explicite `-> Type` (ou d'un
	// type guard) ? Si oui on n'infère pas ; sinon on infère depuis les `return` du corps.
	private boolean returnTypeExplicit = false;
	// #43 : instructions `return` du corps, collectées pendant analyze pour inférer le
	// type de retour (union de leurs types). Lazy ; les fonctions anonymes imbriquées
	// sont exclues (getCurrentFunction y vaut l'anonyme, pas ce FunctionBlock).
	private ArrayList<leekscript.compiler.instruction.LeekReturnInstruction> bodyReturns = null;
	// #43 T2 : drapeau d'analyse idempotente. L'inférence à la demande (LeekFunctionCall
	// déclenche analyze de l'appelé) peut appeler analyze plusieurs fois et en ré-entrance ;
	// on n'analyse qu'une fois.
	private boolean analysisStarted = false;
	// #43 T3 (v5) — monomorphisation. Position du 1er token du CORPS (après le `{`), pour
	// re-parser le corps dans une variante spécialisée (chaque variante analysée 1×, pas de
	// ré-analyse).
	private leekscript.compiler.LexicalParserTokenStream.LexicalParserTokenStreamPosition bodyStart = null;
	// Fichier (et donc flux de tokens) qui a parsé cette fonction : le fichier principal, ou
	// celui d'un module importé (parsé par un WordCompiler enfant). `bodyStart` est une position
	// DANS ce flux → le re-parse de variante doit l'utiliser (pas forcément le flux principal).
	private leekscript.compiler.AIFile sourceFile = null;
	// Suffixe de profil pour le nom Java d'une variante (`$i`, `$r`…). Vide = fonction
	// générique. Le `$` n'est pas un caractère d'identifiant LeekScript → anti-collision.
	private String variantSuffix = "";
	// suffixe de surcharge (`$ov1`, `$ov2`…). La 1ʳᵉ fonction d'un nom garde un suffixe
	// vide (byte-identique au cas non surchargé) ; les suivantes sont distinguées dans le nom Java.
	private String overloadSuffix = "";
	// Variantes spécialisées de cette fonction (générique), indexées par clé de profil.
	private java.util.LinkedHashMap<String, FunctionBlock> variants = null;
	/** Variantes d'une fonction au plus ; celles du programme : cf WordCompiler.beginVariant. */
	private static final int MAX_VARIANTS_PER_FUNCTION = 16;
	// Profils dont la variante a été ABANDONNÉE (spécialisation invalide → erreur) : on garde
	// la générique et on ne retente pas.
	private java.util.HashSet<String> failedProfiles = null;
	// Variante : sa générique, et où vont les appels récursifs de son corps (cf servesCaller).
	private FunctionBlock generic = null;
	private boolean recursesToSelf = false;
	private boolean recursesToGeneric = false;

	public FunctionBlock(AbstractLeekBlock parent, MainLeekBlock main, Token token) {
		super(parent, main);
		this.token = token;
	}

	public int getId() {
		return mId;
	}

	public void setId(int id) {
		mId = id;
	}

	public String getName() {
		return token.getWord();
	}

	public void setModule(Module module) {
		this.module = module;
	}

	public Module getModule() {
		return module;
	}

	/**
	 * v1 : un appel au moins garde son résultat tel quel (ailleurs que dans `load(f(…))`, ou la fonction en valeur) :
	 * ses `return x` rendent une Box neuve (AI.returnV1) ; sinon la valeur suffit (cf LeekReturnInstruction). Posé
	 * par les deux backends sur le même arbre : en mode compare, le bytecode voit aussi les appels écrits par javac
	 * (code mort compris), et les drapeaux rr_ sont les mêmes des deux côtés. Vrai s'il ne l'était pas encore.
	 */
	private boolean boxedReturnV1 = false;

	public boolean markBoxedReturnV1() {
		if (boxedReturnV1) return false;
		boxedReturnV1 = true;
		return true;
	}

	public boolean hasBoxedReturnV1() {
		return boxedReturnV1;
	}

	/** Nom utilisé dans le code Java généré (`f_`, `ufunction_`), dans la classe de son module.
	 * Suffixé par le profil pour une variante monomorphisée (#43 T3 ; vide pour la générique). */
	public String getInternalName() {
		return token.getWord() + overloadSuffix + variantSuffix;
	}

	/** Clé de la fonction dans la table du programme, qui tient celles de tous les modules. */
	public String getKey() {
		return (module == null ? "" : module.prefix()) + getInternalName();
	}

	/** Nom interne SANS suffixe (préfixe module + nom brut) : clé de regroupement des surcharges. */
	public String publicInternalName() {
		return (module == null ? "" : module.prefix()) + token.getWord();
	}

	public void setOverloadSuffix(String suffix) {
		this.overloadSuffix = suffix;
	}

	// #43 T3 — position du corps (pour re-parse) et machinerie des variantes.
	public void setBodyStart(leekscript.compiler.LexicalParserTokenStream.LexicalParserTokenStreamPosition position) {
		this.bodyStart = position;
	}

	public leekscript.compiler.LexicalParserTokenStream.LexicalParserTokenStreamPosition getBodyStart() {
		return bodyStart;
	}

	public void setSourceFile(leekscript.compiler.AIFile file) {
		this.sourceFile = file;
	}

	public leekscript.compiler.AIFile getSourceFile() {
		return sourceFile;
	}

	public void setVariantSuffix(String suffix) {
		this.variantSuffix = suffix;
	}

	public boolean isVariant() {
		return !variantSuffix.isEmpty();
	}

	public void addVariant(String profileKey, FunctionBlock variant) {
		if (variants == null) variants = new java.util.LinkedHashMap<>();
		variants.put(profileKey, variant);
	}

	public FunctionBlock getVariant(String profileKey) {
		return variants == null ? null : variants.get(profileKey);
	}

	public java.util.Collection<FunctionBlock> getVariants() {
		return variants == null ? java.util.Collections.emptyList() : variants.values();
	}

	/** v1 : des paramètres ont reçu leur type de l'inférence (cf VarInference.parameter, setParameterType), avant l'analyse des appels. */
	public void parameterTypesInferred() {
		buildVersions();
	}

	/** #43 T3 : spécialise le type du paramètre {@code i} (variante monomorphisée). Met à jour
	 *  les quatre représentations : mTypes (versions), le FunctionType (lu au codegen par les
	 *  appelants), la déclaration (signature Java) et la variable ARGUMENT (relue par le corps). */
	public void setParameterType(int i, Type type) {
		mTypes.set(i, type);
		this.type.setArgument(i, type);
		mParameterDeclarations.get(i).setType(type);
		var argVar = mVariables == null ? null : mVariables.get(mParameters.get(i));
		if (argVar != null) argVar.setType(type);
	}

	// #43 T3 — une fonction est monomorphisable si on peut re-parser+spécialiser son corps :
	// corps mémorisé, pas déjà une variante, pas générique, pas un type guard, et au moins un
	// paramètre non annoté non-référence. Les paramètres optionnels sont tolérés : seuls les
	// sites d'appel passant TOUS les arguments monomorphisent (la variante est créée sans valeur
	// par défaut → tous ses params requis ; un appel partiel a `argTypes.size() != mParameters.
	// size()` et garde la générique, qui conserve ses défauts).
	public boolean isMonomorphizable() {
		if (bodyStart == null || sourceFile == null) return false;
		if (isVariant()) return false;
		if (typeParameters != null) return false;
		if (typeGuardParam >= 0) return false;
		for (int i = 0; i < mParameters.size(); i++) {
			if (mParametersTypes.get(i) == null && !mReferences.get(i)) return true;
		}
		return false;
	}

	// #43 T3 — type concret de spécialisation pour le paramètre i appelé avec argType, ou null
	// si le paramètre n'est pas spécialisable (annoté, par référence) ou l'argument pas concret.
	// Concret = int/real/bool/string, ou une classe UTILISATEUR. Le garde `!internal` est porteur :
	// les classes internes (Number/String/… exposées en ClassValueType) sont exclues, et les
	// collections (Array/Map/Set) ont de toute façon leur propre type de valeur (ArrayType…).
	private Type specializableProfileType(int i, Type argType) {
		if (mParametersTypes.get(i) != null || mReferences.get(i)) return null;
		if (argType == Type.INT || argType == Type.REAL || argType == Type.BOOL || argType == Type.STRING) return argType;
		if (argType instanceof leekscript.common.ClassValueType cvt
				&& cvt.getClassDeclaration() != null && !cvt.getClassDeclaration().internal) {
			return argType;
		}
		// Classe générique instanciée (`Box<integer>`, ParameterizedClassType) : on spécialise
		// vers le type paramétré PRÉCIS. Sûr (contrairement aux collections) : une classe user
		// s'efface vers un seul code Java quel que soit T (pas d'overload système value-changing
		// comme Array.sum() int/real) ; le typage précis n'affine que les membres (b.value : T->int)
		// via la machinerie Phase 2 (substitution + cast d'effacement au site d'accès).
		if (argType instanceof leekscript.common.ParameterizedClassType pct
				&& pct.getClassDeclaration() != null && !pct.getClassDeclaration().internal) {
			return argType;
		}
		// Collections : spécialiser vers le type LARGE (Array<any>/Map/Set), PAS le type d'élément
		// précis. Un Array<int> précis pourrait changer le retour de méthodes (ex. sum() int vs
		// real) = la VALEUR observable ; le type large suffit pour le dispatch statique des méthodes
		// et préserve exactement la sémantique de la générique.
		if (argType instanceof leekscript.common.ArrayType) return Type.ARRAY;
		if (argType instanceof leekscript.common.MapType) return Type.MAP;
		if (argType instanceof leekscript.common.SetType) return Type.SET;
		return null;
	}

	/**
	 * #43 T3 — variante monomorphisée pour un profil d'arguments donné, créée à la demande
	 * (pendant l'analyse de l'appelant) et mise en cache. Re-parse le corps avec les paramètres
	 * concrets pré-typés, l'analyse UNE fois, et la renvoie. {@code null} si aucun paramètre
	 * n'est concrètement spécialisable pour ce profil (l'appelant garde la générique). La
	 * variante est ajoutée au cache AVANT son analyse (récursion : un appel récursif de même
	 * profil retrouve la variante en cours). {@code null} aussi pour une variante qui ne sert pas
	 * son appelant ({@link #servesCaller}), et pour un appel récursif depuis une variante d'un
	 * autre profil : il ne crée pas de variante et va à la générique (docs/v5-inference-design.md,
	 * Récursion).
	 */
	public FunctionBlock monomorphicVariantFor(WordCompiler compiler, java.util.List<Type> argTypes) throws LeekCompilerException {
		var caller = compiler.getCurrentFunction() instanceof FunctionBlock f && f.generic == this ? f : null;
		var variant = variantFor(compiler, argTypes, caller);
		if (caller == null) return variant != null && variant.servesCaller() ? variant : null;
		// Tout appel récursif compte, même sans profil concret (il va alors à la générique)
		if (variant == caller) caller.recursesToSelf = true;
		else caller.recursesToGeneric = true;
		return variant;
	}

	private FunctionBlock variantFor(WordCompiler compiler, java.util.List<Type> argTypes, FunctionBlock recursiveCaller) throws LeekCompilerException {
		if (!isMonomorphizable()) return null;
		if (argTypes.size() != mParameters.size()) return null;
		// Profil de spécialisation par paramètre : profile[i] = type concret (int/real/bool ou
		// une classe utilisateur) si le paramètre non annoté est appelé avec, sinon null
		// (inchangé). La clé `key` (délimitée par `|`, injective) indexe le cache des variantes.
		var key = new StringBuilder();
		var profile = new Type[mParameters.size()];
		boolean anyConcrete = false;
		// Suffixe lisible (`$i`/`$ib`/`$s`) possible tant que tous les types concrets ont une
		// signature courte injective distincte du non-spécialisé 'a' (primitifs i/r/b, string s).
		// Une classe (nom variable, non garanti injectif comme suffixe court) force le suffixe
		// séquentiel `$v<n>`.
		boolean needsIndex = false;
		for (int i = 0; i < mParameters.size(); i++) {
			key.append('|'); // délimiteur ; un paramètre non spécialisé laisse un jeton vide après
			var concrete = specializableProfileType(i, argTypes.get(i));
			if (concrete != null) {
				profile[i] = concrete;
				anyConcrete = true;
				if (concrete instanceof leekscript.common.ParameterizedClassType pct) {
						// Classe générique : clé = classe (internalName) + liaisons ordonnées, sinon
						// Box<int>/Box<string> partageraient `concrete.name` ("Box") = collision de cache.
						needsIndex = true;
						key.append('G').append(pct.getClassDeclaration().getInternalName());
						for (var tp : pct.getClassDeclaration().getTypeParameters()) {
							var b = pct.getBindings().get(tp);
							key.append(':').append(b == null ? "?" : b.getCode());
						}
					} else if (concrete instanceof leekscript.common.ClassValueType cvt) {
					needsIndex = true;
					key.append('C').append(cvt.getClassDeclaration().getInternalName());
				} else if (concrete == Type.INT || concrete == Type.REAL || concrete == Type.BOOL || concrete == Type.STRING) {
					key.append(concrete.getSignature()); // primitif/string : i/r/b/s (distincts du non-spécialisé)
				} else {
					needsIndex = true; // Array/Map/Set : signature 'a' collisionnerait avec le non-spécialisé
					key.append(concrete.name); // "Array"/"Map"/"Set"
				}
			}
		}
		if (!anyConcrete) return null;
		var k = key.toString();
		if (recursiveCaller != null) return getVariant(k) == recursiveCaller ? recursiveCaller : null;
		if (failedProfiles != null && failedProfiles.contains(k)) return null;
		var existing = getVariant(k);
		if (existing != null) return existing;
		if (variants != null && variants.size() >= MAX_VARIANTS_PER_FUNCTION || !compiler.beginVariant()) return null;
		// Suffixe du nom Java, unique par fonction (le cache empêche deux variantes du même profil).
		String suffix;
		if (needsIndex) {
			suffix = "$v" + (variants == null ? 0 : variants.size());
		} else {
			var sb = new StringBuilder("$");
			for (var t : profile) sb.append(t == null ? "a" : t.getSignature());
			suffix = sb.toString();
		}
		// L'analyse de la variante est SILENCIEUSE : si la spécialisation rend le corps invalide
		// (ex. `x[0]` sur un int), on abandonne la variante et l'appelant garde la générique
		// (sans erreur visible : le code générique de l'utilisateur reste valide). On annule la
		// classe courante : une fonction libre est analysée hors contexte de classe (la variante
		// peut être créée depuis l'appel d'une méthode, où currentClass est posée).
		var savedClass = compiler.getCurrentClass();
		compiler.setCurrentClass(null);
		compiler.beginSilent();
		int errors;
		FunctionBlock variant;
		try {
			variant = createVariant(compiler, profile, suffix);
			addVariant(k, variant); // AVANT analyze : casse la récursion (même profil → variante en cours)
			variant.preAnalyze(compiler);
			variant.analyze(compiler);
		} finally {
			errors = compiler.endSilent();
			compiler.setCurrentClass(savedClass);
			compiler.endVariant();
		}
		if (errors > 0) {
			if (variants != null) variants.remove(k);
			if (failedProfiles == null) failedProfiles = new java.util.HashSet<>();
			failedProfiles.add(k);
			return null;
		}
		// Même si elle ne sert pas son appelant, elle reste en cache (donc émise) : une variante
		// imbriquée a pu la prendre pour cible pendant son analyse
		return variant;
	}

	/** Faux si toute la récursion de la variante part dans la générique : elle n'en serait qu'une copie chaude de plus. */
	private boolean servesCaller() {
		return recursesToSelf || !recursesToGeneric;
	}

	// Crée une variante : FunctionBlock frais, mêmes paramètres (types concrets pour le profil),
	// corps re-parsé dans un AST propre. Annoté du suffixe de profil pour le nom Java.
	private FunctionBlock createVariant(WordCompiler compiler, Type[] profile, String suffix) throws LeekCompilerException {
		var variant = new FunctionBlock(getParent(), mMain, token);
		variant.generic = this;
		variant.setModule(module);
		variant.setVariantSuffix(suffix);
		variant.setBodyStart(bodyStart);
		variant.setSourceFile(sourceFile);
		if (annotations != null) for (var a : annotations) variant.addAnnotation(a);
		for (int i = 0; i < mParameterDeclarations.size(); i++) {
			variant.addParameter(compiler, mParameterDeclarations.get(i).getToken(), mReferences.get(i), mParametersTypes.get(i), null);
		}
		for (int i = 0; i < profile.length; i++) {
			if (profile[i] != null) variant.setParameterType(i, profile[i]);
		}
		compiler.reparseFunctionBody(variant);
		return variant;
	}

	public int countParameters() {
		return mParameters.size();
	}

	public int getParameterIndex(String name) {
		return mParameters.indexOf(name);
	}

	// Type guard (#42) : enregistré au parse (`-> p is Type`), lu par NarrowingInfo.
	public void setTypeGuard(int paramIndex, Type type) {
		this.typeGuardParam = paramIndex;
		this.typeGuardType = type;
	}

	public int getTypeGuardParam() {
		return typeGuardParam;
	}

	public Type getTypeGuardType() {
		return typeGuardType;
	}

	public int getMinParameters() {
		return minParameters;
	}

	public int getMaxParameters() {
		return maxParameters;
	}

	public ArrayList<LeekVariableDeclarationInstruction> getParametersDeclarations() {
		return mParameterDeclarations;
	}

	public ArrayList<Expression> getDefaultValues() {
		return defaultValues;
	}

	public String referenceArray() {
		String str = "{";
		for (int i = 0; i < mParameters.size(); i++) {
			if (i != 0)
				str += ",";
			str += mReferences.get(i) ? "true" : "false";
		}
		return str + "}";
	}

	public void addParameter(WordCompiler compiler, Token token, boolean is_reference, LeekType leekType, Expression defaultValue) throws LeekCompilerException {

		for (var parameter : mParameters) {
			if (parameter.equals(token.getWord())) {
				compiler.addError(new AnalyzeError(token, AnalyzeErrorLevel.ERROR, Error.PARAMETER_NAME_UNAVAILABLE));
			}
		}

		// Paramètre par défaut pas à la fin
		if (mParameters.size() > 0 && defaultValue == null && defaultValues.get(defaultValues.size() - 1) != null) {
			compiler.addError(new AnalyzeError(token, AnalyzeErrorLevel.ERROR, Error.DEFAULT_ARGUMENT_NOT_END));
		}

		// Un paramètre par référence (@) est implémenté par une Box (objet mutable
		// partagé avec l'appelant) : son type Java ne peut donc pas être un primitif.
		// La signature ferait `long p_x` alors que le corps fait `p_x instanceof Box`
		// et `(Box) p_x`, ce qui ne compile pas. On force le type à ANY.
		var type = is_reference ? Type.ANY : parameterType(leekType != null ? leekType.getType() : Type.ANY, defaultValue);
		mParameters.add(token.getWord());
		mParametersTypes.add(leekType);
		mReferences.add(is_reference);
		mTypes.add(type);
		defaultValues.add(defaultValue);
		var declaration = new LeekVariableDeclarationInstruction(compiler, token, this, type);
		declaration.setDeclaredType(leekType);
		if (is_reference) {
			declaration.setBox();
			declaration.setAliased();
		}
		// Box brut : paramètre par référence, et en v1 l'arité qui prend la valeur par défaut
		// (cf writeJavaCodeForArity)
		if (is_reference || defaultValue != null && compiler.getVersion() == 1) {
			declaration.setUntypedBox();
		}
		mParameterDeclarations.add(declaration);
		addVariable(new LeekVariable(token, VariableType.ARGUMENT, type, declaration));
		maxParameters++;
		if (defaultValue == null) {
			minParameters++;
		}
		this.type.add_argument(type, defaultValue != null);
	}

	/**
	 * Type effectif d'un paramètre déclaré `declared` avec la valeur par défaut `defaultValue`.
	 *
	 * Une valeur par défaut n'est jamais rejetée pour son type (un défaut incompatible
	 * n'est qu'un warning, cf. checkDefaultValueType) ; un défaut `null` sur un type primitif (`integer to = null`) donnait `long u_to = null`, qui
	 * ne compile pas en Java : l'IA plantait à chaque combat (erreur prod #11872155). Le paramètre
	 * devient non typé, `null` garde sa sémantique dynamique ; les types référence (`A a = null`)
	 * sont inchangés. Partagé avec les méthodes de classe (ClassMethodBlock).
	 */
	public static Type parameterType(Type declared, Expression defaultValue) {
		if (declared.isPrimitive() && defaultValue != null && defaultValue.trim() instanceof LeekNull) {
			return Type.ANY;
		}
		return declared;
	}

	/**
	 * Avertit quand une valeur par défaut est d'un type incompatible avec son paramètre
	 * (`A a = []`) : sans cela, rien ne l'annonce dans l'éditeur, alors que l'appel qui
	 * utilise le défaut échoue au runtime. Toujours un warning, même en mode strict : les
	 * défauts n'ont jamais été type-checkés, une erreur ferait échouer à la compilation des
	 * IA existantes. `null` est exclu comme dans parameterType(). Partagé avec les méthodes
	 * de classe (ClassMethodBlock).
	 */
	public static void checkDefaultValueType(WordCompiler compiler, String parameter, Type type, Expression defaultValue) throws LeekCompilerException {
		if (defaultValue.trim() instanceof LeekNull) return;
		var cast = compiler.getMainBlock().strictContainerCast(type.accepts(defaultValue.getType()), type, defaultValue.getType());
		if (cast == CastType.INCOMPATIBLE) {
			compiler.addError(new AnalyzeError(defaultValue.getLocation(), AnalyzeErrorLevel.WARNING, Error.ASSIGNMENT_INCOMPATIBLE_TYPE, new String[] {
				defaultValue.toString(),
				defaultValue.getType().toString(),
				parameter,
				type.toString(),
			}));
		}
	}

	public void setReturnType(Type type) {
		this.type.setReturnType(type);
		this.returnTypeExplicit = true;
	}

	// Type de retour écrit devant une méthode (`integer go()`) : sans effet sur l'inférence,
	// sert à l'API typée d'un package (cf MainLeekBlock.checkPackageApis)
	private boolean returnTypeWritten = false;

	public void markReturnTypeWritten() {
		returnTypeWritten = true;
	}

	public boolean isReturnTypeWritten() {
		return returnTypeExplicit || returnTypeWritten;
	}

	public boolean isParameterTyped(int index) {
		return mParametersTypes.get(index) != null;
	}

	public boolean hasTypeParameters() {
		return typeParameters != null;
	}

	public String getParameterName(int index) {
		return mParameters.get(index);
	}

	public void addTypeParameter(leekscript.common.TypeVariable variable) {
		if (typeParameters == null) typeParameters = new ArrayList<>();
		typeParameters.add(variable);
	}

	/** Resolves a type-parameter name (e.g. {@code T}) declared on this function, or null. */
	public leekscript.common.TypeVariable getTypeParameter(String name) {
		if (typeParameters != null) {
			for (var variable : typeParameters) {
				if (variable.getName().equals(name)) return variable;
			}
		}
		return null;
	}

	@Override
	public boolean hasVariable(String variable) {
		return mVariables != null && mVariables.containsKey(variable);
	}

	@Override
	public String getCode() {
		String str = "function " + token.getWord() + "(";
		for (int i = 0; i < mParameters.size(); i++) {
			if (i != 0)
				str += ", ";
			if (mParametersTypes.get(i) != null) {
				str += mParametersTypes.get(i).getType().getCode() + " ";
			}
			str += mParameters.get(i);
			if (defaultValues.get(i) != null) {
				str += " = " + defaultValues.get(i).toString();
			}
		}
		return str + ") {\n" + super.getCode() + "}\n";
	}

	@Override
	public void preAnalyze(WordCompiler compiler) throws LeekCompilerException {

		// Créer une version pour chaque arité possible
		buildVersions();

		var initialFunction = compiler.getCurrentFunction();
		// Le corps d'une fonction se résout dans le module qui la déclare (imports +
		// fonctions privées du module), pas dans celui de l'appelant. La phase analyze
		// traverse tout via le compilateur principal, d'où ce save/restore du module.
		var initialModule = compiler.getModule();
		compiler.setCurrentFunction(this);
		if (module != null) compiler.setModule(module);
		for (var value : defaultValues) {
			if (value != null) {
				value.preAnalyze(compiler);
			}
		}
		// v1 : un paramètre sans type écrit, ni `@`, ni valeur par défaut peut être typé par ses arguments (cf VarInference.parameter)
		if (compiler.getVersion() == 1) {
			var inference = compiler.getMainBlock().varInference(compiler);
			for (int i = 0; i < mParameters.size(); i++) {
				if (!mReferences.get(i) && mParametersTypes.get(i) == null && defaultValues.get(i) == null) inference.parameter(mParameterDeclarations.get(i), this, i);
			}
		}
		super.preAnalyze(compiler);
		compiler.setCurrentFunction(initialFunction);
		compiler.setModule(initialModule);
	}

	@Override
	public void analyze(WordCompiler compiler) throws LeekCompilerException {
		// #43 T2 : analyse idempotente. L'inférence à la demande peut déclencher analyze
		// d'un appelé avant la boucle principale, et un cycle se ré-entre. On n'analyse
		// qu'une fois ; un appel ré-entrant retourne aussitôt → le type de l'appelé en cours
		// d'analyse vaut ANY (récursion sûre, pas de point fixe).
		if (analysisStarted) return;
		analysisStarted = true;
		var initialFunction = compiler.getCurrentFunction();
		var initialModule = compiler.getModule();
		// Une variante re-parsée apporte ses propres `var`, relevées à son preAnalyze
		compiler.getMainBlock().solveVarInference(compiler);
		compiler.setCurrentFunction(this);
		// Autre corps de fonction (parfois analysé à la demande, au milieu d'un autre) : les
		// affinages de champs posés ailleurs ne valent pas dedans
		compiler.getMainBlock().invalidateFieldNarrowings();
		if (module != null) compiler.setModule(module);
		for (int i = 0; i < defaultValues.size(); ++i) {
			var value = defaultValues.get(i);
			if (value != null) {
				value.analyze(compiler);
				checkDefaultValueType(compiler, mParameters.get(i), mTypes.get(i), value);
			}
		}
		super.analyze(compiler);
		if (annotations != null) checkTestEntry(compiler, token, countParameters());
		// @tailrec : après l'analyse du corps, tout appel récursif collecté doit être
		// en position terminale (expression directe d'un `return` non optionnel).
		// Sinon, erreur dure pointant l'appel fautif. Inactif sans l'annotation.
		if (recursiveCalls != null && hasAnnotation(Annotation.TAILREC) && leekscript.common.LanguageFeature.TAILREC_CHECK.enabledIn(compiler.getVersion())) {
			for (var call : recursiveCalls) {
				if (!call.isTailPosition()) {
					compiler.addError(new AnalyzeError(call.getLocation(), AnalyzeErrorLevel.ERROR, Error.ANNOTATION_TAILREC_NOT_TAIL, new String[] { getName() }));
				}
			}
		}
		// #43 (v5) : inférer le type de retour depuis les `return` du corps si pas
		// d'annotation explicite. Union des types retournés ; + NULL si le corps peut
		// tomber en fin (retour implicite null) ou n'a aucun return. Un appel récursif
		// vaut ANY au moment de l'analyse → l'union retombe sur ANY (pas de point fixe).
		// On reconstruit les versions ET on aligne le type de chaque `return` sur le type
		// inféré, sinon la signature Java inférée et la conversion des `return` divergent.
		// `mEndInstruction == 0` = même condition que le retour implicite du codegen.
		if (!returnTypeExplicit && leekscript.common.LanguageFeature.RETURN_TYPE_INFERENCE.enabledIn(compiler.getVersion())) {
			Type inferred = null;
			if (bodyReturns != null) {
				for (var ret : bodyReturns) {
					inferred = inferred == null ? ret.getReturnedType() : Type.compound(inferred, ret.getReturnedType());
				}
			}
			if (inferred == null) {
				inferred = Type.NULL;
			} else if (mEndInstruction == 0) {
				inferred = Type.compound(inferred, Type.NULL);
			}
			this.type.setReturnType(inferred);
			buildVersions();
			if (bodyReturns != null) {
				for (var ret : bodyReturns) ret.setInferredReturnType(inferred);
			}
		}
		compiler.setCurrentFunction(initialFunction);
		compiler.setModule(initialModule);
	}

	@Override
	public void checkEndBlock() {

	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		for (int paramCount = minParameters; paramCount <= maxParameters; paramCount++) {
			writeJavaCodeForArity(mainblock, writer, paramCount);
		}
		// #43 T3 : émettre les variantes monomorphisées (méthodes `f_<nom>$<profil>`). Chacune
		// a été analysée 1× avec ses paramètres typés → corps spécialisé. Les sites d'appel au
		// profil correspondant dispatchent vers elles (LeekFunctionCall).
		for (var variant : getVariants()) {
			variant.writeJavaCode(mainblock, writer, parenthesis);
		}
	}

	private void writeJavaCodeForArity(MainLeekBlock mainblock, JavaWriter writer, int paramCount) {
		final boolean v1 = mainblock.getVersion() <= 1;
		StringBuilder sb = new StringBuilder();
		sb.append(writer.privateMember() + this.type.returnType().getJavaPrimitiveName(mainblock.getVersion()) + " f_").append(getInternalName()).append("(");
		for (int i = 0; i < paramCount; i++) {
			if (i != 0)
				sb.append(", ");
			sb.append(mParameterDeclarations.get(i).getType().getJavaPrimitiveName(mainblock.getVersion()));
			sb.append(" p_").append(mParameters.get(i));
		}
		sb.append(") throws LeekRunException {");

		// Paramètres passés en argument
		for (int i = 0; i < paramCount; i++) {
			var parameter = mParameters.get(i);
			var declaration = mParameterDeclarations.get(i);
			if (declaration.isCaptured()) {
				if (v1) {
					sb.append("final var u_").append(parameter).append(" = new Wrapper<" + declaration.getType().getJavaName(mainblock.getVersion()) + ">(");
					if (mReferences.get(i)) {
						sb.append("(p_").append(parameter).append(" instanceof Box) ? (Box) p_").append(parameter).append(" : new Box(" + writer.getAIThis() + ", ").append("p_").append(parameter).append("));");
					} else {
						sb.append("new Box(").append(writer.getAIThis()).append(", copy(p_").append(parameter).append(")));");
					}
				} else {
					sb.append("final var u_").append(parameter).append(" = new Box<" + declaration.getType().getJavaName(mainblock.getVersion()) + ">(").append(writer.getAIThis()).append(", p_").append(parameter).append(");");
				}
			} else {
				// Capturé par valeur : `final Long u_x = p_x;` (cf getSlotJavaName)
				sb.append(declaration.getParameterDeclaration(mainblock.getVersion())).append(" u_").append(parameter).append(" = ");
				if (mReferences.get(i)) {
					sb.append("(p_").append(parameter).append(" instanceof Box) ? (Box) p_").append(parameter).append(" : new Box(" + writer.getAIThis());
					if (v1) {
						sb.append(", p_").append(parameter).append(");");
					} else {
						sb.append(", copy(p_").append(parameter).append("));");
					}
				} else {
					if (v1 && declaration.isUnboxedV1()) {
						// Typé par ses arguments, sans Box : l'opération du constructeur de la Box, à sa place
						sb.append("p_").append(parameter).append(";");
						if (writer.isOperationsEnabled()) sb.append("ops(1);");
					} else if (v1) {
						// Box typée (`Box<Type>`) et non brute : sinon `u_x.get()` est typé
						// Object et un accès indexé sur un paramètre `Array x` (`x[i]`)
						// génère `u_x.get().get(i)` = « cannot find symbol method get(long)
						// on class Object ». Cf. la déclaration des locales typées et des
						// paramètres capturés, déjà en `Box<Type>`.
						sb.append("new Box<" + declaration.getType().getJavaName(mainblock.getVersion()) + ">(" + writer.getAIThis() + ", copy(p_").append(parameter).append("));");
					} else {
						sb.append("p_").append(parameter).append(";");
					}
				}
			}
		}
		// Les opérations des Box que les paramètres capturés par valeur n'ont plus
		int byValue = countCapturedByValue(mParameterDeclarations, paramCount);
		if (byValue > 0 && writer.isOperationsEnabled()) sb.append("ops(").append(byValue).append(");");
		writer.addLine(sb.toString(), getLocation());

		// Paramètres avec valeur par défaut (non passés en argument). Les opérations du dernier ouvrent la
		// ligne du `ops(1)` d'entrée : un groupe qui prend celui-ci les prend aussi (cf bodyPlan)
		var plan = bodyPlan(mainblock, writer.opsState, writer.groupsOps(), null, paramCount < maxParameters ? defaultValues.get(maxParameters - 1).operations : -1);
		for (int i = paramCount; i < maxParameters; i++) {
			boolean counted = i < maxParameters - 1 || !plan.entryDeferred;
			var declaration = mParameterDeclarations.get(i);
			var defaultValue = defaultValues.get(i);
			var parameter = mParameters.get(i);
			if (declaration.isCaptured()) {
				// v1 : un Wrapper, comme l'arité qui reçoit l'argument : le corps, commun aux arités,
				// y passe par getVariable() (cf LeekVariable.isWrapper)
				var javaType = declaration.getType().getJavaName(mainblock.getVersion());
				writer.addCode("final var u_" + parameter + " = " + (v1 ? "new Wrapper<" + javaType + ">(new Box(" : "new Box<" + javaType + ">(") + writer.getAIThis() + ", ");
				writer.compileDefaultValue(mainblock, i, defaultValue, declaration.getType());
				writer.addLine(v1 ? "));" : ");");
				if (counted) writer.addCounter(defaultValue.operations);
			} else {
				if (v1) {
					writer.addCode("var u_" + parameter + " = new Box(" + writer.getAIThis() + ", ");
					defaultValue.writeJavaCode(mainblock, writer, false);
					writer.addLine(");");
				} else {
					// Type explicite : `var u_x = null;` n'est pas inférable par javac.
					boolean slotByValue = declaration.isCapturedByValue();
					writer.addCode((slotByValue ? "final " : "") + declaration.getSlotJavaName(mainblock.getVersion()) + " u_" + parameter + " = ");
					writer.compileDefaultValue(mainblock, i, defaultValue, declaration.getType());
					writer.addCode(";");
					if (slotByValue) writer.addCounter(1);
					writer.addLine("");
				}
				if (counted) writer.addCounter(defaultValue.operations);
			}
		}

		if (!plan.entryDeferred) writer.addCounter(1);
		writeJavaCode(mainblock, writer, plan);
		if (mEndInstruction == 0) {
			writer.addLine("return " + type.returnType().getDefaultValue(writer, mainblock.getVersion()) + ";");
		}
		writer.addLine("}");
	}


	/** Nombre des `count` premiers paramètres capturés par valeur : chacun coûte l'opération de la Box qu'il n'a plus. */
	public static int countCapturedByValue(List<LeekVariableDeclarationInstruction> declarations, int count) {
		int n = 0;
		for (int i = 0; i < count; i++) if (declarations.get(i).isCapturedByValue()) n++;
		return n;
	}

	/** Les paramètres Java de l'arité `paramCount` (cf writeJavaCodeForArity). */
	public List<Class<?>> bytecodeParameters(BytecodeWriter writer, int paramCount) {
		var parameters = new ArrayList<Class<?>>();
		for (int i = 0; i < paramCount; i++) parameters.add(writer.primitiveClass(mParameterDeclarations.get(i).getType()));
		return parameters;
	}

	/**
	 * compileAnonymousFunction : la valeur fonction de la fonction (champ `ufunction_<nom>` de l'IA),
	 * une FunctionLeekValue anonyme qui appelle `f_<nom>` avec les arguments reçus ou leurs défauts.
	 */
	public JExpr bytecodeFunctionValue(MainLeekBlock mainblock, BytecodeWriter writer) {
		int version = mainblock.getVersion();
		int count = countParameters();
		var parameters = bytecodeParameters(writer, count);
		var returnClass = writer.primitiveClass(type.returnType());
		var name = "#Function " + getName();
		Runnable body = () -> {
			var values = new JExpr.Read(new BytecodeWriter.LocalVar(3, Object[].class, "values"));
			var args = new ArrayList<JExpr>();
			for (int a = 0; a < count; a++) {
				JExpr given = new JExpr.ArrayGet(values, JExpr.of(a));
				if (type != Type.ANY) given = new JExpr.Cast(writer.typeNamed(type.getArgument(a).getJavaName(version)), given);
				var fallback = defaultValues.get(a) != null ? writer.compileDefaultValue(mainblock, a, defaultValues.get(a), type.getArgument(a)) : writer.defaultValue(type.getArgument(a));
				var length = new JExpr.ArrayLength(values);
				args.add(new JExpr.Cond(new JExpr.Binary(">", length, JExpr.of(a)), given, fallback));
			}
			writer.emitReturn(new JExpr.Self("f_" + getInternalName(), parameters, returnClass, args), Object.class);
		};
		// (une valeur par défaut qui n'est pas un littéral pourrait écrire une classe ou lire l'état du bloc : à part)
		return literalDefaults() ? writer.functionValue(count, name, leekscript.compiler.SharedFunctions.functionValueBytes(count), body) : writer.anonymousFunctionValue(count, name, body);
	}

	/**
	 * Les valeurs par défaut des paramètres sont toutes absentes ou des littéraux (null, nombre, chaîne,
	 * booléen, nombre négatif) : la valeur fonction peut être partagée, son corps s'écrivant plus tard.
	 */
	private boolean literalDefaults() {
		for (var value : defaultValues) {
			if (value != null && leekscript.compiler.expression.ConstantFolder.directLiteral(value) == null) return false;
		}
		return true;
	}

	/** Une méthode `f_<nom>` par arité, et les variantes monomorphisées, pour le backend bytecode. */
	@Override
	public void writeBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		for (int paramCount = minParameters; paramCount <= maxParameters; paramCount++) {
			writeBytecodeForArity(mainblock, writer, paramCount);
		}
		for (var variant : getVariants()) variant.writeBytecode(mainblock, writer);
	}

	private void writeBytecodeForArity(MainLeekBlock mainblock, BytecodeWriter writer, int paramCount) {
		var parameters = bytecodeParameters(writer, paramCount);
		var returnClass = writer.primitiveClass(this.type.returnType());
		writer.writeMethod("f_" + getInternalName(), writer.memberFlags(), parameters, returnClass, () -> {
			writer.line(getLocation());
			// `var u_x = p_x;` : la variable lit directement l'emplacement du paramètre
			boolean v1 = mainblock.getVersion() <= 1;
			var Box = leekscript.runner.values.Box.class;
			for (int i = 0; i < paramCount; i++) {
				var declaration = mParameterDeclarations.get(i);
				var javaName = declaration.getType().getJavaName(mainblock.getVersion());
				var p = new JExpr.Read(writer.alias(new Object(), BytecodeWriter.parameterSlot(parameters, i), parameters.get(i), "p_" + mParameters.get(i)));
				// Paramètre par référence : la boîte reçue, ou une boîte neuve
				JExpr byReference = mReferences.get(i) ? new JExpr.Cond(new JExpr.InstanceOf(p, Box), new JExpr.Cast(Box, p), new JExpr.New(Box, List.of(writer.aiThis(), v1 ? p : JExpr.call("copy", p)))) : null;
				if (declaration.isCaptured()) {
					if (v1) {
						// `final var u_x = new Wrapper<T>(<référence> ou new Box(ai, copy(p_x)));`
						JExpr box = byReference != null ? byReference : new JExpr.New(Box, List.of(writer.aiThis(), JExpr.call("copy", p)));
						var wrapper = writer.declare(declaration, leekscript.runner.Wrapper.class, mParameters.get(i), writer.boxGeneric(leekscript.runner.Wrapper.class, javaName));
						writer.emitStatement(new JExpr.Assign(wrapper, new JExpr.New(leekscript.runner.Wrapper.class, List.of(box))));
					} else {
						// `final var u_x = new Box<T>(ai, p_x);`
						var box = writer.declare(declaration, Box, mParameters.get(i), writer.boxGeneric(Box, javaName));
						writer.emitStatement(new JExpr.Assign(box, new JExpr.New(Box, List.of(writer.aiThis(), p))));
					}
				} else if (byReference != null) {
					var box = writer.declare(declaration, Box, mParameters.get(i), null);
					writer.emitStatement(new JExpr.Assign(box, byReference));
				} else if (v1 && declaration.isUnboxedV1()) {
					// Typé par ses arguments, sans Box (cf writeJavaCodeForArity)
					writer.alias(declaration, BytecodeWriter.parameterSlot(parameters, i), parameters.get(i), mParameters.get(i), writer.genericNamed(declaration.getType().getJavaPrimitiveName(mainblock.getVersion())));
					writer.counter(1);
				} else if (v1) {
					// `var u_x = new Box<T>(ai, copy(p_x));`
					var box = writer.declare(declaration, Box, mParameters.get(i), writer.boxGeneric(Box, javaName));
					writer.emitStatement(new JExpr.Assign(box, new JExpr.New(Box, List.of(writer.aiThis(), JExpr.call("copy", p)))));
				} else if (declaration.hasBoxedSlot()) {
					// Capturé par valeur : `final Long u_x = p_x;`
					var local = writer.declare(declaration, writer.slotClass(declaration), mParameters.get(i), writer.genericNamed(declaration.getSlotJavaName(mainblock.getVersion())));
					writer.emitStatement(new JExpr.Assign(local, p));
				} else {
					writer.alias(declaration, BytecodeWriter.parameterSlot(parameters, i), parameters.get(i), mParameters.get(i), writer.genericNamed(declaration.getType().getJavaPrimitiveName(mainblock.getVersion())));
				}
			}
			// Les opérations des Box que les paramètres capturés par valeur n'ont plus
			int byValue = countCapturedByValue(mParameterDeclarations, paramCount);
			if (byValue > 0) writer.counter(byValue);
			// Paramètres absents : leur valeur par défaut, chacune sur sa ligne Java sans ligne LeekScript ;
			// ses opérations ouvrent la ligne suivante (celles du dernier, la 1re instruction du corps)
			int previousOps = -1;
			for (int i = paramCount; i < maxParameters; i++) {
				var declaration = mParameterDeclarations.get(i);
				var defaultValue = defaultValues.get(i);
				writer.noLine();
				if (previousOps >= 0) writer.counter(previousOps);
				previousOps = defaultValue.operations;
				if (declaration.isCaptured()) {
					// `final var u_x = new Box<T>(ai, <défaut>);` (v1 : dans un Wrapper) puis ses opérations
					var javaName = declaration.getType().getJavaName(mainblock.getVersion());
					JExpr box = new JExpr.New(Box, List.of(writer.aiThis(), writer.compileDefaultValue(mainblock, i, defaultValue, declaration.getType())));
					var slotClass = v1 ? leekscript.runner.Wrapper.class : Box;
					var slot = writer.declare(declaration, slotClass, mParameters.get(i), writer.boxGeneric(slotClass, javaName));
					writer.emitStatement(new JExpr.Assign(slot, v1 ? new JExpr.New(leekscript.runner.Wrapper.class, List.of(box)) : box));
					continue;
				}
				if (v1) {
					// `var u_x = new Box(ai, <défaut>);`
					var box = writer.declare(declaration, Box, mParameters.get(i), null);
					writer.emitStatement(new JExpr.Assign(box, new JExpr.New(Box, List.of(writer.aiThis(), writer.expr(mainblock, defaultValue)))));
					continue;
				}
				var local = writer.declare(declaration, writer.slotClass(declaration), mParameters.get(i));
				writer.emitStatement(new JExpr.Assign(local, writer.compileDefaultValue(mainblock, i, defaultValue, declaration.getType())));
				if (declaration.isCapturedByValue()) writer.counter(1);
			}
			writer.pendingLine();
			var plan = bodyPlan(mainblock, writer.opsState, writer.groupsOps(), null, previousOps);
			if (!plan.entryDeferred) {
				if (previousOps >= 0) writer.counter(previousOps);
				writer.counter(1);
			}
			writeBlockBytecode(mainblock, writer, plan);
			if (mEndInstruction == 0 && writer.isAlive()) writer.emitReturn(writer.defaultValue(type.returnType()), returnClass);
		});
	}

	/**
	 * Classification du corps après pliage des constantes, pour l'élimination au
	 * site d'appel (cf ConstantFolder.classifyBody). Une fonction globale
	 * s'exécute sans contexte de classe : fromClass = null (seuls les champs
	 * publics sont pliables, parité avec le runtime).
	 */
	private ConstantFolder.ClassifiedBody bodyClassification = null;

	public ConstantFolder.ClassifiedBody getBodyClassification(MainLeekBlock mainblock) {
		if (bodyClassification == null) {
			// v5 (#43) : un type de retour INFÉRÉ (pas d'annotation) vaut `any` pour la
			// classification : le `return` nu d'une fonction inférée `null` est bien le
			// retour par défaut, et un littéral retourné est accepté par construction.
			var returnType = !returnTypeExplicit && leekscript.common.LanguageFeature.RETURN_TYPE_INFERENCE.enabledIn(mainblock.getVersion())
				? Type.ANY : type.returnType();
			bodyClassification = mainblock.getVersion() < 2 ? ConstantFolder.ClassifiedBody.NONE
				: ConstantFolder.classifyBody(mInstructions, defaultValues, returnType, null);
		}
		return bodyClassification;
	}

	public void compileAnonymousFunction(MainLeekBlock mainblock, JavaWriter writer) {
		// Une fonction déclarée a un nom : on le transmet à la valeur fonction pour que
		// `string(f)` affiche `#Function f` et non `#Anonymous Function`.
		if (literalDefaults()) {
			writer.addSharedFunction(countParameters(), "#Function " + getName(), leekscript.compiler.SharedFunctions.functionValueBytes(countParameters()), () -> writeFunctionValueReturn(mainblock, writer));
			return;
		}
		writer.addCode("new FunctionLeekValue(" + this.countParameters() + ", \"#Function " + this.getName() + "\") { public Object run(AI ai, Object thiz, Object... values) throws LeekRunException {");
		writeFunctionValueReturn(mainblock, writer);
		writer.addLine("");
		writer.addLine("}}");
	}

	/** `return f_<nom>(values[0] ou son défaut, …);` du run de la valeur fonction, sur une seule ligne (cf JavaWriter.addSharedFunction). */
	private void writeFunctionValueReturn(MainLeekBlock mainblock, JavaWriter writer) {
		writer.addCode("return f_" + getInternalName() + "(");
		for (int a = 0; a < this.countParameters(); ++a) {
			if (a > 0) writer.addCode(", ");
			writer.addCode("values.length > " + a + " ? " + (type != Type.ANY ? "(" + type.getArgument(a).getJavaName(mainblock.getVersion()) + ")" : "") + " values[" + a + "] : ");
			if (defaultValues.get(a) != null) {
				writer.compileDefaultValue(mainblock, a, defaultValues.get(a), this.type.getArgument(a));
			} else {
				writer.addCode(this.type.getArgument(a).getDefaultValue(writer, mainblock.getVersion()));
			}
		}
		writer.addCode(");");
	}


	public boolean isReference(int i) {
		return mReferences.get(i);
	}

	public void addAnnotation(Annotation a) {
		if (annotations == null) annotations = EnumSet.noneOf(Annotation.class);
		annotations.add(a);
	}

	// Arguments des annotations qui en portent (`@skip("raison")`, `@test(ops: …)`)
	private java.util.EnumMap<Annotation, AnnotationArgs> annotationArgs = null;

	@Override
	public void addAnnotation(Annotation a, AnnotationArgs args) {
		addAnnotation(a);
		annotationArgs = AnnotationArgs.put(annotationArgs, a, args);
	}

	@Override
	public AnnotationArgs getAnnotationArgs(Annotation a) {
		return AnnotationArgs.get(annotationArgs, a);
	}

	public boolean hasAnnotation(Annotation a) {
		return annotations != null && annotations.contains(a);
	}

	// @tailrec : un appel résolu vers cette fonction (récursion directe) signale sa
	// présence ici pendant l'analyse de son propre corps, pour validation a posteriori.
	public void registerRecursiveCall(leekscript.compiler.expression.LeekFunctionCall call) {
		if (recursiveCalls == null) recursiveCalls = new ArrayList<>();
		recursiveCalls.add(call);
	}

	// #43 : un `return` du corps s'enregistre ici pendant l'analyse, pour l'inférence du
	// type de retour (cf. analyze).
	public void registerReturn(leekscript.compiler.instruction.LeekReturnInstruction ret) {
		if (bodyReturns == null) bodyReturns = new ArrayList<>();
		bodyReturns.add(ret);
	}

	// Construit les CallableVersion (une par arité) depuis le type de retour courant.
	// Appelé en preAnalyze, puis reconstruit après inférence du type de retour (#43).
	private void buildVersions() {
		var versionsList = new ArrayList<CallableVersion>();
		for (int p = minParameters; p <= maxParameters; ++p) {
			var versionTypes = new Type[p];
			for (int t = 0; t < p; ++t) versionTypes[t] = mTypes.get(t);
			versionsList.add(new CallableVersion(this.type.getReturnType(), versionTypes));
		}
		this.versions = versionsList.toArray(new CallableVersion[0]);
	}

	public void declare(WordCompiler compiler) {
		variable = new LeekVariable(token, VariableType.FUNCTION, type, this);
		if (annotations != null) {
			for (var a : annotations) variable.addAnnotation(a);
		}
		// Les fonctions du module principal (entrypoint + include) sont déclarées comme
		// variables du bloc partagé : c'est le chemin de résolution historique (et la
		// forme « fonction-valeur »). Les fonctions d'un module IMPORTÉ ne le sont pas :
		// elles ne se résolvent que via getUserFunction(name, module) module-aware, pour
		// ne pas polluer le namespace principal ni casser la privacy.
		if (module == null || module.isMain()) {
			compiler.getCurrentBlock().addVariable(variable);
		}
	}

	public LeekVariable getVariable() {
		return variable;
	}

	public String toString() {
		return token.getWord();
	}

	public CallableVersion[] getVersions() {
		return versions;
	}

	@Override
	public Location getLocation() {
		return token.getLocation();
	}

	@Override
	public int getNature() {
		// TODO Auto-generated method stub
		return 0;
	}

	@Override
	public Type getType() {
		return type;
	}

	@Override
	public boolean validExpression(WordCompiler compiler, MainLeekBlock mainblock) throws LeekExpressionException {
		// TODO Auto-generated method stub
		return false;
	}
}
