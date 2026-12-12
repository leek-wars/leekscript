package leekscript.compiler.bloc;

import leekscript.compiler.expression.LeekExpression;

import leekscript.common.Type;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.Location;
import leekscript.compiler.NarrowingInfo;
import leekscript.compiler.Token;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.ConstantFolder;
import leekscript.compiler.expression.Expression;
import leekscript.compiler.expression.LeekExpressionException;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;

public class WhileBlock extends AbstractLeekBlock {

	private Expression mCondition = null;
	private final Token token;

	public WhileBlock(AbstractLeekBlock parent, MainLeekBlock main, Token token) {
		super(parent, main);
		this.token = token;
	}

	public void setCondition(Expression condition) {
		mCondition = condition;
	}

	public Expression getCondition() {
		return mCondition;
	}

	@Override
	public String getCode() {
		return "while(" + mCondition.toString() + "){\n" + super.getCode() + "}";
	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		// writer.addCounter(1);
		writer.addCode("while (ops(");
		// Prevent unreachable code error. Une condition constante après pliage
		// (champ static final, !/&&/|| de littéraux — cf ConstantFolder) doit être
		// enveloppée comme un littéral : `while (false)` serait rejeté par javac.
		if (ConstantFolder.isConstantEmission(mCondition, mainblock, mainblock.getWordCompiler().getCurrentClass())) {
			writer.addCode("bool(");
			writer.getBoolean(mainblock, mCondition, false);
			writer.addCode(")");
		} else {
			writer.getBoolean(mainblock, mCondition, false);
		}
		writer.addCode(", " + (mCondition.getOperations()) + ")");
		writer.addLine(") {", getLocation());
		writer.addCounter(1);
		super.writeJavaCode(mainblock, writer, false);
		writer.addLine("}");
	}

	@Override
	public void writeBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		var start = writer.newLabel();
		var end = writer.newLabel();
		writer.bind(start);
		writer.line(getLocation());
		JExpr condition = writer.getBoolean(mainblock, mCondition);
		if (ConstantFolder.isConstantEmission(mCondition, mainblock, mainblock.getWordCompiler().getCurrentClass())) condition = JExpr.call("bool", condition);
		writer.jump(JExpr.call("ops", condition, JExpr.of(mCondition.getOperations())), false, end);
		writer.pushLoop(new BytecodeWriter.Loop(end, start));
		writer.pendingLine();
		writer.counter(1);
		writeBlockBytecode(mainblock, writer);
		writer.popLoop();
		if (writer.isAlive()) writer.goto_(start);
		writer.bind(end);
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

	public void preAnalyze(WordCompiler compiler) throws LeekCompilerException {
		beginLoopEffects(compiler);
		if (mCondition != null) {
			mCondition.preAnalyze(compiler);
			compiler.getMainBlock().varInference(compiler).condition(mCondition);
		}
		super.preAnalyze(compiler);
		endLoopEffects(compiler);
	}

	public void analyze(WordCompiler compiler) throws LeekCompilerException {
		invalidateLoopEffects(compiler);
		if (mCondition != null) {
			mCondition.analyze(compiler);
			LeekExpression.freeNegationInCondition(mCondition, compiler.getVersion());

			// Apply narrowing from while condition to the loop body
			var narrowingInfo = NarrowingInfo.extract(mCondition);
			var saved = narrowingInfo.applyTrue();
			super.analyze(compiler);
			NarrowingInfo.restore(saved);
		} else {
			super.analyze(compiler);
		}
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
