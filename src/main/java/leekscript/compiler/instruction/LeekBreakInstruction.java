package leekscript.compiler.instruction;

import leekscript.common.Type;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.OpsGroups;
import leekscript.compiler.Location;
import leekscript.compiler.Token;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.expression.LeekExpressionException;
import leekscript.compiler.bytecode.BytecodeWriter;

public class LeekBreakInstruction extends LeekInstruction {

	private final Token token;

	public LeekBreakInstruction(Token token) {
		this.token = token;
	}

	@Override
	public String getCode() {
		return "break;";
	}

	/** Comptage par groupe (cf OpsGroups) : `ops(1);` avant de sortir. */
	@Override
	public OpsGroups.Step opsStep(MainLeekBlock mainblock, OpsGroups.State state) {
		return OpsGroups.Step.prefix(java.util.List.of(new OpsGroups.Count(1, getLocation())), false);
	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		if (!writer.opsState.takeDefer()) writer.addCounter(1);
		writer.addLine("break;", getLocation());
	}

	@Override
	public void writeBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		boolean counted = !writer.opsState.takeDefer();
		writer.line(getLocation());
		if (counted) writer.counter(1);
		writer.goto_(writer.currentLoop().breakLabel());
	}

	@Override
	public int getEndBlock() {
		return 2;
	}

	@Override
	public boolean putCounterBefore() {
		return true;
	}

	@Override
	public void analyze(WordCompiler compiler) {

	}

	@Override
	public int getOperations() {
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
