package leekscript.compiler.expression;

import leekscript.compiler.Token;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.Location;
import leekscript.compiler.NarrowingInfo;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.AnalyzeError;
import leekscript.compiler.AnalyzeError.AnalyzeErrorLevel;
import leekscript.common.Error;
import leekscript.common.Type;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;
import leekscript.compiler.bytecode.JTypes;
import leekscript.compiler.bytecode.Unsupported;

public class LeekTernaire extends LeekExpression {

	private Expression mCondition;

	private int mOp = 0;
	private Type type = Type.ANY;
	// Branche comptée d'un autre ternaire, donc argument d'ops() : casté même booléen (posé à l'analyse)
	private boolean opsArgument = false;
	// Ternaires imbriqués directement les uns dans les branches des autres, celui-ci compris
	private int depth = 1;
	// Marge sous la pile de javac, qui déborde vers 75 niveaux avec 768 Ko de pile, 120 avec 1 Mo
	public static final int MAX_DEPTH = 64;

	public LeekTernaire(Token questionMark) {
		mCondition = null;
		mExpression1 = null;
		mExpression2 = null;
		questionMark.setExpression(this);
	}

	@Override
	public boolean needOperator() {
		if(mCondition != null && mOp == 0){
			if(mCondition.getNature() == EXPRESSION){
				return ((LeekExpression) mCondition).needOperator();
			}
			return true;
		}
		if(mExpression1 != null && mOp == 1){
			if(mExpression1.getNature() == EXPRESSION){
				return ((LeekExpression) mExpression1).needOperator();
			}
			return true;
		}
		if(mExpression2 != null && mOp == 2){
			if(mExpression2.getNature() == EXPRESSION){
				return ((LeekExpression) mExpression2).needOperator();
			}
			return true;
		}
		return false;
	}

	@Override
	public boolean hasTernaire() {
		// Si ce ternaire n'est pas complet, retourner true
		if (mOp != 2) return true;
		// Si complet, vérifier récursivement dans les sous-expressions
		if (mCondition != null && mCondition.getNature() == EXPRESSION && ((LeekExpression) mCondition).hasTernaire())
			return true;
		if (mExpression1 != null && mExpression1.getNature() == EXPRESSION && ((LeekExpression) mExpression1).hasTernaire())
			return true;
		if (mExpression2 != null && mExpression2.getNature() == EXPRESSION && ((LeekExpression) mExpression2).hasTernaire())
			return true;
		return false;
	}

	@Override
	public int getNature() {
		return EXPRESSION;
	}

	@Override
	public leekscript.compiler.instruction.ClassDeclarationInstruction getEnum() {
		// `c ? a : b` : a ou b, d'une même enum
		return EnumCases.common(mExpression1, mExpression2);
	}

	@Override
	public Type getType() {
		return type;
	}

	/** Branches lues pour un avertissement (`mapContainsKey(m, k) ? m[k] : 0`, cf Expression.getWarningType). */
	@Override
	public Type getWarningType() {
		if (mExpression1 == null || mExpression2 == null) return type;
		var type1 = mExpression1.getWarningType();
		var type2 = mExpression2.getWarningType();
		if (type1 == mExpression1.getType() && type2 == mExpression2.getType()) return type;
		return branchesType(type1, type2);
	}

	private static Type branchesType(Type type1, Type type2) {
		return Type.compound(type1 == Type.VOID ? Type.NULL : type1, type2 == Type.VOID ? Type.NULL : type2);
	}

	/**
	 * Sous un type référence précis, chaque branche reçoit un cast vers ce type (cf writeJavaCode).
	 */
	private boolean castsBranches() {
		return type != Type.ANY && !type.isPrimitive();
	}

	/**
	 * Une branche gardée en Object (cf JavaWriter.keepsObject) fait du ternaire entier un Object
	 * en Java, sauf si elle reçoit un cast.
	 */
	@Override
	public boolean hasObjectJavaResult() {
		return complete() && !castsBranches() && (JavaWriter.keepsObject(mExpression1, type) || JavaWriter.keepsObject(mExpression2, type));
	}

	/**
	 * Type Java statique du ternaire écrit (cf writeJavaCode) : celui de ses branches castées, le
	 * type boxé si les deux le restent, sinon le primitif. null si une branche reste en Object :
	 * javac lui donne alors le plus petit type commun (Number…), qu'un cast élargirait.
	 */
	private String javaType(int version) {
		if (castsBranches()) return type.getJavaName(version);
		if (hasObjectJavaResult()) return null;
		if (hasBoxedJavaResult()) return type.getJavaName(version);
		return type.getJavaPrimitiveName(version);
	}

	@Override
	public String toString() {
		String retour = "";
		retour += mCondition == null ? "null" : mCondition.toString();
		retour += " ? ";
		retour += mExpression1 == null ? "null" : mExpression1.toString();
		retour += " : ";
		retour += mExpression2 == null ? "null" : mExpression2.toString();
		return retour;
	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		// if(mCondition instanceof LeekExpression) mCondition = ((LeekExpression) mCondition).getAbstractExpression();
		// if(mExpression1 instanceof LeekExpression) mExpression1 = ((LeekExpression) mExpression1).getAbstractExpression();
		// if(mExpression2 instanceof LeekExpression) mExpression2 = ((LeekExpression) mExpression2).getAbstractExpression();
		if (parenthesis) {
			writer.addCode("(");
		}
		if (!complete()) writer.addCode("/* " + toString() + " */");
		else {
			// Cast vers son propre type Java : une expression autonome, que javac n'évalue qu'une fois.
			// En argument d'une méthode surchargée (ops, abs…), javac réévalue sinon le ternaire pour
			// chaque surcharge candidate, à chaque niveau d'imbrication. Un ternaire booléen garde ses
			// sauts quand il sert de condition.
			var cast = opsArgument || type != Type.BOOL ? javaType(mainblock.getVersion()) : null;
			if (cast != null) {
				writer.addCode("((" + cast + ") (");
			}
			writer.getBoolean(mainblock, mCondition, true);
			writer.addCode(" ? ");
			if (castsBranches()) {
				writer.addCode("(" + this.type.getJavaName(mainblock.getVersion()) + ") ");
			}
			writeBranch(mainblock, writer, mExpression1);
			writer.addCode(" : ");
			if (castsBranches()) {
				writer.addCode("(" + this.type.getJavaPrimitiveName(mainblock.getVersion()) + ") ");
			}
			writeBranch(mainblock, writer, mExpression2);
			if (cast != null) {
				writer.addCode("))");
			}
		}
		if (parenthesis) {
			writer.addCode(")");
		}
	}

	@Override
	public JExpr toBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		if (!complete()) throw new Unsupported("ternaire incomplet");
		var condition = writer.getBoolean(mainblock, mCondition);
		var then = bytecodeBranch(mainblock, writer, mExpression1);
		var otherwise = bytecodeBranch(mainblock, writer, mExpression2);
		if (castsBranches()) {
			then = new JExpr.Cast(writer.javaClass(this.type), then);
			otherwise = new JExpr.Cast(writer.primitiveClass(this.type), otherwise);
		}
		JExpr e = new JExpr.Cond(condition, then, otherwise);
		var cast = opsArgument || type != Type.BOOL ? javaType(mainblock.getVersion()) : null;
		if (cast != null) e = new JExpr.Cast(writer.typeNamed(cast), e);
		return e;
	}

	private JExpr bytecodeBranch(MainLeekBlock mainblock, BytecodeWriter writer, Expression branch) {
		var value = writer.compileConvert(mainblock, ARRAY, branch, type);
		if (!counted(branch)) return value;
		if (JavaWriter.keepsBoxed(branch, type)) value = new JExpr.Cast(writer.primitiveClass(type), value);
		var ops = branch.trim() instanceof LeekTernaire nested && nested.hasObjectJavaResult() ? "opsAny" : "ops";
		return JExpr.call(ops, value, JExpr.of(branch.operations));
	}

	/**
	 * Une branche aux ops différents de l'autre est comptée par le ops(T, int) générique. Si son
	 * Java est boxé (champ `real?` narrowé, cf hasBoxedJavaResult), ce ops rend un Double et le
	 * ternaire devient une expression de type référence : le ops qui l'enveloppe est alors
	 * ambigu pour javac. On la déboxe comme Java le fait d'une branche non comptée.
	 */
	private void writeBranch(MainLeekBlock mainblock, JavaWriter writer, Expression branch) {
		boolean counted = counted(branch);
		if (counted) {
			// Un ternaire gardé en Object n'a pas de cast (cf javaType) : un ops() sans surcharge
			writer.addCode(branch.trim() instanceof LeekTernaire nested && nested.hasObjectJavaResult() ? "opsAny(" : "ops(");
			if (JavaWriter.keepsBoxed(branch, type)) {
				writer.addCode("(" + type.getJavaPrimitiveName(mainblock.getVersion()) + ") ");
			}
		}
		writer.compileConvert(mainblock, ARRAY, branch, type, true);
		if (counted) {
			writer.addCode(", " + branch.operations + ")");
		}
	}

	/** Ops égaux, aucune branche comptée : Java garde le type boxé commun des deux branches. */
	@Override
	public boolean hasBoxedJavaResult() {
		return complete() && mExpression1.operations == mExpression2.operations
			&& JavaWriter.keepsBoxed(mExpression1, type) && JavaWriter.keepsBoxed(mExpression2, type);
	}

	@Override
	public boolean validExpression(WordCompiler compiler, MainLeekBlock mainblock) throws LeekExpressionException {
		if(!complete()) throw new LeekExpressionException(this, Error.UNCOMPLETE_EXPRESSION);
		if(!(mCondition.validExpression(compiler, mainblock) && mExpression1.validExpression(compiler, mainblock) && mExpression2.validExpression(compiler, mainblock))) throw new LeekExpressionException(this, Error.UNCOMPLETE_EXPRESSION);
		return true;
	}

	@Override
	public void addExpression(Expression expression) {
		if(mCondition == null) mCondition = expression;
		else if(mCondition.getNature() == EXPRESSION && !((LeekExpression) mCondition).complete()){
			((LeekExpression) mCondition).addExpression(expression);
		}
		else if(mOp == 1){
			if(mExpression1 == null) mExpression1 = expression;
			else ((LeekExpression) mExpression1).addExpression(expression);
		}
		else if(mOp == 2){
			if(mExpression2 == null) mExpression2 = expression;
			else ((LeekExpression) mExpression2).addExpression(expression);
		}
	}

	@Override
	public void addUnarySuffix(int suffix, Token token) {
		//On doit ajouter ce suffix au dernier élément ajouté
		if(mCondition != null && mExpression1 == null && mExpression2 == null){
			if(mCondition.getNature() == EXPRESSION) ((LeekExpression) mCondition).addUnarySuffix(suffix, token);
			else{
				//On doit ajouter à l'élément mExpression1
				LeekExpression exp = newExpression();
				exp.setParent(this);
				exp.setExpression1(new LeekNull(token));
				exp.setOperator(suffix, token);
				exp.setExpression2(mCondition);
				mCondition = exp;
			}
		}
		else if(mExpression1 != null && mExpression2 == null){
			if(mExpression1.getNature() == EXPRESSION) ((LeekExpression) mExpression1).addUnarySuffix(suffix, token);
			else{
				//On doit ajouter à l'élément mExpression1
				LeekExpression exp = newExpression();
				exp.setParent(this);
				exp.setExpression1(new LeekNull(token));
				exp.setOperator(suffix, token);
				exp.setExpression2(mExpression1);
				mExpression1 = exp;
			}
		}
		else if(mExpression2 != null){
			if(mExpression2.getNature() == EXPRESSION) ((LeekExpression) mExpression2).addUnarySuffix(suffix, token);
			else{
				//On doit ajouter à l'élément mExpression2
				LeekExpression exp = newExpression();
				exp.setParent(this);
				exp.setExpression1(new LeekNull(token));
				exp.setOperator(suffix, token);
				exp.setExpression2(mExpression2);
				mExpression2 = exp;
			}
		}
	}

	@Override
	public boolean complete(int operator) {
		if (!complete()) return false;
		if (operator >= Operators.getPriority(Operators.DOUBLE_POINT)) return false;
		return true;
	}

	@Override
	public boolean complete() {
		// Branches vérifiées par super.complete()
		if(!super.complete()) return false;
		if(mCondition == null) return false;
		if(mCondition.getNature() == EXPRESSION && !((LeekExpression) mCondition).complete()) return false;
		return mOp == 2; // Both ? and : must be present
	}

	@Override
	public void addOperator(int operator, Token token) {
		// On doit trouver à quel endroit de l'arborescence on doit placer l'opérateur
		if (mOp == 0 && operator == Operators.TERNAIRE) {
			mOp = 1;
		}
		else if(mExpression1.getNature() == EXPRESSION && !((LeekExpression) mExpression1).complete()) ((LeekExpression) mExpression1).addOperator(operator, token);
		else if(mOp == 1 && operator == Operators.DOUBLE_POINT){
			mOp = 2;
		}
		else{
			if(mOp == 0){
				if(mCondition.getNature() == EXPRESSION) ((LeekExpression) mCondition).addOperator(operator, token);
				else{
					LeekExpression new_e = newExpression();
					new_e.setParent(this);
					new_e.setExpression1(mCondition);
					new_e.setOperator(operator, token);
					mCondition = new_e;
				}
			}
			else if(mOp == 1){
				if(mExpression1.getNature() == EXPRESSION) ((LeekExpression) mExpression1).addOperator(operator, token);
				else{
					if(operator == Operators.TERNAIRE){
						LeekTernaire new_e = newTernaire(token);
						new_e.setParent(this);
						new_e.addExpression(mExpression1);
						new_e.addOperator(operator, token);
						mExpression1 = new_e;
					}
					else{
						LeekExpression new_e = newExpression();
						new_e.setParent(this);
						new_e.setExpression1(mExpression1);
						new_e.setOperator(operator, token);
						mExpression1 = new_e;
					}
				}
			}
			else{
				if(mExpression2.getNature() == EXPRESSION) ((LeekExpression) mExpression2).addOperator(operator, token);
				else{
					if(operator == Operators.TERNAIRE){
						LeekTernaire new_e = newTernaire(token);
						new_e.setParent(this);
						new_e.addExpression(mExpression2);
						new_e.addOperator(operator, token);
						mExpression2 = new_e;
					}
					else{
						LeekExpression new_e = newExpression();
						new_e.setParent(this);
						new_e.setExpression1(mExpression2);
						new_e.setOperator(operator, token);
						mExpression2 = new_e;
					}
				}
			}
		}
	}

	@Override
	public void preAnalyze(WordCompiler compiler) throws LeekCompilerException {
		if (mCondition != null) {
			mCondition.preAnalyze(compiler);
		}
		mExpression1.preAnalyze(compiler);
		mExpression2.preAnalyze(compiler);
		compiler.getMainBlock().varInference(compiler).condition(mCondition);
	}

	@Override
	public void analyze(WordCompiler compiler) throws LeekCompilerException {
		if (mCondition != null) {
			mCondition.analyze(compiler);
			LeekExpression.freeNegationInCondition(mCondition, compiler.getVersion());
			operations = 1 + mCondition.getOperations();

			// Apply narrowing from the condition to each branch
			var narrowingInfo = NarrowingInfo.extract(mCondition);

			var block = compiler.getCurrentBlock();

			var savedTrue = narrowingInfo.applyTrue(block);
			mExpression1.analyze(compiler);
			NarrowingInfo.restore(savedTrue);

			var savedFalse = narrowingInfo.applyFalse(block);
			mExpression2.analyze(compiler);
			NarrowingInfo.restore(savedFalse);
		} else {
			mExpression1.analyze(compiler);
			mExpression2.analyze(compiler);
		}

		if (mExpression1.operations == mExpression2.operations) {
			operations += mExpression1.operations;
		}

		if (mExpression1 != null && mExpression2 != null) {
			type = branchesType(mExpression1.getType(), mExpression2.getType());
		}

		for (var branch : new Expression[] { mExpression1, mExpression2 }) {
			if (counted(branch) && branch.trim() instanceof LeekTernaire nested) nested.opsArgument = true;
		}

		// Par les branches seulement : une condition imbriquée n'est jamais écrite en argument d'ops()
		depth = 1 + Math.max(depth(mExpression1), depth(mExpression2));
		// Signalé par le ternaire qui franchit la limite, pas par ceux qui l'englobent
		if (depth == MAX_DEPTH + 1) {
			compiler.addError(new AnalyzeError(getLocation(), AnalyzeErrorLevel.ERROR, Error.CODE_TOO_LARGE, new String[] { "" }));
		}
	}

	/** Une branche aux ops différents de l'autre les compte elle-même : ops(branche, n). */
	private boolean counted(Expression branch) {
		return mExpression1.operations != mExpression2.operations && branch.operations > 0;
	}

	private static int depth(Expression expression) {
		return expression != null && expression.trim() instanceof LeekTernaire t ? t.depth : 0;
	}

	@Override
	public Location getLocation() {
		if (mExpression2 == null) {
			if (mExpression1 == null) {
				return mCondition.getLocation();
			}
			return new Location(mCondition.getLocation(), mExpression1.getLocation());
		}
		return new Location(mCondition.getLocation(), mExpression2.getLocation());
	}
}
