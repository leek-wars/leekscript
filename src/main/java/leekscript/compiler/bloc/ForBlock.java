package leekscript.compiler.bloc;

import leekscript.common.Type;
import leekscript.compiler.Token;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.OpsGroups;
import java.util.ArrayList;
import java.util.List;
import leekscript.compiler.Location;
import leekscript.compiler.NarrowingInfo;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.Expression;
import leekscript.compiler.expression.ConstantFolder;
import leekscript.compiler.expression.LeekFunctionCall;
import leekscript.compiler.expression.LeekExpression;
import leekscript.compiler.expression.LeekExpressionException;
import leekscript.compiler.expression.LeekVariable;
import leekscript.compiler.expression.Operators;
import leekscript.compiler.expression.LeekVariable.VariableType;
import leekscript.compiler.instruction.LeekExpressionInstruction;
import leekscript.compiler.instruction.LeekInstruction;
import leekscript.compiler.instruction.LeekVariableDeclarationInstruction;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;

public class ForBlock extends AbstractLeekBlock {

	private final Token token;
	private LeekInstruction mInitialisation = null;
	private Expression mCondition = null;
	private Expression mIncrementation = null;

	public ForBlock(AbstractLeekBlock parent, MainLeekBlock main, Token token) {
		super(parent, main);
		this.token = token;
	}

	public void setInitialisation(WordCompiler compiler, Token token, Expression value, boolean isDeclaration, boolean isGlobal, Type type) {
		if (isDeclaration) {
			LeekVariableDeclarationInstruction init = new LeekVariableDeclarationInstruction(compiler, token, compiler.getCurrentFunction(), type);
			init.setValue(value);
			mInitialisation = init;
		} else {
			LeekExpression exp = new LeekExpression();
			exp.addExpression(isGlobal ? new LeekVariable(token, VariableType.GLOBAL) : new LeekVariable(token, VariableType.LOCAL));
			exp.addOperator(Operators.ASSIGN, token);
			exp.addExpression(value);
			mInitialisation = new LeekExpressionInstruction(exp);
		}
	}

	public boolean isInitialisation(LeekInstruction instruction) {
		return mInitialisation == instruction;
	}

	public void setCondition(Expression value) {
		mCondition = value;
	}

	public void setIncrementation(Expression incrementation) {
		mIncrementation = incrementation;
	}

	@Override
	public String getCode() {
		return "for (" + mInitialisation.getCode() + mCondition.toString() + "; " + mIncrementation.toString() + ") {\n" + super.getCode() + "}";
	}

	@Override
	public void preAnalyze(WordCompiler compiler) throws LeekCompilerException {
		beginLoopEffects(compiler);
		AbstractLeekBlock initialBlock = compiler.getCurrentBlock();
		compiler.setCurrentBlock(this);
		if (mInitialisation != null) mInitialisation.preAnalyze(compiler);
		if (mCondition != null) mCondition.preAnalyze(compiler);
		if (mIncrementation != null) mIncrementation.preAnalyze(compiler);
		var inference = compiler.getMainBlock().varInference(compiler);
		inference.condition(mCondition);
		inference.statement(mIncrementation);
		compiler.setCurrentBlock(initialBlock);
		super.preAnalyze(compiler);
		endLoopEffects(compiler);
	}

	@Override
	public void analyze(WordCompiler compiler) throws LeekCompilerException {
		invalidateLoopEffects(compiler);
		AbstractLeekBlock initialBlock = compiler.getCurrentBlock();
		compiler.setCurrentBlock(this);
		if (mInitialisation != null) mInitialisation.analyze(compiler);
		if (mCondition != null) mCondition.analyze(compiler);
		LeekExpression.freeNegationInCondition(mCondition, compiler.getVersion());
		if (mIncrementation != null) mIncrementation.analyze(compiler);
		compiler.setCurrentBlock(initialBlock);

		if (mCondition != null) {
			// Apply narrowing from for condition to the loop body
			var narrowingInfo = NarrowingInfo.extract(mCondition);
			var saved = narrowingInfo.applyTrue();
			super.analyze(compiler);
			NarrowingInfo.restore(saved);
		} else {
			super.analyze(compiler);
		}
	}

	/**
	 * Rotation (cf OpsGroups) : initialisation, condition et incrément muets, leurs comptages quittent
	 * l'en-tête. Celui du premier test va avant la boucle, avec celui de l'initialisation ; ceux de
	 * l'incrément et des tests suivants, en fin d'itération (fin du corps et chaque `continue`).
	 */
	/** Le pas de l'initialisation si la boucle tourne, null sinon. */
	private OpsGroups.Step rotatedInitialisation(MainLeekBlock mainblock, OpsGroups.State state) {
		if (mCondition == null || mIncrementation == null || mCondition.getType() != Type.BOOL) return null;
		if (ConstantFolder.isConstantEmission(mCondition, mainblock, mainblock.getWordCompiler().getCurrentClass())) return null;
		if (!Expression.isSilentPrimitive(mainblock, mCondition) || !mIncrementation.isSilent(mainblock)) return null;
		// L'initialisation écrit la première ligne de la boucle : celle d'un `ops(1)` d'entrée écrit devant
		if (!(mInitialisation instanceof LeekVariableDeclarationInstruction || mInitialisation instanceof LeekExpressionInstruction)) return null;
		var init = mInitialisation.opsStep(mainblock, state);
		return init.kind() == OpsGroups.Kind.SILENT && !init.counts().isEmpty() ? init : null;
	}

	@Override
	public OpsGroups.Step opsStep(MainLeekBlock mainblock, OpsGroups.State state) {
		var init = rotatedInitialisation(mainblock, state);
		if (init == null) return OpsGroups.Step.BOUNDARY;
		var counts = new ArrayList<OpsGroups.Count>(init.counts());
		counts.add(new OpsGroups.Count(mCondition.getOperations(), getLocation()));
		return OpsGroups.Step.prefix(counts, true);
	}

	@Override
	public Location firstLineLocation() {
		return mInitialisation != null ? mInitialisation.getLocation() : getLocation();
	}

	/**
	 * Les comptages d'une fin d'itération tournée : l'incrément puis le test suivant. javac rattache
	 * l'incrément à l'en-tête ; le backend bytecode à `incrementLine` (cf writeBytecode).
	 */
	private List<OpsGroups.Count> rotatedTail(int incrementLine) {
		return List.of(new OpsGroups.Count(mIncrementation.getOperations(), getLocation(), incrementLine), new OpsGroups.Count(mCondition.getOperations(), getLocation()));
	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		boolean rotated = writer.opsState.takeDefer();
		boolean counted = writer.isOperationsEnabled() && !rotated;

		writer.addCode("for (");
		writer.opsState.defer = rotated;
		mInitialisation.writeJavaCode(mainblock, writer, false);
		writer.opsState.defer = false;

		if (counted) {
			writer.addCode("ops(");
		}
		// Prevent unreachable code error (aussi pour une condition constante après
		// pliage — cf ConstantFolder : `for (;false;)` serait rejeté par javac)
		if (ConstantFolder.isConstantEmission(mCondition, mainblock, mainblock.getWordCompiler().getCurrentClass())) {
			writer.addCode("bool(");
			writer.getBoolean(mainblock, mCondition, false);
			writer.addCode(")");
		} else {
			writer.getBoolean(mainblock, mCondition, false);
		}
		if (counted) {
			writer.addCode(", " + mCondition.getOperations() + ")");
		}
		writer.addCode("; ");
		var incrementation = mIncrementation.trim();
		if (counted) {
			writer.addCode("ops(");
			mIncrementation.writeJavaCode(mainblock, writer, false);
			writer.addCode(", " + mIncrementation.getOperations() + ")");
		} else if (!(incrementation instanceof LeekFunctionCall call && call.isEliminable(mainblock))) {
			// Ops désactivées (CLI) ou comptées en fin d'itération : un appel éliminé se substituerait par sa
			// valeur (« null »), qui n'est pas une statement expression valide en position
			// d'incrément — on émet un update vide, valide en Java. Le reste est enveloppé dans
			// nothing(...) comme une instruction (cf LeekExpressionInstruction.needsStatementWrapper :
			// appel, ternaire, opérateurs, `??=` en expression switch).
			boolean wrap = LeekExpressionInstruction.needsStatementWrapper(incrementation);
			if (wrap) writer.addCode("nothing(");
			mIncrementation.writeJavaCode(mainblock, writer, false);
			if (wrap) writer.addCode(")");
		}
		writer.addLine(") {", getLocation());
		var tail = rotated ? rotatedTail(0) : List.<OpsGroups.Count>of();
		writeJavaLoopBody(mainblock, writer, tail);
		writer.addLine("}");
	}

	@Override
	public void writeBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		boolean rotated = writer.opsState.takeDefer();
		boolean counted = writer.isOperationsEnabled() && !rotated;
		writer.openScope();
		writer.opsState.defer = rotated;
		mInitialisation.writeBytecode(mainblock, writer);
		writer.opsState.defer = false;
		var start = writer.newLabel();
		var step = writer.newLabel();
		var end = writer.newLabel();
		writer.bind(start);
		writer.line(getLocation());
		JExpr condition = writer.getBoolean(mainblock, mCondition);
		if (ConstantFolder.isConstantEmission(mCondition, mainblock, mainblock.getWordCompiler().getCurrentClass())) condition = JExpr.call("bool", condition);
		if (rotated) writer.checkSilent(mCondition, condition);
		if (counted) condition = JExpr.call("ops", condition, JExpr.of(mCondition.getOperations()));
		writer.jump(condition, false, end);
		writer.pushLoop(new BytecodeWriter.Loop(end, step));
		// L'incrément, écrit après le corps, prenait la ligne du code en fin de corps : son rejeu prend un
		// repère qui reçoit cette ligne une fois le corps écrit
		int incrementLine = rotated ? writer.reserveLine() : 0;
		var tail = rotated ? rotatedTail(incrementLine) : List.<OpsGroups.Count>of();
		writeLoopBodyBytecode(mainblock, writer, tail);
		if (rotated) writer.mapLikeCurrent(incrementLine);
		writer.popLoop();
		writer.bind(step);
		var incrementation = mIncrementation.trim();
		if (counted) {
			writer.emitStatement(JExpr.call("ops", mIncrementation.toBytecode(mainblock, writer), JExpr.of(mIncrementation.getOperations())));
		} else if (!(incrementation instanceof LeekFunctionCall call && call.isEliminable(mainblock))) {
			JExpr e = mIncrementation.toBytecode(mainblock, writer);
			if (rotated) writer.checkSilent(mIncrementation, e);
			if (LeekExpressionInstruction.needsStatementWrapper(incrementation)) e = JExpr.call("nothing", e);
			writer.emitStatement(e);
		}
		writer.goto_(start);
		writer.bind(end);
		writer.closeScope();
	}

	@Override
	public boolean isBreakable() {
		return true;
	}

	@Override
	public boolean isContinuable() {
		return true;
	}

	@Override
	public boolean capturesBreak() {
		return true;
	}

	@Override
	public boolean capturesContinue() {
		return true;
	}

	@Override
	public int getEndBlock() {
		return 0;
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
