package leekscript.compiler.expression;

import leekscript.common.Type;
import leekscript.compiler.Complete;
import leekscript.compiler.Hover;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.Location;
import leekscript.compiler.Token;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;
import leekscript.compiler.bytecode.Unsupported;
import leekscript.compiler.exceptions.LeekCompilerException;

public abstract class Expression {

	public final static int EXPRESSION = 1;
	public final static int NUMBER = 2;
	public final static int STRING = 3;
	public final static int BOOLEAN = 4;
	public final static int TABULAR_VALUE = 5;
	public final static int VARIABLE = 6;
	public final static int NULL = 7;
	public final static int FUNCTION = 8;
	public final static int GLOBAL = 9;
	public final static int ARRAY = 10;
	public final static int OBJECT = 11;
	public final static int OBJECT_ACCESS = 12;
	public final static int TYPE = 13;

	public int operations = 0;

	public abstract int getNature();

	public abstract Type getType();

	public abstract void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis);

	/**
	 * L'expression Java de writeJavaCode, pour le backend bytecode. Un nœud qui ne la sait pas
	 * encore lève {@link Unsupported} : le programme se compile alors par javac.
	 */
	public JExpr toBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		throw new Unsupported(getClass().getSimpleName());
	}

	/**
	 * L'affectation `operator` (Operators.ASSIGN, ADDASSIGN…, INCREMENT…) de `value` à cette
	 * l-value, pour le backend bytecode (cf compileSet, compileAddEq…). `value` null pour ++ et --.
	 */
	public JExpr bytecodeAssign(MainLeekBlock mainblock, BytecodeWriter writer, int operator, Expression value) {
		throw new Unsupported("affectation de " + getClass().getSimpleName());
	}

	/** compileL pour le backend bytecode : la référence (boîte) d'une l-value, la valeur sinon. */
	public JExpr bytecodeL(MainLeekBlock mainblock, BytecodeWriter writer) {
		return toBytecode(mainblock, writer);
	}

	/** compileSetCopy (v1) pour le backend bytecode. */
	public JExpr bytecodeSetCopy(MainLeekBlock mainblock, BytecodeWriter writer, Expression value) {
		throw new Unsupported("copie dans " + getClass().getSimpleName());
	}

	public void compileL(MainLeekBlock mainblock, JavaWriter writer,  boolean parenthesis) {
		writeJavaCode(mainblock, writer, parenthesis);
	}

	public void compileSet(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		throw new RuntimeException("Abstract method");
	}

	public void compileSetCopy(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		throw new RuntimeException("Abstract method");
	}

	public void compileIncrement(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		throw new RuntimeException("Abstract method");
	}

	public void compileDecrement(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		throw new RuntimeException("Abstract method");
	}

	public void compilePreIncrement(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		throw new RuntimeException("Abstract method");
	}

	public void compilePreDecrement(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		throw new RuntimeException("Abstract method");
	}

	public void compileAddEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, Type t, boolean parenthesis) {
		throw new RuntimeException("Abstract method");
	}

	public void compileSubEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		throw new RuntimeException("Abstract method");
	}

	public void compileMulEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, Type type, boolean parenthesis) {
		throw new RuntimeException("Abstract method");
	}

	public void compileDivEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		throw new RuntimeException("Abstract method");
	}

	public void compileIntDivEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		throw new RuntimeException("Abstract method");
	}

	public void compilePowEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, Type t, boolean parenthesis) {
		throw new RuntimeException("Abstract method");
	}

	public void compileModEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		throw new RuntimeException("Abstract method");
	}

	public void compileBitOrEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		throw new RuntimeException("Abstract method");
	}

	public void compileBitAndEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		throw new RuntimeException("Abstract method");
	}

	public void compileBitXorEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		throw new RuntimeException("Abstract method");
	}

	public void compileShiftLeftEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		throw new RuntimeException("Abstract method");
	}

	public void compileShiftRightEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		throw new RuntimeException("Abstract method");
	}

	public void compileShiftUnsignedRightEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		throw new RuntimeException("Abstract method");
	}

	public void compileCoalesceEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		throw new RuntimeException("Abstract method");
	}

	public abstract boolean validExpression(WordCompiler compiler, MainLeekBlock mainblock) throws LeekExpressionException;

	public Expression trim() {
		return this;
	}

	public boolean isLeftValue() {
		return false;
	}

	public boolean nullable() {
		return true;
	}

	/**
	 * Le Java écrit est un Object alors que getType() annonce un type précis (integer, real,
	 * boolean, string…) : le consommateur doit passer par la conversion runtime (bool()…), pas
	 * par son chemin typé. Faux par défaut, seules les expressions qui le savent le signalent.
	 */
	public boolean hasObjectJavaResult() {
		return false;
	}

	/**
	 * Le Java est un primitif boxé (Long, Double, Boolean) alors que getType() annonce un
	 * primitif : lecture ou incrément d'une variable en Box, itérateur de foreach typé, variable
	 * ou champ `T?` narrowé. `==` s'en soucie
	 * (entre deux Long, il comparerait les références, cf LeekExpression), et le ternaire (cf
	 * LeekTernaire.writeBranch).
	 */
	public boolean hasBoxedJavaResult() {
		return false;
	}

	/**
	 * Comptage par groupe (cf OpsGroups) : l'évaluation est-elle « muette » ? Elle ne peut alors ni
	 * lever, ni écrire ailleurs que dans une variable locale Java, ni compter ou lire les opérations.
	 * Faux par défaut ; BytecodeWriter.checkSilent vérifie le code écrit de ce qui répond vrai.
	 */
	public boolean isSilent(MainLeekBlock mainblock) {
		return false;
	}

	/** Muette, sans écriture, et de valeur Java primitive (ni boîte, ni Object) : opérande d'un opérateur natif. */
	public static boolean isSilentPrimitive(MainLeekBlock mainblock, Expression e) {
		var type = e.getType();
		if (type != Type.INT && type != Type.REAL && type != Type.BOOL) return false;
		return isSilentValue(mainblock, e) && !e.hasBoxedJavaResult() && !e.hasObjectJavaResult();
	}

	/** Muette et sans écriture. */
	public static boolean isSilentValue(MainLeekBlock mainblock, Expression e) {
		var trimmed = e.trim();
		if (trimmed instanceof LeekExpression le && le.isAssignment()) return false;
		return trimmed.isSilent(mainblock);
	}

	/**
	 * Type pour un avertissement « peut être null » : getType, sauf là où le contexte exclut
	 * null sans que le type le dise (LeekArrayAccess.getWarningType). Ne sert qu'à taire un
	 * avertissement, jamais pour le Java, une erreur ou un autre diagnostic (NarrowingInfo.warningCast).
	 */
	public Type getWarningType() {
		return getType();
	}

	public void preAnalyze(WordCompiler compiler) throws LeekCompilerException {}

	public abstract void analyze(WordCompiler compiler) throws LeekCompilerException;

	public int getOperations() {
		return operations;
	}

	public abstract Location getLocation();

	public Hover hover(Token token) {
		return new Hover(getType(), getLocation());
	}

	public Complete complete(Token token) {
		return new Complete(this.getType());
	}

	public boolean isFinal() {
		return false;
	}

	/**
	 * v5 : l'enum dont cette expression porte une constante, quand elle est connue à la compilation
	 * (`Color.RED`, variable ou paramètre typé `Color`, appel qui rend `Color`…), sinon null. Le type
	 * de l'expression reste celui des valeurs de l'enum (integer ou string), comme à l'exécution.
	 */
	public leekscript.compiler.instruction.ClassDeclarationInstruction getEnum() {
		return null;
	}

	public LeekVariable getVariable() {
		return null;
	}

	public boolean isInfinity() {
		return false;
	}
}
