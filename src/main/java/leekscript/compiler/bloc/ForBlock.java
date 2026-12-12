package leekscript.compiler.bloc;

import leekscript.common.Type;
import leekscript.compiler.Token;
import leekscript.compiler.JavaWriter;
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

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {

		writer.addCode("for (");
		mInitialisation.writeJavaCode(mainblock, writer, false);

		if (writer.isOperationsEnabled()) {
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
		if (writer.isOperationsEnabled()) {
			writer.addCode(", " + mCondition.getOperations() + ")");
		}
		writer.addCode("; ");
		var incrementation = mIncrementation.trim();
		if (writer.isOperationsEnabled()) {
			writer.addCode("ops(");
			mIncrementation.writeJavaCode(mainblock, writer, false);
			writer.addCode(", " + mIncrementation.getOperations() + ")");
		} else if (!(incrementation instanceof LeekFunctionCall call && call.isEliminable(mainblock))) {
			// Ops désactivées (CLI) : un appel éliminé se substituerait par sa valeur
			// (« null »), qui n'est pas une statement expression valide en position
			// d'incrément — on émet un update vide, valide en Java. Le reste est enveloppé dans
			// nothing(...) comme une instruction (cf LeekExpressionInstruction.needsStatementWrapper :
			// appel, ternaire, opérateurs, `??=` en expression switch).
			boolean wrap = LeekExpressionInstruction.needsStatementWrapper(incrementation);
			if (wrap) writer.addCode("nothing(");
			mIncrementation.writeJavaCode(mainblock, writer, false);
			if (wrap) writer.addCode(")");
		}
		writer.addLine(") {", getLocation());
		writer.addCounter(1);
		super.writeJavaCode(mainblock, writer, false);
		writer.addLine("}");
	}

	@Override
	public void writeBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		writer.openScope();
		mInitialisation.writeBytecode(mainblock, writer);
		var start = writer.newLabel();
		var step = writer.newLabel();
		var end = writer.newLabel();
		writer.bind(start);
		writer.line(getLocation());
		JExpr condition = writer.getBoolean(mainblock, mCondition);
		if (ConstantFolder.isConstantEmission(mCondition, mainblock, mainblock.getWordCompiler().getCurrentClass())) condition = JExpr.call("bool", condition);
		if (writer.isOperationsEnabled()) condition = JExpr.call("ops", condition, JExpr.of(mCondition.getOperations()));
		writer.jump(condition, false, end);
		writer.pushLoop(new BytecodeWriter.Loop(end, step));
		writer.pendingLine();
		writer.counter(1);
		writeBlockBytecode(mainblock, writer);
		writer.popLoop();
		writer.bind(step);
		var incrementation = mIncrementation.trim();
		if (writer.isOperationsEnabled()) {
			writer.emitStatement(JExpr.call("ops", mIncrementation.toBytecode(mainblock, writer), JExpr.of(mIncrementation.getOperations())));
		} else if (!(incrementation instanceof LeekFunctionCall call && call.isEliminable(mainblock))) {
			JExpr e = mIncrementation.toBytecode(mainblock, writer);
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
