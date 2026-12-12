package leekscript.compiler;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;
import java.util.concurrent.atomic.AtomicReference;

import tools.jackson.databind.node.ObjectNode;
import leekscript.util.Json;

import leekscript.common.Type;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.LeekFunctionCall;
import leekscript.compiler.expression.LeekVariable;
import leekscript.compiler.instruction.ClassDeclarationInstruction;
import leekscript.runner.AI;

public class AIFile {

	private String path;
	private String code;
	private Folder folder;
	private int owner;
	private int id;
	private volatile long timestamp;
	private int version;
	private ArrayList<AnalyzeError> errors = new ArrayList<>();
	private AICode compiledCode;
	private String clazz;
	private String rootClazz;
	private boolean strict = false;
	public TreeMap<Integer, LineMapping> mLinesMapping = new TreeMap<>();
	private File filesLines;
	private final AtomicReference<LexicalParserTokenStream> tokens = new AtomicReference<>();
	// Version des derniers jetons posés sur le fichier, qu'ils soient encore là ou lâchés depuis
	// (cf JavaCompiler.releaseAnalysis) ; 0 tant qu'aucun ne l'a été
	private volatile int lexedVersion;
	private static final AtomicIntegerFieldUpdater<AIFile> LEXED_VERSION = AtomicIntegerFieldUpdater.newUpdater(AIFile.class, "lexedVersion");
	private Set<AIFile> includedAIs = null;
	private List<ClassDeclarationInstruction> userClasses = null;
	private int lineCount = -1;
	// Pragmas lus dans le code (cf PragmaParser.scan), avec le code et la règle de lecture qui les ont donnés
	volatile Object pragmaScan;

	public AIFile(String path, String code, long timestamp, int version, int owner, boolean strict) {
		this(path, code, timestamp, version, null, owner, path.hashCode() & 0xfffffff, strict);
	}

	public AIFile(String path, String code, long timestamp, int version, Folder folder, int owner, int id, boolean strict) {
		this.path = path;
		this.code = code;
		this.folder = folder;
		this.owner = owner;
		this.timestamp = timestamp;
		this.version = version;
		this.id = id;
		this.strict = strict;
	}
	public int getId() {
		return id;
	}
	public void setId(int id) {
		this.id = id;
		this.keyHash = null;
	}
	public String getCode() {
		return code;
	}
	public void setCode(String code) {
		this.code = code;
		this.tokens.set(null);
		this.lexedVersion = 0;
		this.lineCount = -1;
	}
	public int getLineCount() {
		if (lineCount < 0) {
			if (code == null || code.isEmpty()) {
				lineCount = 0;
			} else {
				int count = 1;
				for (int i = 0; i < code.length(); i++) {
					if (code.charAt(i) == '\n') count++;
				}
				lineCount = count;
			}
		}
		return lineCount;
	}
	public int getCharCount() {
		return code != null ? code.length() : 0;
	}
	public Folder getFolder() {
		return folder;
	}
	public String getPath() {
		return path;
	}
	public void setPath(String path) {
		this.path = path;
		this.keyHash = null;
	}
	public long getTimestamp() {
		return this.timestamp;
	}
	public void setTimestamp(long timestamp) {
		this.timestamp = timestamp;
	}
	public int getVersion() {
		return this.version;
	}
	public void setVersion(int version, boolean strict) {
		this.version = version;
		this.strict = strict;
	}

	public ArrayList<AnalyzeError> getErrors() {
		return errors;
	}

	public void setCompiledCode(AICode compiledCode) {
		this.compiledCode = compiledCode;
	}
	public AICode getCompiledCode() {
		return compiledCode;
	}

	public void setJavaClass(String clazz) {
		this.clazz = clazz;
	}
	/**
	 * Identité du fichier, stable d'une instance d'AIFile à l'autre (le cache du FileSystem peut en
	 * recréer une pour le même fichier). L'id ne suffit pas, il n'est que sur 28 bits ; le chemin non
	 * plus : sous NativeFileSystem (CLI, combats locaux), il ne vaut que le nom de feuille et le
	 * propriétaire est toujours 0, alors que l'id est dérivé du chemin complet.
	 */
	public String getKey() {
		return id + ":" + owner + ":" + path;
	}

	/**
	 * Nom de la classe Java compilée, par défaut tiré de l'identité du fichier.
	 * Fixé au premier appel, pour que la compilation, le cache et le chargement s'accordent.
	 */
	public String getJavaClass() {
		if (clazz == null) {
			clazz = "AI_" + getKeyHash();
		}
		return clazz;
	}

	/** Les 64 premiers bits du SHA-256 de l'identité du fichier ({@link #getKey}), en base 36. */
	public String getKeyHash() {
		if (keyHash == null) {
			try {
				var digest = MessageDigest.getInstance("SHA-256").digest(getKey().getBytes(StandardCharsets.UTF_8));
				keyHash = Long.toUnsignedString(ByteBuffer.wrap(digest).getLong(), 36);
			} catch (NoSuchAlgorithmException e) {
				throw new IllegalStateException(e);
			}
		}
		return keyHash;
	}

	private String keyHash;

	public void setRootClass(String clazz) {
		this.rootClazz = clazz;
	}
	public String getRootClass() {
		return this.rootClazz;
	}

	public int getOwner() {
		return this.owner;
	}

	public String getName() {
		return path;
	}

	/**
	 * Module de test : fichier `*.test.leek` (ou `*.test` quand le système de fichiers nomme sans
	 * extension). Lui seul porte des `@test` ; il n'est importé que par un autre module de test,
	 * donc jamais compilé dans une IA de combat.
	 */
	public boolean isTestModule() {
		return path != null && (path.endsWith(".test.leek") || path.endsWith(".test"));
	}

	public String toJson() {
		ObjectNode json = Json.createObject();
		json.putPOJO("path", path);
		json.putPOJO("timestamp", timestamp);
		json.putPOJO("version", version);
		json.putPOJO("strict", strict);
		// context.toJson(json);
		return json.toString();
	}

	public AI compile(Options options) throws LeekScriptException, LeekCompilerException {

		// System.out.println("LeekScript compile AI " + this.getPath() + " timestamp : " + this.getTimestamp() + " options " + options);

		LeekScript.getFileSystem().loadDependencies(this);

		AI ai = JavaCompiler.compile(this, options);
		if (!options.enableRAM()) ai.disableRamTracking();
		return ai;
	}

	public void clearErrors() {
		this.errors.clear();
	}

	public LexicalParserTokenStream getTokenStream() {
		return tokens.get();
	}

	public void setTokenStream(LexicalParserTokenStream tokens) {
		this.tokens.set(tokens);
		this.lexedVersion = tokens != null ? tokens.getVersion() : 0;
	}

	/** Retire `expected` s'il est encore le flux du fichier, qui reste lexé dans sa version. */
	public void clearTokenStream(LexicalParserTokenStream expected) {
		this.tokens.compareAndSet(expected, null);
	}

	/** Cf lexedVersion. */
	public int getLexedVersion() {
		return lexedVersion;
	}

	/** Version où lexer le fichier hors compilation : celle de ses jetons, sinon celle de son pragma. */
	public int versionToLex() {
		int lexed = lexedVersion;
		return lexed != 0 ? lexed : PragmaParser.readVersion(this);
	}

	/** Le fichier passe pour lexé dans `version` s'il ne l'a jamais été, sans garder de jetons. */
	public void markLexedIfAbsent(int version) {
		LEXED_VERSION.compareAndSet(this, 0, version);
	}

	/**
	 * Pose `stream` si le fichier n'a pas encore de jetons, et rend ceux qu'il porte alors. Pour qui
	 * lit le fichier sans le verrou des compilations (le graphe des includes) : les jetons d'une
	 * compilation en cours ne sont jamais remplacés.
	 */
	public LexicalParserTokenStream setTokenStreamIfAbsent(LexicalParserTokenStream stream) {
		var current = tokens.compareAndExchange(null, stream);
		if (current != null) return current;
		markLexedIfAbsent(stream.getVersion());
		return stream;
	}

	/** Le fichier a des jetons. Ils peuvent n'être que lexés (graphe des includes) : cf hasBeenAnalyzed. */
	public boolean hasBeenParsed() {
		return tokens.get() != null;
	}

	/**
	 * Les jetons actuels du fichier portent les expressions d'une analyse de l'éditeur allée au bout,
	 * que lisent le survol et les références (cf LexicalParserTokenStream.Analysis). L'état suit les
	 * jetons : des jetons remplacés ou retirés ne sont plus analysés.
	 */
	public boolean hasBeenAnalyzed() {
		var current = tokens.get();
		return current != null && current.getAnalysis() == LexicalParserTokenStream.Analysis.ANALYZED;
	}

	/**
	 * Le survol ou les références doivent d'abord analyser le fichier : pas de jetons, ou des jetons
	 * qu'aucune analyse de l'éditeur n'a encore tentés. Une analyse coupée sur ces jetons n'est pas
	 * refaite : le survol rend ce qu'il peut, jusqu'aux prochains jetons.
	 */
	public boolean needsAnalysis() {
		var current = tokens.get();
		return current == null || current.getAnalysis() == LexicalParserTokenStream.Analysis.NONE;
	}

	public Hover hover(int line, int column) {
		var token = getTokenStream().atLocation(line, column);
		if (token == null) {
			return null;
		}

		if (token.getExpression() != null) {
			return token.getExpression().hover(token);
		}

		return new Hover(token.getLocation(), token.getWord());
	}

	public Complete complete(int line, int column) {
		// Find token
		var token = getTokenStream().atLocation(line, column);
		if (token == null) return null;

		if (token.getExpression() != null) {
			return token.getExpression().complete(token);
		}

		return new Complete(Type.VOID);
	}

	@Override
	public String toString() {
		return getName();
	}

	public boolean isStrict() {
		return strict;
	}

	public void setIncludedAIs(Set<AIFile> includedAIs) {
		this.includedAIs = includedAIs;
	}

	public Set<AIFile> getIncludedAIs() {
		return includedAIs;
	}

	public void setUserClasses(List<ClassDeclarationInstruction> classes) {
		this.userClasses = classes;
	}

	public List<ClassDeclarationInstruction> getUserClasses() {
		return userClasses;
	}

	public List<Location> references(int line, int column, Set<AIFile> filesToSearch) {
		var token = getTokenStream().atLocation(line, column);
		if (token == null || token.getExpression() == null) {
			return List.of();
		}

		var hover = token.getExpression().hover(token);
		Location definedLocation = hover.defined != null ? hover.defined : token.getLocation();

		var definedLocations = new ArrayList<Location>();
		definedLocations.add(definedLocation);
		collectInheritedMethodLocations(token, definedLocation, filesToSearch, definedLocations);

		String word = token.getWord();
		List<Location> results = new ArrayList<>();

		for (AIFile file : filesToSearch) {
			var fileTokens = file.getTokenStream();
			if (fileTokens == null) continue;
			for (Token t : fileTokens.getTokens()) {
				if (!t.getWord().equals(word)) continue;
				if (t.getExpression() == null) continue;
				if (definedLocations.stream().anyMatch(dl -> t.getLocation().sameStart(dl))) continue;
				var h = t.getExpression().hover(t);
				Location target = h.defined != null ? h.defined : t.getLocation();
				if (definedLocations.stream().anyMatch(dl -> target.sameStart(dl))) {
					results.add(t.getLocation());
				}
			}
		}

		return results;
	}

	private void collectInheritedMethodLocations(Token token, Location definedLocation, Set<AIFile> filesToSearch, List<Location> locations) {
		String methodName = token.getWord();

		// Restreint aux variables CLASS : les champs statiques portent désormais
		// aussi leur classDeclaration (pour le pliage de constantes) et ne doivent
		// pas être confondus avec un nom de classe ici.
		if (token.getExpression() instanceof LeekVariable v && v.getVariableType() == LeekVariable.VariableType.CLASS && v.getClassDeclaration() != null) {
			return;
		}

		var allClasses = new ArrayList<ClassDeclarationInstruction>();
		for (AIFile file : filesToSearch) {
			if (file.userClasses != null) {
				allClasses.addAll(file.userClasses);
			}
		}

		ClassDeclarationInstruction defClass = null;
		for (var cls : allClasses) {
			var mv = cls.getMethodVariables().get(methodName);
			if (mv != null && mv.getLocation() != null && mv.getLocation().sameStart(definedLocation)) {
				defClass = cls;
				break;
			}
			var smv = cls.getStaticMethodVariables().get(methodName);
			if (smv != null && smv.getLocation() != null && smv.getLocation().sameStart(definedLocation)) {
				defClass = cls;
				break;
			}
		}
		if (defClass == null) return;

		var parent = defClass.getParent();
		while (parent != null) {
			var member = parent.getMember(methodName);
			if (member != null) {
				locations.add(member.getLocation());
			}
			parent = parent.getParent();
		}

		var hierarchy = new HashSet<ClassDeclarationInstruction>();
		hierarchy.add(defClass);
		boolean changed = true;
		while (changed) {
			changed = false;
			for (var cls : allClasses) {
				if (cls.getParent() == null) continue;
				if (!hierarchy.contains(cls.getParent())) continue;
				if (hierarchy.contains(cls)) continue;
				hierarchy.add(cls);
				var member = cls.getMember(methodName);
				if (member != null) {
					locations.add(member.getLocation());
				}
				changed = true;
			}
		}
	}

	public List<Location> constructorReferences(int line, int column, int paramCount, Set<AIFile> filesToSearch) {
		var token = getTokenStream().atLocation(line, column);
		if (token == null) return List.of();

		Location classLocation = null;
		// Variables CLASS seulement : les champs statiques portent désormais aussi
		// leur classDeclaration (pliage de constantes) et prendraient sinon la
		// Location de la classe entière.
		if (token.getExpression() instanceof LeekVariable v && v.getVariableType() == LeekVariable.VariableType.CLASS && v.getClassDeclaration() != null) {
			classLocation = v.getClassDeclaration().getLocation();
		} else if (token.getExpression() != null) {
			classLocation = token.getLocation();
		}
		if (classLocation == null) return List.of();

		List<Location> results = new ArrayList<>();
		var seen = new HashSet<LeekFunctionCall>();
		for (AIFile file : filesToSearch) {
			var fileTokens = file.getTokenStream();
			if (fileTokens == null) continue;
			for (Token t : fileTokens.getTokens()) {
				if (!(t.getExpression() instanceof LeekFunctionCall call)) continue;
				if (!call.isConstructorCall()) continue;
				if (call.getParameterCount() != paramCount) continue;
				if (seen.contains(call)) continue;
				var calledExpr = call.getCallExpression();
				if (calledExpr instanceof LeekVariable v && v.getClassDeclaration() != null) {
					if (v.getClassDeclaration().getLocation() != null && v.getClassDeclaration().getLocation().sameStart(classLocation)) {
						seen.add(call);
						results.add(v.getLocation());
					}
				}
			}
		}
		return results;
	}

	public Options getOptions() {
		return new Options(version, strict, true, true, null, true);
	}
}
