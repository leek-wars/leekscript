package leekscript.compiler.expression;

import java.io.FileNotFoundException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.stream.Collectors;

import leekscript.compiler.AIFile;
import leekscript.compiler.AnalyzeError;
import leekscript.compiler.Hover;
import leekscript.compiler.Token;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.StandardDispatch;
import leekscript.compiler.UserDispatch;
import leekscript.compiler.OverloadDispatch;
import leekscript.compiler.Location;
import leekscript.compiler.NarrowingInfo;
import leekscript.compiler.PurityChecker;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.AnalyzeError.AnalyzeErrorLevel;
import leekscript.compiler.bloc.ClassMethodBlock;
import leekscript.compiler.bloc.FunctionBlock;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.LeekVariable.VariableType;
import leekscript.compiler.instruction.ClassDeclarationInstruction;
import leekscript.compiler.instruction.ClassDeclarationInstruction.ClassDeclarationMethod;
import leekscript.runner.CallableVersion;
import leekscript.runner.LeekFunctions;
import leekscript.runner.classes.SystemClass;
import java.util.Map;

import leekscript.common.AccessLevel;
import leekscript.common.ArrayType;
import leekscript.common.ClassType;
import leekscript.common.ClassValueType;
import leekscript.common.ParameterizedClassType;
import leekscript.common.CompoundType;
import leekscript.common.Error;
import leekscript.common.FunctionType;
import leekscript.common.IntervalType;
import leekscript.common.LanguageFeature;
import leekscript.common.MapType;
import leekscript.common.SetType;
import leekscript.common.Type;
import leekscript.common.Type.CastType;
import leekscript.common.TypeVariable;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.GenericFunctions;
import leekscript.compiler.bytecode.JExpr;
import leekscript.compiler.bytecode.JTypes;
import leekscript.compiler.bytecode.Unsupported;

public class LeekFunctionCall extends Expression {

	private Token openParenthesis = null;
	private Token closingParenthesis = null;
	private final ArrayList<Expression> mParameters = new ArrayList<Expression>();
	private Expression mExpression = null;
	private Type type = Type.ANY;
	private boolean unsafe = false;
	private boolean strictNullArgument = false;
	private ArrayList<CallableVersion> callable_versions = null;
	private LeekFunctions system_function = null;
	private boolean is_method = false;
	private boolean is_static_method = false;
	// Appel de méthode sur un type natif : `array.sort()`, `array.map(f)` (v5, OO
	// stdlib). Résolu comme `sort(array)` mais codegen `((ArrayLeekValue) array).sort(ai)`.
	private boolean is_builtin_method = false;
	// Appel de fonction de namespace built-in : `Math.sqrt(x)`, `Math.rand()` (v5,
	// stdlib objet). Résolu et généré comme l'ancienne forme libre `sqrt(x)`, juste
	// qualifié par le namespace ; réutilise tout le chemin system_function.
	private boolean is_namespace_function = false;
	// v5 : appel d'une fonction de l'API d'une enum (cf EnumCases), `c.name()` ou `Color.values()`
	private EnumCases.ApiCall enumCall = null;
	// v5 (3c) : `Ns.func(args)` où Ns est un namespace de module (import * as Ns).
	private leekscript.compiler.bloc.FunctionBlock namespaceUserFunction = null;
	// v5 (3c) : `new Ns.Class(args)` — classe d'un namespace de module.
	private leekscript.compiler.instruction.ClassDeclarationInstruction namespaceConstructorClass = null;
	// Un cast `((Type) …)` de retour effacé générique a été ouvert sur le callee : il
	// faut le refermer après la parenthèse finale de l'appel (précédence Java : sinon
	// `(Type) x.m()` se lit `(Type)(x.m())` et casse un accès chaîné `x.m().n()`).
	private boolean wrapReturnCast = false;
	private ClassDeclarationMethod method;
	private ClassMethodBlock constructorBlock = null;
	/** `new Array(n[, valeur])` (v5, cf analyzeArraySizeConstructor) */
	private boolean arraySize;
	/** Son élément visé (déclaration, affectation, argument typés : cf setArrayTarget), null sans cible */
	private Type arrayElementTarget;
	private Type functionType = Type.ANY;
	private FunctionBlock resolvedFunction = null;
	// v1 : l'appel s'écrit dans `load(…)`, qui lit aussitôt son résultat (cf FunctionBlock.markBoxedReturnV1)
	private boolean valueContextV1 = false;
	// @tailrec sur méthode : bloc de la méthode courante quand CET appel est une
	// récursion directe (this.m() / m() / Class.m()). Pour les fonctions ce rôle est
	// tenu par resolvedFunction ; les méthodes ne sont pas des FunctionBlock.
	private ClassMethodBlock resolvedMethod = null;
	// #43 T3 (monomorphisation) : variante spécialisée vers laquelle ce site d'appel dispatche
	// (selon le profil de types de ses arguments). null = appel de la fonction générique.
	private FunctionBlock resolvedVariant = null;
	// surcharge sélectionnée pour ce site (nom Java + types de params utilisés au codegen).
	// null = nom non surchargé. Le codegen substitue user_function par cette surcharge.
	private FunctionBlock resolvedOverload = null;
	// Surcharges départagées au runtime (argument union de nombres), cf OverloadDispatch
	private OverloadDispatch overloadDispatch = null;
	// @tailrec : vrai si cet appel est l'expression directe d'un `return` non
	// optionnel (position terminale). Renseigné par LeekReturnInstruction.analyze.
	private boolean tailPosition = false;

	// Méthodes natives exposées en `u_` sur la classe de base des objets générés
	// (NativeObjectLeekValue), ex: keys(). Un `super.method()` vers l'une d'elles
	// compile correctement en `super.u_method()` même sans déclaration utilisateur,
	// donc l'analyse ne doit pas la rejeter. Clés sous la forme "nom_arité".
	private static final java.util.Set<String> NATIVE_OBJECT_METHODS = computeNativeObjectMethods();
	private static java.util.Set<String> computeNativeObjectMethods() {
		var set = new java.util.HashSet<String>();
		for (var m : leekscript.runner.AI.NativeObjectLeekValue.class.getMethods()) {
			if (m.getName().startsWith("u_")) {
				set.add(m.getName().substring(2) + "_" + m.getParameterCount());
			}
		}
		return set;
	}

	// Natifs qui ne font que lire la map passée en premier argument (cf preAnalyze)
	private static final java.util.Set<String> MAP_READERS = java.util.Set.of("mapContainsKey", "mapContains", "mapGet",
		"mapSize", "mapIsEmpty", "mapKeys", "mapKeySet", "mapValues", "mapSearch", "mapMin", "mapMax", "mapSum", "mapAverage", "count");

	public LeekFunctionCall(Token openParenthesis) {
		this.openParenthesis = openParenthesis;
		this.openParenthesis.setExpression(this);
	}

	public void setExpression(Expression expression) {
		mExpression = expression;
	}

	public void setClosingParenthesis(Token closingParenthesis) {
		this.closingParenthesis = closingParenthesis;
		this.closingParenthesis.setExpression(this);
	}

	public void addParameter(Expression param) {
		mParameters.add(param);
	}

	public FunctionBlock getResolvedFunction() {
		return resolvedFunction;
	}

	// Callable vers lequel CET appel résout — la fonction (resolvedFunction) OU la
	// méthode (resolvedMethod) selon le chemin de résolution. Sert au marquage @tailrec
	// (LeekReturnInstruction.markTailCalls) et au narrowing type guard (NarrowingInfo).
	public leekscript.compiler.bloc.AbstractLeekBlock getResolvedCallable() {
		return resolvedFunction != null ? resolvedFunction : resolvedMethod;
	}

	// Méthode résolue par CET appel (this.m() / m() / Class.m()). Mémorisée pour le
	// narrowing type guard et, si l'appel est un auto-appel direct vers une méthode
	// @tailrec, enregistrée pour validation de sa position terminale (mirror du cas
	// fonction de LeekFunctionCall.analyze, branche VariableType.FUNCTION).
	private void resolveMethod(WordCompiler compiler, ClassMethodBlock block) {
		resolvedMethod = block;
		if (block == compiler.getCurrentFunction() && block.hasAnnotation(leekscript.common.Annotation.TAILREC)) {
			block.registerRecursiveCall(this);
		}
	}

	public void setTailPosition(boolean tailPosition) {
		this.tailPosition = tailPosition;
	}

	public boolean isTailPosition() {
		return tailPosition;
	}

	@Override
	public int getNature() {
		return FUNCTION;
	}

	@Override
	public Type getType() {
		return type;
	}

	@Override
	public Hover hover(Token token) {
		if (constructorBlock != null) {
			return new Hover(type, token.getLocation(), constructorBlock.getLocation());
		}
		return super.hover(token);
	}

	/** v5 : appel d'une fonction de l'API d'une enum, `c.name()`, `Color.values()`… (cf EnumCases.Api). */
	private boolean analyzeEnumFunction(WordCompiler compiler) throws LeekCompilerException {
		if (!compiler.getMainBlock().hasEnums() || !(mExpression instanceof LeekObjectAccess access) || access.getField() == null) return false;
		enumCall = EnumCases.resolve(access.getObject(), access.getField());
		if (enumCall == null) return false;
		for (var parameter : mParameters) {
			parameter.analyze(compiler);
			operations += parameter.getOperations();
		}
		if (mParameters.size() != enumCall.api().arity) {
			compiler.addError(new AnalyzeError(access.getFieldToken(), AnalyzeErrorLevel.ERROR, Error.INVALID_PARAMETER_COUNT));
		}
		type = enumCall.api().returnType(enumCall.enumClass().getEnumValueType());
		// Comme une fonction système ; `value()` est la valeur elle-même
		if (enumCall.api().runtimeMethod != null) operations += 1;
		return true;
	}

	@Override
	public leekscript.compiler.instruction.ClassDeclarationInstruction getEnum() {
		if (enumCall != null) return enumCall.api().returnsConstant() ? enumCall.enumClass() : null;
		// Fonction ou méthode dont le type de retour écrit est une enum
		if (resolvedMethod != null) return resolvedMethod.getReturnEnum();
		if (resolvedFunction != null) return resolvedFunction.getReturnEnum();
		return null;
	}

	/** L'argument passé à la table de l'enum : le receveur ou le paramètre, null pour `values()`. */
	private Expression enumArgument() {
		if (enumCall.receiver() != null) return enumCall.receiver();
		return mParameters.isEmpty() ? null : mParameters.get(0);
	}

	/** Le résultat de la table est un Object à caster, sauf un rang (long) ou un tableau. */
	private boolean enumResultCast() {
		return type != Type.INT && !type.isArray();
	}

	private void writeEnumFunction(MainLeekBlock mainblock, JavaWriter writer) {
		var method = enumCall.api().runtimeMethod;
		if (method == null) {
			writer.compileConvert(mainblock, 0, enumCall.receiver(), type, true);
			return;
		}
		writer.addCode("(");
		if (enumResultCast()) writer.addCode("(" + type.getJavaName(mainblock.getVersion()) + ") ");
		writer.addCode(enumCall.enumClass().javaClassValue(writer) + "." + method + "(");
		var argument = enumArgument();
		if (argument != null) writer.compileConvert(mainblock, 0, argument, Type.ANY, false);
		writer.addCode("))");
	}

	private JExpr bytecodeEnumFunction(MainLeekBlock mainblock, BytecodeWriter writer) {
		var method = enumCall.api().runtimeMethod;
		if (method == null) return writer.compileConvert(mainblock, 0, enumCall.receiver(), type);
		var argument = enumArgument();
		JExpr call = new JExpr.Call(enumCall.enumClass().bytecodeClassValue(writer), method, argument == null ? List.of() : List.of(writer.compileConvert(mainblock, 0, argument, Type.ANY)));
		if (enumResultCast()) call = new JExpr.Cast(writer.javaClass(type), call);
		return call;
	}

	public boolean isConstructorCall() {
		return constructorBlock != null;
	}

	public int getParameterCount() {
		return mParameters.size();
	}

	public Expression getParameter(int index) {
		return mParameters.get(index);
	}

	public Expression getCallExpression() {
		return mExpression;
	}

	/** `t[i](args)` : son Java (executeArrayAccess) est un Object, quel que soit son type. */
	public static boolean callsArrayElement(Expression expression) {
		return expression.trim() instanceof LeekFunctionCall call && call.mExpression instanceof LeekArrayAccess;
	}

	/** Nom de la fonction native appelée (connu dès le preAnalyze), ou null. */
	public String systemFunctionName() {
		return mExpression instanceof LeekVariable function && function.getVariableType() == VariableType.SYSTEM_FUNCTION ? function.getName() : null;
	}

	@Override
	public String toString() {
		String str = mExpression.toString() + "(";
		for(int i = 0; i < mParameters.size(); i++){
			if(i > 0) str += ", ";
			str += mParameters.get(i).toString();
		}
		return str + ")";
	}

	@Override
	public boolean validExpression(WordCompiler compiler, MainLeekBlock mainblock) throws LeekExpressionException {
		if(mExpression == null || !mExpression.validExpression(compiler, mainblock)) return false;

		//Vérification de chaque paramètre
		for(Expression parameter : mParameters){
			parameter.validExpression(compiler, mainblock);
		}
		return true;
	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		if (arraySize) {
			writeArraySizeConstructor(mainblock, writer);
			return;
		}
		if (mainblock.getVersion() == 1 && type == Type.ANY) {
			writer.addCode("load(");
			valueContextV1 = true;
			try {
				compileL(mainblock, writer, false);
			} finally {
				valueContextV1 = false;
			}
			writer.addCode(")");
		} else {
			compileL(mainblock, writer, parenthesis);
		}
	}

	/**
	 * v1 : l'argument `i` part par valeur. Une fonction système reçoit toujours la valeur ; une fonction
	 * utilisateur connue copie un paramètre non `@` (`new Box(ai, copy(p))`), qu'elle reçoive la Box ou
	 * la valeur : elle ne garde donc pas la Box. Ailleurs
	 * (appel dynamique, fonction redéfinie, paramètre `@`), l'appelé reçoit la Box elle-même.
	 */
	private boolean passesValueV1(MainLeekBlock main, int i) {
		if (system_function != null) return true;
		if (!(mExpression instanceof LeekVariable v) || v.getVariableType() != VariableType.FUNCTION || main.isRedefinedFunction(v.getName())) return false;
		var function = resolvedOverload != null ? resolvedOverload : v.getResolvedFunction(main);
		return function != null && i < function.countParameters() && !function.isReference(i);
	}

	/**
	 * v1 : l'argument `i`, une variable locale, part par sa valeur vers un paramètre non `@` d'une fonction
	 * utilisateur connue. L'appelé ne lit la Box qu'après l'évaluation de tous les arguments : la variable
	 * ne doit donc pas pouvoir changer entre-temps, ni par un argument suivant (jamais réécrite), ni par
	 * une closure ou une référence (Box privée).
	 */
	private boolean argumentByValueV1(MainLeekBlock main, int i) {
		var argument = mParameters.get(i);
		return passesValueV1(main, i) && LeekVariable.hasPrivateBoxV1(argument) && ((LeekVariable) argument.trim()).getDeclaration().keepsItsBox();
	}

	/**
	 * v1 : l'argument `i` part vers un paramètre typé (écrit, ou par l'inférence, cf VarInference.parameter) d'une
	 * fonction utilisateur connue : il est converti à sa place dans l'ordre des arguments, sa Box n'est pas confiée.
	 */
	private boolean convertedArgumentV1(MainLeekBlock main, int i) {
		// Le même critère que l'écriture des arguments (cf bytecodeUserCall)
		return system_function == null && passesValueV1(main, i) && functionType.getArgument(mParameters.size(), i) != Type.ANY;
	}

	/** `f_<nom>(args)` : appel direct de la fonction utilisateur, arguments convertis vers ses paramètres. */
	private JExpr bytecodeUserCall(MainLeekBlock mainblock, BytecodeWriter writer, LeekVariable variable) {
		var user_function = variable.getResolvedFunction(mainblock);
		if (resolvedOverload != null) user_function = resolvedOverload;
		if (user_function == null) throw new Unsupported("fonction non résolue");
		if (overloadDispatch != null) {
			var arguments = new ArrayList<JExpr>();
			for (int i = 0; i < mParameters.size(); i++) arguments.add(writer.compileConvertTyped(mainblock, i, mParameters.get(i), Type.ANY));
			return writer.overloadFunction(overloadDispatch, arguments);
		}
		var target = resolvedVariant != null ? resolvedVariant : user_function;
		var arguments = new ArrayList<JExpr>();
		for (int i = 0; i < mParameters.size(); i++) {
			var argType = functionType.getArgument(mParameters.size(), i);
			// v1 : un paramètre non typé reçoit la l-value (sa boîte)
			if (mainblock.getVersion() < 2 && argType == Type.ANY) arguments.add(argumentByValueV1(mainblock, i) ? writer.expr(mainblock, mParameters.get(i)) : mParameters.get(i).bytecodeL(mainblock, writer));
			else arguments.add(writer.compileConvertTyped(mainblock, i, mParameters.get(i), argType));
		}
		if (mainblock.getVersion() == 1 && !valueContextV1) {
			writer.markBoxedReturnV1(user_function);
			writer.markBoxedReturnV1(target);
		}
		JExpr call = writer.self(user_function.getModule(), "f_" + target.getInternalName(), target.bytecodeParameters(writer, mParameters.size()),
			writer.primitiveClass(target.getType().returnType()), arguments);
		if (user_function.getType().returnType().containsTypeVariable() && this.type != Type.ANY && this.type != Type.VOID) {
			call = new JExpr.Cast(writer.javaClass(this.type), call);
		}
		return call;
	}

	// ---- Backend bytecode : appels de fonctions système (v4+, surcharge connue à la compilation) ----

	@Override
	public JExpr toBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		if (arraySize) return bytecodeArraySizeConstructor(mainblock, writer);
		// v1 : un résultat any est chargé (sa boîte éventuelle déréférencée)
		if (mainblock.getVersion() == 1 && type == Type.ANY) {
			valueContextV1 = true;
			try {
				return JExpr.call("load", bytecodeL(mainblock, writer));
			} finally {
				valueContextV1 = false;
			}
		}
		return bytecodeL(mainblock, writer);
	}

	@Override
	public JExpr bytecodeL(MainLeekBlock mainblock, BytecodeWriter writer) {
		if (enumCall != null) return bytecodeEnumFunction(mainblock, writer);
		if (isEliminable(mainblock)) {
			var classification = resolvedFunction.getBodyClassification(mainblock);
			if (classification.kind() == ConstantFolder.BodyKind.CONSTANT) return writer.compileConvert(mainblock, 0, classification.literal(), this.type);
			return writer.defaultValue(this.type);
		}
		var callSite = callSite(mainblock);
		if (callSite != null) {
			var location = ((LeekVariable) mExpression).getToken().getLocation();
			if (callSite == LeekFunctions.CallSite.LINE) return JExpr.of((long) location.getStartLine());
			return JExpr.of(JTypes.javaStringValue(LeekFileContent.javaString(SystemClass.sourcePath(location.getFile().getPath()))));
		}
		var call = bytecodeCall(mainblock, writer);
		// Comme JavaWriter.addPosition (cf BytecodeWriter.position)
		writer.position(openParenthesis.getLocation());
		return call;
	}

	private JExpr bytecodeCall(MainLeekBlock mainblock, BytecodeWriter writer) {
		// v5 : `new Ns.Class(args)` et `Ns.func(args)`, dans la classe du module aliasé
		if (namespaceConstructorClass != null) {
			var direct = UserDispatch.call(mainblock, namespaceConstructorClass, mParameters.size());
			if (direct != null) return bytecodeDirectConstructor(mainblock, writer, direct);
			var arguments = bytecodeArguments(mainblock, writer, false, true);
			JExpr args = arguments.size() == 1 && arguments.get(0) instanceof JExpr.NewArray ? arguments.get(0) : new JExpr.NewArray(Object.class, arguments);
			return writer.self(namespaceConstructorClass.getModule(), "new_u_" + namespaceConstructorClass.getInternalName(), List.of(Object[].class),
				writer.typeNamed(namespaceConstructorClass.getJavaTypeName()), List.of(args));
		}
		if (namespaceUserFunction != null) {
			var function = namespaceUserFunction;
			JExpr call = writer.self(function.getModule(), "f_" + function.getInternalName(), function.bytecodeParameters(writer, mParameters.size()),
				writer.primitiveClass(function.getType().returnType()), bytecodeArguments(mainblock, writer, true, true));
			if (function.getType().returnType().containsTypeVariable() && this.type != Type.ANY && this.type != Type.VOID) call = new JExpr.Cast(writer.javaClass(this.type), call);
			return call;
		}
		if (mExpression instanceof LeekObjectAccess access) return bytecodeAccessCall(mainblock, writer, access);
		if (mExpression instanceof LeekVariable variable) {
			var redefined = variable.bytecodeRedefinedBox(mainblock, writer);
			if (redefined != null) return new JExpr.Call(new JExpr.Read(redefined), "execute", bytecodeArguments(mainblock, writer, false, true));
			if (mainblock.isRedefinedFunction(variable.getName())) throw new Unsupported("fonction redéfinie");
			switch (variable.getVariableType()) {
				case FUNCTION: return bytecodeUserCall(mainblock, writer, variable);
				case SYSTEM_FUNCTION: return bytecodeSystemCall(mainblock, writer, null);
				case SUPER: {
					// u_X.super.init(args), d'une fonction anonyme par une méthode d'accès
					var current = writer.typeNamed(mainblock.getWordCompiler().getCurrentClassVariable());
					return new JExpr.SuperCall("init", bytecodeArguments(mainblock, writer, true, true), current);
				}
				case METHOD: return new JExpr.Call(null, "u_" + variable.getName(), bytecodeArguments(mainblock, writer, true, true));
				case STATIC_METHOD: {
					var currentClass = mainblock.getWordCompiler().getCurrentClass();
					var methodName = "u_" + currentClass.getStaticMethodName(variable.getName(), mParameters.size());
					var block = currentClass.getStaticMethod(variable.getName(), mParameters.size()).block;
					JExpr call = bytecodeStaticMethod(writer, methodName, block, bytecodeArguments(mainblock, writer, true, true));
					if (this.type != Type.ANY && this.type != Type.VOID) call = new JExpr.Cast(writer.primitiveClass(this.type), call);
					return call;
				}
				default: break;
			}
		}
		if (mExpression instanceof LeekArrayAccess access) {
			// `LeekValueManager.executeArrayAccess(ai, t, clé, classe, args…)`
			if (access.getTabular() instanceof LeekVariable v && v.getVariableType() == VariableType.SUPER) throw new Unsupported("appel de super[…]");
			var args = new ArrayList<JExpr>();
			args.add(writer.aiThis());
			args.add(writer.expr(mainblock, access.getTabular()));
			args.add(writer.expr(mainblock, access.getCase()));
			args.add(writer.classVariable(mainblock));
			args.addAll(bytecodeArguments(mainblock, writer, false, true));
			return new JExpr.StaticCall(leekscript.runner.LeekValueManager.class, "executeArrayAccess", args);
		}
		if (mExpression.getType() instanceof ClassValueType cvt && cvt.getClassDeclaration() != null) {
			if (LeekVariable.isStaticClassReference(mExpression, writer)) {
				var constructed = cvt.getClassDeclaration();
				if (constructed.internal) {
					// `new_setClass(args)` : méthode du runtime, nommée d'après le champ de la classe interne
					var classField = mExpression.trim() instanceof LeekVariable v && v.toString().equals("Array") && mainblock.getVersion() <= 3 ? "legacyArrayClass" : constructed.getName().toLowerCase() + "Class";
					return new JExpr.Call(null, "new_" + classField, bytecodeArguments(mainblock, writer, false, true));
				}
				var direct = UserDispatch.call(mainblock, constructed, mParameters.size());
				if (direct != null) return bytecodeDirectConstructor(mainblock, writer, direct);
				var name = "u_" + constructed.getInternalName();
				// new_u_X(Object... args) : un seul argument déjà Object[] (le `new Object[] { null }` d'un null seul) est le tableau lui-même
				var arguments = bytecodeArguments(mainblock, writer, false, true);
				JExpr args = arguments.size() == 1 && arguments.get(0) instanceof JExpr.NewArray ? arguments.get(0) : new JExpr.NewArray(Object.class, arguments);
				return writer.self(constructed.getModule(), "new_" + name, List.of(Object[].class), writer.typeNamed(constructed.getJavaTypeName()), List.of(args));
			}
			return bytecodeConvertPrimitive(writer, bytecodeDynamicExecute(mainblock, writer));
		}
		if (mExpression instanceof LeekVariable v && v.getType() instanceof ClassValueType) return bytecodeDynamicExecute(mainblock, writer);
		if (this.functionType instanceof FunctionType) {
			var args = new ArrayList<JExpr>();
			args.add(writer.aiThis());
			args.add(JExpr.nul());
			args.addAll(bytecodeArguments(mainblock, writer, false, true));
			return bytecodeConvertPrimitive(writer, new JExpr.Call(writer.expr(mainblock, mExpression), "run", args));
		}
		return bytecodeDynamicExecute(mainblock, writer);
	}

	/** `create_u_X_n(a0, …)` : le `new X(…)` direct (cf UserDispatch), dans la classe du module de X. */
	private JExpr bytecodeDirectConstructor(MainLeekBlock mainblock, BytecodeWriter writer, UserDispatch.Constructor direct) {
		var clazz = direct.clazz();
		var parameters = java.util.Collections.<Class<?>>nCopies(direct.arity(), Object.class);
		// Un null seul passe tel quel, sans conversion, comme dans le tableau de new_u_X (cf bytecodeArguments)
		var arguments = mParameters.size() == 1 && mParameters.get(0).getType() == Type.NULL ? List.<JExpr>of(JExpr.nul()) : bytecodeArguments(mainblock, writer, false, false);
		return writer.self(clazz.getModule(), direct.methodName(), parameters, writer.typeNamed(clazz.getJavaTypeName()), arguments);
	}

	/** Arguments d'un appel qui n'est pas celui d'une fonction système : convertis vers les paramètres (typés : vers leur type Java). */
	/** `varargs` : l'appelé prend un Object... (sinon, une méthode d'aiguillage aux paramètres Object). */
	private List<JExpr> bytecodeArguments(MainLeekBlock mainblock, BytecodeWriter writer, boolean typed, boolean varargs) {
		var arguments = new ArrayList<JExpr>();
		int n = mParameters.size();
		for (int i = 0; i < n; i++) {
			var parameter = mParameters.get(i);
			// Java : un null seul pour un Object... serait un tableau null
			if (n == 1 && parameter.getType() == Type.NULL && varargs && system_function == null && !unsafe && !is_method && !is_static_method) {
				arguments.add(new JExpr.NewArray(Object.class, List.of(JExpr.nul())));
				continue;
			}
			var formal = functionType.getArgument(n, i);
			if (mainblock.getVersion() < 2) {
				arguments.add(parameter.bytecodeL(mainblock, writer));
				continue;
			}
			arguments.add(typed ? writer.compileConvertTyped(mainblock, i, parameter, formal) : writer.compileConvert(mainblock, i, parameter, formal));
		}
		return arguments;
	}

	/** Appel d'une méthode statique de classe `u_X_m_n`, dans la classe racine du module de X, de signature celle du bloc. */
	private JExpr bytecodeStaticMethod(BytecodeWriter writer, String methodName, leekscript.compiler.bloc.ClassMethodBlock block, List<JExpr> args) {
		var params = new ArrayList<Class<?>>();
		for (int a = 0; a < args.size(); a++) params.add(writer.primitiveClass(block.getParametersDeclarations().get(a).getType()));
		return writer.self(block.getClassDeclaration().getModule(), methodName, params, writer.primitiveClass(block.getType().returnType()), args);
	}

	/** writeDynamicExecute : `[(T)] execute(f, args…)`. */
	private JExpr bytecodeDynamicExecute(MainLeekBlock mainblock, BytecodeWriter writer) {
		var args = new ArrayList<JExpr>();
		args.add(writer.expr(mainblock, mExpression));
		args.addAll(bytecodeArguments(mainblock, writer, false, true));
		JExpr call = new JExpr.Call(null, "execute", args);
		if (this.type != Type.ANY && this.type != Type.VOID && !this.type.isPrimitive()) call = new JExpr.Cast(writer.primitiveClass(this.type), call);
		return call;
	}

	/** writeConvertPrimitiveCast : `((Number) x).longValue()`, `((Boolean) x).booleanValue()`. */
	private JExpr bytecodeConvertPrimitive(BytecodeWriter writer, JExpr call) {
		if (this.type == Type.INT) return new JExpr.Call(new JExpr.Cast(Number.class, call), "longValue", List.of());
		if (this.type == Type.REAL) return new JExpr.Call(new JExpr.Cast(Number.class, call), "doubleValue", List.of());
		if (this.type == Type.BOOL) return new JExpr.Call(new JExpr.Cast(Boolean.class, call), "booleanValue", List.of());
		return call;
	}

	/** Appel `objet.champ(args)` : méthode connue, statique, native, ou appel dynamique. */
	private JExpr bytecodeAccessCall(MainLeekBlock mainblock, BytecodeWriter writer, LeekObjectAccess access) {
		var object = access.getObject();
		var field = access.getField();
		var classVariable = writer.classVariable(mainblock);
		if (access.isOptional()) {
			// `o?.m(args)` : callObjectAccessNullSafe si rien n'est à court-circuiter, sinon
			// `(o instanceof Object $o ? callObjectAccess($o, …) : null)`, les arguments évalués seulement si o n'est pas null
			boolean nullSafe = object.getType().isPrimitive() || hasHarmlessArguments(mainblock);
			JExpr receiver = writer.expr(mainblock, object);
			BytecodeWriter.LocalVar bound = nullSafe ? null : writer.declare(new Object(), Object.class, "$o");
			var args = new ArrayList<JExpr>();
			args.add(nullSafe ? receiver : new JExpr.Read(bound));
			args.add(JExpr.of(field));
			args.add(JExpr.of("u_" + field));
			args.add(classVariable);
			args.addAll(bytecodeArguments(mainblock, writer, false, true));
			if (nullSafe) return new JExpr.Call(null, "callObjectAccessNullSafe", args);
			return new JExpr.Cond(new JExpr.BindNonNull(receiver, bound), new JExpr.Call(null, "callObjectAccess", args), JExpr.nul());
		}
		if (object instanceof LeekVariable v && v.getVariableType() == VariableType.SUPER) {
			var current = writer.typeNamed(mainblock.getWordCompiler().getCurrentClassVariable());
			return new JExpr.SuperCall("u_" + field, bytecodeArguments(mainblock, writer, true, true), current);
		}
		if (object instanceof LeekVariable v && v.getVariableType() == VariableType.CLASS) {
			if (is_namespace_function) return bytecodeSystemCall(mainblock, writer, null);
			var staticMethod = v.getClassDeclaration().getStaticMethod(field, mParameters.size());
			if (staticMethod != null) {
				var name = "u_" + v.getClassDeclaration().getStaticMethodName(field, mParameters.size());
				return bytecodeStaticMethod(writer, name, staticMethod.block, bytecodeArguments(mainblock, writer, true, true));
			}
			var args = new ArrayList<JExpr>();
			args.add(JExpr.of(field));
			args.add(classVariable);
			args.addAll(bytecodeArguments(mainblock, writer, false, true));
			JExpr call = new JExpr.Call(writer.expr(mainblock, v), "callStaticField", args);
			if (type != Type.ANY) call = new JExpr.Cast(writer.primitiveClass(type), call);
			return call;
		}
		if (object instanceof LeekVariable v && v.getVariableType() == VariableType.THIS) {
			var currentClass = mainblock.getWordCompiler().getCurrentClass();
			if (currentClass.getMethodName(field, mParameters.size()) != null) {
				return new JExpr.Call(null, "u_" + field, bytecodeArguments(mainblock, writer, true, true));
			}
			if (this.functionType instanceof FunctionType) {
				var args = new ArrayList<JExpr>();
				args.add(writer.aiThis());
				args.add(JExpr.nul());
				args.addAll(bytecodeArguments(mainblock, writer, false, true));
				return bytecodeConvertPrimitive(writer, new JExpr.Call(new JExpr.Read(writer.member(new JExpr.This(), field)), "run", args));
			}
			if (access.getVariable() != null) {
				var args = new ArrayList<JExpr>();
				args.add(new JExpr.Read(writer.member(new JExpr.This(), field)));
				args.addAll(bytecodeArguments(mainblock, writer, false, true));
				return new JExpr.Call(null, "execute", args);
			}
			var args = new ArrayList<JExpr>();
			args.add(writer.thisOf(writer.typeNamed(mainblock.getWordCompiler().getCurrentClassVariable())));
			args.add(JExpr.of(field));
			args.add(JExpr.of("u_" + field));
			args.add(classVariable);
			args.addAll(bytecodeArguments(mainblock, writer, false, true));
			return new JExpr.Call(null, "callObjectAccess", args);
		}
		if (is_static_method) {
			var name = "u_" + method.block.getClassDeclaration().getInternalName() + "_" + field + "_" + mParameters.size();
			return bytecodeStaticMethod(writer, name, method.block, bytecodeArguments(mainblock, writer, true, true));
		}
		if (is_method) {
			JExpr call = new JExpr.Call(writer.castReceiver(mainblock, object), "u_" + field, bytecodeArguments(mainblock, writer, true, true));
			if (object.getType() instanceof ParameterizedClassType && functionType instanceof FunctionType ft && ft.returnType().containsTypeVariable()
					&& this.type != Type.ANY && this.type != Type.VOID) {
				call = new JExpr.Cast(writer.javaClass(this.type), call);
			}
			return call;
		}
		if (is_builtin_method) return bytecodeSystemCall(mainblock, writer, object);
		// Méthode de bibliothèque possible : par l'aiguillage, qui retombe sur callObjectAccess
		var dispatch = StandardDispatch.of(field, mParameters.size(), mainblock, writer.module);
		var args = new ArrayList<JExpr>();
		args.add(writer.expr(mainblock, object));
		if (dispatch == null) {
			args.add(JExpr.of(field));
			args.add(JExpr.of("u_" + field));
		}
		args.add(classVariable);
		args.addAll(bytecodeArguments(mainblock, writer, false, dispatch == null));
		JExpr call = dispatch != null ? writer.dispatchFunction(dispatch, args) : new JExpr.Call(null, "callObjectAccess", args);
		if (type != Type.ANY) call = new JExpr.Cast(writer.primitiveClass(type), call);
		return call;
	}

	/**
	 * Appel d'une fonction système : forme libre (`receiver` null) ou méthode native sur `receiver`
	 * (`"x".length()`), directe ou par l'enveloppe générique.
	 */
	private JExpr bytecodeSystemCall(MainLeekBlock mainblock, BytecodeWriter writer, Expression receiver) {
		boolean builtin = receiver != null;
		boolean generic = builtin ? builtinArgumentsNeedConversion(mainblock) : (unsafe || mainblock.getVersion() <= 3);
		int argCount = builtin ? mParameters.size() : callable_versions != null ? callable_versions.get(0).arguments.length : system_function.getVersions()[0].arguments.length;
		var arguments = new ArrayList<JExpr>();
		for (int i = 0; i < argCount; i++) {
			if (i < mParameters.size() && mainblock.getVersion() < 2) {
				// v1 : chargée (unsafe) ou convertie vers le paramètre
				var parameter = mParameters.get(i);
				arguments.add(unsafe ? writer.compileLoad(mainblock, parameter) : writer.compileConvert(mainblock, i, parameter, functionType.getArgument(mParameters.size(), i)));
			} else if (i < mParameters.size()) {
				var elementType = insertedElementType(i);
				if (insertsReal(mainblock, i, elementType, mParameters.get(i))) arguments.add(writer.compileConvert(mainblock, 0, mParameters.get(i), Type.REAL));
				else arguments.add(elementType != null ? writer.element(mainblock, elementType, mParameters.get(i)) : writer.expr(mainblock, mParameters.get(i)));
			} else {
				arguments.add(JExpr.nul());
			}
		}
		JExpr call;
		if (generic) {
			// Par l'enveloppe générique `Std_<clé>(a0, …)`, qui convertit les arguments au runtime
			var versions = callable_versions != null ? callable_versions : new ArrayList<CallableVersion>(List.of(system_function.getVersions()[0]));
			var key = writer.genericFunction(versions, strictNullArgument);
			if (builtin) arguments.add(0, writer.expr(mainblock, receiver));
			call = GenericFunctions.call(writer, versions, key, arguments);
		} else if (system_function.isStatic()) {
			if (builtin) arguments.add(0, writer.compileTyped(mainblock, receiver));
			arguments.add(0, writer.aiThis());
			call = new JExpr.StaticCall(JTypes.forName(system_function.getStandardClass() + "Class"), system_function.getJavaName(), arguments);
		} else {
			// `((T) a).f(ai, …)` : la méthode du premier argument (ou du receveur)
			JExpr object;
			if (builtin) {
				object = new JExpr.Cast(writer.javaClass(receiver.getType()), writer.expr(mainblock, receiver));
			} else {
				object = arguments.remove(0);
				if (mParameters.get(0).getType() != Type.ANY) object = new JExpr.Cast(writer.javaClass(mParameters.get(0).getType()), object);
			}
			arguments.add(0, writer.aiThis());
			call = new JExpr.Call(object, system_function.getJavaName(), arguments);
		}
		// Retour effacé d'une fonction générique : casté au type inféré
		if (systemReturnContainsTypeVariable(mainblock) && this.type != Type.ANY && this.type != Type.VOID) {
			call = new JExpr.Cast(writer.javaClass(this.type), call);
		}
		return call;
	}

	/**
	 * Appel substituable (couche 3 du pliage de constantes, cf ConstantFolder) :
	 * fonction utilisateur globale résolue statiquement, non redéfinie, dont le
	 * corps est VIDE ou CONSTANT après pliage, et dont tous les arguments sont
	 * purs (ils ne seront jamais évalués puisque l'appel disparaît). Le coût de
	 * l'appel (1 op côté callee) disparaît avec lui. Dispatch statique seulement :
	 * les méthodes (virtuelles) et les valeurs de fonction ne sont pas touchées.
	 */
	public boolean isEliminable(MainLeekBlock mainblock) {
		if (mainblock.getVersion() < 2 || resolvedFunction == null || overloadDispatch != null) return false;
		if (!(mExpression instanceof LeekVariable v) || v.getVariableType() != VariableType.FUNCTION) return false;
		if (mainblock.isRedefinedFunction(v.getName())) return false;
		if (resolvedFunction.getBodyClassification(mainblock).kind() == ConstantFolder.BodyKind.NONE) return false;
		return hasEliminableArguments(mainblock);
	}

	/**
	 * Élimination en POSITION D'INSTRUCTION seulement : en plus des fonctions
	 * globales, les appels de méthodes STATIQUES résolues (dispatch figé à la
	 * compilation, `private final` en Java — pas de virtualité) dont le corps est
	 * VIDE ou CONSTANT. Restreint aux instructions : en expression, l'op d'analyse
	 * du call (+1 pour Class.m()) resterait facturée par l'instruction englobante
	 * sans être émise — en instruction, tout disparaît, comptage cohérent (0 op).
	 */
	public boolean isEliminableStatement(MainLeekBlock mainblock) {
		if (isEliminable(mainblock)) return true;
		if (mainblock.getVersion() < 2 || !is_static_method || method == null || method.block == null) return false;
		if (method.block.getBodyClassification(mainblock).kind() == ConstantFolder.BodyKind.NONE) return false;
		return hasEliminableArguments(mainblock);
	}

	private boolean hasEliminableArguments(MainLeekBlock mainblock) {
		var fromClass = mainblock.getWordCompiler().getCurrentClass();
		for (int i = 0; i < mParameters.size(); i++) {
			var parameter = mParameters.get(i);
			if (!ConstantFolder.isPureSimpleArgument(parameter, fromClass)) return false;
			// Un argument pur mais à coût non nul (moins unaire, `-(5)`) serait facturé sans
			// être émis dans certains contextes : l'appel éliminé doit être 0 op partout.
			if (parameter.getOperations() != 0) return false;
			// La conversion vers le type déclaré du paramètre est émise côté appelant
			// et peut lever (toArray/toMap…) : ne l'éliminer que si elle est sûre.
			var target = functionType.getArgument(mParameters.size(), i);
			if (target != Type.ANY && target.accepts(parameter.getType()).ordinal() > Type.CastType.UPCAST.ordinal()) return false;
		}
		return true;
	}

	/**
	 * Appel direct de getSourceLine / getSourceFile (cf LeekFunctions.setCallSite) : il s'écrit comme un
	 * littéral. Null pour tout autre appel.
	 */
	private LeekFunctions.CallSite callSite(MainLeekBlock mainblock) {
		// Le cas courant d'abord : la recherche des redéfinitions ne coûte que pour getSource*
		if (system_function == null || system_function.getCallSite() == null) return null;
		var name = systemFunctionName();
		if (name == null || mainblock.isRedefinedFunction(name)) return null;
		return system_function.getCallSite();
	}

	/** Aucun argument dont l'évaluation se voit (cf ConstantFolder.isHarmlessValue). */
	private boolean hasHarmlessArguments(MainLeekBlock mainblock) {
		var fromClass = mainblock.getWordCompiler().getCurrentClass();
		for (var parameter : mParameters) {
			if (!ConstantFolder.isHarmlessValue(parameter, fromClass)) return false;
		}
		return true;
	}

	/**
	 * Valeur émise à la place d'un appel éliminé dont le résultat est utilisé :
	 * le littéral du `return` (converti vers le type de retour déclaré) pour une
	 * fonction CONSTANTE, la valeur par défaut du type de retour (celle du
	 * `return` implicite du callee) pour une fonction VIDE.
	 */
	private void writeSubstitutedValue(MainLeekBlock mainblock, JavaWriter writer) {
		var classification = resolvedFunction.getBodyClassification(mainblock);
		if (classification.kind() == ConstantFolder.BodyKind.CONSTANT) {
			writer.addCode("(");
			writer.compileConvert(mainblock, 0, classification.literal(), this.type, false);
			writer.addCode(")");
		} else {
			writer.addCode(this.type.getDefaultValue(writer, mainblock.getVersion()));
		}
	}

	/**
	 * Type du Java émis pour cet appel : celui du littéral substitué à un appel éliminé vers une
	 * fonction sans type de retour (cf writeSubstitutedValue), que getType() annonce any.
	 */
	public Type getWrittenType(MainLeekBlock mainblock) {
		if (this.type != Type.ANY || !isEliminable(mainblock)) return this.type;
		var classification = resolvedFunction.getBodyClassification(mainblock);
		return classification.kind() == ConstantFolder.BodyKind.CONSTANT ? classification.literal().getType() : Type.NULL;
	}

	@Override
	public void compileL(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		if (enumCall != null) {
			writeEnumFunction(mainblock, writer);
			return;
		}
		if (isEliminable(mainblock)) {
			writeSubstitutedValue(mainblock, writer);
			return;
		}
		var callSite = callSite(mainblock);
		if (callSite != null) {
			// Ligne ou chemin du fichier qui contient l'appel, include compris
			var location = ((LeekVariable) mExpression).getToken().getLocation();
			if (callSite == LeekFunctions.CallSite.LINE) {
				writer.addCode(location.getStartLine() + "l");
			} else {
				var path = SystemClass.sourcePath(location.getFile().getPath());
				writer.addCode(LeekFileContent.javaString(path));
			}
			return;
		}
		boolean addComma = true;
		boolean addBrace = false;
		boolean skipFirstArg = false;
		FunctionBlock user_function = null;
		boolean convertPrimitive = false;
		// Un cast en préfixe (`(u_Entity) execute(...)`) a une priorité plus faible que
		// l'accès membre : si l'appelant demande des parenthèses (typiquement parce que
		// l'appel est le receveur d'un `.u_method()`), il faut envelopper cast compris,
		// sinon Java lit `(u_Entity) (execute(...).u_method())` et le receveur reste
		// Object → « cannot find symbol » à la compilation Java.
		boolean castParenthesis = false;
		// Appel Java direct d'une fonction ou méthode utilisateur : ses paramètres ont le type déclaré
		boolean typedArguments = false;
		// Appel optionnel `obj?.m(...)` émis en `(obj instanceof Object $o ? callObjectAccess($o, ...)`, à refermer
		boolean closeOptionalCall = false;
		// Appel par une méthode d'aiguillage (cf StandardDispatch) : paramètres Object, pas de varargs
		boolean dispatched = false;
		// `new X(…)` direct (cf UserDispatch) : paramètres Object, pas de varargs
		boolean directConstructor = false;

		if (namespaceConstructorClass != null) {
			// v5 (3c) : `new Ns.Class(args)` -> new_u_<internalName>(args).
			var direct = UserDispatch.call(mainblock, namespaceConstructorClass, mParameters.size());
			directConstructor = direct != null;
			writer.addCode(writer.ref(namespaceConstructorClass.getModule()) + (directConstructor ? direct.methodName() : "new_u_" + namespaceConstructorClass.getInternalName()) + "(");
			addComma = false;
		} else if (namespaceUserFunction != null) {
			// v5 (3c) : `Ns.func(args)` -> appel direct de la fonction du module aliasé.
			if (namespaceUserFunction.getType().returnType().containsTypeVariable()
					&& this.type != Type.ANY && this.type != Type.VOID) {
				openGenericReturnCast(mainblock, writer);
			}
			writer.addCode(writer.ref(namespaceUserFunction.getModule()) + "f_" + namespaceUserFunction.getInternalName() + "(");
			addComma = false;
			typedArguments = true;
		} else if (mExpression instanceof LeekObjectAccess) {
			// Object access : object.field()
			var object = ((LeekObjectAccess) mExpression).getObject();
			var field = ((LeekObjectAccess) mExpression).getField();

			if (((LeekObjectAccess) mExpression).isOptional()) {
				// Appel de méthode optionnel `obj?.method()` : null si l'objet est null,
				// sinon appel dynamique. L'objet n'est évalué qu'une fois (en argument).
				// Un objet de type primitif n'est jamais null : rien à court-circuiter, Java inchangé.
				if (object.getType().isPrimitive() || hasHarmlessArguments(mainblock)) {
					writer.addCode("callObjectAccessNullSafe(");
					object.writeJavaCode(mainblock, writer, false);
				} else {
					// Les arguments ne sont évalués que si l'objet n'est pas null. L'objet est
					// lié par le motif, sous un nom unique : un argument peut contenir un autre `?.`,
					// et `$` n'entre dans aucun nom LeekScript, donc dans aucun champ qu'il masquerait.
					var receiver = "$o" + writer.nextId(mainblock);
					writer.addCode("(");
					object.writeJavaCode(mainblock, writer, true);
					writer.addCode(" instanceof Object " + receiver + " ? callObjectAccess(" + receiver);
					closeOptionalCall = true;
				}
				writer.addCode(", \"" + field + "\", \"u_" + field + "\", " + mainblock.getWordCompiler().getCurrentClassVariable());

			} else if (object instanceof LeekVariable && ((LeekVariable) object).getVariableType() == VariableType.SUPER) {
				// super.field()
				// Super qualifié (u_Class.super) : dans une fonction anonyme, le code est
				// généré dans une classe interne Java (FunctionLeekValue) où le `super` nu
				// désignerait la classe de base de la closure et non le parent de la classe
				// utilisateur.
				writer.addCode(mainblock.getWordCompiler().getCurrentClassVariable() + ".super.u_" + field + "(");
				addComma = false;
				typedArguments = true;

			} else if (object instanceof LeekVariable v && v.getVariableType() == VariableType.CLASS) {
				if (is_namespace_function) {
					// Math.sqrt(x) -> NumberClass.sqrt(mUAI, x) : même émission que la forme libre.
					var state = writeSystemFunctionCallee(mainblock, writer);
					addComma = state[0];
					skipFirstArg = state[1];
				} else {
				// Class.method() : Méthode statique connue
				var method = v.getClassDeclaration().getStaticMethod(field, mParameters.size());
				if (method != null) {
					// Méthode statique
					String methodName = "u_" + v.getClassDeclaration().getStaticMethodName(field, mParameters.size());
					writer.addCode(writer.ref(method.block.getClassDeclaration().getModule()) + methodName + "(");
					addComma = false;
					typedArguments = true;
				} else {
					// Champ statique
					// writer.addCode("execute(" + v.getClassDeclaration().getName() + "." + field);
					if (type != Type.ANY) {
						if (parenthesis) { writer.addCode("("); castParenthesis = true; }
						writer.addCode("(" + type.getJavaPrimitiveName(mainblock.getVersion()) + ") ");
					}
					writer.addCode(writer.ref(v.getClassDeclaration().getModule()) + "u_" + v.getClassDeclaration().getInternalName() + ".callStaticField(\"" + field + "\", " + mainblock.getWordCompiler().getCurrentClassVariable());
				}
				}
			} else if (object instanceof LeekVariable v && v.getVariableType() == VariableType.THIS) {
				var method = mainblock.getWordCompiler().getCurrentClass().getMethodName(field, mParameters.size());
				if (method != null) {
					// this.method() : Méthode connue
					// writer.addCode("callObjectAccess(u_this, \"" + field + "\", \"" + field + "_" + mParameters.size() + "\", " + mainblock.getWordCompiler().getCurrentClassVariable());
					writer.addCode("u_" + field + "(");
					addComma = false;
					typedArguments = true;
				} else if (this.functionType instanceof FunctionType ft) {
					// run() retourne Object : on caste vers le wrapper avant .doubleValue()/etc.
					writeConvertPrimitiveCast(writer);
					writer.addCode("this." + field);
					writer.addCode(".run(");
					writer.addCode(writer.getAIThis());
					writer.addCode(", null");
					convertPrimitive = true;
				} else if (((LeekObjectAccess) mExpression).getVariable() != null) {
					// Declared class field: exists as a real Java field on the inner class
					writer.addCode("execute(this." + field);
				} else {
					// Dynamic field: look it up on the ObjectLeekValue backing map
					writer.addCode("callObjectAccess(" + mainblock.getWordCompiler().getCurrentClassVariable() + ".this, \"" + field + "\", \"u_" + field + "\", " + mainblock.getWordCompiler().getCurrentClassVariable());
				}
			} else if (is_static_method) {
				writer.addCode(writer.ref(method.block.getClassDeclaration().getModule()) + "u_" + method.block.getClassDeclaration().getInternalName() + "_" + field + "_" + mParameters.size() + "(");
				addComma = false;
				typedArguments = true;
			} else if (is_method) {
				// Méthode d'une classe générique instanciée (receveur `Box<integer>`) : la
				// méthode Java est effacée (retour `Object`). On caste vers le type de retour
				// concret inféré, sinon un `ops((Object)…, n)` affecté à un primitif casse au
				// javac (« inference variable T has incompatible bounds »).
				if (object.getType() instanceof ParameterizedClassType
						&& functionType instanceof FunctionType ft && ft.returnType().containsTypeVariable()
						&& this.type != Type.ANY && this.type != Type.VOID) {
					openGenericReturnCast(mainblock, writer);
				}
				writer.writeCastReceiver(mainblock, object);
				writer.addCode(".u_" + field + "(");
				addComma = false;
				typedArguments = true;
			} else if (is_builtin_method) {
				// Le receveur est l'objet ; les arguments restent dans mParameters.
				// Retour effacé d'une méthode générique (ex. array.max() -> Object) :
				// caste vers le type inféré.
				if (systemReturnContainsTypeVariable(mainblock) && this.type != Type.ANY && this.type != Type.VOID) {
					openGenericReturnCast(mainblock, writer);
				}
				if (builtinArgumentsNeedConversion(mainblock)) {
					// Arguments à convertir (any, nullable…) : par l'enveloppe générique, comme la forme
					// libre ; l'appel direct ne trouvait pas la surcharge Java (COMPILE_JAVA)
					var key = writer.generateGenericFunction(callable_versions, strictNullArgument);
					writer.addCode(system_function.getStandardClass() + "_" + key + "(");
					object.writeJavaCode(mainblock, writer, false);
					addComma = true;
				} else if (system_function.isStatic()) {
					// "hello".length() -> StringClass.length(ai, "hello", ...) : méthode
					// statique du helper, le receveur est le premier argument après l'AI.
					writer.addCode(system_function.getStandardClass() + "Class." + system_function.getJavaName() + "(" + writer.getAIThis() + ", ");
					// Un champ affiné en string reste un Object en Java : converti comme un argument
					writer.compileTyped(mainblock, object, false);
					addComma = true;
				} else {
					// array.sort() -> ((ArrayLeekValue) array).sort(ai, ...). getJavaName() :
					// le nom leekscript (ex. `map`) peut différer de la méthode Java (`arrayMap`).
					writer.addCode("((" + object.getType().getJavaName(mainblock.getVersion()) + ") ");
					object.writeJavaCode(mainblock, writer, true);
					writer.addCode(")." + system_function.getJavaName() + "(" + writer.getAIThis());
					addComma = true;
				}
			} else {
				// object.field() : Méthode ou bien appel d'un champ
				if (type != Type.ANY) {
					if (parenthesis) { writer.addCode("("); castParenthesis = true; }
					writer.addCode("(" + type.getJavaPrimitiveName(mainblock.getVersion()) + ") ");
				}
				// Méthode de bibliothèque possible : par l'aiguillage, qui retombe sur callObjectAccess
				var dispatch = StandardDispatch.of(field, mParameters.size(), mainblock, writer.getModule());
				dispatched = dispatch != null;
				writer.addCode((dispatched ? writer.dispatchFunction(dispatch) : "callObjectAccess") + "(");
				object.writeJavaCode(mainblock, writer, false);
				if (!dispatched) writer.addCode(", \"" + field + "\", \"u_" + field + "\"");
				writer.addCode(", " + mainblock.getWordCompiler().getCurrentClassVariable());
			}
		} else if (mExpression instanceof LeekArrayAccess) {
			var object = ((LeekArrayAccess) mExpression).getTabular();
			if (object instanceof LeekVariable && ((LeekVariable) object).getVariableType() == VariableType.SUPER) {

				writer.addCode("u_this.callSuperMethod(mUAI, " + mainblock.getWordCompiler().getCurrentClassVariable() + ", ");
				((LeekArrayAccess) mExpression).getCase().writeJavaCode(mainblock, writer, true);
				writer.addCode(".getString(mUAI) + \"_" + mParameters.size() + "\", " + mainblock.getWordCompiler().getCurrentClassVariable());
			} else {
				writer.addCode("LeekValueManager.executeArrayAccess(" + writer.getAIThis() + ", ");
				object.writeJavaCode(mainblock, writer, false);
				writer.addCode(", ");
				((LeekArrayAccess) mExpression).getCase().writeJavaCode(mainblock, writer, false);
				writer.addCode(", " + mainblock.getWordCompiler().getCurrentClassVariable());
			}
		} else if (mExpression instanceof LeekVariable && ((LeekVariable) mExpression).getVariableType() == VariableType.SUPER) {
			// Super constructor
			// var variable = (LeekVariable) mExpression;
			// writer.addCode("u_" + variable.getClassDeclaration().getParent().getName());
			// writer.addCode(".callConstructor(u_this");

			// Qualifié pour la même raison que super.method() : valable aussi depuis
			// une fonction anonyme (classe interne Java) du constructeur.
			writer.addCode(mainblock.getWordCompiler().getCurrentClassVariable() + ".super.init(");
			addComma = false;
			typedArguments = true;

		} else if (mExpression instanceof LeekVariable v && v.getVariableType() == VariableType.METHOD) {
			// Méthode connue
			// String methodName = "u_" + mainblock.getWordCompiler().getCurrentClass().getMethodName(((LeekVariable) mExpression).getName(), mParameters.size());
			// writer.addCode(methodName + "(u_this");
			writer.addCode("u_" + v.getName() + "(");
			typedArguments = true;
			// writer.addCode("callMethod(this, \"" + ((LeekVariable) mExpression).getName() + "_" + mParameters.size() + "\", " + mainblock.getWordCompiler().getCurrentClassVariable());
			addComma = false;

		} else if (mExpression instanceof LeekVariable && ((LeekVariable) mExpression).getVariableType() == VariableType.STATIC_METHOD) {
			// Méthode statique connue
			if (this.type != Type.ANY && this.type != Type.VOID) {
				writer.addCode("(" + this.type.getJavaPrimitiveName(mainblock.getVersion()) + ") ");
			}
			var currentClass = mainblock.getWordCompiler().getCurrentClass();
			String methodName = "u_" + currentClass.getStaticMethodName(((LeekVariable) mExpression).getName(), mParameters.size());
			writer.addCode(writer.ref(currentClass.getStaticMethod(((LeekVariable) mExpression).getName(), mParameters.size()).block.getClassDeclaration().getModule()) + methodName + "(");
			addComma = false;
			typedArguments = true;
		} else if (mExpression instanceof LeekVariable && mainblock.isRedefinedFunction(((LeekVariable) mExpression).getName())) {
			writer.addCode("rfunction_" + ((LeekVariable) mExpression).getName());
			writer.addCode(".execute(");
			addComma = false;
		} else if (mExpression instanceof LeekVariable && ((LeekVariable) mExpression).getVariableType() == VariableType.SYSTEM_FUNCTION) {
			var state = writeSystemFunctionCallee(mainblock, writer);
			addComma = state[0];
			skipFirstArg = state[1];

		} else if (mExpression instanceof LeekVariable && ((LeekVariable) mExpression).getVariableType() == VariableType.FUNCTION) {
			// Bloc résolu en preAnalyze (module-aware) ; fallback main-context.
			user_function = ((LeekVariable) mExpression).getResolvedFunction(mainblock);
			// utiliser la surcharge sélectionnée à l'analyse (nom Java + types de params).
			if (resolvedOverload != null) user_function = resolvedOverload;
			// Fonction générique : la méthode Java est effacée (retour `Object`). On
			// caste vers le type de retour concret inféré pour que le code appelant
			// reste bien typé (l'affectation déballe le wrapper si primitif).
			if (overloadDispatch == null && user_function != null && user_function.getType().returnType().containsTypeVariable()
					&& this.type != Type.ANY && this.type != Type.VOID) {
				openGenericReturnCast(mainblock, writer);
			}
			if (overloadDispatch != null) {
				// Surcharge départagée au runtime (cf OverloadDispatch) : arguments en Object
				writer.addCode(writer.overloadFunction(overloadDispatch));
			} else {
				if (user_function != null) writer.addCode(writer.ref(user_function.getModule()));
				if (mainblock.getVersion() == 1 && !valueContextV1) {
					writer.markBoxedReturnV1(user_function);
					writer.markBoxedReturnV1(resolvedVariant);
				}
				writer.addCode("f_");
				// #43 T3 : dispatch statique vers la variante monomorphisée si ce site en a résolu
				// une (sinon nom générique). La variante a son propre nom Java suffixé par le profil.
				if (resolvedVariant != null) {
					writer.addCode(resolvedVariant.getInternalName());
				} else {
					writer.addCode(user_function != null ? user_function.getInternalName() : ((LeekVariable) mExpression).getName());
				}
			}
			writer.addCode("(");
			addComma = false;
			typedArguments = true;
		} else if (mExpression.getType() instanceof ClassValueType cvt && cvt.getClassDeclaration() != null) {
			if (LeekVariable.isStaticClassReference(mExpression, writer)) {
				// `new_u_X` est une méthode de la classe du module de X : le champ du module vient devant
				var constructed = cvt.getClassDeclaration();
				var owner = constructed.internal ? "" : writer.ref(constructed.getModule());
				// Classe de l'utilisateur : création et init directs (cf UserDispatch), paramètres Object
				var direct = constructed.internal ? null : UserDispatch.call(mainblock, constructed, mParameters.size());
				if (direct != null) {
					writer.addCode(owner + direct.methodName());
					directConstructor = true;
				} else if (owner.isEmpty()) {
					writer.addCode("new_");
					mExpression.trim().writeJavaCode(mainblock, writer, false);
				} else {
					writer.addCode(owner + "new_u_" + constructed.getInternalName());
				}
				writer.addCode("(");
				addComma = false;
			} else {
				// Classe portée par une valeur (variable, élément, `class` d'une méthode d'instance) :
				// construite au runtime comme hors strict, `new_u_x()` n'existant pas
				writeConvertPrimitiveCast(writer);
				convertPrimitive = true;
				castParenthesis = writeDynamicExecute(mainblock, writer, parenthesis);
			}
		} else if (mExpression instanceof LeekVariable v && v.getType() instanceof ClassValueType) {
			// Variable de type `Class`, classe inconnue à la compilation
			castParenthesis = writeDynamicExecute(mainblock, writer, parenthesis);
		} else if (this.functionType instanceof FunctionType) {
			// run() retourne Object : on caste vers le wrapper avant .doubleValue()/etc.
			writeConvertPrimitiveCast(writer);
			mExpression.writeJavaCode(mainblock, writer, true);
			writer.addCode(".run(");
			writer.addCode(writer.getAIThis());
			writer.addCode(", null");
			convertPrimitive = true;
		} else {
			// Appel dynamique aussi, par exemple un ternaire de références de fonctions
			// `cond ? f1 : f2`, dont le type est un CompoundType non géré par la branche
			// FunctionType ci-dessus.
			castParenthesis = writeDynamicExecute(mainblock, writer, parenthesis);
		}

		int argCount = mParameters.size();
		if (system_function != null && !is_builtin_method) {
			// Pour une méthode native, le receveur est déjà émis (objet), pas un
			// paramètre : argCount reste mParameters.size().
			argCount = callable_versions != null ? callable_versions.get(0).arguments.length : system_function.getVersions()[0].arguments.length;
		}
		for (int i = 0; i < argCount; i++) {
			if (i == 0 && skipFirstArg) continue;
			if (i > 0 || addComma) writer.addCode(", ");
			if (i < mParameters.size()) {
				var parameter = mParameters.get(i);
				// Java doesn't like a single null for Object... argument
				if (argCount == 1 && parameter.getType() == Type.NULL && user_function == null && system_function == null && !unsafe && !is_method && !is_static_method) {
					// Un `new` direct le prend tel quel, sans conversion, comme le tableau de new_u_X
					if (directConstructor) {
						writer.addCode("null");
						continue;
					}
					if (!dispatched) {
						writer.addCode("new Object[] { null }");
						continue;
					}
				}
				// System.out.println("Argument : " + functionType.getArgument(mParameters.size(), i));
				if (mainblock.getVersion() >= 2) {
					if (system_function != null) {
						var elementType = insertedElementType(i);
						if (insertsReal(mainblock, i, elementType, parameter)) {
							writer.compileConvert(mainblock, 0, parameter, Type.REAL, false);
						} else if (elementType != null) {
							writer.writeElement(mainblock, elementType, parameter);
						} else {
							parameter.writeJavaCode(mainblock, writer, false);
						}
					} else if (typedArguments) {
						writer.compileConvertTyped(mainblock, i, parameter, functionType.getArgument(mParameters.size(), i), false);
					} else {
						writer.compileConvert(mainblock, i, parameter, functionType.getArgument(mParameters.size(), i), false);
					}
				} else {
					if (user_function != null) {
						// Paramètre typé (ex. `Array x`) : la signature Java générée utilise le
						// type concret, donc un argument ANY (`var` -> Box<Object>) doit être
						// converti comme en V2+, sinon « incompatible types » à la compilation
						// Java. Les paramètres non typés gardent le chargement L-value.
						var argType = functionType.getArgument(mParameters.size(), i);
						if (argType != Type.ANY) {
							writer.compileConvertTyped(mainblock, i, parameter, argType, false);
						} else if (argumentByValueV1(mainblock, i)) {
							parameter.writeJavaCode(mainblock, writer, false);
						} else {
							parameter.compileL(mainblock, writer, false);
						}
					} else if (system_function != null) {
						if (unsafe) {
							writer.compileLoad(mainblock, parameter, false);
						} else {
							writer.compileConvert(mainblock, i, parameter, functionType.getArgument(mParameters.size(), i), false);
						}
					} else {
						parameter.compileL(mainblock, writer, false);
					}
				}
			} else {
				// Java doesn't like a single null for Object... argument
				if (argCount == 1 && system_function == null && !unsafe && !is_method && !is_static_method) {
					writer.addCode("new Object[] { null }");
				} else {
					writer.addCode("null");
				}
			}
		}
		if (addBrace) {
			writer.addCode("}");
		}
		writer.addCode(")");
		if (closeOptionalCall) {
			writer.addCode(" : null)");
		}
		if (wrapReturnCast) {
			// Ferme le cast `((Type) <appel>)` ouvert sur le callee (retour effacé générique).
			writer.addCode(")");
		}
		if (convertPrimitive) {
			// Ferme le cast ouvert par writeConvertPrimitiveCast() : ((Number) X.run(...)).doubleValue()
			if (this.type == Type.INT) {
				writer.addCode(").longValue()");
			} else if (this.type == Type.REAL) {
				writer.addCode(").doubleValue()");
			} else if (this.type == Type.BOOL) {
				writer.addCode(").booleanValue()");
			}
		}
		if (castParenthesis) {
			writer.addCode(")");
		}
		writer.addPosition(openParenthesis);
	}

	/**
	 * Appel dynamique `execute(f, …)`, qui rend un Object : casté vers le type de retour concret
	 * quand il est connu, pour que le Java respecte le type annoncé par getType() (sinon
	 * `Object cannot be converted to SetLeekValue`). Ouvre `execute(` et écrit la fonction
	 * appelée ; rend true si une parenthèse englobant le cast est à refermer (cf castParenthesis).
	 */
	private boolean writeDynamicExecute(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		boolean castParenthesis = false;
		if (this.type != Type.ANY && this.type != Type.VOID && !this.type.isPrimitive()) {
			if (parenthesis) { writer.addCode("("); castParenthesis = true; }
			writer.addCode("(" + this.type.getJavaPrimitiveName(mainblock.getVersion()) + ") ");
		}
		writer.addCode("execute(");
		mExpression.writeJavaCode(mainblock, writer, false);
		return castParenthesis;
	}

	/**
	 * Émet le callee d'un appel de fonction système et renvoie l'état
	 * {addComma, skipFirstArg} pour la boucle d'arguments. Trois formes : wrapper
	 * générique (v<=3 ou appel unsafe), helper statique `NumberClass.sqrt(mUAI`,
	 * ou méthode d'instance `((ArrayLeekValue) x).sort(mUAI`. Partagé par l'appel
	 * libre `sqrt(x)` et l'appel qualifié de namespace `Math.sqrt(x)` (v5).
	 */
	/**
	 * Ouvre un cast `((Type) …)` du retour effacé d'un appel générique vers le type
	 * concret inféré (`this.type`). Le cast est refermé après la parenthèse finale de
	 * l'appel via {@link #wrapReturnCast} (précédence Java : un cast bare `(Type) x.m()`
	 * se lirait `(Type)(x.m())` et casserait un accès chaîné `x.m().n()`). Les gardes
	 * « le retour déclaré contient une variable de type » diffèrent par site d'appel et
	 * restent donc chez l'appelant.
	 */
	private void openGenericReturnCast(MainLeekBlock mainblock, JavaWriter writer) {
		writer.addCode("((" + this.type.getJavaName(mainblock.getVersion()) + ") ");
		wrapReturnCast = true;
	}

	/**
	 * Forme méthode d'une fonction système : un argument doit-il être converti (any, nullable vers
	 * un paramètre qui ne l'est pas, résultat Java Object) ? Alors l'appel passe par l'enveloppe
	 * générique ; une conversion sûre (integer vers real, vers un nullable) garde l'appel direct.
	 */
	private boolean builtinArgumentsNeedConversion(MainLeekBlock mainblock) {
		// Plusieurs versions (cf narrowerVersionOfNumberUnion) : seule l'enveloppe choisit au runtime
		if (callable_versions.size() > 1) return true;
		var version = callable_versions.get(0);
		// Receveur à convertir (`(c >> 1).abs()`, integer | big_integer vers big_integer) : l'appel
		// direct ne trouverait pas la surcharge Java
		var receiver = ((LeekObjectAccess) mExpression).getObject();
		var receiverCast = version.arguments[0].accepts(receiver.getType());
		if (receiverCast != CastType.EQUALS && (receiverCast != CastType.UPCAST || receiver.hasObjectJavaResult())) return true;
		for (int i = 0; i < mParameters.size(); i++) {
			var formal = version.arguments[i + 1];
			var parameter = mParameters.get(i);
			var cast = formal.accepts(parameter.getType());
			if (cast != CastType.EQUALS && cast != CastType.UPCAST) return true;
			if (!formal.getJavaPrimitiveName(mainblock.getVersion()).equals("Object") && parameter.hasObjectJavaResult()) return true;
		}
		return false;
	}

	private boolean[] writeSystemFunctionCallee(MainLeekBlock mainblock, JavaWriter writer) {
		boolean addComma = true;
		boolean skipFirstArg = false;
		// Fonction système générique dont le retour a été inféré vers un type concret :
		// la méthode Java est effacée (Object), on caste vers le type inféré.
		if (systemReturnContainsTypeVariable(mainblock) && this.type != Type.ANY && this.type != Type.VOID) {
			openGenericReturnCast(mainblock, writer);
		}
		if (unsafe || mainblock.getVersion() <= 3) {
			if (callable_versions != null) {
				var key = writer.generateGenericFunction(callable_versions, strictNullArgument);
				writer.addCode(system_function.getStandardClass() + "_" + key + "(");
				addComma = false;
			} else {
				var list = new ArrayList<CallableVersion>();
				list.add(system_function.getVersions()[0]);
				var key = writer.generateGenericFunction(list, strictNullArgument);
				writer.addCode(system_function.getStandardClass() + "_" + key + "(");
				addComma = false;
			}
		} else if (system_function.isStatic()) {
			writer.addCode(system_function.getStandardClass() + "Class." + system_function.getJavaName() + "(" + writer.getAIThis());
		} else {
			if (mParameters.get(0).getType() != Type.ANY) {
				writer.addCode("((" + mParameters.get(0).getType().getJavaName(mainblock.getVersion()) + ") ");
			}
			mParameters.get(0).writeJavaCode(mainblock, writer, true);
			if (mParameters.get(0).getType() != Type.ANY) {
				writer.addCode(")");
			}
			writer.addCode("." + system_function.getJavaName() + "(" + writer.getAIThis());
			skipFirstArg = true;
		}
		return new boolean[] { addComma, skipFirstArg };
	}

	/**
	 * Le résultat d'un appel de valeur fonction (`FunctionLeekValue.run(...)`) est
	 * typé `Object`. Quand le type de retour inféré est primitif, on doit caster
	 * vers le wrapper Java correspondant avant d'appeler `.doubleValue()` /
	 * `.longValue()` / `.booleanValue()` (sinon `Object` n'a pas ces méthodes).
	 * Émet le préfixe `((Number) ` / `((Boolean) ` ; le suffixe `)` est écrit par
	 * le bloc convertPrimitive. No-op si le type n'est pas primitif.
	 */
	private void writeConvertPrimitiveCast(JavaWriter writer) {
		if (this.type == Type.INT || this.type == Type.REAL) {
			writer.addCode("((Number) ");
		} else if (this.type == Type.BOOL) {
			writer.addCode("((Boolean) ");
		}
	}

	@Override
	public void preAnalyze(WordCompiler compiler) throws LeekCompilerException {
		// cet accès est appelé, donc un nom partagé champ/méthode doit viser la
		// méthode (et non le champ, que getMember privilégierait par défaut).
		if (mExpression instanceof LeekObjectAccess oa) {
			oa.setCalledAsMethod(true);
		}
		if (mExpression instanceof LeekVariable v) v.setCalled();
		mExpression.preAnalyze(compiler);
		for (Expression parameter : mParameters) {
			parameter.preAnalyze(compiler);
		}
		// v1 : une variable passée nue confie sa Box à l'appelé, sauf quand elle part par valeur (cf passesValueV1)
		if (compiler.getVersion() == 1) {
			var main = compiler.getMainBlock();
			for (int i = 0; i < mParameters.size(); i++) {
				if (mParameters.get(i).trim() instanceof LeekVariable v && v.getDeclaration() != null) {
					int index = i;
					v.getDeclaration().addBoxSink(() -> !passesValueV1(main, index));
					// Une fonction utilisateur qui reçoit la Box la lit après tous les arguments (cf argumentByValueV1)
					v.getDeclaration().addLateBoxRead(() -> system_function == null && !argumentByValueV1(main, index) && !convertedArgumentV1(main, index));
				}
			}
		}
		if (compiler.getMainBlock().hasSafeFieldNarrowing()
				&& mayRunUserCode(systemFunctionName() != null ? LeekFunctions.getValue(systemFunctionName(), compiler.getOptions().useExtra(), compiler.getVersion()) : null)) {
			compiler.getMainBlock().addPreAnalyzedCall();
		}
		if (!mParameters.isEmpty()) {
			var name = systemFunctionName();
			if (name != null && MAP_READERS.contains(name)) LeekVariable.addEntryPreservingUse(mParameters.get(0));
		}
		compiler.getMainBlock().varInference(compiler).call(this);
	}

	/** `new Array(n)` / `new Array(n, valeur)` (v5) : la classe Array interne avec 1 ou 2 arguments. */
	private boolean isArraySizeConstructor(WordCompiler compiler, ClassDeclarationInstruction clazz) {
		return clazz.internal && clazz.getName().equals("Array") && (mParameters.size() == 1 || mParameters.size() == 2)
			&& LanguageFeature.ARRAY_SIZE_CONSTRUCTOR.enabledIn(compiler.getVersion());
	}

	/** La taille doit être un entier ; le tableau a le type de la valeur (null sans valeur). */
	private void analyzeArraySizeConstructor(WordCompiler compiler) throws LeekCompilerException {
		var size = mParameters.get(0);
		var cast = Type.INT.accepts(size.getType());
		boolean strict = compiler.getMainBlock().isStrict();
		if (cast == CastType.INCOMPATIBLE) {
			compiler.addError(new AnalyzeError(size.getLocation(), strict ? AnalyzeErrorLevel.ERROR : AnalyzeErrorLevel.WARNING, Error.WRONG_ARGUMENT_TYPE, new String[] { "1", size.toString(), size.getType().toString(), Type.INT.toString() }));
		} else if (strict && cast.ordinal() > CastType.UPCAST.ordinal()) {
			compiler.addError(new AnalyzeError(size.getLocation(), AnalyzeErrorLevel.WARNING, Error.DANGEROUS_CONVERSION, new String[] { "(" + size.getType() + ")", "(" + Type.INT + ")" }));
		}
		arraySize = true;
		this.type = Type.array(mParameters.size() == 2 ? mParameters.get(1).getType() : Type.NULL);
	}

	/**
	 * `new Array(n, valeur)` écrit pour un tableau d'élément visé (`Array<real> a = new Array(n, 0)`) : la
	 * valeur y est convertie ou contrôlée comme dans un littéral ou par fill (cf JavaWriter.setLiteralTarget).
	 */
	public void setArrayTarget(Type arrayType) {
		if (arraySize && arrayType.assertNotNull() instanceof ArrayType at) arrayElementTarget = at.element();
	}

	/** `new_arrayClass(n, valeur ou null)`, la valeur rangée comme dans une case de l'élément visé. */
	private void writeArraySizeConstructor(MainLeekBlock mainblock, JavaWriter writer) {
		writer.addCode("new_arrayClass(");
		mParameters.get(0).writeJavaCode(mainblock, writer, false);
		writer.addCode(", ");
		if (mParameters.size() == 2) writer.writeCoercedElement(mainblock, arrayElement(), mParameters.get(1));
		else writer.addCode("null");
		writer.addCode(")");
	}

	private JExpr bytecodeArraySizeConstructor(MainLeekBlock mainblock, BytecodeWriter writer) {
		var value = mParameters.size() == 2 ? writer.coercedElement(mainblock, arrayElement(), mParameters.get(1)) : JExpr.nul();
		return new JExpr.Call(null, "new_arrayClass", List.of(writer.expr(mainblock, mParameters.get(0)), value));
	}

	private Type arrayElement() {
		return arrayElementTarget != null ? arrayElementTarget : ((ArrayType) type).element();
	}

	@Override
	public void analyze(WordCompiler compiler) throws LeekCompilerException {
		analyzeCall(compiler);

		// v5 : mélange d'une enum et de son type de base (ou d'une autre enum) dans un argument
		if (compiler.getMainBlock().hasEnums() && enumCall == null && (resolvedMethod != null || resolvedFunction != null)) {
			var declarations = resolvedMethod != null ? resolvedMethod.getParametersDeclarations() : resolvedFunction.getParametersDeclarations();
			for (int i = 0; i < Math.min(declarations.size(), mParameters.size()); i++) {
				var declaration = declarations.get(i);
				if (!declaration.hasExplicitType()) continue;
				EnumCases.checkMix(compiler, mParameters.get(i).getLocation(), declaration.getEnum(), declaration.getType(), declaration.hasExplicitType(), mParameters.get(i));
			}
		}

		// @pure : record side effects and call edges for purity analysis. Calling a
		// side-effecting builtin (I/O, action, mutator of outside state) is a direct
		// side effect; calling another user function is resolved transitively after
		// the whole program is analyzed, so an unannotated-but-actually-pure callee
		// does not make the caller impure.
		if (compiler.tracksPurity()) {
			if (system_function != null) {
				// Mutated container: the receiver of the method form, else the first argument
				var target = is_builtin_method && mExpression instanceof LeekObjectAccess access ? access.getObject() : mParameters.isEmpty() ? null : mParameters.get(0);
				if (PurityChecker.isImpureSystemCall(system_function, target, compiler.getCurrentFunction())) {
					compiler.sideEffect(getLocation(), system_function.getName());
				}
			} else if (resolvedFunction != null) {
				compiler.recordCallee(resolvedFunction, getLocation());
				if (overloadDispatch != null) {
					for (var branch : overloadDispatch.branches()) compiler.recordCallee(branch.target(), getLocation());
				}
			}
		}

		// v5 : après l'appel (arguments compris), un champ affiné a pu être réassigné
		if (compiler.getMainBlock().hasSafeFieldNarrowing() && mayRunUserCode(system_function)) {
			compiler.getMainBlock().invalidateFieldNarrowings();
		}
	}

	/**
	 * L'appel peut-il exécuter du code du joueur ? Oui sauf une fonction système sans paramètre
	 * fonction (`length(s)`, `s.length()`) : `arrayMap(a, f)` appelle `f`. Au preAnalyze, une
	 * méthode sur une valeur (`a.count()`) n'est pas encore résolue et compte comme un appel.
	 */
	private boolean mayRunUserCode(LeekFunctions function) {
		if (function == null) return true;
		// Forme méthode : le receveur est le premier argument de la fonction
		int arity = mParameters.size() + (is_builtin_method ? 1 : 0);
		boolean matched = false;
		for (var version : function.getVersions()) {
			if (version.arguments.length != arity) continue; // `arraySort(a)` sans comparateur
			matched = true;
			for (var argument : version.arguments) {
				if (argument instanceof FunctionType) return true;
			}
		}
		return !matched;
	}

	private void analyzeCall(WordCompiler compiler) throws LeekCompilerException {

		// System.out.println("[FC] analyze " + this);

		operations = 0;

		// cf. preAnalyze — l'accès appelé vise la méthode homonyme, pas le champ.
		if (mExpression instanceof LeekObjectAccess oa) {
			oa.setCalledAsMethod(true);
		}
		mExpression.analyze(compiler);
		operations += mExpression.getOperations();

		if (analyzeEnumFunction(compiler)) return;

		// L'expression est appelable ? Cache isStrict + getType — chacun était
		// appelé 2× dans le chemin (et appel de fonction = hot path).
		var exprType = mExpression.getType();
		boolean strict = compiler.getMainBlock().isStrict();
		// Mode strict du fichier de l'appel (cf JavaWriter.generateGenericFunction)
		strictNullArgument = strict && LanguageFeature.NULL_ARGUMENT_NOT_ZERO.enabledIn(compiler.getVersion());
		// Appel optionnel `obj?.method()` : l'accès optionnel est typé `membre | null`
		// (résultat nullable) et passe par le chemin dynamique null-safe
		// (callObjectAccessNullSafe). On ne vérifie donc pas la callabilité, sinon faux
		// positif "pourrait ne pas être appelable" en mode strict.
		boolean optionalAccess = mExpression instanceof LeekObjectAccess oa && oa.isOptional();
		if (!optionalAccess) {
			if (strict && !exprType.isCallable()) {
				if (!mExpression.getWarningType().isCallable()) {
					compiler.addError(new AnalyzeError(mExpression.getLocation(), AnalyzeErrorLevel.WARNING, Error.MAY_NOT_BE_CALLABLE, new String[] {
						mExpression.toString(),
						exprType.toString()
					} ));
				}
			}
			else if (!exprType.canBeCallable()) {
				var level = strict ? AnalyzeErrorLevel.ERROR : AnalyzeErrorLevel.WARNING;
				compiler.addError(new AnalyzeError(mExpression.getLocation(), level, Error.NOT_CALLABLE, new String[] {
					mExpression.toString(),
					exprType.toString()
				} ));
			}
		}

		this.functionType = mExpression.getType();
		this.type = functionType.returnType();
		// System.out.println("[FC] function type = " + functionType + " args = " + functionType.getArguments() + " return = " + functionType.returnType());

		for (Expression parameter : mParameters) {
			parameter.analyze(compiler);
			operations += parameter.getOperations();
		}

		if (mExpression instanceof LeekVariable) {
			var v = (LeekVariable) mExpression;

			if (v.getVariableType() == VariableType.METHOD) { // La variable est analysée comme une méthode, mais ça peut être une fonction système,

				// on regarde si le nombre d'arguments est correct
				var current = compiler.getCurrentClass();
				boolean ok = false;
				end:
				while (current != null) {
					var methods = current.getMethod(v.getName());
					if (methods != null) {
						for (var count : methods.keySet()) {
							if (count == mParameters.size()) {
								ok = true;
								is_method = true;
								var m = methods.get(count);
								if (m.level == AccessLevel.PRIVATE && compiler.getCurrentClass() != current) {
									compiler.addError(new AnalyzeError(v.getToken(), AnalyzeErrorLevel.ERROR, Error.PRIVATE_METHOD, new String[] { current.getName(), v.getName() }));
								}
								functionType = m.block.getType();
								resolveMethod(compiler, m.block);
								break end;
							}
						}
					}
					current = current.getParent();
				}
				if (!ok) {
					// Est-ce que c'est une fonction système ?
					system_function = LeekFunctions.getValue(v.getName(), compiler.getOptions().useExtra(), compiler.getVersion());
					if (system_function != null) {
						verifySystemFunction(compiler, v.getToken(), system_function);

						if (mParameters.size() >= system_function.getArgumentsMin() && mParameters.size() <= system_function.getArguments()) {
							v.setVariableType(VariableType.SYSTEM_FUNCTION);
							return; // OK, fonction système
						}
					}
					// Sinon, erreur de méthode
					compiler.addError(new AnalyzeError(v.getToken(), AnalyzeErrorLevel.ERROR, Error.INVALID_PARAMETER_COUNT));
				}

			} else if (v.getVariableType() == VariableType.STATIC_METHOD) {

				// on regarde si le nombre d'arguments est correct
				var current = compiler.getCurrentClass();
				boolean ok = false;
				end:
				while (current != null) {
					var methods = current.getStaticMethod(v.getName());
					if (methods != null) {
						for (var entry : methods.entrySet()) {
							if (entry.getKey() == mParameters.size()) {
								ok = true;
								is_static_method = true;
								method = entry.getValue();
								if (method.level == AccessLevel.PRIVATE && compiler.getCurrentClass() != current) {
									compiler.addError(new AnalyzeError(v.getToken(), AnalyzeErrorLevel.ERROR, Error.PRIVATE_STATIC_METHOD, new String[] { current.getName(), v.getName() }));
								}
								functionType = method.block.getType();
								resolveMethod(compiler, method.block);
								break end;
							}
						}
					}
					current = current.getParent();
				}
				if (!ok) {
					// Est-ce que c'est une fonction système ?
					system_function = LeekFunctions.getValue(v.getName(), compiler.getOptions().useExtra(), compiler.getVersion());
					if (system_function != null) {
						verifySystemFunction(compiler, v.getToken(), system_function);
						if (mParameters.size() >= system_function.getArgumentsMin() && mParameters.size() <= system_function.getArguments()) {
							v.setVariableType(VariableType.SYSTEM_FUNCTION);
							return; // OK, fonction système
						}
					}
					// Sinon, erreur de méthode
					compiler.addError(new AnalyzeError(v.getToken(), AnalyzeErrorLevel.ERROR, Error.INVALID_PARAMETER_COUNT));
				}

			} else if (v.getVariableType() == VariableType.FUNCTION) {

				var f = v.getFunctionDeclaration() != null ? v.getFunctionDeclaration() : compiler.getMainBlock().getUserFunction(v.getName());
				ArrayList<FunctionBlock> overloads = null;
				if (f != null) {
					// nom surchargé → sélectionner la meilleure fonction selon le profil des
					// arguments de CE site (dispatch statique par distance de cast). En v1-4 / nom non
					// surchargé, f est inchangé (byte-identique).
					if (LanguageFeature.FUNCTION_OVERLOADING.enabledIn(compiler.getVersion())
							&& compiler.getMainBlock().isOverloaded(f)) {
						var argTypes = new ArrayList<Type>(mParameters.size());
						for (var p : mParameters) argTypes.add(p.getType());
						overloads = compiler.getMainBlock().getOverloads(f.publicInternalName());
						f = selectBestOverload(compiler, v.getToken(), overloads, argTypes);
						resolvedOverload = f;
						// La variable-fonction pointe sur la DERNIÈRE surcharge déclarée ; réaligner
						// le functionType (utilisé pour la conversion des arguments) sur la surcharge choisie.
						this.functionType = f.getType();
					}
					resolvedFunction = f;
					// @tailrec : récursion directe (la fonction courante s'appelle elle-même).
					// On l'enregistre pour valider sa position après l'analyse du corps.
					if (f == compiler.getCurrentFunction() && f.hasAnnotation(leekscript.common.Annotation.TAILREC)) {
						f.registerRecursiveCall(this);
					}
					// #43 T2 : analyser l'appelé À LA DEMANDE pour que son type de retour
					// inféré soit prêt avant qu'on le lise (verifyVersions ci-dessous).
					// Idempotent (FunctionBlock.analyze garde un drapeau) ; un cycle (appelé
					// en cours d'analyse) retombe sur ANY. Propagation déterministe quel que
					// soit l'ordre de déclaration des fonctions.
					if (leekscript.common.LanguageFeature.RETURN_TYPE_INFERENCE.enabledIn(compiler.getVersion())) {
						f.analyze(compiler);
					}
					if (mParameters.size() < f.getMinParameters() || mParameters.size() > f.getMaxParameters()) {
						compiler.addError(new AnalyzeError(v.getToken(), AnalyzeErrorLevel.ERROR, Error.INVALID_PARAMETER_COUNT));
					}
					// #43 T3 (monomorphisation) : selon le profil de types des arguments de CE
					// site, dispatcher vers une variante spécialisée (créée+analysée 1× à la
					// demande, mise en cache). La variante porte un type de retour précis →
					// l'appelant le voit ici (this.type via verifyVersions) → propagation sound,
					// sans aucune ré-analyse. Sinon (aucun param concret), on garde la générique.
					FunctionBlock callTarget = f;
					// Garde bon marché AVANT d'allouer argTypes : la plupart des fonctions ne
					// sont pas monomorphisables → on évite la liste sur le chemin chaud.
					if (leekscript.common.LanguageFeature.PARAMETER_TYPE_INFERENCE.enabledIn(compiler.getVersion())
							&& f.isMonomorphizable()
							&& !compiler.getMainBlock().isOverloaded(f)
							&& !compiler.getMainBlock().isRedefinedFunction(v.getName())) {
						var argTypes = new ArrayList<Type>(mParameters.size());
						for (var p : mParameters) argTypes.add(p.getType());
						var variant = f.monomorphicVariantFor(compiler, argTypes);
						if (variant != null) {
							this.resolvedVariant = variant;
							callTarget = variant;
							this.functionType = variant.getType();
						}
					}
					verifyVersions(compiler, callTarget.getVersions());
					overloadDispatch = overloads == null ? null : overloadDispatch(compiler, overloads, f);
					if (overloadDispatch != null) {
						this.type = overloadDispatch.returnType();
						// Arguments passés en Object : la méthode d'aiguillage les teste puis les convertit
						var anyArguments = new Type[mParameters.size()];
						Arrays.fill(anyArguments, Type.ANY);
						this.functionType = new FunctionType(this.type, anyArguments);
					}
				}

			} else if (v.getVariableType() == VariableType.SYSTEM_FUNCTION) {

				if (compiler.getMainBlock().isRedefinedFunction(v.getName())) {
					// Nothing
				} else {
					system_function = LeekFunctions.getValue(v.getName(), compiler.getOptions().useExtra(), compiler.getVersion());
					verifySystemFunction(compiler, v.getToken(), system_function);
				}

			} else if (v.getVariableType() == VariableType.CLASS) {

				var clazz = v.getClassDeclaration();
				var constructor = clazz.isInstantiable() ? clazz.getConstructor(mParameters.size()) : null;
				if (isArraySizeConstructor(compiler, clazz)) {
					analyzeArraySizeConstructor(compiler);
					return;
				}
				if (clazz.isEnum()) {
					compiler.addError(new AnalyzeError(v.getToken(), AnalyzeErrorLevel.ERROR, Error.ENUM_RESTRICTED, new String[] { clazz.getName() }));
				} else if (constructor == null) {
					compiler.addError(new AnalyzeError(v.getToken(), AnalyzeErrorLevel.ERROR, Error.UNKNOWN_CONSTRUCTOR, new String[] { clazz.getName() }));
				} else if (constructor.level == AccessLevel.PRIVATE && compiler.getCurrentClass() != clazz) {
					compiler.addError(new AnalyzeError(v.getToken(), AnalyzeErrorLevel.ERROR, Error.PRIVATE_CONSTRUCTOR, new String[] { clazz.getName() }));
				} else if (constructor.level == AccessLevel.PROTECTED && (compiler.getCurrentClass() == null || !compiler.getCurrentClass().descendsFrom(clazz))) {
					compiler.addError(new AnalyzeError(v.getToken(), AnalyzeErrorLevel.ERROR, Error.PROTECTED_CONSTRUCTOR, new String[] { clazz.getName() }));
				}
				if (constructor != null && constructor.block != null) {
					this.constructorBlock = constructor.block;
					v.getToken().setExpression(this);
				}
				// Instanciation de classe générique (v5) : on infère les arguments de type
				// depuis les arguments du constructeur (même mécanique que les fonctions
				// génériques) pour produire un `Box<integer>` au lieu d'un `Box` brut où T
				// est effacé à any. No-op pour les classes non génériques / v1-4 (gelé).
				if (LanguageFeature.GENERICS.enabledIn(compiler.getVersion()) && clazz.isGeneric()
						&& constructor != null && constructor.block != null) {
					Map<TypeVariable, Type> bindings = new HashMap<>();
					var ctorArgs = constructor.block.getType().getArguments();
					for (int i = 0; i < mParameters.size() && i < ctorArgs.size(); ++i) {
						inferTypeVariables(ctorArgs.get(i), mParameters.get(i).getType(), bindings);
					}
					// Toute variable de classe non inférée est effacée vers sa borne (ANY) :
					// un `T` brut ne doit jamais fuir dans le type résultat.
					for (var tp : clazz.getTypeParameters()) bindings.putIfAbsent(tp, Type.ANY);
					this.type = new ParameterizedClassType(clazz, bindings);
				} else {
					this.type = clazz.getEmptyType();
				}

			} else if (v.getVariableType() == VariableType.SUPER) {

				var clazz = v.getClassDeclaration().getParent();
				if (clazz != null) {
					// super(...) appelle le constructeur parent. Dans une méthode statique il n'y a
					// pas d'objet (le Java généré ne compilait pas) ; dans une méthode d'instance il
					// relance le constructeur parent sur un objet déjà construit : un avertissement,
					// pour ne pas refuser les IA qui le font déjà.
					if (compiler.getCurrentBlock().isInStaticMethod()) {
						compiler.addError(new AnalyzeError(v.getToken(), AnalyzeErrorLevel.ERROR, Error.SUPER_NOT_AVAILABLE_PARENT));
					} else if (!compiler.isInConstructor()) {
						compiler.addError(new AnalyzeError(v.getToken(), AnalyzeErrorLevel.WARNING, Error.SUPER_NOT_AVAILABLE_PARENT));
					}
					// v5 : un constructeur dont le corps appelle super(...) n'appelle plus en plus, avant ce
					// corps, le constructeur sans argument du parent (il était exécuté deux fois). Seulement
					// un appel au premier niveau du corps : dans un if, une boucle ou une fonction anonyme, il
					// peut ne pas s'exécuter, et le parent ne serait alors jamais construit.
					if (LanguageFeature.EXPLICIT_SUPER_CONSTRUCTOR.enabledIn(compiler.getVersion())
							&& compiler.getCurrentBlock() instanceof ClassMethodBlock constructor && constructor.isConstructor()) {
						constructor.setExplicitSuperCall();
					}
					var constructor = clazz.getConstructor(mParameters.size());
					operations += 1;
					if (constructor == null) {
						compiler.addError(new AnalyzeError(v.getToken(), AnalyzeErrorLevel.ERROR, Error.UNKNOWN_CONSTRUCTOR, new String[] { clazz.getName() }));
					} else if (constructor.level == AccessLevel.PRIVATE && compiler.getCurrentClass() != clazz) {
						compiler.addError(new AnalyzeError(v.getToken(), AnalyzeErrorLevel.ERROR, Error.PRIVATE_CONSTRUCTOR, new String[] { clazz.getName() }));
					} else if (constructor.level == AccessLevel.PROTECTED && (compiler.getCurrentClass() == null || !compiler.getCurrentClass().descendsFrom(clazz))) {
						compiler.addError(new AnalyzeError(v.getToken(), AnalyzeErrorLevel.ERROR, Error.PROTECTED_CONSTRUCTOR, new String[] { clazz.getName() }));
					}
				}
			}
		} else if (mExpression instanceof LeekObjectAccess && !((LeekObjectAccess) mExpression).isOptional()) {
			// (les accès optionnels `obj?.method()` passent par le chemin dynamique
			//  null-safe : on ne résout pas la méthode statiquement)

			var oa = (LeekObjectAccess) mExpression;
			var o = oa.getObject();

			// v5 (3c) : appel sur un namespace de module — `Ns.func(args)` ou `new Ns.Class(args)`.
			if (o instanceof LeekVariable nsv && nsv.getVariableType() == VariableType.MODULE_NAMESPACE) {
				var nsModule = nsv.getNamespaceModule();
				if (nsModule.isExportedFunction(oa.getField())) {
					var fb = compiler.getMainBlock().getUserFunction(oa.getField(), nsModule);
					if (fb != null) {
						this.namespaceUserFunction = fb;
						this.resolvedFunction = fb;
						// Arguments convertis vers les types des paramètres, comme un appel direct
						this.functionType = fb.getType();
						// #43 T2 : analyse à la demande aussi pour la forme namespace `Ns.func()`,
						// pour que l'inférence du type de retour s'y propage comme pour un appel direct.
						if (leekscript.common.LanguageFeature.RETURN_TYPE_INFERENCE.enabledIn(compiler.getVersion())) {
							fb.analyze(compiler);
						}
						if (mParameters.size() < fb.getMinParameters() || mParameters.size() > fb.getMaxParameters()) {
							compiler.addError(new AnalyzeError(oa.getFieldToken(), AnalyzeErrorLevel.ERROR, Error.INVALID_PARAMETER_COUNT));
						}
						verifyVersions(compiler, fb.getVersions());
						return;
					}
				}
				if (nsModule.isExportedClass(oa.getField())) {
					var clazz = compiler.getMainBlock().getDefinedClass(oa.getField(), nsModule);
					var constructor = clazz.getConstructor(mParameters.size());
					operations += 1;
					if (constructor == null) {
						compiler.addError(new AnalyzeError(oa.getFieldToken(), AnalyzeErrorLevel.ERROR, Error.UNKNOWN_CONSTRUCTOR, new String[] { clazz.getName() }));
					} else if (constructor.block != null) {
						this.constructorBlock = constructor.block;
					}
					this.namespaceConstructorClass = clazz;
					this.type = clazz.getEmptyType();
					return;
				}
				compiler.addError(new AnalyzeError(oa.getFieldToken(), AnalyzeErrorLevel.ERROR, Error.SYMBOL_NOT_EXPORTED, new String[] { oa.getField() }));
				return;
			}

			// Méthode sur un type natif (v5, OO stdlib) : array.sort(), array.map(f)...
			// Résolue comme `name(receiver, ...)`. Un type natif ne matche aucun des
			// checks ClassType ci-dessous, donc on traite ce cas en premier.
			if (LanguageFeature.OO_STDLIB.enabledIn(compiler.getVersion())) {
				var builtinClass = standardClassOf(o.getType());
				if (builtinClass != null) {
					var builtinMethod = LeekFunctions.getMethod(builtinClass, oa.getField(), compiler.getVersion());
					if (builtinMethod != null && resolveBuiltinMethod(compiler, oa.getFieldToken(), o.getType(), builtinMethod)) {
						// Même coût que la forme libre `name(receiver, ...)` : le coût déclaré de
						// la fonction, à la place de l'op de l'accès `receiver.name`.
						operations += builtinMethod.getOperations() - 1;
						return;
					}
				}
				// Fonction de namespace built-in : `Math.sqrt(x)`, `Math.rand()`. Le
				// receveur est un namespace (classe interne), pas une valeur ; les
				// arguments restent les arguments réels (pas d'injection de receveur).
				// Résolue et vérifiée comme l'ancienne forme libre `sqrt(x)`.
				if (o instanceof LeekVariable nv && nv.getVariableType() == VariableType.CLASS
						&& LanguageFeature.OO_STDLIB.enabledIn(compiler.getVersion())) {
					var nsFunction = LeekFunctions.namespaceFunction(nv.getName(), oa.getField(), compiler.getVersion());
					if (nsFunction != null) {
						this.system_function = nsFunction;
						this.is_namespace_function = true;
						verifySystemFunction(compiler, oa.getFieldToken(), nsFunction);
						// `Math.sqrt(x)` coûte autant que `sqrt(x)` : l'accès au namespace est gratuit.
						operations -= 1;
						return;
					}
				}
			}

			if (o.getType() instanceof ClassType ct || (o instanceof LeekVariable lv && lv.getVariableType() == VariableType.SUPER)) {

				// on regarde si le nombre d'arguments est correct
				var current = o.getType() instanceof ClassType ct2 ? ct2.getClassDeclaration() : ((LeekVariable) o).getClassDeclaration().getParent();
				boolean resolved = false;
				end:
				while (current != null) {
					var methods = current.getMethod(oa.getField());
					if (methods != null) {
						is_method = true;
						for (var entry : methods.entrySet()) {
							if (entry.getKey() == mParameters.size()) {
								// Check method access level
								var method = entry.getValue();
								if (method.level == AccessLevel.PRIVATE && compiler.getCurrentClass() != current) {
									compiler.addError(new AnalyzeError(oa.getLastToken(), AnalyzeErrorLevel.ERROR, Error.PRIVATE_METHOD, new String[] { current.getName(), oa.getField() }));
								} else if (method.level == AccessLevel.PROTECTED && (compiler.getCurrentClass() == null || !compiler.getCurrentClass().descendsFrom(current))) {
									compiler.addError(new AnalyzeError(oa.getLastToken(), AnalyzeErrorLevel.ERROR, Error.PROTECTED_METHOD, new String[] { current.getName(), oa.getField() }));
								}
								// Résout l'overload concrète pour que compileConvert utilise les types
								// déclarés au lieu du compound (Versions) qui dégrade en (Object).
								functionType = method.block.getType();
								resolveMethod(compiler, method.block);
								resolved = true;
								break end;
							}
						}
					}
					current = current.getParent();
				}

				// super.method() : la méthode doit être résolue statiquement sur un ancêtre.
				// Le code généré est `super.u_method(...)`, qui ne compile pas en Java si
				// la méthode n'existe pas (ou existe avec un autre nombre d'arguments).
				// Sans cette vérification, l'erreur n'était détectée qu'au moment de la
				// compilation Java côté worker. On épargne les méthodes
				// natives de la classe de base (ex: super.keys()), dont le `super.u_method()`
				// compile et fonctionne réellement.
				if (!resolved && o instanceof LeekVariable sv && sv.getVariableType() == VariableType.SUPER
						&& !NATIVE_OBJECT_METHODS.contains(oa.getField() + "_" + mParameters.size())) {
					if (is_method) {
						// La méthode existe sur un ancêtre mais pas avec ce nombre d'arguments
						compiler.addError(new AnalyzeError(oa.getLastToken(), AnalyzeErrorLevel.ERROR, Error.INVALID_PARAMETER_COUNT));
					} else {
						var parent = sv.getClassDeclaration().getParent();
						var className = parent != null ? parent.getName() : sv.getClassDeclaration().getName();
						compiler.addError(new AnalyzeError(oa.getLastToken(), AnalyzeErrorLevel.ERROR, Error.UNKNOWN_METHOD, new String[] { className, oa.getField() }));
					}
				}

			} else if (o instanceof LeekVariable v && (v.getVariableType() == VariableType.CLASS || v.getVariableType() == VariableType.THIS_CLASS)) {

				var clazz = v.getVariableType() == VariableType.CLASS ? v.getClassDeclaration() : compiler.getCurrentClass();
				operations += 1;
				// on regarde si le nombre d'arguments est correct
				var current = clazz;
				HashMap<Integer, ClassDeclarationMethod> methods = null;
				end:
				while (current != null) {
					methods = current.getStaticMethod(oa.getField());
					if (methods != null) {
						for (var count : methods.keySet()) {
							if (count == mParameters.size()) {
								var staticMethod = methods.get(count);
								if (staticMethod.level == AccessLevel.PRIVATE && compiler.getCurrentClass() != clazz) {
									compiler.addError(new AnalyzeError(oa.getLastToken(), AnalyzeErrorLevel.ERROR, Error.PRIVATE_STATIC_METHOD, new String[] { clazz.getName(), oa.getField() }));
								} else if (staticMethod.level == AccessLevel.PROTECTED && (compiler.getCurrentClass() == null || !compiler.getCurrentClass().descendsFrom(clazz))) {
									compiler.addError(new AnalyzeError(oa.getLastToken(), AnalyzeErrorLevel.ERROR, Error.PROTECTED_STATIC_METHOD, new String[] { clazz.getName(), oa.getField() }));
								}
								is_static_method = true;
								method = staticMethod;
								functionType = staticMethod.block.getType();
								resolveMethod(compiler, staticMethod.block);
								// return; // OK
								break end;
							}
						}
					}
					current = current.getParent();
				}

				if (methods != null) { // Trouvée mais mauvais nombre d'arguments
					// compiler.addError(new AnalyzeError(oa.getFieldToken(), AnalyzeErrorLevel.ERROR, Error.INVALID_PARAMETER_COUNT, new String[] { clazz.getName(), oa.getField() }));
					is_static_method = true;
				} else { // Pas trouvée
					// Si c'est un champ statique, on accepte de l'appeler
					var field = clazz.getStaticField(oa.getField());
					if (field != null) {
						if (field.level == AccessLevel.PRIVATE && compiler.getCurrentClass() != clazz) {
							compiler.addError(new AnalyzeError(oa.getLastToken(), AnalyzeErrorLevel.ERROR, Error.PRIVATE_STATIC_FIELD, new String[] { clazz.getName(), oa.getField() }));
						} else if (field.level == AccessLevel.PROTECTED && (compiler.getCurrentClass() == null || !compiler.getCurrentClass().descendsFrom(clazz))) {
							compiler.addError(new AnalyzeError(oa.getLastToken(), AnalyzeErrorLevel.ERROR, Error.PROTECTED_STATIC_FIELD, new String[] { clazz.getName(), oa.getField() }));
						}
						is_static_method = true;
					} else {
						compiler.addError(new AnalyzeError(oa.getLastToken(), AnalyzeErrorLevel.ERROR, Error.CLASS_STATIC_MEMBER_DOES_NOT_EXIST, new String[] { clazz.getName(), oa.getField() }));
					}
				}
			}
		}

		// System.out.println("[FC] type = " + functionType);

		if (mParameters.size() < functionType.getMinArguments() || mParameters.size() > functionType.getMaxArguments()) {

			// Pas d'erreur pour les fonctions système en LS <= 4
			var level = this.is_static_method || this.is_method || compiler.getMainBlock().isStrict() ? AnalyzeErrorLevel.ERROR : AnalyzeErrorLevel.WARNING;

			compiler.addError(new AnalyzeError(getLocation(), level, Error.INVALID_PARAMETER_COUNT));
		}

		// Boucle au lieu de stream+collect — appelé pour chaque function call analyzed.
		var types = new ArrayList<Type>(mParameters.size());
		for (var p : mParameters) types.add(p.getType());
		var cast = NarrowingInfo.warningArgumentsCast(functionType, mParameters, types, functionType.acceptsArguments(types));
		// Une fonction à plusieurs versions donne l'union de leurs paramètres : pas vérifiée ici
		if (cast == CastType.UNSAFE_DOWNCAST && compiler.getMainBlock().checksContainerElements()) {
			for (int a = 0; a < types.size(); a++) {
				if (Type.incompatibleElements(functionType.getArgument(types.size(), a), types.get(a))) {
					cast = CastType.INCOMPATIBLE;
					break;
				}
			}
		}
		if (cast.ordinal() > CastType.UPCAST.ordinal()) {

			if (cast == CastType.INCOMPATIBLE || compiler.getMainBlock().isStrict()) {
				// Pas d'erreur pour les fonctions système en LS <= 4
				var level = (this.is_method || compiler.getMainBlock().isStrict()) && cast == CastType.INCOMPATIBLE ? AnalyzeErrorLevel.ERROR : AnalyzeErrorLevel.WARNING;
				var error = cast == CastType.INCOMPATIBLE ? Error.INCOMPATIBLE_TYPE : Error.DANGEROUS_CONVERSION;

				compiler.addError(new AnalyzeError(getLocation(), level, error, new String[] {
					"(" + String.join(", ", types.stream().map(t -> t.toString()).collect(Collectors.toList())) + ")",
					"(" + String.join(", ", functionType.getArguments().stream().map(t -> t.toString()).collect(Collectors.toList())) + ")",
				}));
			}
		}
	}

	/**
	 * Fonction à argument fichier : un chemin littéral est résolu comme un include (relatif au
	 * fichier appelant) et remplacé par le contenu du fichier ; un chemin calculé, qui peut être une
	 * chaîne, est lu à l'exécution (LeekRuntimeFileContent).
	 */
	private void inlineFileArgument(WordCompiler compiler) throws LeekCompilerException {
		if (mParameters.isEmpty()) return;
		var argument = mParameters.get(0);
		if (argument instanceof LeekFileContent || argument instanceof LeekRuntimeFileContent) return;
		if (!(argument instanceof LeekString path)) {
			if (Type.STRING_OR_NULL.accepts(argument.getType()) == Type.CastType.INCOMPATIBLE) {
				compiler.addError(new AnalyzeError(argument.getLocation(), AnalyzeErrorLevel.ERROR, Error.FILE_PATH_EXPECTED));
			} else {
				mParameters.set(0, new LeekRuntimeFileContent(argument));
			}
			return;
		}
		// Le fichier du jeton, pas celui du compilateur : une fonction incluse s'analyse avec le
		// compilateur du fichier racine. Pas de dossier : code compilé seul (extrait).
		var folder = path.getLocation().getFile().getFolder();
		AIFile file = null;
		try {
			if (folder != null) file = folder.resolve(path.getText());
		} catch (FileNotFoundException e) {}
		if (file == null) {
			compiler.addError(new AnalyzeError(path.getLocation(), AnalyzeErrorLevel.ERROR, Error.FILE_NOT_FOUND, new String[] { path.getText() }));
			return;
		}
		// Le contenu est compilé dans l'IA, porté par un champ statique par fichier.
		var field = compiler.getMainBlock().addFileContent(file);
		if (field == null) {
			compiler.addError(new AnalyzeError(path.getLocation(), AnalyzeErrorLevel.ERROR, Error.FILE_TOO_LARGE, new String[] { path.getText() }));
			return;
		}
		mParameters.set(0, new LeekFileContent(path, field));
	}

	private void verifySystemFunction(WordCompiler compiler, Token token, LeekFunctions f) throws LeekCompilerException {

		if (f.getOperations() > 0) {
			// System.out.println("cost of " + f.getName() + " : " + f.getOperations());
			operations += f.getOperations();
		}

		// La suppression de version (maxVersion) ne concerne que la FORME LIBRE
		// (`sort(a)` retiré en v5) : la fonction existe toujours en méthode et en
		// namespace. Un appel qualifié `Array.sort(a)` n'est donc pas soumis au retrait —
		// mais uniquement quand le retrait vient de la migration OO. Une fonction retirée
		// du langage en v3 (`Array.assocSort`, `Math.randFloat`) reste une erreur sous
		// toutes ses formes.
		if (compiler.getVersion() > f.getMaxVersion() && !(is_namespace_function && f.isOoDemoted())) {
			// Fonction supprimée
			if (f.getReplacement() != null) {
				compiler.addError(new AnalyzeError(token, AnalyzeErrorLevel.ERROR, Error.REMOVED_FUNCTION_REPLACEMENT, new String[] {
					String.valueOf(f.getMaxVersion()),
					String.valueOf(compiler.getVersion()),
					f.getReplacement(compiler.getVersion())
				}));
			} else {
				compiler.addError(new AnalyzeError(token, AnalyzeErrorLevel.ERROR, Error.REMOVED_FUNCTION, new String[] {
					String.valueOf(f.getMaxVersion()),
					String.valueOf(compiler.getVersion())
				}));
			}
			return;
		}
		if (compiler.getVersion() < f.getMinVersion()) {
			// Fonction non disponible
			compiler.addError(new AnalyzeError(token, AnalyzeErrorLevel.ERROR, Error.FUNCTION_NOT_AVAILABLE, new String[] {
				String.valueOf(f.getMinVersion()),
				String.valueOf(compiler.getVersion())
			}));
			return;
		}

		// Verify argument count
		if (compiler.getVersion() >= 3) {
			if (mParameters.size() > f.getArguments() || mParameters.size() < f.getArgumentsMin()) {
				compiler.addError(new AnalyzeError(token, AnalyzeErrorLevel.ERROR, Error.INVALID_PARAMETER_COUNT));
			}
		}

		if (f.hasFileArgument()) inlineFileArgument(compiler);

		// Verify argument types
		if (f.getVersions() != null) {
			verifyVersions(compiler, f.getVersions());
		}
	}

	// distance >= cette valeur = incompatible (arité différente ou type incompatible).
	private static final int OVERLOAD_INCOMPATIBLE = 100000;

	// Sélectionne la meilleure surcharge pour le profil d'arguments de ce site (plus petite distance
	// de cast). Égalité au minimum compatible → AMBIGUOUS_OVERLOAD. Aucune compatible → 1ʳᵉ candidate
	// (verifyVersions émettra alors l'erreur de type usuelle).
	private FunctionBlock selectBestOverload(WordCompiler compiler, Token token, ArrayList<FunctionBlock> candidates, ArrayList<Type> argTypes) throws LeekCompilerException {
		var pick = pickOverload(candidates, argTypes);
		if (pick.best() == null) return candidates.get(0);
		if (pick.ambiguous()) {
			compiler.addError(new AnalyzeError(token, AnalyzeErrorLevel.ERROR, Error.AMBIGUOUS_OVERLOAD, new String[] { pick.best().getName() }));
		}
		return pick.best();
	}

	/** La surcharge la plus proche, et si une autre compatible est à la même distance. */
	private record OverloadPick(FunctionBlock best, int distance, boolean ambiguous) {}

	private static OverloadPick pickOverload(List<FunctionBlock> candidates, List<Type> argTypes) {
		FunctionBlock best = null;
		int bestDistance = Integer.MAX_VALUE;
		boolean ambiguous = false;
		for (var candidate : candidates) {
			int d = overloadDistance(candidate, argTypes);
			if (d < bestDistance) {
				bestDistance = d;
				best = candidate;
				ambiguous = false;
			} else if (d == bestDistance && d < OVERLOAD_INCOMPATIBLE) {
				ambiguous = true;
			}
		}
		return new OverloadPick(best, bestDistance, ambiguous);
	}

	// Distance minimale (sur les arités compatibles) d'une candidate au profil d'arguments.
	private static int overloadDistance(FunctionBlock candidate, List<Type> argTypes) {
		int n = argTypes.size();
		int best = Integer.MAX_VALUE;
		for (var version : candidate.getVersions()) {
			if (version.arguments.length != n) continue;
			int distance = 0;
			for (int i = 0; i < n; ++i) {
				var cast = version.arguments[i].accepts(argTypes.get(i));
				distance += cast == CastType.INCOMPATIBLE ? OVERLOAD_INCOMPATIBLE : castDistance(cast);
			}
			if (distance < best) best = distance;
		}
		return best;
	}

	/** Les surcharges que départage la valeur d'un argument union de nombres (cf OverloadDispatch), null sinon. */
	private OverloadDispatch overloadDispatch(WordCompiler compiler, List<FunctionBlock> candidates, FunctionBlock chosen) throws LeekCompilerException {
		var types = new ArrayList<Type>(mParameters.size());
		for (var p : mParameters) types.add(p.getType());
		var branches = OverloadDispatch.branches(types, chosen, narrowed -> {
			var pick = pickOverload(candidates, narrowed);
			return pick.ambiguous() || pick.distance() >= OVERLOAD_INCOMPATIBLE ? null : pick.best();
		}, compiler.getVersion());
		if (branches == null) return null;
		var returnTypes = new ArrayList<Type>(branches.size());
		for (var branch : branches) {
			branch.target().analyze(compiler);
			returnTypes.add(branch.target().getType().returnType());
		}
		boolean voids = returnTypes.contains(Type.VOID);
		if (voids && !returnTypes.stream().allMatch(t -> t == Type.VOID)) return null;
		return new OverloadDispatch(branches, voids ? Type.VOID : Type.compound(returnTypes.toArray(Type[]::new)));
	}

	public void verifyVersions(WordCompiler compiler, CallableVersion[] versions) throws LeekCompilerException {

		var types = new ArrayList<Type>(mParameters.size());
		for (var a : mParameters) types.add(a.getType());
		// System.out.println("verifyVersions types = " + types);

		// Find best version
		ArrayList<CallableVersion> best_versions = new ArrayList<>();
		// Type de retour accumulé sur le meilleur palier (compound des versions à
		// égalité). Accumulé en place pour éviter une liste parallèle à best_versions.
		Type best_return = Type.VOID;
		int best_distance = 9999;
		List<AnalyzeError> errors = null;
		for (var version : versions) {
			if (version.arguments.length != mParameters.size()) continue;
			// Versions génériques : on infère les variables de type à partir des
			// arguments effectifs, puis on substitue dans les types des paramètres
			// (pour le check de compatibilité) et dans le type de retour. No-op pour
			// les versions non génériques (cas dominant), donc zéro impact existant.
			Map<TypeVariable, Type> bindings = null;
			if (version.isGeneric()) {
				bindings = new HashMap<>();
				// En v5, on infère les variables de type depuis les arguments effectifs.
				if (LanguageFeature.GENERICS.enabledIn(compiler.getVersion())) {
					for (int i = 0; i < mParameters.size(); ++i) {
						inferTypeVariables(version.arguments[i], mParameters.get(i).getType(), bindings);
					}
				}
				// Toute variable non liée (non inférée, ou générics désactivés en v1-4)
				// est effacée vers sa borne (ANY) : un `T` brut ne doit jamais fuir dans
				// le type résultat (il casserait l'assignabilité). Ainsi v1-4 voit la
				// signature exactement comme l'ancienne version non générique.
				var vars = new java.util.HashSet<TypeVariable>();
				for (var arg : version.arguments) CallableVersion.collectTypeVariables(arg, vars);
				CallableVersion.collectTypeVariables(version.return_type, vars);
				for (var v : vars) bindings.putIfAbsent(v, Type.ANY);
			}
			int distance = 0;
			var version_errors = new ArrayList<AnalyzeError>();
			boolean version_unsafe = false;
			for (int i = 0; i < mParameters.size(); ++i) {
				var f_type = bindings != null ? version.arguments[i].substitute(bindings) : version.arguments[i];
				var a_type = mParameters.get(i).getType();
				var cast_type = f_type.accepts(a_type);
				if (cast_type == CastType.INCOMPATIBLE) {
					AnalyzeErrorLevel level = compiler.getMainBlock().isStrict() ? AnalyzeErrorLevel.ERROR : AnalyzeErrorLevel.WARNING;
					version_errors.add(new AnalyzeError(mParameters.get(i).getLocation(), level, Error.WRONG_ARGUMENT_TYPE, new String[] {
						String.valueOf(i + 1),
						mParameters.get(i).toString(),
						a_type.toString(),
						f_type.toString()
					}));
					version_unsafe = true;
				// } else if (cast_type.ordinal() > CastType.SAFE_DOWNCAST.ordinal()) {
				} else if (needsRuntimeConversion(cast_type, f_type, a_type, mParameters.get(i), compiler.getVersion())) {
					version_unsafe = true;
				}
				// System.out.println("cast " + f_type + " accepts " + a_type + " = " + cast_type);
				distance += castDistance(cast_type);
			}
			if (distance > 1000) distance = 1000;
			// Type de retour de cette version, substitué si générique.
			var returnType = bindings != null ? version.return_type.substitute(bindings) : version.return_type;
			// System.out.println("version = " + version + " distance = " + distance);
			if (distance == best_distance) {
				best_versions.add(version);
				best_return = Type.compound(best_return, returnType);
			} else if (distance < best_distance) {
				best_distance = distance;
				best_versions.clear();
				best_versions.add(version);
				best_return = returnType;
				unsafe = version_unsafe;
				errors = version_errors;
			}
		}
		if (errors != null) {
			for (var error : errors) {
				compiler.addError(error);
			}
		}
		if (best_versions.size() == 1 && compiler.getVersion() >= 5) {
			var narrowerVersion = narrowerVersionOfNumberUnion(versions, best_versions.get(0), types);
			if (narrowerVersion != null) {
				best_versions.add(narrowerVersion);
				best_return = Type.compound(best_return, narrowerVersion.return_type);
			}
		}
		if (best_versions.size() > 0) {
			// Plusieurs versions à égalité : l'appel direct n'en viserait qu'une, l'enveloppe
			// générique choisit au runtime
			if (best_versions.size() > 1) unsafe = true;
			callable_versions = best_versions;
			type = best_return;
			// System.out.println("[FC] version=" + best_versions.get(0) + " type=" + type + " unsafe=" + unsafe);
		} else {
			unsafe = true;
		}
	}

	/** Coût d'une conversion d'argument dans le choix de la version d'une native. */
	private static int castDistance(CastType cast) {
		return switch (cast) {
			case UPCAST -> 1;
			case SAFE_DOWNCAST -> 100;
			case UNSAFE_DOWNCAST -> 1000;
			case INCOMPATIBLE -> 10000;
			default -> 0;
		};
	}

	/**
	 * Un argument union de nombres, `integer | big_integer` (opérateur de bits ou `\` sur un any)
	 * ou `integer | real` : la version big_integer ou real l'accepte sans perte et gagne seule, si
	 * bien que abs(), min()… convertiraient un entier en big_integer ou en real. Rend la version que
	 * choisirait le reste de l'union : l'enveloppe générique la prend pour un entier, la version
	 * choisie en repli sinon. null si aucun argument n'est une telle union, ou si la même version
	 * gagne. Forme libre (`abs(x)`) comme forme méthode (`x.abs()`, le receveur en premier argument).
	 */
	private static CallableVersion narrowerVersionOfNumberUnion(CallableVersion[] versions, CallableVersion chosen, List<Type> types) {
		if (chosen.isGeneric()) return null;
		ArrayList<Type> narrowed = null;
		for (int i = 0; i < types.size(); ++i) {
			var formal = chosen.arguments[i];
			if ((formal == Type.BIG_INT || formal == Type.REAL) && types.get(i) instanceof CompoundType ct && ct.getTypes().contains(formal) && numbersOrNull(ct)) {
				var rest = ct.removeType(formal);
				if (rest == Type.NULL) continue;
				if (narrowed == null) narrowed = new ArrayList<>(types);
				narrowed.set(i, rest);
			}
		}
		if (narrowed == null) return null;
		// Strictement meilleure que la version choisie sur le reste de l'union : à égalité (pow,
		// sans version integer), l'ajouter élargirait le type sans changer la version exécutée
		CallableVersion best = null;
		int bestDistance = versionDistance(chosen, narrowed);
		for (var version : versions) {
			if (version.arguments.length != types.size() || version.isGeneric()) continue;
			int distance = versionDistance(version, narrowed);
			if (distance < bestDistance) {
				bestDistance = distance;
				best = version;
			}
		}
		return best;
	}

	private static boolean numbersOrNull(CompoundType union) {
		for (var t : union.getTypes()) if (t != Type.NULL && !t.isNumber()) return false;
		return true;
	}

	private static int versionDistance(CallableVersion version, List<Type> types) {
		int distance = 0;
		for (int i = 0; i < types.size(); ++i) distance += castDistance(version.arguments[i].accepts(types.get(i)));
		return distance;
	}

	/**
	 * L'argument doit-il passer par l'enveloppe générique, qui le convertit au runtime ? Non pour un
	 * type égal, ni pour un élargissement que l'appel direct d'une native (v4+) fait seul : même
	 * classe Java, integer vers real (long élargi en double), ou paramètre any (Object). Oui sinon :
	 * conversion descendante, integer vers big_integer (long vers BigIntegerValue), tableau v1-3…
	 */
	private static boolean needsRuntimeConversion(CastType cast, Type formal, Type actual, Expression argument, int version) {
		if (cast != CastType.EQUALS && (cast != CastType.UPCAST || version < 4)) return true;
		if (version < 4) return false;
		var formalJava = formal.getJavaPrimitiveName(version);
		if (formalJava.equals("Object")) return false;
		// Un Object vers un paramètre Java typé (long, Number, String…) : l'appel direct ne
		// trouverait pas sa surcharge, l'appel générique le reçoit comme un any
		if (argument.hasObjectJavaResult()) return true;
		if (cast == CastType.EQUALS) return false;
		if (formal == Type.REAL && actual == Type.INT) return false;
		return !formalJava.equals(actual.getJavaPrimitiveName(version));
	}

	/**
	 * Infers generic type-variable bindings by structurally matching a (possibly
	 * generic) formal parameter type against the concrete actual argument type.
	 * Multiple occurrences of the same variable are joined into a compound type.
	 */
	private void inferTypeVariables(Type formal, Type actual, Map<TypeVariable, Type> bindings) {
		if (formal instanceof TypeVariable variable) {
			var existing = bindings.get(variable);
			bindings.put(variable, existing == null ? actual : Type.compound(existing, actual));
		} else if (formal instanceof ArrayType && actual instanceof ArrayType) {
			inferTypeVariables(formal.element(), actual.element(), bindings);
		} else if (formal instanceof SetType && actual instanceof SetType) {
			inferTypeVariables(formal.element(), actual.element(), bindings);
		} else if (formal instanceof MapType && actual instanceof MapType) {
			inferTypeVariables(formal.key(), actual.key(), bindings);
			inferTypeVariables(formal.element(), actual.element(), bindings);
		} else if (formal instanceof FunctionType formalFn && actual instanceof FunctionType actualFn) {
			// Le type de retour d'un callback est covariant : on en infère R. Les types
			// de paramètres sont contravariants — T *entre* dans le callback (il vient
			// d'ailleurs, ex. l'élément du tableau), on ne l'infère donc PAS depuis eux,
			// ce qui polluerait T avec le `any` d'un lambda non typé. Ex :
			// arrayMap(Array<T>, Function<(T,int,Array<T>) => R>) -> Array<R> : T se lie
			// depuis le tableau, R depuis le retour du callback.
			inferTypeVariables(formalFn.returnType(), actualFn.returnType(), bindings);
		} else if (formal instanceof CompoundType formalCompound) {
			// Formal like `T?` (T | null) : infer against each branch.
			for (var t : formalCompound.getTypes()) {
				inferTypeVariables(t, actual, bindings);
			}
		}
	}

	/**
	 * True if the selected system-function version(s) declare a generic return type
	 * (the Java method is erased, so the call result needs a cast to the inferred type).
	 */
	private boolean systemReturnContainsTypeVariable(MainLeekBlock mainblock) {
		// v1-4 : les variables de type sont effacées, la signature est l'ancienne non générique
		if (callable_versions == null || !LanguageFeature.GENERICS.enabledIn(mainblock.getVersion())) return false;
		for (var version : callable_versions) {
			if (version.return_type.containsTypeVariable()) return true;
		}
		return false;
	}

	/**
	 * The standard-library class name of a built-in receiver type that exposes
	 * methods. Array/Map/Set methods are instance methods on the value class
	 * (`((ArrayLeekValue) x).sort(ai)`); String methods are static helpers
	 * (`StringClass.length(ai, s)`) — the codegen branches on {@code isStatic()}.
	 */
	private static String standardClassOf(Type type) {
		if (type instanceof ArrayType) return "Array";
		if (type instanceof MapType) return "Map";
		if (type instanceof SetType) return "Set";
		// Seulement les intervalles CONCRETS (element != any). Le type abstrait
		// Interval (element any) se génère en `IntervalLeekValue` (base abstraite) qui ne porte
		// PAS intervalMin/Max/toArray/toSet/intersection/combine (retours int vs double divergents) :
		// y dispatcher une méthode produirait du Java non compilable. Receveur abstrait → pas de
		// méthode OO statique (le runtime/forme libre reste disponible).
		if (type instanceof IntervalType it && it.element() != Type.ANY) return "Interval";
		if (type == Type.STRING) return "String";
		if (type.isNumber()) return "Number";
		return null;
	}

	/**
	 * Resolves `receiver.name(params...)` as the built-in method `name` on the
	 * receiver's type, treating the receiver as the implicit first argument (so
	 * `array.sort()` == `sort(array)`). Picks the best overload (generic inference
	 * included), sets {@code type}/{@code callable_versions}, and returns true on
	 * success. Used for the OO standard library (version 5).
	 */
	private boolean resolveBuiltinMethod(WordCompiler compiler, Token token, Type receiverType, LeekFunctions method) throws LeekCompilerException {
		// Une fonction réellement retirée du langage (`subArray`, `assocSort`, `keySort`,
		// `removeKey`, `randFloat`... capées en v3) ne doit pas revenir par la porte de
		// derrière en forme méthode. Le cap `maxVersion = 4` posé par la migration OO v5,
		// lui, ne concerne QUE la forme libre : `s.length()` / `a.arrayMap(f)` doivent rester
		// résolubles, la forme méthode étant précisément le remplacement annoncé.
		//
		// On émet l'erreur ici plutôt que de renvoyer false : une méthode non résolue sur un
		// type natif retombe sur un no-op silencieux, et le joueur qui migre n'aurait aucun
		// signal. Même diagnostic que la forme libre et la forme namespace.
		if (method.isRemovedIn(compiler.getVersion())) {
			var replacement = method.getReplacement(compiler.getVersion());
			if (replacement != null) {
				compiler.addError(new AnalyzeError(token, AnalyzeErrorLevel.ERROR, Error.REMOVED_FUNCTION_REPLACEMENT, new String[] {
					String.valueOf(method.getMaxVersion()),
					String.valueOf(compiler.getVersion()),
					replacement
				}));
			} else {
				compiler.addError(new AnalyzeError(token, AnalyzeErrorLevel.ERROR, Error.REMOVED_FUNCTION, new String[] {
					String.valueOf(method.getMaxVersion()),
					String.valueOf(compiler.getVersion())
				}));
			}
			return false;
		}

		int arity = mParameters.size() + 1; // + le receveur
		var argTypes = new ArrayList<Type>(arity);
		argTypes.add(receiverType);
		for (var p : mParameters) argTypes.add(p.getType());

		CallableVersion best = null;
		int bestDistance = Integer.MAX_VALUE;
		Type bestReturn = Type.VOID;
		boolean bestUnsafe = false;
		for (var version : method.getVersions()) {
			if (version.arguments.length != arity) continue;
			Map<TypeVariable, Type> bindings = null;
			if (version.isGeneric()) {
				bindings = new HashMap<>();
				if (LanguageFeature.GENERICS.enabledIn(compiler.getVersion())) {
					for (int i = 0; i < arity; ++i) inferTypeVariables(version.arguments[i], argTypes.get(i), bindings);
				}
				var vars = new java.util.HashSet<TypeVariable>();
				for (var arg : version.arguments) CallableVersion.collectTypeVariables(arg, vars);
				CallableVersion.collectTypeVariables(version.return_type, vars);
				for (var v : vars) bindings.putIfAbsent(v, Type.ANY);
			}
			int distance = 0;
			boolean unsafe = false;
			for (int i = 0; i < arity; ++i) {
				var f_type = bindings != null ? version.arguments[i].substitute(bindings) : version.arguments[i];
				var cast = f_type.accepts(argTypes.get(i));
				if (cast != CastType.EQUALS) unsafe = true;
				distance += castDistance(cast);
			}
			if (distance > 1000) distance = 1000;
			if (distance < bestDistance) {
				bestDistance = distance;
				best = version;
				bestReturn = bindings != null ? version.return_type.substitute(bindings) : version.return_type;
				bestUnsafe = unsafe;
			}
		}
		if (best == null) return false;
		this.system_function = method;
		this.is_builtin_method = true;
		this.unsafe = bestUnsafe;
		this.callable_versions = new ArrayList<>();
		this.callable_versions.add(best);
		this.functionType = best.getType();
		var narrowerVersion = narrowerVersionOfNumberUnion(method.getVersions(), best, argTypes);
		if (narrowerVersion != null) {
			this.callable_versions.add(narrowerVersion);
			bestReturn = Type.compound(bestReturn, narrowerVersion.return_type);
		}
		this.type = bestReturn;
		return true;
	}

	/**
	 * Type d'élément (ou de clé) du conteneur receveur dans lequel l'argument n°`parameter` de cet
	 * appel système est inséré (`a.push(x)`, `m.put(k, v)`, `s.put(x)`…), null s'il n'y est pas
	 * inséré : JavaWriter.writeElement y refuse null en v5. Le receveur est l'objet d'une
	 * méthode, sinon le premier argument.
	 */
	private Type insertedElementType(int parameter) {
		int argument = parameter + (is_builtin_method ? 1 : 0);
		if (argument == 0) return null;
		var receiver = is_builtin_method ? ((LeekObjectAccess) mExpression).getObject().getType() : mParameters.get(0).getType();
		// Nom Java : celui de la fonction quelle que soit la forme appelée (`m.put` → mapPut)
		switch (system_function.getDeclaredJavaName()) {
			case "push", "unshift", "insert", "fill":
				return argument == 1 && receiver instanceof ArrayType at ? at.element() : null;
			case "setPut":
				return argument == 1 && receiver instanceof SetType st ? st.element() : null;
			case "mapPut":
				if (!(receiver instanceof MapType mt)) return null;
				return argument == 1 ? mt.key() : argument == 2 ? mt.element() : null;
			case "mapReplace":
				return argument == 2 && receiver instanceof MapType mt ? mt.element() : null;
			case "mapFill":
				return argument == 1 && receiver instanceof MapType mt ? mt.element() : null;
			default:
				return null;
		}
	}

	/** L'argument n°`parameter`, d'élément `elementType` (cf insertedElementType), devient-il un réel (cf JavaWriter.arrayIntToReal) ? */
	private boolean insertsReal(MainLeekBlock mainblock, int parameter, Type elementType, Expression value) {
		if (elementType == null || !JavaWriter.arrayIntToReal(mainblock.getVersion(), elementType, value)) return false;
		// Un tableau seulement (push, unshift, insert, fill), pas une map ni un ensemble
		var receiver = is_builtin_method ? ((LeekObjectAccess) mExpression).getObject().getType() : mParameters.get(0).getType();
		return receiver instanceof ArrayType;
	}

	/** Collects every {@link TypeVariable} occurring in a (possibly nested) type. */

	@Override
	public Location getLocation() {
		if (mExpression == null) {
			if (closingParenthesis == null) {
				return openParenthesis.getLocation();
			}
			return new Location(openParenthesis.getLocation(), closingParenthesis.getLocation());
		}
		return new Location(mExpression.getLocation(), closingParenthesis.getLocation());
	}
}
