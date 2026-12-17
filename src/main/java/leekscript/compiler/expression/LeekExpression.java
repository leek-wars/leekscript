package leekscript.compiler.expression;

import leekscript.compiler.AnalyzeError;
import leekscript.compiler.NarrowingInfo;
import leekscript.compiler.PurityChecker;
import leekscript.compiler.Token;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.Location;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.AnalyzeError.AnalyzeErrorLevel;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.LeekVariable.VariableType;
import java.util.List;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;
import leekscript.compiler.bytecode.Unsupported;
import leekscript.runner.AI;
import leekscript.runner.values.BigIntegerValue;
import leekscript.runner.values.LeekValue;
import leekscript.runner.values.LeekValueType;
import leekscript.common.ArrayType;
import leekscript.common.ClassType;
import leekscript.common.ClassValueType;
import leekscript.common.CompoundType;
import leekscript.common.Error;
import leekscript.common.LanguageFeature;
import leekscript.common.SetType;
import leekscript.common.Type;
import leekscript.common.Type.CastType;

public class LeekExpression extends Expression {

	protected int mOperator = -1;
	private Token mOperatorToken;
	protected Expression mExpression1 = null;
	protected Expression mExpression2 = null;
	protected LeekExpression mParent = null;
	protected Type type = Type.ANY;
	private int version; // cf hasObjectJavaResult : sur un Box, `/=` et les incréments en dépendent

	public LeekExpression() {}

	/** v5 : `&`, `^` et `|` lient plus fort que les comparaisons (`a & b == c` = `(a & b) == c`). Partagé par tout l'arbre d'une expression. */
	protected boolean bitwiseBeforeComparison = false;

	/**
	 * v5 : un `!` posé directement en condition (if, while, for, ternaire) ne coûte rien, comme
	 * `if (a) {} else {…}` face à `if (!a) {…}`. À appeler une fois, après l'analyse de la condition.
	 */
	public static void freeNegationInCondition(Expression condition, int version) {
		if (LanguageFeature.FREE_NEGATION_IN_CONDITION.enabledIn(version) && condition instanceof LeekExpression e
				&& e.mOperator == Operators.NOT && e.operations > 0) {
			e.operations--;
		}
	}

	public void setBitwiseBeforeComparison(boolean value) {
		bitwiseBeforeComparison = value;
	}

	protected LeekExpression newExpression() {
		var e = new LeekExpression();
		e.bitwiseBeforeComparison = bitwiseBeforeComparison;
		return e;
	}

	protected LeekTernaire newTernaire(Token token) {
		var t = new LeekTernaire(token);
		t.bitwiseBeforeComparison = bitwiseBeforeComparison;
		return t;
	}

	public void setParent(LeekExpression parent) {
		mParent = parent;
	}

	public boolean hasTernaire() {
		if (mExpression1 != null && mExpression1.getNature() == EXPRESSION && ((LeekExpression) mExpression1).hasTernaire())
			return true;
		if (mExpression2 != null && mExpression2.getNature() == EXPRESSION && ((LeekExpression) mExpression2).hasTernaire())
			return true;
		return false;
	}

	public LeekExpression getParent() {
		return mParent;
	}

	public Expression getExpression1() {
		return mExpression1;
	}

	public void setExpression1(Expression e) {
		mExpression1 = e;
	}

	public void setExpression2(Expression e) {
		mExpression2 = e;
	}

	public Expression getExpression2() {
		return mExpression2;
	}

	public int getOperator() {
		return mOperator;
	}

	public Token getOperatorToken() {
		return mOperatorToken;
	}

	public int getLastOperator() {
		if (mExpression2 != null && mExpression2 instanceof LeekExpression) {
			return ((LeekExpression) mExpression2).getLastOperator();
		}
		return mOperator;
	}

	public Expression getLastExpression() {
		if (mExpression2 != null) {
			if (mExpression2 instanceof LeekExpression) {
				return ((LeekExpression) mExpression2).getLastExpression();
			}
			return mExpression2;
		}
		if (mExpression1 != null) {
			if (mExpression1 instanceof LeekExpression) {
				return ((LeekExpression) mExpression1).getLastExpression();
			}
			return mExpression1;
		}
		return mExpression1;
	}

	public void setOperator(int operator, Token operatorToken) {
		mOperator = operator;
		mOperatorToken = operatorToken;
		operatorToken.setExpression(this);
	}

	public boolean needOperator() {
		// `expr.getNature() == EXPRESSION` ↔ instanceof LeekExpression (avec
		// LeekTernaire qui hérite). Le pattern instanceof + binding évite
		// l'appel virtuel getNature() + le cast manuel.
		if (mExpression1 != null) {
			if (mExpression1 instanceof LeekExpression le1 && !le1.complete())
				return le1.needOperator();
			if (mOperator == -1)
				return true;
		}
		if (mExpression2 != null) {
			if (mExpression2 instanceof LeekExpression le2)
				return le2.needOperator();
			return true;
		}
		return false;
	}

	public LeekExpression lastExpression() {
		if (mExpression2 != null && mExpression2.getNature() == EXPRESSION)
			return ((LeekExpression) mExpression2).lastExpression();
		else
			return this;
	}

	@Override
	public int getNature() {
		return Expression.EXPRESSION;
	}

	@Override
	public leekscript.compiler.instruction.ClassDeclarationInstruction getEnum() {
		// `a ?? b`, `a ?: b` : la valeur de l'un ou de l'autre, d'une même enum
		return mOperator == Operators.COALESCE || mOperator == Operators.ELVIS ? EnumCases.common(mExpression1, mExpression2) : null;
	}

	@Override
	public Type getType() {
		return type;
	}

	public boolean isInfinity() {
		return mOperator == Operators.UNARY_MINUS && mExpression2 != null && mExpression2.isInfinity();
	}

	public boolean complete(int operator) {
		return complete();
	}

	public boolean complete() {
		if (mExpression1 == null || mExpression2 == null)
			return false;
		if (mExpression1 instanceof LeekExpression le1 && !le1.complete())
			return false;
		if (mExpression2 instanceof LeekExpression le2 && !le2.complete())
			return false;
		return true;
	}

	public void addExpression(Expression expression) {
		if (mExpression1 == null)
			mExpression1 = expression;
		else if (mExpression1 instanceof LeekExpression le1 && !le1.complete()) {
			le1.addExpression(expression);
		}
		else {
			if (mExpression2 == null)
				mExpression2 = expression;
			else
				((LeekExpression) mExpression2).addExpression(expression);
		}
	}

	public void addUnaryPrefix(int operator, Token operatorToken) {
		// On doit trouver à quel endroit de l'arborescence on doit placer le préfixe
		// En général c'est un => !
		LeekExpression exp = newExpression();
		exp.setExpression1(new LeekNull(operatorToken));
		exp.setParent(this);
		exp.setOperator(operator, operatorToken);
		addExpression(exp);
	}

	private boolean isTerminalOperator(int operator) {
		return operator == Operators.NON_NULL_ASSERTION || operator == Operators.AS;
	}

	private LeekExpression cloneAsSubExpression() {
		LeekExpression copy = newExpression();
		copy.setExpression1(mExpression1);
		copy.setOperator(mOperator, mOperatorToken);
		copy.setExpression2(mExpression2);
		copy.setParent(this);
		return copy;
	}

	private void wrapAndReset(Expression wrapped) {
		mExpression1 = wrapped;
		mOperator = -1;
		mOperatorToken = null;
		mExpression2 = null;
	}

	private static LeekArrayAccess createArrayAccess(Token bracket, Expression tabular, Expression casevalue, Token colon, Expression endIndex, Token colon2, Expression stride, Token closingBracket, boolean optional) {
		var exp = new LeekArrayAccess(bracket);
		exp.setTabular(tabular);
		exp.setCase(casevalue);
		exp.setColon(colon);
		exp.setEndIndex(endIndex);
		exp.setColon2(colon2);
		exp.setStride(stride);
		exp.setClosingBracket(closingBracket);
		exp.setOptional(optional);
		return exp;
	}

	public void addBracket(Token bracket, Expression casevalue, Token colon, Expression endIndex, Token colon2, Expression stride, Token closingBracket) {
		addBracket(bracket, casevalue, colon, endIndex, colon2, stride, closingBracket, false);
	}

	public void addBracket(Token bracket, Expression casevalue, Token colon, Expression endIndex, Token colon2, Expression stride, Token closingBracket, boolean optional) {
		// On doit ajouter ce crochet au dernier élément ajouté
		if (mExpression1 != null && mExpression2 == null) {
			if (mExpression1 instanceof LeekExpression le1 && !isTerminalOperator(le1.getOperator()))
				le1.addBracket(bracket, casevalue, colon, endIndex, colon2, stride, closingBracket, optional);
			else {
				mExpression1 = createArrayAccess(bracket, mExpression1, casevalue, colon, endIndex, colon2, stride, closingBracket, optional);
			}
		}
		else if (mExpression2 != null) {
			if (mOperator == Operators.AS) {
				wrapAndReset(createArrayAccess(bracket, cloneAsSubExpression(), casevalue, colon, endIndex, colon2, stride, closingBracket, optional));
			} else if (mExpression2 instanceof LeekExpression le2 && !isTerminalOperator(le2.getOperator()))
				le2.addBracket(bracket, casevalue, colon, endIndex, colon2, stride, closingBracket, optional);
			else {
				mExpression2 = createArrayAccess(bracket, mExpression2, casevalue, colon, endIndex, colon2, stride, closingBracket, optional);
			}
		}
	}

	public void addObjectAccess(Token dot, Token name) {
		addObjectAccess(dot, name, false);
	}

	public void addObjectAccess(Token dot, Token name, boolean optional) {
		if (mExpression1 != null && mExpression2 == null) {
			if (mExpression1 instanceof LeekExpression le1 && !isTerminalOperator(le1.getOperator())) {
				le1.addObjectAccess(dot, name, optional);
			} else {
				mExpression1 = new LeekObjectAccess(mExpression1, dot, name, optional);
			}
		} else if (mExpression2 != null) {
			if (mOperator == Operators.AS) {
				// For AS, mExpression2 is the target type, not an operand.
				// Wrap the entire AS expression and reset this node.
				wrapAndReset(new LeekObjectAccess(cloneAsSubExpression(), dot, name, optional));
			} else if (mExpression2 instanceof LeekExpression le2 && !isTerminalOperator(le2.getOperator()))
				le2.addObjectAccess(dot, name, optional);
			else {
				mExpression2 = new LeekObjectAccess(mExpression2, dot, name, optional);
			}
		}
	}

	public void addFunction(LeekFunctionCall function) {
		// On doit ajouter ce crochet au dernier élément ajouté
		if (mExpression1 != null && mExpression2 == null) {
			if (mExpression1 instanceof LeekExpression le1 && !isTerminalOperator(le1.getOperator()))
				le1.addFunction(function);
			else {
				// On doit ajouter à l'élément mExpression1
				function.setExpression(mExpression1);
				mExpression1 = function;
			}
		}
		else if (mExpression2 != null) {
			if (mOperator == Operators.AS) {
				function.setExpression(cloneAsSubExpression());
				wrapAndReset(function);
			} else if (mExpression2 instanceof LeekExpression le2 && !isTerminalOperator(le2.getOperator()))
				le2.addFunction(function);
			else {
				// On doit ajouter à l'élément mExpression2
				function.setExpression(mExpression2);
				mExpression2 = function;
			}
		}
	}

	public void addUnarySuffix(int suffix, Token token) {
		// On doit ajouter ce suffix au dernier élément ajouté
		if (mExpression1 != null && mExpression2 == null) {
			if (mExpression1 instanceof LeekExpression le1)
				le1.addUnarySuffix(suffix, token);
			else {
				// On doit ajouter à l'élément mExpression1
				LeekExpression exp = newExpression();
				exp.setParent(this);
				exp.setExpression1(new LeekNull(token));
				exp.setOperator(suffix, token);
				exp.setExpression2(mExpression1);
				mExpression1 = exp;
			}
		}
		else if (mExpression2 != null) {
			if (mExpression2 instanceof LeekExpression le2)
				le2.addUnarySuffix(suffix, token);
			else {
				// On doit ajouter à l'élément mExpression2
				LeekExpression exp = newExpression();
				exp.setParent(this);
				exp.setExpression1(new LeekNull(token));
				exp.setOperator(suffix, token);
				exp.setExpression2(mExpression2);
				mExpression2 = exp;
			}
		}
	}

	public void addTernaire(Token token) {
		// On a ajotué un opérateur ?
		if (mOperator == -1) {
			if (mExpression1 != null) {
				LeekTernaire ternaire = newTernaire(token);
				ternaire.addExpression(mExpression1);
				ternaire.addOperator(Operators.TERNAIRE, null);
				ternaire.setParent(this);
				mExpression1 = ternaire;
			}
		} else {
			int operator = Operators.TERNAIRE;
			int cur_p = Operators.getPriority(mOperator, bitwiseBeforeComparison);
			int p = Operators.getPriority(operator, bitwiseBeforeComparison);
			if (cur_p >= p) {
				// On doit englober l'expression actuelle
				LeekExpression new_e = newExpression();
				new_e.setParent(this);
				new_e.setExpression1(mExpression1);
				new_e.setExpression2(mExpression2);
				new_e.setOperator(mOperator, null);

				// Et la mettre en condition de ternaire
				LeekTernaire ternaire = newTernaire(token);
				ternaire.addExpression(new_e);
				ternaire.addOperator(Operators.TERNAIRE, null);
				ternaire.setParent(this);
				mExpression1 = ternaire;
				mExpression2 = null;
				mOperator = -1;
			} else if (mExpression2.getNature() != EXPRESSION) {
				// On doit englober l'expression de droite
				LeekTernaire ternaire = newTernaire(token);
				ternaire.addExpression(mExpression2);
				ternaire.addOperator(Operators.TERNAIRE, null);
				ternaire.setParent(this);
				mExpression2 = ternaire;
			} else {
				((LeekExpression) mExpression2).addOperator(operator, mOperatorToken);
			}
		}
	}

	public void replaceExpression(Expression base, Expression replacement) {
		if (mExpression1 == base) {
			if (replacement instanceof LeekExpression le)
				le.setParent(this);
			mExpression1 = replacement;
		}
		else if (mExpression2 == base) {
			if (replacement instanceof LeekExpression le)
				le.setParent(this);
			mExpression2 = replacement;
		}
	}

	public void addOperator(int operator, Token token) {
		// On doit trouver à quel endroit de l'arborescence on doit placer l'opérateur
		if (mExpression1 instanceof LeekExpression le1 && !le1.complete(operator)) {
			le1.addOperator(operator, token);
		}
		else if (mOperator == -1) {
			if (operator == Operators.TERNAIRE) {
				LeekTernaire trn = newTernaire(token);
				if (mExpression1.getNature() == EXPRESSION)
					((LeekExpression) mExpression1).setParent(trn);
				trn.addExpression(mExpression1);
				trn.addOperator(operator, token);
				if (mParent != null)
					mParent.replaceExpression(this, trn);
				else {
					trn.setParent(this);
					mExpression1 = trn;
				}
			} else if (mExpression1 != null && mExpression1.getNature() == EXPRESSION
					&& operator == Operators.AS) {
				// Special case: `as` (priority 15) binds tighter than `!` and `~` (priority 14).
				// So `!expr as Type` must be parsed as `!(expr as Type)`, not `(!expr) as Type`.
				var expr = (LeekExpression) mExpression1;
				int expr_op = expr.getOperator();
				if (expr_op == Operators.NOT || expr_op == Operators.BITNOT) {
					// Steal the right operand from the prefix expression
					LeekExpression new_e = newExpression();
					new_e.setParent(expr);
					new_e.setExpression1(expr.getExpression2());
					new_e.setOperator(operator, token);
					expr.setExpression2(new_e);
				} else {
					setOperator(operator, token);
				}
			} else {
				setOperator(operator, token);
			}
		}
		else {
			int cur_p = Operators.getPriority(mOperator, bitwiseBeforeComparison);
			int p = Operators.getPriority(operator, bitwiseBeforeComparison);
			boolean higher_priority = mOperator == Operators.ASSIGN && operator == Operators.ASSIGN ? false : ((mOperator == Operators.OR || mOperator == Operators.AND) && operator != Operators.ELVIS ? cur_p > p : cur_p >= p);
			if (higher_priority) {
				// On doit englober l'expression actuelle
				LeekExpression new_e = newExpression();
				new_e.setParent(this);
				new_e.setExpression1(mExpression1);
				new_e.setExpression2(mExpression2);
				new_e.setOperator(mOperator, mOperatorToken);
				if (operator == Operators.TERNAIRE) {
					LeekTernaire trn = newTernaire(token);
					if (mExpression1.getNature() == EXPRESSION)
						((LeekExpression) mExpression1).setParent(trn);
					trn.addExpression(new_e);
					trn.addOperator(operator, token);
					if (mParent != null)
						mParent.replaceExpression(this, trn);
					else {
						trn.setParent(this);
						mExpression1 = trn;
						mExpression2 = null;
						mOperator = -1;
					}
				} else {
					mExpression1 = new_e;
					mExpression2 = null;
					setOperator(operator, token);
				}
			}
			else if (mExpression2.getNature() != EXPRESSION) {
				// On doit englober l'expression de droite
				if (operator == Operators.TERNAIRE) {
					LeekTernaire trn = newTernaire(token);
					trn.setParent(this);
					trn.addExpression(mExpression2);
					trn.addOperator(operator, token);
					mExpression2 = trn;
				}
				else {
					LeekExpression new_e = newExpression();
					new_e.setParent(this);
					new_e.setExpression1(mExpression2);
					new_e.setOperator(operator, token);
					mExpression2 = new_e;
				}
			} else {
				((LeekExpression) mExpression2).addOperator(operator, token);
			}
		}
	}

	@Override
	public String toString() {
		String retour = "";
		if (Operators.isUnaryPrefix(mOperator)) {
			retour += Operators.getString(mOperator);
			if (mOperator == Operators.NEW) retour += " ";
			retour += mExpression2 == null ? "null" : mExpression2.toString();
		}
		else if (Operators.isUnarySuffix(mOperator)) {
			retour += mExpression2 == null ? "null" : mExpression2.toString();
			retour += Operators.getString(mOperator);
		}
		else {
			retour += mExpression1 == null ? "null" : mExpression1.toString();
			retour += " " + Operators.getString(mOperator) + " ";
			retour += mExpression2 == null ? "null" : mExpression2.toString();
		}
		return retour + "";
	}

	@Override
	public boolean validExpression(WordCompiler compiler, MainLeekBlock mainblock) throws LeekExpressionException {
		// if (mExpression1 instanceof LeekExpression)
		// 	mExpression1 = ((LeekExpression) mExpression1).getAbstractExpression();
		// if (mExpression2 instanceof LeekExpression)
		// 	mExpression2 = ((LeekExpression) mExpression2).getAbstractExpression();
		if (mExpression1 == null || mExpression2 == null || mOperator == -1)
			throw new LeekExpressionException(this, Error.UNCOMPLETE_EXPRESSION);
		return mExpression1.validExpression(compiler, mainblock) && mExpression2.validExpression(compiler, mainblock);
	}

	@Override
	public Expression trim() {
		if (mExpression2 == null)
			return mExpression1.trim();
		// if (mOperator == Operators.REFERENCE) {
		// 	return mExpression1.trim();
		// }
		return this;
	}

	/**
	 * Vrai si une valeur de ce type est forcément une instance d'objet, ou null, au
	 * runtime : instance de classe, objet littéral, null, ou une union de ceux-là.
	 * Les tableaux, maps et sets en sont exclus — leur égalité est structurelle.
	 */
	private static boolean isObjectReference(Type type) {
		if (type instanceof ClassType || type == Type.OBJECT || type == Type.NULL) return true;
		if (type instanceof CompoundType compound) {
			for (var member : compound.getTypes()) {
				if (!isObjectReference(member)) return false;
			}
			return true;
		}
		return false;
	}

	/** Les deux opérandes sont des références d'objet : `==` se réduit à l'identité. */
	private boolean isReferenceComparison() {
		return mExpression1 != null && mExpression2 != null
			&& isObjectReference(mExpression1.getType())
			&& isObjectReference(mExpression2.getType());
	}

	/**
	 * `==` / `!=` sur deux références d'objet : comparaison d'adresse directe.
	 *
	 * equals_equals() rend exactement le même résultat — l'identité — mais par un
	 * chemin très long. Les instances de classe étendent NativeObjectLeekValue, pas
	 * ObjectLeekValue : elles ratent donc tous les tests rapides et finissent sur
	 * `LeekValueManager.getType(x) == getType(y) && eq(x, y)`, soit deux cascades de
	 * type complètes, puis celle de eq(), pour aboutir à Object.equals(). Une
	 * trentaine de instanceof et quatre appels pour une comparaison de pointeur.
	 *
	 * Le cast en Object est nécessaire : Java refuse `==` entre deux types de classe
	 * sans lien de parenté (Dog == Cat), que LeekScript accepte en rendant false.
	 */
	private void writeReferenceEquality(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis, String operator) {
		if (parenthesis) writer.addCode("(");
		writer.addCode("((Object) ");
		mExpression1.writeJavaCode(mainblock, writer, false);
		writer.addCode(") " + operator + " ");
		mExpression2.writeJavaCode(mainblock, writer, true);
		if (parenthesis) writer.addCode(")");
	}

	/** Émet un appel runtime bigint binaire `(BigIntegerValue) method(e1, e2)` (#bigint). */
	private void writeBigIntBinary(MainLeekBlock mainblock, JavaWriter writer, String method, boolean parenthesis) {
		if (parenthesis) writer.addCode("(");
		writer.addCode("(BigIntegerValue) ");
		writeAnyBinary(mainblock, writer, method);
		if (parenthesis) writer.addCode(")");
	}

	/**
	 * Type d'une opération de bits ou d'une division entière (#bigint) : big_integer si un
	 * opérande l'est, nullable compris (`m[k] | 1` sur une `Map<integer, big_integer>`) ;
	 * `integer | big_integer` si un opérande est une union d'entiers qui en contient un, la
	 * promotion se décidant au runtime ; integer sinon. Avant la v5, `any` et `integer | real |
	 * big_integer` (retour d'abs()…) restent sur 64 bits, ce qui tronque un big_integer ; en v5
	 * ils passent par la variante runtime, plus lente mais juste.
	 */
	public static Type bitResultType(Type a, Type b, int version) {
		if (a.assertNotNull() == Type.BIG_INT || b.assertNotNull() == Type.BIG_INT) return Type.BIG_INT;
		boolean promoted = version >= 5
			? LeekVariable.mayBeBigInt(a) || LeekVariable.mayBeBigInt(b)
			: isIntegerUnionWithBigInt(a) || isIntegerUnionWithBigInt(b);
		if (promoted) return Type.INT_OR_BIG_INT;
		return Type.INT;
	}

	private static boolean isIntegerUnionWithBigInt(Type type) {
		if (!(type instanceof CompoundType ct) || !ct.getTypes().contains(Type.BIG_INT)) return false;
		for (var t : ct.getTypes()) {
			if (t != Type.INT && t != Type.BIG_INT && t != Type.NULL) return false;
		}
		return true;
	}

	/** Émet `method(e1, e2)`, la variante runtime qui promeut en big_integer au besoin. */
	private void writeAnyBinary(MainLeekBlock mainblock, JavaWriter writer, String method) {
		writer.addCode(method + "(");
		mExpression1.writeJavaCode(mainblock, writer, false);
		writer.addCode(", ");
		mExpression2.writeJavaCode(mainblock, writer, false);
		writer.addCode(")");
	}

	/** Émet un appel runtime bigint unaire `(BigIntegerValue) method(e2)` (#bigint). */
	private void writeBigIntUnary(MainLeekBlock mainblock, JavaWriter writer, String method, boolean parenthesis) {
		if (parenthesis) writer.addCode("(");
		writer.addCode("(BigIntegerValue) " + method + "(");
		mExpression2.writeJavaCode(mainblock, writer, false);
		writer.addCode(")");
		if (parenthesis) writer.addCode(")");
	}

	/** v5 non strict : un calcul sur des cases de tableaux primitifs, écrit en natif (cf ZeroReads, array_*_equals) ? */
	private boolean readsPrimitiveCells(MainLeekBlock mainblock) {
		if (mainblock.getVersion() < 5 || mainblock.isStrict()) return false;
		return switch (mOperator) {
			case Operators.ADD, Operators.MINUS, Operators.MULTIPLIE -> ZeroReads.standalone(mainblock, this, type);
			case Operators.LESS, Operators.LESSEQUALS, Operators.MORE, Operators.MOREEQUALS -> ZeroReads.comparison(mainblock, mExpression1, mExpression2);
			case Operators.EQUALS, Operators.NOTEQUALS -> primitiveEqualsRead(mainblock) != null;
			default -> false;
		};
	}

	// ZeroReads.tree de cette opération, calculé une fois (chaque niveau d'un calcul le relit)
	private Type zeroTree;
	private boolean zeroTreeKnown;

	Type zeroTree(MainLeekBlock mainblock) {
		if (!zeroTreeKnown) {
			zeroTree = ZeroReads.computeTree(mainblock, this);
			zeroTreeKnown = true;
		}
		return zeroTree;
	}

	/**
	 * `a[i] == y` / `a[i] != y` lue par array_*_equals (cf LeekArrayAccess.equalsPrimitiveV4) : la case.
	 * Le helper lit la case après avoir évalué y, et, la case à droite, évalue le tableau et l'indice avant
	 * y : y doit être une lecture sans effet, et à droite le tableau et l'indice aussi.
	 */
	private LeekArrayAccess primitiveEqualsRead(MainLeekBlock mainblock) {
		if (mExpression1.trim() instanceof LeekArrayAccess access && access.equalsPrimitiveV4(mainblock, mExpression2)
			&& ConstantFolder.isSilentRead(mExpression2, mainblock.getWordCompiler().getCurrentClass())) return access;
		var fromClass = mainblock.getWordCompiler().getCurrentClass();
		if (mExpression2.trim() instanceof LeekArrayAccess access && access.equalsPrimitiveV4(mainblock, mExpression1)
			&& ConstantFolder.isSilentRead(mExpression1, fromClass)
			&& ConstantFolder.isSilentRead(access.getTabular(), fromClass) && ConstantFolder.isSilentRead(access.getCase(), fromClass)) return access;
		return null;
	}

	/** L'autre opérande de primitiveEqualsRead. */
	private Expression primitiveEqualsOther(LeekArrayAccess access) {
		return access == mExpression1.trim() ? mExpression2 : mExpression1;
	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {

		if (readsPrimitiveCells(mainblock)) {
			switch (mOperator) {
				case Operators.ADD, Operators.MINUS, Operators.MULTIPLIE -> ZeroReads.write(mainblock, writer, this);
				case Operators.EQUALS, Operators.NOTEQUALS -> {
					var access = primitiveEqualsRead(mainblock);
					if (mOperator == Operators.NOTEQUALS) writer.addCode("!");
					access.writePrimitiveEquals(mainblock, writer, primitiveEqualsOther(access));
				}
				default -> {
					if (parenthesis) writer.addCode("(");
					ZeroReads.write(mainblock, writer, mExpression1);
					writer.addCode(" " + Operators.getString(mOperator) + " ");
					ZeroReads.write(mainblock, writer, mExpression2);
					if (parenthesis) writer.addCode(")");
				}
			}
			return;
		}

		// Retourner le code java de l'expression... plein de cas :)
		switch (mOperator) {

		// Les classiques
		case Operators.ADD: // Addition (on commence facile)
			if (mExpression1.getType().isPrimitiveNumber() && mExpression2.getType().isPrimitiveNumber()) {
				if (parenthesis) writer.addCode("(");
				writer.compileTyped(mainblock, mExpression1, !(mExpression1 instanceof LeekExpression));
				writer.addCode(" + ");
				writer.compileTyped(mainblock, mExpression2, !(mExpression2 instanceof LeekExpression));
				if (parenthesis) writer.addCode(")");
			} else if (mExpression1.getType() == Type.STRING || mExpression2.getType() == Type.STRING) {
				if (parenthesis) writer.addCode("(");
				writer.addCode("(String) add(");
				mExpression1.writeJavaCode(mainblock, writer, false);
				writer.addCode(", ");
				mExpression2.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
				if (parenthesis) writer.addCode(")");
			} else {
				if (parenthesis) writer.addCode("(");
				if (type.isPrimitive()) {
					writer.addCode("(" + type.getJavaPrimitiveName(mainblock.getVersion()) + ") ");
				}
				writer.addCode("(" + type.getJavaPrimitiveName(mainblock.getVersion()) + ") add(");
				mExpression1.writeJavaCode(mainblock, writer, false);
				writer.addCode(", ");
				mExpression2.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
				if (parenthesis) writer.addCode(")");
			}
			return;
		case Operators.MINUS: // Soustraction
			if (mExpression1.getType().isPrimitiveNumber() && mExpression2.getType().isPrimitiveNumber()) {
				if (parenthesis) writer.addCode("(");
				writer.compileTyped(mainblock, mExpression1, !(mExpression1 instanceof LeekExpression));
				writer.addCode(" - ");
				writer.compileTyped(mainblock, mExpression2, !(mExpression2 instanceof LeekExpression));
				if (parenthesis) writer.addCode(")");
			} else if (mExpression1.getType() == Type.NULL && mExpression2.getType() == Type.NULL) {
				writer.addCode("0l");
			} else {
				if (parenthesis) writer.addCode("(");
				if (type.isPrimitive()) {
					writer.addCode("(" + type.getJavaPrimitiveName(mainblock.getVersion()) + ") ");
				}
				writer.addCode("(" + type.getJavaName(mainblock.getVersion()) + ") sub(");
				mExpression1.writeJavaCode(mainblock, writer, false);
				writer.addCode(", ");
				mExpression2.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
				if (parenthesis) writer.addCode(")");
			}
			return;
		case Operators.MULTIPLIE: // Multiplication
			if (mExpression1.getType().isPrimitiveNumber() && mExpression2.getType().isPrimitiveNumber()) {
				if (parenthesis) writer.addCode("(");
				writer.compileTyped(mainblock, mExpression1, !(mExpression1 instanceof LeekExpression));
				writer.addCode(" * ");
				writer.compileTyped(mainblock, mExpression2, !(mExpression2 instanceof LeekExpression));
				if (parenthesis) writer.addCode(")");
			} else {
				if (parenthesis) writer.addCode("(");
				if (type.isPrimitive()) {
					writer.addCode("(" + type.getJavaPrimitiveName(mainblock.getVersion()) + ") ");
				}
				writer.addCode("(" + type.getJavaName(mainblock.getVersion()) + ") mul(");
				mExpression1.writeJavaCode(mainblock, writer, false);
				writer.addCode(", ");
				mExpression2.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
				if (parenthesis) writer.addCode(")");
			}
			return;
		case Operators.MODULUS:// Modulo
			if (mExpression1.getType().isPrimitiveNumber() && mExpression2.getType().isPrimitiveNumber()) {
				if (parenthesis) writer.addCode("(");
				writer.compileTyped(mainblock, mExpression1, !(mExpression1 instanceof LeekExpression));
				writer.addCode(" % ");
				writer.compileTyped(mainblock, mExpression2, !(mExpression2 instanceof LeekExpression));
				if (parenthesis) writer.addCode(")");
			} else {
				if (parenthesis) writer.addCode("(");
				if (type.isPrimitive()) {
					writer.addCode("(" + type.getJavaPrimitiveName(mainblock.getVersion()) + ") ");
				}
				writer.addCode("(" + type.getJavaName(mainblock.getVersion()) + ") mod(");
				mExpression1.writeJavaCode(mainblock, writer, false);
				writer.addCode(", ");
				mExpression2.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
				if (parenthesis) writer.addCode(")");
			}
			return;
		case Operators.DIVIDE:// Division
			// Division by zero is not handled
			// if (mExpression1.getType().isNumber() && mExpression2.getType().isNumber()) {
			// 	mExpression1.writeJavaCode(mainblock, writer);
			// 	writer.addCode(" / ");
			// 	mExpression2.writeJavaCode(mainblock, writer);
			// } else {
				if (mainblock.getVersion() >= 2 && dividesPrimitives()) {
					// Deux nombres primitifs : la division Java, sans div(Object, Object) qui les emballerait
					writer.addCode("(");
					writer.compileConvert(mainblock, 0, mExpression1, Type.REAL, true);
					writer.addCode(" / ");
					writer.compileConvert(mainblock, 0, mExpression2, Type.REAL, true);
					writer.addCode(")");
					return;
				}
				if (parenthesis) writer.addCode("(");
				if (mainblock.getVersion() == 1) {
					writer.addCode("(" + type.getJavaName(mainblock.getVersion()) + ") div_v1(");
				} else {
					if (type.isPrimitive()) {
						writer.addCode("(" + type.getJavaPrimitiveName(mainblock.getVersion()) + ") ");
					}
					writer.addCode("(" + type.getJavaPrimitiveName(mainblock.getVersion()) + ") div(");
				}
				mExpression1.writeJavaCode(mainblock, writer, false);
				writer.addCode(", ");
				writer.compileLoad(mainblock, mExpression2, false);
				// mExpression2.writeJavaCode(mainblock, writer);
				writer.addCode(")");
				if (parenthesis) writer.addCode(")");
			// }
			return;
		case Operators.INTEGER_DIVISION: // Division entière
			if (type == Type.BIG_INT) { writeBigIntBinary(mainblock, writer, "bigIntdiv", parenthesis); return; }
			if (type instanceof CompoundType) { writeAnyBinary(mainblock, writer, "intdivAny"); return; }
			if (parenthesis) writer.addCode("(");
			writer.getInt(mainblock, mExpression1, !(mExpression1 instanceof LeekExpression));
			writer.addCode(" / ");
			writer.getInt(mainblock, mExpression2, !(mExpression2 instanceof LeekExpression));
			if (parenthesis) writer.addCode(")");
			return;
		case Operators.POWER: // Puissance
			if (mExpression1.getType() == Type.NULL && mExpression2.getType() == Type.NULL) {
				writer.addCode("1l");
			} else if (mExpression1.getType() == Type.NULL && mExpression2.getType().isNumber()) {
				writer.addCode("pow(0l, ");
				mExpression2.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			} else {
				if (parenthesis) writer.addCode("(");
				writer.addCode("(" + type.getJavaName(mainblock.getVersion()) + ") pow(");
				mExpression1.writeJavaCode(mainblock, writer, false);
				writer.addCode(", ");
				mExpression2.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
				if (parenthesis) writer.addCode(")");
			}
			return;
			// Les binaires
		case Operators.BITAND:
			if (type == Type.BIG_INT) { writeBigIntBinary(mainblock, writer, "bigAnd", parenthesis); return; }
			if (type instanceof CompoundType) { writeAnyBinary(mainblock, writer, "bandAny"); return; }
			if (parenthesis) writer.addCode("(");
			writer.getInt(mainblock, mExpression1, !(mExpression1 instanceof LeekExpression));
			writer.addCode(" & ");
			writer.getInt(mainblock, mExpression2, !(mExpression2 instanceof LeekExpression));
			if (parenthesis) writer.addCode(")");
			return;
		case Operators.BITOR:
			if (type == Type.BIG_INT) { writeBigIntBinary(mainblock, writer, "bigOr", parenthesis); return; }
			if (type instanceof CompoundType) { writeAnyBinary(mainblock, writer, "borAny"); return; }
			if (parenthesis) writer.addCode("(");
			writer.getInt(mainblock, mExpression1, !(mExpression1 instanceof LeekExpression));
			writer.addCode(" | ");
			writer.getInt(mainblock, mExpression2, !(mExpression2 instanceof LeekExpression));
			if (parenthesis) writer.addCode(")");
			return;
		case Operators.BITXOR:
			if (type == Type.BIG_INT) { writeBigIntBinary(mainblock, writer, "bigXor", parenthesis); return; }
			if (type instanceof CompoundType) { writeAnyBinary(mainblock, writer, "bxorAny"); return; }
			if (parenthesis) writer.addCode("(");
			writer.getInt(mainblock, mExpression1, !(mExpression1 instanceof LeekExpression));
			writer.addCode(" ^ ");
			writer.getInt(mainblock, mExpression2, !(mExpression2 instanceof LeekExpression));
			if (parenthesis) writer.addCode(")");
			return;
		case Operators.SHIFT_LEFT:
			if (type == Type.BIG_INT) { writeBigIntBinary(mainblock, writer, "bigShl", parenthesis); return; }
			if (type instanceof CompoundType) { writeAnyBinary(mainblock, writer, "shlAny"); return; }
			if (parenthesis) writer.addCode("(");
			writer.getInt(mainblock, mExpression1, !(mExpression1 instanceof LeekExpression));
			writer.addCode(" << ");
			writer.getInt(mainblock, mExpression2, !(mExpression2 instanceof LeekExpression));
			if (parenthesis) writer.addCode(")");
			return;
		case Operators.SHIFT_RIGHT:
			if (type == Type.BIG_INT) { writeBigIntBinary(mainblock, writer, "bigShr", parenthesis); return; }
			if (type instanceof CompoundType) { writeAnyBinary(mainblock, writer, "shrAny"); return; }
			if (parenthesis) writer.addCode("(");
			writer.getInt(mainblock, mExpression1, !(mExpression1 instanceof LeekExpression));
			writer.addCode(" >> ");
			writer.getInt(mainblock, mExpression2, !(mExpression2 instanceof LeekExpression));
			if (parenthesis) writer.addCode(")");
			return;
		case Operators.SHIFT_UNSIGNED_RIGHT:
			if (type == Type.BIG_INT) { writeBigIntBinary(mainblock, writer, "bigShr", parenthesis); return; }
			if (type instanceof CompoundType) { writeAnyBinary(mainblock, writer, "ushrAny"); return; }
			if (parenthesis) writer.addCode("(");
			writer.getInt(mainblock, mExpression1, !(mExpression1 instanceof LeekExpression));
			writer.addCode(" >>> ");
			writer.getInt(mainblock, mExpression2, !(mExpression2 instanceof LeekExpression));
			if (parenthesis) writer.addCode(")");
			return;

		// Les logiques
		case Operators.EQUALS_EQUALS:
			if (mExpression2 instanceof LeekNull) {
				if (mExpression1.getType() == Type.BOOL || mExpression1.getType().isNumber()) {
					writer.addCode("false");
				} else {
					mExpression1.writeJavaCode(mainblock, writer, true);
					writer.addCode(" == null");
				}
			} else if (isReferenceComparison()) {
				writeReferenceEquality(mainblock, writer, parenthesis, "==");
			} else {
				writer.addCode("equals_equals(");
				mExpression1.writeJavaCode(mainblock, writer, false);
				writer.addCode(", ");
				mExpression2.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			}
			return;
		case Operators.NOT_EQUALS_EQUALS:
			if (isReferenceComparison()) {
				writeReferenceEquality(mainblock, writer, parenthesis, "!=");
				return;
			}
			writer.addCode("notequals_equals(");
			mExpression1.writeJavaCode(mainblock, writer, false);
			writer.addCode(", ");
			mExpression2.writeJavaCode(mainblock, writer, false);
			writer.addCode(")");
			return;
		case Operators.EQUALS:
			// Deux références d'objet : identité dans toutes les versions, que `==`
			// soit l'égalité stricte (v4+) ou l'égalité lâche eq() (v3 et avant).
			if (isReferenceComparison()) {
				writeReferenceEquality(mainblock, writer, parenthesis, "==");
				return;
			}
			if (mainblock.getWordCompiler().getVersion() >= 4) {
				// Deux Long (variables en Box) : le `==` de Java comparerait les références, ils passent
				// par equals_equals comme deux valeurs any
				if (mExpression1.getType() == Type.INT && mExpression2.getType() == Type.INT && !(mExpression1.hasBoxedJavaResult() && mExpression2.hasBoxedJavaResult())) {
					if (parenthesis) writer.addCode("(");
					boolean raw = comparesRawReferences(mainblock);
					if (raw) mExpression1.writeJavaCode(mainblock, writer, true); else writer.getInt(mainblock, mExpression1, true);
					writer.addCode(" == ");
					if (raw) mExpression2.writeJavaCode(mainblock, writer, true); else writer.getInt(mainblock, mExpression2, true);
					if (parenthesis) writer.addCode(")");
				} else {
					writer.addCode("equals_equals(");
					mExpression1.writeJavaCode(mainblock, writer, false);
					writer.addCode(", ");
					mExpression2.writeJavaCode(mainblock, writer, false);
					writer.addCode(")");
				}
			} else {
				writer.addCode("eq(");
				mExpression1.writeJavaCode(mainblock, writer, false);
				writer.addCode(", ");
				mExpression2.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			}
			return;
		case Operators.MORE:
			if (mExpression1.getType().isPrimitiveNumber() && mExpression2.getType().isPrimitiveNumber()) {
				if (parenthesis) writer.addCode("(");
				writer.compileTyped(mainblock, mExpression1, true);
				writer.addCode(" > ");
				writer.compileTyped(mainblock, mExpression2, true);
				if (parenthesis) writer.addCode(")");
			} else {
				writer.addCode("more(");
				mExpression1.writeJavaCode(mainblock, writer,false);
				writer.addCode(", ");
				mExpression2.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			}
			return;
		case Operators.LESS:
			if (mExpression1.getType().isPrimitiveNumber() && mExpression2.getType().isPrimitiveNumber()) {
				if (parenthesis) writer.addCode("(");
				writer.compileTyped(mainblock, mExpression1, true);
				writer.addCode(" < ");
				writer.compileTyped(mainblock, mExpression2, true);
				if (parenthesis) writer.addCode(")");
			} else {
				writer.addCode("less(");
				mExpression1.writeJavaCode(mainblock, writer, false);
				writer.addCode(", ");
				mExpression2.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			}
			return;
		case Operators.MOREEQUALS:
			if (mExpression1.getType().isPrimitiveNumber() && mExpression2.getType().isPrimitiveNumber()) {
				if (parenthesis) writer.addCode("(");
				writer.compileTyped(mainblock, mExpression1, true);
				writer.addCode(" >= ");
				writer.compileTyped(mainblock, mExpression2, true);
				if (parenthesis) writer.addCode(")");
			} else {
				writer.addCode("moreequals(");
				mExpression1.writeJavaCode(mainblock, writer, false);
				writer.addCode(", ");
				mExpression2.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			}
			return;
		case Operators.LESSEQUALS:
			if (mExpression1.getType().isPrimitiveNumber() && mExpression2.getType().isPrimitiveNumber()) {
				if (parenthesis) writer.addCode("(");
				writer.compileTyped(mainblock, mExpression1, true);
				writer.addCode(" <= ");
				writer.compileTyped(mainblock, mExpression2, true);
				if (parenthesis) writer.addCode(")");
			} else {
				writer.addCode("lessequals(");
				mExpression1.writeJavaCode(mainblock, writer, false);
				writer.addCode(", ");
				mExpression2.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			}
			return;
		case Operators.NOTEQUALS:
			if (isReferenceComparison()) {
				writeReferenceEquality(mainblock, writer, parenthesis, "!=");
				return;
			}
			if (mainblock.getWordCompiler().getVersion() >= 4) {
				writer.addCode("notequals_equals(");
				mExpression1.writeJavaCode(mainblock, writer, false);
				writer.addCode(", ");
				mExpression2.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			} else {
				writer.addCode("neq(");
				mExpression1.writeJavaCode(mainblock, writer, false);
				writer.addCode(", ");
				mExpression2.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			}
			return;
		case Operators.AND:
			if (parenthesis) writer.addCode("(");
			if (writer.isOperationsEnabled()) {
				writer.addCode("ops(");
			}
			writer.getBoolean(mainblock, mExpression1, !writer.isOperationsEnabled());
			if (writer.isOperationsEnabled()) {
				writer.addCode(", " + (mExpression1.operations + 1) + ")");
			}
			writer.addCode(" && ");
			if (writer.isOperationsEnabled() && mExpression2.operations > 0) {
				writer.addCode("ops(");
			}
			writer.getBoolean(mainblock, mExpression2, !writer.isOperationsEnabled());
			if (writer.isOperationsEnabled() && mExpression2.operations > 0) {
				writer.addCode(", " + mExpression2.operations + ")");
			}
			if (parenthesis) writer.addCode(")");
			return;
		case Operators.OR:
			if (parenthesis) writer.addCode("(");
			if (writer.isOperationsEnabled()) {
				writer.addCode("ops(");
			}
			writer.getBoolean(mainblock, mExpression1, !writer.isOperationsEnabled());
			if (writer.isOperationsEnabled()) {
				writer.addCode(", " + (mExpression1.operations + 1) + ")");
			}
			writer.addCode(" || ");
			if (writer.isOperationsEnabled() && mExpression2.operations > 0) {
				writer.addCode("ops(");
			}
			writer.getBoolean(mainblock, mExpression2, !writer.isOperationsEnabled());
			if (writer.isOperationsEnabled() && mExpression2.operations > 0) {
				writer.addCode(", " + mExpression2.operations + ")");
			}
			if (parenthesis) writer.addCode(")");
			return;
		case Operators.COALESCE:
			// a ?? b  ==  (a != null) ? a : b
			if (!mExpression1.getType().canBeNull()) {
				// a can never be null, so just return a
				if (parenthesis) writer.addCode("(");
				mExpression1.writeJavaCode(mainblock, writer, !(mExpression1 instanceof LeekExpression));
				if (parenthesis) writer.addCode(")");
				return;
			}
			if (parenthesis) writer.addCode("(");
			writer.compileLoad(mainblock, mExpression1, true);
			var left = coalesceLeft();
			if (left instanceof CoalesceValue) {
				// `a` peut avoir un effet de bord : évalué une seule fois, sa valeur est liée par le
				// motif (faux sur null) puis reprise dans la branche
				writer.addCode(" instanceof Object " + CoalesceValue.NAME + " ? ");
			} else {
				writer.addCode(" != null ? ");
			}
			// Comme le ternaire (LeekTernaire), on convertit les deux branches vers le
			// type résultant. Sinon une branche typée Object (ex. accès optionnel `?.`
			// -> callObjectAccessNullSafe / getFieldNullSafe, émis sans cast) casse le
			// javac quand le `??` doit produire un primitif : `... ? Object : 0l`
			// -> « Object cannot be converted to long » (#11231144).
			writer.compileConvert(mainblock, ARRAY, left, type, true);
			writer.addCode(" : ");
			writer.compileConvert(mainblock, ARRAY, mExpression2, type, true);
			if (parenthesis) writer.addCode(")");
			return;
		case Operators.ELVIS:
			writeElvis(mainblock, writer, parenthesis);
			return;
		case Operators.XOR:
			writer.addCode("xor(");
			writer.getBoolean(mainblock, mExpression1, false);
			writer.addCode(", ");
			writer.getBoolean(mainblock, mExpression2, false);
			writer.addCode(")");
			return;

			// Les unaires préfixés (!)
		case Operators.NOT:
			writer.addCode("!");
			writer.getBoolean(mainblock, mExpression2, true);
			return;
		case Operators.BITNOT:
			if (type == Type.BIG_INT) { writeBigIntUnary(mainblock, writer, "bigNot", parenthesis); return; }
			writer.addCode(type instanceof CompoundType ? "bnotAny(" : "bnot(");
			mExpression2.writeJavaCode(mainblock, writer, false);
			writer.addCode(")");
			return;
		case Operators.UNARY_MINUS:
			if (mExpression2.getType().isPrimitiveNumber()) {
				if (parenthesis) writer.addCode("(");
				writer.addCode("-");
				writer.compileTyped(mainblock, mExpression2, true);
				if (parenthesis) writer.addCode(")");
			} else {
				// big_integer : caster le résultat (minus retourne Number) pour
				// satisfaire un contexte Java typé BigIntegerValue (#bigint)
				if (type == Type.BIG_INT) writer.addCode("(BigIntegerValue) ");
				writer.addCode("minus(");
				mExpression2.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			}
			return;
		case Operators.NEW:
			if (mExpression2 instanceof LeekVariable) {
				if (mainblock.getWordCompiler().getVersion() >= 3 && ((LeekVariable) mExpression2).toString().equals("Array")) {
					// Aligné sur les littéraux et AI.newArray() : v4+ = ArrayLeekValue (dense),
					// v3 = LegacyArrayLeekValue (associatif). Les branches étaient inversées.
					if (mainblock.getWordCompiler().getVersion() >= 4) {
						writer.addCode("new ArrayLeekValue(" + writer.getAIThis() + ")");
					} else {
						writer.addCode("new LegacyArrayLeekValue(" + writer.getAIThis() + ")");
					}
				} else if (mainblock.getWordCompiler().getVersion() >= 4 && ((LeekVariable) mExpression2).toString().equals("Map")) {
					writer.addCode("new MapLeekValue(" + writer.getAIThis() + ")");
				} else {
					writer.addCode("execute(");
					mExpression2.writeJavaCode(mainblock, writer, false);
					writer.addCode(")");
				}
			} else {
				mExpression2.writeJavaCode(mainblock, writer, parenthesis);
			}
			return;
			// Les unaires suffixés (++, --), Il a été vérifié au préalable
			// qu'on avait bien une L-Value
		case Operators.INCREMENT:
			mExpression2.compileIncrement(mainblock, writer, parenthesis);
			return;
		case Operators.DECREMENT:
			mExpression2.compileDecrement(mainblock, writer, parenthesis);
			return;
		case Operators.PRE_INCREMENT:
			mExpression2.compilePreIncrement(mainblock, writer, parenthesis);
			return;
		case Operators.PRE_DECREMENT:
			mExpression2.compilePreDecrement(mainblock, writer, parenthesis);
			return;

			// Les assignations
		case Operators.ASSIGN:
			// Assign without clone for LS 2 or reference
			if (mainblock.getVersion() >= 2) {
				mExpression1.compileSet(mainblock, writer, mExpression2, parenthesis);
			} else if (mExpression2 instanceof LeekExpression && ((LeekExpression) mExpression2).getOperator() == Operators.REFERENCE) {
				mExpression1.compileSet(mainblock, writer, ((LeekExpression) mExpression2).mExpression2, parenthesis);
			} else {
				mExpression1.compileSetCopy(mainblock, writer, mExpression2, parenthesis);
			}
			return;
		case Operators.COALESCE_ASSIGN:
			mExpression1.compileCoalesceEq(mainblock, writer, mExpression2, parenthesis);
			return;
		case Operators.ADDASSIGN: {
			// v5 : `a += x` sur un Array ou un Set d'élément non nullable refuse null comme push
			var target = mExpression1.getType();
			var value = mExpression2;
			if ((target instanceof ArrayType || target instanceof SetType) && JavaWriter.checksNullElement(mainblock, target.element(), value)) {
				value = new NonNullElement(value, target.element());
			}
			mExpression1.compileAddEq(mainblock, writer, value, type, parenthesis);
			return;
		}
		case Operators.MINUSASSIGN:
			mExpression1.compileSubEq(mainblock, writer, mExpression2, parenthesis);
			return;
		case Operators.MODULUSASSIGN:
			mExpression1.compileModEq(mainblock, writer, mExpression2, parenthesis);
			return;
		case Operators.DIVIDEASSIGN:
			mExpression1.compileDivEq(mainblock, writer, mExpression2, parenthesis);
			return;
		case Operators.INTEGER_DIVISION_EQ:
			mExpression1.compileIntDivEq(mainblock, writer, mExpression2, parenthesis);
			return;
		case Operators.MULTIPLIEASSIGN:
			mExpression1.compileMulEq(mainblock, writer, mExpression2, type, parenthesis);
			return;
		case Operators.POWERASSIGN:
			mExpression1.compilePowEq(mainblock, writer, mExpression2, type, parenthesis);
			return;
		case Operators.BITXOR_ASSIGN:
			mExpression1.compileBitXorEq(mainblock, writer, mExpression2, parenthesis);
			return;
		case Operators.BITAND_ASSIGN:
			mExpression1.compileBitAndEq(mainblock, writer, mExpression2, parenthesis);
			return;
		case Operators.BITOR_ASSIGN:
			mExpression1.compileBitOrEq(mainblock, writer, mExpression2, parenthesis);
			return;
		case Operators.SHIFT_LEFT_ASSIGN:
			mExpression1.compileShiftLeftEq(mainblock, writer, mExpression2, parenthesis);
			return;
		case Operators.SHIFT_RIGHT_ASSIGN:
			mExpression1.compileShiftRightEq(mainblock, writer, mExpression2, parenthesis);
			return;
		case Operators.SHIFT_UNSIGNED_RIGHT_ASSIGN:
			mExpression1.compileShiftUnsignedRightEq(mainblock, writer, mExpression2, parenthesis);
			return;
		case Operators.REFERENCE:
			// writer.addCode("new ReferenceLeekValue(" + writer.getAIThis() + ", ");
			mExpression2.writeJavaCode(mainblock, writer, parenthesis);
			// writer.addCode(")");
			return;
		case Operators.INSTANCEOF:
			writer.addCode("instanceOf(");
			mExpression1.writeJavaCode(mainblock, writer, false);
			writer.addCode(", ");
			mExpression2.writeJavaCode(mainblock, writer, false);
			writer.addCode(")");
			return;
		case Operators.AS:
			// Always emit the cast in Java — narrowing may have made types match
			// during analysis, but the generated Java code still needs the cast
			if (asConverts()) {
				// For primitive types, use compileConvert which handles
				// boxed-to-primitive conversions (e.g., Double → long)
				writer.compileConvert(mainblock, AI.CAST_INDEX, mExpression1, type, parenthesis);
			} else if (mExpression2 instanceof LeekType) {
				// For class types, always emit explicit cast — narrowing can make
				// compileConvert think the cast is unnecessary when it's not
				if (parenthesis) writer.addCode("(");
				writer.addCode("(");
				mExpression2.writeJavaCode(mainblock, writer, false);
				writer.addCode(") ");
				mExpression1.writeJavaCode(mainblock, writer, true);
				if (parenthesis) writer.addCode(")");
			}
			return;
		case Operators.IN:
			writer.addCode("operatorIn(");
			mExpression2.writeJavaCode(mainblock, writer, false);
			writer.addCode(", ");
			mExpression1.writeJavaCode(mainblock, writer, false);
			writer.addCode(")");
			return;
		case Operators.NOT_IN:
			writer.addCode("!operatorIn(");
			mExpression2.writeJavaCode(mainblock, writer, false);
			writer.addCode(", ");
			mExpression1.writeJavaCode(mainblock, writer, false);
			writer.addCode(")");
			return;
		case Operators.NON_NULL_ASSERTION:
			writer.compileConvert(mainblock, 0, mExpression2, type, parenthesis);
			return;
		}
		return;
	}

	/** Une affectation ou un incrément : l'expression écrit une variable. */
	public boolean isAssignment() {
		return Operators.isAssign(mOperator) || Operators.isIncrement(mOperator);
	}

	/**
	 * Comptage par groupe (cf OpsGroups) : les opérateurs que toBytecode écrit en Java natif sur des
	 * primitifs muets, et l'écriture d'une locale primitive (ou any, en v4+, d'une valeur muette).
	 */
	@Override
	public boolean isSilent(MainLeekBlock mainblock) {
		int v = mainblock.getVersion();
		switch (mOperator) {
			case Operators.ADD, Operators.MINUS, Operators.MULTIPLIE, Operators.LESS, Operators.MORE, Operators.LESSEQUALS, Operators.MOREEQUALS:
				return isSilentNumber(mainblock, mExpression1) && isSilentNumber(mainblock, mExpression2);
			case Operators.MODULUS:
				// Modulo entier : ArithmeticException sur 0, sauf diviseur constant non nul
				return isSilentNumber(mainblock, mExpression1) && isSilentNumber(mainblock, mExpression2)
					&& (mExpression1.getType() == Type.REAL || mExpression2.getType() == Type.REAL || mExpression2.trim() instanceof LeekNumber n && n.getType() == Type.INT && n.getLongValue() != 0);
			case Operators.EQUALS:
				return v >= 4 && mExpression1.getType() == Type.INT && mExpression2.getType() == Type.INT
					&& isSilentPrimitive(mainblock, mExpression1) && isSilentPrimitive(mainblock, mExpression2);
			case Operators.NOT:
				return mExpression2.getType() == Type.BOOL && isSilentPrimitive(mainblock, mExpression2);
			case Operators.UNARY_MINUS:
				return isSilentNumber(mainblock, mExpression2);
			case Operators.INCREMENT, Operators.DECREMENT, Operators.PRE_INCREMENT, Operators.PRE_DECREMENT:
				return mExpression2.trim() instanceof LeekVariable variable && variable.getType().isPrimitiveNumber() && variable.silentStoreType(v) == variable.getType();
			case Operators.ADDASSIGN, Operators.MINUSASSIGN, Operators.MULTIPLIEASSIGN:
				return mExpression1.trim() instanceof LeekVariable variable && variable.getType().isPrimitiveNumber() && variable.silentStoreType(v) == variable.getType()
					&& isSilentNumber(mainblock, mExpression2) && (variable.getType() == Type.REAL || mExpression2.getType() == Type.INT);
			case Operators.ASSIGN: {
				if (!(mExpression1.trim() instanceof LeekVariable variable)) return false;
				var target = variable.silentStoreType(v);
				if (target == null) return false;
				if (target == Type.ANY) return v >= 4 && isSilentValue(mainblock, mExpression2);
				var value = mExpression2.getType();
				if (target != Type.INT && target != Type.REAL && target != Type.BOOL) return false;
				return isSilentPrimitive(mainblock, mExpression2) && (value == target || target == Type.REAL && value == Type.INT);
			}
			default:
				return false;
		}
	}

	private static boolean isSilentNumber(MainLeekBlock mainblock, Expression e) {
		return e.getType().isPrimitiveNumber() && isSilentPrimitive(mainblock, e);
	}

	// ---- Backend bytecode : le Java de writeJavaCode, en JExpr ----

	@Override
	public JExpr toBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		var v = mainblock.getVersion();
		if (readsPrimitiveCells(mainblock)) {
			return switch (mOperator) {
				case Operators.ADD, Operators.MINUS, Operators.MULTIPLIE -> ZeroReads.bytecode(mainblock, writer, this);
				case Operators.EQUALS, Operators.NOTEQUALS -> {
					var access = primitiveEqualsRead(mainblock);
					var call = access.primitiveEquals(mainblock, writer, primitiveEqualsOther(access));
					yield mOperator == Operators.NOTEQUALS ? new JExpr.Unary("!", call) : call;
				}
				default -> new JExpr.Binary(Operators.getString(mOperator), ZeroReads.bytecode(mainblock, writer, mExpression1), ZeroReads.bytecode(mainblock, writer, mExpression2));
			};
		}
		switch (mOperator) {
		case Operators.ADD:
			if (mExpression1.getType().isPrimitiveNumber() && mExpression2.getType().isPrimitiveNumber()) {
				return new JExpr.Binary("+", writer.compileTyped(mainblock, mExpression1), writer.compileTyped(mainblock, mExpression2));
			} else if (mExpression1.getType() == Type.STRING || mExpression2.getType() == Type.STRING) {
				return new JExpr.Cast(String.class, bytecodeCall(mainblock, writer, "add"));
			} else {
				JExpr e = new JExpr.Cast(writer.primitiveClass(type), bytecodeCall(mainblock, writer, "add"));
				if (type.isPrimitive()) e = new JExpr.Cast(writer.primitiveClass(type), e);
				return e;
			}
		case Operators.MINUS:
			if (mExpression1.getType().isPrimitiveNumber() && mExpression2.getType().isPrimitiveNumber()) {
				return new JExpr.Binary("-", writer.compileTyped(mainblock, mExpression1), writer.compileTyped(mainblock, mExpression2));
			} else if (mExpression1.getType() == Type.NULL && mExpression2.getType() == Type.NULL) {
				return JExpr.of(0l);
			}
			return bytecodeCastedCall(mainblock, writer, "sub");
		case Operators.MULTIPLIE:
			if (mExpression1.getType().isPrimitiveNumber() && mExpression2.getType().isPrimitiveNumber()) {
				return new JExpr.Binary("*", writer.compileTyped(mainblock, mExpression1), writer.compileTyped(mainblock, mExpression2));
			}
			return bytecodeCastedCall(mainblock, writer, "mul");
		case Operators.MODULUS:
			if (mExpression1.getType().isPrimitiveNumber() && mExpression2.getType().isPrimitiveNumber()) {
				return new JExpr.Binary("%", writer.compileTyped(mainblock, mExpression1), writer.compileTyped(mainblock, mExpression2));
			}
			return bytecodeCastedCall(mainblock, writer, "mod");
		case Operators.DIVIDE: {
			if (v >= 2 && dividesPrimitives()) return new JExpr.Binary("/", writer.compileConvert(mainblock, 0, mExpression1, Type.REAL), writer.compileConvert(mainblock, 0, mExpression2, Type.REAL));
			var call = JExpr.call(v == 1 ? "div_v1" : "div", writer.expr(mainblock, mExpression1), writer.compileLoad(mainblock, mExpression2));
			if (v == 1) return new JExpr.Cast(writer.javaClass(type), call);
			JExpr e = new JExpr.Cast(writer.primitiveClass(type), call);
			if (type.isPrimitive()) e = new JExpr.Cast(writer.primitiveClass(type), e);
			return e;
		}
		case Operators.INTEGER_DIVISION:
			return bytecodeIntBinary(mainblock, writer, "/", "bigIntdiv", "intdivAny");
		case Operators.POWER:
			if (mExpression1.getType() == Type.NULL && mExpression2.getType() == Type.NULL) return JExpr.of(1l);
			if (mExpression1.getType() == Type.NULL && mExpression2.getType().isNumber()) return JExpr.call("pow", JExpr.of(0l), writer.expr(mainblock, mExpression2));
			return new JExpr.Cast(writer.javaClass(type), bytecodeCall(mainblock, writer, "pow"));
		case Operators.BITAND: return bytecodeIntBinary(mainblock, writer, "&", "bigAnd", "bandAny");
		case Operators.BITOR: return bytecodeIntBinary(mainblock, writer, "|", "bigOr", "borAny");
		case Operators.BITXOR: return bytecodeIntBinary(mainblock, writer, "^", "bigXor", "bxorAny");
		case Operators.SHIFT_LEFT: return bytecodeIntBinary(mainblock, writer, "<<", "bigShl", "shlAny");
		case Operators.SHIFT_RIGHT: return bytecodeIntBinary(mainblock, writer, ">>", "bigShr", "shrAny");
		// (le Java écrit bigShr pour `>>>` d'un big_integer)
		case Operators.SHIFT_UNSIGNED_RIGHT: return bytecodeIntBinary(mainblock, writer, ">>>", "bigShr", "ushrAny");
		case Operators.EQUALS_EQUALS:
			if (mExpression2 instanceof LeekNull) {
				if (mExpression1.getType() == Type.BOOL || mExpression1.getType().isNumber()) return JExpr.of(false);
				return new JExpr.Binary("==", writer.expr(mainblock, mExpression1), JExpr.nul());
			}
			if (isReferenceComparison()) return bytecodeReferenceEquality(mainblock, writer, "==");
			return bytecodeCall(mainblock, writer, "equals_equals");
		case Operators.NOT_EQUALS_EQUALS:
			if (isReferenceComparison()) return bytecodeReferenceEquality(mainblock, writer, "!=");
			return bytecodeCall(mainblock, writer, "notequals_equals");
		case Operators.EQUALS:
			if (isReferenceComparison()) return bytecodeReferenceEquality(mainblock, writer, "==");
			if (mainblock.getWordCompiler().getVersion() >= 4) {
				if (mExpression1.getType() == Type.INT && mExpression2.getType() == Type.INT && !(mExpression1.hasBoxedJavaResult() && mExpression2.hasBoxedJavaResult())) {
					if (comparesRawReferences(mainblock)) return new JExpr.Binary("==", writer.expr(mainblock, mExpression1), writer.expr(mainblock, mExpression2));
					return new JExpr.Binary("==", writer.getInt(mainblock, mExpression1), writer.getInt(mainblock, mExpression2));
				}
				return bytecodeCall(mainblock, writer, "equals_equals");
			}
			return bytecodeCall(mainblock, writer, "eq");
		case Operators.MORE: return bytecodeComparison(mainblock, writer, ">", "more");
		case Operators.LESS: return bytecodeComparison(mainblock, writer, "<", "less");
		case Operators.MOREEQUALS: return bytecodeComparison(mainblock, writer, ">=", "moreequals");
		case Operators.LESSEQUALS: return bytecodeComparison(mainblock, writer, "<=", "lessequals");
		case Operators.NOTEQUALS:
			if (isReferenceComparison()) return bytecodeReferenceEquality(mainblock, writer, "!=");
			return bytecodeCall(mainblock, writer, mainblock.getWordCompiler().getVersion() >= 4 ? "notequals_equals" : "neq");
		case Operators.AND:
		case Operators.OR: {
			JExpr left = writer.getBoolean(mainblock, mExpression1);
			if (writer.isOperationsEnabled()) left = JExpr.call("ops", left, JExpr.of(mExpression1.operations + 1));
			JExpr right = writer.getBoolean(mainblock, mExpression2);
			if (writer.isOperationsEnabled() && mExpression2.operations > 0) right = JExpr.call("ops", right, JExpr.of(mExpression2.operations));
			return new JExpr.Binary(mOperator == Operators.AND ? "&&" : "||", left, right);
		}
		case Operators.XOR:
			return JExpr.call("xor", writer.getBoolean(mainblock, mExpression1), writer.getBoolean(mainblock, mExpression2));
		case Operators.NOT:
			return new JExpr.Unary("!", writer.getBoolean(mainblock, mExpression2));
		case Operators.BITNOT:
			if (type == Type.BIG_INT) return new JExpr.Cast(BigIntegerValue.class, JExpr.call("bigNot", writer.expr(mainblock, mExpression2)));
			return JExpr.call(type instanceof CompoundType ? "bnotAny" : "bnot", writer.expr(mainblock, mExpression2));
		case Operators.UNARY_MINUS:
			if (mExpression2.getType().isPrimitiveNumber()) return new JExpr.Unary("-", writer.compileTyped(mainblock, mExpression2));
			JExpr minus = JExpr.call("minus", writer.expr(mainblock, mExpression2));
			return type == Type.BIG_INT ? new JExpr.Cast(BigIntegerValue.class, minus) : minus;
		case Operators.INCREMENT:
		case Operators.DECREMENT:
		case Operators.PRE_INCREMENT:
		case Operators.PRE_DECREMENT:
			return mExpression2.bytecodeAssign(mainblock, writer, mOperator, null);
		case Operators.ASSIGN:
			if (v >= 2) return mExpression1.bytecodeAssign(mainblock, writer, mOperator, mExpression2);
			// v1 : `= @x` affecte la référence, sinon une copie
			if (mExpression2 instanceof LeekExpression e && e.getOperator() == Operators.REFERENCE) return mExpression1.bytecodeAssign(mainblock, writer, mOperator, e.mExpression2);
			return mExpression1.bytecodeSetCopy(mainblock, writer, mExpression2);
		case Operators.ADDASSIGN: {
			// v5 : `a += x` sur un Array ou un Set d'élément non nullable contrôle x comme un push
			var target = mExpression1.getType();
			Expression value = mExpression2;
			if ((target instanceof ArrayType || target instanceof SetType) && JavaWriter.checksNullElement(mainblock, target.element(), value)) value = new NonNullElement(value, target.element());
			return mExpression1.bytecodeAssign(mainblock, writer, mOperator, value);
		}
		case Operators.MINUSASSIGN:
		case Operators.MULTIPLIEASSIGN:
		case Operators.DIVIDEASSIGN:
		case Operators.MODULUSASSIGN:
		case Operators.POWERASSIGN:
		case Operators.INTEGER_DIVISION_EQ:
		case Operators.BITOR_ASSIGN:
		case Operators.BITAND_ASSIGN:
		case Operators.BITXOR_ASSIGN:
		case Operators.SHIFT_LEFT_ASSIGN:
		case Operators.SHIFT_RIGHT_ASSIGN:
		case Operators.SHIFT_UNSIGNED_RIGHT_ASSIGN:
		case Operators.COALESCE_ASSIGN:
			return mExpression1.bytecodeAssign(mainblock, writer, mOperator, mExpression2);
		case Operators.REFERENCE:
			return writer.expr(mainblock, mExpression2);
		case Operators.INSTANCEOF:
			return bytecodeCall(mainblock, writer, "instanceOf");
		case Operators.IN:
			return JExpr.call("operatorIn", writer.expr(mainblock, mExpression2), writer.expr(mainblock, mExpression1));
		case Operators.NOT_IN:
			return new JExpr.Unary("!", JExpr.call("operatorIn", writer.expr(mainblock, mExpression2), writer.expr(mainblock, mExpression1)));
		case Operators.NON_NULL_ASSERTION:
			return writer.compileConvert(mainblock, 0, mExpression2, type);
		case Operators.AS:
			if (asConverts()) return writer.compileConvert(mainblock, AI.CAST_INDEX, mExpression1, type);
			if (mExpression2 instanceof LeekType lt) return writer.castTo(lt.getType(), writer.expr(mainblock, mExpression1));
			throw new Unsupported("as");
		case Operators.ELVIS: {
			// writeElvis : `((Object) a) instanceof Object __elvis && bool(__elvis) ? __elvis : ops((Object) (b), n)`
			// (la locale après l'opérande gauche, dont les locales à lui passent avant, comme pour javac)
			var left = new JExpr.Cast(Object.class, writer.compileLoad(mainblock, mExpression1));
			var elvis = writer.declare(new Object(), Object.class, "__elvis");
			var test = new JExpr.Binary("&&", new JExpr.BindNonNull(left, elvis), JExpr.call("bool", new JExpr.Read(elvis)));
			JExpr otherwise = new JExpr.Cast(Object.class, writer.expr(mainblock, mExpression2));
			if (writer.isOperationsEnabled() && mExpression2.getOperations() > 0) otherwise = JExpr.call("ops", otherwise, JExpr.of(mExpression2.getOperations()));
			return new JExpr.Cond(test, new JExpr.Read(elvis), otherwise);
		}
		case Operators.COALESCE: {
			// a ?? b == (a != null) ? a : b, `a` lié une seule fois s'il a un effet de bord
			if (!mExpression1.getType().canBeNull()) return writer.expr(mainblock, mExpression1);
			var load = writer.compileLoad(mainblock, mExpression1);
			var left = coalesceLeft();
			JExpr test;
			if (left instanceof CoalesceValue value) {
				test = new JExpr.BindNonNull(load, writer.declare(value, Object.class, CoalesceValue.NAME));
			} else {
				test = new JExpr.Binary("!=", load, JExpr.nul());
			}
			return new JExpr.Cond(test, writer.compileConvert(mainblock, ARRAY, left, type), writer.compileConvert(mainblock, ARRAY, mExpression2, type));
		}
		case Operators.NEW:
			if (mExpression2 instanceof LeekVariable variable) {
				if (mainblock.getWordCompiler().getVersion() >= 3 && variable.toString().equals("Array")) {
					return new JExpr.New(mainblock.getWordCompiler().getVersion() >= 4 ? leekscript.runner.values.ArrayLeekValue.class : leekscript.runner.values.LegacyArrayLeekValue.class, List.of(writer.aiThis()));
				}
				if (mainblock.getWordCompiler().getVersion() >= 4 && variable.toString().equals("Map")) {
					return new JExpr.New(leekscript.runner.values.MapLeekValue.class, List.of(writer.aiThis()));
				}
				return JExpr.call("execute", writer.expr(mainblock, mExpression2));
			}
			return writer.expr(mainblock, mExpression2);
		}
		throw new Unsupported("opérateur " + mOperator);
	}

	/** writeReferenceEquality : `((Object) a) == b`. */
	private JExpr bytecodeReferenceEquality(MainLeekBlock mainblock, BytecodeWriter writer, String operator) {
		return new JExpr.Binary(operator, new JExpr.Cast(Object.class, writer.expr(mainblock, mExpression1)), writer.expr(mainblock, mExpression2));
	}

	private JExpr bytecodeCall(MainLeekBlock mainblock, BytecodeWriter writer, String method) {
		return JExpr.call(method, writer.expr(mainblock, mExpression1), writer.expr(mainblock, mExpression2));
	}

	/** `(long) (Long) sub(a, b)` : cast au type Java du résultat, doublé d'un cast primitif. */
	private JExpr bytecodeCastedCall(MainLeekBlock mainblock, BytecodeWriter writer, String method) {
		JExpr e = new JExpr.Cast(writer.javaClass(type), bytecodeCall(mainblock, writer, method));
		if (type.isPrimitive()) e = new JExpr.Cast(writer.primitiveClass(type), e);
		return e;
	}

	private JExpr bytecodeComparison(MainLeekBlock mainblock, BytecodeWriter writer, String javaOperator, String method) {
		if (mExpression1.getType().isPrimitiveNumber() && mExpression2.getType().isPrimitiveNumber()) {
			return new JExpr.Binary(javaOperator, writer.compileTyped(mainblock, mExpression1), writer.compileTyped(mainblock, mExpression2));
		}
		return bytecodeCall(mainblock, writer, method);
	}

	/**
	 * `\`, opérateurs de bits et décalages : natifs sur des integer, `(BigIntegerValue) bigX(a, b)` sur un
	 * big_integer, `xAny(a, b)` sur un type composé (la promotion se décide au runtime).
	 */
	private JExpr bytecodeIntBinary(MainLeekBlock mainblock, BytecodeWriter writer, String javaOperator, String bigMethod, String anyMethod) {
		if (type == Type.BIG_INT) return new JExpr.Cast(BigIntegerValue.class, bytecodeCall(mainblock, writer, bigMethod));
		if (type instanceof CompoundType) return bytecodeCall(mainblock, writer, anyMethod);
		return new JExpr.Binary(javaOperator, writer.getInt(mainblock, mExpression1), writer.getInt(mainblock, mExpression2));
	}

	@Override
	public boolean isLeftValue() {
		return mOperator == Operators.NON_NULL_ASSERTION && mExpression2.isLeftValue();
	}

	/**
	 * `a / b` entre deux integer ou real écrits en primitifs : `real(a) / real(b)` de div vaut alors
	 * `(double) a / (double) b`. Un opérande emballé (`integer?`, variable capturée) reste à div, qui lit
	 * un null comme 0.
	 */
	private boolean dividesPrimitives() {
		return mExpression1.getType().isPrimitiveNumber() && mExpression2.getType().isPrimitiveNumber()
			&& JavaWriter.writesPrimitive(mExpression1) && JavaWriter.writesPrimitive(mExpression2);
	}

	/** Opérande d'un opérateur numérique : un nombre, ou un booléen (0 ou 1). */
	private static boolean isNumericOperand(Type type) {
		return Type.REAL.castableFrom(type) || Type.BOOL.castableFrom(type);
	}

	private static Expression withoutNonNullAssertion(Expression target) {
		// isLeftValue() d'une LeekExpression : un `!` sur une l-value, rien d'autre
		if (target instanceof LeekExpression e && e.isLeftValue()) {
			return withoutNonNullAssertion(e.mExpression2);
		}
		return target;
	}

	@Override
	public void preAnalyze(WordCompiler compiler) throws LeekCompilerException {

		compiler.checkInterrupted();

		if (mExpression1 != null) mExpression1.preAnalyze(compiler);
		if (mExpression2 != null) mExpression2.preAnalyze(compiler);

		// `@x` partage la boîte de x : une closure qui la capture ne peut pas en garder une copie
		if (mOperator == Operators.REFERENCE && mExpression2 instanceof LeekVariable v && v.getDeclaration() != null) v.getDeclaration().setAliased();
		// v1 : `y = x` avec y capturée (un Wrapper) peut lui faire reprendre la Box de x (cf Wrapper.setBox)
		if (mOperator == Operators.ASSIGN && compiler.getVersion() == 1 && mExpression1 != null && mExpression2 != null
				&& mExpression1.trim() instanceof LeekVariable target && target.getDeclaration() != null
				&& mExpression2.trim() instanceof LeekVariable value && value.getDeclaration() != null) {
			value.getDeclaration().addBoxSink(target.getDeclaration()::isWrapper);
		}

		// Écritures et contextes de lecture des `var` à typer (cf VarInference)
		var inference = compiler.getMainBlock().varInference(compiler);
		if (mOperator == Operators.REFERENCE) inference.share(mExpression2);
		else if (Operators.isAssign(mOperator) || Operators.isIncrement(mOperator)) inference.write(this);
		else inference.operator(this);

		var target = assignTarget();
		// Une écriture dans une boucle périme ses affinages dès l'entrée (cf AbstractLeekBlock.invalidateLoopEffects)
		if (target != null) compiler.getMainBlock().addPreAnalyzedWrite(target);
		if (target instanceof LeekVariable v && v.getVariable() != null) {
			v.getVariable().setReassigned();
			var declaration = v.getVariable().getDeclaration();
			if (declaration != null && declaration.isCaptured()) v.getVariable().trackNarrowing(compiler.getMainBlock());
		} else if (target instanceof LeekArrayAccess cell && !NarrowingInfo.writesNullFree(mOperator, mExpression2)) {
			LeekVariable.setCellsMayBeNull(cell.getTabular());
		}

		if (target instanceof LeekVariable v
			&& (v.getVariableType() == VariableType.SYSTEM_FUNCTION || v.getVariableType() == VariableType.FUNCTION)) {
			// V<=3 allows redefining a function via plain `=` (legacy). Every other form
			// (compound assign, ++, --) is undefined — reject in all versions.
			if (mOperator == Operators.ASSIGN && compiler.getVersion() <= 3) {
				compiler.getMainBlock().addRedefinedFunction(v.getName());
			} else {
				compiler.addError(new AnalyzeError(getLocation(), AnalyzeErrorLevel.ERROR, Error.CANNOT_REDEFINE_FUNCTION));
			}
		}
	}

	/** `x == null`, `null != x`, `x === null`… */
	private boolean isNullComparison() {
		return (mOperator == Operators.EQUALS || mOperator == Operators.NOTEQUALS || mOperator == Operators.EQUALS_EQUALS || mOperator == Operators.NOT_EQUALS_EQUALS)
			&& (mExpression1.trim() instanceof LeekNull || mExpression2.trim() instanceof LeekNull);
	}

	/**
	 * Prévient les cases que lit l'opérande gauche d'un `??` ou d'un `?:`, le tableau d'un `?[`
	 * ou, en v5, l'opérande comparé à `null` (cf LeekArrayAccess.setNullTested) : la case
	 * elle-même, les branches d'un ternaire, le membre droit d'un `??` ou `?:` enchaîné (son
	 * membre gauche est prévenu par sa propre analyse).
	 */
	static void markNullTested(Expression expression) {
		if (expression == null) return;
		expression = expression.trim();
		if (expression instanceof LeekArrayAccess cell) {
			cell.setNullTested();
		} else if (expression instanceof LeekTernaire ternary) {
			markNullTested(ternary.mExpression1);
			markNullTested(ternary.mExpression2);
		} else if (expression instanceof LeekExpression chained && (chained.mOperator == Operators.COALESCE || chained.mOperator == Operators.ELVIS)) {
			markNullTested(chained.mExpression2);
		}
	}

	/**
	 * `a -= x`, `a *= x`, `a /= x`, `a **= x` rendent toujours un nombre : sur une variable qui ne
	 * peut pas en tenir (un tableau, une chaîne…), l'affectation est incompatible.
	 */
	private boolean numberIntoNonNumber(Type targetType) {
		return LanguageFeature.ARITHMETIC_ASSIGN_TYPE.enabledIn(version)
			&& (mOperator == Operators.MINUSASSIGN || mOperator == Operators.MULTIPLIEASSIGN || mOperator == Operators.DIVIDEASSIGN || mOperator == Operators.POWERASSIGN)
			&& targetType.accepts(Type.INT_OR_REAL) == CastType.INCOMPATIBLE;
	}

	/**
	 * La cible d'affectation désigne-t-elle un champ STATIQUE, sous sa forme nue
	 * (`S`, depuis un membre de la classe) ou qualifiée (`A.S`) ?
	 */
	private static boolean isStaticFieldTarget(Expression target) {
		var member = target instanceof LeekObjectAccess access ? access.getVariable()
			: target instanceof LeekVariable variable ? variable
			: null;
		return member != null && member.getVariableType() == VariableType.STATIC_FIELD;
	}

	@Override
	public void analyze(WordCompiler compiler) throws LeekCompilerException {

		compiler.checkInterrupted();
		version = compiler.getVersion();

		// Opérateur @ déprécié en LS 2+
		if (mOperator == Operators.REFERENCE && compiler.getVersion() >= 2) {
			compiler.addError(new AnalyzeError(mOperatorToken, AnalyzeErrorLevel.WARNING, Error.REFERENCE_DEPRECATED));
		}
		// Opérateurs === et !== déprécié en LS 4+
		if ((mOperator == Operators.EQUALS_EQUALS || mOperator == Operators.NOT_EQUALS_EQUALS) && compiler.getVersion() >= 4) {
			compiler.addError(new AnalyzeError(mOperatorToken, AnalyzeErrorLevel.WARNING, Error.TRIPLE_EQUALS_DEPRECATED));
		}

		// Avant son analyse : une case écrite (`t[k] = v`, `t[k] += v`, `t[k]++`) garde son type
		if (assignTarget() instanceof LeekArrayAccess target) {
			target.setLeftValue(true);
		}
		if (mOperator == Operators.COALESCE || mOperator == Operators.ELVIS) {
			markNullTested(mExpression1);
		} else if (LanguageFeature.NULL_COMPARED_CELLS.enabledIn(version) && isNullComparison()) {
			markNullTested(mExpression1.trim() instanceof LeekNull ? mExpression2 : mExpression1);
		}

		if (mExpression1 != null) mExpression1.analyze(compiler);

		// Short-circuit narrowing: for &&, apply true narrowings from e1 when analyzing e2
		// e.g., x != null && x.toto() → x is non-null when evaluating x.toto()
		// Properties too: this.x != null && f(this.x), A.X != null && f(A.X)
		if (mExpression2 != null) {
			if (mOperator == Operators.AND && mExpression1 != null) {
				var saved = NarrowingInfo.extract(mExpression1).applyTrue(compiler.getCurrentBlock());
				analyzeRightOperand(compiler);
				NarrowingInfo.restore(saved);
			} else if (mOperator == Operators.OR && mExpression1 != null) {
				var saved = NarrowingInfo.extract(mExpression1).applyFalse(compiler.getCurrentBlock());
				analyzeRightOperand(compiler);
				NarrowingInfo.restore(saved);
			} else {
				mExpression2.analyze(compiler);
			}
		}

		// Si on a affaire à une assignation, incrémentation ou autre du genre
		// on doit vérifier qu'on a bien une variable (l-value).
		// `x! = v`, `t[k]! += v`, `++o.f!` : l'assertion ne porte que sur la valeur lue,
		// l'écriture va à `x`. Sans le `!`, la cible passe par les mêmes contrôles et
		// le même code Java que `x += v` (aucune méthode compileXxxEq sur `!`).
		if (Operators.isAssign(mOperator)) {
			mExpression1 = withoutNonNullAssertion(mExpression1);
			if (mExpression1.isFinal()) {
				if (mExpression1 instanceof LeekObjectAccess) {
					if (isStaticFieldTarget(mExpression1) || !compiler.isInConstructor()) {
						compiler.addError(new AnalyzeError(getLocation(), AnalyzeErrorLevel.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD));
					}
				} else if (mExpression1 instanceof LeekVariable variable) {
					// un champ STATIQUE final n'a pas de constructeur où
					// s'initialiser (seul son initialiseur de déclaration le peut) :
					// l'exemption du constructeur, elle, ne vaut que pour un champ
					// d'instance. Sans ce cas, `S = …` dans une méthode statique ne
					// levait rien à l'analyse et n'échouait qu'au runtime.
					if (variable.getVariableType() == VariableType.STATIC_FIELD) {
						compiler.addError(new AnalyzeError(getLocation(), AnalyzeErrorLevel.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD));
					} else if (variable.getVariableType() == VariableType.FIELD) {
						if (!compiler.isInConstructor()) {
							compiler.addError(new AnalyzeError(getLocation(), AnalyzeErrorLevel.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD));
						}
					}
				} else {
					compiler.addError(new AnalyzeError(getLocation(), AnalyzeErrorLevel.ERROR, Error.CANNOT_ASSIGN_FINAL_VALUE));
				}
			}
			if (!mExpression1.isLeftValue())
				compiler.addError(new AnalyzeError(getLocation(), AnalyzeErrorLevel.ERROR, Error.CANT_ASSIGN_VALUE));
		}

		if (Operators.isIncrement(mOperator)) {
			mExpression2 = withoutNonNullAssertion(mExpression2);
			if (mExpression2.isFinal()) {
				// `S++` sur un champ statique final était déjà refusé, mais sous le
				// libellé « valeur finale » : c'est bien un CHAMP.
				if (mExpression2 instanceof LeekObjectAccess || isStaticFieldTarget(mExpression2)) {
					compiler.addError(new AnalyzeError(getLocation(), AnalyzeErrorLevel.ERROR, Error.CANNOT_ASSIGN_FINAL_FIELD));
				} else {
					compiler.addError(new AnalyzeError(getLocation(), AnalyzeErrorLevel.ERROR, Error.CANNOT_ASSIGN_FINAL_VALUE));
				}
			}
			if (!mExpression2.isLeftValue()) {
				compiler.addError(new AnalyzeError(getLocation(), AnalyzeErrorLevel.ERROR, Error.CANT_ASSIGN_VALUE));
			}
			if (Type.INT_OR_REAL.accepts(mExpression2.getType()) == CastType.INCOMPATIBLE) {
				var level = compiler.getMainBlock().isStrict() ? AnalyzeErrorLevel.ERROR : AnalyzeErrorLevel.WARNING;
				compiler.addError(new AnalyzeError(getLocation(), level, Error.UNARY_OPERATOR_INCOMPATIBLE_TYPE, new String[] {
					mOperatorToken.getWord(),
					mExpression2.toString(),
					mExpression2.getType().toString()
				}));
			}
		}

		// @pure : assigning or incrementing state outside the function is a side effect
		if (compiler.tracksPurity() && assignTarget() != null) {
			var mutated = PurityChecker.externalMutation(assignTarget(), compiler.getCurrentFunction());
			if (mutated != null) compiler.sideEffect(getLocation(), mutated);
		}

		compiler.getMainBlock().invalidateWrittenNarrowings(assignTarget(), true);

		if (mOperator == Operators.ASSIGN) {
			var variable1 = mExpression1.getVariable();
			var variable2 = mExpression2.getVariable();

			// x = x : même variable
			// TODO
			// if (variable1 != null && variable1 == variable2 && mExpression1 instanceof LeekVariable) {
			// 	compiler.addError(new AnalyzeError(getLocation(), AnalyzeErrorLevel.WARNING, Error.ASSIGN_SAME_VARIABLE, new String[] { variable1.getName() } ));
			// }

			// After assignment, reset narrowed variable to its declared type
			// so subsequent code doesn't use stale narrowing (e.g., w = null inside while (w != null))
			// v5 : idem pour le champ écrit par `this.x = …`, dont la variable est suivie
			if (variable1 != null && (mExpression1 instanceof LeekVariable || variable1.isNarrowingTracked())) {
				variable1.setType(variable1.getDeclaredType());
			}
			// Track assigned expression type for assignment narrowing detection
			// (used by ConditionalBloc to detect patterns like: if (x == null) { x = nonNull })
			// v5 : pas par `x.f = …`, qui écrit le champ d'un autre objet (cf sharesFieldNarrowing)
			if (variable1 != null && !(mExpression1 instanceof LeekObjectAccess access && !access.sharesFieldNarrowing())) {
				// Le type d'avant l'inférence des `var` : l'affinage `if (x == null) { x = v }` n'en dépend pas
				variable1.setLastAssignedType(compiler.getMainBlock().varInference(compiler).baselineType(mExpression2, compiler.getVersion()));
				variable1.markNarrowed();
			}
		}

		// v5 : mélange d'une enum et de son type de base (ou d'une autre enum) dans une affectation ;
		// un calcul (`c += 1`, `c++`) donne un integer, qui n'est pas une constante de l'enum
		var assigned = compiler.getMainBlock().hasEnums() ? assignTarget() : null;
		if (assigned instanceof LeekVariable target) {
			var declaration = target.getDeclaration();
			boolean typed = declaration != null ? declaration.hasExplicitType() : target.hasExplicitType();
			if (mOperator == Operators.ASSIGN || mOperator == Operators.COALESCE_ASSIGN) {
				EnumCases.checkMix(compiler, getLocation(), target.getEnum(), target.getType(), typed, mExpression2);
			} else if (typed) {
				EnumCases.checkComputed(compiler, getLocation(), target.getEnum());
			}
		}

		// Type compatible ?
		if (mOperator == Operators.ASSIGN || mOperator == Operators.ADDASSIGN || mOperator == Operators.MINUSASSIGN || mOperator == Operators.MULTIPLIEASSIGN || mOperator == Operators.DIVIDEASSIGN || mOperator == Operators.POWERASSIGN || mOperator == Operators.COALESCE_ASSIGN) {

			// Use declared type for assignment checks (not narrowed type)
			var targetType = mExpression1.getType();
			if (mExpression1 instanceof LeekVariable lv) {
				var declVar = lv.getVariable();
				if (declVar != null) {
					targetType = declVar.getDeclaredType();
				} else if (lv.getDeclaration() != null) {
					targetType = lv.getDeclaration().getType();
				}
			} else if (mExpression1 instanceof LeekObjectAccess oa) {
				// For property access (this.x, class.x), use declared type of the field
				var fieldVar = oa.getVariable();
				if (fieldVar != null) {
					targetType = fieldVar.getDeclaredType();
				}
			}

			var expressionType = mExpression2.getType();
			if (mOperator == Operators.ADDASSIGN) expressionType = targetType.add(mExpression2.getType());
			if (mOperator == Operators.MINUSASSIGN) expressionType = targetType.sub(mExpression2.getType());
			if (mOperator == Operators.MULTIPLIEASSIGN) expressionType = targetType.mul(mExpression2.getType());
			if (mOperator == Operators.DIVIDEASSIGN) expressionType = targetType.div(mExpression2.getType());
			if (mOperator == Operators.POWERASSIGN) expressionType = targetType.pow(mExpression2.getType());
			if (mOperator == Operators.COALESCE_ASSIGN) expressionType = Type.compound(mExpression1.getType(), mExpression2.getType());
			if (numberIntoNonNumber(targetType)) expressionType = Type.INT_OR_REAL;

			var cast = targetType.accepts(expressionType);
			if (mOperator == Operators.ASSIGN) cast = NarrowingInfo.warningCast(targetType, mExpression2, cast);
			cast = compiler.getMainBlock().strictContainerCast(cast, targetType, expressionType);
			if (cast == CastType.INCOMPATIBLE) {
				var level = compiler.getMainBlock().isStrict() ? AnalyzeErrorLevel.ERROR : AnalyzeErrorLevel.WARNING;
				compiler.addError(new AnalyzeError(getLocation(), level, Error.ASSIGNMENT_INCOMPATIBLE_TYPE, new String[] {
					mExpression2.toString(),
					expressionType.toString(),
					mExpression1.toString(),
					targetType.toString(),
				}));
			} else if (compiler.getMainBlock().isStrict() && cast.ordinal() >= CastType.SAFE_DOWNCAST.ordinal()) {
				compiler.addError(new AnalyzeError(getLocation(), AnalyzeErrorLevel.WARNING, Error.DANGEROUS_CONVERSION_VARIABLE, new String[] {
					mExpression2.toString(),
					expressionType.toString(),
					mExpression1.toString(),
					targetType.toString(),
				}));
			}
		}

		if (mOperator == Operators.AS) {
			if (mExpression2 instanceof LeekType lt) {

				// Cast inutile
				if (lt.getType().accepts(mExpression1.getType()) == CastType.EQUALS) {
					compiler.addError(new AnalyzeError(getLocation(), AnalyzeErrorLevel.WARNING, Error.USELESS_CAST, new String[] {
						mExpression1.toString(),
						mExpression2.toString(),
					}));
				}

				// Type totalement compatible
				var cast = lt.getType().accepts(mExpression1.getType());
				if (cast == CastType.INCOMPATIBLE) {
					compiler.addError(new AnalyzeError(getLocation(), AnalyzeErrorLevel.ERROR, Error.IMPOSSIBLE_CAST_VALUES, new String[] {
						mExpression1.toString(),
						mExpression1.getType().toString(),
						mExpression2.toString(),
					}));
				}
			}
		}

		// x == y : toujours faux si types incompatibles
		if ((compiler.getVersion() >= 4 && mOperator == Operators.EQUALS) || mOperator == Operators.EQUALS_EQUALS) {
			if (mExpression1.getType().accepts(mExpression2.getType()) == CastType.INCOMPATIBLE) {
				compiler.addError(new AnalyzeError(getLocation(), AnalyzeErrorLevel.WARNING, Error.COMPARISON_ALWAYS_FALSE, new String[] { mExpression1.getType().toString(), mExpression2.getType().toString() }));
			}
		}
		// x != y : toujours vrai si types incompatibles
		if ((compiler.getVersion() >= 4 && mOperator == Operators.NOTEQUALS) || mOperator == Operators.NOT_EQUALS_EQUALS) {
			if (mExpression1.getType().accepts(mExpression2.getType()) == CastType.INCOMPATIBLE) {
				compiler.addError(new AnalyzeError(getLocation(), AnalyzeErrorLevel.WARNING, Error.COMPARISON_ALWAYS_TRUE, new String[] { mExpression1.getType().toString(), mExpression2.getType().toString() }));
			}
		}

		// Opérateurs inconnus (mathématiques avec un string par exemple)
		if (mOperator == Operators.MINUS || mOperator == Operators.MULTIPLIE || mOperator == Operators.DIVIDE || mOperator == Operators.POWER || mOperator == Operators.MODULUS || mOperator == Operators.BITAND || mOperator == Operators.BITOR || mOperator == Operators.BITXOR || mOperator == Operators.SHIFT_LEFT || mOperator == Operators.SHIFT_RIGHT || mOperator == Operators.SHIFT_UNSIGNED_RIGHT || mOperator == Operators.MORE || mOperator == Operators.LESS || mOperator == Operators.MOREEQUALS || mOperator == Operators.LESSEQUALS) {
			if (!isNumericOperand(mExpression1.getType()) || !isNumericOperand(mExpression2.getType())) {
				// Le type d'avant l'inférence des `var` : le message ne change pas (cf VarInference.baselineType)
				var inference = compiler.getMainBlock().varInference(compiler);
				var type1 = inference.baselineType(mExpression1, compiler.getVersion());
				var type2 = inference.baselineType(mExpression2, compiler.getVersion());
				compiler.addError(new AnalyzeError(getLocation(), AnalyzeErrorLevel.WARNING, Error.UNKNOWN_OPERATOR, new String[] { mOperatorToken.getWord(), type1.toString(), type2.toString() }));
			}
		}

		// Assertion non null inutile
		if (mOperator == Operators.NON_NULL_ASSERTION) {
			if (!mExpression2.getType().canBeNull()) {
				compiler.addError(new AnalyzeError(getLocation(), AnalyzeErrorLevel.WARNING, Error.USELESS_NON_NULL_ASSERTION, new String[] {
					mExpression2.toString(),
					mExpression2.getType().toString()
				}));
			}
		}

		////////
		// Types
		////////
		if (mOperator == Operators.ASSIGN) {
			// type = mExpression2.getType();
			type = mExpression1.getType();
			if (type instanceof CompoundType ct && ct.containsNull() && !mExpression2.getType().canBeNull()) {
				type = ct.assertNotNull();
			}
			// En non strict, a[1] = 12 marche et renvoie null, donc le type de l'opération est integer | null
			if (mExpression1 instanceof LeekArrayAccess && !compiler.getMainBlock().isStrict()) {
				type = Type.compound(type, Type.NULL);
			}
		} else if (mOperator == Operators.ADDASSIGN) {
			type = mExpression1.getType().add(mExpression2.getType());
		} else if (mOperator == Operators.MINUSASSIGN) {
			type = mExpression1.getType().sub(mExpression2.getType());
		} else if (mOperator == Operators.MULTIPLIEASSIGN) {
			type = mExpression1.getType().mul(mExpression2.getType());
		} else if (mOperator == Operators.POWERASSIGN) {
			type = mExpression1.getType().pow(mExpression2.getType());
		} else if (mOperator == Operators.NOT || mOperator == Operators.EQUALS_EQUALS || mOperator == Operators.LESS || mOperator == Operators.MORE || mOperator == Operators.MOREEQUALS || mOperator == Operators.LESSEQUALS || mOperator == Operators.EQUALS || mOperator == Operators.AND || mOperator == Operators.OR || mOperator == Operators.XOR || mOperator == Operators.NOTEQUALS || mOperator == Operators.NOT_EQUALS_EQUALS || mOperator == Operators.INSTANCEOF || mOperator == Operators.IN || mOperator == Operators.NOT_IN) {
			type = Type.BOOL;
		}
		else if (mOperator == Operators.BITAND || mOperator == Operators.BITOR || mOperator == Operators.BITXOR || mOperator == Operators.INTEGER_DIVISION) {
			type = bitResultType(mExpression1 != null ? mExpression1.getType() : Type.INT, mExpression2.getType(), compiler.getVersion());
		}
		else if (mOperator == Operators.SHIFT_LEFT || mOperator == Operators.SHIFT_RIGHT || mOperator == Operators.SHIFT_UNSIGNED_RIGHT) {
			// le décalage suit le type de l'opérande gauche (le nombre décalé)
			type = bitResultType(mExpression1 != null ? mExpression1.getType() : Type.INT, Type.INT, compiler.getVersion());
		}
		else if (mOperator == Operators.BITNOT) {
			type = bitResultType(mExpression2.getType(), Type.INT, compiler.getVersion());
		}
		else if (mOperator == Operators.COALESCE) {
			var leftType = mExpression1.getType();
			if (!leftType.canBeNull()) {
				type = leftType;
			} else if (leftType == Type.NULL) {
				type = mExpression2.getType();
			} else if (leftType instanceof CompoundType ct) {
				type = Type.compound(ct.assertNotNull(), mExpression2.getType());
			} else {
				type = Type.compound(leftType, mExpression2.getType());
			}
		} else if (mOperator == Operators.COALESCE_ASSIGN) {
			type = mExpression1.getType();
		} else if (mOperator == Operators.ELVIS) {
			type = Type.ANY; // a (vraie) ou b, cf writeElvis
		}
		else if (mOperator == Operators.ADD) {
			type = mExpression1.getType().add(mExpression2.getType());
		}
		else if (mOperator == Operators.MINUS) {
			type = mExpression1.getType().sub(mExpression2.getType());
		}
		else if (mOperator == Operators.MODULUS) {
			type = mExpression1.getType().mul(mExpression2.getType());
		}
		else if (mOperator == Operators.MULTIPLIE) {
			type = mExpression1.getType().mul(mExpression2.getType());
		}
		else if (mOperator == Operators.DIVIDE && compiler.getVersion() > 1) {
			type = Type.REAL; // In V1, result can be null if division by 0
		}
		else if (mOperator == Operators.UNARY_MINUS) {
			type = mExpression2.getType();
		}
		else if (mOperator == Operators.NEW) {
			type = mExpression2.getType();
			if (type instanceof ClassValueType cvt) {
				if (cvt.getClassDeclaration() != null) {
					type = cvt.getClassDeclaration().getType();
				} else {
					type = Type.ANY;
				}
			}
		}
		else if (mOperator == Operators.AS) {
			if (mExpression2 instanceof LeekType lt) {
				type = lt.type;
			}
		} else if (mOperator == Operators.INCREMENT || mOperator == Operators.DECREMENT || mOperator == Operators.PRE_DECREMENT || mOperator == Operators.PRE_INCREMENT) {
			type = mExpression2.getType();
		} else if (mOperator == Operators.NON_NULL_ASSERTION) {
			type = mExpression2.getType().assertNotNull();
		}
		// else if (mOperator == Operators.POWER) {
		// 	type = Type.REAL;
		// }

		/////////////
		// Opérations
		/////////////
		operations = (mExpression1 != null ? mExpression1.getOperations() : 0) + (mExpression2 != null ? mExpression2.getOperations() : 0);
		if (mOperator == Operators.POWER) {
			operations += LeekValueType.POW_COST;
		} else if (mOperator == Operators.POWERASSIGN) {
			operations += LeekValueType.POW_COST;
		} else if (mOperator == Operators.MULTIPLIE) {
			operations += LeekValueType.MUL_COST;
		} else if (mOperator == Operators.MULTIPLIEASSIGN) {
			operations += LeekValueType.MUL_COST; //+ 1;
		} else if (mOperator == Operators.DIVIDE || mOperator == Operators.DIVIDEASSIGN || mOperator == Operators.INTEGER_DIVISION || mOperator == Operators.INTEGER_DIVISION_EQ) {
			operations += LeekValueType.DIV_COST;
		} else if (mOperator == Operators.MODULUS || mOperator == Operators.MODULUSASSIGN) {
			operations += LeekValueType.MOD_COST;
		} else if (mOperator == Operators.REFERENCE || mOperator == Operators.NEW) {
			// 0
		} else if (mOperator == Operators.AND || mOperator == Operators.OR) {
			operations = 0; // 1 op will be added to the first expression
		} else if (mOperator == Operators.ELVIS) {
			// Comme le ternaire : l'opérande de droite n'est facturé que s'il est évalué (cf writeElvis)
			operations = (mExpression1 != null ? mExpression1.getOperations() : 0) + 1;
		} else {
			operations += 1;
		}
	}

	/**
	 * {@code a ?: b} == {@code a ? a : b} avec {@code a} évaluée une seule fois : sa valeur est liée
	 * par un motif Java (faux sur null, qui est faux au sens de `?:` et tombe donc côté `b`), comme
	 * pour `??`. Tout passe par Object (résultat de type any) : le Java de l'opérande gauche peut
	 * être un primitif, un boxé ou un Object quel que soit son type (d'où le cast avant le motif,
	 * invalide sur un primitif). Un seul nom suffit : la liaison ne vit que dans sa branche vraie.
	 */
	private void writeElvis(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		if (parenthesis) writer.addCode("(");
		writer.addCode("((Object) ");
		writer.compileLoad(mainblock, mExpression1, true);
		writer.addCode(") instanceof Object __elvis && bool(__elvis) ? __elvis : ");
		boolean countOps = writer.isOperationsEnabled() && mExpression2.getOperations() > 0;
		if (countOps) writer.addCode("ops(");
		writer.addCode("(Object) (");
		mExpression2.writeJavaCode(mainblock, writer, false);
		writer.addCode(")");
		if (countOps) writer.addCode(", " + mExpression2.getOperations() + ")");
		if (parenthesis) writer.addCode(")");
	}

	public boolean needsWrapper() {
		return switch (mOperator) {
			case Operators.OR, Operators.AND, Operators.XOR, Operators.ADD, Operators.MINUS, Operators.MULTIPLIE, Operators.DIVIDE,
				Operators.MODULUS, Operators.POWER, Operators.SHIFT_LEFT, Operators.SHIFT_RIGHT, Operators.BITAND, Operators.BITOR,
				Operators.BITXOR, Operators.LESS, Operators.MORE, Operators.LESSEQUALS, Operators.MOREEQUALS, Operators.EQUALS,
				Operators.EQUALS_EQUALS, Operators.NOTEQUALS, Operators.NOT_EQUALS_EQUALS -> true;
			// `t[k] ??= v` et `o.f ??= v` peuvent s'écrire en expression switch, qui n'est pas une
			// instruction Java (cf LeekArrayAccess.compileCoalesceEq)
			case Operators.COALESCE_ASSIGN -> mExpression1 instanceof LeekArrayAccess || mExpression1 instanceof LeekObjectAccess;
			// Écrits en opérateur Java ou tels quels (`!bool(x)`, `!operatorIn(…)`, `a / b`, `a >>> b`,
			// `x != null ? … : …`, `x`) : sans opérations (CLI), rien d'autre ne les enveloppe
			case Operators.NOT, Operators.NOT_IN, Operators.INTEGER_DIVISION, Operators.SHIFT_UNSIGNED_RIGHT, Operators.COALESCE, Operators.ELVIS, Operators.NON_NULL_ASSERTION -> true;
			// `-x` natif, ou casté pour un big_integer (cf writeJavaCode) ; `minus(x)` seul est une instruction
			case Operators.UNARY_MINUS -> mExpression2.getType().isPrimitiveNumber() || type == Type.BIG_INT;
			default -> false;
		};
	}

	/**
	 * Ce que `a ?? b` rend quand `a` n'est pas null : `a` lui-même quand le relire ne change rien
	 * (cf isPureRead), sinon sa valeur liée au test, pour ne l'évaluer qu'une fois.
	 */
	private Expression coalesceLeft() {
		return isPureRead(mExpression1) ? mExpression1 : new CoalesceValue(mExpression1);
	}

	/**
	 * Relire l'expression rend la même valeur, sans effet de bord ni coût : variable, littéral, ou
	 * champ d'une expression elle-même pure. Un appel, une écriture ou un incrément, non ; un
	 * élément non plus, dont la lecture est facturée.
	 */
	private static boolean isPureRead(Expression expression) {
		var e = expression.trim();
		if (e instanceof LeekVariable || e instanceof LeekNumber || e instanceof LeekBigInteger || e instanceof LeekString || e instanceof LeekBoolean || e instanceof LeekNull) {
			return true;
		}
		return e instanceof LeekObjectAccess access && isPureRead(access.getObject());
	}

	/**
	 * La valeur de `a` liée par `a ?? b` (`load(a) instanceof Object __coalesce`) : un Object en
	 * Java, sous le type de `a`. Un seul nom suffit : chaque liaison ne vit que dans sa branche.
	 */
	private static final class CoalesceValue extends Expression {

		static final String NAME = "__coalesce";

		private final Expression operand;

		CoalesceValue(Expression operand) {
			this.operand = operand;
		}

		@Override
		public int getNature() {
			return operand.getNature();
		}

		@Override
		public Type getType() {
			return operand.getType();
		}

		@Override
		public boolean hasObjectJavaResult() {
			return true;
		}

		@Override
		public JExpr toBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
			return new JExpr.Read(writer.local(this));
		}

		@Override
		public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
			writer.addCode(NAME);
		}

		@Override
		public boolean validExpression(WordCompiler compiler, MainLeekBlock mainblock) {
			return true;
		}

		@Override
		public void analyze(WordCompiler compiler) {}

		@Override
		public Location getLocation() {
			return operand.getLocation();
		}
	}

	/**
	 * `x as T` vers un type non classe passe par compileConvert (cf writeJavaCode).
	 */
	private boolean asConverts() {
		return mExpression2 instanceof LeekType lt && !(lt.type instanceof ClassType);
	}

	/**
	 * Appelé par l'instruction qui contient cette expression, avant de l'écrire : sa valeur est-elle
	 * jetée ? Une écriture composée dans une case de tableau primitif l'est alors sans emballage
	 * (cf LeekArrayAccess.setResultDiscarded).
	 */
	public void markResultDiscarded(boolean discarded) {
		if (assignTarget() instanceof LeekArrayAccess access) access.setResultDiscarded(discarded);
	}

	/**
	 * L'opérande écrit par une affectation (`x = v`, `x += v`…) ou un incrément (`x++`,
	 * `--x`…), null pour les autres opérateurs. Sans le `!` : preAnalyze s'en sert avant
	 * qu'analyze ne le retire (`f! += 1`).
	 */
	private Expression assignTarget() {
		return Operators.isAssign(mOperator) ? withoutNonNullAssertion(mExpression1)
			: Operators.isIncrement(mOperator) ? withoutNonNullAssertion(mExpression2)
			: null;
	}

	// v5 : l'opérande droit d'un `&&` / `||` a pu réassigner ce que le gauche vient de tester
	// (`this.m instanceof B && this.reset()`), cf NarrowingInfo.extract
	private boolean rightOperandMayReassign = false;

	public boolean rightOperandMayReassign() {
		return rightOperandMayReassign;
	}

	private void analyzeRightOperand(WordCompiler compiler) throws LeekCompilerException {
		int tick = compiler.getMainBlock().getNarrowingTick();
		mExpression2.analyze(compiler);
		rightOperandMayReassign = compiler.getMainBlock().getNarrowingTick() != tick;
	}

	/**
	 * v1-4 : `t[i](x) == y` d'entiers, y étant un autre `t[j](z)` ou un Long boxé, compilait en `==` de
	 * deux références Java (deux grands entiers égaux mais distincts y diffèrent). On garde cette
	 * comparaison ; la v5 compare les valeurs (longint, cf JavaWriter.codegenType).
	 */
	private boolean comparesRawReferences(MainLeekBlock mainblock) {
		if (mainblock.getVersion() >= 5) return false;
		boolean raw1 = LeekFunctionCall.callsArrayElement(mExpression1), raw2 = LeekFunctionCall.callsArrayElement(mExpression2);
		return (raw1 || raw2) && (raw1 || mExpression1.hasBoxedJavaResult()) && (raw2 || mExpression2.hasBoxedJavaResult());
	}

	/**
	 * Écriture composée dans un élément de tableau ou de map (`t[k] += v`, `t[k]++`,
	 * `t[k] ??= v`…) : le helper runtime (put_add_eq, put_inc…) renvoie un Object, quel
	 * que soit le type calculé à l'analyse. `=` aussi hors strict, où compileSet ne caste
	 * pas (cf LeekArrayAccess.setReturnsObject). Idem pour une variable en Box, `=` compris (cf
	 * LeekVariable.writesObjectThroughBox). `??`, `as` et `!` le transmettent quand ils
	 * gardent leur opérande tel quel (cf writeJavaCode).
	 */
	@Override
	public boolean hasObjectJavaResult() {
		if (mExpression2 == null) {
			return mExpression1 != null && mExpression1.hasObjectJavaResult(); // simple enveloppe, cf trim()
		}
		if (mOperator == Operators.COALESCE) {
			return mExpression1.getType().canBeNull()
				? JavaWriter.keepsObject(coalesceLeft(), type) || JavaWriter.keepsObject(mExpression2, type)
				: mExpression1.hasObjectJavaResult();
		}
		if (mOperator == Operators.AS) {
			return asConverts() && JavaWriter.keepsObject(mExpression1, type);
		}
		if (mOperator == Operators.NON_NULL_ASSERTION) {
			return JavaWriter.keepsObject(mExpression2, type);
		}
		var target = assignTarget();
		if (target instanceof LeekVariable variable) {
			return variable.writesObjectThroughBox(mOperator, version);
		}
		if (target instanceof LeekArrayAccess access) {
			return mOperator != Operators.ASSIGN
				|| access.setReturnsObject() && !type.getJavaPrimitiveName(version).equals("Object");
		}
		return false;
	}

	/**
	 * `x++` sur une variable en Box<T> : T, boxé (un Wrapper rend un Object, cf hasObjectJavaResult).
	 * Une affectation native rend le type de son emplacement (cf boxedSlotType, boxedWriteType).
	 * `??`, `as` et `!` le transmettent quand ils gardent leur opérande tel quel (cf writeJavaCode).
	 */
	@Override
	public boolean hasBoxedJavaResult() {
		if (mExpression2 == null) {
			return mExpression1 != null && mExpression1.hasBoxedJavaResult(); // simple enveloppe, cf trim()
		}
		if (mOperator == Operators.COALESCE) {
			return !mExpression1.getType().canBeNull() && mExpression1.hasBoxedJavaResult();
		}
		if (mOperator == Operators.AS) {
			return asConverts() && JavaWriter.keepsBoxed(mExpression1, type);
		}
		if (mOperator == Operators.NON_NULL_ASSERTION) {
			return JavaWriter.keepsBoxed(mExpression2, type);
		}
		var target = assignTarget();
		var slot = target instanceof LeekVariable variable ? variable.boxedSlotType()
			: target instanceof LeekObjectAccess access ? access.boxedWriteType(mOperator)
			: null;
		if (slot != null && slot == type) return true;
		return Operators.isIncrement(mOperator) && mExpression2 instanceof LeekVariable variable && variable.isBoxSlot() && !hasObjectJavaResult();
	}

	@Override
	public Location getLocation() {
		if (Operators.isUnarySuffix(mOperator)) {
			var startLocation = mExpression2 != null ? mExpression2.getLocation() : mOperatorToken.getLocation();
			var endLocation = mOperatorToken.getLocation();
			return new Location(startLocation, endLocation);
		} else if (Operators.isUnaryPrefix(mOperator)) {
			var startLocation = mOperatorToken.getLocation();
			var endLocation = mExpression2 != null ? mExpression2.getLocation() : mOperatorToken.getLocation();
			return new Location(startLocation, endLocation);
		} else {
			var startLocation = mExpression1 != null ? mExpression1.getLocation() : mOperatorToken.getLocation();
			var endLocation = mExpression2 != null ? mExpression2.getLocation() : mOperatorToken.getLocation();
			return new Location(startLocation, endLocation);
		}
	}
}
