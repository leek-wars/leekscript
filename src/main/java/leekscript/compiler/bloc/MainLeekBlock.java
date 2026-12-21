package leekscript.compiler.bloc;

import java.io.FileNotFoundException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import leekscript.common.AccessLevel;
import leekscript.common.Annotation;
import leekscript.common.Type;
import leekscript.common.Type.CastType;
import leekscript.compiler.AIFile;
import leekscript.compiler.Folder;
import leekscript.compiler.Package;
import leekscript.compiler.PragmaParser;
import leekscript.compiler.AnalyzeError;
import leekscript.compiler.AnalyzeError.AnalyzeErrorLevel;
import leekscript.compiler.IACompiler;
import leekscript.compiler.Token;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.LexicalParserTokenStream;
import leekscript.compiler.Location;
import leekscript.compiler.Options;
import leekscript.compiler.VarInference;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.ConstantFolder;
import leekscript.compiler.expression.Expression;
import leekscript.compiler.expression.LeekAnonymousFunction;
import leekscript.compiler.expression.LeekArray;
import leekscript.compiler.expression.LeekArrayAccess;
import leekscript.compiler.expression.LeekExpressionException;
import leekscript.compiler.expression.LeekFileContent;
import leekscript.compiler.expression.LeekMap;
import leekscript.compiler.expression.LeekNumber;
import leekscript.compiler.expression.LeekObjectAccess;
import leekscript.compiler.expression.LeekString;
import leekscript.compiler.expression.LeekVariable;
import leekscript.compiler.expression.LeekVariable.VariableType;
import leekscript.compiler.expression.LegacyLeekArray;
import leekscript.compiler.instruction.ClassDeclarationInstruction;
import leekscript.compiler.instruction.LeekInstruction;
import leekscript.compiler.instruction.ModuleScopeInstruction;
import leekscript.compiler.instruction.LeekGlobalDeclarationInstruction;
import leekscript.runner.LeekFunctions;
import leekscript.util.Json;
import leekscript.common.Error;
import leekscript.common.LanguageFeature;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.Unsupported;

public class MainLeekBlock extends AbstractLeekBlock {

	// HashSet pour hasGlobal/hasDeclaredGlobal — sur Quantum (118 globals × 7000 lookups
	// pendant firstPass) ArrayList.contains était le hotspot #1 du JFR (~18% des
	// samples). On n'itère jamais mGlobales : seul mGlobalesDeclarations a besoin
	// d'un ordre stable.
	private final HashSet<String> mGlobales = new HashSet<>();
	private final ArrayList<LeekGlobalDeclarationInstruction> mGlobalesDeclarations = new ArrayList<>();
	// Registre module-aware des variables de niveau module (clé = nom interne préfixé
	// `$m<module>$<name>`) : backing LeekVariable, pour résoudre les imports cross-module.
	private final Map<String, leekscript.compiler.expression.LeekVariable> mGlobalVars = new HashMap<>();
	private final HashSet<String> mRedefinedFunctions = new HashSet<String>();
	private final HashMap<String, FunctionBlock> mFunctions = new HashMap<>();
	// surcharges de fonctions utilisateur (v5), regroupées par nom interne SANS suffixe
	// (préfixe module + nom brut). Une entrée à >1 élément = nom surchargé → dispatch au site d'appel.
	private final HashMap<String, ArrayList<FunctionBlock>> mOverloadSets = new HashMap<>();
	private final ArrayList<AnonymousFunctionBlock> mAnonymousFunctions = new ArrayList<AnonymousFunctionBlock>();
	// HashMap : mUserFunctions n'est jamais itéré, seulement containsKey/put. Pas
	// besoin de l'ordre TreeMap. Quantum déclare ~100+ fonctions utilisateur.
	private final Map<String, Integer> mUserFunctions = new HashMap<>();
	// Fichiers lus par les fonctions à argument fichier, par chemin : émis une fois chacun en champ
	// statique, quel que soit le nombre d'appels.
	private final Map<String, String> mFileFields = new HashMap<>();
	private final List<String> mFileContents = new ArrayList<>();
	private final Map<String, Integer> mFileIndexes = new HashMap<>(); // champ -> rang dans mFileContents
	private int mFileContentsLength = 0;
	public static final int MAX_FILE_CONTENT = 64 * 1024;
	public static final int MAX_FILE_CONTENTS = 256 * 1024;
	private final Map<String, ClassDeclarationInstruction> mDefinedClasses = new TreeMap<String, ClassDeclarationInstruction>();
	private final Map<String, ClassDeclarationInstruction> mUserClasses = new TreeMap<String, ClassDeclarationInstruction>();
	private final List<ClassDeclarationInstruction> mUserClassesList = new ArrayList<>();
	// Résultats de UserDispatch pour cette compilation (classes visibles, branches par nom), fixés une fois l'analyse faite
	public final java.util.concurrent.ConcurrentHashMap<Object, Object> userDispatchCache = new java.util.concurrent.ConcurrentHashMap<>();
	private int mMinLevel = 1;
	private int mAnonymousId = 1;
	private int mFunctionId = 1;
	// Dédup des includes par (owner, chemin) et NON par référence d'AIFile : le
	// cache de fichiers du FileSystem (LRU borné côté worker/daemon) peut évincer
	// un fichier au milieu d'une compilation, et le resolve suivant fabrique alors
	// une deuxième instance pour le même chemin. Avec une dédup par référence, le
	// fichier était re-parsé et ses classes redéclarées → VARIABLE_NAME_UNAVAILABLE
	// intermittent sur une IA pourtant valide.
	private final Map<String, AIFile> mIncluded = new LinkedHashMap<>();
	private final Map<String, AIFile> mIncludedFirstPass = new HashMap<>();
	// Modules v5 (import/export). mMainModule = l'entrypoint + ses include() (préfixe
	// vide → byte-identique v1-4). mModules = les fichiers importés (un Module chacun,
	// préfixe collision-proof). Dédoublonnage d'import par AIFile.getKey() (comme les
	// includes) : le cache du FileSystem peut recréer l'AIFile d'un même fichier.
	private final Module mMainModule;
	private final Map<String, Module> mModules = new HashMap<>();
	private final Map<String, AIFile> mImportedFirstPass = new HashMap<>();
	private final Map<String, AIFile> mImported = new HashMap<>();
	private boolean mHasModules = false;
	private final Set<String> mModuleTags = new HashSet<>();
	private int mCounter = 0;
	private int mCountInstruction = 0;
	private final IACompiler mCompiler;
	private String mAIName;
	private String className;
	private WordCompiler wordCompiler;
	// Le package dont on compile les tests (cf Package.testedBy), null sinon : seules ses
	// dépendances de test (`depends test`) entrent dans le programme
	private final Package mTestedPackage;

	public MainLeekBlock(IACompiler compiler, WordCompiler wordCompiler, AIFile ai) throws LeekCompilerException {
		super(null, null);
		this.mMain = this;

		// On ajoute l'IA pour pas pouvoir l'include
		mIncluded.put(ai.getKey(), ai);
		mIncludedFirstPass.put(ai.getKey(), ai);
		mAIName = ai.getPath();
		mTestedPackage = LanguageFeature.MODULES.enabledIn(wordCompiler.getVersion()) ? Package.testedBy(ai, wordCompiler.getOptions(), mPackages) : null;
		mCompiler = compiler;
		mCompiler.setCurrentAI(ai);
		mMainModule = new Module(ai, null, true);
		mModules.put(ai.getKey(), mMainModule);
		// Un module importé peut importer l'entrée (cycle) : elle est déjà compilée
		mImportedFirstPass.put(ai.getKey(), ai);
		mImported.put(ai.getKey(), ai);

		if (ai.getVersion() >= 2) {
			var classClass = new ClassDeclarationInstruction(new Token("Class"), 0, ai, true, this, Type.CLASS).notInstantiable();
			classClass.addField(wordCompiler, new Token("name"), Type.STRING, null, AccessLevel.PUBLIC, true);
			classClass.addField(wordCompiler, new Token("super"), Type.CLASS, null, AccessLevel.PUBLIC, true);
			classClass.addField(wordCompiler, new Token("fields"), Type.ARRAY_STRING, null, AccessLevel.PUBLIC, true);
			classClass.addField(wordCompiler, new Token("staticFields"), Type.ARRAY_STRING, null, AccessLevel.PUBLIC, true);
			classClass.addField(wordCompiler, new Token("methods"), Type.ARRAY_STRING, null, AccessLevel.PUBLIC, true);
			classClass.addField(wordCompiler, new Token("staticMethods"), Type.ARRAY_STRING, null, AccessLevel.PUBLIC, true);
			addClass(classClass);
		}

		if (ai.getVersion() >= 3) {

			// MIROIR COMPILE des classes internes (typage). Toute classe/constante déclarée
			// ici DOIT l'être aussi côté runtime (AI.java) et vice-versa, sinon le code
			// généré (getField, new XxxLeekValue...) ne résout pas. Constantes Math = source
			// unique LeekConstants.MATH_NAMESPACE.
			var valueClass = new ClassDeclarationInstruction(new Token("Value"), 0, ai, true, this, Type.ANY).notInstantiable();
			valueClass.addField(wordCompiler, new Token("class"), Type.CLASS, null, AccessLevel.PUBLIC, true);
			addClass(valueClass);

			addClass(new ClassDeclarationInstruction(new Token("Null"), 0, ai, true, this, Type.NULL));
			addClass(new ClassDeclarationInstruction(new Token("Boolean"), 0, ai, true, this, Type.BOOL));

			var integerClass = new ClassDeclarationInstruction(new Token("Integer"), 0, ai, true, this, Type.INT);
			integerClass.addStaticField(wordCompiler, new Token("MIN_VALUE"), Type.INT, new LeekNumber(new Token(""), 0, Long.MIN_VALUE, Type.INT), AccessLevel.PUBLIC, true);
			integerClass.addStaticField(wordCompiler, new Token("MAX_VALUE"), Type.INT, new LeekNumber(new Token(""), 0, Long.MAX_VALUE, Type.INT), AccessLevel.PUBLIC, true);
			addClass(integerClass);

			var realClass = new ClassDeclarationInstruction(new Token("Real"), 0, ai, true, this, Type.REAL);
			realClass.addStaticField(wordCompiler, new Token("MIN_VALUE"), Type.REAL, new LeekNumber(new Token(""), Double.MIN_VALUE, 0, Type.REAL), AccessLevel.PUBLIC, true);
			realClass.addStaticField(wordCompiler, new Token("MAX_VALUE"), Type.REAL, new LeekNumber(new Token(""), Double.MAX_VALUE, 0, Type.REAL), AccessLevel.PUBLIC, true);
			addClass(realClass);

			addClass(new ClassDeclarationInstruction(new Token("BigInteger"), 0, ai, true, this, Type.BIG_INT));

			addClass(new ClassDeclarationInstruction(new Token("Number"), 0, ai, true, this, Type.INT_OR_REAL));
			addClass(new ClassDeclarationInstruction(new Token("Array"), 0, ai, true, this, Type.ARRAY, Type.EMPTY_ARRAY));
			if (ai.getVersion() >= 4) {
				addClass(new ClassDeclarationInstruction(new Token("Map"), 0, ai, true, this, Type.MAP, Type.EMPTY_MAP));
			}
			addClass(new ClassDeclarationInstruction(new Token("Interval"), 0, ai, true, this, Type.INTERVAL, Type.EMPTY_INTERVAL));
			addClass(new ClassDeclarationInstruction(new Token("Set"), 0, ai, true, this, Type.SET, Type.EMPTY_SET));
			addClass(new ClassDeclarationInstruction(new Token("String"), 0, ai, true, this, Type.STRING));
			var objectClass = new ClassDeclarationInstruction(new Token("Object"), 0, ai, true, this, Type.OBJECT);
			objectClass.addMethod(wordCompiler, new Token("keys"), new ClassMethodBlock(objectClass, false, false, wordCompiler.getCurrentBlock(), this, new Token("keys"), Type.ARRAY), AccessLevel.PUBLIC);
			addClass(objectClass);
			addClass(new ClassDeclarationInstruction(new Token("Function"), 0, ai, true, this, Type.FUNCTION).notInstantiable());
			addClass(new ClassDeclarationInstruction(new Token("JSON"), 0, ai, true, this).notInstantiable());
			addClass(new ClassDeclarationInstruction(new Token("System"), 0, ai, true, this).notInstantiable());

			// v5 (pilier 2, stdlib objet) : namespace `Math` regroupant les fonctions
			// mathématiques (`Math.sqrt(x)`, `Math.abs(x)`, `Math.rand()`...). Forme
			// canonique remplaçant les formes libres `sqrt(x)`/`abs(x)`. Pur namespace
			// (pas de type valeur), comme JSON/System. Gardé v>=5 pour ne pas réserver
			// le nom `Math` dans les versions antérieures.
			if (ai.getVersion() >= 5) {
				var mathClass = new ClassDeclarationInstruction(new Token("Math"), 0, ai, true, this).notInstantiable();
				// Constantes mathématiques en accès de champ. Source UNIQUE
				// LeekConstants.MATH_NAMESPACE, partagée avec le runtime (AI) : on ne peut
				// pas oublier/désynchroniser un côté.
				for (var c : leekscript.runner.LeekConstants.MATH_NAMESPACE) {
					mathClass.addStaticField(wordCompiler, new Token(c.name()), c.getType(), new LeekNumber(new Token(""), c.getValue(), 0, c.getType()), AccessLevel.PUBLIC, true);
				}
				addClass(mathClass);
			}
		}
	}

	@Override
	public int getCount() {
		return mCounter++;
	}

	public void addRedefinedFunction(String function) {
		mRedefinedFunctions.add(function);
	}

	// v5 : le programme déclare-t-il une enum ? Sinon l'analyse saute tout ce qui les concerne
	private boolean mHasEnums = false;

	public void setHasEnums() {
		mHasEnums = true;
	}

	public boolean hasEnums() {
		return mHasEnums;
	}

	public boolean hasRedefinedFunctions() {
		return !mRedefinedFunctions.isEmpty();
	}

	public boolean isRedefinedFunction(String function) {
		// isEmpty fast path : pour la plupart des IAs aucune fonction n'est redéfinie
		// (LeekExpression.preAnalyze.line 1068, uniquement déclenché par
		// `assign à une SYSTEM_FUNCTION/FUNCTION`). Le contains() était dans le top
		// 30 du JFR sur Quantum alors que Quantum n'a aucune redef.
		return !mRedefinedFunctions.isEmpty() && mRedefinedFunctions.contains(function);
	}

	public void addInstruction() {
		mCountInstruction++;
	}

	public int getInstructionsCount() {
		return mCountInstruction;
	}

	public int getMinLevel() {
		return mMinLevel;
	}

	public void setMinLevel(int min_level) {
		this.mMinLevel = min_level;
	}

	/** Le fichier `path` vu du dossier de `ai`. Un extrait (console, `exec`) n'a pas de dossier, donc rien à inclure. */
	private static AIFile resolveFrom(AIFile ai, String path) throws FileNotFoundException {
		var folder = ai.getFolder();
		if (folder == null) throw new FileNotFoundException(path);
		return folder.resolve(path);
	}

	/**
	 * Cœur partagé d'include() (v≤4) et import (v5) : résout le fichier, déduplique,
	 * compile le child avec son propre WordCompiler, propage les erreurs sur l'AIFile
	 * appelant. Retourne l'AIFile résolu (même déjà dédupliqué) ou null si introuvable.
	 *
	 * @param dedup déduplication propre à la passe/au mode, par AIFile.getKey() (le cache du
	 *        FileSystem peut recréer l'AIFile d'un même fichier)
	 * @param moduleProvider fournit/crée le Module v5 posé sur le child (null pour
	 *        include = fusion à plat dans le module principal)
	 * @param firstPass true = firstPass (+ clearErrors), false = secondPass
	 */
	private AIFile compileChild(WordCompiler compiler, String path, Map<String, AIFile> dedup,
			java.util.function.Function<AIFile, Module> moduleProvider, boolean firstPass) throws LeekCompilerException {
		AIFile ai;
		try {
			ai = resolveFrom(mCompiler.getCurrentAI(), path);
		} catch (FileNotFoundException e) {
			return null;
		}
		return compileChild(compiler, ai, dedup, moduleProvider, firstPass);
	}

	private AIFile compileChild(WordCompiler compiler, AIFile ai, Map<String, AIFile> dedup,
			java.util.function.Function<AIFile, Module> moduleProvider, boolean firstPass) throws LeekCompilerException {
		var key = ai.getKey();
		if (dedup.containsKey(key)) return ai;
		// Hack dégueu à retirer, crash du daemon dans un cas précis d'include/import infini
		if (dedup.size() > 500) {
			throw new LeekCompilerException(compiler.getTokenStream().get(), Error.UNKNOWN_ERROR);
		}
		if (firstPass) ai.clearErrors(); // includeAI/importModule (secondPass) ne clear pas
		// Seules les erreurs de cette passe remontent au parent : celles de la première passe y
		// sont déjà, et le parent les recopie lui-même plus haut. Recopier toute la liste à chaque
		// passe multipliait une erreur de première passe par la profondeur de son fichier.
		int errorsBefore = ai.getErrors().size();
		dedup.put(key, ai);
		var previousAI = mCompiler.getCurrentAI();
		mCompiler.setCurrentAI(ai);
		WordCompiler newCompiler = new WordCompiler(ai, compiler.getVersion(), PragmaParser.readVersion(ai), compiler.getOptions());
		newCompiler.setMainBlock(this);
		if (moduleProvider != null) newCompiler.setModule(moduleProvider.apply(ai));
		try {
			if (firstPass) newCompiler.firstPass(); else newCompiler.secondPass();
		} catch (LeekCompilerException e) {
			recordIncludeError(ai, e);
		}
		var errors = ai.getErrors();
		compiler.getAI().getErrors().addAll(errors.subList(errorsBefore, errors.size()));
		mCompiler.setCurrentAI(previousAI);
		return ai;
	}

	private record PendingImport(WordCompiler compiler, Module importer, Module source, Token name, boolean reexport) {}
	private final List<PendingImport> mPendingImports = new ArrayList<>();

	public void addPendingImport(WordCompiler compiler, Module importer, Module source, Token name, boolean reexport) {
		mPendingImports.add(new PendingImport(compiler, importer, source, name, reexport));
	}

	// Les noms écrits dans les `import { … }` du programme, avec le module qui les importe
	private record ImportName(Module importer, Token name) {}
	private final List<ImportName> mImportNames = new ArrayList<>();

	// Les jetons lus pour chaque fichier du programme. Plusieurs flux pour un fichier : il a changé
	// entre deux passes, l'analyse n'est celle d'aucun d'eux.
	private final Map<AIFile, List<LexicalParserTokenStream>> mReadTokens = new IdentityHashMap<>();
	// Un fichier inclus ou importé coupé en route (temps écoulé, trop d'erreurs) : son erreur est
	// rattrapée pour que le programme continue, mais ses jetons ne sont pas analysés jusqu'au bout.
	private boolean mInterrupted = false;

	/**
	 * Le programme lit `tokens` : il va y poser ses propres expressions, ce ne sont plus celles d'une
	 * analyse de l'éditeur allée au bout (cf LexicalParserTokenStream.Analysis) tant que finishAnalysis
	 * ne les marque pas. Une analyse coupée le reste : ces jetons-là la couperaient encore.
	 */
	public void recordTokens(AIFile file, LexicalParserTokenStream tokens) {
		tokens.unsetAnalyzed();
		var read = mReadTokens.computeIfAbsent(file, f -> new ArrayList<>(1));
		if (!read.contains(tokens)) read.add(tokens);
	}

	/**
	 * Fin d'une analyse de l'éditeur. Coupée (`cut`, ou un fichier du programme coupé en route) : tous
	 * les jetons lus sont marqués CUT. Allée au bout (`completed`) : ANALYZED pour les fichiers lus d'un
	 * seul flux. Sinon (exception inattendue) : rien. Les flux lus ne sont plus retenus ensuite.
	 */
	public void finishAnalysis(boolean completed, boolean cut) {
		for (var read : mReadTokens.values()) {
			if (cut || mInterrupted) {
				for (var tokens : read) tokens.setAnalysis(LexicalParserTokenStream.Analysis.CUT);
			} else if (completed && read.size() == 1) {
				read.get(0).setAnalysis(LexicalParserTokenStream.Analysis.ANALYZED);
			}
		}
		mReadTokens.clear();
	}

	/**
	 * Délie de l'AST de ce programme les jetons qu'il a lus (cf LexicalParserTokenStream.clearAnalysis)
	 * et les retire de leurs fichiers s'ils les portent encore : une compilation suivante relexe.
	 */
	public void releaseReadTokens() {
		for (var entry : mReadTokens.entrySet()) {
			for (var tokens : entry.getValue()) {
				tokens.clearAnalysis();
				entry.getKey().clearTokenStream(tokens);
			}
		}
	}

	public void addImportName(Module importer, Token name) {
		mImportNames.add(new ImportName(importer, name));
	}

	/**
	 * Lie chaque nom d'import à ce qu'il importe, une fois tout le programme déclaré (cf
	 * LeekVariable.importName). Un nom que son module n'a pas pu importer reste sans lien.
	 */
	public void linkImportNames() {
		for (var imported : mImportNames) {
			var name = imported.name().getWord();
			var importer = imported.importer();
			LeekVariable target = null;
			if (importer.getImportedFunctionSource(name) != null) {
				var function = getUserFunction(name, importer);
				if (function != null) target = function.getVariable();
			} else if (importer.getImportedClassSource(name) != null) {
				var clazz = getDefinedClass(name, importer);
				if (clazz != null) target = clazz.getVariable();
			} else if (importer.getImportedVarSource(name) != null) {
				target = getGlobal(name, importer);
			}
			if (target != null) LeekVariable.importName(imported.name(), target);
		}
		mImportNames.clear();
	}

	/**
	 * Lie les noms importés d'un module qui n'avait pas fini sa première passe (cycle), une fois
	 * toutes les premières passes faites : tous les exports sont alors connus.
	 */
	public void resolvePendingImports() throws LeekCompilerException {
		// Un ré-export lié ici peut en débloquer un autre (chaîne dans un cycle) : on recommence
		// tant qu'une liaison progresse.
		boolean progress = true;
		while (progress) {
			progress = false;
			for (var iterator = mPendingImports.iterator(); iterator.hasNext();) {
				var pending = iterator.next();
				if (pending.importer().bindImport(pending.name().getWord(), pending.source(), pending.reexport())) {
					iterator.remove();
					progress = true;
				}
			}
		}
		// Les erreurs d'un module sont recopiées sur l'entrée à la fin de sa passe : déjà fait
		var entry = mMainModule.getFile();
		for (var pending : mPendingImports) {
			var name = pending.name().getWord();
			var error = new AnalyzeError(pending.name(), AnalyzeErrorLevel.ERROR, Error.SYMBOL_NOT_EXPORTED, new String[] { name });
			pending.compiler().addError(error);
			if (pending.compiler().getAI() != entry) entry.getErrors().add(error);
		}
		mPendingImports.clear();
	}

	// Packages v5 (cf Package), par dossier : lus une fois par compilation. Un dossier sans
	// `package.leek` prend le package de son parent, le programme au bout.
	private final Map<String, Package> mPackages = new HashMap<>();

	private Package mProgramPackage;

	public Package programPackage() {
		if (mProgramPackage == null) mProgramPackage = Package.read(null, mMainModule.getFile());
		return mProgramPackage;
	}

	public Package packageOf(AIFile file) {
		var found = Package.nearest(file.getFolder(), mPackages);
		return found != null ? found : programPackage();
	}



	/** Racine (`package.leek`) de la dépendance `dependency` de `from`, null si absente. */
	private AIFile dependencyRoot(Package from, Package.Dependency dependency) {
		return from.dependencyRoot(dependency, mMainModule.getFile().getFolder());
	}


	/**
	 * Fichier visé par `import … from "path"` depuis le module en cours : `"@nom"` désigne la racine
	 * d'un package déclaré par `depends`, un chemin relatif ne sort pas du package de l'importeur.
	 * Null (erreur signalée) si l'import est refusé ou introuvable.
	 */
	public AIFile resolveImport(WordCompiler compiler, Token pathToken, String path) throws LeekCompilerException {
		var file = resolveImportUncached(compiler, pathToken, path);
		if (file != null) mResolvedImports.put(importKey(compiler, path), file);
		return file;
	}

	/** Fichier résolu au firstPass pour cet import, null s'il a été refusé. */
	public AIFile resolvedImport(WordCompiler compiler, String path) {
		return mResolvedImports.get(importKey(compiler, path));
	}

	private static String importKey(WordCompiler compiler, String path) {
		return compiler.getAI().getKey() + "\n" + path;
	}

	private final Map<String, AIFile> mResolvedImports = new HashMap<>();

	private AIFile resolveImportUncached(WordCompiler compiler, Token pathToken, String path) throws LeekCompilerException {
		var from = packageOf(compiler.getAI());
		if (path.startsWith("@")) {
			var alias = path.substring(1);
			// Seule l'API d'un package (sa racine) s'importe : pas de `"@nom/fichier"`
			if (alias.contains("/")) {
				compiler.addError(new AnalyzeError(pathToken, AnalyzeErrorLevel.ERROR, Error.PACKAGE_PATH_CROSSES_BOUNDARY, new String[] { path }));
				return null;
			}
			var dependency = from.dependencyFor(alias, compiler.getAI().getFolder(), from.equals(mTestedPackage));
			if (dependency == null) {
				// Une dépendance de test, mais pas depuis la compilation des tests du package (dossier
				// `test/`, mode test) : elle existe, seulement pas ici
				var error = from.getTestDepends().containsKey(alias) ? Error.TEST_DEPENDENCY_OUTSIDE_TESTS : Error.PACKAGE_NOT_DECLARED;
				compiler.addError(new AnalyzeError(pathToken, AnalyzeErrorLevel.ERROR, error, new String[] { alias }));
				return null;
			}
			var root = dependencyRoot(from, dependency);
			if (root == null) {
				compiler.addError(new AnalyzeError(pathToken, AnalyzeErrorLevel.ERROR, Error.PACKAGE_NOT_FOUND, new String[] { alias, dependency.path() }));
			}
			return root;
		}
		AIFile target;
		try {
			target = resolveFrom(compiler.getAI(), path);
		} catch (FileNotFoundException e) {
			compiler.addError(new AnalyzeError(pathToken, AnalyzeErrorLevel.ERROR, Error.AI_NOT_EXISTING, new String[] { path }));
			return null;
		}
		var to = packageOf(target);
		if (!to.equals(from)) {
			var name = to.getName() != null ? to.getName().getWord() : path;
			compiler.addError(new AnalyzeError(pathToken, AnalyzeErrorLevel.ERROR, Error.PACKAGE_PATH_CROSSES_BOUNDARY, new String[] { path, name }));
			return null;
		}
		return target;
	}

	/**
	 * Graphe des `depends` depuis le package de l'entrée, avant toute compilation : dépendance
	 * introuvable, nom qui ne correspond pas, cycle (interdit entre packages). Les `depends test`
	 * n'en font pas partie, sauf ceux du package dont on compile les tests, suivis après tout le
	 * graphe de prod (cf checkDependency pour leurs cycles).
	 */
	public void checkPackages(WordCompiler compiler) throws LeekCompilerException {
		var start = packageOf(mMainModule.getFile());
		var done = new java.util.HashSet<Package>();
		done.add(start);
		var path = new ArrayList<Package>();
		path.add(start);
		for (var dependency : start.getDepends().values()) checkDependency(compiler, start, dependency, path, done, false);
		// mTestedPackage : null, ou le package de l'entrée (start)
		if (mTestedPackage != null) {
			for (var dependency : start.getTestDepends().values()) checkDependency(compiler, start, dependency, path, done, true);
		}
	}

	/**
	 * La dépendance `dependency` de `from` (le dernier de `path`), puis ses propres dépendances.
	 * `testEdge` : sous une arête de test du package testé (premier de `path`). Ce sont ses tests
	 * qui en dépendent, pas lui : y revenir par un autre package ne ferme pas de cycle (`fixtures →
	 * scoring` pour un test de `scoring` qui dépend de `fixtures`), une dépendance de test vers
	 * lui-même en ferme un.
	 */
	private void checkDependency(WordCompiler compiler, Package from, Package.Dependency dependency, List<Package> path, java.util.Set<Package> done, boolean testEdge) throws LeekCompilerException {
		var root = dependencyRoot(from, dependency);
		if (root == null) {
			compiler.addError(new AnalyzeError(dependency.alias().getLocation(), AnalyzeErrorLevel.ERROR, Error.PACKAGE_NOT_FOUND, new String[] { dependency.alias().getWord(), dependency.path() }));
			return;
		}
		var target = packageOf(root);
		var name = target.getName();
		if (name == null || !name.getWord().equals(dependency.alias().getWord())) {
			compiler.addError(new AnalyzeError(dependency.alias().getLocation(), AnalyzeErrorLevel.ERROR, Error.PACKAGE_NAME_MISMATCH, new String[] { dependency.alias().getWord(), name == null ? "" : name.getWord() }));
			return;
		}
		int index = path.indexOf(target);
		if (index == 0 && testEdge && path.size() > 1) return;
		if (index >= 0) {
			var chain = new StringBuilder();
			for (var p : path.subList(index, path.size())) chain.append(p.getName().getWord()).append(" → ");
			chain.append(name.getWord());
			compiler.addError(new AnalyzeError(dependency.alias().getLocation(), AnalyzeErrorLevel.ERROR, Error.PACKAGE_CYCLE, new String[] { chain.toString() }));
			return;
		}
		if (!done.add(target)) return;
		path.add(target);
		for (var next : target.getDepends().values()) checkDependency(compiler, target, next, path, done, testEdge);
		path.remove(path.size() - 1);
	}

	/**
	 * L'API d'un package (ce qu'exporte son package.leek, ré-exports compris) est entièrement
	 * typée : on compile un appelant sans lire les corps. Paramètres et retours des fonctions et
	 * méthodes publiques, champs publics, variables exportées.
	 */
	public void checkPackageApis(WordCompiler compiler) throws LeekCompilerException {
		for (var module : mModules.values()) {
			if (!Package.isRootFile(module.getFile())) continue;
			for (var name : module.getExportedFunctions()) {
				// Toutes les surcharges : getUserFunction ne rend que la première
				var overloads = getOverloads(module.functionOrigin(name).prefix() + name);
				if (overloads != null) {
					for (var function : overloads) checkTypedSignature(compiler, name, function);
				} else {
					var function = getUserFunction(name, module);
					if (function != null) checkTypedSignature(compiler, name, function);
				}
			}
			for (var name : module.getExportedClasses()) {
				var clazz = getDefinedClass(name, module);
				if (clazz != null) checkTypedClass(compiler, clazz);
			}
			for (var name : module.getExportedVars()) {
				var origin = module.varOrigin(name);
				for (var declaration : mGlobalesDeclarations) {
					if (declaration.getModule() == origin && declaration.getName().equals(name) && !declaration.isTyped()) {
						untyped(compiler, declaration.getNameToken().getLocation(), name, "type");
					}
				}
			}
		}
	}

	private void checkTypedClass(WordCompiler compiler, ClassDeclarationInstruction clazz) throws LeekCompilerException {
		var name = clazz.getName();
		for (var fields : List.of(clazz.getFields(), clazz.getStaticFields())) {
			for (var field : fields.entrySet()) {
				if (field.getValue().level == AccessLevel.PUBLIC && !field.getValue().typed) {
					untyped(compiler, clazz.getLocation(), name + "." + field.getKey(), "type");
				}
			}
		}
		for (var constructor : clazz.getConstructors().values()) {
			if (constructor.level == AccessLevel.PUBLIC && constructor.block != null) checkTypedMethod(compiler, name, constructor.block);
		}
		for (var methods : List.of(clazz.getMethods(), clazz.getStaticMethods())) {
			for (var overloads : methods.entrySet()) {
				for (var method : overloads.getValue().values()) {
					if (method.level == AccessLevel.PUBLIC) checkTypedMethod(compiler, name + "." + overloads.getKey(), method.block);
				}
			}
		}
	}

	private void checkTypedMethod(WordCompiler compiler, String name, ClassMethodBlock method) throws LeekCompilerException {
		for (int i = 0; i < method.countParameters(); i++) {
			if (!method.isParameterTyped(i)) untyped(compiler, method.getLocation(), name, method.getParameterName(i));
		}
		if (!method.isConstructor() && !method.isReturnTypeWritten()) untyped(compiler, method.getLocation(), name, "->");
	}

	private void checkTypedSignature(WordCompiler compiler, String name, FunctionBlock function) throws LeekCompilerException {
		for (int i = 0; i < function.countParameters(); i++) {
			if (!function.isParameterTyped(i)) untyped(compiler, function.getLocation(), name, function.getParameterName(i));
		}
		if (!function.isReturnTypeWritten()) untyped(compiler, function.getLocation(), name, "->");
	}

	private void untyped(WordCompiler compiler, Location location, String name, String part) throws LeekCompilerException {
		compiler.addError(new AnalyzeError(location, AnalyzeErrorLevel.ERROR, Error.PACKAGE_EXPORT_UNTYPED, new String[] { name, part }));
	}

	public boolean includeAIFirstPass(WordCompiler compiler, String path) throws LeekCompilerException {
		return compileChild(compiler, path, mIncludedFirstPass, null, true) != null;
	}

	// On absorbe l'exception pour que les autres includes soient parsés, mais on
	// la matérialise sur l'AIFile : sinon l'erreur est invisible côté utilisateur
	// (ex: doublon de fonction → on ne voyait que l'UNKNOWN_FUNCTION trompeur en
	// aval, jamais le FUNCTION_NAME_UNAVAILABLE qui pointe la vraie cause).
	private void recordIncludeError(AIFile ai, LeekCompilerException e) {
		if (e.isInterruption()) mInterrupted = true;
		ai.getErrors().add(new AnalyzeError(e.getLocation(), AnalyzeErrorLevel.ERROR,
				e.getError(), e.getParameters()));
	}

	public boolean includeAI(WordCompiler compiler, String path) throws LeekCompilerException {
		return compileChild(compiler, path, mIncluded, null, false) != null;
	}

	/**
	 * Compile (firstPass) un module importé et retourne son {@link Module}. Miroir
	 * de {@link #includeAIFirstPass}, mais le module garde ses symboles privés :
	 * le child WordCompiler reçoit son propre Module (préfixe collision-proof), au
	 * lieu de fusionner à plat dans le module principal. Retourne null si le fichier
	 * est introuvable. v5 modules, phase 3b.
	 */
	public Module importModuleFirstPass(WordCompiler compiler, AIFile file) throws LeekCompilerException {
		compileChild(compiler, file, mImportedFirstPass, this::getOrCreateModule, true);
		return getOrCreateModule(file);
	}

	/** secondPass d'un module importé. Miroir de {@link #includeAI}. */
	public Module importModule(WordCompiler compiler, AIFile file) throws LeekCompilerException {
		var module = getOrCreateModule(file);
		if (mImported.containsKey(file.getKey())) return module;
		// Le code de haut niveau du module s'ajoute aux instructions du bloc principal :
		// ces marqueurs l'analysent dans son module, avec ses propres locales
		var opening = ModuleScopeInstruction.open(module, compiler.getTokenStream().get().getLocation());
		mHasModules = true;
		addInstruction(compiler, opening);
		compileChild(compiler, file, mImported, this::getOrCreateModule, false);
		addInstruction(compiler, opening.close());
		return module;
	}

	// Instructions du fichier d'entrée, et corps de chaque module importé (cf splitModules). Null
	// avant prepareEmission, ou sans module importé.
	private List<LeekInstruction> mEntryInstructions;
	private Map<ModuleScopeInstruction, List<LeekInstruction>> mModuleBodies;

	/**
	 * Sépare le code de haut niveau des modules importés de celui du fichier d'entrée. Les
	 * marqueurs s'emboîtent comme les imports : chaque module reçoit les instructions posées
	 * entre les siens, et là où il était importé ne reste que son marqueur d'ouverture, qui
	 * s'écrit comme l'appel de sa méthode.
	 */
	private void splitModules() {
		mEntryInstructions = new ArrayList<>();
		mModuleBodies = new LinkedHashMap<>();
		var enclosing = new ArrayList<List<LeekInstruction>>();
		var current = mEntryInstructions;
		for (var instruction : mInstructions) {
			if (!(instruction instanceof ModuleScopeInstruction scope)) {
				current.add(instruction);
			} else if (scope.isOpening()) {
				current.add(scope);
				enclosing.add(current);
				current = new ArrayList<>();
				mModuleBodies.put(scope, current);
			} else if (!enclosing.isEmpty()) {
				current = enclosing.remove(enclosing.size() - 1);
			}
		}
	}

	@Override
	protected List<LeekInstruction> getWrittenInstructions() {
		return mEntryInstructions != null ? mEntryInstructions : mInstructions;
	}

	/**
	 * Une méthode par module importé, pour son code de haut niveau. Écrit dans runIA à la place
	 * de l'import, ce code s'emboîtait à la profondeur des imports et tout le programme partageait
	 * les 64 Ko d'une seule méthode Java.
	 */
	private void writeModuleMethods(JavaWriter writer) {
		if (!mHasModules) return;
		for (var module : mModuleBodies.entrySet()) {
			var moduleWriter = writer.of(module.getKey().getModule());
			moduleWriter.addLine(moduleWriter.privateMember() + "void " + module.getKey().getMethodName() + "() throws LeekRunException {");
			for (var instruction : module.getValue()) {
				instruction.writeJavaCode(this, moduleWriter, false);
			}
			moduleWriter.addLine("}");
		}
	}

	/**
	 * Module de test compilé comme point d'entrée : la table de ses fonctions et méthodes statiques
	 * `@test`, `@before` et `@after` (JSON, dans l'ordre du fichier) et leur appel par indice. Le lanceur de tests n'a ainsi
	 * rien à savoir du nom Java d'une fonction.
	 */
	private boolean isTestModule() {
		return mMainModule != null && mMainModule.getFile().isTestModule();
	}

	/**
	 * Une entrée de la table des tests : son nom affiché, la méthode Java qui l'appelle (`f_x` d'une
	 * fonction, `u_X_m_0` d'une méthode statique, sans paramètre), son type de retour et sa déclaration.
	 */
	private record TestRow(String name, String method, Type returnType, TestEntry entry) {}

	/** Les fonctions de premier niveau puis les méthodes statiques du module, dans l'ordre du fichier. */
	private List<TestRow> testRows() {
		var rows = new ArrayList<TestRow>();
		for (var function : mFunctions.values()) {
			if (function.isTestEntry() && !function.isVariant() && (function.getModule() == null || function.getModule() == mMainModule)) {
				rows.add(new TestRow(function.getName(), "f_" + function.getInternalName(), function.getType().returnType(), function));
			}
		}
		for (var clazz : mUserClassesList) {
			if (clazz.internal || !(clazz.getModule() == null || clazz.getModule() == mMainModule)) continue;
			for (var method : clazz.getStaticMethods().entrySet()) {
				var version = method.getValue().get(0); // sans paramètre, seule forme admise
				if (version != null && version.block.isTestEntry()) {
					rows.add(new TestRow(clazz.getName() + "." + method.getKey(), "u_" + clazz.getStaticMethodName(method.getKey(), 0), version.block.getType().returnType(), version.block));
				}
			}
		}
		rows.sort(Comparator.comparingInt((TestRow r) -> r.entry().getLocation().getStartLine()).thenComparing(TestRow::name));
		return rows;
	}

	private void writeTestTable(JavaWriter writer) {
		if (!isTestModule()) return;
		var rows = testRows();
		writer.addLine("public String getTestTable() { return " + LeekFileContent.javaString(testTable(rows)) + "; }");
		writer.addLine("public void callTestFunction(int index) throws LeekRunException {");
		writer.addLine("switch (index) {");
		for (int i = 0; i < rows.size(); i++) {
			writer.addLine("case " + i + ": " + rows.get(i).method() + "(); break;");
		}
		writer.addLine("}");
		writer.addLine("}");
	}

	/** La table des tests, en JSON : ce que le lanceur lit de chaque entrée. */
	private static String testTable(List<TestRow> rows) {
		var table = Json.createArray();
		for (var row : rows) {
			var entry = row.entry();
			var node = table.addObject();
			node.put("name", row.name());
			node.put("line", entry.getLocation().getStartLine());
			// La première de TEST_ENTRIES que porte l'entrée (test, bench, before, after) : son genre, et ses options
			var kind = Annotation.TEST_ENTRIES.stream().filter(entry::hasAnnotation).findFirst().get();
			node.put("kind", kind.name().toLowerCase());
			if (entry.hasAnnotation(Annotation.SKIP)) node.put("skip", entry.getAnnotationArgs(Annotation.SKIP).text());
			if (entry.hasAnnotation(Annotation.FAILS)) node.put("fails", entry.getAnnotationArgs(Annotation.FAILS).text());
			// Options du test ou du bench (`@test(ops: …, scenario: "…")`, `@bench(tolerance: …)`), telles
			// qu'écrites : le lanceur les interprète
			var options = entry.getAnnotationArgs(kind).named();
			if (!options.isEmpty()) {
				var optionsNode = node.putObject("options");
				for (var option : options.entrySet()) optionsNode.putPOJO(option.getKey(), option.getValue());
			}
		}
		// (javaString découpe une table qui dépasserait la taille d'une constante Java : un millier de tests)
		return table.toString();
	}

	/** writeTestTable pour le backend bytecode : la table, et `callTestFunction`, un switch sur l'indice. */
	private void writeTestTableBytecode(BytecodeWriter writer) {
		if (!isTestModule()) return;
		var rows = testRows();
		var table = testTable(rows);
		writer.writeMethod("getTestTable", java.lang.classfile.ClassFile.ACC_PUBLIC, java.util.List.of(), String.class, () -> {
			writer.emitReturn(BytecodeWriter.longString(table), String.class);
		});
		writer.writeMethod("callTestFunction", java.lang.classfile.ClassFile.ACC_PUBLIC, java.util.List.of(int.class), void.class, () -> {
			if (rows.isEmpty()) return;
			// Ligne sans position LeekScript : l'appel n'est pas une étape de la trace d'une erreur
			writer.noLine();
			var cb = writer.code();
			var end = writer.newLabel();
			var cases = new ArrayList<java.lang.classfile.instruction.SwitchCase>();
			for (int i = 0; i < rows.size(); i++) cases.add(java.lang.classfile.instruction.SwitchCase.of(i, writer.newLabel()));
			cb.iload(1);
			cb.tableswitch(0, rows.size() - 1, end, cases);
			for (int i = 0; i < rows.size(); i++) {
				var row = rows.get(i);
				writer.bind(cases.get(i).target());
				writer.emitStatement(new leekscript.compiler.bytecode.JExpr.Self(row.method(), java.util.List.of(), writer.primitiveClass(row.returnType()), java.util.List.of()));
				writer.goto_(end);
			}
			writer.bind(end);
		});
	}

	public boolean hasUserFunction(String name, boolean use_declarations) {
		return hasUserFunction(name, use_declarations, mMainModule);
	}

	public boolean hasUserFunction(String name, boolean use_declarations, Module module) {
		String key = (module == null) ? name : module.prefix() + name;
		if (mFunctions.containsKey(key)) {
			return true;
		}
		if (use_declarations && mUserFunctions.containsKey(key)) {
			return true;
		}
		if (module != null && module.getImportedFunctionSource(name) != null) {
			return true;
		}
		return false;
	}

	public Module getMainModule() {
		return mMainModule;
	}

	public Module getModule(AIFile file) {
		return mModules.get(file.getKey());
	}

	/** Crée (ou retourne) le Module associé à un fichier importé. */
	public Module getOrCreateModule(AIFile file) {
		var existing = mModules.get(file.getKey());
		if (existing != null) return existing;
		// L'empreinte fait 64 bits : deux modules d'un même programme ne se heurtent pas en pratique,
		// mais un heurt donnerait deux déclarations Java du même nom, alors on le départage.
		var tag = Module.tagOf(file);
		var base = tag;
		for (int n = 2; !mModuleTags.add(tag); n++) tag = base + "_" + n;
		var module = new Module(file, tag, false);
		var owner = packageOf(file);
		if (!owner.isProgram()) module.setPackage(owner.getRoot().getKeyHash());
		mModules.put(file.getKey(), module);
		return module;
	}

	public void addFunctionDeclaration(String name, int count_param) {
		mUserFunctions.put(name, count_param);
	}

	public void addGlobalDeclaration(LeekGlobalDeclarationInstruction declaration) {
		mGlobalesDeclarations.add(declaration);
	}

	public void addAnonymousFunction(AnonymousFunctionBlock block) {
		block.setId(mAnonymousId);
		mAnonymousFunctions.add(block);
		mAnonymousId++;
	}

	public FunctionBlock getUserFunction(String name) {
		return mFunctions.get(name);
	}

	/** Résolution module-aware : imports d'abord, puis fonctions propres du module
	 * (clé préfixée). Un module non-principal n'a PAS de fallback vers le namespace
	 * global plat (c'est ce qui rend ses voisins privés). */
	public FunctionBlock getUserFunction(String name, Module module) {
		if (module != null) {
			var src = module.getImportedFunctionSource(name);
			if (src != null) return mFunctions.get(src.functionOrigin(name).prefix() + name);
			var own = mFunctions.get(module.prefix() + name);
			if (own != null) return own;
			// Un module importé n'a PAS de fallback vers le namespace global (privacy).
			if (!module.isMain()) return null;
		}
		return mFunctions.get(name);
	}

	public void addGlobalVar(String internalName, leekscript.compiler.expression.LeekVariable variable) {
		mGlobalVars.put(internalName, variable);
	}

	/** Résolution module-aware d'une variable de niveau module : imports d'abord, puis
	 * champs propres du module (clé préfixée). Un module importé n'a PAS de fallback vers
	 * le namespace global plat (privacy). Retourne la backing LeekVariable ou null. */
	public leekscript.compiler.expression.LeekVariable getGlobal(String name, Module module) {
		if (module != null) {
			var src = module.getImportedVarSource(name);
			if (src != null) return mGlobalVars.get(src.varOrigin(name).prefix() + name);
			var own = mGlobalVars.get(module.prefix() + name);
			if (own != null) return own;
			if (!module.isMain()) return null;
		}
		return mGlobalVars.get(name);
	}

	@Override
	public boolean hasGlobal(String globale) {
		return mGlobales.contains(globale);
	}

	@Override
	public boolean hasDeclaredGlobal(String globale) {
		return mGlobales.contains(globale);
	}

	@Override
	public void addGlobal(String variable) {
		mGlobales.add(variable);
	}

	public void addFunction(FunctionBlock block) {
		block.setId(mFunctionId);
		mFunctionId++;
		// regroupement des surcharges par nom public. La 1ʳᵉ fonction d'un nom garde un suffixe
		// vide (nom interne inchangé) ; les suivantes reçoivent `$ov<n>` pour un nom Java unique.
		var set = mOverloadSets.get(block.publicInternalName());
		if (set == null) {
			set = new ArrayList<>();
			mOverloadSets.put(block.publicInternalName(), set);
		} else {
			block.setOverloadSuffix("$ov" + set.size());
		}
		set.add(block);
		mFunctions.put(block.getKey(), block);
	}

	/** Surcharges déclarées sous ce nom interne public (préfixe module + nom brut), ou null. */
	public ArrayList<FunctionBlock> getOverloads(String publicInternalName) {
		return mOverloadSets.get(publicInternalName);
	}

	/** Vrai si la fonction participe à un ensemble de surcharges (>1 fonction de même nom). */
	public boolean isOverloaded(FunctionBlock block) {
		var set = mOverloadSets.get(block.publicInternalName());
		return set != null && set.size() > 1;
	}

	@Override
	public String getCode() {
		String str = "";
		for (var instruction : mFunctions.values()) {
			str += instruction.getCode() + "\n";
		}
		for (var clazz : mUserClasses.values()) {
			if (clazz.internal) continue;
			str += clazz.getCode() + "\n";
		}
		return str + super.getCode();
	}

	/** Un fichier de `length` caractères tient-il, `total` étant déjà lus (compilation ou exécution) ? */
	public static boolean fileFits(int length, int total) {
		return length <= MAX_FILE_CONTENT && total + length <= MAX_FILE_CONTENTS;
	}

	/**
	 * Retient le contenu d'un fichier lu par une fonction à argument fichier, sous la même clé
	 * qu'un include (le chemin seul ne distingue pas deux fichiers homonymes partout). Rend le nom
	 * du champ statique qui le porte, ou null si le fichier, ou le total des fichiers lus, est trop gros.
	 */
	public String addFileContent(AIFile file) {
		var key = file.getKey();
		var field = mFileFields.get(key);
		if (field != null) return field;
		var content = file.getCode();
		if (!fileFits(content.length(), mFileContentsLength)) return null;
		field = "file_" + mFileContents.size();
		mFileFields.put(key, field);
		mFileIndexes.put(field, mFileContents.size());
		mFileContents.add(content);
		mFileContentsLength += content.length();
		return field;
	}

	/** Le contenu embarqué sous le champ `field` de la classe de l'IA (cf addFileContent). */
	public String getFileContent(String field) {
		return mFileContents.get(mFileIndexes.get(field));
	}

	private static void writeImports(JavaWriter writer) {
		writer.addLine("import leekscript.runner.*;");
		writer.addLine("import leekscript.runner.values.*;");
		writer.addLine("import leekscript.runner.classes.*;");
		writer.addLine("import leekscript.common.*;");
		if (LeekFunctions.getExtraFunctionsImport() != null) {
			writer.addLine("import " + LeekFunctions.getExtraFunctionsImport() + ";");
		}
	}

	/**
	 * v5 : une classe Java par module importé, à côté de celle de l'IA. Chacune a ses fonctions, ses
	 * globales, son code de haut niveau et ses classes, donc ses propres plafonds JVM (65 535
	 * constantes par classe). La classe de l'IA garde le fichier d'entrée, crée les modules, les
	 * câble entre eux et déroule l'initialisation des classes dans l'ordre du programme.
	 */
	private void openModuleClasses(JavaWriter writer, String AIClass) {
		if (!mHasModules) return;
		var modules = new ArrayList<Module>();
		for (var module : mModules.values()) {
			if (!module.isMain()) modules.add(module);
		}
		modules.sort(java.util.Comparator.comparing(Module::tag));
		for (var module : modules) {
			var moduleWriter = writer.addModule(module);
			writeImports(moduleWriter);
			// Les types internes d'AI (NativeObjectLeekValue…), hérités dans la classe d'une IA
			moduleWriter.addLine("import leekscript.runner.AI.*;");
			moduleWriter.addLine();
			var name = moduleWriter.getClassName();
			moduleWriter.addLine("public final class " + name + " extends AIModule {");
			// L'IA sous son type d'exécution, celui qu'attendent les fonctions de combat
			// (premier champ : les initialiseurs des suivants le lisent)
			moduleWriter.addLine("final " + AIClass + " ai = (" + AIClass + ") super.ai;");
			moduleWriter.addLine("public " + name + "(AI ai) throws LeekRunException { super(ai, \"" + module.tag() + "\"); }");
		}
	}

	/**
	 * Après l'analyse, ce que l'écriture du Java comme celle du bytecode lisent : le nom de la classe
	 * de l'IA, et en v5 le code de haut niveau de chaque module (splitModules) et le propriétaire Java
	 * de chaque classe utilisateur.
	 */
	public void prepareEmission(String className) {
		this.className = className;
		// v1 : l'analyse finie, les variables typées à Box privée se rangent sans Box (cf VarInference.unboxPrivateV1)
		if (varInference != null && getVersion() <= 1) varInference.unboxPrivateV1();
		if (!mHasModules) return;
		splitModules();
		// Le type Java d'une classe utilisateur se lit d'un module à l'autre : `<classe du module>.u_X`
		for (var clazz : mUserClassesList) {
			if (clazz.internal) continue;
			var owner = clazz.getModule();
			clazz.setJavaOwner(owner == null || owner.isMain() ? className : JavaWriter.moduleClassName(className, owner));
		}
	}

	public void writeJavaCode(JavaWriter writer, String className, String AIClass, Options options) {
		this.className = className;

		openModuleClasses(writer, AIClass);
		var moduleWriters = writer.getModuleWriters();

		writeImports(writer);
		writer.addLine();
		writer.addLine("public class " + className + " extends " + AIClass + " {");

		for (var moduleWriter : moduleWriters) {
			writer.addLine("final " + moduleWriter.getClassName() + " " + JavaWriter.moduleField(moduleWriter.getModule()) + " = new " + moduleWriter.getClassName() + "(this);");
		}

		// Classes
		for (var clazz : mUserClassesList) {
			if (clazz.internal) continue;
			clazz.declareJava(this, writer.of(clazz.getModule()));
		}

		for (int i = 0; i < mFileContents.size(); i++) {
			writer.addLine("private static final String file_" + i + " = " + LeekFileContent.javaString(mFileContents.get(i)) + ";");
		}

		// Constructor
		writer.addLine("public " + className + "() throws LeekRunException {");
		writer.addLine("super(" + mInstructions.size() + ", " + mCompiler.getCurrentAI().getVersion() + ");");
		for (var moduleWriter : moduleWriters) {
			writer.addLine(JavaWriter.moduleField(moduleWriter.getModule()) + ".$link();");
		}

		// Une méthode par classe : le constructeur seul dépassait les 64 Ko de bytecode d'une méthode
		// Java (CODE_TOO_LARGE) sur une IA à plusieurs centaines de classes et quelques milliers de méthodes.
		for (var clazz : mUserClassesList) {
			if (clazz.internal) continue;
			clazz.defineClass(this, writer);
		}
		writer.addLine("}");

		// Classes initialize functions
		for (var clazz : mUserClassesList) {
			if (clazz.internal) continue;
			var classWriter = writer.of(clazz.getModule());
			clazz.writeDefineClass(this, classWriter);
			clazz.writeCreateStaticFields(this, classWriter);
			clazz.writeInitializeStaticFields(this, classWriter);
		}

		// Static init
		writer.addLine("public void staticInit() throws LeekRunException {");

		// Create classes static fields
		for (var clazz : mUserClassesList) {
			if (clazz.internal) continue;
			clazz.createStaticFields(this, writer);
		}

		// Initialize classes fields
		for (var clazz : mUserClassesList) {
			if (clazz.internal) continue;
			clazz.initializeStaticFields(this, writer);
		}

		writer.addLine("}"); // Fin staticInit

		// Variables globales (nom de champ préfixé par module : getInternalName)
		for (var global : mGlobalesDeclarations) {
			var fieldName = global.getInternalName();
			var globalWriter = writer.of(global.getModule());
			var access = globalWriter.privateMember();
			if (getWordCompiler().getVersion() >= 2) {
				globalWriter.addLine(access + global.getType().getJavaPrimitiveName(getVersion()) + " g_" + fieldName + " = " + global.getType().getDefaultValue(globalWriter, getVersion()) + ";");
			} else {
				globalWriter.addLine(access + "Box<" + global.getType().getJavaName(getVersion()) + "> g_" + fieldName + " = new Box<" + global.getType().getJavaName(getVersion()) + ">(" + globalWriter.getAIThis() + ");");
			}
			// Garde d'init une-fois : seulement pour les champs persistants (global).
			// Un var top-level v5 (non persistant) est ré-initialisé chaque tour.
			if (global.isPersistent()) {
				globalWriter.addLine(access + "boolean g_init_" + fieldName + " = false;");
			}
		}
		// Fonctions redéfinies
		for (String redefined : mRedefinedFunctions) {
			writer.addCode("private Box rfunction_");
			writer.addCode(redefined);
			writer.addLine(";");
		}
		// Fonctions
		for (var instruction : writer.stableOrder(mFunctions.values(), FunctionBlock::getKey)) {
			instruction.writeJavaCode(this, writer.of(instruction.getModule()), false);
		}

		writeModuleMethods(writer);
		writeTestTable(writer);

		writer.addLine("public Object runIA(Session session) throws LeekRunException {");

		for (var clazz : mUserClassesList) {
			if (clazz.internal) continue;
			clazz.writeJavaCode(this, writer, false);
		}

		// Import des variables de la session
		if (options.session() != null) {
			// Reparente les valeurs de la session à l'AI courant pour que les ops
			// consommées par les accès aux collections (Map/Array/...) soient
			// comptabilisées sur cette exécution, pas sur l'AI qui les a créées.
			writer.addLine("session.rebindAll(this);");
			for (var variable : options.session().getVariables().keySet()) {
				var type = options.session().getType(variable);
				if (type == Type.ANY) {
					writer.addLine("var u_" + variable + " = session.getVariable(\"" + variable + "\");");
				} else {
					// Box typée, comme une variable capturée : `.get()` rend alors le type déclaré
					writer.addLine("@SuppressWarnings(\"unchecked\") var u_" + variable + " = (Box<" + type.getJavaName(getVersion()) + ">) (Box) session.getVariable(\"" + variable + "\");");
				}
			}
		}

		super.writeJavaCode(this, writer, false);

		writer.addLine("}");

		writer.writeErrorFunction(mCompiler, mAIName);
		printFunctionInformations(writer);

		if (mRedefinedFunctions.size() > 0) {
			writer.addCode("public void init() throws LeekRunException {\n");
			for (String redefined : mRedefinedFunctions) {
				FunctionBlock user_function = getUserFunction(redefined);
				writer.addCode("rfunction_");
				writer.addCode(redefined);
				writer.addCode(" = new Box(" + writer.getAIThis() + ", ");
				if (user_function != null) {
					user_function.compileAnonymousFunction(this, writer);
				} else {
					var system_function = LeekFunctions.getValue(redefined, writer.getOptions().useExtra(), getVersion());
					writer.generateAnonymousSystemFunction(system_function);
					writer.addCode(system_function.getStandardClass() + "_" + redefined);
				}
				writer.addLine(");");
			}
			writer.addCode("}");
		}

		closeClass(writer);
		for (var moduleWriter : moduleWriters) closeClass(moduleWriter);
	}


	/**
	 * Le programme pour le backend bytecode, s'il sait le traiter en entier : champs, fonctions,
	 * classes et runIA de la classe de l'IA, et en v5 la préparation des classes des modules
	 * importés (écrites ensuite par {@link #writeModulesBytecode}). Lève {@link leekscript.compiler.bytecode.Unsupported} sinon.
	 */
	public void writeBytecode(BytecodeWriter writer, Options options) {
		// (une reprise, cf BytecodeWriter.Retry, peut avoir interrompu l'écriture d'une classe)
		getWordCompiler().setCurrentClass(null);
		getWordCompiler().setCurrentBlock(null);
		var classes = bytecodeUserClasses();
		if (!classes.isEmpty() && getVersion() < 2) throw new Unsupported("classes v1");
		var modules = bytecodeModules();
		// Talons des classes générées (typage), puis l'écrivain de chaque classe de module
		if (!classes.isEmpty() || !modules.isEmpty()) {
			var specs = new ArrayList<leekscript.compiler.bytecode.ClassStubs.ClassSpec>();
			for (var clazz : classes) specs.add(clazz.bytecodeSpec(this, bytecodeClassName(clazz.getModule())));
			var moduleNames = new ArrayList<String>();
			for (var module : modules) moduleNames.add(bytecodeClassName(module));
			writer.setStubs(leekscript.compiler.bytecode.ClassStubs.build(className, writer.aiContext.members, moduleNames, specs, writer::runtimeType), specs);
		}
		if (!modules.isEmpty()) {
			for (var module : modules) {
				var name = bytecodeClassName(module);
				writer.addModule(module, java.lang.constant.ClassDesc.of(name), writer.typeNamed(name));
			}
			// Les fichiers d'abord : leur table, dans la classe de l'IA, s'écrit avant les lignes des modules
			for (var file : getBytecodeFiles()) writer.addFile(file);
			writer.declareModuleFields();
		}
		// Les champs de chaque classe racine, avant d'en écrire aucune : chacune lit ceux des autres
		declareBytecodeFields(writer, classes);
		for (String redefined : mRedefinedFunctions) writer.field(redefinedField(redefined), leekscript.runner.values.Box.class, java.lang.classfile.ClassFile.ACC_PRIVATE);
		for (var module : writer.getModuleWriters()) declareBytecodeFields(module, classes);
		java.util.function.BiFunction<FunctionBlock, BytecodeWriter, leekscript.compiler.bytecode.JExpr> functionValue = (function, w) -> function.bytecodeFunctionValue(this, w);
		// Les valeurs fonction du Java s'il est écrit, même celles que seul du code mort lit (javac les écrit)
		var javaValues = new ArrayList<>(mJavaFunctionValues.getOrDefault(null, List.of()));
		for (var module : writer.getModuleWriters()) javaValues.addAll(mJavaFunctionValues.getOrDefault(module.module, List.of()));
		// Les fonctions système en valeur, déclarées avant les ufunction_ comme dans le Java
		writer.predeclareSystemFunctionValues(mJavaSystemFunctionValues.getOrDefault(null, List.of()));
		for (var module : writer.getModuleWriters()) module.predeclareSystemFunctionValues(mJavaSystemFunctionValues.getOrDefault(module.module, List.of()));
		for (var function : javaValues) writer.functionValue(function, w -> functionValue.apply(function, w));
		for (var function : writer.getPredeclaredFunctionValues()) writer.functionValue(function, w -> functionValue.apply(function, w));

		writeRootClassesBytecode(writer, classes);
		// Le constructeur de l'IA câble ses modules, puis définit les classes de tout le programme
		for (var module : writer.getModuleWriters()) {
			writer.addConstructorStatement(new leekscript.compiler.bytecode.JExpr.Self(module.aiContext, "$link", java.util.List.of(), void.class, java.util.List.of()));
		}
		for (var clazz : classes) {
			writer.addConstructorStatement(writer.self(clazz.getModule(), "defineClass_" + clazz.getInternalName(), java.util.List.of(), void.class, java.util.List.of()));
		}
		if (!classes.isEmpty()) {
			writer.writeMethod("staticInit", java.lang.classfile.ClassFile.ACC_PUBLIC, java.util.List.of(), void.class, () -> {
				for (var clazz : classes) writer.emitStatement(writer.self(clazz.getModule(), "createStaticClass_" + clazz.getInternalName(), java.util.List.of(), void.class, java.util.List.of()));
				for (var clazz : classes) writer.emitStatement(writer.self(clazz.getModule(), "initClass_" + clazz.getInternalName(), java.util.List.of(), void.class, java.util.List.of()));
			});
		}
		writeRootFunctionsBytecode(writer);
		writeRedefinedFunctionsBytecode(writer);
		writeTestTableBytecode(writer);
		writer.writeMethod("runIA", java.lang.classfile.ClassFile.ACC_PUBLIC, java.util.List.of(leekscript.runner.Session.class), Object.class, () -> {
			writeSessionImportBytecode(writer);
			writeBlockBytecode(this, writer);
		});
	}

	/**
	 * v5 : la classe de chaque module importé, une fois celle de l'IA écrite. Elle étend AIModule et
	 * porte les fonctions, globales et classes du module, son code de haut niveau (`$run`) et le
	 * câblage des autres classes qu'elle lit (`$link`), comme openModuleClasses les écrit en Java.
	 */
	public void writeModulesBytecode(BytecodeWriter entry, Options options) {
		var classes = bytecodeUserClasses();
		for (var writer : entry.getModuleWriters()) {
			var module = writer.module;
			var desc = writer.aiContext.desc;
			var aiDesc = leekscript.compiler.bytecode.JTypes.desc(leekscript.runner.AI.class);
			var moduleDesc = leekscript.compiler.bytecode.JTypes.desc(leekscript.runner.AIModule.class);
			byte[] bytes = writer.classFile().build(desc, clb -> {
				clb.withFlags(java.lang.classfile.ClassFile.ACC_PUBLIC | java.lang.classfile.ClassFile.ACC_FINAL | java.lang.classfile.ClassFile.ACC_SUPER);
				clb.withSuperclass(moduleDesc);
				writer.setClassBuilder(clb);
				writeRootClassesBytecode(writer, classes);
				writeRootFunctionsBytecode(writer);
				// Son code de haut niveau (cf writeModuleMethods)
				var body = bytecodeModuleBody(module);
				writer.writeMethod("$run", writer.memberFlags(), java.util.List.of(), void.class, () -> writeInstructionsBytecode(this, writer, body));
				// `public AI_N_<module>(AI ai) { super(ai, "<module>"); <initialiseurs des champs> }`
				writer.writeMethod(java.lang.constant.ConstantDescs.INIT_NAME, java.lang.classfile.ClassFile.ACC_PUBLIC, java.util.List.of(leekscript.runner.AI.class), void.class, () -> {
					var cb = writer.code();
					cb.aload(0);
					cb.aload(1);
					cb.loadConstant(module.tag());
					cb.invokespecial(moduleDesc, java.lang.constant.ConstantDescs.INIT_NAME, java.lang.constant.MethodTypeDesc.of(java.lang.constant.ConstantDescs.CD_void, aiDesc, java.lang.constant.ConstantDescs.CD_String));
					writer.emitFieldInitializers();
				});
				writer.writeSharedFunctions();
				leekscript.compiler.bytecode.GenericFunctions.write(clb, writer);
				leekscript.compiler.bytecode.DispatchFunctions.write(clb, writer);
				leekscript.compiler.bytecode.DispatchFunctions.writeOverloads(clb, writer);
				leekscript.compiler.bytecode.DispatchFunctions.writeFields(clb, writer);
				writer.writeAccessors(clb);
				writer.writeLink();
				writer.writeStaticInit(clb);
				writer.finishClass(clb, desc);
			});
			writer.markBuilt();
			writer.addClass(desc, bytes);
		}
	}

	/** Le champ `Box rfunction_<nom>` d'une fonction redéfinie (le nom qu'écrit le Java). */
	public static String redefinedField(String name) {
		return "rfunction_" + name;
	}

	/** `init()` : la boîte de chaque fonction redéfinie, de la valeur fonction d'origine (comme le Java, v1-3 sans modules). */
	private void writeRedefinedFunctionsBytecode(leekscript.compiler.bytecode.BytecodeWriter writer) {
		if (mRedefinedFunctions.isEmpty()) return;
		writer.writeMethod("init", java.lang.classfile.ClassFile.ACC_PUBLIC, java.util.List.of(), void.class, () -> {
			for (String redefined : mRedefinedFunctions) {
				FunctionBlock user_function = getUserFunction(redefined);
				leekscript.compiler.bytecode.JExpr value = user_function != null ? user_function.bytecodeFunctionValue(this, writer)
					: new leekscript.compiler.bytecode.JExpr.Read(writer.systemFunctionValue(LeekFunctions.getValue(redefined, writer.options.useExtra(), getVersion())));
				writer.emitStatement(new leekscript.compiler.bytecode.JExpr.Assign(writer.field(redefinedField(redefined)), new leekscript.compiler.bytecode.JExpr.New(leekscript.runner.values.Box.class, java.util.List.of(writer.aiThis(), value))));
			}
		});
	}

	/** Les modules importés qui ont une classe Java, dans l'ordre de leurs classes (openModuleClasses). */
	private List<Module> bytecodeModules() {
		var modules = new ArrayList<Module>();
		if (!mHasModules) return modules;
		for (var module : mModules.values()) {
			if (!module.isMain()) modules.add(module);
		}
		modules.sort(java.util.Comparator.comparing(Module::tag));
		return modules;
	}

	/** Le nom de la classe Java qui porte les symboles de `module` (celle de l'IA pour le module principal). */
	private String bytecodeClassName(Module module) {
		return module == null || module.isMain() || !mHasModules ? className : JavaWriter.moduleClassName(className, module);
	}

	/** Les classes utilisateur du programme (hors classes internes du langage), dans leur ordre. */
	private List<ClassDeclarationInstruction> bytecodeUserClasses() {
		var classes = new ArrayList<ClassDeclarationInstruction>();
		for (var clazz : mUserClassesList) if (!clazz.internal) classes.add(clazz);
		return classes;
	}

	/** Les classes utilisateur de la classe racine de `writer` : leur classe interne, leurs membres dans la racine, leur définition. */
	private void writeRootClassesBytecode(BytecodeWriter writer, List<ClassDeclarationInstruction> classes) {
		var own = ownBytecodeClasses(writer, classes);
		for (var clazz : own) clazz.writeBytecodeClass(this, writer);
		for (var clazz : own) clazz.writeBytecodeMembers(this, writer);
		for (var clazz : own) {
			clazz.writeBytecodeDefine(this, writer);
			clazz.writeBytecodeStatics(this, writer);
		}
	}

	/** Les fonctions de la classe racine de `writer`. */
	private void writeRootFunctionsBytecode(BytecodeWriter writer) {
		// Avec des modules, dans l'ordre des clés (comme JavaWriter.stableOrder) : l'ordre d'une HashMap
		// tient à tout le programme, et la classe d'un package doit être la même pour chaque programme
		// qui l'importe (son empreinte la range dans le cache des packages)
		var functions = writer.isMultiClass() ? mFunctions.values().stream().sorted(java.util.Comparator.comparing(FunctionBlock::getKey)).toList() : mFunctions.values();
		for (var function : functions) {
			if (writer.writerOf(function.getModule()) == writer) function.writeBytecode(this, writer);
		}
	}

	/** Les classes utilisateur écrites dans la classe racine de `writer`. */
	private static List<ClassDeclarationInstruction> ownBytecodeClasses(BytecodeWriter writer, List<ClassDeclarationInstruction> classes) {
		var own = new ArrayList<ClassDeclarationInstruction>();
		for (var clazz : classes) if (writer.writerOf(clazz.getModule()) == writer) own.add(clazz);
		return own;
	}

	/** Les champs de la classe racine de `writer` : ceux de ses classes, puis ses globales (et leur garde d'initialisation). */
	private void declareBytecodeFields(BytecodeWriter writer, List<ClassDeclarationInstruction> classes) {
		var own = ownBytecodeClasses(writer, classes);
		for (var clazz : own) clazz.registerBytecodeClass(this, writer);
		for (var clazz : own) clazz.declareBytecodeFields(this, writer);
		int flags = writer.memberFlags();
		for (var global : mGlobalesDeclarations) {
			if (writer.writerOf(global.getModule()) != writer) continue;
			if (getVersion() < 2) {
				// v1 : `Box<T> g_x = new Box<T>(ai);`
				var generic = writer.boxGeneric(leekscript.runner.values.Box.class, global.getType().getJavaName(getVersion()));
				var field = writer.field("g_" + global.getInternalName(), leekscript.runner.values.Box.class, flags, java.util.List.of(), generic);
				writer.initializeField(field, new leekscript.compiler.bytecode.JExpr.New(leekscript.runner.values.Box.class, java.util.List.of(writer.aiThis())));
				if (global.isPersistent()) writer.initializeField(writer.field("g_init_" + global.getInternalName(), boolean.class, flags), leekscript.compiler.bytecode.JExpr.of(false));
				continue;
			}
			var field = writer.field("g_" + global.getInternalName(), writer.primitiveClass(global.getType()), flags);
			writer.initializeField(field, writer.defaultValue(global.getType()));
			if (global.isPersistent()) {
				var init = writer.field("g_init_" + global.getInternalName(), boolean.class, flags);
				writer.initializeField(init, leekscript.compiler.bytecode.JExpr.of(false));
			}
		}
	}

	/** Les instructions de haut niveau du module (cf splitModules). */
	private List<LeekInstruction> bytecodeModuleBody(Module module) {
		if (mModuleBodies == null) throw new Unsupported("modules non séparés");
		for (var body : mModuleBodies.entrySet()) {
			if (body.getKey().getModule() == module) return body.getValue();
		}
		return java.util.List.of();
	}

	/** Les fichiers du programme, l'entrée d'abord. */
	private List<AIFile> getBytecodeFiles() {
		var files = new ArrayList<AIFile>();
		files.add(mCompiler.getCurrentAI());
		for (var file : getIncludedAIs()) if (!files.contains(file)) files.add(file);
		return files;
	}

	/** Le nombre d'instructions passé au constructeur de l'IA. */
	public int getInstructionCount() {
		return mInstructions.size();
	}

	public String getAIName() {
		return mAIName;
	}

	// v5 : les valeurs fonction (`ufunction_<nom>`) que le Java déclare dans chaque classe, par
	// module (null : la classe de l'IA). Rempli par l'écriture du Java (closeClass), donc seulement
	// quand javac compile aussi (mode compare) : le backend déclare alors les mêmes, dans le même
	// ordre ; sans le Java, il les déclare à la première référence.
	private final HashMap<Module, List<FunctionBlock>> mJavaFunctionValues = new HashMap<>();
	// Idem pour les fonctions système en valeur (`<Classe>_<nom>`, writeAnonymousSystemFunctions)
	private final HashMap<Module, List<LeekFunctions>> mJavaSystemFunctionValues = new HashMap<>();

	private void closeClass(JavaWriter writer) {
		writer.writeGenericFunctions(this);
		writer.writeDispatchFunctions();
		writer.writeOverloadFunctions(getVersion());
		writer.writeFieldFunctions();
		writer.writeAnonymousSystemFunctions(this);
		writer.writeAnonymousUserFunctions(this);
		mJavaFunctionValues.put(writer.getModule(), new ArrayList<>(writer.stableOrder(writer.anonymousUserFunctions, FunctionBlock::getInternalName)));
		mJavaSystemFunctionValues.put(writer.getModule(), new ArrayList<>(writer.stableOrder(writer.anonymousSystemFunctions, leekscript.compiler.bytecode.GenericFunctions::valueField)));
		writer.writeMatchTempFields();
		writer.writeSharedFunctions();
		writer.writeModuleEnd(this);
		writer.writeRawReturnFlags();
		writer.addLine("}");
	}

	/**
	 * Console : `session.rebindAll(this)`, puis une Box locale par variable de la session (typée
	 * comme le Java la caste), lue par ses LeekVariable (sans déclaration, cf IACompiler). Chaque
	 * return de runIA exporte d'abord les nouvelles locales (cf writeBeforeReturn).
	 */
	private void writeSessionImportBytecode(BytecodeWriter writer) {
		var session = writer.options.session();
		if (session == null) return;
		var param = new leekscript.compiler.bytecode.JExpr.Read(writer.alias(session, 1, leekscript.runner.Session.class, "session"));
		writer.emitStatement(new leekscript.compiler.bytecode.JExpr.Call(param, "rebindAll", java.util.List.of(writer.aiThis())));
		for (var name : session.getVariables().keySet()) {
			var type = session.getType(name);
			var generic = type == Type.ANY ? null : writer.boxGeneric(leekscript.runner.values.Box.class, type.getJavaName(getVersion()));
			var box = writer.declare(mVariables.get(name), leekscript.runner.values.Box.class, name, generic);
			writer.emitStatement(new leekscript.compiler.bytecode.JExpr.Assign(box, new leekscript.compiler.bytecode.JExpr.Call(param, "getVariable", java.util.List.of(leekscript.compiler.bytecode.JExpr.of(name)))));
		}
		var exports = sessionExports();
		writer.beforeReturn(() -> {
			// (une locale déclarée après ce return n'a pas encore d'emplacement)
			for (var variable : exports) {
				var slot = writer.localOrNull(variable.getDeclaration());
				if (slot == null) continue;
				var setVariable = java.util.List.of(writer.aiThis(), leekscript.compiler.bytecode.JExpr.of(variable.getName()), new leekscript.compiler.bytecode.JExpr.Read(slot));
				writer.emitStatement(new leekscript.compiler.bytecode.JExpr.Call(param, "setVariable", setVariable));
			}
		});
	}

	/** Les nouvelles locales du bloc principal que la console garde, leur type retenu par la session. */
	private List<LeekVariable> sessionExports() {
		var session = getWordCompiler().getOptions().session();
		var exports = new ArrayList<LeekVariable>();
		if (session == null || mVariables == null) return exports;
		for (var variable : mVariables.entrySet()) {
			if (!session.getVariables().containsKey(variable.getKey()) && variable.getValue().getVariableType() == VariableType.LOCAL) {
				session.setType(variable.getKey(), variable.getValue().getDeclaredType());
				exports.add(variable.getValue());
			}
		}
		return exports;
	}

	public void writeBeforeReturn(JavaWriter writer) {
		// Export des variables de la session
		for (var variable : sessionExports()) {
			writer.addLine("session.setVariable(" + writer.getAIThis() + ", \"" + variable.getName() + "\", u_" + variable.getName() + ");");
		}
	}

	public void printFunctionInformations(JavaWriter writer) {

	}

	/** Les fichiers du programme : l'entrée, ses includes et, en v5, les modules qu'il importe. */
	public Set<AIFile> getIncludedAIs() {
		var files = new LinkedHashSet<>(mIncluded.values());
		files.addAll(mImported.values());
		return files;
	}

	public List<ClassDeclarationInstruction> getUserClasses() {
		return mUserClassesList;
	}

	public IACompiler getCompiler() {
		return mCompiler;
	}

	public void defineClass(ClassDeclarationInstruction classDeclaration) {
		// Clé = nom interne préfixé par module (byte-identique pour le principal).
		mUserClasses.put(classDeclaration.getKey(), classDeclaration);
		mDefinedClasses.put(classDeclaration.getKey(), classDeclaration);
	}

	/** Résolution module-aware d'une classe : imports d'abord, puis classes propres du
	 * module (clé préfixée), puis classes internes (Array/Map/... visibles partout). Un
	 * module importé ne voit PAS les classes USER du principal (privacy). */
	public ClassDeclarationInstruction getDefinedClass(String name, leekscript.compiler.bloc.Module module) {
		if (module != null) {
			var src = module.getImportedClassSource(name);
			if (src != null) return mDefinedClasses.get(src.classOrigin(name).prefix() + name);
			var own = mDefinedClasses.get(module.prefix() + name);
			if (own != null) return own;
		}
		var flat = mDefinedClasses.get(name);
		if (module != null && !module.isMain() && flat != null && !flat.internal) {
			return null; // classe user du principal invisible depuis un module importé
		}
		return flat;
	}

	public void addClassList(ClassDeclarationInstruction classDeclaration) {
		mUserClassesList.add(classDeclaration);
	}

	public void addClass(ClassDeclarationInstruction classDeclaration) {
		mUserClasses.put(classDeclaration.getName(), classDeclaration);
		mUserClassesList.add(classDeclaration);
		mDefinedClasses.put(classDeclaration.getName(), classDeclaration);
	}

	public ClassDeclarationInstruction getUserClass(String name) {
		return mUserClasses.get(name);
	}

	/**
	 * Comme getDefinedClass, pour l'analyse : seulement une classe déclarée. Le premier passage
	 * enregistre chaque `class X` du niveau du fichier ; une déclaration qu'une erreur de syntaxe
	 * a fait lire comme une expression (fin de commentaire `*` `/` restée seule devant `class X`) n'est
	 * jamais lue ni déclarée, et sa valeur de classe reste null : son nom reste inconnu.
	 */
	public ClassDeclarationInstruction getDeclaredClass(String name, leekscript.compiler.bloc.Module module) {
		var clazz = getDefinedClass(name, module);
		return clazz != null && clazz.isDeclared() ? clazz : null;
	}

	public ClassDeclarationInstruction getDefinedClass(String name) {
		return mDefinedClasses.get(name);
	}

	public Map<String, ClassDeclarationInstruction> getDefinedClasses() {
		return mDefinedClasses;
	}

	public void preAnalyze(WordCompiler compiler) throws LeekCompilerException {
		for (var clazz : mUserClassesList) {
			clazz.declare(compiler);
		}
		for (var function : mFunctions.values()) {
			function.declare(compiler);
		}
		for (var global : mGlobalesDeclarations) {
			global.declare(compiler);
		}
		if (VarInference.constantGlobals(compiler.getVersion())) registerConstantGlobals(compiler);
		for (var clazz : mUserClassesList) {
			clazz.preAnalyze(compiler);
		}
		for (var function : mFunctions.values()) {
			function.preAnalyze(compiler);
		}
		super.preAnalyze(compiler);
	}

	/**
	 * v1-v4 : les globales `global X = <littéral>` qui ouvrent le code principal, précédées seulement de globales dont
	 * l'initialisation n'exécute aucun code (cf initializesWithoutCode), et dont le nom n'est déclaré qu'une fois :
	 * rien ne peut les lire avant leur initialisation, et
	 * l'inférence dira si rien ne les réécrit (cf VarInference.global). Relevées avant le preAnalyze des fonctions,
	 * qui relève leurs lectures.
	 */
	private void registerConstantGlobals(WordCompiler compiler) {
		var inference = varInference(compiler);
		var names = new HashMap<String, Integer>();
		for (var global : mGlobalesDeclarations) names.merge(global.getName(), 1, Integer::sum);
		boolean checked = false;
		for (var instruction : mInstructions) {
			if (!(instruction instanceof LeekGlobalDeclarationInstruction global) || !global.initializesWithoutCode()) break;
			if (global.constantLiteral() != null && global.isPersistent() && (global.getModule() == null || global.getModule().isMain()) && !global.isTyped() && names.get(global.getName()) == 1) {
				// Une fois, à la première candidate
				if (!checked && !staticFieldsRunNoCode()) return;
				checked = true;
				inference.global(global);
			}
		}
	}

	/**
	 * v2-v4 : les champs statiques des classes s'initialisent dans staticInit, avant le code principal ; un initialiseur
	 * qui exécute du code (`static s = f()`) pourrait lire une globale encore à null. Vrai si aucun n'en exécute.
	 */
	private boolean staticFieldsRunNoCode() {
		for (var clazz : mUserClassesList) {
			if (clazz.internal) continue;
			for (var field : clazz.getStaticFields().values()) {
				if (!buildsWithoutCode(field.getExpression())) return false;
			}
		}
		return true;
	}

	/**
	 * Une valeur que l'on construit sans exécuter de code du joueur ni lire de variable : littéral, tableau ou map de telles
	 * valeurs, fonction anonyme (son corps ne s'exécute pas à la création).
	 */
	private static boolean buildsWithoutCode(Expression value) {
		var e = value == null ? null : value.trim();
		if (e == null || ConstantFolder.directLiteral(e) != null || e instanceof LeekAnonymousFunction) return true;
		if (e instanceof LeekMap map) return map.isEmpty();
		var elements = e instanceof LeekArray a ? a.getValues() : e instanceof LegacyLeekArray l ? l.getValues() : null;
		if (elements == null) return false;
		for (var element : elements) if (!buildsWithoutCode(element)) return false;
		return true;
	}

	// Une fonction @pure dans le programme, includes et modules compris (ils partagent ce bloc) :
	// sans elle, l'analyse ne relève ni effets de bord ni appels (cf WordCompiler.tracksPurity)
	private boolean mHasPureFunction = false;

	public void setHasPureFunction() {
		mHasPureFunction = true;
	}

	public boolean hasPureFunction() {
		return mHasPureFunction;
	}

	// Relevé des `var` à typer (cf VarInference), créé au premier code non strict où il s'applique
	private VarInference varInference;

	/** Le relevé des `var` à typer pour le code lu par `compiler` (VarInference.DISABLED là où l'inférence ne s'applique pas). */
	public VarInference varInference(WordCompiler compiler) {
		// Console : les variables d'une session survivent à l'extrait et y reçoivent d'autres écritures
		if (!VarInference.enabledIn(compiler.getVersion(), isStrict()) || compiler.getOptions().session() != null) return VarInference.DISABLED;
		if (varInference == null) varInference = new VarInference(this);
		return varInference;
	}

	/** Résout les `var` relevées depuis la dernière fois (cf VarInference.solve), avant l'analyse qui les lit. */
	public void solveVarInference(WordCompiler compiler) throws LeekCompilerException {
		if (varInference != null) varInference.solve(compiler);
	}

	public void analyze(WordCompiler compiler) throws LeekCompilerException {
		resetPurity();
		solveVarInference(compiler);
		// v5 strict : les globales prennent leur type avant les fonctions, analysées avant le bloc
		// principal qui les déclare (cf LeekGlobalDeclarationInstruction.analyzeEarly). Pas en v4 : en
		// strict, une `var` initialisée par une globale y prendrait son type, et le résultat changerait.
		if (isStrict() && getVersion() >= 5) {
			for (var global : mGlobalesDeclarations) global.analyzeEarly(compiler);
		}
		for (var clazz : mUserClassesList) {
			clazz.analyze(compiler);
		}
		for (var function : mFunctions.values()) {
			function.analyze(compiler);
		}
		super.analyze(compiler);
	}

	public String getClassName() {
		return className;
	}

	public void setWordCompiler(WordCompiler compiler) {
		this.wordCompiler = compiler;
		compiler.setMainBlock(this);
	}

	public WordCompiler getWordCompiler() {
		return this.wordCompiler;
	}

	public int getVersion() {
		return this.wordCompiler.getVersion();
	}

	@Override
	public Location getLocation() {
		// TODO Auto-generated method stub
		return null;
	}

	@Override
	public int getNature() {
		// TODO Auto-generated method stub
		return 0;
	}

	@Override
	public Type getType() {
		// TODO Auto-generated method stub
		return null;
	}

	@Override
	public String toString() {
		// TODO Auto-generated method stub
		return null;
	}

	@Override
	public boolean validExpression(WordCompiler compiler, MainLeekBlock mainblock) throws LeekExpressionException {
		// TODO Auto-generated method stub
		return false;
	}

	public boolean isStrict() {
		return mCompiler.getCurrentAI().isStrict();
	}

	/**
	 * Conversion `cast` de `source` vers `target`, rendue INCOMPATIBLE si ce sont deux conteneurs
	 * aux éléments incompatibles (Type.incompatibleElements) en strict v5 : `Set<string> s = <1>`
	 * est alors une erreur, comme `string s = 1` (LanguageFeature.STRICT_CONTAINER_ELEMENTS).
	 */
	public CastType strictContainerCast(CastType cast, Type target, Type source) {
		return cast == CastType.UNSAFE_DOWNCAST && checksContainerElements() && Type.incompatibleElements(target, source) ? CastType.INCOMPATIBLE : cast;
	}

	public boolean checksContainerElements() {
		return isStrict() && LanguageFeature.STRICT_CONTAINER_ELEMENTS.enabledIn(getVersion());
	}

	// v5 (LanguageFeature.SAFE_FIELD_NARROWING) : le type affiné d'un champ (`if (this.f instanceof
	// B)`) ne vaut que tant que rien n'a pu le réassigner, sinon le Java émis pour ce type plante
	// (cast, accès direct sur null). Chaque événement qui peut réécrire un champ fait avancer une
	// horloge : un appel (il peut exécuter du code du joueur) périme tous les affinages posés
	// avant lui ; une écriture `x.f = …` ceux du champ f, par n'importe quel receveur ; une
	// variable `x` réaffectée ou redéclarée ceux de `x.f`. Suivis : les champs, et les locales
	// réaffectées qu'une closure capture (cf LeekVariable.getType, AbstractLeekBlock.NarrowedProperties).
	private int narrowingClock = 0;
	private int lastCallTick = 0;
	private final Map<String, Integer> lastFieldWriteTicks = new HashMap<>();
	private final Map<String, Integer> lastVariableWriteTicks = new HashMap<>();
	// Effets vus au preAnalyze, dans l'ordre du source : la cible d'une écriture, ou null pour un
	// appel. Une boucle rejoue à son entrée ceux de son corps (cf AbstractLeekBlock.invalidateLoopEffects).
	private final ArrayList<Expression> preAnalyzedEffects = new ArrayList<>();

	/** La règle s'applique-t-elle à ce programme ? Faux aussi pour les classes internes, déclarées avant le compilateur. */
	public boolean hasSafeFieldNarrowing() {
		return wordCompiler != null && LanguageFeature.SAFE_FIELD_NARROWING.enabledIn(wordCompiler.getVersion());
	}

	/** Instant auquel un affinage est posé. */
	public int getNarrowingTick() {
		return narrowingClock;
	}

	/** Un appel, ou du code qui s'exécutera plus tard (corps de fonction) : tout affinage suivi est périmé. */
	public void invalidateFieldNarrowings() {
		if (hasSafeFieldNarrowing()) lastCallTick = ++narrowingClock;
	}

	/** Écriture dans un champ `field`, par n'importe quel receveur : ses affinages sont périmés. */
	public void invalidateFieldNarrowingsOf(String field) {
		if (hasSafeFieldNarrowing()) lastFieldWriteTicks.put(field, ++narrowingClock);
	}

	/** Variable `variable` réaffectée ou redéclarée : les affinages de `variable.f` sont périmés. */
	public void invalidateNarrowingsThrough(String variable) {
		if (hasSafeFieldNarrowing()) lastVariableWriteTicks.put(variable, ++narrowingClock);
	}

	/** Un appel a-t-il périmé tout affinage posé à `tick` ? */
	public boolean isNarrowingStale(int tick) {
		return tick < lastCallTick;
	}

	/** L'affinage posé à `tick` sur le champ (ou la variable suivie) `field` est-il périmé ? */
	public boolean isNarrowingStale(int tick, String field) {
		return tick < lastCallTick || tick < lastFieldWriteTicks.getOrDefault(field, 0);
	}

	/** Idem pour `receiver.field` : le receveur est une variable, ou lui-même un champ. */
	public boolean isNarrowingStale(int tick, String receiver, String field) {
		return isNarrowingStale(tick, field) || tick < lastFieldWriteTicks.getOrDefault(receiver, 0) || tick < lastVariableWriteTicks.getOrDefault(receiver, 0);
	}

	public int getPreAnalyzedEffects() {
		return preAnalyzedEffects.size();
	}

	/** preAnalyze : un appel qui peut exécuter du code du joueur. */
	public void addPreAnalyzedCall() {
		if (hasSafeFieldNarrowing()) preAnalyzedEffects.add(null);
	}

	/** preAnalyze : une écriture dans `target`. */
	public void addPreAnalyzedWrite(Expression target) {
		if (hasSafeFieldNarrowing()) preAnalyzedEffects.add(target);
	}

	/** Entrée d'une boucle dont le corps a les effets [from, to[ : un appel périme tout, sinon chaque écriture sa cible. */
	public void invalidatePreAnalyzedEffects(int from, int to) {
		var effects = preAnalyzedEffects.subList(from, to);
		if (effects.contains(null)) {
			invalidateFieldNarrowings();
		} else {
			for (var target : effects) invalidateWrittenNarrowings(target, false);
		}
	}

	/** Type du conteneur d'une case pas encore analysée : celui de sa variable ou du champ `this.f`, sinon any. */
	private Type declaredContainerType(Expression tabular) {
		if (tabular instanceof LeekVariable variable && variable.getVariable() != null) return variable.getVariable().getType();
		if (tabular instanceof LeekObjectAccess access && access.hasThisReceiver() && wordCompiler.getCurrentClass() != null) {
			var field = wordCompiler.getCurrentClass().getField(access.getField());
			if (field != null) return field.getDeclaredType();
		}
		return Type.ANY;
	}

	/**
	 * v5 : une écriture périme les affinages de sa cible : `x.f = …` ceux du champ f quel que
	 * soit le receveur, `x = …` ceux de `x.f`. `o[k] = …` écrit un champ si o est un objet :
	 * celui du nom littéral, sinon n'importe lequel. `analyzed` : la cible a son type ; sinon (cible
	 * d'une boucle, rejouée avant l'analyse du corps) le conteneur n'a que celui de sa variable.
	 */
	public void invalidateWrittenNarrowings(Expression target, boolean analyzed) {
		if (!hasSafeFieldNarrowing()) return;
		if (target instanceof LeekVariable variable) {
			// `f = …` dans sa classe écrit le champ, comme `this.f = …`
			if (variable.getVariableType() == VariableType.FIELD || variable.getVariableType() == VariableType.STATIC_FIELD) {
				invalidateFieldNarrowingsOf(variable.getName());
			} else {
				invalidateNarrowingsThrough(variable.getName());
			}
		} else if (target instanceof LeekObjectAccess access) {
			invalidateFieldNarrowingsOf(access.getField());
		} else if (target instanceof LeekArrayAccess cell) {
			var container = analyzed ? cell.getTabular().getType() : declaredContainerType(cell.getTabular());
			if (container.isArray() || container.isArrayOrNull() || container.isMap() || container.isMapOrNull() || container == Type.STRING) return;
			if (cell.getCase() instanceof LeekString key) {
				invalidateFieldNarrowingsOf(key.getText());
			} else {
				invalidateFieldNarrowings();
			}
		}
	}
}
