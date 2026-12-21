package leekscript.compiler.expression;

import leekscript.common.LanguageFeature;
import leekscript.common.MapType;
import leekscript.common.Type;
import leekscript.common.Type.CastType;
import leekscript.compiler.AnalyzeError;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.Location;
import leekscript.compiler.NarrowingInfo;
import leekscript.compiler.Token;
import leekscript.compiler.VarInference;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.AnalyzeError.AnalyzeErrorLevel;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.LeekVariable.VariableType;
import leekscript.runner.AI;
import leekscript.runner.values.ArrayLeekValue;
import leekscript.runner.values.PrimitiveArrayLeekValue.Update;
import leekscript.common.ArrayType;
import leekscript.common.ClassType;
import leekscript.common.Error;
import leekscript.common.LegacyArrayType;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;
import leekscript.compiler.bytecode.Unsupported;
import java.util.List;
import java.util.ArrayList;

public class LeekArrayAccess extends Expression {

	private Expression mTabular;
	private Expression mCase;
	private boolean mLeftValue = false;
	private Token colon;
	private Expression endIndex;
	private Token closingBracket;
	private Token colon2;
	private Expression stride;
	// `analyze()` pose le vrai type, mais l'éditeur interroge aussi des arbres qui
	// n'ont jamais été analysés (une IA dont l'analyse a échoué ou expiré reste en
	// cache côté démon, tokens posés). `getType()` ne doit jamais rendre null : tout
	// le compilateur le déréférence sans test, comme les autres expressions qui
	// partent déjà de ANY.
	private Type type = Type.ANY;
	private boolean optional = false; // accès indexé optionnel `a?[b]`
	private boolean nullTested = false; // lu par `??` ou `?:`, cf setNullTested
	private Type warningType = null; // cf getWarningType
	private boolean strict; // cf setReturnsObject
	private boolean resultDiscarded; // cf setResultDiscarded

	public LeekArrayAccess(Token openingBracket) {
		openingBracket.setExpression(this);
	}

	public void setOptional(boolean optional) {
		this.optional = optional;
	}

	public boolean isOptional() {
		return optional;
	}

	/**
	 * Case lue par `??`, `?:` ou `?[` : hors bornes, une case vaut null même quand son type l'exclut (une
	 * case de tableau en strict). Sans ce null dans son type, l'opérateur se compilerait comme inutile.
	 */
	public void setNullTested() {
		this.nullTested = true;
	}

	public void setTabular(Expression tabular) {
		mTabular = tabular;
	}

	public void setCase(Expression caseexp) {
		mCase = caseexp;
	}

	public void setColon(Token colon) {
		this.colon = colon;
		if (this.colon != null) {
			colon.setExpression(this);
		}
	}

	public void setEndIndex(Expression endIndex) {
		this.endIndex = endIndex;
	}

	public void setColon2(Token colon2) {
		this.colon2 = colon2;
		if (this.colon2 != null) {
			this.colon2.setExpression(this);
		}
	}

	public void setStride(Expression stride) {
		this.stride = stride;
	}

	public void setClosingBracket(Token closingBracket) {
		this.closingBracket = closingBracket;
		closingBracket.setExpression(this);
	}

	/** `t[i]`, ni tranche ni `?[`. */
	public boolean isPlainIndex() {
		return colon == null && endIndex == null && stride == null && mCase != null && !optional;
	}

	public Expression getTabular() {
		return mTabular;
	}

	public Expression getCase() {
		return mCase;
	}

	/**
	 * Lecture `m[k]` sous `mapContainsKey(m, k)` (strict, LS4+), ou case d'une telle lecture
	 * (`m[k][j]`) : type des valeurs sans le null d'une clé absente. Il devient le type de la
	 * lecture quand la map ne peut pas contenir null (NarrowingInfo.narrowsEntryType) ; sinon il
	 * ne sert qu'à taire les avertissements, getType et le Java n'en tenant pas compte.
	 */
	@Override
	public Type getWarningType() {
		return warningType != null ? warningType : type;
	}

	@Override
	public int getNature() {
		return TABULAR_VALUE;
	}

	@Override
	public Type getType() {
		return type;
	}

	@Override
	public String toString() {
		return (mTabular == null ? "null" : mTabular.toString()) + "["
			+ (mCase != null ? mCase.toString() : "")
			+ (colon != null ? ":" : "")
			+ (endIndex != null ? endIndex.toString() : "")
			+ (colon2 != null ? ":" : "")
			+ (stride != null ? stride.toString() : "")
		+ "]";
	}

	@Override
	public boolean validExpression(WordCompiler compiler, MainLeekBlock mainblock) throws LeekExpressionException {
		// On doit vérifier qu'on a affaire : soit à une expression tabulaire, soit à une variable, soit à une globale
		// throw new LeekExpressionException(this, "Ce n'est pas un tableau valide");
		if (!mTabular.isLeftValue()) {
			mLeftValue = false;
		}

		// Sinon on valide simplement les deux expressions
		mTabular.validExpression(compiler, mainblock);
		if (mCase != null) {
			mCase.validExpression(compiler, mainblock);
		}
		if (endIndex != null) {
			endIndex.validExpression(compiler, mainblock);
		}
		if (stride != null) {
			stride.validExpression(compiler, mainblock);
		}
		return true;
	}

	@Override
	public void preAnalyze(WordCompiler compiler) throws LeekCompilerException {
		mTabular.preAnalyze(compiler);
		LeekVariable.addEntryPreservingUse(mTabular); // lire ou écrire une case ne retire aucune clé
		if (mCase != null) {
			mCase.preAnalyze(compiler);
		}
		if (endIndex != null) {
			endIndex.preAnalyze(compiler);
		}
		if (stride != null) {
			stride.preAnalyze(compiler);
		}
		if (colon == null && endIndex == null && stride == null) {
			compiler.getMainBlock().varInference(compiler).index(mTabular, mCase);
		}
	}

	@Override
	public void analyze(WordCompiler compiler) throws LeekCompilerException {

		strict = compiler.getMainBlock().isStrict();
		warningType = null;
		// `a[i]?[j]` : `?[` teste lui-même la case qu'il indexe
		if (optional) LeekExpression.markNullTested(mTabular);
		mTabular.analyze(compiler);
		operations = mTabular.getOperations();

		// Vérification du type du tableau (`?[` accepte un tableau null)
		var tabularType = optional ? mTabular.getType().assertNotNull() : mTabular.getType();
		if (compiler.getMainBlock().isStrict() && !tabularType.isIndexable()) {
			if (!mTabular.getWarningType().isIndexable()) {
				compiler.addError(new AnalyzeError(mTabular.getLocation(), AnalyzeErrorLevel.WARNING, Error.MAY_NOT_BE_INDEXABLE, new String[] {
					mTabular.toString(),
					mTabular.getType().toString()
				}));
			}
		} else if (!mTabular.getType().canBeIndexable()) {
			var level = compiler.getMainBlock().isStrict() ? AnalyzeErrorLevel.ERROR : AnalyzeErrorLevel.WARNING;
			compiler.addError(new AnalyzeError(mTabular.getLocation(), level, Error.NOT_INDEXABLE, new String[] {
				mTabular.toString(),
				mTabular.getType().toString()
			}));
		}

		if (mCase != null) {
			mCase.analyze(compiler);
			operations += mCase.getOperations();
		}
		if (endIndex != null) {
			endIndex.analyze(compiler);
			operations += endIndex.getOperations();
		}
		if (stride != null) {
			stride.analyze(compiler);
			operations += stride.getOperations();
		}

		// Vérification du type de clé
		if (mCase != null) {
			var keyType = mTabular.getType().key();
			var cast = NarrowingInfo.warningCast(keyType, mCase);
			if (cast == CastType.INCOMPATIBLE) {
				compiler.addError(new AnalyzeError(mCase.getLocation(), AnalyzeErrorLevel.WARNING, Error.INCOMPATIBLE_TYPE, new String[] {
					mCase.getType().toString(),
					keyType.toString(),
				}));
			} else if (compiler.getMainBlock().isStrict() && cast.ordinal() >= CastType.UNSAFE_DOWNCAST.ordinal()) {
				compiler.addError(new AnalyzeError(mCase.getLocation(), AnalyzeErrorLevel.WARNING, Error.DANGEROUS_CONVERSION, new String[] {
					mCase.getType().toString(),
					keyType.toString(),
				}));
			}
		}

		boolean presentEntry = false; // case de map dont la présence est prouvée
		if (colon != null) {
			this.type = mTabular.getType();
		} else {
			var version = compiler.getMainBlock().getVersion();
			var key = mCase instanceof LeekString ls ? ls.getText() : null;
			this.type = mTabular.getType().elementAccess(version, strict, key);
			// LS4+ : avant, un paramètre `@` réécrit la variable passée, mapContainsKey peut être redéfinie
			if (strict && version >= 4 && mCase != null && !optional) {
				warningType = NarrowingInfo.presentEntryType(compiler.getCurrentBlock(), mTabular, mCase);
				if (warningType == null) {
					var tabular = mTabular.getWarningType();
					if (tabular != mTabular.getType()) warningType = tabular.elementAccess(version, strict, key);
				} else if (!mLeftValue && NarrowingInfo.narrowsEntryType(mTabular)) {
					this.type = warningType; // une case lue ne vaut jamais null ; une case écrite garde son type
					presentEntry = true;
				}
			}
		}

		// Accès indexé optionnel `a?[b]` : identique à `a[b]` au runtime (l'indexation
		// renvoie déjà null pour un conteneur null ou un index hors bornes), mais le
		// résultat est explicitement typé `element | null`. Utile surtout en mode
		// strict, où `a[b]` est sinon typé non-null. Résultat nullable ⇒ pas une lvalue.
		// Une case lue par `??` ou `?:` aussi (cf setNullTested), sauf une case de map présente.
		// Une case d'un tableau vide au départ (élément void) peut tenir n'importe quoi : any.
		if (optional || nullTested && !presentEntry && !this.type.canBeNull()) {
			this.type = this.type == Type.VOID ? Type.ANY : Type.compound(this.type, Type.NULL);
		}
	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		if (mTabular.getType() == Type.STRING) {
			// Accès indexé sur une chaîne : caractère ou sous-chaîne (comme les listes)
			if (colon != null) {
				if (mCase != null && endIndex != null) {
					writer.addCode("rangeString(");
				} else if (mCase != null) {
					writer.addCode("rangeString_start(");
				} else if (endIndex != null) {
					writer.addCode("rangeString_end(");
				} else {
					writer.addCode("rangeString_all(");
				}
				writer.getString(mainblock, mTabular, false); // un champ affiné en string est lu en Object
				if (mCase != null) {
					writer.addCode(", ");
					mCase.writeJavaCode(mainblock, writer, false);
				}
				if (endIndex != null) {
					writer.addCode(", ");
					endIndex.writeJavaCode(mainblock, writer, false);
				}
				if (stride != null) {
					writer.addCode(", ");
					stride.writeJavaCode(mainblock, writer, false);
				}
				writer.addCode(")");
			} else {
				writer.addCode("getString(");
				writer.getString(mainblock, mTabular, false);
				writer.addCode(", ");
				mCase.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
			}
			return;
		}
		if (colon != null) {
			// Type ANY : la valeur peut être un tableau, un intervalle ou une chaîne
			// au runtime, on dispatche donc dynamiquement (rangeDynamic retourne une
			// chaîne pour les strings, un tableau sinon).
			var prefix = mTabular.getType() == Type.ANY ? "rangeDynamic" : "range";
			if (mCase != null && endIndex != null) {
				writer.addCode(prefix + "(");
			} else if (mCase != null) {
				writer.addCode(prefix + "_start(");
			} else if (endIndex != null) {
				writer.addCode(prefix + "_end(");
			} else {
				writer.addCode(prefix + "_all(");
			}
			mTabular.writeJavaCode(mainblock, writer, false);
			if (mCase != null) {
				writer.addCode(", ");
				mCase.writeJavaCode(mainblock, writer, false);
			}
			if (endIndex != null) {
				writer.addCode(", ");
				endIndex.writeJavaCode(mainblock, writer, false);
			}
			if (stride != null) {
				writer.addCode(", ");
				stride.writeJavaCode(mainblock, writer, false);
			}
			writer.addCode(")");
		} else if (primitiveRead(mainblock)) {
			writePrimitiveCall(mainblock, writer, "get", null, null);
		} else if (declaredThisField() != null) {
			// Champ d'instance déclaré : même code que `this.champ`. Tout autre nom passe par
			// l'accès dynamique, sinon javac le résoudrait dans la portée Java de la classe générée.
			writer.addCode(LeekVariable.qualifiedField(mainblock, declaredThisField()));
		} else if (mTabular.getType() instanceof LegacyArrayType) {
			writer.writeCastReceiver(mainblock, mTabular);
			writer.addCode("." + indexed(mainblock, "get") + "(");
			mCase.writeJavaCode(mainblock, writer, false);
			writer.addCode(")");
		} else if (mTabular.getType() instanceof ArrayType || mTabular.getType() instanceof MapType) {
			var close = "";
			if (type != Type.ANY) {
				if (parenthesis) writer.addCode("(");
				if (type.isPrimitive()) {
					writer.addCode("(" + type.getJavaPrimitiveName(mainblock.getVersion()) + ") ");
				}
				close = writer.openCastObject(type.getJavaName(mainblock.getVersion()));
			}
			writer.writeCastReceiver(mainblock, mTabular);
			writer.addCode(".get(");
			mCase.writeJavaCode(mainblock, writer, false);
			writer.addCode(")" + close);
			if (type != Type.ANY) {
				if (parenthesis) writer.addCode(")");
			}
		} else {
			if (this.type != Type.ANY) {
				if (parenthesis) writer.addCode("(");
				writer.addCode("(" + this.type.getJavaName(mainblock.getVersion()) + ") ");
			}
			writer.addCode(indexed(mainblock, "get") + "(");
			mTabular.writeJavaCode(mainblock, writer, false);
			writer.addCode(", ");
			mCase.writeJavaCode(mainblock, writer, false);
			writer.addCode(", ");
			writer.addCode(mainblock.getWordCompiler().getCurrentClassVariable());
			writer.addCode(")");
			if (this.type != Type.ANY) {
				if (parenthesis) writer.addCode(")");
			}
		}
	}

	@Override
	public JExpr toBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		if (colon != null) {
			boolean string = mTabular.getType() == Type.STRING;
			var prefix = string ? "rangeString" : mTabular.getType() == Type.ANY ? "rangeDynamic" : "range";
			var name = mCase != null && endIndex != null ? prefix : mCase != null ? prefix + "_start" : endIndex != null ? prefix + "_end" : prefix + "_all";
			var arguments = new java.util.ArrayList<JExpr>();
			arguments.add(string ? writer.getString(mainblock, mTabular) : writer.expr(mainblock, mTabular));
			if (mCase != null) arguments.add(writer.expr(mainblock, mCase));
			if (endIndex != null) arguments.add(writer.expr(mainblock, endIndex));
			if (stride != null) arguments.add(writer.expr(mainblock, stride));
			return new JExpr.Call(null, name, arguments);
		}
		if (mTabular.getType() == Type.STRING) {
			return JExpr.call("getString", writer.getString(mainblock, mTabular), writer.expr(mainblock, mCase));
		}
		if (primitiveRead(mainblock)) return primitiveCall(mainblock, writer, "get", null, null);
		// `this['champ']` d'un champ déclaré : le champ Java, comme `this.champ` ; tout autre nom, l'accès dynamique
		var thisField = declaredThisField();
		if (thisField != null) return new JExpr.Read(LeekVariable.bytecodeField(mainblock, writer, thisField));
		if (mTabular.getType() instanceof LegacyArrayType) {
			return new JExpr.Call(writer.castReceiver(mainblock, mTabular), indexed(mainblock, "get"), List.of(writer.expr(mainblock, mCase)));
		}
		if (mTabular.getType() instanceof ArrayType || mTabular.getType() instanceof MapType) {
			JExpr e = new JExpr.Call(writer.castReceiver(mainblock, mTabular), "get", List.of(writer.expr(mainblock, mCase)));
			if (type != Type.ANY) {
				e = writer.castObject(type.getJavaName(mainblock.getVersion()), e);
				if (type.isPrimitive()) e = new JExpr.Cast(writer.primitiveClass(type), e);
			}
			return e;
		}
		JExpr e = JExpr.call(indexed(mainblock, "get"), writer.expr(mainblock, mTabular), writer.expr(mainblock, mCase), writer.classVariable(mainblock));
		if (this.type != Type.ANY) e = new JExpr.Cast(writer.javaClass(this.type), e);
		return e;
	}

	@Override
	public void compileL(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		// assert(mLeftValue && !mTabular.nullable());
		writer.addCode("getBox(");
		mTabular.writeJavaCode(mainblock, writer, false);
		writer.addCode(", ");
		mCase.writeJavaCode(mainblock, writer, false);
		writer.addCode(")");
	}

	@Override
	public void compileSet(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		// assert(mLeftValue && !mTabular.nullable());
		if (primitiveValue(mainblock, expr)) {
			writePrimitiveCall(mainblock, writer, "set", expr, null);
			return;
		}

		// La valeur renvoyée par .set()/.put() est la valeur *coercée* stockée dans le
		// conteneur : son type est celui de l'élément, pas celui de l'expression de droite.
		// Caster le résultat vers expr.getType() génère du Java invalide quand les deux
		// diffèrent (ex : une expression real stockée dans un Map<integer, integer> :
		// MapLeekValue.set renvoie un Long, et (Double) Long ne compile pas).
		Type castType = expr.getType();
		if (mTabular.getType() instanceof ArrayType at) {
			castType = at.element();
		} else if (mTabular.getType() instanceof MapType mt) {
			castType = mt.element();
		}
		if (castType != Type.ANY && mainblock.isStrict()) {
			if (parenthesis) writer.addCode("(");
			if (castType.isPrimitive()) {
				writer.addCode("(" + castType.getJavaPrimitiveName(mainblock.getVersion()) + ") ");
			}
			writer.addCode("(" + castType.getJavaName(mainblock.getVersion()) + ") ");
		}
		if (mTabular.getType() instanceof ArrayType at) {
			writer.writeCastReceiver(mainblock, mTabular);
			// v1-3 : le runtime est LegacyArrayLeekValue, qui n'a que put()
			// (sémantique legacy : clé associative, croissance).
			if (mainblock.isStrict() || mainblock.getVersion() <= 3) {
				writer.addCode(".put(");
			} else {
				writer.addCode(".putv4(");
			}
			mCase.writeJavaCode(mainblock, writer, false);
			writer.addCode(", ");
			writer.writeCoercedElement(mainblock, at.element(), expr);
			writer.addCode(")");
		} else if (mTabular.getType() instanceof MapType mt) {
			writer.writeCastReceiver(mainblock, mTabular);
			writer.addCode(".set(");
			writer.writeElement(mainblock, mt.key(), mCase);
			writer.addCode(", ");
			writer.writeCoercedElement(mainblock, mt.element(), expr);
			writer.addCode(")");
		} else {
			if (mainblock.isStrict()) {
				writer.addCode("put(");
			} else {
				writer.addCode(indexed(mainblock, "putv4") + "(");
			}
			mTabular.writeJavaCode(mainblock, writer, false);
			writer.addCode(", ");
			mCase.writeJavaCode(mainblock, writer, false);
			writer.addCode(", ");
			expr.writeJavaCode(mainblock, writer, false);
			writer.addCode(", " + mainblock.getWordCompiler().getCurrentClassVariable() + ")");
		}
		if (castType != Type.ANY && mainblock.isStrict()) {
			if (parenthesis) writer.addCode(")");
		}
	}


	// ---- Backend bytecode : écriture d'une case ----

	@Override
	public JExpr bytecodeAssign(MainLeekBlock mainblock, BytecodeWriter writer, int operator, Expression value) {
		switch (operator) {
			case Operators.ASSIGN: return bytecodeSet(mainblock, writer, value);
			case Operators.COALESCE_ASSIGN: return bytecodeCoalesceEq(mainblock, writer, value);
			case Operators.INCREMENT: return bytecodeIncrement(mainblock, writer, "put_inc", Update.INC);
			case Operators.PRE_INCREMENT: return bytecodeIncrement(mainblock, writer, "put_pre_inc", Update.PRE_INC);
			case Operators.DECREMENT: return bytecodeIncrement(mainblock, writer, "put_dec", Update.DEC);
			case Operators.PRE_DECREMENT: return bytecodeIncrement(mainblock, writer, "put_pre_dec", Update.PRE_DEC);
			case Operators.ADDASSIGN: return bytecodeArithmetic(mainblock, writer, value, "put_add_eq", AI.ArithmeticOperation.ADD);
			case Operators.MINUSASSIGN: return bytecodeArithmetic(mainblock, writer, value, "put_sub_eq", AI.ArithmeticOperation.SUB);
			case Operators.MULTIPLIEASSIGN: return bytecodeArithmetic(mainblock, writer, value, "put_mul_eq", AI.ArithmeticOperation.MUL);
			case Operators.MODULUSASSIGN: return bytecodeArithmetic(mainblock, writer, value, "put_mod_eq", AI.ArithmeticOperation.MOD);
			case Operators.DIVIDEASSIGN: return bytecodeArithmetic(mainblock, writer, value, "put_div_eq", AI.ArithmeticOperation.DIV);
			case Operators.POWERASSIGN: return bytecodeArithmetic(mainblock, writer, value, "put_pow_eq", AI.ArithmeticOperation.POW);
			case Operators.INTEGER_DIVISION_EQ: return bytecodeBit(mainblock, writer, value, "put_intdiv_eq", AI.BitOperation.INTDIV);
			case Operators.BITOR_ASSIGN: return bytecodeBit(mainblock, writer, value, "put_bor_eq", AI.BitOperation.BOR);
			case Operators.BITAND_ASSIGN: return bytecodeBit(mainblock, writer, value, "put_band_eq", AI.BitOperation.BAND);
			case Operators.BITXOR_ASSIGN: return bytecodeBit(mainblock, writer, value, "put_bxor_eq", AI.BitOperation.BXOR);
			case Operators.SHIFT_LEFT_ASSIGN: return bytecodeBit(mainblock, writer, value, "put_shl_eq", AI.BitOperation.SHL);
			case Operators.SHIFT_RIGHT_ASSIGN: return bytecodeBit(mainblock, writer, value, "put_shr_eq", AI.BitOperation.SHR);
			case Operators.SHIFT_UNSIGNED_RIGHT_ASSIGN: return bytecodeBit(mainblock, writer, value, "put_ushr_eq", AI.BitOperation.USHR);
		}
		throw new Unsupported("affectation de case " + operator);
	}

	/**
	 * `get`, `put` ou `putv4`, suffixé de `Long` (AI, LegacyArrayLeekValue) quand l'indice est un `long` Java : ils s'en
	 * servent sans l'emballer. v1 : une variable entière rangée sans Box ; v2-v4 non strict : toute expression entière
	 * dont le Java est primitif (coupé avec l'inférence, cf VarInference.enabledIn).
	 */
	private String indexed(MainLeekBlock mainblock, String method) {
		if (mCase.getType() != Type.INT) return method;
		int version = mainblock.getVersion();
		boolean primitive = version == 1 ? LeekVariable.isUnboxedV1(mCase)
			: VarInference.beforeV5(version) && VarInference.enabledIn(version, mainblock.isStrict()) && JavaWriter.writesPrimitive(mCase);
		return primitive ? method + "Long" : method;
	}

	@Override
	public JExpr bytecodeL(MainLeekBlock mainblock, BytecodeWriter writer) {
		return JExpr.call("getBox", writer.expr(mainblock, mTabular), writer.expr(mainblock, mCase));
	}

	@Override
	public JExpr bytecodeSetCopy(MainLeekBlock mainblock, BytecodeWriter writer, Expression expr) {
		JExpr e;
		if (mTabular.getType() instanceof ArrayType at) {
			e = new JExpr.Call(writer.castReceiver(mainblock, mTabular), "put", List.of(writer.expr(mainblock, mCase), writer.coercedElement(mainblock, at.element(), expr)));
		} else if (mTabular.getType() instanceof MapType mt) {
			e = new JExpr.Call(writer.castReceiver(mainblock, mTabular), "set", List.of(writer.expr(mainblock, mCase), writer.coercedElement(mainblock, mt.element(), expr)));
		} else {
			e = JExpr.call(indexed(mainblock, "put"), writer.expr(mainblock, mTabular), writer.expr(mainblock, mCase), writer.expr(mainblock, expr), writer.classVariable(mainblock));
		}
		if (expr.getType() != Type.ANY) e = new JExpr.Cast(writer.javaClass(expr.getType()), e);
		return e;
	}

	private JExpr bytecodeSet(MainLeekBlock mainblock, BytecodeWriter writer, Expression expr) {
		if (primitiveValue(mainblock, expr)) return primitiveCall(mainblock, writer, "set", expr, null);
		Type castType = expr.getType();
		if (mTabular.getType() instanceof ArrayType at) castType = at.element();
		else if (mTabular.getType() instanceof MapType mt) castType = mt.element();
		JExpr e;
		if (mTabular.getType() instanceof ArrayType at) {
			var method = mainblock.isStrict() || mainblock.getVersion() <= 3 ? "put" : "putv4";
			e = new JExpr.Call(writer.castReceiver(mainblock, mTabular), method, List.of(writer.expr(mainblock, mCase), writer.coercedElement(mainblock, at.element(), expr)));
		} else if (mTabular.getType() instanceof MapType mt) {
			e = new JExpr.Call(writer.castReceiver(mainblock, mTabular), "set", List.of(writer.element(mainblock, mt.key(), mCase), writer.coercedElement(mainblock, mt.element(), expr)));
		} else {
			e = JExpr.call(mainblock.isStrict() ? "put" : indexed(mainblock, "putv4"), writer.expr(mainblock, mTabular), writer.expr(mainblock, mCase), writer.expr(mainblock, expr), writer.classVariable(mainblock));
		}
		if (castType != Type.ANY && mainblock.isStrict()) {
			e = new JExpr.Cast(writer.javaClass(castType), e);
			if (castType.isPrimitive()) e = new JExpr.Cast(writer.primitiveClass(castType), e);
		}
		return e;
	}

	private JExpr bytecodeBit(MainLeekBlock mainblock, BytecodeWriter writer, Expression expr, String helper, AI.BitOperation operation) {
		var element = getType().assertNotNull();
		boolean converted = element == Type.BOOL || element == Type.REAL
			|| element == Type.BIG_INT && isMapCell() && expr.getType().assertNotNull() == Type.INT;
		return bytecodeOperation(mainblock, writer, expr, helper, "put_bit_eq", operation, converted ? element : null);
	}

	private JExpr bytecodeArithmetic(MainLeekBlock mainblock, BytecodeWriter writer, Expression expr, String helper, AI.ArithmeticOperation operation) {
		var update = primitiveUpdate(mainblock, expr, operation);
		if (update != null) return primitiveCall(mainblock, writer, "update", expr, update);
		var element = getType().assertNotNull();
		var cell = element == Type.BIG_INT && isMapCell() ? getType() : element;
		return bytecodeOperation(mainblock, writer, expr, helper, "put_arithmetic_eq", operation, JavaWriter.arithmeticConversion(cell, expr.getType(), operation));
	}

	private JExpr bytecodeOperation(MainLeekBlock mainblock, BytecodeWriter writer, Expression expr, String helper, String converted, Enum<?> operation, Type target) {
		var rest = new ArrayList<JExpr>();
		rest.add(writer.expr(mainblock, expr));
		if (target != null) {
			rest.add(new JExpr.GetStatic(operation.getDeclaringClass(), operation.name()));
			String type = target == Type.BOOL ? "BOOL" : target == Type.INT ? "INT" : target == Type.REAL ? "REAL" : "BIG_INT";
			rest.add(new JExpr.GetStatic(Type.class, type));
		}
		return bytecodePut(mainblock, writer, target != null ? converted : helper, rest);
	}

	/** writeIncrement. */
	private JExpr bytecodeIncrement(MainLeekBlock mainblock, BytecodeWriter writer, String helper, Update update) {
		if (primitiveIncrement(mainblock)) return primitiveCall(mainblock, writer, "update", null, update);
		return bytecodePut(mainblock, writer, helper, List.of());
	}

	/** writePut : `helper(tableau, clé, rest…, classe)` ; en v5 strict sur une map, tableau et clé liés puis contrôlés par requireMapKey. */
	private JExpr bytecodePut(MainLeekBlock mainblock, BytecodeWriter writer, String helper, List<JExpr> rest) {
		JExpr tabular = writer.expr(mainblock, mTabular);
		JExpr key = writer.expr(mainblock, mCase);
		var statements = new ArrayList<JExpr>();
		if (strict && LanguageFeature.STRICT_MISSING_MAP_KEY.enabledIn(mainblock.getVersion()) && mayBeMap()) {
			tabular = writer.bind(statements, "$t", tabular);
			key = writer.bind(statements, "$k", key);
			statements.add(JExpr.call("requireMapKey", tabular, key));
		}
		var arguments = new ArrayList<JExpr>();
		arguments.add(tabular);
		arguments.add(key);
		arguments.addAll(rest);
		arguments.add(writer.classVariable(mainblock));
		return JExpr.yielding(statements, new JExpr.Call(null, helper, arguments));
	}

	/**
	 * compileCoalesceEq : `put_coalesce_eq(t, k, put_coalesce_needed(t, k) ? b : null, classe)`, `b`
	 * évaluée seulement si l'élément est null ; tableau et clé relus, ou liés s'ils ont un effet.
	 */
	private JExpr bytecodeCoalesceEq(MainLeekBlock mainblock, BytecodeWriter writer, Expression expr) {
		var fromClass = mainblock.getWordCompiler().getCurrentClass();
		boolean lazy = !ConstantFolder.isHarmlessValue(expr, fromClass);
		boolean bind = lazy && !(ConstantFolder.isSilentRead(mTabular, fromClass) && ConstantFolder.isSilentRead(mCase, fromClass));
		java.util.function.Supplier<JExpr> tabular = () -> writer.expr(mainblock, mTabular);
		java.util.function.Supplier<JExpr> key = () -> writer.expr(mainblock, mCase);
		var statements = new ArrayList<JExpr>();
		if (bind) {
			var t = writer.bind(statements, "$t", tabular.get());
			var k = writer.bind(statements, "$k", key.get());
			tabular = () -> t;
			key = () -> k;
		}
		var arguments = new ArrayList<JExpr>();
		arguments.add(tabular.get());
		arguments.add(key.get());
		JExpr needed = lazy ? JExpr.call("put_coalesce_needed", tabular.get(), key.get()) : null;
		JExpr value = writer.expr(mainblock, expr);
		arguments.add(lazy ? new JExpr.Cond(needed, value, JExpr.nul()) : value);
		arguments.add(writer.classVariable(mainblock));
		return JExpr.yielding(statements, new JExpr.Call(null, "put_coalesce_eq", arguments));
	}

	@Override
	public void compileSetCopy(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		// assert(mLeftValue && !mTabular.nullable());

		if (expr.getType() != Type.ANY) {
			if (parenthesis) writer.addCode("(");
			writer.addCode("(" + expr.getType().getJavaName(mainblock.getVersion()) + ") ");
		}
		if (mTabular.getType() instanceof ArrayType at) {
			writer.writeCastReceiver(mainblock, mTabular);
			// compileSetCopy n'est appelé qu'en v1 : put() legacy, pas de putv4
			writer.addCode(".put(");
			mCase.writeJavaCode(mainblock, writer, false);
			writer.addCode(", ");
			writer.writeCoercedElement(mainblock, at.element(), expr);
			writer.addCode(")");
		} else if (mTabular.getType() instanceof MapType mt) {
			writer.writeCastReceiver(mainblock, mTabular);
			// setv4 n'existe sur aucune classe runtime : MapLeekValue n'a que set()
			writer.addCode(".set(");
			mCase.writeJavaCode(mainblock, writer, false);
			writer.addCode(", ");
			writer.writeCoercedElement(mainblock, mt.element(), expr);
			writer.addCode(")");
		} else {
			writer.addCode(indexed(mainblock, "put") + "(");
			mTabular.writeJavaCode(mainblock, writer, false);
			writer.addCode(", ");
			mCase.writeJavaCode(mainblock, writer, false);
			writer.addCode(", ");
			expr.writeJavaCode(mainblock, writer, false);
			writer.addCode(", " + mainblock.getWordCompiler().getCurrentClassVariable() + ")");
		}
		if (expr.getType() != Type.ANY) {
			if (parenthesis) writer.addCode(")");
		}
		// writer.compileClone(mainblock, expr);
	}

	@Override
	public void compileIncrement(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		// assert(mLeftValue && !mTabular.nullable());

		writeIncrement(mainblock, writer, "put_inc", Update.INC);
	}


	@Override
	public void compilePreIncrement(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		// assert(mLeftValue && !mTabular.nullable());

		writeIncrement(mainblock, writer, "put_pre_inc", Update.PRE_INC);
	}

	@Override
	public void compileDecrement(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		// assert(mLeftValue && !mTabular.nullable());

		writeIncrement(mainblock, writer, "put_dec", Update.DEC);
	}

	@Override
	public void compilePreDecrement(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		// assert(mLeftValue && !mTabular.nullable());

		writeIncrement(mainblock, writer, "put_pre_dec", Update.PRE_DEC);
	}

	@Override
	public void compileAddEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, Type t, boolean parenthesis) {
		compilePutArithmeticOperation(mainblock, writer, expr, "put_add_eq", AI.ArithmeticOperation.ADD);
	}

	@Override
	public void compileSubEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compilePutArithmeticOperation(mainblock, writer, expr, "put_sub_eq", AI.ArithmeticOperation.SUB);
	}

	@Override
	public void compileMulEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, Type type, boolean parenthesis) {
		compilePutArithmeticOperation(mainblock, writer, expr, "put_mul_eq", AI.ArithmeticOperation.MUL);
	}

	@Override
	public void compileModEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compilePutArithmeticOperation(mainblock, writer, expr, "put_mod_eq", AI.ArithmeticOperation.MOD);
	}

	@Override
	public void compileDivEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compilePutArithmeticOperation(mainblock, writer, expr, "put_div_eq", AI.ArithmeticOperation.DIV);
	}

	@Override
	public void compileIntDivEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compilePutBitOperation(mainblock, writer, expr, "put_intdiv_eq", AI.BitOperation.INTDIV);
	}

	@Override
	public void compilePowEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, Type t, boolean parenthesis) {
		compilePutArithmeticOperation(mainblock, writer, expr, "put_pow_eq", AI.ArithmeticOperation.POW);
	}

	@Override
	public void compileBitOrEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compilePutBitOperation(mainblock, writer, expr, "put_bor_eq", AI.BitOperation.BOR);
	}

	@Override
	public void compileBitAndEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compilePutBitOperation(mainblock, writer, expr, "put_band_eq", AI.BitOperation.BAND);
	}

	@Override
	public void compileBitXorEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compilePutBitOperation(mainblock, writer, expr, "put_bxor_eq", AI.BitOperation.BXOR);
	}

	@Override
	public void compileShiftLeftEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compilePutBitOperation(mainblock, writer, expr, "put_shl_eq", AI.BitOperation.SHL);
	}

	@Override
	public void compileShiftRightEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compilePutBitOperation(mainblock, writer, expr, "put_shr_eq", AI.BitOperation.SHR);
	}

	@Override
	public void compileShiftUnsignedRightEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compilePutBitOperation(mainblock, writer, expr, "put_ushr_eq", AI.BitOperation.USHR);
	}

	/**
	 * `a[k] <op>= v` par le helper `helper` du runtime (put_bor_eq…). Sur une case que le
	 * contenant ne connaît pas (cf JavaWriter.containerBitConversion), par put_bit_eq qui
	 * convertit le résultat : booléenne ou réelle, ou big_integer d'une map (clé absente) face à
	 * un opérande integer. Pas une case big_integer de tableau : hors strict, toute case d'un
	 * `Array<big_integer>` est `big_integer?`, et la convertir changerait le Java de ces IA.
	 */
	private void compilePutBitOperation(MainLeekBlock mainblock, JavaWriter writer, Expression expr, String helper, AI.BitOperation operation) {
		var element = getType().assertNotNull();
		boolean converted = element == Type.BOOL || element == Type.REAL
			|| element == Type.BIG_INT && isMapCell() && expr.getType().assertNotNull() == Type.INT;
		compilePutOperation(mainblock, writer, expr, helper, "put_bit_eq", operation, converted ? element : null);
	}

	/**
	 * `a[k] <op>= v` (+=…) par le helper `helper` du runtime (put_add_eq…), ou par
	 * put_arithmetic_eq quand add() & co rendraient un autre type que celui de la case (cf
	 * JavaWriter.arithmeticConversion). Une case est prise non nullable, sauf la case
	 * big_integer d'une map (clé absente) : hors strict, toute case d'un `Array<real>` est
	 * `real?`, et `scores[k] += 10` sur une `Map<integer, real>` doit garder put_add_eq.
	 */
	private void compilePutArithmeticOperation(MainLeekBlock mainblock, JavaWriter writer, Expression expr, String helper, AI.ArithmeticOperation operation) {
		var update = primitiveUpdate(mainblock, expr, operation);
		if (update != null) {
			writePrimitiveCall(mainblock, writer, "update", expr, update);
			return;
		}
		var element = getType().assertNotNull();
		var cell = element == Type.BIG_INT && isMapCell() ? getType() : element;
		compilePutOperation(mainblock, writer, expr, helper, "put_arithmetic_eq", operation, JavaWriter.arithmeticConversion(cell, expr.getType(), operation));
	}

	/** `helper(tableau, clé, valeur, classe)`, ou `converted(tableau, clé, valeur, opération, cible, classe)` vers `target`. */
	private void compilePutOperation(MainLeekBlock mainblock, JavaWriter writer, Expression expr, String helper, String converted, Enum<?> operation, Type target) {
		writePut(mainblock, writer, target != null ? converted : helper, () -> {
			writer.addCode(", ");
			expr.writeJavaCode(mainblock, writer, false);
			if (target != null) writer.addCode(JavaWriter.operationArguments(operation, target));
			writer.addCode(", " + mainblock.getWordCompiler().getCurrentClassVariable() + ")");
		});
	}

	/** `helper(tableau, clé, classe)` : ++ et -- sur une case. */
	private void writeIncrement(MainLeekBlock mainblock, JavaWriter writer, String helper, Update update) {
		if (primitiveIncrement(mainblock)) {
			writePrimitiveCall(mainblock, writer, "update", null, update);
			return;
		}
		writePut(mainblock, writer, helper, () -> writer.addCode(", " + mainblock.getWordCompiler().getCurrentClassVariable() + ")"));
	}

	/**
	 * `helper(tableau, clé` puis `rest` (la fin des arguments et la parenthèse). En v5 strict, une
	 * clé absente d'une map est une erreur (forum 12116) : le tableau et la clé sont liés dans des
	 * locales Java (expression switch, comme ??=) pour être contrôlés par requireMapKey avant
	 * l'opération, sans être évalués deux fois.
	 */
	private void writePut(MainLeekBlock mainblock, JavaWriter writer, String helper, Runnable rest) {
		if (!(strict && LanguageFeature.STRICT_MISSING_MAP_KEY.enabledIn(mainblock.getVersion()) && mayBeMap())) {
			writer.addCode(helper + "(");
			mTabular.writeJavaCode(mainblock, writer, false);
			writer.addCode(", ");
			mCase.writeJavaCode(mainblock, writer, false);
			rest.run();
			return;
		}
		var id = writer.nextId(mainblock);
		writer.addCode("(switch (0) { default -> { Object $t" + id + " = ");
		mTabular.writeJavaCode(mainblock, writer, false);
		writer.addCode("; Object $k" + id + " = ");
		mCase.writeJavaCode(mainblock, writer, false);
		writer.addCode("; requireMapKey($t" + id + ", $k" + id + "); yield " + helper + "($t" + id + ", $k" + id);
		rest.run();
		writer.addCode("; } })");
	}

	/** `this['champ']` d'un champ d'instance déclaré : son nom, null sinon. */
	private String declaredThisField() {
		if (mTabular instanceof LeekVariable v && v.getVariableType() == VariableType.THIS && mCase instanceof LeekString ls
				&& v.getType() instanceof ClassType ct && ct.getClassDeclaration().hasField(ls.getText())) return ls.getText();
		return null;
	}

	/**
	 * cf LanguageFeature.PRIMITIVE_ARRAYS : l'élément (integer, real ou boolean) d'une case de tableau d'index entier au Java
	 * primitif, lue et écrite par les helpers array_* d'AI, sans emballage quand le tableau est
	 * primitif (cf PrimitiveArrayLeekValue) et comme get / put / put_*_eq sinon ; null pour une autre case.
	 */
	private Type primitiveElement(MainLeekBlock mainblock) {
		if (!LanguageFeature.PRIMITIVE_ARRAYS.enabledIn(mainblock.getVersion()) || colon != null || mCase == null || optional) return null;
		// Un `Array<…>?` passe par les helpers statiques get / put, qui traitent un tableau null autrement :
		// en strict, forme générique ; en non strict, les variantes de array_*_getv4/get0/putv4 qui les appellent
		var tabular = strict ? mTabular.getType() : mTabular.getType().assertNotNull();
		if (!(tabular instanceof ArrayType at) || LeekArray.primitiveClass(at.element()) == null) return null;
		if (mCase.getType() != Type.INT || !JavaWriter.writesPrimitive(mCase)) return null;
		// Le cast `(ArrayLeekValue)` des helpers n'est neutre que sur un Java déjà typé tableau : get / putv4
		// prennent n'importe quel Object
		if (nullableTabular() && (mTabular.hasObjectJavaResult() || LeekFunctionCall.callsArrayElement(mTabular))) return null;
		return at.element();
	}

	/** Non strict : le tableau peut être null (`m[i][j]`), lu et écrit par les helpers statiques get / putv4. */
	private boolean nullableTabular() {
		return !(mTabular.getType() instanceof ArrayType);
	}

	/**
	 * v5 non strict : `a[i]`, de type `T | null` (null lu hors bornes, après un log), convertie vers `target`
	 * (integer, real ou boolean) par longintNotNull / realNotNull / bool (`zero` faux), ou opérande d'un
	 * calcul où null vaut 0 (`zero` vrai) : lue sans emballage par array_*_getv4 / array_*_get0, qui font
	 * exactement cette conversion de la case générique quand le tableau n'est pas primitif.
	 */
	public boolean readsPrimitiveV4(MainLeekBlock mainblock, Type target) {
		return primitiveReadKind(mainblock) == target;
	}

	/** Le genre (integer, real, boolean) de la case lue `T | null` qu'un helper non strict lit nativement (cf readsPrimitiveV4), null sinon. */
	public Type primitiveReadKind(MainLeekBlock mainblock) {
		// La forme générique convertit par la variante NotNull (cf JavaWriter.numberConversion) depuis la v5
		if (strict || type == null || !LanguageFeature.NULL_TO_NUMBER_ERROR.enabledIn(mainblock.getVersion())) return null;
		var element = type.assertNotNull();
		if (type == element || LeekArray.primitiveClass(element) == null) return null;
		return primitiveElement(mainblock) == element ? element : null;
	}

	/** `e` (parenthèses comprises) est-elle une case lue nativement vers `target` (cf readsPrimitiveV4) ? La case, null sinon. */
	public static LeekArrayAccess primitiveReadV4(MainLeekBlock mainblock, Expression e, Type target) {
		return e.trim() instanceof LeekArrayAccess access && access.readsPrimitiveV4(mainblock, target) ? access : null;
	}

	/**
	 * v5 non strict : `a[i] == y`, y un primitif non nul du genre de la case (integer ou real) : par
	 * array_*_equals, qui compare la case générique par equals_equals quand le tableau n'est pas primitif.
	 */
	public boolean equalsPrimitiveV4(MainLeekBlock mainblock, Expression other) {
		var kind = other.getType();
		return (kind == Type.INT || kind == Type.REAL) && JavaWriter.writesPrimitiveOf(kind, other) && readsPrimitiveV4(mainblock, kind);
	}

	public void writePrimitiveEquals(MainLeekBlock mainblock, JavaWriter writer, Expression other) {
		writePrimitiveCall(mainblock, writer, "equals", other, null);
	}

	public JExpr primitiveEquals(MainLeekBlock mainblock, BytecodeWriter writer, Expression other) {
		return primitiveCall(mainblock, writer, "equals", other, null);
	}

	public void writePrimitiveReadV4(MainLeekBlock mainblock, JavaWriter writer, boolean zero) {
		writePrimitiveCall(mainblock, writer, zero ? "get0" : "getv4", null, null);
	}

	public JExpr primitiveReadV4(MainLeekBlock mainblock, BytecodeWriter writer, boolean zero) {
		return primitiveCall(mainblock, writer, zero ? "get0" : "getv4", null, null);
	}

	/** `a[i]` lue en strict : `(long) (Long) a.get(i)` & co. Lue par `??` ou `?[`, elle peut valoir null : forme générique. */
	private boolean primitiveRead(MainLeekBlock mainblock) {
		var element = primitiveElement(mainblock);
		return element != null && type == element && !nullableTabular();
	}

	/**
	 * `a[i] = x`, x du genre de la case au Java primitif (cf JavaWriter.storesPrimitive). En non strict,
	 * seulement en instruction : putv4 rend null hors bornes, que array_*_putv4 n'emballe pas.
	 */
	private boolean primitiveValue(MainLeekBlock mainblock, Expression value) {
		var element = primitiveElement(mainblock);
		if (element == null) return false;
		if (!strict && !resultDiscarded) return false;
		// Non strict, tableau qui peut être null : putv4 statique range la valeur brute, sans conversion
		// (un entier dans un Array<real> y reste un entier, une case lue null y reste null)
		if (nullableTabular()) return JavaWriter.writesPrimitiveOf(element, value);
		// Une case lue (`a[i] = b[j]`) y est convertie par longintNotNull / realNotNull, comme array_*_getv4 ;
		// une case booléenne null y est refusée par nonNullElement, que array_bool_getv4 ne fait pas
		return JavaWriter.storesPrimitive(mainblock.getVersion(), element, value)
			|| element != Type.BOOL && primitiveReadV4(mainblock, value, element) != null;
	}

	/** `a[i]++` & co sur une case de nombre. */
	private boolean primitiveIncrement(MainLeekBlock mainblock) {
		var element = primitiveElement(mainblock);
		return element == Type.INT || element == Type.REAL;
	}

	/**
	 * `a[i] op= x` : `+ - *` sur des entiers (que put_*_eq calcule en long), `+ - * /` sur des réels (un
	 * entier converti en réel donne le même résultat) ; null pour une autre écriture (forme générique).
	 */
	private Update primitiveUpdate(MainLeekBlock mainblock, Expression value, AI.ArithmeticOperation operation) {
		var element = primitiveElement(mainblock);
		if (element != Type.INT && element != Type.REAL || !primitiveValue(mainblock, value)) return null;
		// Non strict : put_*_eq reçoit la valeur telle quelle (un entier ajouté à une case réelle repliée
		// qui contient une chaîne y reste un entier) et une case lue null y vaut 0
		if (!strict && !JavaWriter.writesPrimitiveOf(element, value)) return null;
		return switch (operation) {
			case ADD -> Update.ADD;
			case SUB -> Update.SUB;
			case MUL -> Update.MUL;
			case DIV -> element == Type.REAL ? Update.DIV : null;
			default -> null;
		};
	}

	/**
	 * L'écriture composée dans cette case est-elle une instruction, sa valeur jetée ? Elle passe alors
	 * par array_*_apply, qui n'emballe pas son résultat (cf LeekExpression.markResultDiscarded).
	 */
	public void setResultDiscarded(boolean discarded) {
		this.resultDiscarded = discarded;
	}

	/** Le helper array_* d'AI : `array_int_get`, `array_real_update`… (`apply` pour une écriture composée jetée). */
	private String primitiveHelper(MainLeekBlock mainblock, String action) {
		if (action.equals("update") && resultDiscarded) action = "apply";
		if (action.equals("set") && !strict) action = "putv4";
		var element = primitiveElement(mainblock);
		return "array_" + (element == Type.INT ? "int" : element == Type.REAL ? "real" : "bool") + "_" + action;
	}

	/**
	 * `helper((ArrayLeekValue) a, i)`, `helper(a, i, valeur)` ou `helper(a, i, valeur, Update.X)` (valeur
	 * 1 pour ++ et --). Le tableau est casté, comme le receveur d'une méthode : une globale ou un champ any
	 * narrowé reste un Object en Java (un cast redondant n'écrit rien, ni par javac ni par le backend).
	 */
	private void writePrimitiveCall(MainLeekBlock mainblock, JavaWriter writer, String action, Expression value, Update update) {
		var element = primitiveElement(mainblock);
		writer.addCode(primitiveHelper(mainblock, action) + "((ArrayLeekValue) ");
		mTabular.writeJavaCode(mainblock, writer, true);
		writer.addCode(", ");
		writer.compileConvertTyped(mainblock, 0, mCase, Type.INT, false);
		if (value != null) {
			writer.addCode(", ");
			writer.compileConvertTyped(mainblock, 0, value, element, false);
		} else if (update != null) {
			writer.addCode(element == Type.INT ? ", 1l" : ", 1.0");
		}
		if (update != null) writer.addCode(", PrimitiveArrayLeekValue.Update." + update.name());
		if (passesClass(action)) writer.addCode(", " + mainblock.getWordCompiler().getCurrentClassVariable());
		writer.addCode(")");
	}

	/** Non strict, tableau qui peut être null : la variante de array_*_getv4/get0/putv4 qui reçoit la classe de get / putv4. */
	private boolean passesClass(String action) {
		return !strict && nullableTabular() && (action.equals("getv4") || action.equals("get0") || action.equals("equals") || action.equals("set"));
	}

	/** writePrimitiveCall. */
	private JExpr primitiveCall(MainLeekBlock mainblock, BytecodeWriter writer, String action, Expression value, Update update) {
		var element = primitiveElement(mainblock);
		var arguments = new ArrayList<JExpr>();
		arguments.add(new JExpr.Cast(ArrayLeekValue.class, writer.expr(mainblock, mTabular)));
		arguments.add(writer.compileConvertTyped(mainblock, 0, mCase, Type.INT));
		if (value != null) arguments.add(writer.compileConvertTyped(mainblock, 0, value, element));
		else if (update != null) arguments.add(element == Type.INT ? JExpr.of(1L) : JExpr.of(1.0));
		if (update != null) arguments.add(new JExpr.GetStatic(Update.class, update.name()));
		if (passesClass(action)) arguments.add(writer.classVariable(mainblock));
		return new JExpr.Call(null, primitiveHelper(mainblock, action), arguments);
	}

	/** Le receveur peut-il être une map (et non seulement un tableau, une chaîne…) ? */
	private boolean mayBeMap() {
		var tabular = mTabular.getType();
		return !(tabular.isArray() || tabular.isArrayOrNull() || tabular == Type.STRING);
	}

	private boolean isMapCell() {
		var tabular = mTabular.getType();
		return tabular.isMap() || tabular.isMapOrNull();
	}

	@Override
	public void compileCoalesceEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		// a[index] ??= b
		var fromClass = mainblock.getWordCompiler().getCurrentClass();
		// `b` n'est évaluée que si l'élément est null, sauf si l'évaluer ne se voit pas
		boolean lazy = !ConstantFolder.isHarmlessValue(expr, fromClass);
		// Le test relit le tableau et l'index ; s'ils ne se relisent pas sans effet, leurs valeurs
		// sont gardées dans des locales Java, celles d'une expression switch
		boolean bind = lazy && !(ConstantFolder.isSilentRead(mTabular, fromClass) && ConstantFolder.isSilentRead(mCase, fromClass));
		Runnable tabular = () -> mTabular.writeJavaCode(mainblock, writer, false);
		Runnable key = () -> mCase.writeJavaCode(mainblock, writer, false);
		if (bind) {
			var id = writer.nextId(mainblock);
			writer.addCode("(switch (0) { default -> { Object $t" + id + " = ");
			tabular.run();
			writer.addCode("; Object $k" + id + " = ");
			key.run();
			writer.addCode("; yield ");
			tabular = () -> writer.addCode("$t" + id);
			key = () -> writer.addCode("$k" + id);
		}
		writer.addCode("put_coalesce_eq(");
		tabular.run();
		writer.addCode(", ");
		key.run();
		writer.addCode(", ");
		if (lazy) {
			writer.addCode("put_coalesce_needed(");
			tabular.run();
			writer.addCode(", ");
			key.run();
			writer.addCode(") ? ");
		}
		expr.writeJavaCode(mainblock, writer, false);
		writer.addCode((lazy ? " : null" : "") + ", " + mainblock.getWordCompiler().getCurrentClassVariable() + ")");
		if (bind) writer.addCode("; } })");
	}

	public void setLeftValue(boolean b) {
		mLeftValue = b;
	}

	@Override
	public boolean isLeftValue() {
		// Un accès optionnel `a?[b]` n'est pas assignable (résultat nullable)
		return !optional;
	}

	/**
	 * Le Java de `t[k] = v` est-il un Object ? Hors strict seulement, où compileSet ne caste
	 * pas le résultat : put / putv4 (tableau typé ou non) rendent un Object, seul
	 * MapLeekValue.set, générique, rend le type de la valeur écrite.
	 */
	public boolean setReturnsObject() {
		return !strict && !(mTabular.getType() instanceof MapType);
	}

	@Override
	public boolean nullable() {
		return true;
	}

	@Override
	public Location getLocation() {
		return new Location(mTabular.getLocation(), closingBracket.getLocation());
	}
}
