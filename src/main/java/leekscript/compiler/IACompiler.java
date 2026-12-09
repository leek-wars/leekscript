package leekscript.compiler;

import leekscript.compiler.instruction.LeekGlobalDeclarationInstruction;

import leekscript.compiler.AnalyzeError.AnalyzeErrorLevel;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.LeekVariable;
import leekscript.compiler.expression.LeekVariable.VariableType;
import leekscript.compiler.resolver.FileSystem;
import leekscript.Util;
import leekscript.common.Error;
import leekscript.common.Type;

import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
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

	/**
	 * Compilations faites en plus de celle du fichier analysé (ses includers, les frères) : les IA
	 * équipées d'abord (celles qui combattent), puis les plus récemment modifiées, toutes dans le délai
	 * de la première. Une bibliothèque incluse par des dizaines d'IA en coûtait autant d'analyses
	 * complètes à chaque frappe.
	 */
	public static final int MAX_OTHER_ENTRYPOINTS = 10;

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
	// Échéance commune aux compilations d'une même analyse (0 : TIMEOUT_MS à partir du verrou obtenu)
	private long deadline;

	/**
	 * Un module importé par deux programmes du même propriétaire est un seul AIFile (le système de
	 * fichiers le garde en cache) : son flux de jetons, qui porte un curseur, et sa liste d'erreurs
	 * servent à chaque compilation qui le lit. Deux lectures du code d'un même propriétaire ne se
	 * font donc pas en même temps : seule la lecture, javac compile hors du verrou. Le délai d'une
	 * analyse (TIMEOUT_MS) part du verrou obtenu, l'attente n'y compte pas, sauf échéance commune à
	 * plusieurs (cf analyzeWithIncludes) qui court déjà pendant l'attente. Un fichier sans dossier
	 * (extrait de code) n'importe rien : rien à attendre. Un verrou par propriétaire, jamais partagé
	 * avec un autre : la longue analyse de l'un ne fait attendre personne d'autre. Il n'est gardé
	 * que tant qu'une compilation le tient ou l'attend (référence faible), puis retiré de la table.
	 */
	private static final ConcurrentHashMap<Integer, OwnerLock> ownerLocks = new ConcurrentHashMap<>();
	private static final ReferenceQueue<Object> releasedLocks = new ReferenceQueue<>();

	private static final class OwnerLock extends WeakReference<Object> {
		final int owner;
		OwnerLock(int owner, Object lock) {
			super(lock, releasedLocks);
			this.owner = owner;
		}
	}

	private static Object ownerLock(AIFile ai) {
		if (ai.getFolder() == null) return new Object();
		for (Reference<?> released; (released = releasedLocks.poll()) != null; ) {
			ownerLocks.remove(((OwnerLock) released).owner, released);
		}
		var lock = new Object[1];
		ownerLocks.compute(ai.getOwner(), (owner, ref) -> {
			lock[0] = ref != null ? ref.get() : null;
			if (lock[0] != null) return ref;
			lock[0] = new Object();
			return new OwnerLock(owner, lock[0]);
		});
		return lock[0];
	}

	public IACompiler() {}

	// v5 strict : globales typées avant l'analyse des fonctions (cf MainLeekBlock.analyze). Coupé le
	// temps d'une reprise, si le type posé d'avance n'était pas celui de l'analyse.
	private boolean globalPreTyping = true;

	public boolean isGlobalPreTyping() {
		return globalPreTyping;
	}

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
		var others = new LinkedHashSet<AIFile>(includers);
		// Toutes les compilations de l'analyse finissent ensemble : TIMEOUT_MS en tout, ou l'échéance de la requête
		var bound = requestDeadline.get();
		long deadline = bound != null ? bound : System.currentTimeMillis() + TIMEOUT_MS;
		// Un fichier équipé sur un poireau est compilé SEUL par le worker, quelle que soit la
		// façon dont d'autres IA l'incluent : c'est sa propre compilation qui dit s'il est
		// valide. Il est donc traité en racine même s'il a des includers ; ceux-ci deviennent
		// des frères (dénominateur des UNUSED_*, erreurs non rendues sur lui).
		if (includers.isEmpty() || fs.isEquipped(ai)) {
			// ai est un entrypoint racine : compiler aussi les entrypoints frères qui
			// partagent ses includes, pour que la déduplication cross-entrypoints
			// s'applique aux avertissements sur les fichiers inclus.
			fs.loadDependencies(ai);
			var compiler = new IACompiler();
			compiler.deadline = deadline;
			var result = compiler.analyze(ai);
			perEntrypoint.put(ai, result);
			for (var sibling : fs.getIncluders(includesWithUnusedWarnings(ai, result))) {
				// Une compilation non stricte n'émet aucun UNUSED_* et mergeResults l'écarte du dénominateur
				if (sibling != ai && !others.contains(sibling) && PragmaParser.declaresStrict(sibling)) others.add(sibling);
			}
		}
		var incomplete = analyzeOthers(fs, others, perEntrypoint, deadline);
		// Les compilations coupées restent dans perEntrypoint (l'appelant garde ce qu'elles ont lu) mais
		// pas dans la fusion : elles n'ont pas tout lu
		var complete = new LinkedHashMap<>(perEntrypoint);
		complete.keySet().removeAll(incomplete);
		// `ai` absent de perEntrypoint = fichier inclus : chaque includer est une lecture
		// légitime du fichier édité, on ne filtre pas — sauf ceux qui le lisent dans une autre
		// version que celle qu'il déclare (cf. compatibleIncluders).
		boolean isEntrypoint = perEntrypoint.containsKey(ai);
		var mergeInput = isEntrypoint ? complete : compatibleIncluders(ai, complete);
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
		// Un fichier que lit une compilation stricte sautée ou coupée n'a pas tout son dénominateur : un
		// UNUSED_* y serait peut-être faux (symbole utilisé par elle seule), il n'est pas rendu
		var unchecked = new HashSet<String>();
		for (var file : incomplete) if (PragmaParser.declaresStrict(file)) unchecked.add(file.getPath());
		if (!unchecked.isEmpty()) {
			unchecked.addAll(fs.getTransitivelyIncluded(ai.getOwner(), unchecked));
			merged = withoutUnusedWarnings(merged, unchecked);
		}
		return new MultiAnalyzeResult(merged, perEntrypoint);
	}

	private static final ThreadLocal<Long> requestDeadline = new ThreadLocal<>();

	/**
	 * {@code body}, ses {@link #analyzeWithIncludes} sur ce fil finies à {@code deadline} (epoch ms) :
	 * une requête qui en lance plusieurs les borne ensemble. Une compilation commencée après est coupée.
	 */
	public static <T> T withDeadline(long deadline, java.util.function.Supplier<T> body) {
		var previous = requestDeadline.get();
		requestDeadline.set(previous != null ? Math.min(previous, deadline) : deadline);
		try {
			return body.get();
		} finally {
			if (previous != null) requestDeadline.set(previous);
			else requestDeadline.remove();
		}
	}

	/**
	 * Compile les {@code others} dans {@code perEntrypoint} : au plus {@link #MAX_OTHER_ENTRYPOINTS}, les
	 * équipés d'abord puis les plus récents, jusqu'à l'échéance {@code deadline}. Rend ceux qui n'ont pas
	 * été compilés ou que l'échéance a coupés.
	 */
	private static List<AIFile> analyzeOthers(FileSystem fs, Collection<AIFile> others, Map<AIFile, AnalyzeResult> perEntrypoint, long deadline) {
		var ordered = new ArrayList<>(others);
		if (ordered.size() > 1) {
			var equipped = new HashSet<AIFile>();
			for (var file : ordered) if (fs.isEquipped(file)) equipped.add(file);
			ordered.sort(Comparator.comparing((AIFile file) -> !equipped.contains(file))
					.thenComparing(Comparator.comparingLong(AIFile::getTimestamp).reversed())
					.thenComparing(AIFile::getPath));
		}
		var incomplete = new ArrayList<AIFile>();
		int compiled = 0;
		for (var ep : ordered) {
			if (compiled >= MAX_OTHER_ENTRYPOINTS || System.currentTimeMillis() >= deadline) {
				incomplete.add(ep);
				continue;
			}
			fs.loadDependencies(ep);
			var compiler = new IACompiler();
			compiler.deadline = deadline;
			perEntrypoint.put(ep, compiler.analyze(ep));
			compiled++;
			if (System.currentTimeMillis() >= deadline) incomplete.add(ep);
		}
		return incomplete;
	}

	/** {@code result} sans ses UNUSED_* sur les fichiers {@code paths} (une copie s'il en avait). */
	static AnalyzeResult withoutUnusedWarnings(AnalyzeResult result, Set<String> paths) {
		if (result.informations == null) return result;
		var informations = Json.createArray();
		for (JsonNode problem : result.informations) {
			if (!isUnusedWarning(problem.get(6).intValue()) || !paths.contains(problem.get(1).stringValue())) informations.add(problem);
		}
		if (informations.size() == result.informations.size()) return result;
		var filtered = new AnalyzeResult();
		filtered.informations = informations;
		filtered.includedAIs = result.includedAIs;
		filtered.success = result.success;
		filtered.tooMuchErrors = result.tooMuchErrors;
		return filtered;
	}

	/**
	 * Fichiers inclus par {@code ai} où sa compilation signale un UNUSED_*. Les frères ne servent
	 * qu'à l'intersection de ces avertissements (mergeResults ne rend que ceux de la compilation
	 * principale) : seuls ceux qui incluent l'un de ces fichiers sont compilés, et tous le sont dans la
	 * limite de MAX_OTHER_ENTRYPOINTS et du délai (au-delà, cf analyzeWithIncludes), pour que le
	 * dénominateur du fichier compte chacun de ses includers.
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
			// Une fois par compilation : ses includedAIs contiennent le programme lui-même (cf MainLeekBlock),
			// qui sans cela comptait double et perdait ses propres UNUSED_* dès qu'un frère était compilé
			var files = new HashSet<String>();
			files.add(entry.getKey().getPath());
			var result = entry.getValue();
			if (result != null && result.includedAIs != null) {
				for (var inc : result.includedAIs) files.add(inc.getPath());
			}
			for (var file : files) fileRelevance.merge(file, 1, Integer::sum);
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
			try {
				return analyzeUnderLock(ai);
			} catch (LeekGlobalDeclarationInstruction.GlobalPreTypeMismatch e) {
				return withoutGlobalPreTyping(() -> analyzeUnderLock(ai));
			}
		}
	}

	private interface Attempt<T, E extends Exception> {
		T run() throws E;
	}

	private <T, E extends Exception> T withoutGlobalPreTyping(Attempt<T, E> attempt) throws E {
		globalPreTyping = false;
		try {
			return attempt.run();
		} finally {
			globalPreTyping = true;
		}
	}

	private AnalyzeResult analyzeUnderLock(AIFile ai) {
		AnalyzeResult result = new AnalyzeResult();
		// For timeout (WordCompiler : interrompue à analyzeStart + TIMEOUT_MS), au plus tard à l'échéance commune
		this.analyzeStart = System.currentTimeMillis();
		if (deadline != 0) this.analyzeStart = Math.min(this.analyzeStart, deadline - TIMEOUT_MS);
		MainLeekBlock main = null;
		boolean analyzed = false, cut = false;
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
			cut = e.isInterruption();
			analyzed = !cut;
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
			// Quelle qu'en soit l'issue, exception inattendue comprise (cf finishAnalysis)
			if (main != null) main.finishAnalysis(analyzed, cut);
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
			try {
				return compileUnderLock(ai, options, java);
			} catch (LeekGlobalDeclarationInstruction.GlobalPreTypeMismatch e) {
				return withoutGlobalPreTyping(() -> compileUnderLock(ai, options, java));
			}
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
		try {
			ai.clearErrors();
			PragmaParser.apply(ai);

			// On lance la compilation du code de l'IA
			// Si on est là c'est qu'on a une liste de words correcte, on peut commencer à lire
			WordCompiler compiler = new WordCompiler(ai, ai.getVersion(), options);
			MainLeekBlock main = new MainLeekBlock(this, compiler, ai);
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
			compiler.readCode();
			return main.getCode();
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
