package leekscript.compiler.expression;

import leekscript.common.Type;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;

/**
 * v5 non strict : calcul natif sur des cases de tableaux primitifs (cf LeekArrayAccess.readsPrimitiveV4).
 *
 * Une case `a[i]` d'un Array<integer> ou Array<real> y est `T | null` : add(), sub(), mul() et less() & co
 * y lisent null comme 0 (longint / real). Un « arbre » est un `+`, `-` ou `*` dont chaque opérande est une
 * case lue, un arbre, ou une valeur primitive non nulle (feuille), tous du même genre (integer ou real),
 * avec au moins une case. Écrit en Java natif, chaque case lue par array_*_get0 (null → 0), il rend la valeur
 * du calcul générique, à un détail près pour les réels : quand toutes les cases d'un sous-arbre sont null, le
 * calcul générique rend l'entier 0 (longint de part et d'autre) là où le natif rend 0.0. Les contextes
 * retenus ne voient pas la différence :
 * - comparaison `<`, `<=`, `>`, `>=` avec un arbre ou une valeur primitive (less() & co comparent 0 et 0.0
 *   comme des réels) ;
 * - `x += arbre`, `x -= arbre` sur une variable locale primitive (add_eq rend real(x) + real(0) pour un réel ;
 *   un entier n'accepte qu'un arbre d'entiers) ;
 * - l'arbre seul, quand son type est celui de son genre et que son résultat ne peut pas être cet entier 0
 *   (cf certainlyReal) : le calcul générique, casté vers ce type, lèverait sinon sur l'entier ;
 * - l'arbre réel converti vers real ou integer par compileConvert (déclaration, argument et retour typés, case
 *   d'un tableau ou d'une map typés…), où le générique `((Number) v).doubleValue()` / `longValue()` lit l'entier
 *   0 comme 0.0 (cf converts).
 * Hors de ces contextes, et pour les autres opérateurs (`/`, `%`, `==`, `-x`…), la forme générique.
 */
public final class ZeroReads {

	private ZeroReads() {}

	/** Le genre (integer ou real) de l'arbre `e`, null si ce n'en est pas un. */
	public static Type tree(MainLeekBlock mainblock, Expression e) {
		e = e.trim();
		if (e instanceof LeekArrayAccess access) {
			var kind = access.primitiveReadKind(mainblock);
			return kind == Type.INT || kind == Type.REAL ? kind : null;
		}
		return e instanceof LeekExpression op ? op.zeroTree(mainblock) : null;
	}

	/** tree d'une opération (cf LeekExpression.zeroTree, qui le garde). */
	static Type computeTree(MainLeekBlock mainblock, LeekExpression op) {
		if (!isArithmetic(op.getOperator())) return null;
		var left = tree(mainblock, op.getExpression1());
		var right = tree(mainblock, op.getExpression2());
		if (left == null && right == null) return null;
		var kind = left != null ? left : right;
		if (left == null && !isLeaf(op.getExpression1(), kind)) return null;
		if (right == null && !isLeaf(op.getExpression2(), kind)) return null;
		return left == null || right == null || left == right ? kind : null;
	}

	private static boolean isArithmetic(int operator) {
		return operator == Operators.ADD || operator == Operators.MINUS || operator == Operators.MULTIPLIE;
	}

	/** Une valeur primitive non nulle du genre `kind`, écrite telle quelle. */
	private static boolean isLeaf(Expression e, Type kind) {
		return JavaWriter.writesPrimitiveOf(kind, e);
	}

	/** Un opérande de comparaison : un arbre ou un nombre primitif non nul. */
	private static boolean isComparable(MainLeekBlock mainblock, Expression e) {
		return tree(mainblock, e) != null || e.getType().isPrimitiveNumber() && JavaWriter.writesPrimitive(e);
	}

	/** `e1 op e2` (`<`, `<=`, `>`, `>=`) en natif ? */
	public static boolean comparison(MainLeekBlock mainblock, Expression e1, Expression e2) {
		return (tree(mainblock, e1) != null || tree(mainblock, e2) != null) && isComparable(mainblock, e1) && isComparable(mainblock, e2);
	}

	/** `x += value` / `x -= value` en natif, x une variable locale primitive de type `target` ? */
	public static boolean accumulates(MainLeekBlock mainblock, Expression target, Expression value) {
		if (!(target.trim() instanceof LeekVariable variable) || !variable.takesNativeArithmetic(mainblock)) return false;
		var kind = tree(mainblock, value);
		return kind != null && (variable.getType() == Type.REAL || kind == Type.INT);
	}

	/** `value` convertie vers `type` par compileConvert : un arbre réel vers real ou integer (cf la liste plus haut) ? */
	public static boolean converts(MainLeekBlock mainblock, Expression value, Type type) {
		return (type == Type.REAL || type == Type.INT) && value.getType().isIntOrReal() && tree(mainblock, value) == Type.REAL;
	}

	/** L'arbre `e` seul, de type `type` ? */
	public static boolean standalone(MainLeekBlock mainblock, Expression e, Type type) {
		var kind = tree(mainblock, e);
		return kind != null && type == kind && (kind == Type.INT || certainlyReal(mainblock, e));
	}

	/** Le calcul générique de l'arbre réel `e` rend-il à coup sûr un réel (une feuille réelle à chaque niveau) ? */
	private static boolean certainlyReal(MainLeekBlock mainblock, Expression e) {
		e = e.trim();
		if (!(e instanceof LeekExpression op) || tree(mainblock, e) == null) return isLeaf(e, Type.REAL);
		return certainlyReal(mainblock, op.getExpression1()) || certainlyReal(mainblock, op.getExpression2());
	}

	/** Écrit l'arbre ou l'opérande `e` en Java natif. */
	public static void write(MainLeekBlock mainblock, JavaWriter writer, Expression e) {
		var trimmed = e.trim();
		if (trimmed instanceof LeekArrayAccess access && tree(mainblock, access) != null) {
			access.writePrimitiveReadV4(mainblock, writer, true);
		} else if (trimmed instanceof LeekExpression op && tree(mainblock, op) != null) {
			writer.addCode("(");
			write(mainblock, writer, op.getExpression1());
			writer.addCode(" " + Operators.getString(op.getOperator()) + " ");
			write(mainblock, writer, op.getExpression2());
			writer.addCode(")");
		} else {
			writer.compileTyped(mainblock, e, true);
		}
	}

	/** write, en JExpr. */
	public static JExpr bytecode(MainLeekBlock mainblock, BytecodeWriter writer, Expression e) {
		var trimmed = e.trim();
		if (trimmed instanceof LeekArrayAccess access && tree(mainblock, access) != null) {
			return access.primitiveReadV4(mainblock, writer, true);
		}
		if (trimmed instanceof LeekExpression op && tree(mainblock, op) != null) {
			return new JExpr.Binary(Operators.getString(op.getOperator()), bytecode(mainblock, writer, op.getExpression1()), bytecode(mainblock, writer, op.getExpression2()));
		}
		return writer.compileTyped(mainblock, e);
	}
}
