package leekscript.compiler;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import leekscript.common.FunctionType;
import leekscript.common.ArrayType;
import leekscript.common.LanguageFeature;
import leekscript.common.Type;
import leekscript.compiler.bloc.AbstractLeekBlock;
import leekscript.compiler.bloc.FunctionBlock;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.Expression;
import leekscript.compiler.expression.LeekArrayAccess;
import leekscript.compiler.expression.LeekBoolean;
import leekscript.compiler.expression.LeekExpression;
import leekscript.compiler.expression.LeekFunctionCall;
import leekscript.compiler.expression.LeekNumber;
import leekscript.compiler.expression.LeekTernaire;
import leekscript.compiler.expression.LeekVariable;
import leekscript.compiler.expression.LeekVariable.VariableType;
import leekscript.compiler.expression.Operators;
import leekscript.compiler.instruction.LeekGlobalDeclarationInstruction;
import leekscript.compiler.instruction.LeekVariableDeclarationInstruction;

/**
 * Type d'une `var` locale déduit de ses écritures, en non strict (cf LanguageFeature.VAR_INFERENCE).
 *
 * Une `var` devient `integer`, `real` ou `boolean`, comme si ce type était écrit, quand :
 * - chacune de ses écritures donne à coup sûr une valeur de ce type, jamais `null` ni un autre genre
 *   (une valeur « exacte », cf exactType) : aucune conversion n'est insérée, la valeur rangée est celle
 *   que la variable non typée aurait contenue ;
 * - chacune de ses lectures sert là où le type exact ne change ni un diagnostic ni le code d'une
 *   opération (cf Need) : calcul sur des valeurs exactes, comparaison, condition, indice d'un tableau non
 *   typé, valeur d'une variable non typée, valeur jetée, retour, argument d'un paramètre non typé.
 *   Une lecture qu'aucun de ces contextes ne relève laisse la variable dynamique.
 *
 * Tout se décide avant l'analyse, qui ne se rejoue pas : écritures et lectures sont relevées pendant
 * preAnalyze, où les noms sont résolus, puis un plus grand point fixe (cf solve) rend dynamiques les
 * variables qui ne tiennent pas. Le reste du compilateur voit une variable typée ; ce qui doit rester
 * comme sans inférence (type de retour inféré d'une fonction, affinage `if (x == null) { x = v }`,
 * messages des diagnostics) lit baselineType.
 */
public final class VarInference {

	/** Coupe-circuit : `-Dleekscript.inferVars=false` coupe tout, `-Dleekscript.inferVars=5` coupe les v2 à v4, `=4` les v2 et v3 seules. */
	private static final String SWITCH = System.getProperty("leekscript.inferVars", "");
	public static final boolean ENABLED = !SWITCH.equals("false");
	private static final int MIN_VERSION = SWITCH.matches("\\d+") ? Integer.parseInt(SWITCH) : 0;

	/** Là où l'inférence ne s'applique pas : ne relève rien, ne type rien. */
	public static final VarInference DISABLED = new VarInference(null);

	public static boolean enabledIn(int version, boolean strict) {
		return ENABLED && !strict && version >= MIN_VERSION && LanguageFeature.VAR_INFERENCE.enabledIn(version);
	}

	/** Ce que le contexte d'une expression demande de sa valeur pour que le type exact n'y change rien. */
	private enum Need {
		/** Valeur jetée, rangée dans une variable non typée, retournée, ou argument d'un paramètre non typé. */
		VALUE,
		/** Condition, opérande de `!`, `&&`, `||`, `xor`. */
		BOOL,
		/** Côté de `<`, `>`, `<=`, `>=` (avec l'autre côté s'il n'est pas une variable nue). */
		NUMBER,
		/** Indice d'un tableau non typé. */
		INT,
		/** `==`, `!=` : les deux côtés exacts, du même genre. */
		EQUAL,
	}

	private static final class Candidate {
		final LeekVariableDeclarationInstruction declaration;
		/** Type supposé, null une fois la variable rendue dynamique */
		Type type;
		/** La valeur initiale, puis les affectations et incréments (null : écriture illisible) */
		final List<Expression> writes = new ArrayList<>();
		final List<LeekVariable> references = new ArrayList<>();
		// Pendant solve : les arbres distincts qui couvrent ses lectures, une lecture que rien ne couvre, les
		// candidates à revérifier si elle devient dynamique, sa présence dans la liste de travail
		final List<Claim> readClaims = new ArrayList<>();
		boolean uncovered;
		final List<Candidate> dependents = new ArrayList<>(2);
		boolean queued;

		// v1-v4 : globale jamais réécrite, ses lectures écrites comme sa valeur (cf global) ; declaration est alors null
		LeekGlobalDeclarationInstruction global;
		// v1-v4 : paramètre `parameter` (≥ 0) de `function`, typé par les arguments de tous ses appels (cf parameter)
		FunctionBlock function;
		int parameter = -1;
		List<Expression> arguments;

		Candidate(LeekVariableDeclarationInstruction declaration) {
			this.declaration = declaration;
		}
	}

	/** Un arbre d'expression exact et ce que son contexte en demande. */
	private static final class Claim {
		final Need need;
		final Expression root;
		/** L'autre côté d'une comparaison, vérifié avec root */
		Expression other;
		/** Appel de fonction utilisateur dont root est l'argument `argument` */
		LeekFunctionCall call;
		int argument;
		/** Tableau indexé par root, une candidate qui doit rester dynamique */
		Candidate tabular;

		Claim(Need need, Expression root) {
			this.need = need;
			this.root = root;
		}
	}

	private final MainLeekBlock main;
	private final IdentityHashMap<LeekVariableDeclarationInstruction, Candidate> candidates = new IdentityHashMap<>();
	// v1-v4 : une globale candidate au moins (rangée sur sa déclaration, cf global) ; v1 : les lectures de globales candidates
	// qui ne livrent que leur valeur (cf globalValueUse)
	private boolean globals = false;
	private final Set<LeekVariable> globalValueUses = Collections.newSetFromMap(new IdentityHashMap<>());
	// v1 : globale candidate passée nue à une fonction système, et le nom de celle-ci : sûre si elle n'est pas redéfinie,
	// ce qui ne se sait qu'à la fin du preAnalyze (cf globalBoxStaysHome)
	private final IdentityHashMap<LeekVariable, String> globalSystemArguments = new IdentityHashMap<>();
	private final List<Candidate> pending = new ArrayList<>();
	// Lecture ou cible d'incrément → l'arbre qui la couvre. preAnalyze relève les enfants avant les parents,
	// et un arbre s'arrête aux opérateurs qui relèvent eux-mêmes leurs opérandes : chaque lecture n'est
	// couverte que par un arbre.
	private final IdentityHashMap<LeekVariable, Claim> claims = new IdentityHashMap<>();
	// Cibles d'une affectation dont la valeur est jetée (instruction seule, `for`)
	private final Set<LeekVariable> statementTargets = Collections.newSetFromMap(new IdentityHashMap<>());
	// v1-v4 : les appels directs de chaque fonction utilisateur, et le nombre de fois où son nom est lu (appels
	// compris) : une fonction lue ailleurs que pour l'appeler est une valeur, ses paramètres restent dynamiques
	private final IdentityHashMap<FunctionBlock, List<LeekFunctionCall>> calls = new IdentityHashMap<>();
	private final IdentityHashMap<FunctionBlock, Integer> functionReads = new IdentityHashMap<>();

	public VarInference(MainLeekBlock main) {
		this.main = main;
	}

	private boolean active() {
		return main != null;
	}

	/** v1 : `/` et `%` y rendent null quand le diviseur vaut zéro : exacts seulement devant un diviseur non nul (cf nonZero). */
	private boolean v1() {
		return main.getVersion() <= 1;
	}

	/** v1 à v4 : paramètres typés par leurs arguments (cf parameter). La v5 infère le type de retour et crée des variantes. */
	private boolean parameters() {
		return beforeV5(main.getVersion());
	}

	/** Versions où l'inférence type les paramètres par leurs arguments et où un indice entier part sans être emballé (cf LeekArrayAccess.indexed). */
	public static boolean beforeV5(int version) {
		return !LanguageFeature.PARAMETER_TYPE_INFERENCE.enabledIn(version);
	}

	/** Versions où une globale littérale jamais réécrite se lit comme sa valeur (cf global, MainLeekBlock.registerConstantGlobals). */
	public static boolean constantGlobals(int version) {
		return version <= 4;
	}

	/**
	 * Un diviseur qui ne vaut jamais zéro : un nombre littéral non nul, ou une candidate typée dont la seule
	 * écriture est sa valeur initiale, un tel nombre (`var H = 600`). Si elle redevient dynamique, ce qui la lit
	 * se revérifie (cf readCandidates).
	 */
	private boolean nonZero(Expression divisor) {
		var t = divisor == null ? null : divisor.trim();
		if (t instanceof LeekNumber n) return nonZero(n);
		if (t instanceof LeekVariable v) {
			var c = candidate(v);
			return c != null && c.type != null && c.writes.size() == 1 && c.writes.get(0) != null
				&& c.writes.get(0).trim() instanceof LeekNumber n && nonZero(n);
		}
		return false;
	}

	private static boolean nonZero(LeekNumber n) {
		return n.getType() == Type.INT ? n.getLongValue() != 0 : n.getType() == Type.REAL && n.getDoubleValue() != 0;
	}

	/* ---------- Relevé, pendant preAnalyze ---------- */

	/** `var x = valeur` : locale, sans type écrit, avec une valeur. */
	public void declare(LeekVariableDeclarationInstruction declaration, Expression value) {
		if (!active()) return;
		var c = new Candidate(declaration);
		c.writes.add(value);
		candidates.put(declaration, c);
		pending.add(c);
		claim(Need.VALUE, value);
	}

	/**
	 * v1-v4 : le paramètre `index` de la fonction nommée `function`, sans type écrit, ni `@`, ni valeur par défaut.
	 * Il prend un type si chaque appel lui passe une valeur exacte de ce type (cf parameterType) : comme une
	 * `var` dont chaque argument serait une écriture initiale. Sa fonction l'écrit alors comme un paramètre typé
	 * (cf FunctionBlock.setParameterType) et ses appels lui passent la valeur convertie.
	 */
	public void parameter(LeekVariableDeclarationInstruction declaration, FunctionBlock function, int index) {
		if (!active() || !parameters() || candidates.containsKey(declaration)) return;
		var c = new Candidate(declaration);
		c.function = function;
		c.parameter = index;
		candidates.put(declaration, c);
		pending.add(c);
	}

	/**
	 * v1-v4 : une globale initialisée par un littéral avant tout autre code (cf MainLeekBlock.registerConstantGlobals).
	 * Si rien ne la réécrit (ni écriture, ni `@`, ni foreach), elle vaut toujours ce littéral : chacune de ses lectures
	 * qui sert là où le type exact ne change rien, comme pour une `var` (cf Need), prend son type et s'écrit comme sa
	 * valeur (cf LeekVariable.setConstantValue) ; les autres restent des lectures de sa Box (v1) ou de son champ. Une globale se lit sans
	 * opération : le littéral rend ce que rendait la lecture.
	 */
	public void global(LeekGlobalDeclarationInstruction global) {
		if (!active() || global.getInferenceCandidate() != null) return;
		var c = new Candidate(null);
		c.global = global;
		c.writes.add(global.getValue());
		// (rangée sur la déclaration, sans table d'identité : cf candidate)
		global.setInferenceCandidate(c);
		globals = true;
		pending.add(c);
	}

	/**
	 * v1 : `e`, une globale candidate lue nue là où seule sa valeur sert (opérande d'un opérateur, condition, indice) : sa
	 * Box n'en sort pas (cf globalBoxStaysHome).
	 */
	private void globalValueUse(Expression e) {
		var v = v1() ? candidateGlobal(e) : null;
		if (v != null) globalValueUses.add(v);
	}

	/** `e`, une globale candidate lue nue, null sinon. */
	private LeekVariable candidateGlobal(Expression e) {
		return globals && e != null && e.trim() instanceof LeekVariable v && v.getVariableType() == VariableType.GLOBAL && candidate(v) != null ? v : null;
	}

	/**
	 * v1 : la Box d'une globale candidate ne sort par aucune de ses lectures : une fonction qui la recevrait (paramètre
	 * `@`, appel dynamique, Box rendue par `return`) pourrait la réécrire. Une lecture est sûre si elle ne livre que sa
	 * valeur (cf globalValueUse, systemArgument), ou si elle devient la constante (son arbre tient, cf solve) : il n'y a
	 * plus de Box à livrer. v1 seulement : v2-v4 rangent la globale dans un champ, sans Box, et `@` n'y passe plus par
	 * référence ; une lecture qui n'est pas la constante y lit le champ, qui vaut le littéral.
	 */
	private boolean globalBoxStaysHome(Candidate c) {
		for (var r : c.references) {
			if (globalValueUses.contains(r) || systemArgument(r)) continue;
			var claim = claims.get(r);
			if (claim == null || claim.root.trim() != r || !evaluate(claim)) return false;
		}
		return true;
	}

	/** Argument nu d'une fonction système (cf call), ni redéfinie (appelée alors par sa valeur), ni masquée par une fonction utilisateur. */
	private boolean systemArgument(LeekVariable r) {
		var name = globalSystemArguments.get(r);
		return name != null && main.getUserFunction(name) == null && !main.isRedefinedFunction(name);
	}

	/** v1-v4 : le nom d'une fonction utilisateur lu (pour l'appeler ou comme valeur). */
	public void functionRead(FunctionBlock function) {
		if (active() && parameters() && function != null) functionReads.merge(function, 1, Integer::sum);
	}

	/**
	 * v1-v4 : un appel direct de fonction utilisateur. Ses arguments sont relevés : un argument part dans un
	 * paramètre non typé (comme pour un appel en instruction, cf claimValue) ou dans un paramètre typé par
	 * l'inférence, qui reçoit la même valeur.
	 */
	public void call(LeekFunctionCall call) {
		if (!active() || !parameters()) return;
		var f = userFunction(call);
		if (f == null) {
			// Une fonction système reçoit la valeur de ses arguments (cf LeekFunctionCall.passesValueV1)
			var name = globals && v1() ? call.systemFunctionName() : null;
			if (name != null) {
				for (int i = 0; i < call.getParameterCount(); i++) {
					var a = candidateGlobal(call.getParameter(i));
					if (a != null) globalSystemArguments.put(a, name);
				}
			}
			return;
		}
		calls.computeIfAbsent(f, k -> new ArrayList<>()).add(call);
		for (int i = 0; i < call.getParameterCount(); i++) {
			var claim = claim(Need.VALUE, call.getParameter(i));
			if (claim != null) {
				claim.call = call;
				claim.argument = i;
			}
		}
	}

	/** Lecture ou cible d'écriture résolue vers une variable locale. */
	public void reference(LeekVariable variable) {
		var c = candidate(variable);
		if (c != null) c.references.add(variable);
	}

	/** `@x` : partagée par référence, la variable reste dynamique. */
	public void share(Expression e) {
		if (e != null && e.trim() instanceof LeekVariable v) {
			var c = candidate(v);
			if (c != null) c.writes.add(null);
		}
	}

	/** Écrite sans affectation lisible (`for (x in t)` sans `var`) : la variable reste dynamique. */
	public void overwritten(LeekVariableDeclarationInstruction declaration) {
		var c = declaration == null || candidates.isEmpty() ? null : candidates.get(declaration);
		if (c != null) c.writes.add(null);
	}

	/** Affectation, affectation composée ou incrément. */
	public void write(LeekExpression e) {
		if (!active()) return;
		if (Operators.isIncrement(e.getOperator())) {
			if (e.getExpression2() != null && e.getExpression2().trim() instanceof LeekVariable target) {
				var c = candidate(target);
				if (c != null) c.writes.add(e);
			}
			return;
		}
		if (e.getExpression1() instanceof LeekVariable target) {
			var c = candidate(target);
			if (c != null) c.writes.add(e);
			// Rangée dans une variable non typée : rien n'y dépend du type de la valeur, sauf l'affinage
			// `if (x == null) { x = v }`, qui lit son type d'avant l'inférence (cf baselineType)
			if (c != null || isUntypedStorage(target) && target.getVariableType() != VariableType.ARGUMENT) claim(Need.VALUE, e.getExpression2());
		}
	}

	/** Expression dont la valeur est jetée : instruction seule, initialisation ou incrément d'un `for`. */
	public void statement(Expression e) {
		if (!active() || e == null) return;
		if (e.trim() instanceof LeekExpression x && !(x instanceof LeekTernaire) && Operators.isAssign(x.getOperator())) {
			// La cible n'est qu'écrite (relevé par write)
			if (x.getExpression1() instanceof LeekVariable target && candidate(target) != null) statementTargets.add(target);
			return;
		}
		claimValue(e);
	}

	public void condition(Expression e) {
		if (!active()) return;
		globalValueUse(e);
		claim(Need.BOOL, e);
	}

	/**
	 * `t[i]` : indice d'un tableau non typé (local, paramètre ou globale), dont le type ne vérifie rien, ou
	 * d'un tableau au type écrit `Array<…>` (cf declaredArray) : un tableau lit l'indice par longint, et son
	 * code (cases primitives comprises, cf LeekArrayAccess.primitiveElement) rend pour un entier exact ce que
	 * rend la forme générique.
	 */
	public void index(Expression tabular, Expression index) {
		if (!active() || index == null) return;
		globalValueUse(index);
		if (tabular.trim() instanceof LeekVariable v) {
			// Une candidate (`var a = [1, 2]`) n'est un tableau non typé que si elle reste dynamique (cf evaluate)
			var c = candidate(v);
			if (c != null || isUntypedStorage(v)) {
				var claim = claim(Need.INT, index);
				if (claim != null) claim.tabular = c;
				return;
			}
		}
		// v5 seulement : le Java des IA v4 n'en a pas besoin et ne change pas
		if (main.getVersion() >= 5 && declaredArray(tabular) != null) claim(Need.INT, index);
	}

	/**
	 * Le type `Array<…>` écrit de `e` : une locale, un paramètre ou une globale déclarés ainsi, ou une case
	 * (`m[i]`) d'un tel tableau dont l'élément est un tableau ; null sinon (map, type inféré, `?[`…).
	 */
	private static ArrayType declaredArray(Expression e) {
		var t = e.trim();
		Type type = null;
		if (t instanceof LeekVariable v) {
			var kind = v.getVariableType();
			if (kind == VariableType.LOCAL || kind == VariableType.ARGUMENT || kind == VariableType.GLOBAL) type = v.getWrittenType();
		} else if (t instanceof LeekArrayAccess access && access.isPlainIndex() && declaredArray(access.getTabular()) instanceof ArrayType outer) {
			type = outer.element();
		}
		return type instanceof ArrayType at ? at : null;
	}

	/**
	 * `return e`. Sans inférence du type de retour (bloc principal, fonction anonyme, méthode sans type
	 * écrit, toute fonction en v4), un arbre exact ou un appel de fonction utilisateur. Avec (fonction
	 * nommée v5 sans type écrit), un arbre exact, qui compte dans l'union pour son type d'avant l'inférence (cf
	 * LeekReturnInstruction.analyze) : le type de retour de la fonction, et tout ce qu'en font ses
	 * appelants, ne bouge pas. Pas d'appel : le type d'une variante n'a pas de « type d'avant ».
	 */
	public void returned(Expression e, AbstractLeekBlock function, int version) {
		if (!active() || e == null) return;
		if (function instanceof FunctionBlock f && !f.isReturnTypeWritten() && LanguageFeature.RETURN_TYPE_INFERENCE.enabledIn(version)) {
			claim(Need.VALUE, e);
		} else if (returnsAny(function)) {
			claimValue(e);
		}
	}

	/** Opérateurs dont le résultat est un booléen quel que soit le type des opérandes. */
	public void operator(LeekExpression e) {
		if (!active()) return;
		var e1 = e.getExpression1();
		var e2 = e.getExpression2();
		globalValueUse(e1);
		globalValueUse(e2);
		switch (e.getOperator()) {
			case Operators.LESS, Operators.LESSEQUALS, Operators.MORE, Operators.MOREEQUALS -> {
				comparisonSide(e1, e2);
				comparisonSide(e2, e1);
			}
			case Operators.EQUALS, Operators.NOTEQUALS -> {
				var claim = collect(e2, collect(e1, null, Need.EQUAL, e1), Need.EQUAL, e1);
				if (claim != null) claim.other = e2;
			}
			case Operators.NOT -> claim(Need.BOOL, e2);
			case Operators.AND, Operators.OR, Operators.XOR -> {
				claim(Need.BOOL, e1);
				claim(Need.BOOL, e2);
			}
			default -> {}
		}
	}

	/**
	 * Un côté d'une comparaison. Variable nue : l'autre côté peut être n'importe quoi (`i < count(a)`), le
	 * type de la variable n'apparaît que dans le message d'un diagnostic, où il reste `any` (cf
	 * baselineType). Sinon les deux côtés doivent être exacts.
	 */
	private void comparisonSide(Expression side, Expression other) {
		if (side == null || other == null) return;
		var claim = claim(Need.NUMBER, side);
		if (claim != null && !(side.trim() instanceof LeekVariable)) claim.other = other;
	}

	/** Valeur jetée ou rendue : un appel de fonction utilisateur relève ses arguments, sinon l'arbre. */
	private void claimValue(Expression e) {
		if (e.trim() instanceof LeekFunctionCall call && userFunction(call) != null) {
			for (int i = 0; i < call.getParameterCount(); i++) {
				var claim = claim(Need.VALUE, call.getParameter(i));
				if (claim != null) {
					claim.call = call;
					claim.argument = i;
				}
			}
			return;
		}
		claim(Need.VALUE, e);
	}

	/** L'arbre de `e`, null s'il ne lit aucune candidate (rien n'est alloué alors). */
	private Claim claim(Need need, Expression e) {
		return e == null ? null : collect(e, null, need, e);
	}

	/** Relève les candidates de l'arbre exact de `e`, à travers les opérateurs transparents ; crée l'arbre à la première. */
	private Claim collect(Expression e, Claim claim, Need need, Expression root) {
		if (e == null) return claim;
		var t = e.trim();
		if (t instanceof LeekVariable v) {
			if (candidate(v) != null) {
				if (claim == null) claim = new Claim(need, root);
				claims.put(v, claim);
			}
		} else if (t instanceof LeekTernaire x) {
			// Sa condition est relevée par le ternaire
			claim = collect(x.getExpression2(), collect(x.getExpression1(), claim, need, root), need, root);
		} else if (t instanceof LeekExpression x && transparent(x.getOperator())) {
			claim = collect(x.getExpression2(), collect(x.getExpression1(), claim, need, root), need, root);
		}
		return claim;
	}

	private static boolean transparent(int op) {
		return switch (op) {
			case Operators.ADD, Operators.MINUS, Operators.MULTIPLIE, Operators.DIVIDE, Operators.MODULUS,
				Operators.INTEGER_DIVISION, Operators.UNARY_MINUS,
				Operators.BITAND, Operators.BITOR, Operators.BITXOR, Operators.BITNOT,
				Operators.SHIFT_LEFT, Operators.SHIFT_RIGHT, Operators.SHIFT_UNSIGNED_RIGHT,
				Operators.INCREMENT, Operators.DECREMENT, Operators.PRE_INCREMENT, Operators.PRE_DECREMENT -> true;
			default -> false;
		};
	}

	/* ---------- Résolution, au début de l'analyse ---------- */

	/** v1, l'analyse finie : les candidates typées dont la Box est privée se rangent sans Box (cf LeekVariableDeclarationInstruction.unboxIfPrivateV1). */
	public void unboxPrivateV1() {
		for (var c : candidates.values()) if (c.type != null) c.declaration.unboxIfPrivateV1();
	}

	/**
	 * Plus grand point fixe sur les variables relevées depuis le dernier appel : chacune part du type
	 * de sa valeur initiale (calculé dans l'ordre des déclarations, une valeur ne lisant que des variables
	 * déclarées avant elle), puis toute variable dont une écriture ou une lecture ne tient pas sous les
	 * hypothèses courantes devient dynamique, jusqu'à stabilité. Des retraits seulement : ça termine, et
	 * c'est sûr par récurrence sur l'exécution (chaque écriture range un T si toutes les variables lues
	 * en contiennent un). Liste de travail : un retrait ne fait revérifier que les variables dont une
	 * écriture ou un arbre de lecture lit la variable retirée.
	 */
	public void solve(WordCompiler compiler) throws LeekCompilerException {
		if (pending.isEmpty()) return;
		var batch = new ArrayList<>(pending);
		pending.clear();
		boolean parameters = false;
		for (var c : batch) {
			if (c.parameter >= 0) {
				c.type = parameterType(c);
				parameters = true;
			} else {
				c.type = exactType(c.writes.get(0));
			}
		}
		// v1-v4 : un paramètre prend le type de son premier argument, qui peut lire une variable ou un paramètre
		// relevé après lui, et une variable la valeur d'un paramètre : jusqu'à stabilité (un type ne fait que
		// passer de null à connu, exactType rendant null dès qu'il lit un null)
		for (boolean changed = parameters; changed; ) {
			changed = false;
			for (var c : batch) {
				if (c.type != null || c.parameter >= 0 && c.arguments == null) continue;
				c.type = c.parameter >= 0 ? argumentsType(c) : exactType(c.writes.get(0));
				changed |= c.type != null;
			}
		}
		for (var c : batch) {
			// Ajouts groupés par c : un doublon ne peut être que le dernier ajouté
			Consumer<Candidate> dependsOn = d -> { if (d.dependents.isEmpty() || d.dependents.get(d.dependents.size() - 1) != c) d.dependents.add(c); };
			for (var w : c.writes) readCandidates(w, dependsOn);
			if (c.arguments != null) for (var a : c.arguments) readCandidates(a, dependsOn);
			for (var r : c.references) {
				var claim = claims.get(r);
				if (claim == null) {
					if (!statementTargets.contains(r)) c.uncovered = true;
				} else if (c.readClaims.isEmpty() || c.readClaims.get(c.readClaims.size() - 1) != claim) {
					// Les lectures d'un même arbre se suivent dans le relevé
					c.readClaims.add(claim);
					readCandidates(claim.root, dependsOn);
					readCandidates(claim.other, dependsOn);
					if (claim.tabular != null) dependsOn.accept(claim.tabular);
				}
			}
		}
		var work = new ArrayDeque<>(batch);
		for (var c : batch) c.queued = true;
		while (!work.isEmpty()) {
			compiler.checkInterrupted();
			var c = work.poll();
			c.queued = false;
			if (c.type != null && !holds(c)) {
				c.type = null;
				for (var d : c.dependents) {
					if (!d.queued && d.type != null) {
						d.queued = true;
						work.add(d);
					}
				}
			}
		}
		// v1-v4 : les paramètres typés le sont dans leur fonction, avant l'analyse des appels
		var typed = new java.util.LinkedHashSet<FunctionBlock>();
		for (var c : batch) {
			if (c.parameter >= 0 && c.type != null) {
				c.function.setParameterType(c.parameter, c.type);
				typed.add(c.function);
			}
		}
		for (var f : typed) f.parameterTypesInferred();
		// v1-v4 : les lectures d'une globale constante dont l'arbre tient sous les types finaux
		for (var c : batch) {
			if (c.global == null || c.type == null) continue;
			var literal = c.global.constantLiteral();
			for (var r : c.references) {
				var claim = claims.get(r);
				if (claim != null && evaluate(claim)) r.setConstantValue(literal, !v1());
			}
		}
		// Reste ce que lit l'analyse : le type de chaque candidate (cf typeOf, baselineType)
		for (var c : batch) {
			for (var r : c.references) {
				claims.remove(r);
				statementTargets.remove(r);
				if (c.global != null) {
					globalValueUses.remove(r);
					globalSystemArguments.remove(r);
				}
			}
			c.references.clear();
			c.writes.clear();
			c.arguments = null;
			c.readClaims.clear();
			c.dependents.clear();
		}
	}

	/**
	 * Les candidates dont dépend exactType(e) : ses variables, sauf sous un opérateur qui rend un booléen sans
	 * lire ses opérandes (cf exactType). Pas collect, qui s'arrête à tout opérateur non transparent.
	 */
	private void readCandidates(Expression e, Consumer<Candidate> out) {
		if (e == null) return;
		var t = e.trim();
		if (t instanceof LeekVariable v) {
			var c = candidate(v);
			if (c != null) out.accept(c);
		} else if (t instanceof LeekTernaire x) {
			readCandidates(x.getExpression1(), out);
			readCandidates(x.getExpression2(), out);
		} else if (t instanceof LeekExpression x && !isBooleanResult(x.getOperator())) {
			readCandidates(x.getExpression1(), out);
			readCandidates(x.getExpression2(), out);
		}
	}

	/** Opérateurs dont la valeur est un booléen quels que soient les opérandes (cf exactType). */
	private static boolean isBooleanResult(int op) {
		return switch (op) {
			case Operators.NOT, Operators.LESS, Operators.LESSEQUALS, Operators.MORE, Operators.MOREEQUALS,
				Operators.EQUALS, Operators.NOTEQUALS, Operators.EQUALS_EQUALS, Operators.NOT_EQUALS_EQUALS,
				Operators.AND, Operators.OR, Operators.XOR, Operators.INSTANCEOF, Operators.IN, Operators.NOT_IN -> true;
			default -> false;
		};
	}

	private boolean holds(Candidate c) {
		if (c.global != null) {
			// Rien ne la réécrit (isReassigned : affectation, incrément, foreach ; une écriture relevée en plus de sa valeur :
			// `@x`) et, en v1, sa Box ne sort pas ; ses lectures typées se décident une à une (cf solve)
			return c.writes.size() == 1 && !c.global.getGlobalVariable().isReassigned() && (!v1() || globalBoxStaysHome(c));
		}
		// Les écritures du corps, après la valeur initiale d'une variable (pas un paramètre : ses arguments)
		int first = c.parameter >= 0 ? 0 : 1;
		// Réécrite (cf LeekVariable.setReassigned) sans qu'aucune écriture n'ait été relevée : une forme
		// d'écriture que le relevé ne connaît pas
		if (c.writes.size() == first && c.declaration.getVariable() != null && c.declaration.getVariable().isReassigned()) return false;
		if (c.parameter >= 0) {
			// Chaque argument, une valeur exacte du type : sans conversion (un integer passé à un real changerait la valeur reçue)
			for (var a : c.arguments) if (exactType(a) != c.type) return false;
		} else if (exactType(c.writes.get(0)) != c.type) {
			// La valeur initiale, quelle que soit sa forme (`var y = x++` : la valeur de x++)
			return false;
		}
		for (int i = first; i < c.writes.size(); i++) {
			if (!writeHolds(c.type, c.writes.get(i))) return false;
		}
		if (c.uncovered) return false;
		for (var claim : c.readClaims) {
			if (!evaluate(claim)) return false;
		}
		return true;
	}

	private boolean writeHolds(Type type, Expression w) {
		if (!(w instanceof LeekExpression e)) return false;
		int op = e.getOperator();
		if (Operators.isIncrement(op)) return isNumber(type);
		var value = exactType(e.getExpression2());
		if (value == null) return false;
		return switch (op) {
			case Operators.ASSIGN -> value == type;
			case Operators.ADDASSIGN, Operators.MINUSASSIGN, Operators.MULTIPLIEASSIGN ->
				type == Type.INT ? value == Type.INT : type == Type.REAL && isNumber(value);
			// v1 : une division ou un modulo par zéro rend null (cf AI.div_v1, AI.mod)
			case Operators.DIVIDEASSIGN -> !v1() && type == Type.REAL && isNumber(value);
			case Operators.MODULUSASSIGN -> !v1() && type == Type.INT && value == Type.INT;
			case Operators.INTEGER_DIVISION_EQ, Operators.BITAND_ASSIGN, Operators.BITOR_ASSIGN,
				Operators.BITXOR_ASSIGN, Operators.SHIFT_LEFT_ASSIGN, Operators.SHIFT_RIGHT_ASSIGN, Operators.SHIFT_UNSIGNED_RIGHT_ASSIGN ->
				type == Type.INT && value == Type.INT;
			default -> false;
		};
	}

	private boolean evaluate(Claim claim) {
		if (claim.tabular != null && claim.tabular.type != null) return false;
		if (claim.call != null) {
			var callee = (LeekVariable) claim.call.getCallExpression().trim();
			var f = callee.getFunctionDeclaration();
			if (main.isOverloaded(f) || main.hasRedefinedFunctions() && main.isRedefinedFunction(callee.getName())
				|| f.hasTypeParameters() || claim.argument >= f.countParameters()
				|| f.isParameterTyped(claim.argument) || f.isReference(claim.argument)) return false;
		}
		var a = exactType(claim.root);
		if (a == null) return false;
		return switch (claim.need) {
			case VALUE -> true;
			case BOOL -> a == Type.BOOL;
			case INT -> a == Type.INT;
			case NUMBER -> isNumber(a) && (claim.other == null || isNumber(exactType(claim.other)));
			case EQUAL -> {
				var b = exactType(claim.other);
				yield b != null && (a == b || isNumber(a) && isNumber(b));
			}
		};
	}

	private static boolean isNumber(Type t) {
		return t != null && t.isPrimitiveNumber();
	}

	/**
	 * Type de la valeur de `e` si elle est sûre d'être un integer, un real ou un boolean (jamais null),
	 * sous les hypothèses courantes ; null sinon. Liste blanche : littéraux, variables, calculs.
	 */
	private Type exactType(Expression e) {
		if (e == null) return null;
		var t = e.trim();
		if (t instanceof LeekNumber n) return isNumber(n.getType()) ? n.getType() : null;
		if (t instanceof LeekBoolean) return Type.BOOL;
		if (t instanceof LeekVariable v) {
			var c = candidate(v);
			return c != null ? c.type : typedVariable(v);
		}
		if (t instanceof LeekTernaire x) {
			var a = exactType(x.getExpression1());
			return a != null && a == exactType(x.getExpression2()) ? a : null;
		}
		if (!(t instanceof LeekExpression x)) return null;
		if (isBooleanResult(x.getOperator())) return Type.BOOL;
		switch (x.getOperator()) {
			case Operators.UNARY_MINUS: {
				var a = exactType(x.getExpression2());
				return isNumber(a) ? a : null;
			}
			case Operators.INCREMENT, Operators.DECREMENT, Operators.PRE_INCREMENT, Operators.PRE_DECREMENT: {
				var a = x.getExpression2() != null && x.getExpression2().trim() instanceof LeekVariable ? exactType(x.getExpression2()) : null;
				return isNumber(a) ? a : null;
			}
			case Operators.BITNOT:
				return exactType(x.getExpression2()) == Type.INT ? Type.INT : null;
			default:
		}
		var a = exactType(x.getExpression1());
		var b = exactType(x.getExpression2());
		if (a == null || b == null) return null;
		return switch (x.getOperator()) {
			case Operators.ADD, Operators.MINUS, Operators.MULTIPLIE ->
				a == Type.INT && b == Type.INT ? Type.INT : isNumber(a) && isNumber(b) ? Type.REAL : null;
			case Operators.DIVIDE -> (!v1() || nonZero(x.getExpression2())) && isNumber(a) && isNumber(b) ? Type.REAL : null;
			case Operators.MODULUS -> (!v1() || nonZero(x.getExpression2())) && a == Type.INT && b == Type.INT ? Type.INT : null;
			case Operators.INTEGER_DIVISION, Operators.BITAND, Operators.BITOR, Operators.BITXOR,
				Operators.SHIFT_LEFT, Operators.SHIFT_RIGHT, Operators.SHIFT_UNSIGNED_RIGHT ->
				a == Type.INT && b == Type.INT ? Type.INT : null;
			default -> null;
		};
	}

	/** Locale ou paramètre au type primitif écrit (ou posé par une variante) : son emplacement Java est primitif. */
	private static Type typedVariable(LeekVariable v) {
		if (v.getVariableType() != VariableType.LOCAL && v.getVariableType() != VariableType.ARGUMENT) return null;
		var declaration = v.getDeclaration();
		if (declaration == null || declaration.isIterator() || v.isBox()) return null;
		var type = declaration.getType();
		return type == Type.INT || type == Type.REAL || type == Type.BOOL ? type : null;
	}

	/**
	 * v1-v4 : le type de départ du paramètre `c` (cf argumentsType), null s'il ne peut pas être typé : la fonction doit
	 * n'être lue que pour être appelée directement, avec tous ses arguments, et l'argument ne pas pouvoir être lu en
	 * retard (cf argumentReadLate). Remplit c.arguments.
	 */
	private Type parameterType(Candidate c) {
		var f = c.function;
		var fcalls = calls.get(f);
		if (fcalls == null || functionReads.getOrDefault(f, 0) != fcalls.size()) return null;
		// (au-delà, des paramètres long ou double, deux emplacements chacun, approcheraient la limite de 255 de la JVM)
		if (f.countParameters() > 60) return null;
		if (f.getMinParameters() != f.getMaxParameters() || f.isVariant() || f.hasTypeParameters() || main.isOverloaded(f)) return null;
		if (main.isRedefinedFunction(f.getName()) || leekscript.runner.LeekFunctions.getValue(f.getName(), true) != null) return null;
		if (c.declaration.isCaptured()) return null;
		c.arguments = new ArrayList<>(fcalls.size());
		for (var call : fcalls) {
			if (call.getParameterCount() != f.countParameters() || argumentReadLate(call, c.parameter)) {
				c.arguments = null;
				return null;
			}
			c.arguments.add(call.getParameter(c.parameter));
		}
		return argumentsType(c);
	}

	/** Le type du premier argument de `c` qui en a un (un appel récursif, `f(n - 1)`, peut précéder `f(10)`) : holds les vérifie tous. */
	private Type argumentsType(Candidate c) {
		for (var a : c.arguments) {
			var type = exactType(a);
			if (type != null) return type;
		}
		return null;
	}

	/**
	 * v1 : une variable passée nue à un paramètre non typé y part par sa Box, que l'appelé lit après tous les
	 * arguments (cf LeekFunctionCall.argumentByValueV1) ; un paramètre typé reçoit sa valeur à sa place dans
	 * l'ordre. Les deux ne diffèrent que si un argument suivant peut la changer : par une écriture, ou par un
	 * appel, une fonction anonyme ou une référence `@`, qui peuvent toucher à la variable autrement. (v2-v4 passent
	 * la valeur dans l'ordre, typée ou non : le refus y est seulement prudent.)
	 */
	private static boolean argumentReadLate(LeekFunctionCall call, int index) {
		if (!(call.getParameter(index).trim() instanceof LeekVariable v) || v.getDeclaration() == null) return false;
		for (int i = index + 1; i < call.getParameterCount(); i++) {
			if (mayChange(call.getParameter(i), v.getDeclaration())) return true;
		}
		return false;
	}

	private static boolean mayChange(Expression e, LeekVariableDeclarationInstruction variable) {
		if (e == null) return false;
		var t = e.trim();
		if (t instanceof LeekVariable || t instanceof LeekNumber || t instanceof LeekBoolean) return false;
		// (un ternaire est une LeekExpression dont la condition n'est pas lisible ici)
		if (t instanceof LeekTernaire) return true;
		if (t instanceof LeekExpression x) {
			int op = x.getOperator();
			if (op == Operators.REFERENCE) return true;
			if (Operators.isAssign(op) || Operators.isIncrement(op)) {
				var target = (Operators.isIncrement(op) ? x.getExpression2() : x.getExpression1());
				if (target != null && target.trim() instanceof LeekVariable w && w.getDeclaration() == variable) return true;
			}
			return mayChange(x.getExpression1(), variable) || mayChange(x.getExpression2(), variable);
		}
		if (t instanceof LeekArrayAccess a) return mayChange(a.getTabular(), variable) || mayChange(a.getCase(), variable);
		// Appel, fonction anonyme, tout le reste : peut-être
		return true;
	}

	/* ---------- Lectures par le reste du compilateur ---------- */

	/** Le type inféré d'une déclaration, null si elle reste dynamique. */
	public Type typeOf(LeekVariableDeclarationInstruction declaration) {
		var c = candidates.isEmpty() ? null : candidates.get(declaration);
		return c == null ? null : c.type;
	}

	/**
	 * Le type qu'aurait `e` sans l'inférence : celui que l'analyse lui donne, sauf dans un arbre de calcul qui
	 * lit une variable inférée, où la variable vaut `any` et le type de chaque opération est recalculé par
	 * les mêmes règles que l'analyse (LeekExpression.analyze, LeekTernaire.analyze) : `any + integer` vaut
	 * `any`, `string + any` vaut `string`, `/` rend un real, `\\` et les bits suivent bitResultType (en v5,
	 * `integer | big_integer` sur une opérande `any`). `version` : celle du code de `e`.
	 */
	public Type baselineType(Expression e, int version) {
		if (candidates.isEmpty() || !readsInferred(e)) return e.getType();
		var t = e.trim();
		if (t instanceof LeekVariable) return Type.ANY;
		if (t instanceof LeekTernaire x) return LeekTernaire.branchesType(baselineType(x.getExpression1(), version), baselineType(x.getExpression2(), version));
		var x = (LeekExpression) t;
		var e1 = x.getExpression1();
		var e2 = x.getExpression2();
		return switch (x.getOperator()) {
			case Operators.ADD -> baselineType(e1, version).add(baselineType(e2, version));
			case Operators.MINUS -> baselineType(e1, version).sub(baselineType(e2, version));
			case Operators.MULTIPLIE, Operators.MODULUS -> baselineType(e1, version).mul(baselineType(e2, version));
			case Operators.UNARY_MINUS, Operators.INCREMENT, Operators.DECREMENT, Operators.PRE_INCREMENT, Operators.PRE_DECREMENT -> baselineType(e2, version);
			case Operators.BITAND, Operators.BITOR, Operators.BITXOR, Operators.INTEGER_DIVISION ->
				LeekExpression.bitResultType(e1 != null ? baselineType(e1, version) : Type.INT, baselineType(e2, version), version);
			case Operators.SHIFT_LEFT, Operators.SHIFT_RIGHT, Operators.SHIFT_UNSIGNED_RIGHT ->
				LeekExpression.bitResultType(e1 != null ? baselineType(e1, version) : Type.INT, Type.INT, version);
			case Operators.BITNOT -> LeekExpression.bitResultType(baselineType(e2, version), Type.INT, version);
			// `/` : un real quoi qu'il arrive
			default -> e.getType();
		};
	}

	/** L'arbre de calcul de `e` lit-il une variable inférée ? */
	private boolean readsInferred(Expression e) {
		if (e == null) return false;
		var t = e.trim();
		if (t instanceof LeekVariable v) {
			var c = candidate(v);
			return c != null && c.type != null;
		}
		if (t instanceof LeekTernaire x) return readsInferred(x.getExpression1()) || readsInferred(x.getExpression2());
		return t instanceof LeekExpression x && transparent(x.getOperator()) && (readsInferred(x.getExpression1()) || readsInferred(x.getExpression2()));
	}

	/* ---------- Utilitaires ---------- */

	private Candidate candidate(LeekVariable v) {
		// Sans candidate, pas de recherche : elle donnerait un hash d'identité à la déclaration, ce qui décale
		// ceux des objets suivants (et l'ordre des tables qui en dépendent) même là où l'inférence ne sert pas
		if (v.getVariableType() == VariableType.GLOBAL) return !globals || v.getGlobalDeclaration() == null ? null : (Candidate) v.getGlobalDeclaration().getInferenceCandidate();
		if (candidates.isEmpty()) return null;
		var declaration = v.getDeclaration();
		return declaration == null ? null : candidates.get(declaration);
	}

	private static FunctionBlock userFunction(LeekFunctionCall call) {
		var callee = call.getCallExpression();
		if (callee == null || !(callee.trim() instanceof LeekVariable v) || v.getVariableType() != VariableType.FUNCTION) return null;
		return v.getFunctionDeclaration();
	}

	/** Emplacement non typé : local, paramètre ou globale au type `any` (pas une candidate, cf appelants). */
	private static boolean isUntypedStorage(LeekVariable v) {
		var kind = v.getVariableType();
		return (kind == VariableType.LOCAL || kind == VariableType.ARGUMENT || kind == VariableType.GLOBAL) && v.getType() == Type.ANY;
	}

	private static boolean returnsAny(AbstractLeekBlock function) {
		if (function instanceof MainLeekBlock) return true;
		if (function == null || function.hasDeclaredReturn()) return false;
		return function.getType() instanceof FunctionType ft && ft.returnType() == Type.ANY;
	}
}
