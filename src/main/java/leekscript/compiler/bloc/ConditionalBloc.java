package leekscript.compiler.bloc;

import leekscript.compiler.expression.LeekExpression;

import java.util.HashMap;
import java.util.Map;

import leekscript.common.Type;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.OpsGroups;
import leekscript.compiler.Location;
import leekscript.compiler.NarrowingInfo;
import leekscript.compiler.Token;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.ConstantFolder;
import leekscript.compiler.expression.Expression;
import leekscript.compiler.expression.LeekExpressionException;
import leekscript.compiler.expression.LeekVariable;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;
import java.lang.classfile.Label;
import java.util.List;

public class ConditionalBloc extends AbstractLeekBlock {

	private ConditionalBloc mParentCondition = null;
	private Expression mCondition = null;
	private final Token token;
	private boolean mPutCounterBefore = false;
	private NarrowingInfo narrowingInfo = null;
	private boolean assignmentSatisfiesFalse = false;

	public ConditionalBloc(AbstractLeekBlock parent, MainLeekBlock main, Token token) {
		super(parent, main);
		this.token = token;
	}

	public void setParentCondition(ConditionalBloc parent) {
		mParentCondition = parent;
	}

	public ConditionalBloc getParentCondition() {
		return mParentCondition;
	}

	public void setCondition(Expression condition) {
		mCondition = condition;
	}

	public Expression getCondition() {
		return mCondition;
	}

	public NarrowingInfo getNarrowingInfo() {
		return narrowingInfo;
	}

	public boolean isAssignmentSatisfiesFalse() {
		return assignmentSatisfiesFalse;
	}

	@Override
	public String getCode() {
		String str = "";
		if(mParentCondition == null) str = "if (" + mCondition.toString() + ") {";
		else if(mCondition != null) str = "else if (" + mCondition.toString() + ") {";
		else str = "else {";
		str += "\n" + super.getCode();
		return str + "}";
	}

	@Override
	public void preAnalyze(WordCompiler compiler) throws LeekCompilerException {
		if (mCondition != null) {
			mCondition.preAnalyze(compiler);
			compiler.getMainBlock().varInference(compiler).condition(mCondition);
		}
		super.preAnalyze(compiler);
	}

	@Override
	public void analyze(WordCompiler compiler) throws LeekCompilerException {

		// Step 1: Apply false narrowings from parent conditions (for else-if and else blocks)
		var parentSaved = applyParentFalseNarrowings();

		if (mCondition != null) {
			// Analyze the condition (benefits from parent false narrowings if else-if)
			mCondition.analyze(compiler);
			LeekExpression.freeNegationInCondition(mCondition, compiler.getVersion());
			mCondition.operations++; // On rajoute une opé pour le if sur la condition

			// Step 2: Extract narrowing info from this condition
			narrowingInfo = NarrowingInfo.extract(mCondition);

			// Step 3: Apply true narrowings for the body
			var saved = narrowingInfo.applyTrue();

			// Step 3b: Clear lastAssignedType on narrowed variables to avoid stale data
			// from assignments before the if block. Garde `!isEmpty()` : la grande
			// majorité des conditions n'ont aucun narrowing, et itérer Map.of()
			// alloue quand même un MapNIterator (~64MB de garbage observé en JFR).
			var falseN = narrowingInfo.getFalseNarrowings();
			if (!falseN.isEmpty()) {
				for (var v : falseN.keySet()) v.clearLastAssignedType();
			}
			var falsePropN = narrowingInfo.getFalsePropertyNarrowings();
			if (!falsePropN.isEmpty()) {
				var propVars = narrowingInfo.getPropertyVariables();
				for (var key : falsePropN.keySet()) {
					var v = propVars.get(key);
					if (v != null) v.clearLastAssignedType();
				}
			}

			// Step 4: Apply property narrowings and present map entries to the block
			applyPropertyNarrowings(narrowingInfo.getTruePropertyNarrowings());
			addPresentEntries(narrowingInfo.getTrueEntries());

			super.analyze(compiler);

			// Step 4b: Check assignment narrowing pattern (if body doesn't exit)
			// Pattern: if (x == null) { x = nonNull } → x is non-null after the if
			if (mEndInstruction == 0 && narrowingInfo.hasFalse()) {
				assignmentSatisfiesFalse = checkAssignmentSatisfiesFalse();
			}

			// Step 5: Restore narrowings
			clearBlockNarrowings();
			NarrowingInfo.restore(saved);
		} else {
			// This is an 'else' block - parent false narrowings are already applied
			// Also apply property narrowings from parent false branch
			if (mParentCondition != null && mParentCondition.narrowingInfo != null) {
				applyPropertyNarrowings(mParentCondition.narrowingInfo.getFalsePropertyNarrowings());
				addPresentEntries(mParentCondition.narrowingInfo.getFalseEntries());
			}

			super.analyze(compiler);

			clearBlockNarrowings();
		}

		// Step 6: Restore parent false narrowings
		NarrowingInfo.restore(parentSaved);
	}

	/**
	 * Apply false narrowings from the parent condition chain (for else-if / else blocks).
	 * Returns saved original types for later restore (null si aucun parent).
	 */
	private Map<LeekVariable, Type> applyParentFalseNarrowings() {
		// Fast path : la grande majorité des if sont des premiers if (pas else-if/else)
		// → mParentCondition est null et on n'a rien à appliquer.
		if (mParentCondition == null) return null;
		var saved = new HashMap<LeekVariable, Type>();
		collectParentFalseNarrowings(mParentCondition, saved);
		return saved;
	}

	private void collectParentFalseNarrowings(ConditionalBloc parent, Map<LeekVariable, Type> saved) {
		// Recurse to get earlier conditions first
		if (parent.mParentCondition != null) {
			collectParentFalseNarrowings(parent.mParentCondition, saved);
		}
		// Apply this parent's false narrowings
		if (parent.narrowingInfo != null) {
			var falseN = parent.narrowingInfo.getFalseNarrowings();
			if (!falseN.isEmpty()) {
				for (var entry : falseN.entrySet()) {
					if (!saved.containsKey(entry.getKey())) {
						saved.put(entry.getKey(), entry.getKey().getType());
					}
					entry.getKey().narrow(entry.getValue());
				}
			}
		}
	}

	/**
	 * Store property narrowings on the block for LeekObjectAccess to consult.
	 */
	private void applyPropertyNarrowings(Map<String, Type> propertyNarrowings) {
		if (propertyNarrowings != null && !propertyNarrowings.isEmpty()) {
			mNarrowedPropertyTypes = narrowedProperties(null, propertyNarrowings);
		}
	}

	/**
	 * Check if the body assigned non-null values to all variables that the condition
	 * null-checked. This detects the pattern: if (x == null) { x = nonNull }
	 * For field variables (property narrowings), the body must have a single
	 * instruction to avoid side effects from subsequent method calls.
	 */
	private boolean checkAssignmentSatisfiesFalse() {
		// Check variable narrowings (local variables — safe from side effects)
		for (var entry : narrowingInfo.getFalseNarrowings().entrySet()) {
			var variable = entry.getKey();
			// Skip if the false narrowing itself is null — applying it would
			// narrow the variable to null after the if, which is never useful.
			// This happens for `if (x != null) { x = nonNull }` where the
			// false branch means x was null. The assignment narrowing pattern
			// only makes sense for `if (x == null) { x = nonNull }`.
			if (entry.getValue().canBeNull()) return false;
			var assignedType = variable.getLastAssignedType();
			if (assignedType == null || assignedType.canBeNull()) return false;
		}
		// Check property narrowings (field variables — single instruction only)
		if (!narrowingInfo.getFalsePropertyNarrowings().isEmpty()) {
			if (mInstructions.size() != 1) return false;
			for (var entry : narrowingInfo.getFalsePropertyNarrowings().entrySet()) {
				var fieldVar = narrowingInfo.getPropertyVariables().get(entry.getKey());
				if (fieldVar == null) return false;
				var assignedType = fieldVar.getLastAssignedType();
				if (assignedType == null || assignedType.canBeNull()) return false;
			}
		}
		return true;
	}

	private void clearBlockNarrowings() {
		mNarrowedPropertyTypes = null;
		mPresentEntries = null;
	}

	/**
	 * Comptage par groupe (cf OpsGroups) : la condition muette d'un `if` (pas d'un `else if`, évaluée
	 * seulement si les précédentes sont fausses) compte avant le branchement, avec la région d'avant.
	 */
	@Override
	public OpsGroups.Step opsStep(MainLeekBlock mainblock, OpsGroups.State state) {
		if (mParentCondition != null || mCondition == null || mCondition.getOperations() <= 0 || mCondition.getType() != Type.BOOL) return OpsGroups.Step.BOUNDARY;
		if (ConstantFolder.truthiness(mCondition, mainblock.getWordCompiler().getCurrentClass()) != null) return OpsGroups.Step.BOUNDARY;
		if (!Expression.isSilentPrimitive(mainblock, mCondition)) return OpsGroups.Step.BOUNDARY;
		return OpsGroups.Step.prefix(java.util.List.of(new OpsGroups.Count(mCondition.getOperations(), getLocation())), false);
	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		boolean counted = !writer.opsState.takeDefer();
		if (mParentCondition == null) {
			writer.addCode("if (");
			writeCondition(mainblock, writer, counted);
			writer.addLine(") {", getLocation());
		} else if (mCondition != null) {
			writer.addCode("else if (");
			writeCondition(mainblock, writer, true);
			writer.addLine(") {", getLocation());
		}
		else writer.addLine("else {", getLocation());
		super.writeJavaCode(mainblock, writer, false);
		writer.addLine("}");
	}

	/** La condition du `if`, telle que writeCondition l'écrit ; null quand elle est constante (cf ConstantFolder.truthiness). */
	private JExpr bytecodeCondition(MainLeekBlock mainblock, BytecodeWriter writer, boolean counted) {
		JExpr condition = writer.getBoolean(mainblock, mCondition);
		if (!counted) writer.checkSilent(mCondition, condition);
		if (counted && writer.isOperationsEnabled() && mCondition.getOperations() > 0) condition = JExpr.call("ops", condition, JExpr.of(mCondition.getOperations()));
		return condition;
	}

	/**
	 * Une chaîne if / else if / else pour le backend bytecode. Une condition constante n'est pas
	 * testée et sa branche morte n'est pas émise, comme javac le fait de `if (true)` / `if (false)`.
	 */
	public static void writeChainBytecode(MainLeekBlock mainblock, BytecodeWriter writer, List<ConditionalBloc> chain) {
		// Le comptage de la première condition, différé : un groupe l'émet (cf opsStep)
		boolean counted = !writer.opsState.takeDefer();
		var end = writer.newLabel();
		boolean jumpsToEnd = false;
		for (int k = 0; k < chain.size(); k++) {
			var c = chain.get(k);
			writer.line(c.getLocation());
			Label next = null;
			Boolean constant = true;
			if (c.mCondition != null) {
				constant = ConstantFolder.truthiness(c.mCondition, mainblock.getWordCompiler().getCurrentClass());
				if (constant == Boolean.FALSE) continue;
				if (constant == null) {
					next = writer.newLabel();
					writer.jump(c.bytecodeCondition(mainblock, writer, counted || k > 0), false, next);
				}
			}
			c.writeBlockBytecode(mainblock, writer);
			if (next == null) break; // branche inconditionnelle : les suivantes sont mortes
			if (k < chain.size() - 1 && writer.isAlive()) {
				writer.goto_(end);
				jumpsToEnd = true;
			}
			writer.bind(next);
		}
		if (jumpsToEnd) writer.bind(end);
	}

	/**
	 * Condition constante (littéraux et champs static final pliés par
	 * ConstantFolder) : émise en `true`/`false` sans compteur d'opérations — un
	 * `if` constant ne coûte plus rien, et javac élimine la branche morte du
	 * bytecode. Pas de risque « unreachable » : la JLS (14.21) exempte le `if`
	 * des règles d'atteignabilité, contrairement aux boucles.
	 */
	private void writeCondition(MainLeekBlock mainblock, JavaWriter writer, boolean counted) {
		Boolean constant = ConstantFolder.truthiness(mCondition, mainblock.getWordCompiler().getCurrentClass());
		if (constant != null) {
			writer.addCode(constant ? "true" : "false");
			return;
		}
		if (counted && writer.isOperationsEnabled() && mCondition.getOperations() > 0) {
			writer.addCode("ops(");
		}
		writer.getBoolean(mainblock, mCondition, false);
		if (counted && writer.isOperationsEnabled() && mCondition.getOperations() > 0) {
			writer.addCode(", " + mCondition.getOperations() + ")");
		}
	}

	public int getConditionEndBlock() {
		if (mEndInstruction == 0) return 0;
		if (mParentCondition != null) {
			int parent = mParentCondition.getConditionEndBlock();
			if (parent == 0) return 0;
			return parent | mEndInstruction;
		}
		return mEndInstruction;
	}

	@Override
	public int getEndBlock() {
		if (mCondition == null) {
			int r = getConditionEndBlock();
			if (r != 0) setPutCounterBefore(true);
			return r;
		}
		return 0;
	}

	@Override
	public boolean putCounterBefore() {
		return mPutCounterBefore;
	}

	private void setPutCounterBefore(boolean value) {
		if (mParentCondition != null) mParentCondition.setPutCounterBefore(value);
		else mPutCounterBefore = value;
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
		return Type.VOID;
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
}
