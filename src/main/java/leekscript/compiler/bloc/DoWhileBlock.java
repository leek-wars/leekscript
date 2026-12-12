package leekscript.compiler.bloc;

import leekscript.compiler.expression.LeekExpression;

import leekscript.common.Error;
import leekscript.common.Type;
import leekscript.compiler.AnalyzeError;
import leekscript.compiler.AnalyzeError.AnalyzeErrorLevel;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.Location;
import leekscript.compiler.Token;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.Expression;
import leekscript.compiler.expression.ConstantFolder;
import leekscript.compiler.expression.LeekExpressionException;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;

public class DoWhileBlock extends AbstractLeekBlock {

	private Expression mCondition = null;
	private final Token token;

	public DoWhileBlock(AbstractLeekBlock parent, MainLeekBlock main, Token token) {
		super(parent, main);
		this.token = token;
	}

	public void setCondition(Expression condition) {
		mCondition = condition;
	}

	/**
	 * Sans accolades, le corps fini ne ferme pas le bloc : il reste à lire son `while (…)`
	 * (cf WordCompiler.endCurrentInstruction), même quand c'est la fin d'une instruction
	 * imbriquée (`do if (c) x; while (…)`) qui remonte jusqu'ici.
	 */
	@Override
	public AbstractLeekBlock endInstruction() {
		return this;
	}

	/** Le `while (…)` lu : l'instruction do-while est finie dans son bloc parent. */
	public AbstractLeekBlock endDoWhile() {
		checkEndBlock();
		return getParent().endInstruction();
	}

	public Expression getCondition() {
		return mCondition;
	}

	@Override
	public String getCode() {
		return "do{\n" + super.getCode() + "}while(" + (mCondition == null ? "" : mCondition.toString()) + ");";
	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		writer.addLine("do {");
		// Un `continue` saute au test, qui compte à sa place : pas de fin d'itération déplacée
		writeJavaLoopBody(mainblock, writer, java.util.List.of());
		writer.addCode("} while (");
		if (writer.isOperationsEnabled()) {
			writer.addCode("ops(");
		}
		// Prevent unreachable code error (aussi pour une condition constante après
		// pliage — cf ConstantFolder)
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
		writer.addLine(");", getLocation());
	}

	@Override
	public void writeBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		var start = writer.newLabel();
		var test = writer.newLabel();
		var end = writer.newLabel();
		writer.bind(start);
		writer.pushLoop(new BytecodeWriter.Loop(end, test));
		writeLoopBodyBytecode(mainblock, writer, java.util.List.of());
		writer.popLoop();
		// Comme javac (Gen.genLoop) : la condition n'est écrite que si la fin du corps ou un `continue`
		// l'atteint, et la suite n'est vivante que par elle ou par un `break`
		boolean tested = writer.isAlive() || writer.jumpedTo(test);
		if (tested) {
			writer.bind(test);
			writer.line(getLocation());
			JExpr condition = writer.getBoolean(mainblock, mCondition);
			if (ConstantFolder.isConstantEmission(mCondition, mainblock, mainblock.getWordCompiler().getCurrentClass())) condition = JExpr.call("bool", condition);
			if (writer.isOperationsEnabled()) condition = JExpr.call("ops", condition, JExpr.of(mCondition.getOperations()));
			writer.jump(condition, true, start);
		}
		if (tested || writer.jumpedTo(end)) writer.bind(end);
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

	/**
	 * Seule boucle qui peut « toujours retourner » : son corps s'exécute au moins une
	 * fois, donc `do { return } while (c)` ne se termine jamais normalement — d'où
	 * l'absence de l'override `return 0` des autres boucles. Mais un `break` ou un
	 * `continue` atteignable la rend terminable normalement (JLS 14.21), et le return
	 * implicite qui suit redevient obligatoire, sans quoi javac réclame un
	 * « missing return statement ».
	 */
	@Override
	public int getEndBlock() {
		if (super.getEndBlock() != 1) return 0;
		return containsAbruptExit(this, true, true) ? 0 : 1;
	}

	public void preAnalyze(WordCompiler compiler) throws LeekCompilerException {
		beginLoopEffects(compiler);
		if (mCondition != null) {
			mCondition.preAnalyze(compiler);
			compiler.getMainBlock().varInference(compiler).condition(mCondition);
		} else {
			// Le corps a absorbé le while de fermeture (ex. corps vide « do while(c); »
			// ou corps réduit à une boucle « do while(a) while(b); »), laissant la
			// condition nulle. On émet une erreur propre plutôt que de laisser la
			// génération de code planter sur un NullPointerException.
			compiler.addError(new AnalyzeError(token, AnalyzeErrorLevel.ERROR, Error.WHILE_EXPECTED_AFTER_DO));
		}
		super.preAnalyze(compiler);
		endLoopEffects(compiler);
	}

	public void analyze(WordCompiler compiler) throws LeekCompilerException {
		invalidateLoopEffects(compiler);
		if (mCondition != null) {
			mCondition.analyze(compiler);
			LeekExpression.freeNegationInCondition(mCondition, compiler.getVersion());
		}
		super.analyze(compiler);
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
