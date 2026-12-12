package leekscript.compiler.instruction;

import leekscript.compiler.JavaWriter;
import leekscript.compiler.Location;
import leekscript.compiler.OpsGroups;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.Unsupported;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.Expression;

public abstract class LeekInstruction extends Expression {

	public abstract String getCode();

	public abstract void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis);

	/** writeJavaCode pour le backend bytecode ; {@link Unsupported} tant que l'instruction ne le sait pas. */
	public void writeBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		throw new Unsupported(getClass().getSimpleName());
	}

	public abstract int getEndBlock();

	public abstract boolean putCounterBefore();

	public void preAnalyze(WordCompiler compiler) throws LeekCompilerException {}

	public void analyze(WordCompiler compiler) throws LeekCompilerException {}

	public abstract Location getLocation();

	public int getOperations() {
		return 0;
	}

	/**
	 * Comptage par groupe (cf OpsGroups) : ce que l'instruction permet. Par défaut rien ne la traverse.
	 * Une instruction qui rend autre chose lit `opsState.takeDefer()` en s'écrivant : vrai, elle
	 * n'émet pas ses comptages (un groupe s'en charge).
	 */
	public OpsGroups.Step opsStep(MainLeekBlock mainblock, OpsGroups.State state) {
		return OpsGroups.Step.BOUNDARY;
	}

	/** L'instruction de la première ligne Java de celle-ci, celle que prend un `ops(1)` d'entrée de bloc écrit devant elle. */
	public Location firstLineLocation() {
		return getLocation();
	}
}
