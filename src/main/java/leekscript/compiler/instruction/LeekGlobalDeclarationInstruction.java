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
import leekscript.compiler.expression.LeekExpressionException;
import leekscript.compiler.expression.LeekType;
import leekscript.compiler.expression.LeekVariable;
import leekscript.compiler.expression.LeekVariable.VariableType;
import leekscript.common.Annotation;
import leekscript.common.Error;

import java.util.EnumSet;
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
	// v5 strict : type de la valeur initiale posé avant l'analyse des fonctions (cf preType)
	private Type preType;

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
			mValue.analyze(compiler);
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
				// Le type posé d'avance (preType) a servi à analyser les fonctions : il doit être celui-ci
				if (preType != null && !preType.equals(mValue.getType())) throw new GlobalPreTypeMismatch();
				this.type = mValue.getType();
				this.variable.setType(mValue.getType());
			}
		}
	}

	/**
	 * v5 strict : pose d'avance le type de la globale, pris de sa valeur initiale, pour que les
	 * fonctions, analysées avant le bloc principal, la voient typée (sinon `any`, et le code généré
	 * passe par les opérations génériques). Seulement pour une valeur dont le type se lit sans
	 * analyse : littéraux, tableaux de littéraux, arithmétique sur des globales déjà typées.
	 * L'analyse de la déclaration vérifie ensuite que c'est bien son type (GlobalPreTypeMismatch).
	 */
	public boolean preType() {
		if (leekType != null || mValue == null || variable == null) return false;
		if (module != null && !module.isMain()) return false;
		var t = staticType(mValue);
		if (t == null) return false;
		preType = t;
		type = t;
		variable.setType(t);
		return true;
	}

	private static boolean isScalar(Type t) {
		return t == Type.INT || t == Type.REAL || t == Type.BOOL || t == Type.STRING;
	}

	private static boolean isNumber(Type t) {
		return t == Type.INT || t == Type.REAL;
	}

	/** Le type d'une valeur simple, tel que l'analyse le trouvera, ou null si on ne le sait pas d'avance. */
	private static Type staticType(Expression e) {
		if (e instanceof leekscript.compiler.expression.LeekNumber || e instanceof leekscript.compiler.expression.LeekString || e instanceof leekscript.compiler.expression.LeekBoolean) {
			return isScalar(e.getType()) ? e.getType() : null;
		}
		if (e instanceof leekscript.compiler.expression.LeekParenthesis p) return staticType(p.getExpression());
		if (e instanceof LeekVariable v) {
			var declaration = v.getVariable();
			if (declaration == null || declaration.getVariableType() != VariableType.GLOBAL) return null;
			return isScalar(declaration.getType()) ? declaration.getType() : null;
		}
		if (e instanceof leekscript.compiler.expression.LeekExpression x) {
			var op = x.getOperator();
			if (op == leekscript.compiler.expression.Operators.UNARY_MINUS) {
				var t = x.getExpression1() == null ? staticType(x.getExpression2()) : null;
				return t != null && isNumber(t) ? t : null;
			}
			if (op != leekscript.compiler.expression.Operators.ADD && op != leekscript.compiler.expression.Operators.MINUS
				&& op != leekscript.compiler.expression.Operators.MULTIPLIE && op != leekscript.compiler.expression.Operators.DIVIDE) return null;
			if (x.getExpression1() == null || x.getExpression2() == null) return null;
			var a = staticType(x.getExpression1());
			var b = staticType(x.getExpression2());
			if (a == null || b == null || !isNumber(a) || !isNumber(b)) return null;
			var t = op == leekscript.compiler.expression.Operators.ADD ? a.add(b)
				: op == leekscript.compiler.expression.Operators.MINUS ? a.sub(b)
				: op == leekscript.compiler.expression.Operators.MULTIPLIE ? a.mul(b)
				: Type.REAL;
			return isNumber(t) ? t : null;
		}
		if (e instanceof leekscript.compiler.expression.LeekArray array) {
			if (array.getValues().isEmpty()) return null;
			var types = new java.util.HashSet<Type>();
			for (var value : array.getValues()) {
				var t = staticType(value);
				if (t == null) return null;
				types.add(t);
			}
			if (types.size() != 1) return null;
			return Type.array(types.iterator().next());
		}
		return null;
	}

	/**
	 * Le type posé d'avance diffère de celui de l'analyse : la compilation reprend sans pré-typage
	 * (cf IACompiler). Ne doit pas arriver ; c'est un filet, pas un chemin normal.
	 */
	public static class GlobalPreTypeMismatch extends RuntimeException {
		public GlobalPreTypeMismatch() {
			super(null, null, false, false);
		}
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
