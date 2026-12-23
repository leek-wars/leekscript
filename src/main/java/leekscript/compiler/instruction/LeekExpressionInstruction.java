package leekscript.compiler.instruction;

import leekscript.common.Type;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.OpsGroups;
import leekscript.compiler.Location;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.bloc.ClassMethodBlock;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.Expression;
import leekscript.compiler.expression.LeekAnonymousFunction;
import leekscript.compiler.expression.LeekBoolean;
import leekscript.compiler.expression.LeekExpression;
import leekscript.compiler.expression.LeekExpressionException;
import leekscript.compiler.expression.LeekFunctionCall;
import leekscript.compiler.expression.LeekNull;
import leekscript.compiler.expression.LeekNumber;
import leekscript.compiler.expression.LeekObjectAccess;
import leekscript.compiler.expression.LeekString;
import leekscript.compiler.expression.LeekArrayAccess;
import leekscript.compiler.expression.LeekTernaire;
import leekscript.compiler.expression.LeekVariable;
import leekscript.compiler.expression.Operators;
import leekscript.compiler.AnalyzeError;
import leekscript.compiler.AnalyzeError.AnalyzeErrorLevel;
import leekscript.common.Annotation;
import leekscript.common.Error;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;
import leekscript.compiler.bytecode.Unsupported;

public class LeekExpressionInstruction extends LeekInstruction {

	private final Expression mExpression;

	public LeekExpressionInstruction(Expression expression) {
		mExpression = expression;
	}

	@Override
	public String getCode() {
		return mExpression.toString() + ";";
	}

	/**
	 * Expression que Java n'accepte pas seule comme instruction : elle passe par ops(...) ou
	 * nothing(...), ici comme dans l'incrément d'un for (cf ForBlock).
	 */
	public static boolean needsStatementWrapper(Expression trimmed) {
		return trimmed instanceof LeekTernaire || trimmed instanceof LeekFunctionCall || (trimmed instanceof LeekExpression && ((LeekExpression) trimmed).needsWrapper());
	}

	/**
	 * Écriture dans une case (`a[i] = v`, `a[i] += v`, `a[i]++`…) : JavaWriter l'écrit parfois sous une
	 * forme qui n'est pas une instruction Java (`(T) a.put(i, v)` casté au type de l'élément, expression
	 * `switch` d'une clé de Map…).
	 */
	private static boolean castsResult(Expression trimmed) {
		if (!(trimmed instanceof LeekExpression e) || !e.isAssignment()) return false;
		var target = Operators.isIncrement(e.getOperator()) ? e.getExpression2() : e.getExpression1();
		return target.trim() instanceof LeekArrayAccess;
	}

	/** L'expression écrite : sans le `@` d'une référence. */
	private Expression written() {
		var trimmed = mExpression.trim();
		if (trimmed instanceof LeekExpression && ((LeekExpression) trimmed).getOperator() == Operators.REFERENCE) {
			trimmed = ((LeekExpression) trimmed).getExpression2().trim();
		}
		return trimmed;
	}

	/** Une valeur simple qui n'est pas la dernière instruction : rien n'est écrit. */
	private static boolean isDropped(Expression trimmed) {
		return trimmed instanceof LeekNull || trimmed instanceof LeekBoolean || trimmed instanceof LeekNumber || trimmed instanceof LeekString || trimmed instanceof LeekVariable || trimmed instanceof LeekObjectAccess || trimmed instanceof LeekArrayAccess || trimmed instanceof LeekAnonymousFunction;
	}

	/** Une valeur seule, hors dernière instruction du programme : rien n'est écrit (cf firstLineLocation des blocs). */
	public boolean writesNothing() {
		return isDropped(written());
	}

	@Override
	public OpsGroups.Step opsStep(MainLeekBlock mainblock, OpsGroups.State state) {
		var trimmed = written();
		if (isDropped(trimmed) || trimmed instanceof LeekFunctionCall call && call.isEliminableStatement(mainblock)) return OpsGroups.Step.silent(0, null);
		if (trimmed.isSilent(mainblock)) return OpsGroups.Step.silent(trimmed.getOperations(), getLocation());
		return OpsGroups.Step.head(trimmed.getOperations(), getLocation());
	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {

		// Comptage différé : un groupe l'émet (cf OpsGroups). Une expression non muette prend alors
		// `deferred(e)` à la place de `ops(e, n)` : la même forme, toujours une instruction Java
		boolean deferred = writer.opsState.takeDefer();
		boolean counted = writer.isOperationsEnabled() && !deferred;
		// Simple values are not compiled if not last instruction
		var trimmed = written();
		boolean wrapDeferred = deferred && trimmed.getOperations() > 0 && !trimmed.isSilent(mainblock);
		if (!writer.lastInstruction) {
			if (isDropped(trimmed)) {
				return;
			}
			// Appel à une fonction VIDE ou CONSTANTE (après pliage) dont le résultat
			// est ignoré et les arguments purs : seul le `;` est émis — instruction
			// vide inoffensive en bloc, et séparateur indispensable quand cette
			// instruction est l'initialisation d'un `for`. (cf ConstantFolder)
			if (trimmed instanceof LeekFunctionCall call && call.isEliminableStatement(mainblock)) {
				writer.addLine(";", getLocation());
				return;
			}
		}

		if (trimmed instanceof LeekExpression expression) expression.markResultDiscarded(!writer.lastInstruction);
		// Wrap an expression with a function call to avoid 'error: not a statement' error
		if (wrapDeferred) {
			writer.addCode("deferred(");
			trimmed.writeJavaCode(mainblock, writer, false);
			writer.addCode(")");
		} else if (needsStatementWrapper(trimmed)) {
			if (counted && trimmed.getOperations() > 0) writer.addCode("ops(");
			else if (!writer.lastInstruction) writer.addCode("nothing(");
			var last = writer.lastInstruction;
			writer.lastInstruction = false;
			trimmed.writeJavaCode(mainblock, writer, false);
			if (counted && trimmed.getOperations() > 0) writer.addCode(", " + trimmed.getOperations() + ")");
			else if (!last) writer.addCode(")");
		} else {
			boolean ops = counted && trimmed.getOperations() > 0;
			// Sans comptage, rien n'enveloppe l'affectation : le cast qui la précède (cf castsResult) ferait
			// une instruction invalide, `nothing(...)` prend la place de `ops(...)`
			boolean wrap = !ops && !writer.lastInstruction && castsResult(trimmed);
			if (ops) writer.addCode("ops(");
			else if (wrap) writer.addCode("nothing(");
			trimmed.writeJavaCode(mainblock, writer, false);
			if (ops) writer.addCode(", " + trimmed.getOperations() + ")");
			else if (wrap) writer.addCode(")");
		}
		// if (trimmed.getOperations() > 0) {
		// 	writer.addCode("; ops(" + trimmed.getOperations() + ")");
		// }
		writer.addLine(";", getLocation());
	}

	@Override
	public void writeBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		boolean deferred = writer.opsState.takeDefer();
		boolean counted = writer.isOperationsEnabled() && !deferred;
		var trimmed = written();
		boolean silent = deferred && trimmed.isSilent(mainblock);
		boolean wrapDeferred = deferred && trimmed.getOperations() > 0 && !silent;
		if (isDropped(trimmed)) {
			return;
		}
		// Instruction éliminée : JavaWriter écrit tout de même son `;` sur une ligne à elle
		if (trimmed instanceof LeekFunctionCall call && call.isEliminableStatement(mainblock)) {
			writer.line(getLocation());
			return;
		}
		writer.line(getLocation());
		if (trimmed instanceof LeekExpression expression) expression.markResultDiscarded(true);
		var e = trimmed.toBytecode(mainblock, writer);
		if (silent) writer.checkSilent(trimmed, e);
		if (wrapDeferred) e = JExpr.call("deferred", e);
		else if (counted && trimmed.getOperations() > 0) e = JExpr.call("ops", e, JExpr.of(trimmed.getOperations()));
		else if (needsStatementWrapper(trimmed)) e = JExpr.call("nothing", e);
		writer.emitStatement(e);
	}

	/** La valeur de l'expression, dernière instruction du programme, que runIA retourne. */
	public JExpr bytecodeValue(MainLeekBlock mainblock, BytecodeWriter writer) {
		var trimmed = mExpression.trim();
		if (trimmed instanceof LeekExpression && ((LeekExpression) trimmed).getOperator() == Operators.REFERENCE) {
			trimmed = ((LeekExpression) trimmed).getExpression2().trim();
		}
		if (trimmed instanceof LeekExpression expression) expression.markResultDiscarded(false);
		var e = trimmed.toBytecode(mainblock, writer);
		if (writer.isOperationsEnabled() && trimmed.getOperations() > 0) e = JExpr.call("ops", e, JExpr.of(trimmed.getOperations()));
		return e;
	}

	@Override
	public int getEndBlock() {
		return 0;
	}

	@Override
	public boolean putCounterBefore() {
		return false;
	}

	@Override
	public void preAnalyze(WordCompiler compiler) throws LeekCompilerException {
		mExpression.preAnalyze(compiler);
		compiler.getMainBlock().varInference(compiler).statement(mExpression);
	}

	@Override
	public void analyze(WordCompiler compiler) throws LeekCompilerException {
		mExpression.analyze(compiler);
		var expr = mExpression.trim();
		if (expr instanceof LeekFunctionCall fc && compiler.getCurrentBlock() instanceof ClassMethodBlock method) {
			method.checkExplicitSuperCall(fc);
		}
		// @nodiscard / @pure : warn when the return value of an annotated function is discarded
		if (expr instanceof LeekFunctionCall fc && fc.getResolvedFunction() != null) {
			var func = fc.getResolvedFunction();
			if (func.hasAnnotation(Annotation.NODISCARD) || func.hasAnnotation(Annotation.PURE)) {
				compiler.addError(new AnalyzeError(fc.getLocation(), AnalyzeErrorLevel.WARNING, Error.ANNOTATION_NODISCARD, new String[] { func.getName() }));
			}
		}
	}

	@Override
	public int getOperations() {
		return 0;
	}

	@Override
	public Location getLocation() {
		return mExpression.getLocation();
	}

	@Override
	public int getNature() {
		// TODO Auto-generated method stub
		return 0;
	}

	@Override
	public Type getType() {
		// TODO Auto-generated method stub
		return null;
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
