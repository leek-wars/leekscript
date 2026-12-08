package leekscript.compiler.bloc;

import java.lang.classfile.Label;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import leekscript.common.Type;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.Location;
import leekscript.compiler.Token;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;
import leekscript.compiler.bytecode.JTypes;
import leekscript.compiler.bytecode.Unsupported;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.Expression;
import leekscript.compiler.expression.LeekExpression;
import leekscript.compiler.expression.LeekExpressionException;
import leekscript.compiler.expression.LeekNull;
import leekscript.compiler.expression.LeekNumber;
import leekscript.compiler.expression.LeekParenthesis;
import leekscript.compiler.expression.LeekString;
import leekscript.compiler.expression.LeekVariable;
import leekscript.compiler.expression.Operators;

public class SwitchBlock extends AbstractLeekBlock {

	private final Token token;
	private Expression mExpression;
	private final ArrayList<SwitchCase> mCases = new ArrayList<>();
	private final int mId;

	public static class SwitchCase {
		public final ArrayList<Expression> values; // empty for default
		public final AbstractLeekBlock body;
		public final boolean isDefault;

		public SwitchCase(ArrayList<Expression> values, AbstractLeekBlock body, boolean isDefault) {
			this.values = values;
			this.body = body;
			this.isDefault = isDefault;
		}
	}

	public SwitchBlock(AbstractLeekBlock parent, MainLeekBlock main, Token token) {
		super(parent, main);
		this.token = token;
		this.mId = main.getCount();
	}

	public void setExpression(Expression expression) {
		mExpression = expression;
	}

	public void addCase(SwitchCase switchCase) {
		mCases.add(switchCase);
	}

	@Override
	public String getCode() {
		StringBuilder str = new StringBuilder("switch (");
		str.append(mExpression.toString()).append(") {\n");
		for (var c : mCases) {
			if (c.isDefault) {
				str.append("default:\n");
			} else {
				for (var v : c.values) {
					str.append("case ").append(v.toString()).append(":\n");
				}
			}
			str.append(c.body.getCode());
		}
		str.append("}");
		return str.toString();
	}

	@Override
	public void preAnalyze(WordCompiler compiler) throws LeekCompilerException {
		mExpression.preAnalyze(compiler);
		for (var c : mCases) {
			for (var v : c.values) {
				v.preAnalyze(compiler);
			}
			c.body.preAnalyze(compiler);
		}
	}

	@Override
	public void analyze(WordCompiler compiler) throws LeekCompilerException {
		mExpression.analyze(compiler);

		// Check if switch expression is a nullable variable for narrowing
		LeekVariable switchVar = null;
		boolean hasNullCase = false;

		var v = mExpression.getVariable();
		if (v != null && v.getType().canBeNull()) {
			switchVar = v;
			// Check if there's a case null anywhere
			for (var c : mCases) {
				for (var val : c.values) {
					if (val instanceof LeekNull) {
						hasNullCase = true;
						break;
					}
				}
				if (hasNullCase) break;
			}
		}

		for (var c : mCases) {
			for (var val : c.values) {
				val.analyze(compiler);
			}

			if (switchVar != null) {
				// Determine narrowed type for this case
				boolean caseHasNull = false;
				boolean caseHasNonNull = false;
				for (var val : c.values) {
					if (val instanceof LeekNull) caseHasNull = true;
					else caseHasNonNull = true;
				}

				Type narrowedType = null;
				if (c.isDefault) {
					// Le default s'exécute pour toute valeur non capturée ailleurs.
					// S'il porte lui-même `case null:`, son corps couvre null ET le
					// reste : aucun narrowing possible (le réduire à null donnait des
					// constantes à la place de la variable, donc des résultats faux).
					if (!caseHasNull && hasNullCase) {
						// Default with explicit null case elsewhere: narrow to non-null
						narrowedType = switchVar.getType().assertNotNull();
					}
				} else if (caseHasNull && !caseHasNonNull) {
					// Pure null case: narrow to null
					narrowedType = Type.NULL;
				} else if (!caseHasNull) {
					// Non-null case values: narrow to non-null
					narrowedType = switchVar.getType().assertNotNull();
				}

				if (narrowedType != null) {
					var savedType = switchVar.getType();
					switchVar.narrow(narrowedType);
					c.body.analyze(compiler);
					switchVar.setType(savedType);
				} else {
					c.body.analyze(compiler);
				}
			} else {
				c.body.analyze(compiler);
			}
		}
		if (compiler.getMainBlock().hasEnums() && !hasDefault()) {
			var patterns = new ArrayList<Expression>();
			for (var c : mCases) patterns.addAll(c.values);
			leekscript.compiler.expression.EnumCases.check(compiler, token, mExpression, patterns);
		}
	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		// getEndBlock() est volontairement conservateur : un case qui fallthrough ne
		// compte pas comme retournant. Mais javac, lui, raisonne par groupes : avec
		// un default et un dernier groupe abrupt (return/continue), il peut prouver
		// que le switch ne se termine jamais normalement et rejeter le code émis
		// après en « unreachable statement » — typiquement le return implicite de la
		// fonction. Le bloc s'ouvre alors en `if (true) {`, exempté de l'analyse
		// d'atteignabilité (JLS 14.21), sans effet sur le bytecode. Surtout pas de
		// bouclier quand getEndBlock() == 1 : le return implicite n'est alors pas
		// émis du tout, et javac réclamerait un « missing return statement ».
		// Les accolades du bloc sont ouvertes/fermées ici pour les trois chemins.
		boolean shield = hasDefault() && getEndBlock() == 0;
		writer.addLine(shield ? "if (true) {" : "{");
		var dispatch = buildConstantDispatch(mainblock);
		if (dispatch == null) {
			writeComparisonChain(mainblock, writer);
		} else if (dispatch.direct) {
			writeDirectDispatch(mainblock, writer, dispatch);
		} else {
			writeGuardedDispatch(mainblock, writer, dispatch);
		}
		writer.addLine("}"); // end block
	}

	/**
	 * Plan de dispatch en O(1).
	 *
	 * Le `switch` de LeekScript compare avec `eq()`, l'égalité lâche (`eq(1, "1")`
	 * est vrai), et ses labels peuvent être des expressions quelconques : d'où la
	 * chaîne de comparaisons linéaire du cas général. Mais dès que tous les labels
	 * sont des constantes d'un même genre et que le sujet est un entier ou une
	 * chaîne, `eq()` se réduit à l'égalité stricte — on peut alors émettre un vrai
	 * `switch` Java (tableswitch / lookupswitch / dispatch par hash sur String) et
	 * ne facturer qu'1 opération au lieu d'une par cas testé.
	 *
	 * Deux formes : {@link #writeDirectDispatch} quand le sujet est typé exactement
	 * `integer`/`string`, {@link #writeGuardedDispatch} quand il est dynamique (le
	 * cas d'un `var`) — un `instanceof` choisit alors entre le dispatch rapide et la
	 * chaîne `eq()`, qui reste seule à même de traiter les valeurs d'un autre type.
	 */
	private static class ConstantDispatch {
		/** Labels chaîne (`case "a":`) plutôt qu'entiers (`case 1:`). */
		final boolean string;
		/** Le sujet est déjà du bon type Java : pas besoin de garde `instanceof`. */
		final boolean direct;
		/** Labels Java déjà formatés, un paquet par case (indexé comme mCases). */
		final ArrayList<ArrayList<String>> labels = new ArrayList<>();
		/** Valeur injectée quand le sujet ne peut correspondre à aucun label (direct seulement), et son littéral Java. */
		String sentinel;
		int sentinelValue;

		ConstantDispatch(boolean string, boolean direct) {
			this.string = string;
			this.direct = direct;
		}
	}

	private static Expression unwrapParenthesis(Expression expression) {
		while (expression instanceof LeekParenthesis parenthesis) {
			expression = parenthesis.getExpression();
		}
		return expression;
	}

	/** Valeur d'un label entier constant, ou null si le label n'est pas une constante entière. */
	private static Long constantInt(Expression expression) {
		expression = unwrapParenthesis(expression);
		if (expression instanceof LeekNumber number) {
			return number.getType() == Type.INT ? number.getLongValue() : null;
		}
		// `case -(1):` : un moins unaire appliqué à un littéral (`case -1:` est un littéral).
		if (expression instanceof LeekExpression operation && operation.getOperator() == Operators.UNARY_MINUS && operation.getExpression2() != null) {
			var operand = unwrapParenthesis(operation.getExpression2());
			if (operand instanceof LeekNumber number && number.getType() == Type.INT) {
				return -number.getLongValue();
			}
		}
		return null;
	}

	private ConstantDispatch buildConstantDispatch(MainLeekBlock mainblock) {
		// Les labels d'un case `default:` sont ignorés partout (le `default` les
		// couvre déjà), exactement comme dans la chaîne de comparaisons.
		var labelled = new ArrayList<SwitchCase>();
		int defaults = 0;
		for (var c : mCases) {
			if (c.isDefault) defaults++;
			else if (!c.values.isEmpty()) labelled.add(c);
		}
		// Deux `default` donneraient un switch Java invalide ; sans label constant
		// il n'y a rien à dispatcher.
		if (defaults > 1 || labelled.isEmpty()) return null;

		// Genre des labels : tous entiers constants, ou tous chaînes littérales.
		boolean string = unwrapParenthesis(labelled.get(0).values.get(0)) instanceof LeekString;

		var type = mExpression.getType();
		boolean direct;
		if (type == (string ? Type.STRING : Type.INT)) {
			direct = true;
		} else if (type == Type.INT || type == Type.STRING || type == Type.REAL || type == Type.BOOL || type == Type.NULL) {
			// Sujet d'un type incompatible avec les labels : `eq()` lâche obligatoire
			// (eq(1.0, 1) est vrai), et une garde `instanceof` serait morte.
			return null;
		} else {
			direct = false;
		}

		var dispatch = new ConstantDispatch(string, direct);
		var seen = new LinkedHashSet<String>();

		for (var c : mCases) {
			var labels = new ArrayList<String>();
			if (!c.isDefault) {
				for (var value : c.values) {
					String label;
					if (string) {
						if (!(unwrapParenthesis(value) instanceof LeekString literal)) return null;
						label = literal.getJavaLiteral(mainblock);
						// Un NUL dans un label rendrait la sentinelle ambiguë (cf. stringSentinel).
						if (label.indexOf('\0') >= 0 || label.contains("\\0") || label.contains("\\u0000")) return null;
					} else {
						var constant = constantInt(value);
						if (constant == null) return null;
						// Java ne sait switcher que sur int : hors plage, on garde la chaîne.
						if (constant < Integer.MIN_VALUE || constant > Integer.MAX_VALUE) return null;
						label = String.valueOf(constant.intValue());
					}
					// Doublon, par valeur (`"\t"` et une tabulation sont deux littéraux d'une même chaîne) : la
					// chaîne retient le premier cas, alors qu'un switch Java refuserait de compiler
					if (!seen.add(string ? leekscript.compiler.bytecode.JTypes.javaStringValue(label) : label)) return null;
					labels.add(label);
				}
			}
			dispatch.labels.add(labels);
		}

		if (direct) {
			if (string) {
				dispatch.sentinel = stringSentinel();
			} else {
				dispatch.sentinelValue = intSentinel(seen);
				// Émis symboliquement : `-2147483648` en littéral est un cas particulier du JLS.
				dispatch.sentinel = dispatch.sentinelValue == Integer.MIN_VALUE ? "Integer.MIN_VALUE" : String.valueOf(dispatch.sentinelValue);
			}
		}
		return dispatch;
	}

	/** Un int qui n'est label d'aucun case (il en existe toujours un : les labels sont en nombre fini). */
	private static int intSentinel(Set<String> labels) {
		for (long value = Integer.MIN_VALUE; value <= Integer.MAX_VALUE; value++) {
			if (!labels.contains(String.valueOf((int) value))) return (int) value;
		}
		throw new IllegalStateException("switch: aucune sentinelle entière disponible");
	}

	/** Aucun label ne contient de NUL (vérifié dans buildConstantDispatch), donc "\0" ne peut collisionner. */
	private static String stringSentinel() {
		return "\"\\0\"";
	}

	/**
	 * Sujet déjà typé `integer` ou `string` : un seul `switch` Java, sans variable
	 * d'index intermédiaire et sans boxing du sujet.
	 */
	private void writeDirectDispatch(MainLeekBlock mainblock, JavaWriter writer, ConstantDispatch dispatch) {
		String swVar = "$sw" + writer.localId(mId);

		if (dispatch.string) {
			writer.addCode("String " + swVar + " = ");
			writer.getString(mainblock, mExpression, false);
		} else {
			writer.addCode("long " + swVar + " = ");
			writer.getInt(mainblock, mExpression, false);
		}
		writer.addLine(";", getLocation());

		if (writer.isOperationsEnabled() && mExpression.getOperations() > 0) {
			writer.addCounter(mExpression.getOperations());
		}
		// Le dispatch est en O(1) : 1 opération, quel que soit le nombre de cas.
		writer.addCounter(1);

		if (dispatch.string) {
			// Un sujet null ne correspond à aucun label (eq(null, "x") est faux) mais
			// ferait lever une NPE au switch Java : on le renvoie sur la sentinelle.
			writer.addLine("switch (" + swVar + " == null ? " + dispatch.sentinel + " : " + swVar + ") {");
		} else {
			String skVar = "$swk" + writer.localId(mId);
			// Hors plage int la troncature pourrait faire matcher un label par
			// accident : on détecte la perte et on renvoie sur la sentinelle.
			writer.addLine("int " + skVar + " = (int) " + swVar + ";");
			writer.addLine("switch (" + skVar + " == " + swVar + " ? " + skVar + " : " + dispatch.sentinel + ") {");
		}

		int index = 0;
		for (var c : mCases) {
			for (var label : dispatch.labels.get(index)) {
				writer.addLine("case " + label + ":");
			}
			if (c.isDefault) {
				writer.addLine("default:");
			}
			writer.addLine("{");
			writer.addCounter(1);
			c.body.writeJavaCode(mainblock, writer, false);
			writer.addLine("}");
			index++;
		}

		writer.addLine("}"); // end switch
	}

	/**
	 * Sujet dynamique (un `var`) : `instanceof` sur le type des labels. Si ça
	 * correspond, `eq()` se réduit à l'égalité stricte et un switch Java calcule
	 * l'index en O(1) ; sinon on retombe sur la chaîne, seule capable d'appliquer
	 * l'égalité lâche entre types différents. Les corps ne sont émis qu'une fois.
	 */
	private void writeGuardedDispatch(MainLeekBlock mainblock, JavaWriter writer, ConstantDispatch dispatch) {
		String swVar = "$sw" + writer.localId(mId);
		String siVar = "$si" + writer.localId(mId);
		String svVar = "$swv" + writer.localId(mId);

		writer.addCode("Object " + swVar + " = ");
		mExpression.writeJavaCode(mainblock, writer, false);
		writer.addLine(";", getLocation());

		if (writer.isOperationsEnabled() && mExpression.getOperations() > 0) {
			writer.addCounter(mExpression.getOperations());
		}

		writer.addLine("int " + siVar + " = -1;");
		writer.addLine("if (" + swVar + " instanceof " + (dispatch.string ? "String" : "Long") + " " + svVar + ") {");
		writer.addCounter(1);

		String selector;
		if (dispatch.string) {
			selector = svVar;
		} else {
			String skVar = "$swk" + writer.localId(mId);
			// Hors plage int, aucun label entier ne peut correspondre : on laisse
			// l'index à -1 plutôt que de risquer un match par troncature.
			writer.addLine("int " + skVar + " = (int) (long) " + svVar + ";");
			writer.addLine("if (" + skVar + " == (long) " + svVar + ")");
			selector = skVar;
		}
		writer.addLine("switch (" + selector + ") {");
		int index = 0;
		for (var c : mCases) {
			if (!dispatch.labels.get(index).isEmpty()) {
				for (var label : dispatch.labels.get(index)) {
					writer.addLine("case " + label + ":");
				}
				writer.addLine(siVar + " = " + index + "; break;");
			}
			index++;
		}
		writer.addLine("}");

		writer.addLine("} else {");
		writeIndexChain(mainblock, writer, swVar, siVar);
		writer.addLine("}");

		writeBodies(mainblock, writer, siVar);
	}

	/** Chemin général : labels non constants ou sujet de type incompatible, `eq()` obligatoire. */
	private void writeComparisonChain(MainLeekBlock mainblock, JavaWriter writer) {
		String swVar = "$sw" + writer.localId(mId);
		String siVar = "$si" + writer.localId(mId);

		// Store the switch expression in a temp variable
		writer.addCode("Object " + swVar + " = ");
		mExpression.writeJavaCode(mainblock, writer, false);
		writer.addLine(";", getLocation());

		if (writer.isOperationsEnabled() && mExpression.getOperations() > 0) {
			writer.addCounter(mExpression.getOperations());
		}

		writer.addLine("int " + siVar + " = -1;");
		writeIndexChain(mainblock, writer, swVar, siVar);
		writeBodies(mainblock, writer, siVar);
	}

	/**
	 * Chaîne if/else if calculant l'index du case retenu.
	 * Chaque comparaison coûte 1 op + les ops de l'expression du label, comme un if/else if.
	 */
	private void writeIndexChain(MainLeekBlock mainblock, JavaWriter writer, String swVar, String siVar) {
		boolean first = true;
		int index = 0;
		for (var c : mCases) {
			if (!c.isDefault) {
				if (first) {
					writer.addCode("if (");
					first = false;
				} else {
					writer.addCode("else if (");
				}
				// Compute operation cost: 1 per eq() + value expression ops
				int ops = 0;
				for (var v : c.values) {
					ops += 1 + v.getOperations();
				}
				if (writer.isOperationsEnabled() && ops > 0) {
					writer.addCode("ops(");
				}
				boolean firstValue = true;
				for (var v : c.values) {
					if (!firstValue) {
						writer.addCode(" || ");
					}
					writer.addCode("eq(" + swVar + ", ");
					v.writeJavaCode(mainblock, writer, false);
					writer.addCode(")");
					firstValue = false;
				}
				if (writer.isOperationsEnabled() && ops > 0) {
					writer.addCode(", " + ops + ")");
				}
				writer.addLine(") " + siVar + " = " + index + ";");
			}
			index++;
		}
	}

	/** Switch Java sur l'index calculé : le fallthrough et la position du `default` sont préservés. */
	private void writeBodies(MainLeekBlock mainblock, JavaWriter writer, String siVar) {
		writer.addLine("switch (" + siVar + ") {");

		int index = 0;
		for (var c : mCases) {
			if (c.isDefault) {
				writer.addLine("default: {");
			} else {
				writer.addLine("case " + index + ": {");
			}
			writer.addCounter(1);
			c.body.writeJavaCode(mainblock, writer, false);
			writer.addLine("}");
			index++;
		}

		writer.addLine("}"); // end switch
	}

	/**
	 * Le bytecode de writeJavaCode, tel que javac le compile : la même forme (chaîne de `eq()`,
	 * dispatch direct ou gardé), les switch Java en tableswitch / lookupswitch (cf
	 * BytecodeWriter.intSwitch), ceux sur une chaîne désucrés par `hashCode` (stringSwitch).
	 */
	@Override
	public void writeBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		if (mCases.stream().filter(c -> c.isDefault).count() > 1) throw new Unsupported("switch à deux default");
		if (mCases.stream().anyMatch(c -> !c.isDefault && c.values.isEmpty())) throw new Unsupported("case sans valeur");
		writer.openScope();
		var dispatch = buildConstantDispatch(mainblock);
		writer.line(getLocation());
		if (dispatch == null) {
			var sw = switchSubject(mainblock, writer, Object.class, writer.expr(mainblock, mExpression));
			var si = writer.declare(new Object(), int.class, "$si");
			writer.emitStatement(new JExpr.Assign(si, JExpr.of(-1)));
			indexChainBytecode(mainblock, writer, sw, si);
			bodiesByIndexBytecode(mainblock, writer, si);
		} else if (dispatch.direct) {
			directDispatchBytecode(mainblock, writer, dispatch);
		} else {
			guardedDispatchBytecode(mainblock, writer, dispatch);
		}
		writer.closeScope();
	}

	/** `T $sw = <sujet>;` sur la ligne du switch, puis le `ops(n)` du sujet sur la ligne suivante, sans repère. */
	private BytecodeWriter.LocalVar switchSubject(MainLeekBlock mainblock, BytecodeWriter writer, Class<?> type, JExpr value) {
		var sw = writer.declare(new Object(), type, "$sw");
		writer.emitStatement(new JExpr.Assign(sw, value));
		writer.noLine();
		if (mExpression.getOperations() > 0) writer.counter(mExpression.getOperations());
		return sw;
	}

	private void directDispatchBytecode(MainLeekBlock mainblock, BytecodeWriter writer, ConstantDispatch dispatch) {
		var sw = dispatch.string
			? switchSubject(mainblock, writer, String.class, writer.getString(mainblock, mExpression))
			: switchSubject(mainblock, writer, long.class, writer.getInt(mainblock, mExpression));
		writer.counter(1);
		var entries = newLabels(writer, mCases.size());
		var end = writer.newLabel();
		if (dispatch.string) {
			var selector = new JExpr.Cond(new JExpr.Binary("==", new JExpr.Read(sw), JExpr.nul()), JExpr.of("\0"), new JExpr.Read(sw));
			writer.stringSwitch(selector, stringCases(dispatch, entries, true), end);
		} else {
			var sk = writer.declare(new Object(), int.class, "$swk");
			writer.emitStatement(new JExpr.Assign(sk, new JExpr.Cast(int.class, new JExpr.Read(sw))));
			writer.emitValue(new JExpr.Cond(new JExpr.Binary("==", new JExpr.Read(sk), new JExpr.Read(sw)), new JExpr.Read(sk), JExpr.of(dispatch.sentinelValue)));
			Label otherwise = end;
			for (int i = 0; i < mCases.size(); i++) {
				if (mCases.get(i).isDefault) otherwise = entries[i];
			}
			writer.intSwitch(intCases(dispatch, entries), otherwise);
		}
		bodiesBytecode(mainblock, writer, entries, end);
	}

	/**
	 * `if ($sw instanceof Long $swv) { ops(1); <switch Java : $si = index> } else { <chaîne> }`, puis
	 * les corps par l'index. La variable du motif est déclarée avant le `if`, comme javac la remonte.
	 */
	private void guardedDispatchBytecode(MainLeekBlock mainblock, BytecodeWriter writer, ConstantDispatch dispatch) {
		var sw = switchSubject(mainblock, writer, Object.class, writer.expr(mainblock, mExpression));
		var si = writer.declare(new Object(), int.class, "$si");
		writer.emitStatement(new JExpr.Assign(si, JExpr.of(-1)));
		Class<?> type = dispatch.string ? String.class : Long.class;
		var sv = writer.declare(new Object(), type, "$swv");
		var otherwise = writer.newLabel();
		var end = writer.newLabel();
		writer.jump(new JExpr.InstanceOf(new JExpr.Read(sw), type), false, otherwise);
		writer.emitStatement(new JExpr.Assign(sv, new JExpr.Cast(type, new JExpr.Read(sw))));
		writer.counter(1);
		writer.openScope();
		var mapped = writer.newLabel();
		var entries = newLabels(writer, mCases.size());
		if (dispatch.string) {
			writer.stringSwitch(new JExpr.Read(sv), stringCases(dispatch, entries, false), mapped);
		} else {
			var sk = writer.declare(new Object(), int.class, "$swk");
			writer.emitStatement(new JExpr.Assign(sk, new JExpr.Cast(int.class, new JExpr.Cast(long.class, new JExpr.Read(sv)))));
			writer.jump(new JExpr.Binary("==", new JExpr.Read(sk), new JExpr.Cast(long.class, new JExpr.Read(sv))), false, mapped);
			writer.emitValue(new JExpr.Read(sk));
			writer.intSwitch(intCases(dispatch, entries), mapped);
		}
		int lastLabelled = -1;
		for (int i = 0; i < mCases.size(); i++) {
			if (!dispatch.labels.get(i).isEmpty()) lastLabelled = i;
		}
		for (int i = 0; i <= lastLabelled; i++) {
			if (dispatch.labels.get(i).isEmpty()) continue;
			writer.bind(entries[i]);
			writer.emitStatement(new JExpr.Assign(si, JExpr.of(i)));
			// `$si = i; break;` : javac retire le break du dernier cas, un goto vers l'instruction suivante
			if (i < lastLabelled) writer.goto_(mapped);
		}
		writer.bind(mapped);
		writer.closeScope();
		writer.goto_(end);
		writer.bind(otherwise);
		indexChainBytecode(mainblock, writer, sw, si);
		writer.bind(end);
		bodiesByIndexBytecode(mainblock, writer, si);
	}

	/** writeIndexChain : `if (ops(eq($sw, v1) || eq($sw, v2), n)) $si = index; else if (…)`, une ligne sans repère par cas. */
	private void indexChainBytecode(MainLeekBlock mainblock, BytecodeWriter writer, BytecodeWriter.LocalVar sw, BytecodeWriter.LocalVar si) {
		var end = writer.newLabel();
		int last = -1;
		for (int i = 0; i < mCases.size(); i++) {
			if (!mCases.get(i).isDefault) last = i;
		}
		for (int i = 0; i <= last; i++) {
			var c = mCases.get(i);
			if (c.isDefault) continue;
			writer.noLine();
			JExpr test = null;
			int ops = 0;
			for (var v : c.values) {
				ops += 1 + v.getOperations();
				JExpr eq = JExpr.call("eq", new JExpr.Read(sw), writer.expr(mainblock, v));
				test = test == null ? eq : new JExpr.Binary("||", test, eq);
			}
			if (writer.isOperationsEnabled()) test = JExpr.call("ops", test, JExpr.of(ops));
			var next = i == last ? end : writer.newLabel();
			writer.jump(test, false, next);
			writer.emitStatement(new JExpr.Assign(si, JExpr.of(i)));
			if (i < last) {
				writer.goto_(end);
				writer.bind(next);
			}
		}
		if (last >= 0) writer.bind(end);
	}

	/** writeBodies : `switch ($si) { case i: { ops(1); corps } … default: … }`. */
	private void bodiesByIndexBytecode(MainLeekBlock mainblock, BytecodeWriter writer, BytecodeWriter.LocalVar si) {
		writer.noLine();
		if (mCases.isEmpty()) {
			// `switch ($si) {}` : javac charge le sélecteur et le dépile
			writer.emitStatement(new JExpr.Read(si));
			return;
		}
		writer.emitValue(new JExpr.Read(si));
		var entries = newLabels(writer, mCases.size());
		var end = writer.newLabel();
		Label otherwise = end;
		var cases = new ArrayList<java.lang.classfile.instruction.SwitchCase>();
		for (int i = 0; i < mCases.size(); i++) {
			if (mCases.get(i).isDefault) otherwise = entries[i];
			else cases.add(java.lang.classfile.instruction.SwitchCase.of(i, entries[i]));
		}
		writer.intSwitch(cases, otherwise);
		bodiesBytecode(mainblock, writer, entries, end);
	}

	/**
	 * Les corps dans l'ordre, chacun `{ ops(1); … }` (le fallthrough passe au suivant) ; un `break`
	 * vise `end`. La suite est vivante, comme pour javac, si le dernier corps s'y termine, si un
	 * `break` y saute, ou sans `default` (le switch Java y envoie les valeurs sans cas).
	 */
	private void bodiesBytecode(MainLeekBlock mainblock, BytecodeWriter writer, Label[] entries, Label end) {
		var outer = writer.enclosingLoop();
		writer.pushLoop(new BytecodeWriter.Loop(end, outer == null ? null : outer.continueLabel()));
		for (int i = 0; i < mCases.size(); i++) {
			writer.bind(entries[i]);
			writer.pendingLine();
			writer.counter(1);
			mCases.get(i).body.writeBlockBytecode(mainblock, writer);
		}
		writer.popLoop();
		if (writer.isAlive() || writer.jumpedTo(end) || !hasDefault()) writer.bind(end);
	}

	/** Les cas Java d'un dispatch sur entiers : chaque label vers l'entrée de son case. */
	private List<java.lang.classfile.instruction.SwitchCase> intCases(ConstantDispatch dispatch, Label[] entries) {
		var cases = new ArrayList<java.lang.classfile.instruction.SwitchCase>();
		for (int i = 0; i < mCases.size(); i++) {
			for (var label : dispatch.labels.get(i)) cases.add(java.lang.classfile.instruction.SwitchCase.of(Integer.parseInt(label), entries[i]));
		}
		return cases;
	}

	/** Les cas Java d'un dispatch sur chaînes, dans l'ordre du source ; `withDefault` : le `default:` y compte. */
	private List<BytecodeWriter.StringCase> stringCases(ConstantDispatch dispatch, Label[] entries, boolean withDefault) {
		var cases = new ArrayList<BytecodeWriter.StringCase>();
		for (int i = 0; i < mCases.size(); i++) {
			for (var label : dispatch.labels.get(i)) cases.add(new BytecodeWriter.StringCase(JTypes.javaStringValue(label), entries[i]));
			if (withDefault && mCases.get(i).isDefault) cases.add(new BytecodeWriter.StringCase(null, entries[i]));
		}
		return cases;
	}

	private static Label[] newLabels(BytecodeWriter writer, int count) {
		var labels = new Label[count];
		for (int i = 0; i < count; i++) labels[i] = writer.newLabel();
		return labels;
	}

	@Override
	public boolean isBreakable() {
		return true;
	}

	/**
	 * Un `break` écrit dans un case vise ce switch. Pas de `capturesContinue` en
	 * regard : un `continue`, lui, vise toujours la boucle englobante.
	 */
	@Override
	public boolean capturesBreak() {
		return true;
	}

	/** Les corps de case ne sont pas dans mInstructions : sans ça la traversée les rate. */
	@Override
	public List<AbstractLeekBlock> getNestedBlocks() {
		var blocks = new ArrayList<AbstractLeekBlock>(mCases.size());
		for (var c : mCases) {
			blocks.add(c.body);
		}
		return blocks;
	}

	@Override
	public int getEndBlock() {
		// Le switch « retourne toujours » si : il a un default, chaque case retourne,
		// et aucun break n'en sort — un `if (x) break` avant un return suffit à le
		// rendre terminable normalement, et javac exigerait alors un return après.
		// Lu aussi par writeJavaCode pour décider du bouclier `if (true)`.
		for (var c : mCases) {
			// Seul le `break` compte ici : un `continue` dans un case vise la boucle
			// englobante, il ne fait pas sortir du switch.
			if (c.body.getEndBlock() != 1 || containsAbruptExit(c.body, true, false)) return 0;
		}
		return hasDefault() ? 1 : 0;
	}

	private boolean hasDefault() {
		for (var c : mCases) {
			if (c.isDefault) return true;
		}
		return false;
	}

	@Override
	public Location getLocation() {
		return token.getLocation();
	}

	@Override
	public int getNature() {
		return 0;
	}

	@Override
	public Type getType() {
		return Type.VOID;
	}

	@Override
	public String toString() {
		return null;
	}

	@Override
	public boolean validExpression(WordCompiler compiler, MainLeekBlock mainblock) throws LeekExpressionException {
		return false;
	}
}
