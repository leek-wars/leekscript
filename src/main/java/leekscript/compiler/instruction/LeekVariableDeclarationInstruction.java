package leekscript.compiler.instruction;

import leekscript.compiler.AnalyzeError;
import leekscript.compiler.Token;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.OpsGroups;
import leekscript.compiler.Location;
import leekscript.compiler.NarrowingInfo;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.AnalyzeError.AnalyzeErrorLevel;
import leekscript.compiler.bloc.AbstractLeekBlock;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.bloc.ForBlock;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.Expression;
import leekscript.compiler.expression.LeekAnonymousFunction;
import leekscript.compiler.expression.LeekBoolean;
import leekscript.compiler.expression.LeekNull;
import leekscript.compiler.expression.LeekNumber;
import leekscript.compiler.expression.LeekString;
import leekscript.compiler.expression.LeekExpression;
import leekscript.compiler.expression.LeekExpressionException;
import leekscript.compiler.expression.LeekType;
import leekscript.compiler.expression.LeekVariable;
import leekscript.compiler.expression.Operators;
import leekscript.compiler.expression.LeekVariable.VariableType;
import leekscript.common.Annotation;
import leekscript.compiler.Annotatable;
import leekscript.common.Error;
import leekscript.common.FunctionType;
import leekscript.common.LanguageFeature;
import leekscript.common.Type;

import java.util.EnumSet;
import leekscript.common.Type.CastType;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;
import leekscript.compiler.bytecode.Unsupported;

public class LeekVariableDeclarationInstruction extends LeekInstruction implements Annotatable {

	private final Token token;
	private Expression mValue = null;
	private boolean captured = false;
	// Écrite après sa déclaration (cf LeekVariable.setReassigned), aliasée (cf aliased), ou lue
	// dans sa propre valeur (fonction qui s'appelle par sa variable) : sa capture garde une Box
	// (cf isCapturedByValue)
	private boolean sharedBox = false;
	// Sa Box peut être tenue ailleurs : `@x`, `var y = @x`, paramètre `@x` (cf isPrivateBox)
	private boolean aliased = false;
	// v1 : endroits où la Box elle-même peut être confiée à autre chose (argument d'un appel, variable
	// capturée qui la reprend), décidés une fois l'analyse finie (cf isPrivateBox)
	private java.util.List<java.util.function.BooleanSupplier> boxSinks = null;
	// v1 : appels où l'appelé lit la Box après l'évaluation de tous les arguments (cf unboxIfPrivateV1)
	private java.util.List<java.util.function.BooleanSupplier> lateBoxReads = null;
	private Boolean privateBox = null;
	// Valeur en cours d'analyse, la variable déjà déclarée (cf preAnalyze) : une lecture y est une auto-référence
	private boolean initializing = false;
	private final boolean valueCapture;
	private AbstractLeekBlock function;
	private boolean box = false;
	// v1 : typée par l'inférence (cf VarInference) et sa Box privée, rangée comme en v2 (cf unboxIfPrivateV1)
	private boolean unboxedV1 = false;
	// v1 : la Box reprise à chaque passage de la boucle qui l'englobe, le temps que la boucle s'écrit (cf reusesBoxV1) :
	// son nom Java, ou sa locale du backend bytecode
	private Object reusedBox = null;
	private boolean reuseRegistered = false;
	private boolean iterator = false;
	// Rangée dans un Box brut (`new Box(…)`, sans paramètre de type) par l'une au moins de ses
	// émissions, dont les méthodes rendent donc un Object (cf LeekVariable.inUntypedBox)
	private boolean untypedBox = false;
	private LeekVariable variable;
	private Type type;
	private LeekType leekType;
	// Lazy : la grande majorité des déclarations n'ont aucune annotation.
	private EnumSet<Annotation> annotations = null;

	public LeekVariableDeclarationInstruction(WordCompiler compiler, Token token, AbstractLeekBlock function, Type type) {
		this.token = token;
		this.function = function;
		this.box = compiler.getVersion() == 1;
		this.valueCapture = LanguageFeature.CAPTURE_BY_VALUE.enabledIn(compiler.getVersion());
		this.type = type;
	}

	public LeekVariableDeclarationInstruction(WordCompiler compiler, Token token, AbstractLeekBlock function, LeekType leekType) {
		this.token = token;
		this.function = function;
		this.box = compiler.getVersion() == 1;
		this.valueCapture = LanguageFeature.CAPTURE_BY_VALUE.enabledIn(compiler.getVersion());
		this.type = leekType == null ? Type.ANY : leekType.getType();
		this.leekType = leekType;
	}

	// Type écrit d'un paramètre ou d'une variable de boucle, déclarés par leur seul Type (v5 : pour son enum)
	private LeekType declaredType = null;

	public void setDeclaredType(LeekType declaredType) {
		this.declaredType = declaredType;
	}

	/** Le type écrit (`integer x`, `Color c`), null s'il est inféré ou `var`. */
	private LeekType writtenType() {
		return leekType != null ? leekType : declaredType;
	}

	public boolean hasExplicitType() {
		return writtenType() != null;
	}

	/** Le type écrit, null s'il est inféré ou `var` (cf writtenType). */
	public Type getWrittenType() {
		var written = writtenType();
		return written != null ? written.getType() : null;
	}

	/** L'enum de la variable : celle de son type écrit, sinon (`var c = Color.RED`) celle de sa valeur initiale. */
	public ClassDeclarationInstruction getEnum() {
		var written = writtenType();
		if (written != null) return written.getEnum();
		// Une variable réaffectée peut recevoir n'importe quelle valeur
		if (mValue == null || variable != null && variable.isReassigned()) return null;
		return mValue.getEnum();
	}

	public void addAnnotation(Annotation a) {
		if (annotations == null) annotations = EnumSet.noneOf(Annotation.class);
		annotations.add(a);
	}

	public void setValue(Expression value) {
		mValue = value;
	}

	public String getName() {
		return token.getWord();
	}

	public Token getToken() {
		return this.token;
	}

	public boolean isBox() {
		return this.box && !unboxedV1 || isCaptured();
	}

	public boolean isUnboxedV1() {
		return unboxedV1;
	}

	/**
	 * v1, l'analyse finie : une variable que l'inférence a typée (integer, real, boolean) et dont la Box n'est
	 * tenue que par elle est rangée comme en v2, sans Box. Elle ne tient qu'un nombre ou un booléen, que la
	 * copie de la v1 laisse tel quel ; sa déclaration compte la même opération que le constructeur de la Box.
	 */
	public void unboxIfPrivateV1() {
		var reads = lateBoxReads;
		lateBoxReads = null;
		if (!type.isPrimitive() || !isPrivateBox()) return;
		// Passée nue (sa Box) à une fonction utilisateur qui la lit après les arguments suivants, qui peuvent la
		// changer (`h(x, x++)`) : une valeur prise à sa place serait l'ancienne
		if (reads != null && reads.stream().anyMatch(java.util.function.BooleanSupplier::getAsBoolean)) return;
		unboxedV1 = true;
	}

	/**
	 * v1 : déclarée dans une boucle avec une Box privée (cf isPrivateBox), la variable reprend à chaque passage la Box
	 * du passage précédent : rien d'autre ne la tient. Sa place est posée avant la boucle (cf AbstractLeekBlock.registerReusedBox) ;
	 * la déclaration crée la Box la première fois, la vide ensuite (Box.reuse), puis la remplit avec les opérations
	 * du constructeur (Box.init). Une boucle qui ne passe pas par la déclaration ne crée rien.
	 */
	public boolean reusesBoxV1(MainLeekBlock mainblock) {
		return mainblock.getVersion() == 1 && !unboxedV1 && isPrivateBox();
	}

	/** Backend javac : `Box<T> b_x_N = null;` avant la boucle. */
	public void openReusedBox(MainLeekBlock mainblock, JavaWriter writer) {
		var name = "b_" + token.getWord() + "_" + writer.nextId(mainblock);
		writer.addCode("Box<" + type.getJavaName(mainblock.getVersion()) + "> " + name + " = null; ");
		reusedBox = name;
	}

	/** Backend bytecode : idem, dans une locale. */
	public void openReusedBox(MainLeekBlock mainblock, BytecodeWriter writer) {
		var holder = writer.declare(new Object(), leekscript.runner.values.Box.class, "b_" + token.getWord(), writer.boxGeneric(leekscript.runner.values.Box.class, type.getJavaName(mainblock.getVersion())));
		writer.emitStatement(new JExpr.Assign(holder, JExpr.nul()));
		reusedBox = holder;
	}

	/** La boucle écrite, sa Box n'est plus en portée. */
	public void closeReusedBox() {
		reusedBox = null;
	}

	/** v1 : `lateRead` dira, l'analyse finie, si un appel où la variable passe nue lui donne sa Box, lue après les autres arguments. */
	public void addLateBoxRead(java.util.function.BooleanSupplier lateRead) {
		if (lateBoxReads == null) lateBoxReads = new java.util.ArrayList<>(2);
		lateBoxReads.add(lateRead);
	}

	public boolean isWrapper() {
		return this.box && this.captured;
	}

	public void setIterator() {
		this.iterator = true;
	}

	public void setUntypedBox() {
		this.untypedBox = true;
	}

	public boolean isUntypedBox() {
		return untypedBox;
	}

	/**
	 * Type Java de l'emplacement d'un itérateur de foreach hors Box/Wrapper (cf ForeachBlock,
	 * ForeachKeyBlock) : celui de la variable (en strict, l'élément du conteneur), par
	 * getJavaName, donc boxé pour un primitif (`Long u_x`, cf hasBoxedSlot).
	 */
	public String getIteratorJavaName(int version) {
		return variable.getType().getJavaName(version);
	}

	public boolean isIterator() {
		return iterator;
	}

	/**
	 * Emplacement Java qui est la boîte d'un primitif : itérateur de foreach (cf getIteratorJavaName),
	 * ou primitif capturé par valeur (cf getSlotJavaName).
	 */
	public boolean hasBoxedSlot() {
		return iterator ? variable.getType().isPrimitive() : type.isPrimitive() && isCapturedByValue();
	}

	/**
	 * Type Java de l'emplacement d'une locale ou d'un paramètre hors Box : primitif, sauf capturé par
	 * valeur (`Long u_x`) : ses closures en gardent la référence (4 octets) et non une copie du
	 * primitif (8 octets) dans chacune, et le nombre n'est emballé qu'une fois.
	 */
	public String getSlotJavaName(int version) {
		return hasBoxedSlot() ? type.getJavaName(version) : type.getJavaPrimitiveName(version);
	}

	/** Début de la déclaration Java d'un paramètre recopié dans `u_x` : `final Long`, `final Object`… ou `var`. */
	public String getParameterDeclaration(int version) {
		return isCapturedByValue() ? "final " + getSlotJavaName(version) : "var";
	}

	@Override
	public String getCode() {
		String r = (this.leekType != null ? this.leekType.toString() : "var") + " " + token.getWord();
		if (mValue != null) {
			r += " = " + mValue.toString();
		}
		return r + ";";
	}

	/**
	 * Comptage par groupe (cf OpsGroups) : hors v1 et hors boîte, `T u_x = ops(v, n)` ; muette si T est
	 * any (v4+, sans copie) ou primitif et la valeur muette du même type. Un type référence passe par un
	 * cast (castHere) : on n'y touche pas.
	 */
	@Override
	public OpsGroups.Step opsStep(MainLeekBlock mainblock, OpsGroups.State state) {
		int v = mainblock.getVersion();
		if (v <= 1 || isCaptured()) return OpsGroups.Step.BOUNDARY;
		if (this.type != Type.ANY && !this.type.isPrimitive()) return OpsGroups.Step.BOUNDARY;
		int cost = 1 + (mValue == null ? 0 : mValue.getOperations());
		return isSilent(mainblock) ? OpsGroups.Step.silent(cost, getLocation()) : OpsGroups.Step.head(cost, getLocation());
	}

	@Override
	public boolean isSilent(MainLeekBlock mainblock) {
		int v = mainblock.getVersion();
		if (v <= 1 || isCaptured()) return false;
		if (mValue == null) return this.type == Type.ANY || this.type == Type.INT || this.type == Type.REAL || this.type == Type.BOOL;
		if (this.type == Type.ANY) return Expression.isSilentValue(mainblock, mValue) && (v >= 4 || mValue.trim() instanceof LeekNumber || mValue.trim() instanceof LeekBoolean || mValue.trim() instanceof LeekNull || mValue.trim() instanceof LeekString);
		if (this.type != Type.INT && this.type != Type.REAL && this.type != Type.BOOL) return false;
		var value = mValue.getType();
		return Expression.isSilentPrimitive(mainblock, mValue) && (value == this.type || this.type == Type.REAL && value == Type.INT);
	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		// Comptage différé : un groupe l'émet (cf OpsGroups)
		boolean counted = writer.isOperationsEnabled() && !writer.opsState.takeDefer();
		if (isCaptured()) {
			if (mValue != null && mValue.trim() instanceof LeekAnonymousFunction) {
				writer.addCode("final var u_" + token.getWord() + " = new Wrapper<" + type.getJavaName(mainblock.getVersion()) + ">(new Box(" + writer.getAIThis() + ", null)); u_" + token.getWord() + ".set(");
				mValue.writeJavaCode(mainblock, writer, false);
				writer.addLine(");", getLocation());
			} else if (mValue instanceof LeekExpression && ((LeekExpression) mValue).getOperator() == Operators.REFERENCE) {
				var e = ((LeekExpression) mValue).getExpression2();
				if (e.isLeftValue() && !(e instanceof LeekVariable v && v.getVariableType() == VariableType.GLOBAL)) {
					writer.addCode("final var u_" + token.getWord() + " = new Wrapper<" + type.getJavaName(mainblock.getVersion()) + ">(");
					e.compileL(mainblock, writer, false);
					writer.addCode(", " + e.getOperations() + ")");
				} else {
					writer.addCode("final var u_" + token.getWord() + " = new Wrapper<" + type.getJavaName(mainblock.getVersion()) + ">(new Box(" + writer.getAIThis() + ", ");
					e.writeJavaCode(mainblock, writer, false);
					writer.addCode("), " + e.getOperations() + ")");
				}
				writer.addLine(";", getLocation());
			} else if (mainblock.getWordCompiler().getVersion() <= 1) {
				writer.addCode("final var u_" + token.getWord() + " = new Wrapper<" + type.getJavaName(mainblock.getVersion()) + ">(new Box(" + writer.getAIThis() + ", ");
				if (mValue != null) mValue.compileL(mainblock, writer, false);
				else writer.addCode("null");
				writer.addCode(")");
				if (mValue != null && mValue.getOperations() > 0) {
					writer.addCode(", " + mValue.getOperations());
				}
				writer.addLine(");", getLocation());
			} else {
				writer.addCode("final var u_" + token.getWord() + " = new Wrapper<" + type.getJavaName(mainblock.getVersion()) + ">(new Box(" + writer.getAIThis() + ", ");
				if (mValue != null) mValue.writeJavaCode(mainblock, writer, false);
				else writer.addCode("null");
				writer.addCode(")");
				if (mValue != null && mValue.getOperations() > 0) {
					writer.addCode(", " + mValue.getOperations());
				}
				writer.addLine(");", getLocation());
			}
		} else {
			if (mainblock.getWordCompiler().getVersion() <= 1 && !unboxedV1) {
				if (mValue instanceof LeekExpression && ((LeekExpression) mValue).getOperator() == Operators.REFERENCE) {
					var e = ((LeekExpression) mValue).getExpression2();
					if (e.isLeftValue()) {
						writer.addCode("var u_" + token.getWord() + " = new Box<" + type.getJavaName(mainblock.getVersion()) + ">(" + writer.getAIThis() + ", ");
						e.writeJavaCode(mainblock, writer, false);
						if (mValue.getOperations() > 0) {
							writer.addCode(", " + mValue.getOperations());
						}
						writer.addLine(")");
					} else {
						writer.addCode("var u_" + token.getWord() + " = new Box<" + type.getJavaName(mainblock.getVersion()) + ">(" + writer.getAIThis() + ", ");
						// e.writeJavaCode(mainblock, writer);
						mValue.compileL(mainblock, writer, false);
						if (mValue.getOperations() > 0) {
							writer.addCode(", " + mValue.getOperations());
						}
						writer.addLine(")");
					}
					writer.addLine(";", getLocation());
				} else {
					// (une expression : la déclaration peut être l'initialisation d'un `for`)
					if (reusedBox != null) writer.addCode("var u_" + token.getWord() + " = (" + reusedBox + " = Box.reuse(" + reusedBox + ", " + writer.getAIThis() + ")).init(");
					else writer.addCode("var u_" + token.getWord() + " = new Box<" + type.getJavaName(mainblock.getVersion()) + ">(" + writer.getAIThis() + ", ");
					if (mValue != null) {
						if (mValue.isLeftValue()) {
							writer.compileClone(mainblock, mValue, false);
					 	} else {
							mValue.compileL(mainblock, writer, false);
						}
						if (mValue.getOperations() > 0) {
							writer.addCode(", " + mValue.getOperations());
						}
					} else {
						writer.addCode("null");
					}
					writer.addLine(");", getLocation());
				}
			} else {
				// Capturée par valeur : `final` fait refuser par javac toute écriture que l'analyse aurait manquée
				if (isCapturedByValue()) writer.addCode("final ");
				writer.addCode(getSlotJavaName(mainblock.getVersion()));
				writer.addCode(" u_" + token.getWord() + " = ");
				// Sous ops(), un type référence est casté ici : la valeur peut rester un Object
				var castHere = counted && this.type != Type.ANY && !this.type.isPrimitive();
				if (counted) {
					if (castHere) {
						writer.addCode("(" + this.type.getJavaPrimitiveName(mainblock.getVersion()) + ") ");
					}
					writer.addCode("ops(");
				}
				if (mValue == null) {
					writer.addCode(this.type.getDefaultValue(writer, mainblock.getVersion()));
				} else if (castHere) {
					writer.compileConvert(mainblock, 0, mValue, this.type, false);
				} else {
					writer.compileConvertTyped(mainblock, 0, mValue, this.type, false);
				}
				if (counted) {
					writer.addCode(", " + (1 + (mValue == null ? 0 : mValue.getOperations())) + ")");
				}
				writer.addLine(";", getLocation());
			}
		}
	}

	/**
	 * `var y = @e` capturée : `final var u_y = new Wrapper<T>(<boîte de e>, ops)`, la boîte partagée d'une
	 * l-value (une globale exceptée), sinon `new Wrapper<T>(new Box(ai, e), ops)`.
	 */
	private void writeCapturedReferenceBytecode(MainLeekBlock mainblock, BytecodeWriter writer, Expression e) {
		var wrapper = writer.declare(this, leekscript.runner.Wrapper.class, token.getWord(), writer.boxGeneric(leekscript.runner.Wrapper.class, type.getJavaName(mainblock.getVersion())));
		JExpr box = e.isLeftValue() && !(e instanceof LeekVariable v && v.getVariableType() == VariableType.GLOBAL) ? e.bytecodeL(mainblock, writer)
			: new JExpr.New(leekscript.runner.values.Box.class, java.util.List.of(writer.aiThis(), writer.expr(mainblock, e)));
		writer.emitStatement(new JExpr.Assign(wrapper, new JExpr.New(leekscript.runner.Wrapper.class, java.util.List.of(box, JExpr.of(e.getOperations())))));
	}

	/** v1 : toute variable est une boîte, `new Box<T>(ai, v[, ops])`, ou un Wrapper si elle est capturée. */
	private void writeBytecodeV1(MainLeekBlock mainblock, BytecodeWriter writer) {
		var version = mainblock.getVersion();
		var boxGeneric = writer.boxGeneric(leekscript.runner.values.Box.class, type.getJavaName(version));
		var aiThis = writer.aiThis();
		if (this.captured) {
			// `final var u_x = new Wrapper<T>(new Box(ai, <compileL ou null>)[, ops]);`
			writer.line(getLocation());
			if (mValue instanceof LeekExpression e && e.getOperator() == Operators.REFERENCE) {
				writeCapturedReferenceBytecode(mainblock, writer, e.getExpression2());
				return;
			}
			var wrapper = writer.declare(this, leekscript.runner.Wrapper.class, token.getWord(), writer.boxGeneric(leekscript.runner.Wrapper.class, type.getJavaName(version)));
			if (mValue != null && mValue.trim() instanceof LeekAnonymousFunction) {
				// Comme en v2 : déclarée avant sa valeur, la fonction peut s'appeler par la variable
				writer.emitStatement(new JExpr.Assign(wrapper, new JExpr.New(leekscript.runner.Wrapper.class, java.util.List.of(new JExpr.New(leekscript.runner.values.Box.class, java.util.List.of(aiThis, JExpr.nul()))))));
				writer.emitStatement(new JExpr.Call(new JExpr.Read(wrapper), "set", java.util.List.of(writer.expr(mainblock, mValue))));
				return;
			}
			var box = new JExpr.New(leekscript.runner.values.Box.class, java.util.List.of(aiThis, mValue != null ? mValue.bytecodeL(mainblock, writer) : JExpr.nul()));
			var args = mValue != null && mValue.getOperations() > 0 ? java.util.List.<JExpr>of(box, JExpr.of(mValue.getOperations())) : java.util.List.<JExpr>of(box);
			writer.emitStatement(new JExpr.Assign(wrapper, new JExpr.New(leekscript.runner.Wrapper.class, args)));
			return;
		}
		JExpr value;
		int ops;
		if (mValue instanceof LeekExpression e && e.getOperator() == Operators.REFERENCE) {
			var referenced = e.getExpression2();
			// (sur deux lignes Java, la première sans ligne LeekScript : l'expression y est évaluée)
			writer.noLine();
			value = referenced.isLeftValue() ? writer.expr(mainblock, referenced) : mValue.bytecodeL(mainblock, writer);
			ops = mValue.getOperations();
		} else {
			writer.line(getLocation());
			value = mValue == null ? JExpr.nul() : mValue.isLeftValue() ? writer.compileClone(mainblock, mValue) : mValue.bytecodeL(mainblock, writer);
			ops = mValue == null ? 0 : mValue.getOperations();
		}
		var box = writer.declare(this, leekscript.runner.values.Box.class, token.getWord(), boxGeneric);
		if (reusedBox instanceof BytecodeWriter.Slot holder) {
			var args = ops > 0 ? java.util.List.<JExpr>of(value, JExpr.of(ops)) : java.util.List.<JExpr>of(value);
			writer.emitStatement(new JExpr.Assign(holder, new JExpr.StaticCall(leekscript.runner.values.Box.class, "reuse", java.util.List.of(new JExpr.Read(holder), aiThis))));
			writer.emitStatement(new JExpr.Assign(box, new JExpr.Call(new JExpr.Read(holder), "init", args)));
			return;
		}
		var args = ops > 0 ? java.util.List.<JExpr>of(aiThis, value, JExpr.of(ops)) : java.util.List.<JExpr>of(aiThis, value);
		writer.emitStatement(new JExpr.Assign(box, new JExpr.New(leekscript.runner.values.Box.class, args)));
	}

	@Override
	public void writeBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		boolean counted = writer.isOperationsEnabled() && !writer.opsState.takeDefer();
		if (mainblock.getWordCompiler().getVersion() <= 1 && !unboxedV1) {
			writeBytecodeV1(mainblock, writer);
			return;
		}
		writer.line(getLocation());
		if (isCaptured()) {
			if (mValue instanceof LeekExpression e && e.getOperator() == Operators.REFERENCE) {
				writeCapturedReferenceBytecode(mainblock, writer, e.getExpression2());
				return;
			}
			// `final var u_x = new Wrapper<T>(new Box(ai, v)[, ops]);` : la boîte lue et écrite par les closures
			var javaType = writer.boxGeneric(leekscript.runner.Wrapper.class, type.getJavaName(mainblock.getVersion()));
			var wrapper = writer.declare(this, leekscript.runner.Wrapper.class, token.getWord(), javaType);
			if (mValue != null && mValue.trim() instanceof LeekAnonymousFunction) {
				// Déclarée avant sa valeur : la fonction peut s'appeler elle-même par la variable
				writer.emitStatement(new JExpr.Assign(wrapper, new JExpr.New(leekscript.runner.Wrapper.class, java.util.List.of(new JExpr.New(leekscript.runner.values.Box.class, java.util.List.of(writer.aiThis(), JExpr.nul()))))));
				writer.emitStatement(new JExpr.Call(new JExpr.Read(wrapper), "set", java.util.List.of(writer.expr(mainblock, mValue))));
				return;
			}
			var box = new JExpr.New(leekscript.runner.values.Box.class, java.util.List.of(writer.aiThis(), mValue != null ? writer.expr(mainblock, mValue) : JExpr.nul()));
			var args = mValue != null && mValue.getOperations() > 0 ? java.util.List.<JExpr>of(box, JExpr.of(mValue.getOperations())) : java.util.List.<JExpr>of(box);
			writer.emitStatement(new JExpr.Assign(wrapper, new JExpr.New(leekscript.runner.Wrapper.class, args)));
			return;
		}
		var javaType = writer.primitiveClass(this.type);
		var castHere = counted && this.type != Type.ANY && !this.type.isPrimitive();
		JExpr value;
		if (mValue == null) {
			value = writer.defaultValue(this.type);
		} else if (castHere) {
			value = writer.compileConvert(mainblock, 0, mValue, this.type);
		} else {
			value = writer.compileConvertTyped(mainblock, 0, mValue, this.type);
		}
		if (!counted && writer.groupsOps() && isSilent(mainblock)) writer.checkSilent(this, value);
		if (counted) {
			value = JExpr.call("ops", value, JExpr.of(1 + (mValue == null ? 0 : mValue.getOperations())));
			if (castHere) value = new JExpr.Cast(javaType, value);
		}
		// Déclarée après sa valeur : `var x = x` lit l'ancienne variable, comme en Java
		var local = writer.declare(this, writer.slotClass(this), token.getWord(), writer.genericNamed(getSlotJavaName(mainblock.getVersion())));
		writer.emitStatement(new JExpr.Assign(local, value));
	}

	@Override
	public int getEndBlock() {
		return 0;
	}

	public AbstractLeekBlock getFunction() {
		return this.function;
	}

	/** Capturée par une closure et rangée dans une Box que les closures partagent (cf isCapturedByValue). */
	public boolean isCaptured() {
		return captured && !isCapturedByValue();
	}

	/**
	 * v5 : capturée par une closure mais jamais réécrite ni partagée par référence, comme une
	 * variable effectivement finale en Java : la closure en garde une copie (champ `val$` de sa
	 * classe), sans Box. Le Box coûtait une opération à sa création : son site en écrit une à la
	 * place.
	 */
	public boolean isCapturedByValue() {
		return captured && valueCapture && !box && !iterator && !sharedBox;
	}

	/** Réécrite, partagée par référence (`@x`) ou lue dans sa propre valeur : sa capture garde une Box. */
	public void setSharedBox() {
		this.sharedBox = true;
	}

	/** Partagée par référence : `@x`, `var y = @x`, paramètre `@x`. */
	public void setAliased() {
		this.aliased = true;
		this.sharedBox = true;
	}

	/**
	 * v1 : la Box de cette variable n'est tenue que par elle (ni référence `@`, ni closure, ni itérateur) :
	 * la rendre par `return` ou la passer à une fonction ne partage donc rien qu'une copie ne donnerait.
	 * Lue à la génération du code, l'analyse finie : calculée une fois.
	 */
	public boolean isPrivateBox() {
		if (privateBox == null) {
			boolean result = box && !aliased && !isCaptured() && !iterator;
			if (result && boxSinks != null) for (var sink : boxSinks) if (sink.getAsBoolean()) { result = false; break; }
			privateBox = result;
			boxSinks = null;
		}
		return privateBox;
	}

	/** Ni réécrite après sa déclaration, ni aliasée, ni lue dans sa propre valeur (cf sharedBox). */
	public boolean keepsItsBox() {
		return !sharedBox;
	}

	/** v1 : `sharesBox` dira, l'analyse finie, si la Box de cette variable est confiée à autre chose. */
	public void addBoxSink(java.util.function.BooleanSupplier sharesBox) {
		if (boxSinks == null) boxSinks = new java.util.ArrayList<>(2);
		boxSinks.add(sharesBox);
	}

	public boolean isInitializing() {
		return initializing;
	}

	@Override
	public boolean putCounterBefore() {
		return false;
	}

	@Override
	public void preAnalyze(WordCompiler compiler) throws LeekCompilerException {
		// System.out.println("VD preAnalyze " + token.getWord());
		this.function = compiler.getCurrentFunction();
		if (mValue instanceof LeekExpression e && e.getOperator() == Operators.REFERENCE) setAliased();
		if (box) {
			// L'initialisation d'un `for` s'exécute à chaque entrée dans la boucle, pas à chaque passage
			var block = compiler.getCurrentBlock();
			if (block instanceof ForBlock f && f.isInitialisation(this)) block = block.getParent();
			if (!reuseRegistered) reuseRegistered = AbstractLeekBlock.registerReusedBox(block, this.function, this);
		}
		if (mValue != null && mValue.getType() instanceof FunctionType) {
			// Déclarée avant sa valeur : une closure de la valeur qui la lit (fonction récursive) la lirait
			// avant qu'elle ne soit posée, cf LeekVariable.preAnalyze
			registerVariable(compiler, this.type);
			initializing = true;
			mValue.preAnalyze(compiler);
			initializing = false;
		} else {
			if (mValue != null) mValue.preAnalyze(compiler);
			registerVariable(compiler, this.type);
		}
		if (variable != null) variable.initializedBy(mValue);
		// Non strict : une `var` qui ne reçoit que des valeurs exactes prend leur type (cf VarInference)
		if (variable != null && mValue != null && writtenType() == null && !iterator && !sharedBox) {
			compiler.getMainBlock().varInference(compiler).declare(this, mValue);
		}
	}

	@Override
	public void analyze(WordCompiler compiler) throws LeekCompilerException {
		// v5 : une nouvelle variable de ce nom n'hérite pas des affinages `nom.f` d'un champ ou
		// d'une globale homonyme qu'elle masque
		compiler.getMainBlock().invalidateNarrowingsThrough(token.getWord());
		if (mValue != null) {
			mValue.analyze(compiler);
			if (compiler.getMainBlock().hasEnums() && hasExplicitType()) leekscript.compiler.expression.EnumCases.checkMix(compiler, mValue.getLocation(), getEnum(), type, true, mValue);

			// Vérification du type de l'expression
			if (this.leekType != null) {
				// Écrite telle quelle dans la Box d'une variable capturée, sans compileConvert
				JavaWriter.setLiteralTarget(mValue, this.leekType.getType());
				var cast = NarrowingInfo.warningCast(this.leekType.getType(), mValue);
				cast = compiler.getMainBlock().strictContainerCast(cast, this.leekType.getType(), mValue.getType());
				if (cast.ordinal() > CastType.UPCAST.ordinal()) {

					if (cast == CastType.INCOMPATIBLE || compiler.getMainBlock().isStrict()) {
						var level = cast == CastType.INCOMPATIBLE ? AnalyzeErrorLevel.ERROR : AnalyzeErrorLevel.WARNING;
						var error = cast == CastType.INCOMPATIBLE ? Error.ASSIGNMENT_INCOMPATIBLE_TYPE : Error.DANGEROUS_CONVERSION_VARIABLE;

						compiler.addError(new AnalyzeError(mValue.getLocation(), level, error, new String[] {
							mValue.toString(),
							mValue.getType().toString(),
							this.token.getWord(),
							this.leekType.getType().toString(),
						}));
					}
				}
			}

			// Mode strict : la variable prend le type de l'expression si pas de type manuel
			if (compiler.getMainBlock().isStrict() && this.variable != null && this.leekType == null) {
				this.type = mValue.getType();
				this.variable.setType(mValue.getType());
			}
			// Non strict : le type déduit de toutes ses écritures (cf VarInference), comme s'il était écrit
			if (this.variable != null && this.leekType == null) {
				var inferred = compiler.getMainBlock().varInference(compiler).typeOf(this);
				if (inferred != null) {
					this.type = inferred;
					this.variable.setType(inferred);
				}
			}
		}
	}

	/**
	 * Le nom de l'itérateur d'un `for (var x in …)` est-il pris ? Comme pour `var`, il peut masquer une
	 * fonction homonyme en v5 (un nom de fonction du point d'entrée ne doit pas interdire une variable
	 * de boucle dans un module importé) ; pas une globale, que la boucle écrirait.
	 */
	public static boolean isIteratorNameTaken(WordCompiler compiler, Token token) {
		return isNameTaken(compiler, token, false);
	}

	/** Le nom d'une variable locale à déclarer est-il pris ? `globalShadowable` : elle peut masquer une globale (v5). */
	private static boolean isNameTaken(WordCompiler compiler, Token token, boolean globalShadowable) {
		var name = token.getWord();
		// Prédicat historique (inchangé en v1-4) : le nom est déjà pris par une globale/fonction program-wide
		// (vérifié seulement en 1.1 car léger bug en 1.0 avec les includes) ou par une variable visible dans la
		// chaîne de blocs (hasVariable est polymorphe : FunctionBlock isole ses propres locales).
		boolean global = compiler.getMainBlock().hasGlobal(name);
		boolean nameTaken = (compiler.getVersion() >= 2 && (global || compiler.getMainBlock().hasUserFunction(name, true)))
			|| compiler.getCurrentBlock().hasVariable(name);
		if (!nameTaken || !LanguageFeature.VARIABLE_SHADOWING.enabledIn(compiler.getVersion())) return nameTaken;
		// en v5, une variable locale peut MASQUER une fonction ou une globale homonyme (la résolution en
		// lecture priorise déjà la locale). Restent interdits : la redéclaration d'une locale (même scope), le
		// masquage d'une locale parente et le masquage d'une classe.
		LeekVariable existing = compiler.getCurrentBlock().getVariable(name, false);
		// existing == null => le conflit vient du registre program-wide (fonction/globale) => masquable.
		var type = existing == null ? null : existing.getVariableType();
		boolean shadowable = (existing == null || type == VariableType.FUNCTION || type == VariableType.GLOBAL)
			&& (globalShadowable || !(global || type == VariableType.GLOBAL));
		return !shadowable;
	}

	private void registerVariable(WordCompiler compiler, Type type) throws LeekCompilerException {
		// Variables interdites
		if (compiler.getVersion() >= 2 && token.getWord().equals("this")) {
			compiler.addError(new AnalyzeError(token, AnalyzeErrorLevel.ERROR, Error.THIS_NOT_ALLOWED_HERE));
		} else {
			boolean nameTaken = isNameTaken(compiler, token, true);
			if (nameTaken) {
				compiler.addError(new AnalyzeError(token, AnalyzeErrorLevel.ERROR, Error.VARIABLE_NAME_UNAVAILABLE, new String[] {
					token.getWord()
				}));
			} else {
				// On ajoute la variable
				this.variable = new LeekVariable(token, VariableType.LOCAL, type, this);
				if (annotations != null) {
					for (var a : annotations) this.variable.addAnnotation(a);
				}
				compiler.getCurrentBlock().addVariable(this.variable);
			}
		}
	}

	public void setCaptured() {
		this.captured = true;
	}

	public void setBox() {
		this.box = true;
	}

	public void setFunction(AbstractLeekBlock function) {
		this.function = function;
	}

	@Override
	public int getOperations() {
		return 0;
	}

	@Override
	public Location getLocation() {
		if (this.leekType != null) {
			return new Location(this.leekType.getLocation(), token.getLocation());
		}
		return token.getLocation();
	}

	@Override
	public int getNature() {
		// TODO Auto-generated method stub
		return 0;
	}

	@Override
	public Type getType() {
		return type;
	}

	/** #43 T3 : spécialise le type déclaré (paramètre d'une variante monomorphisée v5). */
	public void setType(Type type) {
		this.type = type;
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

	public LeekVariable getVariable() {
		return this.variable;
	}
}
