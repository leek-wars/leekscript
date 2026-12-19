package leekscript.compiler.bloc;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import leekscript.compiler.Location;
import leekscript.compiler.Token;
import leekscript.compiler.AnalyzeError;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.AnalyzeError.AnalyzeErrorLevel;
import leekscript.compiler.expression.LeekType;
import leekscript.compiler.instruction.ClassDeclarationInstruction;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.LeekVariable;
import leekscript.runner.LeekFunctions;
import leekscript.compiler.instruction.LeekBreakInstruction;
import leekscript.compiler.instruction.LeekContinueInstruction;
import leekscript.compiler.instruction.LeekExpressionInstruction;
import leekscript.compiler.instruction.LeekInstruction;
import leekscript.compiler.instruction.LeekReturnInstruction;
import leekscript.compiler.instruction.LeekVariableDeclarationInstruction;
import leekscript.common.Annotation;
import leekscript.common.Error;
import leekscript.common.Type;
import leekscript.compiler.NarrowingInfo;
import leekscript.compiler.OpsGroups;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;

public abstract class AbstractLeekBlock extends LeekInstruction {

	protected ArrayList<LeekInstruction> mInstructions = new ArrayList<LeekInstruction>();
	protected AbstractLeekBlock mParent = null;
	// Lazy : la majorité des blocs (if/while/for sans var decl interne) restent
	// vides. ~145 HashMap allouées par compile de Quantum dont la plupart inutiles.
	protected HashMap<String, LeekVariable> mVariables = null;

	protected Token mDeclaringVariable = null;
	protected boolean mDeclaringVariableUsed = false;
	protected boolean mAccolade = true;
	protected MainLeekBlock mMain = null;
	protected int mEndInstruction = 0;
	protected boolean full = false;
	protected Map<String, Type> mNarrowedPropertyTypes = null;
	protected Set<NarrowingInfo.MapEntry> mPresentEntries = null; // cf isPresentEntry
	// Mis à true dans le constructeur des sous-classes qui override getVariable
	// (ClassMethodBlock). Plus rapide qu'un appel virtuel à overridesGetVariable()
	// dans la boucle de getVariable.
	protected boolean overridesGetVariable = false;

	/** Nombre de blocs englobants (cf WordCompiler.checkDepth). */
	private final int mDepth;

	// v1, boucle la plus externe de sa fonction : les déclarations de ses passages dont la Box peut être
	// reprise d'un passage à l'autre (cf LeekVariableDeclarationInstruction.reusesBoxV1)
	private ArrayList<LeekVariableDeclarationInstruction> reusedBoxes = null;

	// v5 : fonction ou méthode, type de retour écrit (`-> integer`, `Color f()`), pour son enum
	private LeekType declaredReturn = null;

	public void setDeclaredReturn(LeekType type) {
		declaredReturn = type;
	}

	public boolean hasDeclaredReturn() {
		return declaredReturn != null;
	}

	public ClassDeclarationInstruction getReturnEnum() {
		return declaredReturn == null ? null : declaredReturn.getEnum();
	}

	public AbstractLeekBlock(AbstractLeekBlock parent, MainLeekBlock main) {
		mParent = parent;
		mMain = main;
		mDepth = parent != null ? parent.mDepth + 1 : 0;
	}

	private boolean isLoop() {
		return this instanceof WhileBlock || this instanceof DoWhileBlock || this instanceof ForBlock || this instanceof ForeachBlock || this instanceof ForeachKeyBlock;
	}

	/** v1 : `declaration`, déclarée dans `block` de `function`, relevée par la boucle la plus externe de `function` qui l'englobe ; vrai s'il y en a une. */
	public static boolean registerReusedBox(AbstractLeekBlock block, AbstractLeekBlock function, LeekVariableDeclarationInstruction declaration) {
		AbstractLeekBlock outer = null;
		// (arrêt aussi à tout bloc-fonction : la Box d'une fonction anonyme ne doit pas sortir de sa lambda)
		for (var b = block; b != null && b != function && !(b instanceof FunctionBlock || b instanceof AnonymousFunctionBlock || b instanceof ClassMethodBlock || b instanceof MainLeekBlock); b = b.mParent) {
			if (b.isLoop()) outer = b;
		}
		if (outer == null) return false;
		if (outer.reusedBoxes == null) outer.reusedBoxes = new ArrayList<>(4);
		outer.reusedBoxes.add(declaration);
		return true;
	}

	/** v1 : les déclarations dont la boucle `instruction` reprend la Box d'un passage à l'autre (cf registerReusedBox), null s'il n'y en a pas. */
	private static List<LeekVariableDeclarationInstruction> reusedBoxes(MainLeekBlock mainblock, LeekInstruction instruction) {
		if (!(instruction instanceof AbstractLeekBlock block) || block.reusedBoxes == null) return null;
		var reused = new ArrayList<LeekVariableDeclarationInstruction>(block.reusedBoxes.size());
		for (var d : block.reusedBoxes) if (d.reusesBoxV1(mainblock)) reused.add(d);
		return reused.isEmpty() ? null : reused;
	}

	/**
	 * Une instruction du bloc. Une boucle qui reprend des Box s'écrit dans un bloc Java à elle, `{ <Box> <boucle> }` :
	 * ses Box ne vivent pas après elle, comme les Box d'avant, que l'on créait dans la boucle.
	 */
	private static void writeJavaInstruction(MainLeekBlock mainblock, JavaWriter writer, LeekInstruction instruction) {
		var reused = reusedBoxes(mainblock, instruction);
		if (reused == null) {
			instruction.writeJavaCode(mainblock, writer, false);
			return;
		}
		writer.addCode("{ ");
		try {
			for (var d : reused) d.openReusedBox(mainblock, writer);
			instruction.writeJavaCode(mainblock, writer, false);
		} finally {
			for (var d : reused) d.closeReusedBox();
		}
		writer.addLine("}");
	}

	public AbstractLeekBlock getParent() {
		return mParent;
	}

	public int getDepth() {
		return mDepth;
	}

	// Type guard (#42) : un callable porteur d'un prédicat `-> p is T` affine son
	// argument quand l'appel sert de condition. Seuls FunctionBlock et ClassMethodBlock
	// en posent un ; défaut = aucun guard (lu polymorphiquement par NarrowingInfo).
	public int getTypeGuardParam() {
		return -1;
	}

	public Type getTypeGuardType() {
		return null;
	}

	public ConditionalBloc getLastOpenedConditionalBlock() {
		LeekInstruction block = lastInstruction();
		if (block instanceof ConditionalBloc) {
			// C'est une condition
			ConditionalBloc condition = (ConditionalBloc) block;
			if (condition.hasAccolade())
				return condition;
			if (condition.getCondition() == null)
				return null;
			ConditionalBloc new_block = condition.getLastOpenedConditionalBlock();
			if (new_block != null)
				return new_block;
			return condition;
		}
		return null;
	}

	public int getCount() {
		if (mParent != null)
			return mParent.getCount();
		return 1;
	}

	/** Variables déclarées dans ce bloc (null si aucune), cf ModuleScopeInstruction. */
	public HashMap<String, LeekVariable> getVariables() {
		return mVariables;
	}

	public void setVariables(HashMap<String, LeekVariable> variables) {
		mVariables = variables;
	}

	public void addInstruction(WordCompiler compiler, LeekInstruction instruction) throws LeekCompilerException {
		if (mEndInstruction != 0) {
			compiler.addError(new AnalyzeError(instruction.getLocation(), AnalyzeErrorLevel.ERROR, Error.CANT_ADD_INSTRUCTION_AFTER_BREAK));
		}
		mEndInstruction = instruction.getEndBlock();
		mInstructions.add(instruction);
	}

	public void noAccolade() {
		mAccolade = false;
	}

	public boolean hasAccolade() {
		return mAccolade;
	}

	public void setDeclaringVariable(Token variable) {
		mDeclaringVariable = variable;
		mDeclaringVariableUsed = false;
	}

	public Token getDeclaringVariable() {
		mDeclaringVariableUsed = true;
		return mDeclaringVariable;
	}

	public boolean isDeclaringVariableUsed() {
		return mDeclaringVariableUsed;
	}

	public void checkEndBlock() {
		if (mParent != null)
			mParent.mEndInstruction = getEndBlock();
	}

	public AbstractLeekBlock endInstruction() {
		if (!mAccolade && mParent != null && isFull()) {
			// if(this instanceof ConditionalBloc){
			// ConditionalBloc bloc = (ConditionalBloc) this;
			// do{
			// bloc = bloc.getParentCondition();
			// } while(bloc != null);
			// }
			checkEndBlock();
			return mParent.endInstruction();
		}
		return this;
	}

	public void addVariable(LeekVariable variable) {
		if (mVariables == null) mVariables = new HashMap<>();
		mVariables.put(variable.getName(), variable);
	}

	// @pure (cf WordCompiler.resolvePurity) : impure = effet de bord direct relevé à l'analyse, puis
	// appel d'une fonction impure. Champs plutôt que tables de hachage : un hash d'identité calculé
	// décalerait ceux des autres objets, donc l'ordre d'autres tables et le Java écrit.
	private boolean mImpure = false;
	private ArrayList<AbstractLeekBlock> mCallees = null;

	/** Au début de l'analyse d'une méthode ou du bloc principal, qui peuvent être réanalysés : pas de relevés cumulés. */
	protected void resetPurity() {
		mImpure = false;
		mCallees = null;
	}

	public void markImpure() {
		mImpure = true;
	}

	public boolean isImpure() {
		return mImpure;
	}

	/** Vrai au premier appelé relevé. */
	public boolean addCallee(AbstractLeekBlock callee) {
		boolean first = mCallees == null;
		if (first) mCallees = new ArrayList<>();
		mCallees.add(callee);
		return first;
	}

	public List<AbstractLeekBlock> getCallees() {
		return mCallees;
	}

	// Boucle (v5) : effets de son corps, [from, to[ dans MainLeekBlock.preAnalyzedEffects. Un tour
	// peut relire ce que le précédent a réassigné.
	private int mLoopEffectsFrom = 0;
	private int mLoopEffectsTo = 0;

	protected void beginLoopEffects(WordCompiler compiler) {
		mLoopEffectsFrom = compiler.getMainBlock().getPreAnalyzedEffects();
	}

	protected void endLoopEffects(WordCompiler compiler) {
		mLoopEffectsTo = compiler.getMainBlock().getPreAnalyzedEffects();
	}

	/** À l'entrée de la boucle : ce que son corps peut réassigner l'est peut-être déjà. */
	protected void invalidateLoopEffects(WordCompiler compiler) {
		compiler.getMainBlock().invalidatePreAnalyzedEffects(mLoopEffectsFrom, mLoopEffectsTo);
	}

	/**
	 * Affinages de propriétés d'un bloc (`receveur.champ`) en v5, avec l'instant où chacun a été
	 * posé : un appel, ou une écriture du champ ou du receveur, le périme (cf MainLeekBlock.isNarrowingStale).
	 */
	protected static class NarrowedProperties extends HashMap<String, Type> {
		private final HashMap<String, Integer> ticks;

		NarrowedProperties(Map<String, Type> base) {
			super(base == null ? Map.of() : base);
			ticks = base instanceof NarrowedProperties properties ? new HashMap<>(properties.ticks) : new HashMap<>();
		}

		void narrow(Map<String, Type> narrowings, int tick) {
			putAll(narrowings);
			for (var key : narrowings.keySet()) ticks.put(key, tick);
		}

		boolean isStale(String key, MainLeekBlock main) {
			var tick = ticks.get(key);
			if (tick == null) return false;
			if (main.isNarrowingStale(tick)) return true;
			int dot = key.indexOf('.');
			return main.isNarrowingStale(tick, key.substring(0, dot), key.substring(dot + 1));
		}
	}

	/** `base` complété de `narrowings`, sans modifier `base`. */
	protected Map<String, Type> narrowedProperties(Map<String, Type> base, Map<String, Type> narrowings) {
		if (!mMain.hasSafeFieldNarrowing()) {
			var merged = base == null ? new HashMap<String, Type>() : new HashMap<>(base);
			merged.putAll(narrowings);
			return merged;
		}
		var properties = new NarrowedProperties(base);
		properties.narrow(narrowings, mMain.getNarrowingTick());
		return properties;
	}

	/**
	 * Look up a narrowed property type (e.g. "x.field") in this block or parent blocks.
	 * Used by LeekObjectAccess during type narrowing. v5 : null aussi si l'affinage a été périmé
	 * depuis (cf NarrowedProperties) ; celui d'un bloc parent, plus ancien, l'est alors aussi.
	 */
	public Type getNarrowedPropertyType(String key) {
		if (mNarrowedPropertyTypes != null) {
			var type = mNarrowedPropertyTypes.get(key);
			if (type != null) {
				return mNarrowedPropertyTypes instanceof NarrowedProperties properties && properties.isStale(key, mMain) ? null : type;
			}
		}
		if (mParent != null) return mParent.getNarrowedPropertyType(key);
		return null;
	}

	/**
	 * Applique des narrowings de propriétés le temps d'analyser une sous-expression
	 * (cf. NarrowingInfo.applyTrue(block)) ; renvoie l'état à rendre ensuite à
	 * restoreNarrowedPropertyTypes. La map en place n'est jamais modifiée.
	 */
	public Map<String, Type> narrowPropertyTypes(Map<String, Type> narrowings) {
		var saved = mNarrowedPropertyTypes;
		if (narrowings == null || narrowings.isEmpty()) return saved;
		mNarrowedPropertyTypes = narrowedProperties(saved, narrowings);
		return saved;
	}

	public void restoreNarrowedPropertyTypes(Map<String, Type> saved) {
		mNarrowedPropertyTypes = saved;
	}

	/**
	 * Case de map présente ici (`mapContainsKey(m, k)` vrai dans ce bloc ou un bloc parent),
	 * cf LeekArrayAccess.
	 */
	public boolean isPresentEntry(NarrowingInfo.MapEntry entry) {
		for (var block = this; block != null; block = block.mParent) {
			if (block.mPresentEntries != null && block.mPresentEntries.contains(entry)) return true;
		}
		return false;
	}

	/** Une case de map présente ici, n'importe laquelle ? Sans allocation, avant isPresentEntry. */
	public boolean hasPresentEntries() {
		for (var block = this; block != null; block = block.mParent) {
			if (block.mPresentEntries != null) return true;
		}
		return false;
	}

	/**
	 * Comme narrowPropertyTypes, pour des cases de map : renvoie l'état à rendre à
	 * restorePresentEntries. Les ensembles ne sont jamais modifiés en place : `entries` peut
	 * être gardé tel quel.
	 */
	public Set<NarrowingInfo.MapEntry> addPresentEntries(Set<NarrowingInfo.MapEntry> entries) {
		var saved = mPresentEntries;
		if (entries == null || entries.isEmpty()) return saved;
		if (saved == null) {
			mPresentEntries = entries;
		} else {
			var merged = new HashSet<>(saved);
			merged.addAll(entries);
			mPresentEntries = merged;
		}
		return saved;
	}

	public void restorePresentEntries(Set<NarrowingInfo.MapEntry> saved) {
		mPresentEntries = saved;
	}

	public LeekInstruction lastInstruction() {
		return mInstructions.size() == 0 ? null : mInstructions.get(mInstructions.size() - 1);
	}

	public ArrayList<LeekInstruction> getInstructions() {
		return mInstructions;
	}

	public boolean hasVariable(String variable) {
		return getVariable(variable, false) != null;
	}

	public LeekVariable getVariable(String variable, boolean includeClassMembers) {
		// Fast path : la majorité des blocs (if/while/for) ont mVariables vide.
		// On évite le HashMap.get + on déroule la récursion en boucle pour les
		// blocs sans override (ClassMethodBlock casse la boucle pour préserver
		// son lookup polymorphe sur la classe ou les arguments).
		AbstractLeekBlock block = this;
		while (block != null) {
			if (block.mVariables != null) {
				var v = block.mVariables.get(variable);
				if (v != null) return v;
			}
			AbstractLeekBlock parent = block.mParent;
			// Si le parent override getVariable (ClassMethodBlock...), on ne peut
			// pas continuer la boucle : il faut dispatcher polymorphement.
			// Field read au lieu d'appel virtuel — appelé par chaque block walk.
			if (parent != null && parent.overridesGetVariable) {
				return parent.getVariable(variable, includeClassMembers);
			}
			block = parent;
		}
		return null;
	}

	public boolean hasGlobal(String globale) {
		return mMain.hasGlobal(globale);
	}

	public boolean hasDeclaredGlobal(String globale) {
		return mMain.hasDeclaredGlobal(globale);
	}

	public void addGlobal(String globale) {
		mMain.addGlobal(globale);
	}

	@Override
	public String getCode() {
		String retour = "";
		for (LeekInstruction instruction : mInstructions) {
			retour += instruction.getCode() + "\n";
		}
		return retour;
	}

	/** Instructions que writeJavaCode écrit dans le corps du bloc : toutes, sauf pour le bloc principal. */
	protected List<LeekInstruction> getWrittenInstructions() {
		return mInstructions;
	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		writeJavaCode(mainblock, writer, opsPlan(mainblock, writer.opsState, writer.groupsOps(), getWrittenInstructions(), 0, -1, null));
	}

	/**
	 * Le corps d'une boucle : son `ops(1)` d'entrée puis ses instructions, comptés par groupe (cf OpsGroups).
	 * `tail` : les comptages de fin d'itération déplacés là par la rotation de la boucle.
	 */
	protected void writeJavaBody(MainLeekBlock mainblock, JavaWriter writer, List<OpsGroups.Count> tail) {
		var plan = bodyPlan(mainblock, writer.opsState, writer.groupsOps(), tail);
		if (!plan.entryDeferred) writer.addCounter(1);
		writeJavaCode(mainblock, writer, plan);
	}

	/** Le corps d'une boucle (cf writeJavaBody) : un `continue` y émet `tail` (vide : rien de déplacé). */
	protected void writeJavaLoopBody(MainLeekBlock mainblock, JavaWriter writer, List<OpsGroups.Count> tail) {
		writer.opsState.inLoop(tail, () -> writeJavaBody(mainblock, writer, tail));
	}

	/** writeJavaLoopBody pour le backend bytecode. */
	protected void writeLoopBodyBytecode(MainLeekBlock mainblock, BytecodeWriter writer, List<OpsGroups.Count> tail) {
		writer.opsState.inLoop(tail, () -> writeBodyBytecode(mainblock, writer, tail));
	}

	/** Les instructions d'un foreach, qui compte lui-même son entrée : un `continue` n'y émet rien de déplacé. */
	protected void writeJavaForeachBody(MainLeekBlock mainblock, JavaWriter writer) {
		// (celui d'AbstractLeekBlock : le foreach redéfinit writeJavaCode)
		writer.opsState.inLoop(List.of(), () -> writeJavaCode(mainblock, writer, opsPlan(mainblock, writer.opsState, writer.groupsOps(), getWrittenInstructions(), 0, -1, null)));
	}

	/** writeJavaForeachBody pour le backend bytecode. */
	protected void writeForeachBodyBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		writer.opsState.inLoop(List.of(), () -> writeBlockBytecode(mainblock, writer));
	}

	/** Le plan d'un corps dont le conteneur émet le `ops(1)` d'entrée seulement si le plan ne le prend pas. */
	protected OpsGroups.Plan bodyPlan(MainLeekBlock mainblock, OpsGroups.State state, boolean enabled, List<OpsGroups.Count> tail) {
		return bodyPlan(mainblock, state, enabled, tail, -1);
	}

	/**
	 * `previousOps` (≥ 0) : un comptage que le conteneur écrit juste avant le `ops(1)` d'entrée, sur la même
	 * ligne (celui de la valeur par défaut du dernier paramètre absent, cf FunctionBlock) : le plan le prend avec lui.
	 */
	protected OpsGroups.Plan bodyPlan(MainLeekBlock mainblock, OpsGroups.State state, boolean enabled, List<OpsGroups.Count> tail, int previousOps) {
		return opsPlan(mainblock, state, enabled, getWrittenInstructions(), 1, previousOps, tail);
	}

	protected void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, OpsGroups.Plan plan) {
		int i = 0;
		writer.lastInstruction = false;
		var instructions = getWrittenInstructions();
		for (LeekInstruction instruction : instructions) {
			var group = plan.before.get(i);
			if (group != null) writer.writeOpsGroup(group, instruction.firstLineLocation());
			writer.opsState.defer = plan.deferred[i];
			i++;
			var last = i == instructions.size();
			if (last && this instanceof MainLeekBlock) {
				if (instruction instanceof LeekExpressionInstruction) {
					mainblock.writeBeforeReturn(writer);
					writer.addCode("return ");
					writer.lastInstruction = true;
					instruction.writeJavaCode(mainblock, writer, false);
				} else {
					writeJavaInstruction(mainblock, writer, instruction);
					if (mEndInstruction == 0) {
						mainblock.writeBeforeReturn(writer);
						writer.addLine("return null;");
					}
				}
			} else {
				writeJavaInstruction(mainblock, writer, instruction);
			}
			if (writer.opsState.defer) throw new IllegalStateException("comptage différé non pris : " + instruction.getClass().getSimpleName());
		}
		if (plan.end != null) writer.writeOpsGroup(plan.end, null);
		if (this instanceof MainLeekBlock && mInstructions.size() == 0) {
			writer.addLine("return null;");
		}
	}

	/** Le bloc est dans le code de runIA, hors de toute fonction. */
	private boolean isMainCode() {
		for (AbstractLeekBlock block = this; block != null; block = block.mParent) {
			if (block instanceof FunctionBlock || block instanceof AnonymousFunctionBlock || block instanceof ClassMethodBlock) return false;
			if (block instanceof MainLeekBlock) return true;
		}
		return false;
	}

	/**
	 * Le plan de comptage par groupe de `instructions` (cf OpsGroups). `entryCost` : le comptage d'entrée
	 * du bloc, que son conteneur n'émet que si le plan ne le prend pas (0 : aucun). Le bloc principal rend
	 * sa dernière instruction : elle ne se groupe pas.
	 */
	protected OpsGroups.Plan opsPlan(MainLeekBlock mainblock, OpsGroups.State state, boolean enabled, List<LeekInstruction> instructions, int entryCost, int previousOps, List<OpsGroups.Count> tail) {
		if (!enabled) return new OpsGroups.Plan(instructions.size());
		// Dans runIA, un `return` exporte d'abord les variables de la console : il ne se groupe pas
		boolean mainCode = isMainCode();
		var steps = new ArrayList<OpsGroups.Step>(instructions.size());
		for (int i = 0; i < instructions.size(); i++) {
			var instruction = instructions.get(i);
			boolean returned = this instanceof MainLeekBlock && i == instructions.size() - 1 || mainCode && instruction instanceof LeekReturnInstruction;
			steps.add(returned ? OpsGroups.Step.BOUNDARY : instruction.opsStep(mainblock, state));
		}
		var entry = new ArrayList<OpsGroups.Count>(2);
		if (entryCost > 0) {
			// Le `ops(1)` d'entrée est sur la ligne de la première instruction écrite
			Location first = null;
			for (var instruction : instructions) {
				if (instruction instanceof LeekExpressionInstruction expression && expression.writesNothing()) continue;
				first = instruction.firstLineLocation();
				break;
			}
			if (previousOps >= 0) entry.add(new OpsGroups.Count(previousOps, first));
			entry.add(new OpsGroups.Count(entryCost, first));
		}
		return OpsGroups.plan(steps, entry, tail, mEndInstruction == 0);
	}

	/**
	 * Les instructions du bloc pour le backend bytecode (cf writeJavaCode). Une instruction qui
	 * commence dans du code mort n'est pas émise : javac ne l'émettrait pas non plus.
	 */
	public void writeBlockBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		var instructions = getWrittenInstructions();
		boolean main = this instanceof MainLeekBlock;
		writeInstructionsBytecode(mainblock, writer, instructions, main, opsPlan(mainblock, writer.opsState, writer.groupsOps(), instructions, 0, -1, null));
	}

	/** writeJavaBody pour le backend bytecode. */
	protected void writeBodyBytecode(MainLeekBlock mainblock, BytecodeWriter writer, List<OpsGroups.Count> tail) {
		var plan = bodyPlan(mainblock, writer.opsState, writer.groupsOps(), tail);
		// Le repère en attente même si le groupe prend le comptage : les lignes du code restent celles d'avant
		writer.pendingLine();
		if (!plan.entryDeferred) writer.counter(1);
		writeBlockBytecode(mainblock, writer, plan);
	}

	/** writeBlockBytecode selon un plan déjà fait (cf bodyPlan). */
	protected void writeBlockBytecode(MainLeekBlock mainblock, BytecodeWriter writer, OpsGroups.Plan plan) {
		writeInstructionsBytecode(mainblock, writer, getWrittenInstructions(), false, plan);
	}

	/** Des instructions hors de tout bloc à elles : le code de haut niveau d'un module (méthode `$run`). */
	public void writeInstructionsBytecode(MainLeekBlock mainblock, BytecodeWriter writer, List<LeekInstruction> instructions) {
		writeInstructionsBytecode(mainblock, writer, instructions, false, opsPlan(mainblock, writer.opsState, writer.groupsOps(), instructions, 0, -1, null));
	}

	/** `main` : le corps de runIA, qui rend la valeur de sa dernière expression. */
	private void writeInstructionsBytecode(MainLeekBlock mainblock, BytecodeWriter writer, List<LeekInstruction> instructions, boolean main, OpsGroups.Plan plan) {
		writer.openScope();
		for (int i = 0; i < instructions.size() && writer.isAlive(); i++) {
			var instruction = instructions.get(i);
			var group = plan.before.get(i);
			if (group != null) writer.opsGroup(group, instruction.firstLineLocation());
			writer.opsState.defer = plan.deferred[i];
			if (instruction instanceof ConditionalBloc condition && condition.getParentCondition() == null) {
				// La chaîne if / else if / else : les blocs suivants dont le parent est le précédent
				var chain = new ArrayList<ConditionalBloc>();
				chain.add(condition);
				while (i + 1 < instructions.size() && instructions.get(i + 1) instanceof ConditionalBloc next && next.getParentCondition() == chain.get(chain.size() - 1)) {
					chain.add(next);
					i++;
				}
				ConditionalBloc.writeChainBytecode(mainblock, writer, chain);
			} else if (main && i == instructions.size() - 1 && instruction instanceof LeekExpressionInstruction expression) {
				writer.opsState.defer = false;
				writer.line(expression.getLocation());
				writer.emitReturn(expression.bytecodeValue(mainblock, writer), writer.returnType());
				continue;
			} else if (reusedBoxes(mainblock, instruction) instanceof List<LeekVariableDeclarationInstruction> reused) {
				// La boucle dans sa propre portée, avec les Box qu'elle reprend (cf writeJavaInstruction)
				writer.openScope();
				try {
					for (var d : reused) d.openReusedBox(mainblock, writer);
					instruction.writeBytecode(mainblock, writer);
				} finally {
					for (var d : reused) d.closeReusedBox();
				}
				writer.closeScope();
			} else {
				instruction.writeBytecode(mainblock, writer);
			}
			if (writer.opsState.defer) throw new OpsGroups.Mismatch("comptage différé non pris : " + instruction.getClass().getSimpleName());
			if (main && i == instructions.size() - 1 && mEndInstruction == 0 && writer.isAlive()) {
				writer.emitReturn(JExpr.nul(), writer.returnType());
			}
		}
		if (plan.end != null && writer.isAlive()) writer.opsGroup(plan.end, null);
		if (main && mInstructions.size() == 0) {
			writer.emitReturn(JExpr.nul(), writer.returnType());
		}
		writer.endLine();
		writer.closeScope();
	}

	@Override
	public int getOperations() {
		return 0;
	}

	public int countInstructions() {
		return mInstructions.size() == 0 ? 1 : mInstructions.size();
	}

	public boolean isBreakable() {
		if (mParent == null || this instanceof AnonymousFunctionBlock)
			return false;
		return mParent.isBreakable();
	}

	/** Y a-t-il une boucle englobante, seule cible possible d'un `continue` ? */
	public boolean isContinuable() {
		if (mParent == null || this instanceof AnonymousFunctionBlock)
			return false;
		return mParent.isContinuable();
	}

	/** Ce bloc est-il la cible d'un `break` écrit à l'intérieur ? (boucles et switch) */
	public boolean capturesBreak() {
		return false;
	}

	/** Ce bloc est-il la cible d'un `continue` écrit à l'intérieur ? (boucles seules) */
	public boolean capturesContinue() {
		return false;
	}

	/** Blocs imbriqués absents de la liste d'instructions (les corps de case d'un switch). */
	public List<AbstractLeekBlock> getNestedBlocks() {
		return List.of();
	}

	/**
	 * Cherche dans `block` un `break` / `continue` qui vise le bloc englobant plutôt
	 * qu'un bloc imbriqué. On descend dans les blocs intérieurs, mais en cessant de
	 * chercher ce que chacun capture lui-même — un `continue` dans un switch
	 * imbriqué vise bien la boucle qui l'englobe, pas le switch.
	 *
	 * Sert aux blocs dont la sortie abrupte change la terminaison telle que la voit
	 * javac (JLS 14.21/14.22) : un tel `break`/`continue` rend le bloc terminable
	 * normalement, donc le return implicite qui suit obligatoire.
	 */
	public static boolean containsAbruptExit(AbstractLeekBlock block, boolean huntBreak, boolean huntContinue) {
		for (var instruction : block.getInstructions()) {
			if (huntBreak && instruction instanceof LeekBreakInstruction) return true;
			if (huntContinue && instruction instanceof LeekContinueInstruction) return true;
			if (instruction instanceof AbstractLeekBlock child && descendForAbruptExit(child, huntBreak, huntContinue)) return true;
		}
		for (var child : block.getNestedBlocks()) {
			if (descendForAbruptExit(child, huntBreak, huntContinue)) return true;
		}
		return false;
	}

	private static boolean descendForAbruptExit(AbstractLeekBlock child, boolean huntBreak, boolean huntContinue) {
		var childBreak = huntBreak && !child.capturesBreak();
		var childContinue = huntContinue && !child.capturesContinue();
		return (childBreak || childContinue) && containsAbruptExit(child, childBreak, childContinue);
	}

	@Override
	public int getEndBlock() {
		return mEndInstruction == 1 ? 1 : 0;
	}

	@Override
	public boolean putCounterBefore() {
		return mEndInstruction != 0;
	}

	public void preAnalyze(WordCompiler compiler) throws LeekCompilerException {
		AbstractLeekBlock initialBlock = compiler.getCurrentBlock();
		compiler.setCurrentBlock(this);
		for (var instruction : mInstructions) {
			// if (instruction instanceof LeekGlobalDeclarationInstruction) {
			// 	continue; // Analysé avant
			// }
			instruction.preAnalyze(compiler);
		}
		compiler.setCurrentBlock(initialBlock);
	}

	public void analyze(WordCompiler compiler) throws LeekCompilerException {
		AbstractLeekBlock initialBlock = compiler.getCurrentBlock();
		compiler.setCurrentBlock(this);

		// Lazy : la grande majorité des blocs n'ont aucun if avec narrowing → on
		// évite l'alloc de l'ArrayList pour rien sur chaque block.analyze().
		ArrayList<Map<LeekVariable, Type>> pendingRestores = null;
		var presentEntries = mPresentEntries;

		for (var instruction : mInstructions) {
			instruction.analyze(compiler);

			// Apply false narrowings after a conditional block (if without else):
			// Case 2: body exits (return/break/continue) → inverse narrowings for subsequent code
			// Case 7: body assigns non-null to null-checked variables → both branches guarantee non-null
			if (instruction instanceof ConditionalBloc cb
				&& cb.getParentCondition() == null  // First 'if' in chain (not else-if)
				&& cb.getNarrowingInfo() != null
				&& cb.getNarrowingInfo().hasFalse()
				&& (cb.mEndInstruction != 0 || cb.isAssignmentSatisfiesFalse())) {
				if (pendingRestores == null) pendingRestores = new ArrayList<>();
				pendingRestores.add(cb.getNarrowingInfo().applyFalse());
				// Case 7: also apply property narrowings for subsequent code. Case 2 : seulement
				// celles de `x.f` que la v5 n'affine plus par la variable du champ
				var falsePropertyNarrowings = cb.mEndInstruction == 0 ? cb.getNarrowingInfo().getFalsePropertyNarrowings()
					: cb.getNarrowingInfo().getFalseKeyedFieldNarrowings();
				if (!falsePropertyNarrowings.isEmpty()) {
					mNarrowedPropertyTypes = narrowedProperties(mNarrowedPropertyTypes, falsePropertyNarrowings);
				}
			}
			// Case 2 for map entries (`if (!mapContainsKey(m, k)) return`). Not case 7: an
			// assignment in the body does not create the entry.
			if (instruction instanceof ConditionalBloc cb
				&& cb.getParentCondition() == null
				&& cb.mEndInstruction != 0
				&& cb.getNarrowingInfo() != null) {
				addPresentEntries(cb.getNarrowingInfo().getFalseEntries());
			}
		}

		// Restore all narrowings applied during this block
		mPresentEntries = presentEntries;
		if (pendingRestores != null) for (var saved : pendingRestores) {
			NarrowingInfo.restore(saved);
		}

		var strict = mMain != null && mMain.isStrict();
		if (mVariables != null) for (var v : mVariables.values()) {
			if (v.hasAnnotation(Annotation.TODO)) {
				compiler.addError(new AnalyzeError(v.getToken(), AnalyzeErrorLevel.WARNING, Error.ANNOTATION_TODO, new String[] { v.getName() }));
			}
			if (strict && v.getUsageCount() == 0 && !v.getName().startsWith("_") && !v.hasAnnotation(Annotation.UNUSED)) {
				var vt = v.getVariableType();
				if (vt == LeekVariable.VariableType.LOCAL || vt == LeekVariable.VariableType.ARGUMENT || vt == LeekVariable.VariableType.GLOBAL) {
					compiler.addError(new AnalyzeError(v.getToken(), AnalyzeErrorLevel.WARNING, Error.UNUSED_VARIABLE, new String[] { v.getName() }));
				} else if (vt == LeekVariable.VariableType.FUNCTION && !LeekFunctions.isEntryPointFunction(v.getName())
						// Un test, sa préparation et sa clôture sont appelés par le lanceur de tests
						&& Annotation.TEST_ENTRIES.stream().noneMatch(v::hasAnnotation)) {
					compiler.addError(new AnalyzeError(v.getToken(), AnalyzeErrorLevel.WARNING, Error.UNUSED_FUNCTION, new String[] { v.getName() }));
				}
			}
		}

		compiler.setCurrentBlock(initialBlock);
	}

	public void setFull(boolean full) {
		this.full = full;
	}

	public boolean isFull() {
		return lastInstruction() != null || this.full;
	}

	public boolean isInConstructor() {
		return mParent != null && mParent.isInConstructor();
	}

	// Est-on dans une méthode statique (donc sans `this`) ? Utilisé pour savoir si
	// le mot-clé `class` doit désigner la classe runtime de l'instance (méthode
	// d'instance / constructeur) ou la classe englobante (méthode statique).
	public boolean isInStaticMethod() {
		return mParent != null && mParent.isInStaticMethod();
	}
}
