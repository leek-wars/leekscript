package leekscript.compiler;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import leekscript.common.Annotation;
import leekscript.common.AccessLevel;
import leekscript.common.Error;
import leekscript.common.FunctionType;
import leekscript.common.LanguageFeature;
import leekscript.common.Type;
import leekscript.common.TypeVariable;
import leekscript.compiler.AnalyzeError.AnalyzeErrorLevel;
import leekscript.compiler.bloc.AbstractLeekBlock;
import leekscript.compiler.bloc.AnonymousFunctionBlock;
import leekscript.compiler.bloc.ClassMethodBlock;
import leekscript.compiler.bloc.ConditionalBloc;
import leekscript.compiler.bloc.DoWhileBlock;
import leekscript.compiler.bloc.ForBlock;
import leekscript.compiler.bloc.ForeachBlock;
import leekscript.compiler.bloc.ForeachKeyBlock;
import leekscript.compiler.bloc.FunctionBlock;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.bloc.TestEntry;
import leekscript.compiler.bloc.ScopeBlock;
import leekscript.compiler.bloc.SwitchBlock;
import leekscript.compiler.bloc.WhileBlock;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.Expression;
import leekscript.compiler.expression.LeekAnonymousFunction;
import leekscript.compiler.expression.LeekArray;
import leekscript.compiler.expression.LegacyLeekArray;
import leekscript.compiler.expression.LeekBigInteger;
import leekscript.compiler.expression.LeekBoolean;
import leekscript.compiler.expression.LeekCompoundType;
import leekscript.compiler.expression.LeekExpression;
import leekscript.compiler.expression.ConstantFolder;
import leekscript.compiler.expression.LeekExpressionException;
import leekscript.compiler.expression.LeekFunctionCall;
import leekscript.compiler.expression.LeekInterval;
import leekscript.compiler.expression.LeekMap;
import leekscript.compiler.expression.LeekMatch;
import leekscript.compiler.expression.LeekNull;
import leekscript.compiler.expression.LeekNumber;
import leekscript.compiler.expression.LeekObject;
import leekscript.compiler.expression.LeekParameterType;
import leekscript.compiler.expression.LeekParenthesis;
import leekscript.compiler.expression.LeekSet;
import leekscript.compiler.expression.LeekString;
import leekscript.compiler.expression.LeekType;
import leekscript.compiler.expression.LeekVariable;
import leekscript.compiler.expression.Operators;
import leekscript.compiler.expression.LeekVariable.VariableType;
import leekscript.compiler.instruction.BlankInstruction;
import leekscript.compiler.instruction.ClassDeclarationInstruction;
import leekscript.compiler.instruction.LeekBreakInstruction;
import leekscript.compiler.instruction.LeekContinueInstruction;
import leekscript.compiler.instruction.LeekExpressionInstruction;
import leekscript.compiler.instruction.LeekGlobalDeclarationInstruction;
import leekscript.compiler.instruction.LeekReturnInstruction;
import leekscript.compiler.instruction.LeekVariableDeclarationInstruction;

public class WordCompiler {

	private static final List<Token> NO_ANNOTATIONS = List.of();

	private MainLeekBlock mMain;
	// Module v5 en cours de compilation (par défaut le module principal). Les
	// fichiers importés reçoivent leur propre Module via setModule().
	private leekscript.compiler.bloc.Module mModule;
	// `export` rencontré : la prochaine déclaration top-level sera exportée.
	// mPendingExport = firstPass ; mExporting = secondPass (en cours de compileWord).
	private boolean mPendingExport = false;
	private boolean mExporting = false;
	// supprime la détection de lambda pour le PROCHAIN readExpression (motif de match :
	// `ident -> expr` doit se lire comme un motif, pas comme la lambda `ident => expr`). Consommé
	// (remis à false) dès l'entrée de readExpression → n'affecte que l'appel de tête, pas les imbriqués.
	private boolean mSuppressLambda = false;
	/** Posé par readStatementExpression, consommé dès l'entrée de readExpression comme mSuppressLambda. */
	private boolean mStatementExpression = false;
	private AbstractLeekBlock mCurentBlock;
	private AbstractLeekBlock mCurrentFunction;
	private ClassDeclarationInstruction mCurrentClass;
	private LexicalParserTokenStream mTokens;

	// Purity tracking for @pure verification. Side effects and call edges are
	// recorded per function during analyze(), then resolved transitively after
	// the whole program is analyzed (a callee may be analyzed after its caller).
	private final ArrayList<AbstractLeekBlock> mCallers = new ArrayList<>();
	private final ArrayList<PureCall> mDeferredPureCalls = new ArrayList<>();
	private record PureCall(FunctionBlock callee, Location location) {}
	private int mLine;
	// Classes du fichier, même définies plus loin. Première passe seulement, null sinon (cf eatPrimaryType)
	private Set<String> mFileClasses = null;
	private AIFile mAI = null;
	private final int version;
	// Version du lexer, celle du fichier pour un include
	private final int lexVersion;
	private final Options options;

	public WordCompiler(AIFile ai, int version, Options options) {
		this(ai, version, version, options);
	}

	/**
	 * `lexVersion` : un include se compile dans la version de son includer, mais se lexe dans la sienne,
	 * comme le graphe des includes qui le lit avant toute compilation (cf IncludeGraph.extractReferences).
	 */
	public WordCompiler(AIFile ai, int version, int lexVersion, Options options) {
		mAI = ai;
		this.version = version;
		this.lexVersion = lexVersion;
		this.options = options;
	}

	private void parse() throws LeekCompilerException {
		var tokens = mAI.getTokenStream();
		// Des jetons lexés dans une autre version (par l'includer d'une autre version) ne servent pas :
		// le résultat dépendrait de qui a lu le fichier en premier
		if (tokens == null || tokens.getVersion() != lexVersion) {
			var parser = new LexicalParser(mAI, lexVersion);
			// Jetons lâchés d'un lexage dans cette version (cf AIFile.getLexedVersion) : relus comme s'ils
			// étaient gardés, sans redire leurs erreurs de lexique
			boolean released = tokens == null && mAI.getLexedVersion() == lexVersion;
			tokens = parser.parse(released ? error -> {} : error -> mAI.getErrors().add(error));
			mAI.setTokenStream(tokens);
		}
		mTokens = tokens;
		if (mMain != null) mMain.recordTokens(mAI, mTokens);
	}

	// Compteur incrémenté à chaque check. On ne consulte l'horloge que tous les 1024
	// appels — la précision du timeout passe de ~1ms à ~quelques ms (négligeable
	// pour un timeout de plusieurs secondes), mais on économise ~30k currentTimeMillis()
	// par compile de Quantum.
	private int interruptCounter = 0;
	public boolean isInterrupted() {
		if ((++interruptCounter & 0x3ff) != 0) return false;
		return System.currentTimeMillis() - mMain.getCompiler().getAnalyzeStart() > IACompiler.TIMEOUT_MS;
	}

	public void checkInterrupted() throws LeekCompilerException {
		if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);
	}

	// Vrai si `b` suit immédiatement `a` dans le source (aucun espace entre les deux),
	// utilisé pour distinguer `a?[i]` (accès optionnel) de `a ? [i] : [j]` (ternaire).
	private static boolean adjacent(Token a, Token b) {
		var la = a.getLocation();
		var lb = b.getLocation();
		return la.getEndLine() == lb.getStartLine() && lb.getStartColumn() == la.getEndColumn() + 1;
	}

	// Le token `i` (relatif au curseur) est-il le `?` d'un opérateur `a ?: b` (LS4+) ?
	// Le `:` doit être collé au `?` : `a ? : b` reste un ternaire incomplet.
	private boolean isElvis(int i) {
		if (getVersion() < 4) return false;
		var question = mTokens.get(i);
		var colon = mTokens.get(i + 1);
		return question.getType() == TokenType.OPERATOR && question.getWord().equals("?")
				&& colon.getType() == TokenType.OPERATOR && colon.getWord().equals(":")
				&& adjacent(question, colon);
	}

	// Le `?` à la position courante possède-t-il un `:` de ternaire ? On scanne en
	// avant à profondeur de parenthésage 0 : le premier `:` non apparié à un `?`
	// imbriqué appartient à ce `?`, c'est donc un ternaire et pas un accès `a?[b]`.
	// Sert à ne JAMAIS revendiquer `?[` quand le code était un ternaire compact
	// valide (`cond?[a]:[b]`) : l'accès optionnel ne prend que des séquences qui
	// auraient sinon été des erreurs (ternaire sans `:`). Les `:` de tranche
	// (`a?[0:1]`) et les `,`/`:` de littéraux sont à profondeur > 0, donc ignorés.
	private boolean ternaryColonAhead() {
		int depth = 0;
		int pendingQuestion = 0;
		for (int i = 1; ; i++) {
			var token = mTokens.get(i);
			var type = token.getType();
			if (type == TokenType.END_OF_FILE) return false;
			if (type == TokenType.BRACKET_LEFT || type == TokenType.PAR_LEFT || type == TokenType.ACCOLADE_LEFT) {
				depth++;
			} else if (type == TokenType.BRACKET_RIGHT || type == TokenType.PAR_RIGHT || type == TokenType.ACCOLADE_RIGHT) {
				if (depth == 0) return false; // fermeture du contexte englobant : fin d'expression
				depth--;
			} else if (depth == 0) {
				if (type == TokenType.END_INSTRUCTION || type == TokenType.VIRG) return false;
				if (isElvis(i)) {
					i++; // `?:` n'ouvre ni ne ferme de ternaire
				} else if (type == TokenType.OPERATOR && token.getWord().equals("?")) {
					// Seul un vrai `?` de ternaire ouvre un niveau. `?.` (chaînage
					// optionnel) et `?[` (accès optionnel collé) n'en sont pas : les
					// compter ferait consommer à tort le `:` du ternaire englobant.
					var next = mTokens.get(i + 1);
					boolean notTernary = next.getType() == TokenType.DOT
							|| (next.getType() == TokenType.BRACKET_LEFT && adjacent(token, next));
					if (!notTernary) pendingQuestion++;
				} else if (type == TokenType.OPERATOR && token.getWord().equals(":")) {
					if (pendingQuestion == 0) return true; // ce `:` est à nous → ternaire
					pendingQuestion--;
				}
			}
		}
	}

	// Dans la borne de fin d'un intervalle, le `[` à `offset` ferme d'ordinaire l'intervalle
	// (`[1..x[`). C'est un accès indexé (`[t[0]..t[1]]`, `[0..t[i][`) quand il est collé à un index
	// non vide (comme `a?[i]`), sans `,`, `;` ni mot-clé d'instruction à son niveau, et que son `]`
	// est suivi de `]` ou `[` : lu comme une fermeture, ce code était une erreur. On ne fait que
	// regarder les tokens. Une seule pile pour les trois sortes de crochets : un crochet
	// d'intervalle plus loin (`]1..5]`) casse l'appariement, ce que la table du lexer, une pile
	// par sorte, ne verrait pas.
	private boolean bracketIsIndexInInterval(int offset) {
		var first = mTokens.get(offset + 1);
		if (!adjacent(mTokens.get(offset), first) || first.getType() == TokenType.BRACKET_RIGHT) return false;
		var open = new ArrayList<TokenType>();
		for (int i = offset; ; i++) {
			var type = mTokens.get(i).getType();
			switch (type) {
				case BRACKET_LEFT, PAR_LEFT, ACCOLADE_LEFT -> open.add(type);
				case BRACKET_RIGHT, PAR_RIGHT, ACCOLADE_RIGHT -> {
					var expected = type == TokenType.BRACKET_RIGHT ? TokenType.BRACKET_LEFT : type == TokenType.PAR_RIGHT ? TokenType.PAR_LEFT : TokenType.ACCOLADE_LEFT;
					if (open.remove(open.size() - 1) != expected) return false;
					if (open.isEmpty()) {
						var next = mTokens.get(i + 1).getType();
						return next == TokenType.BRACKET_RIGHT || next == TokenType.BRACKET_LEFT;
					}
				}
				case END_OF_FILE -> { return false; }
				case END_INSTRUCTION, VIRG, VAR, GLOBAL, RETURN, IF, FOR, WHILE, DO, BREAK, CONTINUE, INCLUDE -> {
					if (open.size() == 1) return false;
				}
				default -> {}
			}
		}
	}

	// Le `{` courant (début d'instruction) ouvre-t-il un littéral objet plutôt qu'un bloc ?
	// Oui pour `{}` suivi de ce qui prolonge une expression (opérateur, `in`, `not in`,
	// `as`, `is`, `.`, `[`, `(`) et pour `{ clé :` (clé = nom, chaîne ou nombre) ; sinon bloc.
	private boolean objectLiteralAhead() {
		var first = mTokens.get(1);
		var second = mTokens.get(2);
		if (first.getType() == TokenType.ACCOLADE_RIGHT) {
			return switch (second.getType()) {
				case OPERATOR, DOT, BRACKET_LEFT, PAR_LEFT, IN, AS -> true;
				case NOT -> mTokens.get(3).getType() == TokenType.IN;
				case STRING -> second.getWord().equals("is");
				default -> false;
			};
		}
		var key = first.getType();
		return (key == TokenType.STRING || key == TokenType.VAR_STRING || key == TokenType.NUMBER)
				&& second.getType() == TokenType.OPERATOR && second.getWord().equals(":");
	}

	public void readCode() throws LeekCompilerException {

		// Packages : graphe des `depends` vérifié avant toute compilation
		if (LanguageFeature.MODULES.enabledIn(version)) mMain.checkPackages(this);
		firstPass();
		// Imports d'un cycle : liés une fois toutes les premières passes faites
		mMain.resolvePendingImports();

		// Classes pré-définies :
		// System.out.println(mMain.getDefinedClasses());

		secondPass();
		// API des packages : entièrement typée
		if (LanguageFeature.MODULES.enabledIn(version)) mMain.checkPackageApis(this);
	}

	// En-tête de package (v5) : avant toute autre instruction du fichier, cf Package
	private boolean mHeaderClosed = false;

	/**
	 * Consomme une ligne d'en-tête `package <nom>`, `depends <alias> from "<dossier>"` ou `depends
	 * test <alias> from "<dossier>"` au niveau principal (déjà lue par Package.read) et signale une
	 * ligne mal placée. Faux pour toute autre instruction, qui ferme l'en-tête.
	 */
	private boolean packageHeader() throws LeekCompilerException {
		if (mCurentBlock != mMain || !LanguageFeature.MODULES.enabledIn(version)) return false;
		var token = mTokens.get();
		java.util.function.IntFunction<Token> at = mTokens::get;
		boolean isPackage = Package.isPackageLine(at, 0);
		int dependsLength = Package.dependsLineLength(at, 0);
		if (!isPackage && dependsLength == 0) {
			mHeaderClosed = true;
			return false;
		}
		// `package` et `depends test` : seulement en tête d'un package.leek (le package du programme
		// n'a pas de dossier `test/`) ; `depends` : en tête d'un package.leek ou du fichier d'entrée
		// d'un programme (hors de tout package)
		boolean root = Package.isRootFile(mAI);
		boolean programEntry = mAI == mMain.getMainModule().getFile() && mMain.packageOf(mAI).isProgram();
		boolean rootOnly = isPackage || dependsLength == Package.TEST_DEPENDS_LENGTH;
		boolean allowed = !mHeaderClosed && (rootOnly ? root : root || programEntry);
		if (!allowed) {
			var word = dependsLength == Package.TEST_DEPENDS_LENGTH ? token.getWord() + " " + mTokens.get(1).getWord() : token.getWord();
			addError(new AnalyzeError(token, AnalyzeErrorLevel.ERROR, Error.PACKAGE_HEADER_MISPLACED, new String[] { word }));
		}
		for (int i = isPackage ? 2 : dependsLength; i > 0; i--) mTokens.skip();
		if (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.END_INSTRUCTION) mTokens.skip();
		return true;
	}

	/**
	 * Recherche des includes, globales, classes et fonctions utilisateur
	 */
	public void firstPass() throws LeekCompilerException {
		try {
			parse();
			mTokens.reset();

			// Pré-collecte des noms de classes : distingue `global <Type> <nom>` de
			// `global <nom>` (deux instructions accolées)
			mFileClasses = new HashSet<>();
			while (mTokens.hasMoreTokens()) {
				if (isClassKeyword(mTokens.get().getType()) && mTokens.get(1).getType() == TokenType.STRING
						&& isClassHeaderNext(mTokens.get(2))) {
					mFileClasses.add(mTokens.get(1).getWord());
				}
				mTokens.skip();
			}
			mTokens.reset();

			while (mTokens.hasMoreTokens()) {

				if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);

				// Cache du token courant : getType() était appelé 4× par itération.
				TokenType tt = mTokens.get().getType();

				if (tt == TokenType.INCLUDE) {
					var token = mTokens.eat();
					if (rejectIncludeInV5(token)) continue;
					// On vérifie qu'on est dans le bloc principal
					if (!mCurentBlock.equals(mMain)) throw new LeekCompilerException(mTokens.get(), Error.INCLUDE_ONLY_IN_MAIN_BLOCK);
					// Sans parenthèse, la seconde passe dit ce qui ne va pas, à sa place dans le
					// fichier : le mot-clé pris pour un nom (`var include = 1`) ou la parenthèse
					if (mTokens.get().getType() != TokenType.PAR_LEFT) continue;
					mTokens.skip();

					if (mTokens.get().getType() != TokenType.VAR_STRING) throw new LeekCompilerException(mTokens.get(), Error.AI_NAME_EXPECTED);

					String iaName = mTokens.eat().getWord();
					iaName = iaName.substring(1, iaName.length() - 1);

					if (!mMain.includeAIFirstPass(this, iaName)) {
						var location = new Location(token.getLocation(), mTokens.get().getLocation());
						addError(new AnalyzeError(location, AnalyzeErrorLevel.ERROR, Error.AI_NOT_EXISTING, new String[] { iaName }));
					}

					if (mTokens.eat().getType() != TokenType.PAR_RIGHT) throw new LeekCompilerException(mTokens.get(), Error.CLOSING_PARENTHESIS_EXPECTED);

				} else if (tt == TokenType.GLOBAL) {
					boolean exported = mPendingExport; // `export global` : globale exportée du module
					mPendingExport = false;
					mTokens.skip();
					eatType(true, false);
					var global = mTokens.eat();
					// System.out.println("global = " + global.getWord() + " " + global.getLine());
					if (!isGlobalAvailable(global) || mMain.hasDeclaredGlobal(global.getWord()) || !declareTopLevel(global)) {
						addError(new AnalyzeError(global, AnalyzeErrorLevel.ERROR, Error.VARIABLE_NAME_UNAVAILABLE, new String[] { global.getWord() }));
					} else {
						if (mModule.isMain()) mMain.addGlobal(global.getWord());
						if (exported) mModule.addExportedVar(global.getWord());
					}
					if (mTokens.get().getWord().equals("=")) {
						mTokens.skip();
						readExpression(true);
					}
					while (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.VIRG) {
						mTokens.skip();
						global = mTokens.eat();
						if (!isGlobalAvailable(global) || mMain.hasDeclaredGlobal(global.getWord()) || !declareTopLevel(global)) {
							addError(new AnalyzeError(global, AnalyzeErrorLevel.ERROR, Error.VARIABLE_NAME_UNAVAILABLE, new String[] { global.getWord() }));
						} else {
							if (mModule.isMain()) mMain.addGlobal(global.getWord());
							if (exported) mModule.addExportedVar(global.getWord());
						}
						if (mTokens.get().getWord().equals("=")) {
							mTokens.skip();
							readExpression(true);
						}
					}
				} else if (tt == TokenType.FUNCTION) {
					var functionToken = mTokens.eat();
					var funcName = mTokens.eat();
					if (funcName.getWord().equals("(") || funcName.getWord().equals("<")) {
						continue;
					}
					if (!isAvailable(funcName, false) || !declareTopLevel(funcName)) {
						throw new LeekCompilerException(mTokens.get(), Error.FUNCTION_NAME_UNAVAILABLE);
					}
					// Sauter les paramètres de type génériques `name<T, U>` (version >= 5) :
					// au firstPass on ne compte que les paramètres, pas besoin de les résoudre.
					if (LanguageFeature.GENERICS.enabledIn(getVersion()) && mTokens.get().getType() == TokenType.OPERATOR && mTokens.get().getWord().equals("<")) {
						while (mTokens.hasMoreTokens() && !mTokens.get().getWord().startsWith(">")) {
							mTokens.skip();
						}
						if (mTokens.hasMoreTokens()) mTokens.skip(); // '>'
					}
					if (mTokens.eat().getType() != TokenType.PAR_LEFT) {
						if (functionToken.getWord().equals("Function")) {
							// Déclaration de type
							mTokens.unskip();
							continue;
						} else {
							addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.OPENING_PARENTHESIS_EXPECTED));
						}
					}
					int param_count = 0;
					while (mTokens.hasMoreTokens() && mTokens.get().getType() != TokenType.PAR_RIGHT) {

						if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);

						if (mTokens.get().getType() == TokenType.OPERATOR && mTokens.get().getWord().equals("@")) {
							mTokens.skip();
						}
						mTokens.skip();
						param_count++;

						// Skip default value expression (= expr). On utilise le cache
						// de matching brackets pour sauter en O(1) au-dessus des
						// sous-expressions ((), [], {}) au lieu de compter la profondeur.
						if (mTokens.hasMoreTokens() && mTokens.get().getWord().equals("=")) {
							mTokens.skip(); // skip =
							while (mTokens.hasMoreTokens()) {
								var type = mTokens.get().getType();
								if (type == TokenType.PAR_LEFT || type == TokenType.BRACKET_LEFT || type == TokenType.ACCOLADE_LEFT) {
									int openIdx = mTokens.getCursor();
									int closeIdx = mTokens.getMatchingBracket(openIdx);
									if (closeIdx > openIdx) {
										mTokens.setCursor(closeIdx + 1);
										continue;
									}
									// fallback : skip juste le `(` et continue
									mTokens.skip();
								} else if (type == TokenType.PAR_RIGHT || type == TokenType.BRACKET_RIGHT || type == TokenType.ACCOLADE_RIGHT) {
									break; // on est à la profondeur 0 → fin du default value
								} else if (type == TokenType.VIRG) {
									break; // virgule de séparation de params
								} else {
									mTokens.skip();
								}
							}
						}

						if (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.VIRG) {
							mTokens.skip();
						}
					}
					if (mTokens.hasMoreTokens() && mTokens.eat().getType() != TokenType.PAR_RIGHT) {
						addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.PARENTHESIS_EXPECTED_AFTER_PARAMETERS));
					}

					mMain.addFunctionDeclaration(mModule.prefix() + funcName.getWord(), param_count);
					if (mPendingExport) {
						mModule.addExportedFunction(funcName.getWord());
						mPendingExport = false;
					}

					// firstPass ne cherche que les declarations top-level. Le body
					// de la fonction n'en contient pas (les anonymous functions et
					// blocs nested ne sont jamais visibles ici). On skip jusqu'au }
					// matchant — sinon le main loop walkait le body token par token
					// via le else { skip; } (~45% du temps de firstPass sur Quantum).
					skipToMatchingBraceFirstPass();

				} else if (isClassKeyword(tt)) {

					boolean exportedClass = mPendingExport; // `export class`
					mPendingExport = false;
					mTokens.skip();
					if (mTokens.hasMoreTokens()) {
						var className = mTokens.eat();

						if (className.getType() == TokenType.STRING) {

							if (mMain.getDefinedClass(className.getWord(), mModule) != null || !declareTopLevel(className)) {
								throw new LeekCompilerException(className, Error.VARIABLE_NAME_UNAVAILABLE, new String[] { className.getWord() });
							}

							var clazz = new ClassDeclarationInstruction(className, mLine, mAI, false, getMainBlock());
							if (tt == TokenType.ENUM) {
								clazz.setEnum();
								mMain.setHasEnums();
								// Le genre des valeurs, connu avant les types qui nomment l'enum : celui de la
								// première (une enum de chaînes donne une valeur à chaque constante)
								if (mTokens.get().getType() == TokenType.ACCOLADE_LEFT && mTokens.get(2).getWord().equals("=")) {
									int i = 3;
									while (mTokens.get(i).getType() == TokenType.PAR_LEFT) i++;
									if (mTokens.get(i).getType() == TokenType.VAR_STRING) clazz.setEnumValueType(Type.STRING);
								}
							}
							clazz.setModule(mModule); // module v5 (préfixe le nom de codegen)
							mMain.defineClass(clazz);
							if (exportedClass) mModule.addExportedClass(className.getWord());
						}
					}
					// Pareil pour le body de classe : skipper jusqu'à la } matchante.
					skipToMatchingBraceFirstPass();
				} else if (tt == TokenType.EXPORT) {
					// v5 modules : `export` préfixe une déclaration top-level. On le
					// consomme et on mémorise que la prochaine déclaration est exportée
					// (consommé par la branche FUNCTION ; 3b = fonctions seulement).
					if (!LanguageFeature.MODULES.enabledIn(getVersion())) {
						addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.KEYWORD_UNEXPECTED));
					}
					mTokens.skip();
					if (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.ACCOLADE_LEFT) {
						importStatement(true, true); // `export { a } from "x"`
					} else {
						mPendingExport = true;
					}
				} else if (tt == TokenType.IMPORT) {
					importStatement(true, false);
				} else if (mPendingExport && tt == TokenType.OPERATOR && mTokens.get().getWord().equals("@") && mTokens.get(1).getType() == TokenType.STRING) {
					// `export @annotation function f` : l'annotation ne consomme pas l'export en attente
					mTokens.skip();
					mTokens.skip();
				} else if (mPendingExport && (tt == TokenType.VAR || eatType(false, false) != null && mTokens.get().getType() == TokenType.STRING)) {
					// `export var x [= e] [, y ...]` ou `export integer x …` : on enregistre les noms
					// exportés du module (pour le binding d'import) ; le champ lui-même est créé au
					// secondPass. firstPass ne suit les var QUE quand elles sont exportées.
					mPendingExport = false;
					if (tt == TokenType.VAR) mTokens.skip(); // var (le type, lui, est déjà consommé)
					while (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.STRING) {
						if (!declareTopLevel(mTokens.get())) {
							addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.VARIABLE_NAME_UNAVAILABLE, new String[] { mTokens.get().getWord() }));
						}
						mModule.addExportedVar(mTokens.get().getWord());
						mTokens.skip();
						if (mTokens.hasMoreTokens() && mTokens.get().getWord().equals("=")) {
							mTokens.skip();
							readExpression(true);
						}
						if (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.VIRG) {
							mTokens.skip();
							continue;
						}
						break;
					}
					if (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.END_INSTRUCTION) mTokens.skip();
				} else {
					// `export` suivi d'autre chose qu'une fonction (ex: `export var`) :
					// firstPass ne suit pas ces déclarations, on évite que le flag fuite
					// vers la prochaine fonction.
					mPendingExport = false;
					mTokens.skip();
				}
			}

		} catch (IndexOutOfBoundsException e) {
			e.printStackTrace(System.out);
			addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.END_OF_SCRIPT_UNEXPECTED));
		} finally {
			mFileClasses = null;
		}
	}

	/**
	 * Skip jusqu'à l'accolade fermante du body courant. Utilisé dans firstPass
	 * pour passer outre le corps des function/class — firstPass ne s'intéresse
	 * qu'aux declarations top-level, le contenu du body ne lui apporte rien.
	 *
	 * Utilise le cache de matching brackets précalculé par LexicalParser pour
	 * sauter en O(1) au `}` matchant, au lieu de compter la profondeur token par
	 * token. Tombe sur le slow path si pas de match (code mal formé).
	 */
	private void skipToMatchingBraceFirstPass() {
		// Étape 1 : trouver le `{` (ou abandonner sur `;` / EOF / autre top-level)
		while (mTokens.hasMoreTokens()) {
			var t = mTokens.get().getType();
			if (t == TokenType.ACCOLADE_LEFT) break;
			if (t == TokenType.END_INSTRUCTION) return; // forward decl
			// Si on tombe sur un autre token top-level avant le `{`, c'est qu'il
			// n'y a pas de body — on laisse le main loop reprendre.
			if (t == TokenType.INCLUDE || t == TokenType.GLOBAL
					|| t == TokenType.FUNCTION || t == TokenType.CLASS) return;
			mTokens.skip();
		}
		if (!mTokens.hasMoreTokens()) return;
		// Étape 2 : skip en O(1) via la table de matching pré-calculée à la lex.
		int openIdx = mTokens.getCursor();
		int closeIdx = mTokens.getMatchingBracket(openIdx);
		if (closeIdx > openIdx) {
			mTokens.setCursor(closeIdx + 1); // skip past the closing }
		} else {
			// Fallback (brackets non balancées) : compteur à l'ancienne.
			mTokens.skip();
			int depth = 1;
			while (mTokens.hasMoreTokens() && depth > 0) {
				var t = mTokens.get().getType();
				if (t == TokenType.ACCOLADE_LEFT) depth++;
				else if (t == TokenType.ACCOLADE_RIGHT) depth--;
				mTokens.skip();
			}
		}
	}

	public void secondPass() throws LeekCompilerException {
		parse();
		if (mTokens == null) return;
		mTokens.reset();

		// Vraie compilation
		while (mTokens.hasMoreTokens()) {

			if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);

			// On vérifie les instructions en cours
			endCurrentInstruction();
			if (!mTokens.hasMoreTokens()) break;

			if (packageHeader()) continue;

			// Puis on lit l'instruction
			compileWord();
		}
		while (mCurentBlock.getParent() != null && !mCurentBlock.hasAccolade()) {

			if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);

			if (mCurentBlock instanceof DoWhileBlock) {
				DoWhileBlock do_block = (DoWhileBlock) mCurentBlock;
				dowhileendBlock(do_block);
				mCurentBlock = do_block.endDoWhile();
			} else {
				if (mCurentBlock.endInstruction() == mCurentBlock) {
					throw new LeekCompilerException(mTokens.get(), Error.NO_BLOC_TO_CLOSE);
				}
				mCurentBlock = mCurentBlock.endInstruction();
			}
		}
		if (!mMain.equals(mCurentBlock)) throw new LeekCompilerException(mTokens.get(), Error.OPEN_BLOC_REMAINING);

		// } catch (IndexOutOfBoundsException e) {
		// 	e.printStackTrace(System.out);
		// 	addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.END_OF_SCRIPT_UNEXPECTED));
		// }
	}

	public void analyze() throws LeekCompilerException {
		// Analyse sémantique
		mCurentBlock = mMain;
		setCurrentFunction(mMain);
		mMain.preAnalyze(this);
		mMain.analyze(this);
		resolvePurity();
	}

	/**
	 * #43 T3 (monomorphisation) — re-parse le CORPS d'une fonction dans un bloc frais
	 * {@code fresh} (variante spécialisée), à partir de la position mémorisée après le `{`.
	 * Reconstruit un AST propre (résolution des symboles dans le contexte courant) que la
	 * variante analysera UNE seule fois (pas de ré-analyse → pas de problème d'idempotence).
	 * Boucle bornée : s'arrête quand le `}` du corps referme {@code fresh} (mCurentBlock
	 * repasse au parent). Sauvegarde/restaure la position du flux + le bloc/fonction courants
	 * pour être appelable en pleine analyse (le flux de tokens n'est plus utilisé en phase
	 * d'analyse). Ne déclare rien globalement : un corps ne contient que des instructions et
	 * des fonctions anonymes inline (les fonctions/classes nommées sont réservées au bloc
	 * principal).
	 */
	public void reparseFunctionBody(leekscript.compiler.bloc.FunctionBlock fresh) throws LeekCompilerException {
		var saveTokens = mTokens;
		var saveBlock = mCurentBlock;
		var saveFunction = mCurrentFunction;
		var saveClass = mCurrentClass;
		var saveLine = mLine;
		var saveModule = mModule;
		try {
			// Les noms lus au parse (types, classes) se résolvent dans le module de la fonction
			if (fresh.getModule() != null) mModule = fresh.getModule();
			// Le corps vit dans le flux de tokens du FICHIER qui a parsé la fonction (le module
			// importé pour une fonction importée ; le fichier principal sinon). On bascule mTokens
			// sur ce flux le temps du re-parse. Pour le module principal c'est le même objet.
			mTokens = fresh.getSourceFile().getTokenStream();
			mTokens.setPosition(fresh.getBodyStart());
			mCurentBlock = fresh;
			setCurrentFunction(fresh);
			mCurrentClass = null;
			var parent = fresh.getParent();
			while (mTokens.hasMoreTokens() && mCurentBlock != parent) {
				if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);
				endCurrentInstruction();
				if (!mTokens.hasMoreTokens() || mCurentBlock == parent) break;
				compileWord();
			}
		} finally {
			mTokens = saveTokens;
			mCurentBlock = saveBlock;
			setCurrentFunction(saveFunction);
			mCurrentClass = saveClass;
			mLine = saveLine;
			mModule = saveModule;
		}
	}

	/**
	 * Profondeur maximale d'un programme : blocs imbriqués, plus hauteur de l'arbre de l'expression.
	 * L'analyse, l'écriture et la lecture même du programme sont récursives : au-delà, la pile du
	 * thread déborderait. Les IA connues montent à une centaine ; toutes les formes passent à la
	 * limite avec 768 Ko de pile (un appel en chaîne `f(1)(1)…`, le plus gourmand, compte double).
	 */
	public static final int MAX_DEPTH = 400;

	/** Longueur maximale de la valeur décimale d'un littéral big_integer, signe compris : une chaîne du pool de constantes de la JVM. */
	private static final int MAX_BIG_INTEGER_LITERAL = 65535;

	/** Lectures d'expressions en cours, les unes dans les autres. */
	private int mExpressionDepth = 0;

	/** Profondeur (blocs compris) de la plus profonde expression lue dans l'expression en cours. */
	private int mExpressionExtent = 0;

	private int blockDepth() {
		return mCurentBlock != null ? mCurentBlock.getDepth() : 0;
	}

	/** `depth` : la profondeur dans le bloc courant, ses blocs englobants s'y ajoutent. */
	private void checkDepth(int depth) throws LeekCompilerException {
		if (blockDepth() + depth > MAX_DEPTH) {
			throw new LeekCompilerException(mTokens.get(), Error.NESTING_TOO_DEEP, new String[] { String.valueOf(MAX_DEPTH) });
		}
	}

	/**
	 * Hauteur d'une expression dont `levels` niveaux sont lus (opérateurs binaires et plus longue
	 * chaîne de préfixes et suffixes d'un opérande), avec ses sous-expressions ; vérifiée avec les
	 * lectures englobantes, encore sur la pile.
	 */
	private int checkHeight(int levels) throws LeekCompilerException {
		int height = 1 + levels + Math.max(0, mExpressionExtent - blockDepth());
		checkDepth(mExpressionDepth - 1 + height);
		return height;
	}

	private void compileWord() throws LeekCompilerException {
		checkDepth(mExpressionDepth);
		mLine = mTokens.get().getStartLine();
		mMain.addInstruction();
		Token word = mTokens.get();
		// switch sur enum : tableswitch JIT-friendly vs ~17 if/else if. Sur Quantum
		// (~120k tokens compileWord-isé) les `if (word.getType() == ...)` étaient
		// dans le top des hot lines même si chaque check est trivial.
		switch (word.getType()) {
			case END_INSTRUCTION:
				mCurentBlock.setFull(true);
				mTokens.skip();
				return;
			case ACCOLADE_RIGHT:
				if (!mCurentBlock.hasAccolade() || mCurentBlock.getParent() == null) {
					addError(new AnalyzeError(word, AnalyzeErrorLevel.ERROR, Error.NO_BLOC_TO_CLOSE));
					mTokens.skip();
				} else {
					if (mCurentBlock instanceof DoWhileBlock) {
						DoWhileBlock do_block = (DoWhileBlock) mCurentBlock;
						mCurentBlock.checkEndBlock();
						mCurentBlock = mCurentBlock.getParent();
						mTokens.skip();
						dowhileendBlock(do_block);
					} else {
						mCurentBlock.checkEndBlock();
						mCurentBlock = mCurentBlock.getParent();
						mTokens.skip();
					}
				}
				return;
			case ACCOLADE_LEFT:
				if (LanguageFeature.SCOPE_BLOCK.enabledIn(version) && !objectLiteralAhead()) {
					var token = mTokens.eat();
					var bloc = new ScopeBlock(mCurentBlock, mMain, token);
					mCurentBlock.addInstruction(this, bloc);
					mCurentBlock = bloc;
					return;
				}
				break;
			case VAR:
				mTokens.skip();
				variableDeclaration(null, NO_ANNOTATIONS);
				return;
			case GLOBAL:
				globalDeclaration(NO_ANNOTATIONS);
				return;
			case RETURN: {
				var token = mTokens.eat();
				var last = token;
				var optional = false;
				if (mTokens.get().getWord().equals("?")) {
					optional = true;
					last = mTokens.eat();
				}
				Expression exp = null;
				// v5 : un `return` en fin de ligne s'arrête là, comme en JS ; avant, il prenait la
				// ligne suivante pour valeur (`if (x) return` suivi d'une instruction la jouait en retour).
				boolean endOfLine = LanguageFeature.RETURN_ENDS_AT_NEWLINE.enabledIn(getVersion())
					&& mTokens.get().getLocation().getStartLine() > last.getLocation().getEndLine();
				if (!endOfLine && mTokens.get().getType() != TokenType.END_INSTRUCTION && mTokens.get().getType() != TokenType.ACCOLADE_RIGHT) {
					exp = readStatementExpression(false);
				}
				if (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.END_INSTRUCTION) {
					mTokens.skip();
				}
				mCurentBlock.addInstruction(this, new LeekReturnInstruction(token, exp, optional));
				return;
			}
			case FOR:
				forBlock();
				return;
			case WHILE:
				whileBlock();
				return;
			case IF:
				ifBlock();
				return;
			case CLASS:
				if (version >= 2 && getCurrentBlock() instanceof MainLeekBlock) {
					mTokens.skip();
					classDeclaration(NO_ANNOTATIONS);
					return;
				}
				break;
			case ENUM:
				if (LanguageFeature.ENUMS.enabledIn(version) && getCurrentBlock() instanceof MainLeekBlock) {
					mTokens.skip();
					enumDeclaration();
					return;
				}
				break;
			case BREAK:
				if (!mCurentBlock.isBreakable()) {
					addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.BREAK_OUT_OF_LOOP));
				}
				mTokens.skip();
				if (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.END_INSTRUCTION) {
					mTokens.skip();
				}
				mCurentBlock.addInstruction(this, new LeekBreakInstruction(word));
				return;
			case CONTINUE: {
				// isBreakable() ne convient pas : un switch capture le break, mais un
				// `continue` y vise toujours la boucle englobante — s'il n'y en a pas,
				// le Java émis serait rejeté par javac (« continue outside of loop »).
				if (!mCurentBlock.isContinuable()) {
					addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.CONTINUE_OUT_OF_LOOP));
				}
				var token = mTokens.eat();
				if (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.END_INSTRUCTION) {
					mTokens.skip();
				}
				mCurentBlock.addInstruction(this, new LeekContinueInstruction(token));
				return;
			}
			case FUNCTION: {
				var functionToken = mTokens.eat();
				if (mTokens.get().getWord().equals("<")) { // type Function<...> → expression
					mTokens.unskip();
					break;
				}
				functionBlock(functionToken, NO_ANNOTATIONS);
				return;
			}
			case ELSE:
				elseBlock();
				return;
			case DO:
				doWhileBlock();
				return;
			case SWITCH:
				switchBlock();
				return;
			case EXPORT:
				// v5 modules : consomme `export`, puis parse la déclaration suivante
				// (function/class/global) normalement. La visibilité exportée a été
				// enregistrée au firstPass.
				if (!LanguageFeature.MODULES.enabledIn(version)) {
					addError(new AnalyzeError(word, AnalyzeErrorLevel.ERROR, Error.KEYWORD_UNEXPECTED));
					mTokens.skip();
					return;
				}
				exportStatement(NO_ANNOTATIONS);
				return;
			case IMPORT:
				importStatement(false, false);
				return;
			case INCLUDE: {
				var token = mTokens.eat();
				includeBlock(token);
				return;
			}
			default:
				// Annotations sont préfixées par '@' (TokenType.OPERATOR avec word="@")
				if (isAnnotationStart()) {
					var annotations = collectAnnotations();
					word = mTokens.get();
					if (word.getType() == TokenType.EXPORT) {
						exportStatement(annotations);
						return;
					}
					if (annotatedDeclaration(annotations)) return;
					break;
				}
				break;
		}

		var save = mTokens.getPosition();
		var type = eatType(true, false);
		if (type == null && mTokens.get().getType() == TokenType.NULL && mTokens.get(1).getWord().equals("|")) {
			// `null | T x = …` : en tête de type, eatType refuse null, qui peut commencer une
			// expression. On tente la déclaration ; si ce n'en est pas une (`null | x`), on
			// revient en arrière sans garder les erreurs de la tentative.
			var errors = mAI.getErrors().size();
			var nullFirst = eatType(false, false);
			if (nullFirst != null && mTokens.get().getType() == TokenType.STRING && mAI.getErrors().size() == errors) {
				type = nullFirst;
			} else {
				mAI.getErrors().subList(errors, mAI.getErrors().size()).clear();
				mTokens.setPosition(save);
			}
		}
		if (type != null) {
			// Déclaration de variable ou expression ?
			if (mTokens.get().getType() == TokenType.STRING) {
				// Déclaration de variable Class a = ...
				variableDeclaration(type, NO_ANNOTATIONS);
			} else {
				// Class.toto, on revient d'un token et on parse une expression
				mTokens.setPosition(save);
				var exp = readStatementExpression(false);
				if (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.END_INSTRUCTION) {
					mTokens.skip();
				}
				mCurentBlock.addInstruction(this, new LeekExpressionInstruction(exp));
			}
			return;
		} else {
			var exp = readStatementExpression(false);
			if (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.END_INSTRUCTION) {
				mTokens.skip();
			}
			mCurentBlock.addInstruction(this, new LeekExpressionInstruction(exp));
		}
	}

	public void writeJava(String className, JavaWriter writer, String AIClass, Options options) {
		mMain.writeJavaCode(writer, className, AIClass, options);
	}

	/**
	 * `import { a } from "x"`, `import * as Ns from "x"`, et le ré-export `export { a } from "x"`
	 * (reexport : `export` déjà consommé par l'appelant, les noms deviennent des exports du module).
	 * `from` est un soft keyword (identifiant, pas dans KEYWORDS).
	 *
	 * <p>Au firstPass : compile le module cible (firstPass) puis lie chaque nom importé dans le
	 * module courant (liaison différée dans un cycle). Au secondPass : déclenche le secondPass du
	 * module cible (génération du code).
	 */
	private void importStatement(boolean firstPass, boolean reexport) throws LeekCompilerException {
		var importToken = reexport ? mTokens.get() : mTokens.eat(); // `import`
		boolean enabled = LanguageFeature.MODULES.enabledIn(getVersion());
		if (!enabled && firstPass) { // une seule fois, pas à chaque passe
			addError(new AnalyzeError(importToken, AnalyzeErrorLevel.ERROR, Error.KEYWORD_UNEXPECTED));
		}
		// import * as Ns  (import namespace) ; `as` est un soft keyword
		Token namespaceAlias = null;
		if (mTokens.hasMoreTokens() && mTokens.get().getWord().equals("*")) {
			mTokens.skip(); // *
			if (mTokens.hasMoreTokens() && mTokens.get().getWord().equals("as")) {
				mTokens.skip(); // as
				if (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.STRING) {
					namespaceAlias = mTokens.get();
					mTokens.skip();
				}
			}
		}
		// { a, b }
		var names = new ArrayList<Token>();
		if (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.ACCOLADE_LEFT) {
			mTokens.skip();
			while (mTokens.hasMoreTokens() && mTokens.get().getType() != TokenType.ACCOLADE_RIGHT) {
				if (mTokens.get().getType() == TokenType.STRING) names.add(mTokens.get());
				mTokens.skip(); // nom importé
				if (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.VIRG) mTokens.skip();
			}
			if (mTokens.hasMoreTokens()) mTokens.skip(); // }
		}
		// from "file"
		Token pathToken = null;
		String path = null;
		if (mTokens.hasMoreTokens() && mTokens.get().getWord().equals("from")) {
			mTokens.skip();
			if (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.VAR_STRING) {
				pathToken = mTokens.get();
				path = pathToken.getWord();
				path = path.substring(1, path.length() - 1); // retire les guillemets
				mTokens.skip();
			}
		}
		if (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.END_INSTRUCTION) mTokens.skip();

		// MODULES désactivé (v<5) : tokens consommés, gate déjà signalé, on ne résout pas.
		if (!enabled) return;
		if (path == null) return; // import malformé : tokens consommés, on n'analyse pas plus

		if (firstPass) {
			var file = mMain.resolveImport(this, pathToken, path); // erreur déjà signalée si null
			if (file == null) return;
			// Un module de test n'entre jamais dans une IA de combat : seul un autre module de test l'importe
			if (file.isTestModule() && !mModule.getFile().isTestModule()) {
				addError(new AnalyzeError(pathToken, AnalyzeErrorLevel.ERROR, Error.TEST_MODULE_IMPORTED, new String[] { path }));
				return;
			}
			var module = mMain.importModuleFirstPass(this, file);
			// Un module est compilé à la version de l'entrée : un `// @version:4` y changerait le
			// sens du code sans rien dire (seul le pragma compte, pas la version par défaut du fichier)
			var declared = PragmaParser.declaredVersion(module.getFile());
			if (declared != null && !LanguageFeature.MODULES.enabledIn(declared)) {
				addError(new AnalyzeError(pathToken, AnalyzeErrorLevel.ERROR, Error.MODULE_VERSION_MISMATCH, new String[] { path, String.valueOf(declared), String.valueOf(getVersion()) }));
			}
			if (namespaceAlias != null) {
				// import * as Ns : alias du module entier ; `Ns.membre` résout les exports.
				if (!mModule.addNamespaceImport(namespaceAlias.getWord(), module)) {
					addError(new AnalyzeError(namespaceAlias, AnalyzeErrorLevel.ERROR, Error.VARIABLE_NAME_UNAVAILABLE, new String[] { namespaceAlias.getWord() }));
				}
			}
			for (var nameToken : names) {
				if (!mModule.reserveImport(nameToken.getWord(), module)) {
					addError(new AnalyzeError(nameToken, AnalyzeErrorLevel.ERROR, Error.VARIABLE_NAME_UNAVAILABLE, new String[] { nameToken.getWord() }));
					continue;
				}
				mMain.addImportName(mModule, nameToken); // lié à sa cible après l'analyse, pour l'éditeur
				// Un module d'un cycle n'a pas fini sa première passe : ses exports ne sont pas
				// encore tous connus, le nom est lié à la fin (cf MainLeekBlock.resolvePendingImports)
				if (!mModule.bindImport(nameToken.getWord(), module, reexport)) {
					mMain.addPendingImport(this, mModule, module, nameToken, reexport);
				}
			}
		} else {
			var file = mMain.resolvedImport(this, path); // résolu (et vérifié) au firstPass
			if (file != null) mMain.importModule(this, file); // secondPass du module cible (codegen)
		}
	}

	/** En v5, include() est supprimé (remplacé par import/export). Si on compile en v5,
	 * signale l'erreur, consomme l'argument `(...)` et retourne true (l'appelant doit
	 * arrêter de traiter la directive). Appelé depuis firstPass ET includeBlock. */
	private boolean rejectIncludeInV5(Token token) throws LeekCompilerException {
		if (!LanguageFeature.MODULES.enabledIn(getVersion())) return false;
		addError(new AnalyzeError(token, AnalyzeErrorLevel.ERROR, Error.INCLUDE_REMOVED_IN_V5));
		skipParenthesizedArgument();
		return true;
	}

	/** Consomme une séquence `( ... )` à partir du token courant (best-effort, pour
	 * resynchroniser le parsing après une directive rejetée). */
	private void skipParenthesizedArgument() {
		if (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.PAR_LEFT) {
			mTokens.skip();
			while (mTokens.hasMoreTokens() && mTokens.get().getType() != TokenType.PAR_RIGHT) mTokens.skip();
			if (mTokens.hasMoreTokens()) mTokens.skip(); // )
		}
	}

	private void includeBlock(Token token) throws LeekCompilerException {

		if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);

		if (rejectIncludeInV5(token)) return;

		// On vérifie qu'on est dans le bloc principal
		if (!mCurentBlock.equals(mMain)) throw new LeekCompilerException(mTokens.get(), Error.INCLUDE_ONLY_IN_MAIN_BLOCK);
		// On récupere l'ia
		if (mTokens.eat().getType() != TokenType.PAR_LEFT) throw new LeekCompilerException(mTokens.get(), Error.OPENING_PARENTHESIS_EXPECTED);

		if (mTokens.get().getType() != TokenType.VAR_STRING) throw new LeekCompilerException(mTokens.get(), Error.AI_NAME_EXPECTED);

		String iaName = mTokens.eat().getWord();
		iaName = iaName.substring(1, iaName.length() - 1);
		if (!mMain.includeAI(this, iaName)) {
			var location = new Location(token.getLocation(), mTokens.get().getLocation());
			addError(new AnalyzeError(location, AnalyzeErrorLevel.ERROR, Error.AI_NOT_EXISTING, new String[] { iaName }));
		}

		if (mTokens.eat().getType() != TokenType.PAR_RIGHT) throw new LeekCompilerException(mTokens.get(), Error.CLOSING_PARENTHESIS_EXPECTED);
	}

	private void functionBlock(Token functionToken, List<Token> annotations) throws LeekCompilerException {
		// Déclaration de fonction utilisateur
		if (!mCurentBlock.equals(mMain)) {
			addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.FUNCTION_ONLY_IN_MAIN_BLOCK));
		}
		// Récupération du nom de la fonction
		if (mTokens.get().getType() != TokenType.STRING) {
			throw new LeekCompilerException(mTokens.get(), Error.FUNCTION_NAME_EXPECTED);
		}
		Token funcName = mTokens.eat();
		if (!isFunctionNameAvailableForDeclaration(funcName)) {
			throw new LeekCompilerException(mTokens.get(), Error.FUNCTION_NAME_UNAVAILABLE);
		}
		// Paramètres de type génériques : `function name<T, U>(...)` (version >= 5).
		// Placés après le nom pour ne pas entrer en conflit avec le type `Function<...>`
		// (que `function<` introduit déjà côté expression).
		List<TypeVariable> typeParameters = null;
		if (LanguageFeature.GENERICS.enabledIn(getVersion()) && mTokens.get().getType() == TokenType.OPERATOR && mTokens.get().getWord().equals("<")) {
			typeParameters = eatTypeParameters();
		}
		if (mTokens.eat().getType() != TokenType.PAR_LEFT) {
			if (functionToken.getWord().equals("Function")) {
				// Déclaration de type
				mTokens.unskip();
				return;
			} else {
				throw new LeekCompilerException(mTokens.get(), Error.OPENING_PARENTHESIS_EXPECTED);
			}
		}

		var previousFunction = mCurrentFunction;
		FunctionBlock block = new FunctionBlock(mCurentBlock, mMain, funcName);
		block.setModule(mModule); // module v5 (préfixe le nom de codegen)
		applyAnnotations(block, annotations);
		// Les paramètres de type doivent être visibles avant de lire les types des
		// paramètres et le type de retour (ils résolvent `T` en TypeVariable).
		if (typeParameters != null) {
			for (var variable : typeParameters) block.addTypeParameter(variable);
		}
		mCurentBlock = block;
		setCurrentFunction(block);
		while (mTokens.hasMoreTokens() && mTokens.get().getType() != TokenType.PAR_RIGHT) {

			if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);

			var type = eatType(false, false);

			boolean is_reference = false;
			Token parameter = null;
			if (mTokens.get().getType() == TokenType.OPERATOR && mTokens.get().getWord().equals("@")) {
				is_reference = true;
				if (getVersion() >= 2) {
					addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.WARNING, Error.REFERENCE_DEPRECATED));
				}
				mTokens.skip();
			}

			if (mTokens.get().getType() != TokenType.STRING) {
				if (type != null && type.getClass() == LeekType.class) {
					parameter = type.token;
					type = null;
				} else {
					addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.PARAMETER_NAME_EXPECTED));
					mTokens.skip();
				}
			} else {
				parameter = mTokens.get();
				mTokens.skip();
			}

			// Valeur par défaut
			Expression defaultValue = null;
			if (mTokens.get().getWord().equals("=")) {
				mTokens.eat();
				defaultValue = readExpression(true);
			}

			if (mTokens.get().getType() == TokenType.VIRG) {
				mTokens.skip();
			}
			if (parameter != null) {
				block.addParameter(this, parameter, is_reference, type, defaultValue);
			}
		}
		if (mTokens.eat().getType() != TokenType.PAR_RIGHT) {
			addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.PARENTHESIS_EXPECTED_AFTER_PARAMETERS));
		}

		if (mTokens.get().getType() == TokenType.ARROW) {
			mTokens.skip();

			// Type guard (#42, v5) : `-> param is Type` au lieu d'un type de retour. La
			// fonction renvoie un booléen ; `param` est affiné vers `Type` dans la branche
			// vraie quand l'appel sert de condition (narrowing, cf. NarrowingInfo).
			if (leekscript.common.LanguageFeature.TYPE_GUARDS.enabledIn(getVersion())
					&& mTokens.get().getType() == TokenType.STRING
					&& mTokens.get(1).getWord().equals("is")) {
				Token paramToken = mTokens.eat();
				mTokens.skip(); // `is`
				var guardType = eatType(false, true);
				if (guardType == null) {
					addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.TYPE_EXPECTED));
				} else {
					int idx = block.getParameterIndex(paramToken.getWord());
					if (idx < 0) {
						addError(new AnalyzeError(paramToken, AnalyzeErrorLevel.ERROR, Error.TYPE_GUARD_PARAMETER_UNKNOWN, new String[] { paramToken.getWord() }));
					} else {
						block.setTypeGuard(idx, guardType.getType());
					}
				}
				block.setReturnType(Type.BOOL);
			} else {
				var returnType = eatType(false, true);
				if (returnType == null) {
					addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.TYPE_EXPECTED));
				} else {
					block.setReturnType(returnType.getType());
					block.setDeclaredReturn(returnType);
				}
			}
		}

		// On regarde s'il y a des accolades
		if (mTokens.eat().getType() != TokenType.ACCOLADE_LEFT) {
			throw new LeekCompilerException(mTokens.get(), Error.OPENING_CURLY_BRACKET_EXPECTED);
		}
		// #43 T3 : mémoriser le 1er token du corps + le fichier source (son flux de tokens) pour
		// pouvoir re-parser le corps dans une variante monomorphisée. Pour un module importé,
		// c'est le flux du compilateur enfant (mAI), pas le flux principal.
		if (leekscript.common.LanguageFeature.PARAMETER_TYPE_INFERENCE.enabledIn(getVersion())) {
			block.setBodyStart(mTokens.getPosition());
			block.setSourceFile(getAI());
		}
		mMain.addFunction(block);
		setCurrentFunction(previousFunction);
	}

	/**
	 * Parses a generic type-parameter list `<T, U, ...>` (version >= 5). The opening
	 * `<` is the current token. Each parameter becomes a distinct {@link TypeVariable}.
	 */
	private List<TypeVariable> eatTypeParameters() throws LeekCompilerException {
		mTokens.eat(); // '<'
		var list = new ArrayList<TypeVariable>();
		while (mTokens.hasMoreTokens() && !mTokens.get().getWord().startsWith(">")) {
			if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);
			if (mTokens.get().getType() != TokenType.STRING) {
				addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.TYPE_EXPECTED));
				break;
			}
			var nameToken = mTokens.eat();
			list.add(new TypeVariable(nameToken.getWord()));
			if (mTokens.get().getType() == TokenType.VIRG) {
				mTokens.eat();
			} else {
				break;
			}
		}
		if (mTokens.get().getWord().startsWith(">")) {
			mTokens.eat(); // '>'
		} else {
			addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.CLOSING_CHEVRON_EXPECTED));
		}
		return list;
	}

	/**
	 * Resolves a type-parameter name visible from the current parse position:
	 * enclosing generic functions (block chain) then the enclosing generic class.
	 */
	private TypeVariable findTypeParameter(String name) {
		AbstractLeekBlock block = mCurentBlock;
		while (block != null) {
			if (block instanceof TypeParameterScope scope) {
				var variable = scope.getTypeParameter(name);
				if (variable != null) return variable;
			}
			block = block.getParent();
		}
		if (mCurrentClass != null) {
			var variable = mCurrentClass.getTypeParameter(name);
			if (variable != null) return variable;
		}
		return null;
	}

	private LeekType eatType(boolean first, boolean mandatory) throws LeekCompilerException {
		// (un type est un arbre aussi : paramètres de type imbriqués, unions en chaîne)
		int depth = mExpressionDepth++;
		try {
			checkDepth(mExpressionDepth);
			return eatUnionType(first, mandatory);
		} finally {
			mExpressionDepth = depth;
		}
	}

	private LeekType eatUnionType(boolean first, boolean mandatory) throws LeekCompilerException {

		var type = eatOptionalType(first, mandatory);
		if (type == null) return null;

		while (mTokens.get().getWord().equals("|")) {

			if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);
			checkDepth(++mExpressionDepth);

			var pipe = mTokens.eat();

			var type2 = eatOptionalType(false, true);
			if (type2 == null) {
				addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.TYPE_EXPECTED));
			} else {
				type = new LeekCompoundType(type, type2, pipe);
			}
			pipe.setExpression(type);
		}
		return type;
	}

	private LeekType eatOptionalType(boolean first, boolean mandatory) throws LeekCompilerException {
		var type = eatPrimaryType(first, mandatory);
		if (type == null) return null;

		if (mTokens.get().getWord().equals("?")) {
			var question = mTokens.eat();
			type = new LeekCompoundType(type, new LeekType(question, Type.NULL), question);
		}
		return type;
	}

	// Lookup table pour les types simples : évite ~9 string equals par appel.
	// Mapping word → Type pour les types primitifs sans paramètres.
	private static final Map<String, Type> SIMPLE_TYPES = Map.of(
		"void", Type.VOID,
		"boolean", Type.BOOL,
		"any", Type.ANY,
		"integer", Type.INT,
		"real", Type.REAL,
		"string", Type.STRING,
		"big_integer", Type.BIG_INT,
		"Class", Type.CLASS,
		"Object", Type.OBJECT
	);

	private LeekType eatPrimaryType(boolean first, boolean mandatory) throws LeekCompilerException {
		// Fast path : seuls STRING (identifiants), VOID, NULL (pour `T | null`) et
		// FUNCTION (en v1/v2 case-insensitive, `Function` est tokenisé en
		// TokenType.FUNCTION) peuvent être un type primaire. eatType est appelé
		// spéculativement pour chaque déclaration/expression, donc la grande majorité
		// retourne null sans matcher — éviter ~10 string equals.
		var head = mTokens.get();
		var ttype = head.getType();
		if (ttype != TokenType.STRING && ttype != TokenType.VOID
				&& ttype != TokenType.NULL && ttype != TokenType.FUNCTION) {
			if (mandatory) {
				addError(new AnalyzeError(head, AnalyzeErrorLevel.ERROR, Error.TYPE_EXPECTED));
			}
			return null;
		}
		var word = head.getWord();
		var simple = SIMPLE_TYPES.get(word);
		if (simple != null) return new LeekType(mTokens.eat(), simple);
		// Paramètre de type générique en portée (`T` dans `function f<T>(T x)`).
		if (LanguageFeature.GENERICS.enabledIn(getVersion())) {
			var typeVariable = findTypeParameter(word);
			if (typeVariable != null) return new LeekType(mTokens.eat(), typeVariable);
		}
		if (!first && word.equals("null")) return new LeekType(mTokens.eat(), Type.NULL);
		if (word.equals("Array") || word.equals("Set")) {
			boolean isArray = word.equals("Array");

			var array = mTokens.eat();
			LeekType arrayOrSetType;
			if (mTokens.get().getType() == TokenType.OPERATOR && mTokens.get().getWord().equals("<")) {
				arrayOrSetType = new LeekParameterType(array, mTokens.eat());
				var value = eatType(false, true);
				Type valueType = Type.ANY;
				if (value != null) valueType = value.getType();

				if (!mTokens.get().getWord().startsWith(">")) {
					addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.CLOSING_CHEVRON_EXPECTED));
				}
				((LeekParameterType) arrayOrSetType).close(mTokens.eat());
				arrayOrSetType.setType(isArray ? Type.array(valueType) : Type.set(valueType));
			} else {
				arrayOrSetType = new LeekType(array, isArray ? Type.ARRAY : Type.SET);
			}
			return arrayOrSetType;
		}
		if (word.equals("Map")) {
			var map = mTokens.eat();
			Type keyType = Type.ANY, valueType = Type.ANY;
			LeekType mapType;
			if (mTokens.get().getType() == TokenType.OPERATOR && mTokens.get().getWord().equals("<")) {
				mapType = new LeekParameterType(map, mTokens.eat());
				var key = eatType(false, true);
				if (key != null) keyType = key.getType();

				if (mTokens.get().getWord().equals(",")) {
					mTokens.eat().setExpression(mapType);
				} else {
					addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.COMMA_EXPECTED));
				}
				var value = eatType(false, true);
				if (value != null) valueType = value.getType();
				else {
					addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.TYPE_EXPECTED));
				}

				if (!mTokens.get().getWord().startsWith(">")) addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.CLOSING_CHEVRON_EXPECTED));
				((LeekParameterType) mapType).close(mTokens.eat());

				mapType.setType(Type.map(keyType, valueType));
			} else {
				mapType = new LeekType(map, Type.MAP);
			}
			return mapType;
		}
		if (word.equals("Function")) {
			var token = mTokens.eat();
			LeekType functionType;
			if (mTokens.get().getType() == TokenType.OPERATOR && mTokens.get().getWord().equals("<")) {
				functionType = new LeekParameterType(token, mTokens.eat());

				// Pas d'argument (`Function< => integer>`) ou un nom, qui est forcément un type
				var value = eatType(false, mTokens.get().getType() == TokenType.STRING);
				var function = new FunctionType(Type.ANY);
				if (value != null) function.add_argument(value.getType(), false);

				while (mTokens.get().getWord().equals(",")) {

					if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);

					mTokens.eat().setExpression(functionType);

					var parameter = eatType(false, true);
					if (parameter != null) {
						function.add_argument(parameter.getType(), false);
					} else {
						addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.TYPE_EXPECTED));
					}
				}

				if (mTokens.get().getType() == TokenType.ARROW) {
					mTokens.eat().setExpression(functionType);

					var type = eatType(false, true);
					if (type == null) {
						addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.TYPE_EXPECTED));
					} else {
						function.setReturnType(type.getType());
					}
				}

				if (!mTokens.get().getWord().startsWith(">")) {
					addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.CLOSING_CHEVRON_EXPECTED));
				}
				((LeekParameterType) functionType).close(mTokens.eat());
				functionType.setType(function);
			} else {
				functionType = new LeekType(token, Type.FUNCTION);
			}
			return functionType;
		}

		var clazz = mMain.getDefinedClass(word, mModule);
		if (clazz != null) {
			// Une enum type par ses valeurs (integer ou string) et garde son nom pour les contrôles
			if (clazz.isEnum()) return new LeekType(mTokens.eat(), clazz);
			return new LeekType(mTokens.eat(), clazz.getType());
		}

		// Première passe : une classe définie plus loin, ou dans un include pas encore lu, n'est pas
		// enregistrée. Là où un type est obligatoire, tout nom passe : la seconde passe, qui les
		// connaît toutes, relit le type et signale un nom inconnu.
		if (mFileClasses != null && ttype == TokenType.STRING && (mandatory || mFileClasses.contains(word))) {
			return new LeekType(mTokens.eat(), Type.ANY);
		}

		if (mandatory) {
			addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.TYPE_EXPECTED));
		}

		return null;
	}

	private void forBlock() throws LeekCompilerException {
		var token = mTokens.eat();
		// forme courte `for <collection> { ... }` (v5), variable de boucle implicite `it`.
		// Ne se déclenche qu'en l'absence de parenthèse ouvrante : `for (...)` garde son chemin v1-4 inchangé.
		if (LanguageFeature.FOR_IMPLICIT_IT.enabledIn(getVersion()) && mTokens.get().getType() != TokenType.PAR_LEFT) {
			// On lit la collection dans le scope parent avant d'attacher le bloc.
			var array = readExpression();
			ForeachBlock block = new ForeachBlock(mCurentBlock, mMain, true, token, false);
			mCurentBlock.addInstruction(this, block);
			mCurentBlock = block;
			block.setArray(array);
			// Itérateur synthétique `it`, localisé sur le mot-clé `for`.
			block.setIterator(this, new Token(TokenType.STRING, "it", token.getLocation()), Type.ANY);
			if (mTokens.get().getType() == TokenType.ACCOLADE_LEFT) {
				mTokens.skip();
			} else block.noAccolade();
			return;
		}
		// Bloc de type for(i=0;i<5;i++) ou encore for(element in tableau)
		// On peut déclarer une variable pendant l'instruction d'initialisation
		if (mTokens.eat().getType() != TokenType.PAR_LEFT) {
			throw new LeekCompilerException(mTokens.get(), Error.OPENING_PARENTHESIS_EXPECTED);
		}

		boolean isDeclaration = false;
		AbstractLeekBlock forBlock = null;

		// Là on doit déterminer si y'a déclaration de variable
		var type = eatType(true, false);
		if (mTokens.get().getWord().equals("var")) { // Il y a déclaration
			isDeclaration = true;
			mTokens.skip();
		} else if (type != null) {
			isDeclaration = true;
		}
		// Référence ?
		boolean reference1 = false;
		if (mTokens.get().getWord().equals("@")) {
			reference1 = true;
			if (getVersion() >= 2) {
				addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.WARNING, Error.REFERENCE_DEPRECATED));
			}
			mTokens.skip();
		}
		// On récupère ensuite le nom de la variable
		if (mTokens.get().getType() != TokenType.STRING) throw new LeekCompilerException(mTokens.get(), Error.VARIABLE_NAME_EXPECTED);
		Token varName = mTokens.eat();

		// Maintenant on va savoir si on a affaire à un for (i in array) ou à un for(i=0;i<...
		if (mTokens.get().getWord().equals(":")) { // C'est un for (key:value in array)
			mTokens.skip();
			boolean isValueDeclaration = false;

			var valueType = eatType(true, false);
			if (mTokens.get().getWord().equals("var")) { // Il y a déclaration de la valeur
				isValueDeclaration = true;
				mTokens.skip();
			} else if (valueType != null) {
				isValueDeclaration = true;
			}
			// Référence ?
			boolean reference2 = false;
			if (mTokens.get().getWord().equals("@")) {
				reference2 = true;
				if (getVersion() >= 2) {
					addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.WARNING, Error.REFERENCE_DEPRECATED));
				}
				mTokens.skip();
			}
			// On récupère ensuite le nom de la variable accueillant la valeur
			if (mTokens.get().getType() != TokenType.STRING) throw new LeekCompilerException(mTokens.get(), Error.VARIABLE_NAME_EXPECTED);
			Token valueVarName = mTokens.eat();

			if (!mTokens.eat().getWord().equals("in")) throw new LeekCompilerException(mTokens.get(), Error.KEYWORD_IN_EXPECTED);

			// On lit d'abord le array (ou liste de valeurs) dans le scope parent,
			// avant d'attacher le bloc, pour éviter de laisser un bloc orphelin
			// si la lecture échoue.
			var array = readExpression();

			// On déclare notre bloc foreach et on entre dedans
			ForeachKeyBlock block = new ForeachKeyBlock(mCurentBlock, mMain, isDeclaration, isValueDeclaration, token, reference1, reference2);
			mCurentBlock.addInstruction(this, block);
			mCurentBlock = block;

			block.setArray(array);
			block.setKeyIterator(this, varName, isDeclaration, type);
			block.setValueIterator(this, valueVarName, isValueDeclaration, valueType);

			forBlock = block;
		} else if (mTokens.get().getWord().equals("in")) { // C'est un for (i in array)
			mTokens.skip();

			// On lit d'abord le array (ou liste de valeurs) dans le scope parent,
			// avant d'attacher le bloc, pour éviter de laisser un bloc orphelin
			// si la lecture échoue.
			var array = readExpression();

			ForeachBlock block = new ForeachBlock(mCurentBlock, mMain, isDeclaration, token, reference1);
			mCurentBlock.addInstruction(this, block);
			mCurentBlock = block;

			block.setArray(array);
			block.setIterator(this, varName, type == null ? Type.ANY : type.getType());
			block.setIteratorDeclaredType(type);

			forBlock = block;
		} else if (mTokens.get().getWord().equals("=")) { // C'est un for (i=0;i<1;i++)
			mTokens.skip();

			ForBlock block = new ForBlock(mCurentBlock, mMain, token);
			mCurentBlock.addInstruction(this, block);
			mCurentBlock = block;

			// On récupère la valeur de base du compteur
			var initValue = readExpression();
			if (mTokens.eat().getType() != TokenType.END_INSTRUCTION) {
				// errors.add(new AnalyzeError(mTokens.getWord(), AnalyzeErrorLevel.ERROR, Error.END_OF_INSTRUCTION_EXPECTED));
				throw new LeekCompilerException(mTokens.get(), Error.END_OF_INSTRUCTION_EXPECTED);
				// return;
			}
			var condition = readExpression();
			if (mTokens.eat().getType() != TokenType.END_INSTRUCTION) {
				// errors.add(new AnalyzeError(mTokens.getWord(), AnalyzeErrorLevel.ERROR, Error.END_OF_INSTRUCTION_EXPECTED));
				throw new LeekCompilerException(mTokens.get(), Error.END_OF_INSTRUCTION_EXPECTED);
				// return;
			}
			// if (mTokens.getWord().getType() == TokenType.END_INSTRUCTION) {
			// 	mTokens.skipWord();
			// }
			var incrementation = readExpression();

			// Attention si l'incrémentation n'est pas une expression Java fait la gueule !
			if (incrementation != null && (incrementation instanceof LeekVariable || (incrementation instanceof LeekExpression && ((LeekExpression) incrementation).getOperator() == -1))) {
				throw new LeekCompilerException(mTokens.get(), Error.UNCOMPLETE_EXPRESSION);
			}

			block.setInitialisation(this, varName, initValue, isDeclaration, block.hasGlobal(varName.getWord()), type == null ? Type.ANY : type.getType());
			block.setCondition(condition);
			block.setIncrementation(incrementation);

			forBlock = block;
		} else throw new LeekCompilerException(mTokens.get(), Error.KEYWORD_UNEXPECTED);

		// On vérifie la parenthèse fermante
		if (mTokens.eat().getType() != TokenType.PAR_RIGHT) {
			throw new LeekCompilerException(mTokens.get(), Error.CLOSING_PARENTHESIS_EXPECTED);
		}
		// On regarde s'il y a des accolades
		if (mTokens.get().getType() == TokenType.ACCOLADE_LEFT) {
			mTokens.skip();
		} else forBlock.noAccolade();
	}

	private void whileBlock() throws LeekCompilerException {
		var token = mTokens.eat();
		if (mTokens.eat().getType() != TokenType.PAR_LEFT) {
			throw new LeekCompilerException(mTokens.get(), Error.OPENING_PARENTHESIS_EXPECTED);
		}
		var exp = readExpression();
		if (mTokens.eat().getType() != TokenType.PAR_RIGHT) {
			throw new LeekCompilerException(mTokens.get(), Error.CLOSING_PARENTHESIS_EXPECTED);
		}
		WhileBlock bloc = new WhileBlock(mCurentBlock, mMain, token);
		bloc.setCondition(exp);
		if (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.ACCOLADE_LEFT) {
			mTokens.skip();
		} else if (mTokens.get().getType() == TokenType.END_INSTRUCTION) {
			mTokens.skip();
			bloc.addInstruction(this, new BlankInstruction());
			bloc.noAccolade();
		} else {
			bloc.noAccolade();
		}
		mCurentBlock.addInstruction(this, bloc);
		mCurentBlock = bloc;
	}

	private void switchBlock() throws LeekCompilerException {
		var token = mTokens.eat(); // switch
		if (mTokens.eat().getType() != TokenType.PAR_LEFT) {
			throw new LeekCompilerException(mTokens.get(), Error.OPENING_PARENTHESIS_EXPECTED);
		}
		var exp = readExpression();
		if (mTokens.eat().getType() != TokenType.PAR_RIGHT) {
			throw new LeekCompilerException(mTokens.get(), Error.CLOSING_PARENTHESIS_EXPECTED);
		}
		if (mTokens.eat().getType() != TokenType.ACCOLADE_LEFT) {
			throw new LeekCompilerException(mTokens.get(), Error.OPENING_CURLY_BRACKET_EXPECTED);
		}

		var switchBlock = new SwitchBlock(mCurentBlock, mMain, token);
		switchBlock.setExpression(exp);

		// Un seul `default:` par switch : deux donneraient un `default:` en double
		// dans le Java émis, rejeté par javac (« duplicate default label »).
		boolean hasDefault = false;

		// Parse cases
		while (mTokens.hasMoreTokens() && mTokens.get().getType() != TokenType.ACCOLADE_RIGHT) {
			if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);

			// Collect case values (multiple case labels can share a body)
			var values = new ArrayList<Expression>();
			boolean isDefault = false;

			while (mTokens.hasMoreTokens()) {
				if (mTokens.get().getType() == TokenType.CASE) {
					mTokens.skip(); // case
					values.add(readExpression());
					if (!mTokens.get().getWord().equals(":")) {
						throw new LeekCompilerException(mTokens.get(), Error.COLON_EXPECTED_AFTER_CASE);
					}
					mTokens.skip(); // :
				} else if (mTokens.get().getType() == TokenType.DEFAULT) {
					var defaultToken = mTokens.eat(); // default
					if (!mTokens.get().getWord().equals(":")) {
						throw new LeekCompilerException(mTokens.get(), Error.COLON_EXPECTED_AFTER_CASE);
					}
					mTokens.skip(); // :
					if (hasDefault) {
						addError(new AnalyzeError(defaultToken, AnalyzeErrorLevel.ERROR, Error.SWITCH_DUPLICATE_DEFAULT));
					}
					hasDefault = true;
					isDefault = true;
				} else {
					break;
				}
			}

			if (values.isEmpty() && !isDefault) {
				throw new LeekCompilerException(mTokens.get(), Error.CASE_OR_DEFAULT_EXPECTED);
			}

			// Parse the case body
			var caseBody = new AbstractLeekBlock(mCurentBlock, mMain) {
				@Override public Location getLocation() { return token.getLocation(); }
				@Override public int getNature() { return 0; }
				@Override public Type getType() { return Type.VOID; }
				@Override public String toString() { return null; }
				@Override public boolean validExpression(WordCompiler compiler, MainLeekBlock mainblock) { return false; }
				@Override public boolean isBreakable() { return true; }
			};

			var savedBlock = mCurentBlock;
			mCurentBlock = caseBody;

			while (mTokens.hasMoreTokens()) {
				if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);
				var t = mTokens.get().getType();
				// Only stop on case/default/} when we're at the case body level
				if (mCurentBlock == caseBody) {
					if (t == TokenType.CASE || t == TokenType.DEFAULT || t == TokenType.ACCOLADE_RIGHT) {
						break;
					}
				}
				compileWord();
				// Ferme les blocs sans accolades finis, en lisant le `while (…)` d'un do (`case 1: do a++; while (…)`).
				// La remontée s'arrête au corps du case, qui a ses accolades.
				endCurrentInstruction();
			}

			mCurentBlock = savedBlock;
			switchBlock.addCase(new SwitchBlock.SwitchCase(values, caseBody, isDefault));
		}

		// Eat closing }
		if (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.ACCOLADE_RIGHT) {
			mTokens.skip();
		} else {
			// Sans accolade fermante, tout le reste du fichier a été avalé par le
			// dernier case : le signaler plutôt que de compiler un programme amputé.
			addError(new AnalyzeError(token, AnalyzeErrorLevel.ERROR, Error.OPEN_BLOC_REMAINING));
		}

		mCurentBlock.addInstruction(this, switchBlock);
	}

	private void doWhileBlock() throws LeekCompilerException {
		var token = mTokens.eat();
		DoWhileBlock bloc = new DoWhileBlock(mCurentBlock, mMain, token);
		if (mTokens.get().getType() == TokenType.ACCOLADE_LEFT) {
			mTokens.skip();
		} else bloc.noAccolade();
		mCurentBlock.addInstruction(this, bloc);
		mCurentBlock = bloc;
	}

	private void dowhileendBlock(DoWhileBlock bloc) throws LeekCompilerException {
		if (!mTokens.eat().getWord().equals("while")) throw new LeekCompilerException(mTokens.get(), Error.WHILE_EXPECTED_AFTER_DO);
		if (mTokens.eat().getType() != TokenType.PAR_LEFT) {
			throw new LeekCompilerException(mTokens.get(), Error.OPENING_PARENTHESIS_EXPECTED);
		}
		bloc.setCondition(readExpression());
		if (mTokens.eat().getType() != TokenType.PAR_RIGHT) {
			throw new LeekCompilerException(mTokens.get(), Error.CLOSING_PARENTHESIS_EXPECTED);
		}
		// Point-virgule optionnel après while()
		if (mTokens.get().getType() == TokenType.END_INSTRUCTION) {
			mTokens.skip();
		}
	}

	/**
	 * Termine l'instruction courante. Si elle remonte jusqu'à un DoWhileBlock sans accolades,
	 * son corps est fini : parse également la condition while, y compris quand ce corps est
	 * lui-même une instruction de bloc sans accolades (`do if (c) x; while (…)`).
	 */
	private void endCurrentInstruction() throws LeekCompilerException {
		mCurentBlock = mCurentBlock.endInstruction();
		// Un `else` peut encore suivre le `if` qui forme le corps (`do if (c) a; else b; while (…)`)
		while (mCurentBlock instanceof DoWhileBlock do_block && !do_block.hasAccolade() && do_block.isFull() && mTokens.get().getType() != TokenType.ELSE) {
			dowhileendBlock(do_block);
			mCurentBlock = do_block.endDoWhile();
		}
	}

	private void elseBlock() throws LeekCompilerException {
		var token = mTokens.eat();
		// On vérifie qu'on est bien associé à un bloc conditionnel
		ConditionalBloc last = mCurentBlock.getLastOpenedConditionalBlock();
		if (last == null || last.getCondition() == null) {
			throw new LeekCompilerException(mTokens.get(), Error.NO_IF_BLOCK);
		}
		ConditionalBloc bloc = new ConditionalBloc(mCurentBlock, mMain, token);
		bloc.setParentCondition(last);
		if (mTokens.get().getWord().equals("if")) {
			// On veut un elseif
			mTokens.skip();
			if (mTokens.eat().getType() != TokenType.PAR_LEFT) {
				throw new LeekCompilerException(mTokens.get(), Error.OPENING_PARENTHESIS_EXPECTED);
			}
			var exp = readExpression();
			if (mTokens.eat().getType() != TokenType.PAR_RIGHT) {
				throw new LeekCompilerException(mTokens.get(), Error.CLOSING_PARENTHESIS_EXPECTED);
			}
			bloc.setCondition(exp);
		}

		if (mTokens.get().getType() == TokenType.ACCOLADE_LEFT) {
			mTokens.skip();
		} else bloc.noAccolade();
		last.getParent().addInstruction(this, bloc);
		mCurentBlock = bloc;
	}

	private void ifBlock() throws LeekCompilerException {
		var token = mTokens.eat();
		if (mTokens.eat().getType() != TokenType.PAR_LEFT) {
			throw new LeekCompilerException(mTokens.get(), Error.OPENING_PARENTHESIS_EXPECTED);
		}
		var exp = readExpression();
		if (mTokens.eat().getType() != TokenType.PAR_RIGHT) {
			throw new LeekCompilerException(mTokens.get(), Error.CLOSING_PARENTHESIS_EXPECTED);
		}
		var bloc = new ConditionalBloc(mCurentBlock, mMain, token);
		bloc.setCondition(exp);
		if (mTokens.get().getType() == TokenType.ACCOLADE_LEFT) {
			mTokens.skip();
		} else if (mTokens.get().getType() == TokenType.END_INSTRUCTION) {
			mTokens.skip();
			bloc.addInstruction(this, new BlankInstruction());
			bloc.noAccolade();
		} else bloc.noAccolade();
		mCurentBlock.addInstruction(this, bloc);
		mCurentBlock = bloc;
	}

	private void globalDeclaration(List<Token> annotations) throws LeekCompilerException {
		// Il y a au moins une premiere variable
		Token token = mTokens.eat();

		var type = eatType(true, false);

		Token word = mTokens.eat();
		if (!(mCurentBlock instanceof MainLeekBlock)) {
			throw new LeekCompilerException(word, Error.GLOBAL_ONLY_IN_MAIN_BLOCK);
		}
		if (word.getType() != TokenType.STRING) {
			throw variableNameError(word, Error.VAR_NAME_EXPECTED_AFTER_GLOBAL);
		}
		var variable = new LeekGlobalDeclarationInstruction(token, word, type);
		variable.setModule(mModule);
		applyAnnotations(variable, annotations);
		// On regarde si une valeur est assignée
		if (mTokens.get().getWord().equals("=")) {
			mTokens.skip();
			// Si oui on récupère la valeur en question
			variable.setValue(readExpression(true));
		}
		// On ajoute la variable
		mMain.addGlobalDeclaration(variable);
		mCurentBlock.addInstruction(this, variable);
		while (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.VIRG) {

			if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);

			// On regarde si y'en a d'autres
			mTokens.skip();// On passe la virgule
			word = mTokens.eat();
			if (word.getType() != TokenType.STRING) throw variableNameError(word, Error.VAR_NAME_EXPECTED);
			variable = new LeekGlobalDeclarationInstruction(token, word, type);
			variable.setModule(mModule);
			applyAnnotations(variable, annotations);
			// On regarde si une valeur est assignée
			if (mTokens.get().getWord().equals("=")) {
				mTokens.skip();
				// Si oui on récupère la valeur en question
				variable.setValue(readExpression(true));
			}
			// On ajoute la variable
			mMain.addGlobalDeclaration(variable);
			mCurentBlock.addInstruction(this, variable);
		}
		// word = mTokens.readWord();
		// if (word.getType() != TokenType.END_INSTRUCTION)
		// throw new LeekCompilerException(word, Error.END_OF_INSTRUCTION_EXPECTED);
		if (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.END_INSTRUCTION) mTokens.skip();
	}

	/**
	 * Déclaration qui suit des annotations (`@a var`, `@a function`, `@a global`, `@a class`) ; les
	 * annotations placées devant autre chose sont signalées, sans rien consommer. Rend false pour
	 * `@a function<…>`, un type et non une déclaration de fonction : l'appelant poursuit en expression.
	 */
	private boolean annotatedDeclaration(List<Token> annotations) throws LeekCompilerException {
		var word = mTokens.get();
		if (word.getType() == TokenType.VAR) {
			mTokens.skip();
			variableDeclaration(null, annotations);
			return true;
		} else if (word.getType() == TokenType.FUNCTION) {
			var functionToken = mTokens.eat();
			if (!mTokens.get().getWord().equals("<")) {
				functionBlock(functionToken, annotations);
				return true;
			}
			mTokens.unskip(); // type Function<...>, on continue en expression
			return false;
		} else if (word.getType() == TokenType.GLOBAL) {
			globalDeclaration(annotations);
			return true;
		} else if (version >= 2 && getCurrentBlock() instanceof MainLeekBlock && word.getType() == TokenType.CLASS) {
			mTokens.skip();
			classDeclaration(annotations);
			return true;
		}
		warnInvalidContext(annotations);
		return true;
	}

	private void warnInvalidContext(List<Token> annotations) throws LeekCompilerException {
		for (var ann : annotations) {
			addError(new AnalyzeError(ann, AnalyzeErrorLevel.WARNING, Error.ANNOTATION_INVALID_CONTEXT, new String[] { ann.getWord() }));
		}
	}

	/**
	 * `export …`, le mot-clé étant le jeton courant : un ré-export `export { a } from "x"`, ou la
	 * déclaration qui suit, exportée (visibilité enregistrée à la première passe). `annotations` :
	 * celles de `@a export function f`, qui valent comme dans `export @a function f`.
	 */
	private void exportStatement(List<Token> annotations) throws LeekCompilerException {
		mTokens.skip();
		if (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.ACCOLADE_LEFT) {
			warnInvalidContext(annotations); // rien à annoter dans un ré-export
			importStatement(false, true);
			return;
		}
		mExporting = true;
		try {
			// Annotations devant autre chose qu'une déclaration annotable (`export integer x`) :
			// signalées, rien de consommé, et la déclaration reste exportée
			var next = mTokens.get();
			if (annotations.isEmpty() || !annotatedDeclaration(annotations) || mTokens.get() == next) compileWord();
		} finally {
			mExporting = false;
		}
	}

	private boolean isAnnotationStart() {
		if (version < 4) return false;
		if (mTokens.get().getType() != TokenType.OPERATOR || !mTokens.get().getWord().equals("@")) return false;
		if (mTokens.get(1).getType() != TokenType.STRING) return false;
		// Lookahead: verify the token after the annotation name is a declaration keyword or another @
		// to distinguish annotation syntax from @variable reference expressions
		int next = 2;
		// Arguments entre parenthèses (`@skip("raison")`) : la déclaration est après la fermante. Pour une
		// annotation connue seulement, à partir de la v5 : `@f(x)` suivi d'un `var` reste un appel.
		if (mTokens.get(2).getType() == TokenType.PAR_LEFT) {
			if (!LanguageFeature.TEST_FRAMEWORK.enabledIn(version) || Annotation.fromString(mTokens.get(1).getWord()) == null) return false;
			int close = mTokens.getMatchingBracket(mTokens.getCursor() + 2);
			if (close < 0) return false;
			next = close - mTokens.getCursor() + 1;
		}
		var after = mTokens.get(next);
		return after.getType() == TokenType.VAR
			|| after.getType() == TokenType.FUNCTION
			|| after.getType() == TokenType.GLOBAL
			|| after.getType() == TokenType.CLASS
			|| after.getType() == TokenType.EXPORT && LanguageFeature.MODULES.enabledIn(version)
			|| (after.getType() == TokenType.OPERATOR && after.getWord().equals("@"));
	}

	private ArrayList<Token> collectAnnotations() throws LeekCompilerException {
		var list = new ArrayList<Token>();
		while (isAnnotationStart()) {
			mTokens.skip(); // consume '@'
			var name = mTokens.eat(); // consume the annotation name
			list.add(name);
			if (mTokens.get().getType() == TokenType.PAR_LEFT) annotationArguments(name);
		}
		return list;
	}

	// Arguments des annotations lues, par jeton de nom (la plupart des annotations n'en ont pas)
	private IdentityHashMap<Token, AnnotationArgs> mAnnotationArgs = null;

	/** Lit `(littéral, nom: littéral…)` après le nom d'une annotation. */
	private void annotationArguments(Token name) throws LeekCompilerException {
		var args = new AnnotationArgs();
		int close = mTokens.getMatchingBracket(mTokens.getCursor());
		mTokens.skip(); // '('
		boolean valid = true;
		while (mTokens.get().getType() != TokenType.PAR_RIGHT && mTokens.get().getType() != TokenType.END_OF_FILE) {
			String key = null;
			if (mTokens.get().getType() == TokenType.STRING && mTokens.get(1).getType() == TokenType.OPERATOR && mTokens.get(1).getWord().equals(":")) {
				key = mTokens.eat().getWord();
				mTokens.skip();
			}
			Object literal = annotationLiteral(mTokens.get());
			if (literal == null) {
				valid = false;
				break;
			}
			mTokens.skip();
			args.add(key, literal);
			if (mTokens.get().getType() == TokenType.VIRG) mTokens.skip();
		}
		// Sur une erreur, reprise à la fermante de l'annotation : la déclaration qui suit est gardée
		if (!valid && close > 0) mTokens.setCursor(close);
		if (mTokens.get().getType() == TokenType.PAR_RIGHT) mTokens.skip();
		if (!valid) {
			addError(new AnalyzeError(name, AnalyzeErrorLevel.ERROR, Error.ANNOTATION_ARGUMENT_INVALID, new String[] { name.getWord() }));
		}
		if (mAnnotationArgs == null) mAnnotationArgs = new IdentityHashMap<>();
		mAnnotationArgs.put(name, args);
	}

	/** Valeur d'un littéral d'annotation (chaîne, nombre, booléen), ou null si le jeton n'en est pas un. */
	private static Object annotationLiteral(Token token) {
		var word = token.getWord();
		switch (token.getType()) {
			case VAR_STRING: return word.length() >= 2 ? word.substring(1, word.length() - 1) : "";
			case TRUE: return Boolean.TRUE;
			case FALSE: return Boolean.FALSE;
			case NUMBER:
				// Comme un littéral du code : entier (décimal, 0x, 0b), sinon réel (1.5, 5e7)
				var digits = word.replace("_", "");
				try {
					int radix = digits.startsWith("0x") ? 16 : digits.startsWith("0b") ? 2 : 10;
					return Long.parseLong(radix == 10 ? digits : digits.substring(2), radix);
				} catch (NumberFormatException e) {
					try {
						return Double.parseDouble(digits);
					} catch (NumberFormatException e2) {
						return null;
					}
				}
			default: return null;
		}
	}

	private void applyAnnotations(Annotatable target, List<Token> annotations) throws LeekCompilerException {
		// Garde isEmpty : itérer un List.of() vide alloue quand même un ListItr.
		// La majorité des declarations n'ont pas d'annotation.
		if (annotations.isEmpty()) return;
		for (var ann : annotations) {
			var a = Annotation.fromString(ann.getWord());
			// Avant la v5 les annotations de test n'existent pas : un `@test` y reste une annotation inconnue
			if (a != null && a.isTestAnnotation() && !LanguageFeature.TEST_FRAMEWORK.enabledIn(version)) a = null;
			if (a == null) {
				addError(new AnalyzeError(ann, AnalyzeErrorLevel.WARNING, Error.ANNOTATION_UNKNOWN, new String[] { ann.getWord() }));
				continue;
			}
			var args = mAnnotationArgs == null ? null : mAnnotationArgs.get(ann);
			if (args == null) args = AnnotationArgs.NONE;
			if (a.isTestAnnotation()) {
				if (!applyTestAnnotation(target, a, ann, args)) continue;
			} else if (!args.isEmpty()) {
				// `@unused(42)` : cette annotation ne prend pas d'argument
				addError(new AnalyzeError(ann, AnalyzeErrorLevel.ERROR, Error.ANNOTATION_ARGUMENT_INVALID, new String[] { ann.getWord() }));
			}
			if (a == Annotation.PURE) mMain.setHasPureFunction();
			target.addAnnotation(a, args);
		}
	}

	/**
	 * Une annotation du framework de test (`@test`, `@skip`, `@fails`, `@before`, `@after`) ne se pose
	 * que sur une fonction de premier niveau ou une méthode statique d'un module de test. Rend false,
	 * erreur signalée, quand elle est mal placée.
	 */
	private boolean applyTestAnnotation(Annotatable target, Annotation a, Token ann, AnnotationArgs args) throws LeekCompilerException {
		if (!mModule.getFile().isTestModule()) {
			addError(new AnalyzeError(ann, AnalyzeErrorLevel.ERROR, Error.TEST_ANNOTATION_OUTSIDE_TEST_MODULE, new String[] { ann.getWord() }));
			return false;
		}
		// Une fonction de premier niveau, ou une méthode statique : le lanceur l'appelle sans objet
		if (!(target instanceof FunctionBlock) && !(target instanceof ClassMethodBlock method && method.isStatic())) {
			addError(new AnalyzeError(ann, AnalyzeErrorLevel.ERROR, Error.ANNOTATION_INVALID_CONTEXT, new String[] { ann.getWord() }));
			return false;
		}
		// `@skip` et `@fails` disent pourquoi : un test désactivé sans raison ne dit rien à qui le relit
		if ((a == Annotation.SKIP || a == Annotation.FAILS) && (args.text() == null || args.text().isBlank())) {
			addError(new AnalyzeError(ann, AnalyzeErrorLevel.ERROR, Error.ANNOTATION_ARGUMENT_INVALID, new String[] { ann.getWord() }));
			return false;
		}
		// `@bench(tolerance: …)` : un pourcentage, positif ou nul
		if (a == Annotation.BENCH && args.named().containsKey("tolerance") && !(args.named().get("tolerance") instanceof Number n && n.doubleValue() >= 0)) {
			addError(new AnalyzeError(ann, AnalyzeErrorLevel.ERROR, Error.ANNOTATION_ARGUMENT_INVALID, new String[] { ann.getWord() }));
			return false;
		}
		return true;
	}

	// Un mot-clé à la place du nom (`var include = 1`) : on dit que ce nom est pris, plutôt
	// qu'« un nom de variable est attendu », qui faisait chercher l'erreur ailleurs.
	private LeekCompilerException variableNameError(Token word, Error error) {
		if (LexicalParser.isLexerKeyword(word.getWord())) {
			return new LeekCompilerException(word, Error.VARIABLE_NAME_UNAVAILABLE, new String[] { word.getWord() });
		}
		return new LeekCompilerException(word, error);
	}

	private void variableDeclaration(LeekType type, List<Token> annotations) throws LeekCompilerException {
		// v5 : `export var x` AU NIVEAU MODULE est un CHAMP du module (ré-init chaque
		// tour, visible des fonctions, importable). Un `var` NU reste un local de runIA
		// (per-turn, idiome LW, et c'est ce dont dépendent session/REPL et le coût en
		// ops). À l'intérieur d'une fonction/bloc, c'est toujours un local.
		boolean fieldMode = mExporting && (mCurentBlock instanceof MainLeekBlock) && LanguageFeature.MODULES.enabledIn(version);

		// Il y a au moins une premiere variable
		Token word = mTokens.eat();
		if (word.getType() != TokenType.STRING) {
			throw variableNameError(word, Error.VAR_NAME_EXPECTED);
		}
		Expression value = null;
		if (mTokens.hasMoreTokens() && mTokens.get().getWord().equals("=")) {
			mTokens.skip();
			value = readStatementExpression(!isLambdaParametersAhead());
		}
		registerVariableDeclaration(word, type, annotations, fieldMode, value);

		while (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.VIRG) {

			if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);

			// On regarde si y'en a d'autres
			mTokens.skip();// On passe la virgule
			word = mTokens.eat();
			if (word.getType() != TokenType.STRING) throw variableNameError(word, Error.VAR_NAME_EXPECTED);
			value = null;
			if (mTokens.get().getWord().equals("=")) {
				mTokens.skip();
				value = readStatementExpression(true);
			}
			registerVariableDeclaration(word, type, annotations, fieldMode, value);
		}
		if (mTokens.hasMoreTokens() && mTokens.get().getType() == TokenType.END_INSTRUCTION) {
			mTokens.skip();
		}
	}

	/** Crée et enregistre une déclaration de variable. En {@code fieldMode} (v5, niveau
	 * module) c'est un champ module non persistant (ré-init chaque tour) via
	 * {@link LeekGlobalDeclarationInstruction} ; sinon un local classique. */
	private void registerVariableDeclaration(Token word, LeekType type, List<Token> annotations, boolean fieldMode, Expression value) throws LeekCompilerException {
		if (fieldMode) {
			var field = new LeekGlobalDeclarationInstruction(word, word, type);
			field.setPersistent(false);
			field.setModule(mModule);
			if (mExporting) mModule.addExportedVar(word.getWord());
			applyAnnotations(field, annotations);
			if (value != null) field.setValue(value);
			// Seul le module principal peuple le namespace global plat (mGlobales) ;
			// les champs des modules importés vivent dans mGlobalVars (module-aware).
			if (mModule.isMain()) mMain.addGlobal(word.getWord());
			mMain.addGlobalDeclaration(field);
			mCurentBlock.addInstruction(this, field);
		} else {
			var variable = new LeekVariableDeclarationInstruction(this, word, getCurrentFunction(), type);
			applyAnnotations(variable, annotations);
			if (value != null) variable.setValue(value);
			mCurentBlock.addInstruction(this, variable);
		}
	}

	/**
	 * Le nom d'une classe ou d'une enum, enregistrée à la première passe : elle devient la classe en
	 * cours de lecture. Null (erreur signalée) si elle est inconnue.
	 */
	private ClassDeclarationInstruction openClass() throws LeekCompilerException {
		Token word = mTokens.eat();
		if (word.getType() != TokenType.STRING) {
			throw new LeekCompilerException(word, Error.VAR_NAME_EXPECTED);
		}
		if (isKeyword(word)) {
			addError(new AnalyzeError(word, AnalyzeErrorLevel.ERROR, Error.VARIABLE_NAME_UNAVAILABLE, new String[] { word.getWord() }));
		}
		ClassDeclarationInstruction classDeclaration = mMain.getDefinedClass(word.getWord(), mModule);
		if (classDeclaration == null) {
			addError(new AnalyzeError(word, AnalyzeErrorLevel.ERROR, Error.UNKNOWN_VARIABLE_OR_FUNCTION, new String[] { word.getWord() }));
			return null;
		}
		mMain.addClassList(classDeclaration);
		mCurrentClass = classDeclaration;
		return classDeclaration;
	}

	private void expectOpeningBrace() throws LeekCompilerException {
		if (mTokens.get().getType() != TokenType.ACCOLADE_LEFT) {
			throw new LeekCompilerException(mTokens.get(), Error.OPENING_CURLY_BRACKET_EXPECTED);
		}
		mTokens.skip();
	}

	/** Les membres, jusqu'à l'accolade fermante de la classe, qui cesse d'être en cours de lecture. */
	private void closeClass(ClassDeclarationInstruction classDeclaration) throws LeekCompilerException {
		classMembers(classDeclaration);
		if (mTokens.get().getType() != TokenType.ACCOLADE_RIGHT) {
			throw new LeekCompilerException(mTokens.get(), Error.END_OF_CLASS_EXPECTED);
		}
		mTokens.skip();
		mCurrentClass = null;
	}

	public void classDeclaration(List<Token> annotations) throws LeekCompilerException {
		var classDeclaration = openClass();
		if (classDeclaration == null) return;

		// Paramètres de type génériques : `class Box<T, U> { ... }` (version >= 5).
		// mCurrentClass est déjà posé : les `T` des champs/méthodes se résolvent via
		// findTypeParameter pendant le parse du corps.
		if (LanguageFeature.GENERICS.enabledIn(getVersion()) && mTokens.get().getType() == TokenType.OPERATOR && mTokens.get().getWord().equals("<")) {
			for (var variable : eatTypeParameters()) classDeclaration.addTypeParameter(variable);
		}

		if (mTokens.get().getType() == TokenType.EXTENDS) {
			mTokens.skip();
			Token parent = mTokens.eat();
			classDeclaration.setParent(parent);
		}
		expectOpeningBrace();
		closeClass(classDeclaration);
	}

	/**
	 * v5 : `enum Nom { A, B = 2, C  méthodes… }`. Une enum est une classe sans champ ni constructeur
	 * dont chaque constante est un champ statique final à littéral, inliné à chaque lecture. Les
	 * valeurs sont toutes entières (sans `=`, la précédente + 1, depuis 0) ou toutes des chaînes,
	 * chacune donnée. Les méthodes, d'instance ou statiques, suivent la dernière constante.
	 */
	private void enumDeclaration() throws LeekCompilerException {
		Token word = mTokens.get();
		var enumDeclaration = openClass();
		if (enumDeclaration == null) return;
		expectOpeningBrace();

		long next = 0;
		// Le genre des valeurs, fixé à la première passe (cf firstPass) pour les types qui nomment l'enum
		boolean stringEnum = enumDeclaration.getEnumValueType() == Type.STRING;
		var values = new HashMap<Object, String>();
		// Une constante : un nom suivi de `=`, `,`, `;`, `}` ou d'une autre ligne (un membre continue sur la sienne, par `(` ou un nom)
		while (mTokens.get().getType() == TokenType.STRING && isEnumConstantEnd(mTokens.get(), mTokens.get(1))) {
			var name = mTokens.eat();
			Object value = null;
			Expression expression = null;
			if (mTokens.get().getType() == TokenType.OPERATOR && mTokens.get().getWord().equals("=")) {
				mTokens.skip();
				expression = readExpression();
				var literal = ConstantFolder.literal(expression, null);
				if (literal instanceof LeekNumber number && number.getType() == Type.INT) {
					value = number.getLongValue();
				} else if (literal instanceof LeekString string) {
					value = string.getText();
				} else {
					addError(new AnalyzeError(expression.getLocation(), AnalyzeErrorLevel.ERROR, Error.ENUM_INVALID_VALUE));
				}
				if (value != null && (value instanceof String) != stringEnum) {
					addError(new AnalyzeError(expression.getLocation(), AnalyzeErrorLevel.ERROR, Error.ENUM_MIXED_VALUES, new String[] { enumDeclaration.getName() }));
				}
			} else if (stringEnum) {
				// Une enum de chaînes donne une valeur à chaque constante
				addError(new AnalyzeError(name, AnalyzeErrorLevel.ERROR, Error.ENUM_MIXED_VALUES, new String[] { enumDeclaration.getName() }));
			}
			if (value == null) {
				value = next;
				// Le littéral de la valeur implicite, à l'emplacement du nom (survol, erreurs)
				expression = new LeekNumber(new Token(TokenType.NUMBER, String.valueOf(next), name.getLocation()), 0, next, Type.INT);
			}
			if (value instanceof Long l) next = l + 1;
			// Un nom déjà pris est signalé par addStaticField
			if (!enumDeclaration.getStaticFields().containsKey(name.getWord())) {
				if (values.putIfAbsent(value, name.getWord()) != null) {
					addError(new AnalyzeError(name, AnalyzeErrorLevel.ERROR, Error.ENUM_DUPLICATE_VALUE, new String[] { enumDeclaration.getName(), String.valueOf(value) }));
				}
				enumDeclaration.addEnumConstant(name.getWord(), value);
			}
			// Une constante est un champ statique final à littéral : chaque lecture est inlinée (ConstantFolder)
			enumDeclaration.addStaticField(this, name, value instanceof String ? Type.STRING : Type.INT, expression, AccessLevel.PUBLIC, true);
			if (mTokens.get().getType() != TokenType.VIRG) break;
			mTokens.skip();
		}
		if (mTokens.get().getType() == TokenType.END_INSTRUCTION) mTokens.skip();

		closeClass(enumDeclaration);
		// Ni champ, ni constructeur : une constante est une valeur, pas un objet à état
		boolean staticFields = enumDeclaration.getStaticFields().size() > enumDeclaration.getEnumConstants().size();
		if (!enumDeclaration.getFields().isEmpty() || !enumDeclaration.getConstructors().isEmpty() || staticFields) {
			addError(new AnalyzeError(word, AnalyzeErrorLevel.ERROR, Error.ENUM_RESTRICTED, new String[] { enumDeclaration.getName() }));
		}
	}

	/** `class`, ou `enum` à partir de la v5 : une déclaration de classe, enregistrée à la première passe. */
	private boolean isClassKeyword(TokenType type) {
		return type == TokenType.CLASS || type == TokenType.ENUM && LanguageFeature.ENUMS.enabledIn(getVersion());
	}

	// Après `class <nom>` : le corps, le parent ou les paramètres de type. Sinon ce n'est pas une
	// définition : `this.class` suivi d'un nom à la ligne (`b = 3`)
	private boolean isClassHeaderNext(Token next) {
		return next.getType() == TokenType.ACCOLADE_LEFT || next.getType() == TokenType.EXTENDS
			|| next.getWord().equals("<") && LanguageFeature.GENERICS.enabledIn(getVersion());
	}

	private static boolean isEnumConstantEnd(Token name, Token next) {
		var type = next.getType();
		return type == TokenType.VIRG || type == TokenType.END_INSTRUCTION || type == TokenType.ACCOLADE_RIGHT
			|| type == TokenType.OPERATOR && next.getWord().equals("=")
			|| next.getLocation().getStartLine() > name.getLocation().getEndLine();
	}

	/** Les membres d'une classe (ou les méthodes d'une enum), jusqu'à l'accolade fermante exclue. */
	private void classMembers(ClassDeclarationInstruction classDeclaration) throws LeekCompilerException {
		Token word;
		while (mTokens.hasMoreTokens() && mTokens.get().getType() != TokenType.ACCOLADE_RIGHT) {
			if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);
			word = mTokens.get();
			// Lazy : la grande majorité des membres de classe n'ont aucune annotation.
			List<Token> classAnnotations = NO_ANNOTATIONS;
			// In class body, any @identifier is an annotation (@ references not valid here)
			while (version >= 4
					&& mTokens.get().getType() == TokenType.OPERATOR && mTokens.get().getWord().equals("@")
					&& mTokens.get(1).getType() == TokenType.STRING) {
				mTokens.skip(); // consume '@'
				if (classAnnotations == NO_ANNOTATIONS) classAnnotations = new ArrayList<>();
				var annotationName = mTokens.eat(); // consume annotation name
				classAnnotations.add(annotationName);
				if (mTokens.get().getType() == TokenType.PAR_LEFT) annotationArguments(annotationName);
				word = mTokens.get();
			}
			switch (word.getWord()) {
				case "public":
				case "private":
				case "protected":
				{
					AccessLevel level = AccessLevel.fromString(word.getWord());
					mTokens.skip();
					classAccessLevelMember(classDeclaration, level, classAnnotations);
					break;
				}
				case "static":
				{
					mTokens.skip();
					classStaticMember(classDeclaration, AccessLevel.PUBLIC, classAnnotations);
					break;
				}
				case "final":
				{
					mTokens.skip();
					endClassMember(classDeclaration, AccessLevel.PUBLIC, false, true, classAnnotations);
					break;
				}
				case "constructor":
				{
					mTokens.skip();
					classConstructor(classDeclaration, AccessLevel.PUBLIC, word, classAnnotations);
					break;
				}
				default:
				{
					endClassMember(classDeclaration, AccessLevel.PUBLIC, false, false, classAnnotations);
				}
			}
		}
	}

	public void classStaticMember(ClassDeclarationInstruction classDeclaration, AccessLevel accessLevel, List<Token> annotations) throws LeekCompilerException {
		Token token = mTokens.get();
		switch (token.getWord()) {
			case "final":
				mTokens.skip();
				endClassMember(classDeclaration, accessLevel, true, true, annotations);
				return;
		}
		endClassMember(classDeclaration, accessLevel, true, false, annotations);
	}

	public void classAccessLevelMember(ClassDeclarationInstruction classDeclaration, AccessLevel accessLevel, List<Token> annotations) throws LeekCompilerException {
		Token token = mTokens.get();
		switch (token.getWord()) {
			case "constructor":
				mTokens.skip();
				classConstructor(classDeclaration, accessLevel, token, annotations);
				return;
			case "static":
				mTokens.skip();
				classStaticMember(classDeclaration, accessLevel, annotations);
				return;
			case "final":
				mTokens.skip();
				endClassMember(classDeclaration, accessLevel, false, true, annotations);
				return;
		}
		endClassMember(classDeclaration, accessLevel, false, false, annotations);
	}

	public void endClassMember(ClassDeclarationInstruction classDeclaration, AccessLevel accessLevel, boolean isStatic, boolean isFinal, List<Token> annotations) throws LeekCompilerException {

		var isStringMethod = mTokens.get().getWord().equals("string") && mTokens.get(1).getType() == TokenType.PAR_LEFT;

		var typeExpression = isStringMethod ? null : eatType(false, false);

		Token name = mTokens.eat();
		if (name.getType() != TokenType.STRING) {
			addError(new AnalyzeError(name, AnalyzeErrorLevel.ERROR, Error.VARIABLE_NAME_EXPECTED, new String[] { name.getWord() }));
			return;
		}

		boolean unavailable = name.getWord().equals("super") || name.getWord().equals("class") || isKeyword(name);
		if (unavailable) {
			addError(new AnalyzeError(name, AnalyzeErrorLevel.ERROR, Error.VARIABLE_NAME_UNAVAILABLE, new String[] { name.getWord() }));
		}

		// Field
		Expression expr = null;
		if (mTokens.get().getType() == TokenType.OPERATOR && mTokens.get().getWord().equals("=")) {
			mTokens.skip();
			expr = readStatementExpression(false);
		} else if (mTokens.get().getType() == TokenType.PAR_LEFT) {
			// Méthode
			ClassMethodBlock method = classMethod(classDeclaration, name, false, isStatic, typeExpression == null ? Type.ANY : typeExpression.getType());
			if (typeExpression != null) method.markReturnTypeWritten();
			method.setDeclaredReturn(typeExpression);
			applyAnnotations(method, annotations);
			if (isStatic) {
				classDeclaration.addStaticMethod(this, name, method, accessLevel);
			} else {
				classDeclaration.addMethod(this, name, method, accessLevel);
			}
			if (mTokens.get().getType() == TokenType.END_INSTRUCTION) mTokens.skip();
			return;
		}

		// Un champ d'instance devient un champ Java du même nom : un mot réservé de Java n'y compilerait pas
		if (!unavailable && !isStatic && javax.lang.model.SourceVersion.isKeyword(name.getWord())) {
			addError(new AnalyzeError(name, AnalyzeErrorLevel.ERROR, Error.VARIABLE_NAME_UNAVAILABLE, new String[] { name.getWord() }));
		}

		if (isStatic) {
			assert classDeclaration != null;
			classDeclaration.addStaticField(this, name, expr, accessLevel, isFinal, typeExpression != null ? typeExpression.getType() : Type.ANY);
			var field = classDeclaration.getStaticFields().get(name.getWord());
			if (field != null) field.typed = typeExpression != null;
		} else {
			classDeclaration.addField(this, name, expr, accessLevel, isFinal, typeExpression != null ? typeExpression.getType() : Type.ANY);
			var field = classDeclaration.getFields().get(name.getWord());
			if (field != null) field.typed = typeExpression != null;
		}

		if (mTokens.get().getType() == TokenType.END_INSTRUCTION) mTokens.skip();
	}

	public void classConstructor(ClassDeclarationInstruction classDeclaration, AccessLevel accessLevel, Token token, List<Token> annotations) throws LeekCompilerException {
		ClassMethodBlock constructor = classMethod(classDeclaration, token, true, false, Type.VOID);
		applyAnnotations(constructor, annotations);
		classDeclaration.addConstructor(this, constructor, accessLevel);
	}

	public ClassMethodBlock classMethod(ClassDeclarationInstruction classDeclaration, Token token, boolean isConstructor, boolean isStatic, Type returnType) throws LeekCompilerException {

		ClassMethodBlock method = new ClassMethodBlock(classDeclaration, isConstructor, isStatic, mCurentBlock, mMain, token, returnType);

		Token word = mTokens.eat();
		if (word.getType() != TokenType.PAR_LEFT) {
			throw new LeekCompilerException(word, Error.OPENING_PARENTHESIS_EXPECTED);
		}
		int param_count = 0;
		while (mTokens.hasMoreTokens() && mTokens.get().getType() != TokenType.PAR_RIGHT) {
			if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);
			if (mTokens.get().getType() == TokenType.OPERATOR && mTokens.get().getWord().equals("@")) {
				addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.WARNING, Error.REFERENCE_DEPRECATED));
				mTokens.skip();
			}
			var type = eatType(false, false);

			if (mTokens.get().getType() != TokenType.STRING) {
				addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.PARAMETER_NAME_EXPECTED));
			}
			var param = mTokens.eat();
			Token equal = null;
			Expression defaultValue = null;

			// Default param
			if (mTokens.get().getWord().equals("=")) {
				equal = mTokens.eat();
				defaultValue = readExpression(true);
			}

			method.addParameter(this, param, equal, type == null ? Type.ANY : type.getType(), defaultValue);
			method.markLastParameterTyped(type != null);
			method.getParametersDeclarations().get(method.getParametersDeclarations().size() - 1).setDeclaredType(type);
			param_count++;

			if (mTokens.get().getType() == TokenType.VIRG) {
				mTokens.skip();
			}
		}
		if (mTokens.eat().getType() != TokenType.PAR_RIGHT) {
			addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.PARENTHESIS_EXPECTED_AFTER_PARAMETERS));
		}

		// Type guard (#42, v5) : `public f(any x) -> x is Type`. Contrairement aux fonctions
		// libres, le type de retour d'une méthode est en préfixe (`public T f(...)`) ; on
		// réserve donc `-> ` après les paramètres au seul prédicat de type (la méthode renvoie
		// un booléen). Gated v5 : sans TYPE_GUARDS, l'ARROW n'est pas consommée et la suite
		// (attente du `{`) reste byte-identique à v1-4.
		if (leekscript.common.LanguageFeature.TYPE_GUARDS.enabledIn(getVersion()) && mTokens.get().getType() == TokenType.ARROW) {
			mTokens.skip();
			if (mTokens.get().getType() == TokenType.STRING && mTokens.get(1).getWord().equals("is")) {
				Token paramToken = mTokens.eat();
				mTokens.skip(); // `is`
				var guardType = eatType(false, true);
				if (guardType == null) {
					addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.TYPE_EXPECTED));
				} else {
					int idx = method.getParameterIndex(paramToken.getWord());
					if (idx < 0) {
						addError(new AnalyzeError(paramToken, AnalyzeErrorLevel.ERROR, Error.TYPE_GUARD_PARAMETER_UNKNOWN, new String[] { paramToken.getWord() }));
					} else {
						method.setTypeGuard(idx, guardType.getType());
					}
				}
			} else {
				addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.TYPE_EXPECTED));
			}
		}

		if (classDeclaration.hasMethod(token.getWord(), param_count)) {
			throw new LeekCompilerException(mTokens.get(), Error.CONSTRUCTOR_ALREADY_EXISTS);
		}

		// On enregistre les block actuels
		AbstractLeekBlock initialBlock = mCurentBlock;
		int initialLine = mLine;
		AIFile initialAI = mAI;
		mCurentBlock = method;

		// Ouverture des accolades
		if (mTokens.eat().getType() != TokenType.ACCOLADE_LEFT) {
			throw new LeekCompilerException(mTokens.get(), Error.OPENING_CURLY_BRACKET_EXPECTED);
		}

		// Lecture du corps de la fonction
		while (mTokens.hasMoreTokens()) {
			if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);
			// Fermeture des blocs ouverts
			endCurrentInstruction();
			if (!mTokens.hasMoreTokens()) break;

			// On regarde si on veut fermer la fonction anonyme
			if (mTokens.get().getType() == TokenType.ACCOLADE_RIGHT && mCurentBlock == method) {
				mTokens.skip();
				break; // Fermeture de la fonction anonyme
			} else compileWord();
		}
		// On remet le bloc initial
		mCurentBlock = initialBlock;
		mLine = initialLine;
		mAI = initialAI;
		return method;
	}

	// Littéral numérique : nombre écrit, ∞ ou π.
	private static boolean isNumberLiteral(Token token) {
		var type = token.getType();
		return type == TokenType.NUMBER || type == TokenType.LEMNISCATE || type == TokenType.PI;
	}

	// Le nombre qui suit le moins courant porte-t-il un accès ou un suffixe (5.x, 5[i], 5(), 5?.x,
	// 5?[i], 5!, 5++) ? Le moins s'applique alors à tout l'accès, comme avant que `-1` soit un littéral. Mêmes règles
	// que la boucle de readExpression, à suivre si elle en gagne ; dans le doute (`?[` d'un ternaire
	// compact), on garde l'ancien parsing, qui ne coûte qu'une opération.
	private boolean numberHasAccess(boolean inInterval) {
		var next = mTokens.get(2);
		var type = next.getType();
		if (type == TokenType.DOT || type == TokenType.PAR_LEFT) return true;
		if (type == TokenType.BRACKET_LEFT) return !inInterval || bracketIsIndexInInterval(2); // `[1..-5[` : le crochet ferme l'intervalle, `[1..-5[0]]` y indexe
		if (type != TokenType.OPERATOR) return false;
		if (Operators.isUnarySuffix(Operators.getOperator(next.getWord(), getVersion()))) return true;
		if (!next.getWord().equals("?")) return false;
		var after = mTokens.get(3);
		return after.getType() == TokenType.DOT || (after.getType() == TokenType.BRACKET_LEFT && (!inInterval || bracketIsIndexInInterval(3)) && adjacent(next, after));
	}

	/**
	 * Le curseur est sur les paramètres d'une lambda sans parenthèses (`x, integer y => …`) : des
	 * noms précédés d'un type, séparés par des virgules, puis la flèche. Sinon, dans `var x = a, y`,
	 * la virgule sépare les variables déclarées. Les types se lisent comme eatType : noms, `<…>`
	 * (virgules et flèches comprises), `?` et `|`.
	 */
	private boolean isLambdaParametersAhead() {
		int angle = 0;
		for (int i = 0; ; i++) {
			var token = mTokens.get(i);
			switch (token.getType()) {
				case ARROW: if (angle == 0) return true; break;
				case STRING, VIRG, VOID, NULL, FUNCTION: break;
				case OPERATOR:
					for (char c : token.getWord().toCharArray()) {
						if (c == '<') angle++;
						else if (c == '>') angle--;
						else if (c != '|' && c != '?') return false;
					}
					if (angle < 0) return false;
					break;
				default: return false;
			}
		}
	}

	public Expression readExpression() throws LeekCompilerException {
		return readExpression(false, false, false);
	}

	public Expression readExpression(boolean inList) throws LeekCompilerException {
		return readExpression(inList, false, false);
	}

	public Expression readExpression(boolean inList, boolean inSet) throws LeekCompilerException {
		return readExpression(inList, inSet, false);
	}

	/** Expression d'une instruction (`var`, `return`, champ de classe, expression seule) : voir incompleteExpression. */
	private Expression readStatementExpression(boolean inList) throws LeekCompilerException {
		mStatementExpression = true;
		return readExpression(inList);
	}

	public Expression readExpression(boolean inList, boolean inSet, boolean inInterval) throws LeekCompilerException {
		int depth = mExpressionDepth++;
		int extent = mExpressionExtent;
		mExpressionExtent = 0;
		try {
			checkDepth(mExpressionDepth);
			return readExpressionTokens(inList, inSet, inInterval);
		} finally {
			mExpressionDepth = depth;
			mExpressionExtent = Math.max(extent, mExpressionExtent);
		}
	}

	private Expression readExpressionTokens(boolean inList, boolean inSet, boolean inInterval) throws LeekCompilerException {

		// on capture+réarme le drapeau de suppression de lambda pour qu'il ne s'applique
		// qu'à CET appel (les sous-expressions imbriquées retrouvent la détection de lambda normale).
		boolean suppressLambda = mSuppressLambda;
		mSuppressLambda = false;
		boolean statement = mStatementExpression;
		mStatementExpression = false;

		var retour = new LeekExpression();
		retour.setBitwiseBeforeComparison(LanguageFeature.BITWISE_PRECEDENCE.enabledIn(getVersion()));

		// Lambda — fast path : on ne tente la détection que si le head peut commencer
		// une lambda. Évite getPosition() (alloc d'un record) + eatType (2 HashMap
		// lookups) + setPosition (reset) pour les expressions communes qui ne sont
		// clairement pas des lambdas (`x.foo`, `func(...)`, `x + 1`, `x = 5`, `arr[i]`,
		// nombres, opérateurs, `[`, `{`, etc.). Pour head=STRING (cas le plus commun),
		// on regarde le 2e token : seuls ARROW (`x =>`), VIRG (`x, y =>`), STRING
		// (`Type x =>`) ou un OPERATOR commençant par `<` (`Array<int> x =>`) peuvent
		// vraiment être des lambdas.
		boolean parenthesis = false;
		Token lambdaToken = null;
		LeekType type1 = null;
		var headType = mTokens.get().getType();
		boolean canBeLambda;
		if (headType == TokenType.STRING) {
			var next = mTokens.get(1);
			var nextType = next.getType();
			if (nextType == TokenType.ARROW || nextType == TokenType.VIRG || nextType == TokenType.STRING) {
				canBeLambda = true;
			} else if (nextType == TokenType.OPERATOR) {
				// Modificateurs de type acceptés par eatType :
				//   `<` → générique (Array<int>, Map<K,V>, Function<...>)
				//   `?` → nullable (integer? c => ...)
				//   `|` → union (integer | string c => ...)
				// Les autres opérateurs (`+`, `=`, `==`, `*`, ...) excluent la lambda.
				char c = next.getWord().charAt(0);
				canBeLambda = c == '<' || c == '?' || c == '|';
			} else {
				canBeLambda = false;
			}
		} else {
			canBeLambda = headType == TokenType.PAR_LEFT
					|| headType == TokenType.ARROW
					|| headType == TokenType.VOID
					|| headType == TokenType.NULL
					|| headType == TokenType.FUNCTION;
		}
		if (canBeLambda && !suppressLambda) {
		var pos = mTokens.getPosition();
		if (headType == TokenType.PAR_LEFT) {
			lambdaToken = mTokens.eat();
			parenthesis = true;
		}
		type1 = eatType(true, false);
		var t1 = mTokens.get().getType();
		var t2 = mTokens.get(1).getType();
		var t3 = mTokens.get(2).getType();
		// var t4 = mTokens.get(3).getType();
		if (t1 == TokenType.ARROW // =>
				|| ((!inList || parenthesis) && t1 == TokenType.STRING && t2 == TokenType.VIRG) // x,
				//  || (t1 == TokenType.PAR_LEFT && t2 == TokenType.STRING && t3 == TokenType.VIRG) // (x,
				|| (t1 == TokenType.STRING && t2 == TokenType.ARROW) // x =>
				|| (parenthesis && t1 == TokenType.STRING && t2 == TokenType.PAR_RIGHT && t3 == TokenType.ARROW) // (x) =>
				|| (parenthesis && type1 == null && t1 == TokenType.PAR_RIGHT && t2 == TokenType.ARROW) // () =>
		//  || (t1 == TokenType.PAR_LEFT && t2 == TokenType.STRING && t3 == TokenType.PAR_RIGHT && t4 == TokenType.ARROW) // (x) =>
		) {
			if (!parenthesis) {
				lambdaToken = t1 == TokenType.ARROW ? mTokens.get() : mTokens.get(1); // , ou =>
			}

			var block = new AnonymousFunctionBlock(getCurrentBlock(), getMainBlock(), lambdaToken);
			AbstractLeekBlock initialBlock = mCurentBlock;
			setCurrentBlock(block);

			boolean first = true;
			while (mTokens.hasMoreTokens() && mTokens.get().getType() != TokenType.PAR_RIGHT && mTokens.get().getType() != TokenType.ARROW) {
				if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);

				if (mTokens.get().getType() != TokenType.STRING) {
					addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.PARAMETER_NAME_EXPECTED));
					break;
				}
				var type = first && type1 != null ? type1 : eatType(false, false);
				var parameter = mTokens.get();
				mTokens.skip();

				if (mTokens.get().getType() == TokenType.VIRG) {
					mTokens.skip();
				}
				block.addParameter(this, parameter, false, type);
				first = false;
			}

			boolean surroudingParenthesis = false;
			if (parenthesis) {
				if (mTokens.get().getType() == TokenType.ARROW) {
					surroudingParenthesis = true;
				} else {
					if (mTokens.get().getType() != TokenType.PAR_RIGHT) {
						addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.PARENTHESIS_EXPECTED_AFTER_PARAMETERS));
					}
					mTokens.skip();
				}
			}
			if (mTokens.get().getType() != TokenType.ARROW) {
				addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.ARROW_EXPECTED));
			}
			mTokens.skip();

			// Type de retour
			pos = mTokens.getPosition();
			var returnType = eatType(false, false);
			if (returnType != null) {
				if (mTokens.get().getWord().equals(".")) {
					mTokens.setPosition(pos); // On prend pas le type si "Type.[...]"
				} else {
					block.setReturnType(returnType.getType());
					block.setDeclaredReturn(returnType);
				}
			}

			// boolean surroudingCurlyBracket = false;
			if (mTokens.get().getType() == TokenType.ACCOLADE_LEFT) {
				// surroudingCurlyBracket = true;
				mTokens.skip();

				// Lecture du corps de la fonction
				while (mTokens.hasMoreTokens()) {
					if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);
					// Fermeture des blocs ouverts
					endCurrentInstruction();
					if (!mTokens.hasMoreTokens()) break;

					// On regarde si on veut fermer la fonction anonyme
					if (mTokens.get().getType() == TokenType.ACCOLADE_RIGHT && mCurentBlock == block) {
						mTokens.skip();
						break; // Fermeture de la fonction anonyme
					} else compileWord();
				}
			} else {

				// Expression seule
				var body = readExpression();
				block.addInstruction(this, new LeekReturnInstruction(lambdaToken, body, false));
			}

			if (surroudingParenthesis) {
				if (mTokens.get().getType() != TokenType.PAR_RIGHT) {
					addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.PARENTHESIS_EXPECTED_AFTER_PARAMETERS));
				}
				mTokens.skip();
			}

			setCurrentBlock(initialBlock);
			var f = new LeekAnonymousFunction(block, lambdaToken);
			retour.addExpression(f);

		} else {
			// Pas une lambda, on revient au début
			mTokens.setPosition(pos);
		}
		} // end if (canBeLambda)

		// vrai si on vient de lire l'opérande droite d'un `instanceof` (une classe) et
		// que d'éventuels paramètres de type `<...>` doivent être consommés et IGNORÉS.
		boolean instanceofPendingParams = false;

		// Hauteur de l'arbre (cf checkHeight) : opérateurs binaires, préfixes et suffixes de l'opérande
		int binary = 0, chain = 0, maxChain = 0, checkedBinary = 0;
		while (mTokens.hasMoreTokens()) {
			if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);
			Token word = mTokens.get();
			if (isExpressionEnd(word)) {
				break;
			}
			boolean operatorPosition = retour.needOperator();
			var wordType = word.getType();
			if (operatorPosition) {
				// Un suffixe s'ajoute à l'opérande, un opérateur binaire en commence un autre
				if (wordType == TokenType.PAR_LEFT) {
					chain += 2;
				} else if (wordType == TokenType.BRACKET_LEFT || wordType == TokenType.DOT
						|| wordType == TokenType.OPERATOR && Operators.isUnarySuffix(Operators.getOperator(word.getWord(), getVersion()))) {
					chain++;
				} else {
					// (le `:` d'un ternaire ne fait qu'un nœud avec son `?`)
					if (!word.getWord().equals(":")) binary++;
					chain = 0;
				}
			} else if (wordType == TokenType.OPERATOR || wordType == TokenType.NOT || wordType == TokenType.NEW) {
				chain++; // préfixe
			}
			// (vérifiée quand elle croît ; celle des sous-expressions l'est à leur lecture, puis à la fin)
			if (chain > maxChain || binary > checkedBinary) {
				maxChain = Math.max(maxChain, chain);
				checkedBinary = binary;
				checkHeight(binary + maxChain);
			}
			if (operatorPosition) {
				// `x instanceof Array<Action>` — les paramètres de type sont EFFACÉS (le
				// runtime ne porte pas le type d'élément ; `instanceof Array<X>` ≡ `instanceof
				// Array`, comme `instanceof List<String>` en Java). On consomme le `<...>` apparié
				// après la classe et on l'ignore.
				if (instanceofPendingParams) {
					instanceofPendingParams = false;
					if (word.getType() == TokenType.OPERATOR && word.getWord().equals("<")) {
						int depth = 0;
						do {
							var t = mTokens.get();
							if (t.getType() == TokenType.OPERATOR) {
								for (char ch : t.getWord().toCharArray()) {
									if (ch == '<') depth++;
									else if (ch == '>') depth--;
								}
							}
							mTokens.skip();
						} while (mTokens.hasMoreTokens() && depth > 0);
						continue;
					}
				}
				// Si on attend un opérateur mais qu'il vient pas

				// Accès indexé optionnel `a?[b]` : court-circuite à null si `a` est null.
				// Le `?` doit être collé au `[` pour lever l'ambiguïté avec le ternaire
				// `cond ? [1, 2] : [3, 4]` (dont les branches sont des littéraux tableau).
				// Et il ne doit pas posséder de `:` de ternaire (cas du ternaire compact
				// `cond?[a]:[b]`, sans espace, qui restait sinon cassé) : on ne revendique
				// `?[` que pour des séquences qui auraient autrement été des erreurs.
				boolean optionalBracket = false;
				if (word.getType() == TokenType.OPERATOR && word.getWord().equals("?")
						&& mTokens.get(1).getType() == TokenType.BRACKET_LEFT && (!inInterval || bracketIsIndexInInterval(1))
						&& adjacent(word, mTokens.get(1)) && !ternaryColonAhead()) {
					mTokens.skip(); // ?
					word = mTokens.get(); // [
					optionalBracket = true;
				}

				if (word.getType() == TokenType.BRACKET_LEFT && (!inInterval || bracketIsIndexInInterval(0))) {

					var save = mTokens.getPosition();

					var bracket = mTokens.eat(); // On avance le curseur pour être au début de l'expression
					Token colon = null;
					Token colon2 = null;
					Expression start = null;
					Expression end = null;
					Expression stride = null;

					if (mTokens.get().getType() == TokenType.BRACKET_RIGHT) {
						// Crochet fermant direct
						addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.VALUE_EXPECTED));
					} else if (getVersion() >= 4 && mTokens.get().getWord().equals(":")) {
						colon = mTokens.eat();
						if (getVersion() >= 4 && mTokens.get().getWord().equals(":")) {
							colon2 = mTokens.eat();
							if (mTokens.get().getType() != TokenType.BRACKET_RIGHT) {
								stride = readExpression();
							}
						} else if (mTokens.get().getType() != TokenType.BRACKET_RIGHT) {
							end = readExpression();
							if (getVersion() >= 4 && mTokens.get().getWord().equals(":")) {
								colon2 = mTokens.eat();
								if (mTokens.get().getType() != TokenType.BRACKET_RIGHT) {
									stride = readExpression();
								}
							}
						}
					} else if (mTokens.hasMoreTokens() && mTokens.get().getType() != TokenType.PAR_RIGHT && mTokens.get().getType() != TokenType.VIRG) {
						start = readExpression();
						if (getVersion() >= 4 && mTokens.get().getWord().equals(":")) {
							colon = mTokens.eat();
							if (getVersion() >= 4 && mTokens.get().getWord().equals(":")) {
								colon2 = mTokens.eat();
								if (mTokens.get().getType() != TokenType.BRACKET_RIGHT) {
									stride = readExpression();
								}
							} else if (mTokens.get().getType() != TokenType.BRACKET_RIGHT) {
								end = readExpression();
								if (getVersion() >= 4 && mTokens.get().getWord().equals(":")) {
									colon2 = mTokens.eat();
									if (mTokens.get().getType() != TokenType.BRACKET_RIGHT) {
										stride = readExpression();
									}
								}
							}
						}
					}

					if (mTokens.get().getType() != TokenType.BRACKET_RIGHT) {
						if (inInterval) {
							mTokens.setPosition(save);
							break;
						} else {
							throw new LeekCompilerException(mTokens.get(), Error.CLOSING_SQUARE_BRACKET_EXPECTED);
						}
					}
					retour.addBracket(bracket, start, colon, end, colon2, stride, mTokens.get(), optionalBracket);

				} else if (word.getType() == TokenType.PAR_LEFT) {

					LeekFunctionCall function = new LeekFunctionCall(word);
					mTokens.skip(); // On avance le curseur pour être au début de l'expression

					while (mTokens.hasMoreTokens() && mTokens.get().getType() != TokenType.PAR_RIGHT) {
						if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);
						function.addParameter(readExpression(true));
						if (mTokens.get().getType() == TokenType.VIRG) mTokens.skip();
					}
					if (mTokens.hasMoreTokens() && mTokens.get().getType() != TokenType.PAR_RIGHT) {
						addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.PARENTHESIS_EXPECTED_AFTER_PARAMETERS));
					}
					function.setClosingParenthesis(mTokens.get());
					retour.addFunction(function);

				} else if (word.getType() == TokenType.OPERATOR && word.getWord().equals("?")
						&& mTokens.get(1).getType() == TokenType.DOT
						&& mTokens.get(2).getType() == TokenType.STRING) {
					// Optional chaining `obj?.field` / `obj?.method()`
					mTokens.skip(); // ?
					var dot = mTokens.eat(); // .
					var name = mTokens.get();
					retour.addObjectAccess(dot, name, true);
				} else if (word.getType() == TokenType.DOT) {
					// Object access
					var dot = mTokens.eat();
					if (mTokens.get().getType() == TokenType.STRING || mTokens.get().getType() == TokenType.CLASS || mTokens.get().getType() == TokenType.SUPER) {
						var name = mTokens.get();
						retour.addObjectAccess(dot, name);
					} else {
						addError(new AnalyzeError(dot, AnalyzeErrorLevel.ERROR, Error.VALUE_EXPECTED));
						retour.addObjectAccess(dot, null);
						mTokens.unskip();
					}
				} else if (word.getType() == TokenType.NOT && mTokens.get(1).getType() == TokenType.IN) {

					mTokens.skip(); // skip 'not'
					mTokens.skip(); // skip 'in'
					retour.addOperator(Operators.NOT_IN, word);
					continue;

				} else if (word.getType() == TokenType.IN) {

					mTokens.skip();
					retour.addOperator(Operators.IN, word);
					continue;

				} else if (word.getType() == TokenType.AS) {

					mTokens.skip();
					var type = eatType(false, true);
					if (type != null) {
						retour.addOperator(Operators.AS, word);
						retour.addExpression(type);
					}
					continue;

				} else if (isElvis(0)) {

					// Opérateur `a ?: b` : les deux tokens sont consommés ensemble.
					mTokens.skip(); // ?
					retour.addOperator(Operators.ELVIS, mTokens.eat()); // :
					continue;

				} else if (word.getType() == TokenType.OPERATOR && word.getWord().equals("instanceof")) {

					// la classe RHS est lue normalement ensuite ; on signale qu'un
					// éventuel `<...>` qui suit est un effacement de type, pas une comparaison.
					mTokens.skip();
					retour.addOperator(Operators.INSTANCEOF, word);
					// v1-4 : `a instanceof B < c` reste une comparaison
					instanceofPendingParams = LanguageFeature.GENERICS.enabledIn(version);
					continue;

				} else if (word.getType() == TokenType.OPERATOR && (!word.getWord().equals(">") || !inSet)) {

					int operator = Operators.getOperator(word.getWord(), getVersion());

					// Handle ">>", ">>=", ">>>", ">>>=" operator
					if (word.getWord().equals(">")) {
						var nextToken = mTokens.get(1);
						if (nextToken.getType() == TokenType.OPERATOR && nextToken.getWord().equals(">")) {
							mTokens.skip();
							operator = Operators.SHIFT_RIGHT;
							if (mTokens.get(1).getType() == TokenType.OPERATOR && mTokens.get(1).getWord().equals(">=")) {
								mTokens.skip();
								operator = Operators.SHIFT_UNSIGNED_RIGHT_ASSIGN;
							} else if (mTokens.get(1).getType() == TokenType.OPERATOR && mTokens.get(1).getWord().equals(">")) {
								mTokens.skip();
								operator = Operators.SHIFT_UNSIGNED_RIGHT;
							}
						} else if (nextToken.getType() == TokenType.OPERATOR && nextToken.getWord().equals(">=")) {
							operator = Operators.SHIFT_RIGHT_ASSIGN;
							mTokens.skip();
						}
						retour.addOperator(operator, word);

					} else {
						if (operator == Operators.SHIFT_RIGHT) {
							var nextToken = mTokens.get(1);
							if (nextToken.getType() == TokenType.OPERATOR && nextToken.getWord().equals(">")) {
								operator = Operators.SHIFT_UNSIGNED_RIGHT;
								mTokens.skip();
							} else if (nextToken.getType() == TokenType.OPERATOR && nextToken.getWord().equals(">=")) {
								operator = Operators.SHIFT_UNSIGNED_RIGHT_ASSIGN;
								mTokens.skip();
							}
						}

						// Là c'est soit un opérateur (+ - ...) soit un suffix
						// unaire (++ -- ) sinon on sort de l'expression
						if (Operators.isUnaryPrefix(operator)) break;
						if (operator == Operators.DOUBLE_POINT && !retour.hasTernaire()) break;

						if (Operators.isUnarySuffix(operator)) retour.addUnarySuffix(operator, word);
						else retour.addOperator(operator, word);
					}
				} else if (word.getType() == TokenType.STRING) {
					if (word.getWord().equals("is")) {
						mTokens.skip();
						word = mTokens.get();
						if (word.getWord().equals("not")) {
							Token token = mTokens.eat();
							retour.addOperator(Operators.NOTEQUALS, token);
						} else {
							retour.addOperator(Operators.EQUALS, word);
						}
						continue;
					}
					break;
				} else break;
			} else {
				// Un moins qui précède directement un nombre, ∞ et π compris, fait partie du littéral :
				// même valeur, sans l'opération du moins à l'exécution. Sauf si le nombre porte
				// un accès (-12.class, -5[0], -5()…) : le moins s'applique alors à tout l'accès, comme avant.
				Token sign = null;
				if (word.getType() == TokenType.OPERATOR && word.getWord().equals("-")
						&& isNumberLiteral(mTokens.get(1)) && !numberHasAccess(inInterval)) {
					sign = word;
					mTokens.skip();
					word = mTokens.get();
				}
				if (word.getType() == TokenType.NUMBER) {
					var minus = sign != null ? "-" : "";
					var s = word.getWord();
					if (s.contains("__")) {
						addError(new AnalyzeError(word, AnalyzeErrorLevel.ERROR, Error.MULTIPLE_NUMERIC_SEPARATORS));
					}
					if (s.endsWith("L")) {
						// Littéral big_integer : suffixe explicite `L` (#bigint). Les
						// littéraux sans `L` gardent leur comportement actuel (int/real),
						// pour ne rien changer au LS4 existant.
						var body = s.substring(0, s.length() - 1).replace("_", "");
						var radix = body.startsWith("0x") ? 16 : body.startsWith("0b") ? 2 : 10;
						if (radix != 10) body = body.substring(2);
						if (Math.ceil(body.length() * Math.log10(radix)) + minus.length() > MAX_BIG_INTEGER_LITERAL) {
							// (sa valeur s'écrit dans une chaîne du pool de constantes : elle n'y tiendrait pas, inutile de la lire)
							addError(new AnalyzeError(word, AnalyzeErrorLevel.ERROR, Error.CODE_TOO_LARGE));
							retour.addExpression(new LeekBigInteger(sign, word, BigInteger.ZERO));
						} else try {
							retour.addExpression(new LeekBigInteger(sign, word, new BigInteger(minus + body, radix)));
						} catch (NumberFormatException e) {
							addError(new AnalyzeError(word, AnalyzeErrorLevel.ERROR, Error.INVALID_NUMBER));
							retour.addExpression(new LeekBigInteger(sign, word, BigInteger.ZERO));
						}
					} else {
					try {
						var radix = s.startsWith("0x") ? 16 : s.startsWith("0b") ? 2 : 10;
						s = word.getWord().replace("_", "");
						if (radix != 10) s = s.substring(2);
						// Avec son signe : -9223372036854775808 est l'entier minimal, alors que 2^63 seul déborde
						retour.addExpression(new LeekNumber(sign, word, 0, Long.parseLong(minus + s, radix), Type.INT));
					} catch (NumberFormatException e) {
						s = word.getWord().replace("_", "");
						try {
							retour.addExpression(new LeekNumber(sign, word, Double.parseDouble(minus + s), 0, Type.REAL));
						} catch (NumberFormatException e2) {
							addError(new AnalyzeError(word, AnalyzeErrorLevel.ERROR, Error.INVALID_NUMBER));
							retour.addExpression(new LeekNumber(sign, word, 0, 0, Type.INT));
						}
					}
					}

				} else if (word.getType() == TokenType.LEMNISCATE) {

					retour.addExpression(new LeekNumber(sign, word, sign != null ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY, 0, Type.REAL));

				} else if (word.getType() == TokenType.PI) {

					retour.addExpression(new LeekNumber(sign, word, sign != null ? -Math.PI : Math.PI, 0, Type.REAL));

				} else if (word.getType() == TokenType.VAR_STRING) {

					retour.addExpression(new LeekString(word, word.getWord()));

				} else if (word.getType() == TokenType.BRACKET_LEFT) {

					retour.addExpression(readArrayOrMapOrInterval(mTokens.eat()));

				} else if (word.getType() == TokenType.BRACKET_RIGHT) {

					var token = mTokens.eat();
					if (mTokens.get().getType() == TokenType.DOT_DOT) {
						// interval `]..`
						mTokens.skip();
						retour.addExpression(readInterval(token, null));
					} else {
						// interval `]x..`
						var expression = readExpression(true);
						var dot_dot = mTokens.eat();
						if (dot_dot.getType() != TokenType.DOT_DOT) {
							addError(new AnalyzeError(word, AnalyzeErrorLevel.ERROR, Error.DOT_DOT_EXPECTED));
						}
						retour.addExpression(readInterval(token, expression));
					}

				} else if (word.getType() == TokenType.OPERATOR && word.getWord().equals("<")) {

					retour.addExpression(readSet(mTokens.eat()));

				} else if (getVersion() >= 2 && word.getType() == TokenType.ACCOLADE_LEFT) {

					// Déclaration d'un objet
					var token = mTokens.eat();
					var object = new LeekObject(token);

					while (mTokens.hasMoreTokens() && mTokens.get().getType() != TokenType.ACCOLADE_RIGHT) {
						if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);
						// Une clé est un nom. Un bloc `{ var a }` (qui n'existe pas en LeekScript)
						// arrive aussi ici : « mot-clé inattendu » sur le `var`, sans erreur en cascade.
						var keyToken = mTokens.get();
						boolean validKey = keyToken.getType() == TokenType.STRING;
						if (!validKey) {
							var error = isKeyword(keyToken) ? Error.KEYWORD_UNEXPECTED : Error.VARIABLE_NAME_EXPECTED;
							addError(new AnalyzeError(keyToken, AnalyzeErrorLevel.ERROR, error));
						}
						String key = keyToken.getWord();
						mTokens.skip();

						if (!mTokens.get().getWord().equals(":") && validKey) {
							// Même erreur qu'un ternaire sans `:`
							addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.UNCOMPLETE_EXPRESSION));
						}
						mTokens.skip();

						var value = readExpression(true);
						object.addEntry(key, value);

						if (mTokens.get().getType() == TokenType.VIRG) {
							mTokens.skip();
						}
					}
					if (mTokens.get().getType() != TokenType.ACCOLADE_RIGHT) {
						// La boucle ne s'arrête sans `}` qu'en fin de fichier
						addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.END_OF_SCRIPT_UNEXPECTED));
					}
					object.setClosingBrace(mTokens.get());
					retour.addExpression(object);

				} else if (word.getType() == TokenType.CLASS) {
					retour.addExpression(new LeekVariable(this, word, VariableType.LOCAL));
				} else if (word.getType() == TokenType.THIS) {
					retour.addExpression(new LeekVariable(this, word, VariableType.LOCAL));
				} else if (word.getType() == TokenType.TRUE) {
					retour.addExpression(new LeekBoolean(word, true));
				} else if (word.getType() == TokenType.FALSE) {
					retour.addExpression(new LeekBoolean(word, false));
				} else if (word.getType() == TokenType.FUNCTION) {
					retour.addExpression(readAnonymousFunction());
				} else if (word.getType() == TokenType.MATCH) {
					retour.addExpression(readMatch(mTokens.eat()));
				} else if (word.getType() == TokenType.NULL) {
					retour.addExpression(new LeekNull(word));
				} else if (getVersion() >= 2 && word.getType() == TokenType.NEW) {
					retour.addUnaryPrefix(Operators.NEW, word);
				} else if (word.getType() == TokenType.NOT) {
					retour.addUnaryPrefix(Operators.NOT, word);
				} else if (word.getType() == TokenType.SUPER) {
					// super doit être dans une méthode
					if (mCurrentClass == null) {
						addError(new AnalyzeError(word, AnalyzeErrorLevel.ERROR, Error.KEYWORD_MUST_BE_IN_CLASS));
						retour.addExpression(new LeekVariable(this, word, VariableType.LOCAL));
					} else {
						if (mCurrentClass.getParentToken() == null) {
							addError(new AnalyzeError(word, AnalyzeErrorLevel.ERROR, Error.SUPER_NOT_AVAILABLE_PARENT));
						}
						retour.addExpression(new LeekVariable(word, VariableType.SUPER, Type.CLASS, mCurrentClass));
					}
				} else if (word.getType() == TokenType.STRING) {

					if (mMain.hasGlobal(word.getWord())) {
						retour.addExpression(new LeekVariable(this, word, VariableType.GLOBAL));
					} else {
						retour.addExpression(new LeekVariable(this, word, VariableType.LOCAL));
					}
				} else if (word.getType() == TokenType.PAR_LEFT) {
					var leftParenthesis = mTokens.eat(); // On avance le curseur pour bien être au début de l'expression

					var exp = readExpression();
					if (mTokens.hasMoreTokens() && mTokens.get().getType() != TokenType.PAR_RIGHT) {
						throw new LeekCompilerException(mTokens.get(), Error.CLOSING_PARENTHESIS_EXPECTED);
					}
					var rightParenthesis = mTokens.get();
					retour.addExpression(new LeekParenthesis(exp, leftParenthesis, rightParenthesis));

				} else if (word.getType() == TokenType.OPERATOR) {
					// Si c'est un opérateur (il doit forcément être unaire et de type préfix (! ))
					int operator = Operators.getOperator(word.getWord(), getVersion());
					if (operator == Operators.MINUS) operator = Operators.UNARY_MINUS;
					else if (operator == Operators.DECREMENT) operator = Operators.PRE_DECREMENT;
					else if (operator == Operators.INCREMENT) operator = Operators.PRE_INCREMENT;
					else if (operator == Operators.NON_NULL_ASSERTION) operator = Operators.NOT;

					if (Operators.isUnaryPrefix(operator)) {
						// Si oui on l'ajoute
						retour.addUnaryPrefix(operator, word);
					} else {
						addError(new AnalyzeError(word, AnalyzeErrorLevel.ERROR, Error.OPERATOR_UNEXPECTED));
					}
				} else {
					addError(new AnalyzeError(word, AnalyzeErrorLevel.ERROR, Error.VALUE_EXPECTED));
				}
			}
			mTokens.skip();
		}
		mExpressionExtent = blockDepth() + checkHeight(binary + maxChain);
		// Avant de retourner, on valide l'expression
		Expression result = retour;
		if (retour.getOperator() == -1) {
			result = retour.getExpression1();
		}
		if (getVersion() == 1 && result instanceof LeekExpression) {
			var expr = (LeekExpression) result;
			if (expr.getOperator() == Operators.NOT && expr.getExpression2() == null) {
				// Un "not" tout seul est valide en LS 1.0
				result = new LeekVariable(this, expr.getOperatorToken(), VariableType.LOCAL);
			}
		}
		if (result == null) {
			addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.UNCOMPLETE_EXPRESSION));
			return incompleteExpression(statement);
		}
		try {
			result.validExpression(this, mMain);
		} catch (LeekExpressionException e) {
			addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, e.getError(), new String[] { e.getExpression() }));
			return incompleteExpression(statement);
		}
		return result;
	}

	/**
	 * Expression invalide : `var a = }` ou `var a = 1 + }`. Pour l'expression d'une instruction,
	 * l'accolade reste au bloc qu'elle ferme, sinon tout ce qui suit est décalé d'une accolade et
	 * les erreurs s'enchaînent jusqu'à la fin du fichier. Partout ailleurs le token est consommé :
	 * un `)` en trop ou un `}` dans des arguments (`f(1, }`) n'est repris par personne, le laisser
	 * ferait tourner l'analyse sur place.
	 */
	private LeekNull incompleteExpression(boolean statement) {
		// Au niveau principal hors classe, aucun bloc à fermer : consommée comme avant, sinon
		// NO_BLOC_TO_CLOSE s'ajouterait sur la même accolade
		boolean closesBlock = statement && mTokens.get().getType() == TokenType.ACCOLADE_RIGHT
			&& (mCurentBlock != mMain || mCurrentClass != null);
		return new LeekNull(closesBlock ? mTokens.get() : mTokens.eat());
	}

	/** `)`, `}` ou `;` : termine une expression, n'en commence jamais une. */
	private static boolean isExpressionEnd(Token token) {
		var type = token.getType();
		return type == TokenType.PAR_RIGHT || type == TokenType.ACCOLADE_RIGHT || type == TokenType.END_INSTRUCTION;
	}

	/** Un élément de `[…]` ou de `<…>` ne peut pas commencer par une fin d'expression : la fermeture manque. */
	private void checkElementStart(Error missingClosing) throws LeekCompilerException {
		if (isExpressionEnd(mTokens.get())) {
			throw new LeekCompilerException(mTokens.get(), missingClosing);
		}
	}

	// `match (subject) { v1, v2 -> r, _ -> r }`. Appelé avec le mot-clé `match` déjà
	// consommé ; laisse le curseur sur l'accolade fermante (consommée par la boucle appelante).
	private Expression readMatch(Token matchToken) throws LeekCompilerException {
		LeekMatch match = new LeekMatch(matchToken, mMain.getCount());

		if (mTokens.eat().getType() != TokenType.PAR_LEFT) {
			throw new LeekCompilerException(mTokens.get(), Error.OPENING_PARENTHESIS_EXPECTED);
		}
		match.setSubject(readExpression());
		if (mTokens.eat().getType() != TokenType.PAR_RIGHT) {
			throw new LeekCompilerException(mTokens.get(), Error.CLOSING_PARENTHESIS_EXPECTED);
		}
		if (mTokens.eat().getType() != TokenType.ACCOLADE_LEFT) {
			throw new LeekCompilerException(mTokens.get(), Error.OPENING_CURLY_BRACKET_EXPECTED);
		}

		while (mTokens.hasMoreTokens() && mTokens.get().getType() != TokenType.ACCOLADE_RIGHT) {
			if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);

			var values = new java.util.ArrayList<Expression>();
			boolean isDefault = false;

			// Motif : joker `_` (cas par défaut) OU liste de valeurs séparées par des virgules jusqu'à `->`.
			if (mTokens.get().getType() == TokenType.STRING && mTokens.get().getWord().equals("_")) {
				isDefault = true;
				mTokens.skip();
			} else {
				while (true) {
					// Lire le motif SANS détection de lambda : `cst -> r` est un motif, pas `cst => r`.
					mSuppressLambda = true;
					values.add(readExpression(true));
					if (mTokens.get().getType() == TokenType.VIRG) {
						mTokens.skip();
					} else {
						break;
					}
				}
			}

			if (mTokens.get().getType() != TokenType.ARROW) {
				throw new LeekCompilerException(mTokens.get(), Error.ARROW_EXPECTED);
			}
			mTokens.skip();

			var result = readExpression(true);
			match.addBranch(new LeekMatch.Branch(values, result, isDefault));

			// Séparateur de branche optionnel
			if (mTokens.get().getType() == TokenType.VIRG) {
				mTokens.skip();
			}
		}

		if (mTokens.get().getType() != TokenType.ACCOLADE_RIGHT) {
			addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.CLOSING_PARENTHESIS_EXPECTED));
		}
		match.setClosingBrace(mTokens.get());
		return match;
	}

	private Expression readSet(Token openingToken) throws LeekCompilerException {
		var set = new LeekSet(openingToken);

		while (mTokens.hasMoreTokens() && (mTokens.get().getType() != TokenType.OPERATOR || !mTokens.get().getWord().equals(">"))) {
			if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);
			checkElementStart(Error.CLOSING_CHEVRON_EXPECTED);

			var value = readExpression(true, true);

			if (mTokens.get().getType() == TokenType.DOT_DOT) {
				// Intervalle `a..b` : set d'entiers de a à b
				mTokens.skip();
				var end = readExpression(true, true);
				set.addRange(value, end);
			} else {
				set.addValue(value);
			}

			if (mTokens.get().getType() == TokenType.VIRG) {
				mTokens.skip();
			}
		}

		if (!mTokens.get().getWord().equals(">")) {
			addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.CLOSING_CHEVRON_EXPECTED));
		}

		set.setClosingToken(mTokens.get());

		return set;
	}

	private Expression readArrayOrMapOrInterval(Token openingBracket) throws LeekCompilerException {

		// Empty map `[:]`
		if (mTokens.get().getWord().equals(":")) {
			mTokens.skip();

			if (mTokens.get().getType() != TokenType.BRACKET_RIGHT) {
				throw new LeekCompilerException(mTokens.get(), Error.PARENTHESIS_EXPECTED_AFTER_PARAMETERS);
			}

			if (version >= 4) {
				var container = new LeekMap(openingBracket);
				container.setClosingBracket(mTokens.get());
				return container;
			} else {
				var container = new LegacyLeekArray(openingBracket);
				container.mIsKeyVal = true;
				container.setClosingBracket(mTokens.get());
				return container;
			}
		}

		// Empty array `[]`
		if (mTokens.get().getType() == TokenType.BRACKET_RIGHT) {
			if (version >= 4) {
				var container = new LeekArray(openingBracket);
				container.setClosingBracket(mTokens.get());
				return container;
			} else {
				var container = new LegacyLeekArray(openingBracket);
				container.setClosingBracket(mTokens.get());
				return container;
			}
		}

		// Empty interval [..]
		if (mTokens.get().getType() == TokenType.DOT_DOT) {
			mTokens.skip();
			return readInterval(openingBracket, null);
		}

		var firstExpression = readExpression(true);
		if (mTokens.get().getWord().equals(":")) {
			mTokens.skip();
			if (version >= 4) {
				return readMap(openingBracket, firstExpression);
			} else {
				return readLegacyArray(openingBracket, firstExpression, true);
			}
		} else if (mTokens.get().getType() == TokenType.DOT_DOT) {
			mTokens.skip();
			return readInterval(openingBracket, firstExpression);
		} else {
			if (version >= 4) {
				return readArray(openingBracket, firstExpression);
			} else {
				return readLegacyArray(openingBracket, firstExpression, false);
			}
		}
	}

	private Expression readMap(Token openingBracket, Expression firstExpression) throws LeekCompilerException {
		var container = new LeekMap(openingBracket);

		var secondExpression = readExpression(true);
		container.addValue(this, firstExpression, secondExpression);

		if (mTokens.get().getType() == TokenType.VIRG) {
			mTokens.skip();
		}

		while (mTokens.hasMoreTokens() && mTokens.get().getType() != TokenType.BRACKET_RIGHT) {
			if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);
			checkElementStart(Error.CLOSING_SQUARE_BRACKET_EXPECTED);
			var key = readExpression(true);

			if (!mTokens.get().getWord().equals(":")) {
				throw new LeekCompilerException(mTokens.get(), Error.SIMPLE_ARRAY);
			}
			mTokens.skip();

			var value = readExpression(true);
			container.addValue(this, key, value);

			if (mTokens.get().getType() == TokenType.VIRG) {
				mTokens.skip();
			}
		}

		container.setClosingBracket(mTokens.get());
		return container;
	}

	private Expression readArray(Token openingBracket, Expression firstExpression) throws LeekCompilerException {
		var container = new LeekArray(openingBracket);

		container.addValue(firstExpression);

		if (mTokens.get().getType() == TokenType.VIRG) {
			mTokens.skip();
		}

		while (mTokens.hasMoreTokens() && mTokens.get().getType() != TokenType.BRACKET_RIGHT) {
			if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);
			checkElementStart(Error.CLOSING_SQUARE_BRACKET_EXPECTED);
			var value = readExpression(true);
			container.addValue(value);

			if (mTokens.get().getWord().equals(":")) {
				throw new LeekCompilerException(mTokens.get(), Error.ASSOCIATIVE_ARRAY);
			}

			if (mTokens.get().getType() == TokenType.VIRG) {
				mTokens.skip();
			}
		}

		container.setClosingBracket(mTokens.get());
		return container;
	}

	private Expression readLegacyArray(Token openingBracket, Expression firstExpression, boolean isKeyVal) throws LeekCompilerException {

		var container = new LegacyLeekArray(openingBracket);

		// Empty array `[:]`
		if (mTokens.get().getWord().equals(":")) {
			container.mIsKeyVal = true;
			container.type = Type.MAP;
			mTokens.skip();

			if (mTokens.get().getType() != TokenType.BRACKET_RIGHT) {
				throw new LeekCompilerException(mTokens.get(), Error.PARENTHESIS_EXPECTED_AFTER_PARAMETERS);
			}
			container.setClosingBracket(mTokens.get());
			return container;
		}

		// Empty array `[]`
		if (mTokens.get().getType() == TokenType.BRACKET_RIGHT) {
			container.addValue(firstExpression);
			container.setClosingBracket(mTokens.get());
			return container;
		}

		if (isKeyVal) {
			var secondExpression = readExpression(true);
			container.addValue(this, firstExpression, secondExpression);
		} else {
			container.addValue(firstExpression);
		}

		if (mTokens.get().getType() == TokenType.VIRG) {
			mTokens.skip();
		}

		while (mTokens.hasMoreTokens() && mTokens.get().getType() != TokenType.BRACKET_RIGHT) {
			if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);
			checkElementStart(Error.CLOSING_SQUARE_BRACKET_EXPECTED);
			if (isKeyVal) {
				var key = readExpression(true);
				if (!mTokens.get().getWord().equals(":")) {
					throw new LeekCompilerException(mTokens.get(), Error.SIMPLE_ARRAY);
				}
				mTokens.skip();

				var value = readExpression(true);
				container.addValue(this, key, value);
			} else {
				var value = readExpression(true);
				container.addValue(value);

				if (mTokens.get().getWord().equals(":")) {
					throw new LeekCompilerException(mTokens.get(), Error.ASSOCIATIVE_ARRAY);
				}
			}

			if (mTokens.get().getType() == TokenType.VIRG) {
				mTokens.skip();
			}
		}

		container.setClosingBracket(mTokens.get());
		return container;
	}

	private Expression readInterval(Token openingBracket, Expression fromExpression) throws LeekCompilerException {

		if (mTokens.get().getType() == TokenType.BRACKET_RIGHT || mTokens.get().getType() == TokenType.BRACKET_LEFT) {
			return new LeekInterval(openingBracket, fromExpression, null, mTokens.get());
		}

		// Although an interval is not comma separated, we still parse the second
		// expression as if we did. This is in order to be more consitent as the first
		// expression is parsed as if it was comma separated
		var toExpression = readExpression(true, false, true);

		var nextToken = mTokens.get();
		if (nextToken.getWord().equals(":")) {
			throw new LeekCompilerException(mTokens.get(), Error.ASSOCIATIVE_ARRAY);
		} else if (nextToken.getType() == TokenType.VIRG) {
			throw new LeekCompilerException(mTokens.get(), Error.SIMPLE_ARRAY);
		} else if (nextToken.getType() != TokenType.BRACKET_RIGHT && nextToken.getType() != TokenType.BRACKET_LEFT) {
			throw new LeekCompilerException(mTokens.get(), Error.PARENTHESIS_EXPECTED_AFTER_PARAMETERS);
		}

		return new LeekInterval(openingBracket, fromExpression, toExpression, mTokens.get());
	}

	private LeekAnonymousFunction readAnonymousFunction() throws LeekCompilerException {
		var token = mTokens.eat();
		if (mTokens.get().getType() != TokenType.PAR_LEFT) {
			addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.PARENTHESIS_EXPECTED_AFTER_FUNCTION));
		}
		mTokens.skip(); // Left parenthesis

		// On enregistre les block actuels
		AbstractLeekBlock initialBlock = mCurentBlock;
		var previousFunction = mCurrentFunction;
		int initialLine = mLine;
		AIFile initialAI = mAI;
		AnonymousFunctionBlock block = new AnonymousFunctionBlock(mCurentBlock, mMain, token);
		// if (initialBlock.getDeclaringVariable() != null)
		// 	block.addVariable(new LeekVariable(initialBlock.getDeclaringVariable(), VariableType.LOCAL));
		mCurentBlock = block;
		setCurrentFunction(block);

		// Lecture des paramètres
		while (mTokens.hasMoreTokens() && mTokens.get().getType() != TokenType.PAR_RIGHT) {
			if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);
			boolean is_reference = false;
			if (mTokens.get().getType() == TokenType.OPERATOR && mTokens.get().getWord().equals("@")) {
				is_reference = true;
				if (getVersion() >= 2) {
					addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.WARNING, Error.REFERENCE_DEPRECATED));
				}
				mTokens.skip();
			}
			if (mTokens.get().getType() != TokenType.STRING) {
				addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.PARAMETER_NAME_EXPECTED));
			}

			var type = eatType(false, false);
			var parameter = mTokens.get();
			mTokens.skip();

			if (mTokens.get().getType() == TokenType.VIRG) {
				mTokens.skip();
			}
			// else if (mTokens.get().getType() != TokenType.PAR_RIGHT) {
			// 	type = parseType(parameter.getWord());
			// 	parameter = mTokens.get();
			// 	mTokens.skip();
			// 	if (mTokens.get().getType() == TokenType.VIRG) {
			// 		mTokens.skip();
			// 	}
			// }

			block.addParameter(this, parameter, is_reference, type);
		}
		if (mTokens.eat().getType() != TokenType.PAR_RIGHT) {
			addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.PARENTHESIS_EXPECTED_AFTER_PARAMETERS));
		}

		// Type de retour
		if (mTokens.get().getType() == TokenType.ARROW) {
			mTokens.skip();

			var returnType = eatType(false, true);
			if (returnType == null) {
				addError(new AnalyzeError(mTokens.get(), AnalyzeErrorLevel.ERROR, Error.TYPE_EXPECTED));
			} else {
				block.setReturnType(returnType.getType());
				block.setDeclaredReturn(returnType);
			}
		}

		// Ouverture des accolades
		if (mTokens.eat().getType() != TokenType.ACCOLADE_LEFT) {
			throw new LeekCompilerException(mTokens.get(), Error.OPENING_CURLY_BRACKET_EXPECTED);
		}

		// Lecture du corp de la fonction
		while (mTokens.hasMoreTokens()) {
			if (isInterrupted()) throw new LeekCompilerException(mTokens.get(), Error.AI_TIMEOUT);

			// Fermeture des blocs ouverts
			endCurrentInstruction();
			if (!mTokens.hasMoreTokens()) break;

			// On regarde si on veut fermer la fonction anonyme
			if (mTokens.get().getType() == TokenType.ACCOLADE_RIGHT && mCurentBlock == block) {
				block.setEndToken(mTokens.get());
				break;// Fermeture de la fonction anonyme
			} else {
				compileWord();
			}
		}

		// Ajout de la fonction
		mMain.addAnonymousFunction(block);

		// On remet le bloc initial
		mCurentBlock = initialBlock;
		mLine = initialLine;
		mAI = initialAI;
		setCurrentFunction(previousFunction);

		return new LeekAnonymousFunction(block, token);
	}

	public boolean isKeyword(Token word) {
		// En v3+, la lexie est case-sensitive : si le token est de type STRING,
		// c'est que LexicalParser n'a pas trouvé de match dans KEYWORDS — donc
		// ce N'EST PAS un keyword. On évite ainsi un Set.contains + hash sur
		// chaque déclaration de variable / classe / paramètre.
		if (getVersion() >= 3) {
			if (word.getType() == TokenType.STRING) return false;
			return LexicalParser.reservedWordsSet.contains(word.getWord());
		}
		// v1-2 : matching insensible à la casse, lowercase puis lookup.
		return LexicalParser.reservedWordsSet.contains(word.getWord().toLowerCase());
	}

	/**
	 * v5 : déclare `name` au premier niveau du module (fonction, classe, globale, `export var`).
	 * False si le module importe déjà ce nom : un nom n'a qu'une liaison par module.
	 */
	private boolean declareTopLevel(Token name) {
		return !LanguageFeature.MODULES.enabledIn(getVersion()) || mModule.declare(name.getWord());
	}

	public boolean isAvailable(Token word, boolean allFunctions) {
		if (getVersion() >= 3 && isKeyword(word)) return false;
		// if(LeekFunctions.isFunction(word) >= 0 || mMain.hasGlobal(word) ||
		// mMain.hasUserFunction(word, allFunctions) ||
		// mCurentBlock.hasVariable(word)) return false;
		if (mMain.hasGlobal(word.getWord()) || mMain.hasUserFunction(word.getWord(), allFunctions, mModule) || mCurentBlock.hasVariable(word.getWord())) return false;
		return true;
	}

	// disponibilité d'un nom pour DÉCLARER une fonction. En v5, un conflit avec une autre
	// fonction du même nom est autorisé (surcharge) ; les conflits avec un mot-clé, une globale ou
	// une variable/classe non-fonction restent interdits. v1-4 : comportement identique à isAvailable.
	private boolean isFunctionNameAvailableForDeclaration(Token word) {
		if (getVersion() >= 3 && isKeyword(word)) return false;
		if (mMain.hasGlobal(word.getWord())) return false;
		// hasVariable est polymorphe (FunctionBlock n'inspecte QUE ses propres locales) : on garde
		// EXACTEMENT le prédicat de l'ancien isAvailable(word, false) pour que v1-4 reste byte-identique.
		boolean varConflict = mCurentBlock.hasVariable(word.getWord());
		boolean functionConflict = mMain.hasUserFunction(word.getWord(), false, mModule);
		if (!LanguageFeature.FUNCTION_OVERLOADING.enabledIn(getVersion())) {
			return !(varConflict || functionConflict);
		}
		// v5 : un conflit avec une autre FONCTION est autorisé (surcharge) ; pas avec une
		// variable/classe non-fonction. Le conflit fonction seul (functionConflict) passe.
		if (varConflict) {
			var existing = mCurentBlock.getVariable(word.getWord(), false);
			if (existing != null && existing.getVariableType() != VariableType.FUNCTION) return false;
		}
		return true;
	}

	public boolean isGlobalAvailable(Token word) {
		if (getVersion() <= 2) {
			if (word.getWord().equalsIgnoreCase("in") || word.getWord().equalsIgnoreCase("global") || word.getWord().equalsIgnoreCase("var") || word.getWord().equalsIgnoreCase("for") || word.getWord().equalsIgnoreCase("else") || word.getWord().equalsIgnoreCase("if") || word.getWord().equalsIgnoreCase("break") || word.getWord().equalsIgnoreCase("return") || word.getWord().equalsIgnoreCase("do") || word.getWord().equalsIgnoreCase("while") || word.getWord().equalsIgnoreCase("function") || word.getWord().equalsIgnoreCase("true") || word.getWord().equalsIgnoreCase("false") || word.getWord().equalsIgnoreCase("null")) return false;
		}
		if (getVersion() >= 3 && isKeyword(word)) return false;
		// if(LeekFunctions.isFunction(word) >= 0 || mMain.hasUserFunction(word,
		// false) || mCurentBlock.hasVariable(word)) return false;
		if (mMain.hasUserFunction(word.getWord(), false, mModule) || mCurentBlock.hasVariable(word.getWord())) return false;
		return true;
	}

	public String getString() {
		return mMain.getCode();
	}

	public AbstractLeekBlock getCurrentBlock() {
		return mCurentBlock;
	}

	public AbstractLeekBlock getCurrentFunction() {
		return mCurrentFunction;
	}

	// #43 T3 : mode silencieux pour l'analyse d'une variante monomorphisée. Une variante
	// spécialisée peut rendre le corps invalide (ex. `x[0]` quand x est spécialisé int) : ses
	// diagnostics ne doivent PAS atteindre l'utilisateur (le code générique était valide). On
	// compte les erreurs niveau ERROR pour décider d'abandonner la variante (→ générique).
	// Pile (la création d'une variante peut, en cascade, en créer d'autres) : chaque niveau
	// compte ses propres erreurs ; toute analyse de variante en cours supprime l'émission.
	private final java.util.ArrayList<int[]> silentStack = new java.util.ArrayList<>();

	/**
	 * Variantes monomorphisées (cf FunctionBlock.monomorphicVariantFor) : chacune réanalyse le corps
	 * de sa fonction, et y crée celles de ses appels, dans la même pile. Au-delà de ces plafonds,
	 * l'appel garde la fonction générique, de même sens.
	 */
	public static final int MAX_VARIANTS_PER_PROGRAM = 512;
	public static final int MAX_VARIANT_NESTING = 4;
	private int mVariants = 0;
	private int mVariantNesting = 0;

	/** Une variante de plus peut s'analyser : à refermer par {@link #endVariant}. */
	public boolean beginVariant() {
		if (mVariants >= MAX_VARIANTS_PER_PROGRAM || mVariantNesting >= MAX_VARIANT_NESTING) return false;
		mVariants++;
		mVariantNesting++;
		return true;
	}

	public void endVariant() {
		mVariantNesting--;
	}

	public void beginSilent() {
		silentStack.add(new int[] { 0 });
	}

	public int endSilent() {
		return silentStack.remove(silentStack.size() - 1)[0];
	}

	/** Whether the program declares a {@code @pure} function: otherwise nothing is recorded. */
	public boolean tracksPurity() {
		return mMain.hasPureFunction();
	}

	/**
	 * Whether the function/method currently being analyzed is annotated {@code @pure}.
	 * Nested anonymous functions reset the current function, so side effects inside a
	 * lambda defined within a {@code @pure} function are not attributed to it.
	 */
	private boolean inPureFunction() {
		return mCurrentFunction instanceof TestEntry entry && entry.hasAnnotation(Annotation.PURE);
	}

	/** The function currently being analyzed has a direct side effect, reported if it is {@code @pure}. */
	public void sideEffect(Location location, String detail) throws LeekCompilerException {
		if (mCurrentFunction != null) mCurrentFunction.markImpure();
		if (inPureFunction()) PurityChecker.reportNotPure(this, location, detail);
	}

	/**
	 * The function currently being analyzed calls {@code callee}. From a {@code @pure}
	 * function, the call is checked once the whole program is analyzed: {@code callee}
	 * may be analyzed later, and is judged on its transitive purity.
	 */
	public void recordCallee(FunctionBlock callee, Location location) {
		if (mCurrentFunction == null) return;
		if (mCurrentFunction.addCallee(callee)) mCallers.add(mCurrentFunction);
		// A monomorphized variant re-analyzes a body silently: its calls were already recorded.
		if (inPureFunction() && silentStack.isEmpty()) mDeferredPureCalls.add(new PureCall(callee, location));
	}

	/**
	 * Resolves deferred {@code @pure} call checks once the full call graph is known.
	 * A call from a pure function is only flagged when the callee is transitively
	 * impure, so calling an unannotated-but-actually-pure function is allowed.
	 */
	private void resolvePurity() throws LeekCompilerException {
		if (mDeferredPureCalls.isEmpty()) return;
		// Impure = direct side effect, or calls an impure function: propagated to a fixed
		// point, which handles recursion and mutual recursion without any assumption.
		boolean changed = true;
		while (changed) {
			changed = false;
			for (var caller : mCallers) {
				if (caller.isImpure()) continue;
				for (var callee : caller.getCallees()) {
					if (callee.isImpure()) {
						caller.markImpure();
						changed = true;
						break;
					}
				}
			}
		}
		for (var call : mDeferredPureCalls) {
			if (call.callee().isImpure()) {
				PurityChecker.reportNotPure(this, call.location(), call.callee().getName());
			}
		}
	}

	public void addError(AnalyzeError analyzeError) throws LeekCompilerException {
		if (!silentStack.isEmpty()) {
			if (analyzeError.level == AnalyzeErrorLevel.ERROR) silentStack.get(silentStack.size() - 1)[0]++;
			return;
		}
		this.mAI.getErrors().add(analyzeError);
		if (this.mAI.getErrors().size() > 10000) {
			throw new LeekCompilerException(mTokens.getEndOfFileToken(), Error.TOO_MUCH_ERRORS);
		}
	}

	public void setCurrentBlock(AbstractLeekBlock block) {
		mCurentBlock = block;
	}

	public LexicalParserTokenStream getTokenStream() {
		return mTokens;
	}

	public MainLeekBlock getMainBlock() {
		return mMain;
	}

	public int getVersion() {
		return this.version;
	}

	public ClassDeclarationInstruction getCurrentClass() {
		return mCurrentClass;
	}

	public void setCurrentClass(ClassDeclarationInstruction clazz) {
		this.mCurrentClass = clazz;
	}

	public void setCurrentFunction(AbstractLeekBlock block) {
		// System.out.println("setCurrentFunction " + block);
		this.mCurrentFunction = block;
	}

	public AIFile getAI() {
		return mAI;
	}

	public void setMainBlock(MainLeekBlock main) {
		this.mMain = main;
		mCurentBlock = main;
		mCurrentFunction = main;
		// Par défaut, on compile dans le module principal (entrypoint + include()).
		// importModule*() écrasera ça via setModule() pour les fichiers importés.
		this.mModule = main.getMainModule();
	}

	public leekscript.compiler.bloc.Module getModule() {
		return mModule;
	}

	public void setModule(leekscript.compiler.bloc.Module module) {
		this.mModule = module;
	}

	public boolean isInConstructor() {
		if (mCurrentClass != null) {
			return mCurentBlock.isInConstructor();
		}
		return false;
	}

	public String getCurrentClassVariable() {
		if (mCurrentClass != null) {
			return "u_" + mCurrentClass.getInternalName(); // préfixée par son module v5
		}
		return null;
	}

	public Options getOptions() {
		return options;
	}
}
