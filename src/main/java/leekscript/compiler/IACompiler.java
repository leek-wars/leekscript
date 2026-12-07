package leekscript.compiler;

import leekscript.compiler.AnalyzeError.AnalyzeErrorLevel;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.LeekVariable;
import leekscript.compiler.expression.LeekVariable.VariableType;
import leekscript.Util;
import leekscript.common.Error;
import leekscript.common.Type;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import leekscript.util.Json;

/**
 * Classe permettant de compiler une IA
 */
public class IACompiler {

	public static class AnalyzeResult {
		public ArrayNode informations;
		public Set<AIFile> includedAIs;
		public boolean success;
		public Throwable tooMuchErrors;
	}

	public static class MultiAnalyzeResult {
		public final AnalyzeResult merged;
		public final Map<AIFile, AnalyzeResult> perEntrypoint;
		public MultiAnalyzeResult(AnalyzeResult merged, Map<AIFile, AnalyzeResult> perEntrypoint) {
			this.merged = merged;
			this.perEntrypoint = perEntrypoint;
		}
	}

	public static final long TIMEOUT_MS = 30 * 1000; // 30 seconds

	// Accumulateurs nanos par phase, pour benchmarks. Activés ssi PHASE_TIMINGS_ENABLED.
	public static volatile boolean PHASE_TIMINGS_ENABLED = false;
	public static final AtomicLong LEX_NANOS = new AtomicLong();
	public static final AtomicLong PARSE_NANOS = new AtomicLong();   // = lex + syntax
	public static final AtomicLong ANALYZE_NANOS = new AtomicLong();
	public static void resetPhaseTimings() {
		LEX_NANOS.set(0);
		PARSE_NANOS.set(0);
		ANALYZE_NANOS.set(0);
	}

	private final ArrayNode informations = Json.createArray();
	private AIFile mCurrentAI;
	private long analyzeStart;

	/**
	 * Un module importé par deux programmes du même propriétaire est un seul AIFile (le système de
	 * fichiers le garde en cache) : son flux de jetons, qui porte un curseur, et sa liste d'erreurs
	 * servent à chaque compilation qui le lit. Deux lectures du code d'un même propriétaire ne se
	 * font donc pas en même temps : seule la lecture, javac compile hors du verrou. Le délai d'une
	 * analyse (TIMEOUT_MS) part du verrou obtenu, l'attente n'y compte pas. Un fichier sans dossier
	 * (extrait de code) n'importe rien : rien à attendre. Les propriétaires se partagent un nombre
	 * fixe de verrous : deux qui tombent sur le même ne s'attendent que si leurs lectures se croisent.
	 */
	private static final Object[] ownerLocks = new Object[256];
	static {
		for (int i = 0; i < ownerLocks.length; i++) ownerLocks[i] = new Object();
	}

	private static Object ownerLock(AIFile ai) {
		return ai.getFolder() == null ? new Object() : ownerLocks[ai.getOwner() & (ownerLocks.length - 1)];
	}

	public IACompiler() {}

	public void addError(Location location, Error errorType, String[] parameters) {
		ArrayNode error = Json.createArray();
		error.add(0); // level
		error.add(location.getFile().getPath());
		error.add(location.getStartLine());
		error.add(location.getStartColumn());
		error.add(location.getEndLine());
		error.add(location.getEndColumn());
		error.add(errorType.ordinal());
		if (parameters != null)
			error.addPOJO(parameters);
		informations.add(error);
	}

	/**
	 * Analyse un fichier en tenant compte de ses entrypoints transitifs.
	 * Si le fichier n'a pas d'includers, il est analysé directement.
	 * Sinon, chaque entrypoint est compilé et les résultats sont fusionnés :
	 * - UNUSED_* : intersection (warning seulement si inutilisé dans TOUS les entrypoints)
	 * - Autres erreurs : union dédupliquée par (fichier, ligne, colonne, code)
	 */
	public static MultiAnalyzeResult analyzeWithIncludes(AIFile ai) {
		var fs = LeekScript.getFileSystem();
		var includers = fs.getIncluders(ai);
		var perEntrypoint = new LinkedHashMap<AIFile, AnalyzeResult>();
		// Un fichier équipé sur un poireau est compilé SEUL par le worker, quelle que soit la
		// façon dont d'autres IA l'incluent : c'est sa propre compilation qui dit s'il est
		// valide. Il est donc traité en racine même s'il a des includers ; ceux-ci deviennent
		// des frères (dénominateur des UNUSED_*, erreurs non rendues sur lui).
		if (includers.isEmpty() || fs.isEquipped(ai)) {
			// ai est un entrypoint racine : compiler aussi les entrypoints frères qui
			// partagent ses includes, pour que la déduplication cross-entrypoints
			// s'applique aux avertissements sur les fichiers inclus.
			fs.loadDependencies(ai);
			var result = new IACompiler().analyze(ai);
			perEntrypoint.put(ai, result);
			var siblings = new LinkedHashSet<AIFile>(includers);
			for (var sibling : fs.getIncluders(includesWithUnusedWarnings(ai, result))) {
				// Une compilation non stricte n'émet aucun UNUSED_* et mergeResults l'écarte du dénominateur
				if (sibling != ai && !siblings.contains(sibling) && PragmaParser.declaresStrict(sibling)) siblings.add(sibling);
			}
			for (var sibling : siblings) {
				fs.loadDependencies(sibling);
				perEntrypoint.put(sibling, new IACompiler().analyze(sibling));
			}
		} else {
			for (var ep : includers) {
				fs.loadDependencies(ep);
				perEntrypoint.put(ep, new IACompiler().analyze(ep));
			}
		}
		// `ai` absent de perEntrypoint = fichier inclus : chaque includer est une lecture
		// légitime du fichier édité, on ne filtre pas — sauf ceux qui le lisent dans une autre
		// version que celle qu'il déclare (cf. compatibleIncluders).
		boolean isEntrypoint = perEntrypoint.containsKey(ai);
		var mergeInput = isEntrypoint ? perEntrypoint : compatibleIncluders(ai, perEntrypoint);
		// Un fichier inclus passe toujours par mergeResults, même avec un seul includer retenu :
		// rendre le résultat brut de l'includer ferait porter ses includedAIs (le fichier lui-même
		// compris) aux stats total_lines/total_chars du fichier inclus.
		var merged = isEntrypoint && mergeInput.size() == 1
				? mergeInput.values().iterator().next()
				: mergeResults(mergeInput, isEntrypoint ? ai : null);
		// mergeResults() ne fusionne que les problèmes (dédup cross-entrypoints) et laisse
		// includedAIs à null. Or GeneratorAPI calcule les total_lines/total_chars transitifs
		// du fichier analysé à partir de merged.includedAIs : sans ça, dès qu'un include est
		// partagé par plusieurs entrypoints (perEntrypoint.size() > 1), le total retombait aux
		// seules lignes du fichier. On réattache les includes propres du fichier analysé.
		if (merged.includedAIs == null) {
			var ownResult = perEntrypoint.get(ai);
			if (ownResult != null) merged.includedAIs = ownResult.includedAIs;
		}
		return new MultiAnalyzeResult(merged, perEntrypoint);
	}

	/**
	 * Fichiers inclus par {@code ai} où sa compilation signale un UNUSED_*. Les frères ne servent
	 * qu'à l'intersection de ces avertissements (mergeResults ne rend que ceux de la compilation
	 * principale) : seuls ceux qui incluent l'un de ces fichiers sont compilés, et tous le sont,
	 * pour que le dénominateur du fichier compte chacun de ses includers.
	 */
	static Set<AIFile> includesWithUnusedWarnings(AIFile ai, AnalyzeResult result) {
		if (result.includedAIs == null || result.informations == null) return Set.of();
		var paths = new HashSet<String>();
		for (JsonNode problem : result.informations) {
			if (isUnusedWarning(problem.get(6).intValue())) paths.add(problem.get(1).stringValue());
		}
		var files = new LinkedHashSet<AIFile>();
		for (var included : result.includedAIs) {
			if (included != ai && paths.contains(included.getPath())) files.add(included);
		}
		return files;
	}

	/** Avertissements soumis à l'intersection entre entrypoints. */
	static boolean isUnusedWarning(int ordinal) {
		return ordinal == Error.UNUSED_VARIABLE.ordinal() || ordinal == Error.UNUSED_FUNCTION.ordinal();
	}

	/**
	 * Includers dont la vue fusionnée d'un fichier inclus doit tenir compte.
	 *
	 * Un fichier inclus est compilé dans la version de CHAQUE includer, jamais dans la
	 * sienne. Une vieille IA `@version:1` qui inclut (même transitivement) un fichier
	 * `@version:4` le lit donc avec la grammaire LS1 : `class` inconnu, `new` refusé,
	 * fonctions « indisponibles en LeekScript 1 »... Ces erreurs sont celles de l'IA LS1,
	 * qui reste invalide et les affiche quand on l'ouvre ; fusionnées dans la vue du fichier
	 * inclus, elles noient le joueur sous des dizaines de fausses erreurs, et leur nombre
	 * varie selon l'entrypoint qui a analysé le fichier en dernier.
	 *
	 * Pour un fichier qui déclare sa version, on écarte donc les includers d'une AUTRE
	 * version dont la compilation échoue : leur lecture du fichier est celle d'une autre
	 * grammaire, et elle est cassée. Un includer d'une autre version qui compile (une lib
	 * `@version:4` à la syntaxe sage lue par une IA v3) reste une lecture légitime : il
	 * compte pour l'intersection des UNUSED_* et ses problèmes remontent. Sans pragma, le
	 * fichier n'a pas de version propre : toutes les lectures sont légitimes. Si aucun
	 * includer n'est retenu, on garde tout : le fichier est cassé pour tous ceux qui
	 * l'utilisent, autant le montrer.
	 */
	static Map<AIFile, AnalyzeResult> compatibleIncluders(AIFile ai, Map<AIFile, AnalyzeResult> perEntrypoint) {
		Integer declared = PragmaParser.declaredVersion(ai);
		if (declared == null) return perEntrypoint;
		var compatible = new LinkedHashMap<AIFile, AnalyzeResult>();
		for (var entry : perEntrypoint.entrySet()) {
			boolean sameVersion = entry.getKey().getVersion() == declared;
			boolean compiles = entry.getValue() != null && entry.getValue().success;
			if (sameVersion || compiles) compatible.put(entry.getKey(), entry.getValue());
		}
		return compatible.isEmpty() ? perEntrypoint : compatible;
	}

	/**
	 * Fusionne les résultats de plusieurs compilations d'entrypoints.
	 * UNUSED_VARIABLE / UNUSED_FUNCTION : intersection par fichier — un avertissement
	 * n'est émis que si le symbole est inutilisé dans TOUTES les compilations qui
	 * incluent ce fichier. Les avertissements sur le code propre d'un entrypoint
	 * (présent dans une seule compilation) restent toujours visibles.
	 * Autres erreurs : union dédupliquée par (fichier, ligne, colonne, code).
	 */
	public static AnalyzeResult mergeResults(Map<AIFile, AnalyzeResult> results) {
		return mergeResults(results, null);
	}

	/**
	 * @param primary compilation dont les problèmes doivent être rendus, ou null pour les
	 * rendre tous. Les autres entrées ne servent alors qu'au dénominateur de l'intersection
	 * UNUSED_*. Sans ce filtre, analyser une IA racine renvoyait aussi les erreurs des
	 * entrypoints frères — compilés uniquement pour cette intersection — et l'éditeur
	 * affichait au joueur les erreurs d'un programme qu'il n'avait pas ouvert, dans des
	 * fichiers absents de ses propres include (deux IA déclarant chacune un global de même
	 * nom se signalaient mutuellement un doublon inexistant).
	 */
	public static AnalyzeResult mergeResults(Map<AIFile, AnalyzeResult> results, AIFile primary) {

		// Dénominateur pour l'intersection UNUSED_* : uniquement les compilations @strict,
		// car les compilations non-strict ne génèrent jamais de warnings UNUSED.
		// Compter toutes les compilations (strict ou non) fausserait le seuil d'intersection
		// et supprimerait des vrais warnings dans les AIs @strict.
		var fileRelevance = new HashMap<String, Integer>();
		for (var entry : results.entrySet()) {
			if (!entry.getKey().isStrict()) continue;
			fileRelevance.merge(entry.getKey().getPath(), 1, Integer::sum);
			var result = entry.getValue();
			if (result != null && result.includedAIs != null) {
				for (var inc : result.includedAIs) {
					fileRelevance.merge(inc.getPath(), 1, Integer::sum);
				}
			}
		}

		var unusedFirst = new LinkedHashMap<String, JsonNode>();
		var unusedCounts = new HashMap<String, int[]>();
		// Avertissements UNUSED_* effectivement produits par la compilation primaire : les
		// frères comptent pour l'intersection, mais un avertissement qu'eux seuls émettent
		// (fichier absent des include du fichier analysé) ne doit pas remonter.
		var primaryUnused = new HashSet<String>();
		var otherProblems = new LinkedHashMap<String, JsonNode>();
		for (var entry : results.entrySet()) {
			var result = entry.getValue();
			if (result == null || result.informations == null) continue;
			// Comparaison par chemin plutôt que par identité : le cache de fichiers peut
			// rendre deux instances d'AIFile pour le même fichier.
			boolean isPrimary = primary == null || entry.getKey() == primary
					|| entry.getKey().getPath().equals(primary.getPath());
			for (JsonNode problem : result.informations) {
				int ordinal = problem.get(6).intValue();
				String key = problem.get(1).stringValue() + ":"
						+ problem.get(2).intValue() + ":"
						+ problem.get(3).intValue() + ":"
						+ ordinal;
				if (isUnusedWarning(ordinal)) {
					unusedFirst.putIfAbsent(key, problem);
					unusedCounts.computeIfAbsent(key, k -> new int[1])[0]++;
					if (isPrimary) primaryUnused.add(key);
				} else if (isPrimary) {
					otherProblems.putIfAbsent(key, problem);
				}
			}
		}
		var informations = Json.createArray();
		for (var e : unusedFirst.entrySet()) {
			if (primary != null && !primaryUnused.contains(e.getKey())) continue;
			String filePath = e.getValue().get(1).stringValue();
			int relevant = fileRelevance.getOrDefault(filePath, 0);
			if (relevant > 0 && unusedCounts.get(e.getKey())[0] == relevant) informations.add(e.getValue());
		}
		for (var problem : otherProblems.values()) informations.add(problem);
		var merged = new AnalyzeResult();
		merged.informations = informations;
		merged.success = isValid(merged);
		return merged;
	}

	public static boolean isValid(AnalyzeResult result) {
		if (result == null || result.informations == null) return true;
		for (JsonNode problem : result.informations) {
			if (problem.get(0).intValue() == 0) return false;
		}
		return true;
	}

	public AnalyzeResult analyze(AIFile ai) {
		synchronized (ownerLock(ai)) {
			return analyzeUnderLock(ai);
		}
	}

	private AnalyzeResult analyzeUnderLock(AIFile ai) {
		AnalyzeResult result = new AnalyzeResult();
		this.analyzeStart = System.currentTimeMillis(); // For timeout
		MainLeekBlock main = null;
		boolean analyzed = false;
		try {
			ai.clearErrors();
			// Reset version/strict avant PragmaParser pour éviter qu'un pragma précédent
			// ne subsiste si le fichier a changé (ex: suppression de @version:2).
			ai.setVersion(LeekScript.LATEST_VERSION, false);
			PragmaParser.apply(ai);
			// On lance la compilation du code de l'IA
			// Si on est là c'est qu'on a une liste de words correcte, on peut commencer à lire
			// L'éditeur lit un module de test comme ses tests le compilent : l'analyse ne fait pas d'IA
			// de combat, elle se fait en mode test (dépendances de test visibles du dossier `test/`)
			WordCompiler compiler = new WordCompiler(ai, ai.getVersion(), ai.getOptions().forTests());
			main = new MainLeekBlock(this, compiler, ai);
			main.setWordCompiler(compiler);

			long parseTime = System.nanoTime();
			compiler.readCode();
			parseTime = System.nanoTime() - parseTime;

			long analyzeTime = System.nanoTime();
			compiler.analyze();
			// Pour l'éditeur seulement (survol, références) : la compilation d'un combat s'en passe
			main.linkImportNames();
			analyzeTime = System.nanoTime() - analyzeTime;

			if (PHASE_TIMINGS_ENABLED) {
				PARSE_NANOS.addAndGet(parseTime);
				ANALYZE_NANOS.addAndGet(analyzeTime);
			}

			result.includedAIs = main.getIncludedAIs();
			ai.setIncludedAIs(result.includedAIs);
			ai.setUserClasses(main.getUserClasses());

			// System.out.println("Parse time = " + Util.formatDurationNanos(parseTime) + ", analyzeTime = " + Util.formatDurationNanos(analyzeTime));

			// Boucle combinée : ajoute toutes les erreurs au informations ET détecte
			// si une est de niveau ERROR — évite un 2e parcours via stream.
			boolean hasError = false;
			for (var error : ai.getErrors()) {
				informations.add(error.toJSON());
				if (error.level == AnalyzeErrorLevel.ERROR) hasError = true;
			}
			result.success = !hasError;
			analyzed = true;
		} catch (LeekCompilerException e) {
			// Erreur ordinaire : l'analyse est allée aussi loin qu'elle irait sur ces jetons. Coupée
			// (temps écoulé, trop d'erreurs), elle se retentera.
			analyzed = e.getError() != Error.AI_TIMEOUT && e.getError() != Error.TOO_MUCH_ERRORS;
			if (e.getError() == Error.TOO_MUCH_ERRORS) {
				result.tooMuchErrors = e;
			}
			for (var error : ai.getErrors()) {
				informations.add(error.toJSON());
			}
			ai.getErrors().add(new AnalyzeError(e.getLocation(), AnalyzeErrorLevel.ERROR, e.getError()));
			addError(e.getLocation(), e.getError(), e.getParameters());
			result.success = false;
		} finally {
			// Coupée (y compris par une exception inattendue), l'analyse a pu réécrire une partie des
			// expressions : ces jetons ne passent plus pour analysés, le prochain survol la refera
			if (main != null) main.setReadTokensAnalyzed(analyzed);
		}
		result.informations = informations;
		return result;
	}

	/**
	 * Analyse le programme ; `java` : écrit aussi son Java. Sans lui, rend null : le backend bytecode
	 * n'en a pas besoin, et {@link #writeJava} l'écrit plus tard depuis la même analyse (repli).
	 */
	public AICode compile(AIFile ai, Options options, boolean java) throws LeekCompilerException {
		synchronized (ownerLock(ai)) {
			return compileUnderLock(ai, options, java);
		}
	}

	/**
	 * Le Java du programme de la dernière analyse. Sous {@link #lock} tenu depuis l'analyse : un module
	 * partagé ne doit pas être réanalysé par une autre compilation entre les deux.
	 */
	public AICode writeJava(AIFile ai, Options options) {
		synchronized (ownerLock(ai)) {
			JavaWriter writer = new JavaWriter(true, ai.getJavaClass(), options.enableOperations());
			writer.options = options;
			mainBlock.getWordCompiler().writeJava(ai.getJavaClass(), writer, ai.getRootClass(), options);
			return writer.getCode();
		}
	}

	/** Le verrou des compilations des IA du propriétaire de `ai` (elles partagent ses modules) : à tenir de l'analyse à l'écriture des classes. */
	public static Object lock(AIFile ai) {
		return ownerLock(ai);
	}

	private AICode compileUnderLock(AIFile ai, Options options, boolean java) throws LeekCompilerException {
		this.analyzeStart = System.currentTimeMillis(); // For timeout
		JavaWriter writer = new JavaWriter(true, ai.getJavaClass(), options.enableOperations());
		writer.options = options;
		MainLeekBlock main = null;
		try {
			ai.clearErrors();
			PragmaParser.apply(ai);

			// On lance la compilation du code de l'IA
			// Si on est là c'est qu'on a une liste de words correcte, on peut commencer à lire
			WordCompiler compiler = new WordCompiler(ai, ai.getVersion(), options);
			main = new MainLeekBlock(this, compiler, ai);
			main.setWordCompiler(compiler);
			mainBlock = main;

			// Ajout des variables de la session
			if (options.session() != null) {
				for (var name : options.session().getVariables().keySet()) {
					var variable = new LeekVariable(new Token(name), VariableType.LOCAL, true);
					variable.setType(options.session().getType(name));
					main.addVariable(variable);
				}
			}

			compiler.readCode();
			compiler.analyze();
			// System.out.println("errors " + ai.getErrors().size());

			if (ai.getErrors().size() > 0) {
				for (var error : ai.getErrors()) {
					if (error.level == AnalyzeErrorLevel.ERROR) {
						throw new LeekCompilerException(error.location, error.error, error.parameters);
					}
				}
			}
			main.prepareEmission(ai.getJavaClass());
			if (!java) return null;
			compiler.writeJava(ai.getJavaClass(), writer, ai.getRootClass(), options);

		} catch (LeekCompilerException e) {
			ai.getErrors().add(new AnalyzeError(e.getLocation(), AnalyzeErrorLevel.ERROR, e.getError()));
			addError(e.getLocation(), e.getError(), e.getParameters());
			throw e;
		} finally {
			// Les jetons lus portent maintenant l'AST de cette compilation, sans les noms importés liés
			// que lit le survol : plus ceux d'une analyse de l'éditeur
			if (main != null) main.setReadTokensAnalyzed(false);
		}
		return writer.getCode();
	}

	// Le programme de la dernière compilation, pour le backend bytecode qui le lit après le Java
	private MainLeekBlock mainBlock;

	public MainLeekBlock getMainBlock() {
		return mainBlock;
	}

	public String merge(AIFile ai) throws LeekCompilerException {
		synchronized (ownerLock(ai)) {
			this.analyzeStart = System.currentTimeMillis(); // For timeout
			WordCompiler compiler = new WordCompiler(ai, ai.getVersion(), ai.getOptions());
			MainLeekBlock main = new MainLeekBlock(this, compiler, ai);
			main.setWordCompiler(compiler);
			try {
				compiler.readCode();
				return main.getCode();
			} finally {
				// Le parse seul pose ses expressions sur les jetons, sans analyse
				main.setReadTokensAnalyzed(false);
			}
		}
	}

	public AIFile getCurrentAI() {
		return mCurrentAI;
	}

	public void setCurrentAI(AIFile ai) {
		mCurrentAI = ai;
	}

	public long getAnalyzeStart() {
		return analyzeStart;
	}
}
