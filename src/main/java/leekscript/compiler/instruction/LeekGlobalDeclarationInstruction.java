package leekscript.compiler.instruction;

import leekscript.compiler.Token;
import leekscript.common.Type;
import leekscript.common.Type.CastType;
import leekscript.compiler.AnalyzeError;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.Location;
import leekscript.compiler.NarrowingInfo;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.AnalyzeError.AnalyzeErrorLevel;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.Expression;
import leekscript.compiler.expression.LeekArray;
import leekscript.compiler.expression.LeekBoolean;
import leekscript.compiler.expression.LeekExpression;
import leekscript.compiler.expression.LeekExpressionException;
import leekscript.compiler.expression.LeekNumber;
import leekscript.compiler.expression.LeekParenthesis;
import leekscript.compiler.expression.LeekString;
import leekscript.compiler.expression.Operators;
import leekscript.compiler.expression.LeekType;
import leekscript.compiler.expression.LeekVariable;
import leekscript.compiler.expression.LeekVariable.VariableType;
import leekscript.common.Annotation;
import leekscript.common.Error;

import java.util.EnumSet;
import java.util.Set;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;
import leekscript.compiler.bytecode.Unsupported;
import java.lang.classfile.Label;

public class LeekGlobalDeclarationInstruction extends LeekInstruction implements leekscript.compiler.Annotatable {

	private final Token token;
	private final Token variableToken;
	private Expression mValue = null;
	private Type type;
	private LeekType leekType;
	private LeekVariable variable;
	// Lazy : la grande majorité des globals n'ont aucune annotation.
	private EnumSet<Annotation> annotations = null;
	// true (global) = champ initialisé UNE fois (garde g_init, persiste sur le combat).
	// false (var top-level v5) = champ RÉ-INITIALISÉ chaque tour (pas de garde g_init).
	private boolean persistent = true;
	// Module v5 propriétaire (préfixe le nom du champ). null = module principal.
	private leekscript.compiler.bloc.Module module;
	// v5 strict : valeur analysée avant les fonctions (cf analyzeEarly), pas une seconde fois
	private boolean analyzedEarly = false;

	public LeekGlobalDeclarationInstruction(Token token, Token variableToken, LeekType leekType) {
		this.token = token;
		this.variableToken = variableToken;
		this.leekType = leekType;
	}

	public void setPersistent(boolean persistent) {
		this.persistent = persistent;
	}

	public boolean isPersistent() {
		return persistent;
	}

	public leekscript.compiler.bloc.Module getModule() {
		return module;
	}

	/** Type écrit dans la déclaration (`export var integer x`). */
	public boolean isTyped() {
		return leekType != null;
	}

	public LeekType getLeekType() {
		return leekType;
	}

	public Token getNameToken() {
		return variableToken;
	}

	public void setModule(leekscript.compiler.bloc.Module module) {
		this.module = module;
	}

	/** Nom du champ Java (`g_<internalName>`), dans la classe de son module. */
	public String getInternalName() {
		return variableToken.getWord();
	}

	@Override
	public void addAnnotation(Annotation a) {
		if (annotations == null) annotations = EnumSet.noneOf(Annotation.class);
		annotations.add(a);
	}

	public void setValue(Expression value) {
		mValue = value;
	}

	public String getName() {
		return variableToken.getWord();
	}

	@Override
	public String getCode() {
		if (mValue != null) {
			return "global " + variableToken.getWord() + " = " + mValue.toString() + ";";
		} else {
			return "global " + variableToken.getWord() + ";";
		}
	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		final String name = getInternalName();
		// Persistant (global) : init une seule fois, gardée par g_init. Non persistant
		// (var top-level v5) : ré-init nue, l'assignation re-tourne à chaque runIA.
		if (persistent) writer.addCode("if (!g_init_" + name + ") { ");
		if (mainblock.getWordCompiler().getVersion() >= 2) {
			writer.addCode("g_" + name + " = ");
			if (mValue != null) {
				if (variable.getType() != Type.ANY) {
					writer.addCode("(" + variable.getType().getJavaPrimitiveName(mainblock.getVersion()) + ") ");
				}
				if (mValue.getOperations() > 0) writer.addCode("ops(");
				writer.compileConvert(mainblock, 0, mValue, variable.getType(), false);
				if (mValue.getOperations() > 0) writer.addCode(", " + mValue.getOperations() + ")");
			} else {
				writer.addCode(this.variable.getType().getDefaultValue(writer, mainblock.getVersion()));
			}
		} else {
			// Même type que la déclaration du champ (MainLeekBlock) : en strict, celui inféré de la
			// valeur, que la variable perd à sa première affectation
			writer.addCode("g_" + name + " = new Box<" + type.getJavaName(mainblock.getVersion()) + ">(" + writer.getAIThis() + ", ");
			if (mValue != null) mValue.compileL(mainblock, writer, false);
			else writer.addCode("null");
			writer.addCode(", " + (mValue != null ? mValue.getOperations() : 0) + ")");
		}
		writer.addCode(";");
		if (persistent) writer.addCode(" g_init_" + name + " = true;");
		if (mainblock.getWordCompiler().getVersion() >= 2) writer.addCode(" ops(1);");
		writer.addLine(persistent ? " }" : "", getLocation());
	}

	@Override
	public void writeBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		final String name = getInternalName();
		writer.line(getLocation());
		var field = writer.field("g_" + name);
		Label skip = null;
		if (persistent) {
			// if (!g_init_x) { … }
			skip = writer.newLabel();
			writer.jump(new JExpr.Read(writer.field("g_init_" + name)), true, skip);
		}
		JExpr value;
		boolean v1 = mainblock.getWordCompiler().getVersion() < 2;
		if (v1) {
			// `g_x = new Box<T>(ai, <compileL ou null>, ops)`, sans ops(1)
			value = new JExpr.New(leekscript.runner.values.Box.class, java.util.List.of(writer.aiThis(), mValue != null ? mValue.bytecodeL(mainblock, writer) : JExpr.nul(), JExpr.of(mValue != null ? mValue.getOperations() : 0)));
		} else if (mValue != null) {
			value = writer.compileConvert(mainblock, 0, mValue, variable.getType());
			if (mValue.getOperations() > 0) value = JExpr.call("ops", value, JExpr.of(mValue.getOperations()));
			if (variable.getType() != Type.ANY) value = new JExpr.Cast(writer.primitiveClass(variable.getType()), value);
		} else {
			value = writer.defaultValue(this.variable.getType());
		}
		writer.emitStatement(new JExpr.Assign(field, value));
		if (persistent) writer.emitStatement(new JExpr.Assign(writer.field("g_init_" + name), JExpr.of(true)));
		if (!v1) writer.emitStatement(JExpr.call("ops", JExpr.of(1)));
		if (persistent) writer.bind(skip);
	}

	@Override
	public int getEndBlock() {
		return 0;
	}

	@Override
	public boolean putCounterBefore() {
		return false;
	}

	public void declare(WordCompiler compiler) {
		// On ajoute la variable
		this.variable = new LeekVariable(compiler, variableToken, VariableType.GLOBAL, leekType == null ? Type.ANY : leekType.getType());

		this.variable.setGlobalDeclaration(this);
		this.variable.setGlobalModule(module);
		this.type = this.variable.getType();
		if (annotations != null) {
			for (var a : annotations) this.variable.addAnnotation(a);
		}
		// Registre module-aware (clé = nom interne préfixé), pour résoudre les imports.
		compiler.getMainBlock().addGlobalVar((module == null ? "" : module.prefix()) + getInternalName(), this.variable);
		// Le module principal garde ses globales dans le bloc partagé (résolution par
		// chaîne de blocs, byte-identique) ; un module importé NON (anti-fuite + collision).
		if (module == null || module.isMain()) {
			compiler.getCurrentBlock().addVariable(this.variable);
		}
	}

	@Override
	public void preAnalyze(WordCompiler compiler) throws LeekCompilerException {
		// // On ajoute la variable
		// this.variable = new LeekVariable(compiler, variableToken, VariableType.GLOBAL, leekType == null ? Type.ANY : leekType.getType());
		// this.type = this.variable.getType();
		// compiler.getCurrentBlock().addVariable(this.variable);

		if (mValue != null) {
			mValue.preAnalyze(compiler);
		}
		if (variable != null) variable.initializedBy(mValue);
	}

	@Override
	public void analyze(WordCompiler compiler) throws LeekCompilerException {
		if (mValue != null) {
			if (!analyzedEarly) mValue.analyze(compiler);
			if (leekType != null && compiler.getMainBlock().hasEnums()) leekscript.compiler.expression.EnumCases.checkMix(compiler, mValue.getLocation(), leekType.getEnum(), leekType.getType(), true, mValue);

			// Vérification du type de l'expression
			if (this.leekType != null) {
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

			// LS5+ : la variable prend le type de l'expression si pas de type manuel
			if (compiler.getMainBlock().isStrict() && this.variable != null && this.leekType == null) {
				this.type = mValue.getType();
				this.variable.setType(mValue.getType());
			}
		}
	}

	public LeekVariable getVariable() {
		return variable;
	}

	/**
	 * v5 strict : analyse d'avance une valeur simple, pour que la globale ait son type avant l'analyse
	 * des fonctions, qui précède celle du bloc principal où elle est déclarée : sinon une fonction la
	 * voit en `any` et son code passe par les opérations génériques (`less(i, g_N)`, `get(g_xs, i)`).
	 * Simple : littéraux, tableaux non vides, arithmétique, globales déjà typées ainsi (`typed`). Rien
	 * qui dépende des fonctions, pas encore analysées. Rend vrai si la globale a pris son type.
	 */
	public boolean analyzeEarly(WordCompiler compiler, Set<LeekVariable> typed) throws LeekCompilerException {
		if (leekType != null || mValue == null || variable == null) return false;
		if (module != null && !module.isMain()) return false;
		if (!isSimple(mValue, typed)) return false;
		mValue.analyze(compiler);
		analyzedEarly = true;
		type = mValue.getType();
		variable.setType(type);
		return true;
	}

	private static boolean isSimple(Expression e, Set<LeekVariable> typed) {
		return switch (e) {
			case LeekNumber n -> true;
			case LeekString str -> true;
			case LeekBoolean b -> true;
			case LeekParenthesis p -> isSimple(p.getExpression(), typed);
			case LeekVariable v -> typed.contains(v.getVariable());
			// Un tableau vide serait un Array<never> : un push dans une fonction deviendrait une erreur
			case LeekArray a -> !a.getValues().isEmpty() && a.getValues().stream().allMatch(value -> isSimple(value, typed));
			case LeekExpression x -> switch (x.getOperator()) {
				case Operators.UNARY_MINUS -> x.getExpression1() == null && isSimple(x.getExpression2(), typed);
				case Operators.ADD, Operators.MINUS, Operators.MULTIPLIE, Operators.DIVIDE ->
					x.getExpression1() != null && x.getExpression2() != null && isSimple(x.getExpression1(), typed) && isSimple(x.getExpression2(), typed);
				default -> false;
			};
			default -> false;
		};
	}

	@Override
	public int getOperations() {
		return 0;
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
		return type;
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
