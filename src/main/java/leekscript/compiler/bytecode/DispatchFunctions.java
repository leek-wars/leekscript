package leekscript.compiler.bytecode;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;

import leekscript.AILog;
import leekscript.compiler.StandardDispatch;
import leekscript.compiler.UserDispatch;
import leekscript.runner.values.ClassLeekValue;

/**
 * Les méthodes d'aiguillage des appels de méthode de bibliothèque sur un receveur non typé
 * (JavaWriter.writeDispatchFunctions, cf {@link StandardDispatch}) :
 * `dispatch_<m>_<n>(Object r, ClassLeekValue c, Object a0, …)`.
 */
public final class DispatchFunctions {

	private DispatchFunctions() {}

	/** Les paramètres de la méthode : le receveur, la classe appelante, puis les arguments. */
	static List<Class<?>> parameters(StandardDispatch.Dispatch dispatch) {
		var parameters = new ArrayList<Class<?>>();
		parameters.add(Object.class);
		parameters.add(ClassLeekValue.class);
		for (int i = 0; i < dispatch.arity(); i++) parameters.add(Object.class);
		return parameters;
	}

	public static void write(ClassBuilder clb, BytecodeWriter writer) {
		for (var dispatch : writer.getDispatchFunctions()) {
			var parameters = parameters(dispatch);
			var params = new ClassDesc[parameters.size()];
			for (int i = 0; i < params.length; i++) params[i] = JTypes.desc(parameters.get(i));

			clb.withMethodBody(dispatch.methodName(), MethodTypeDesc.of(JTypes.desc(Object.class), params), ClassFile.ACC_PRIVATE, cb -> {
				writer.begin(cb, 1 + params.length, Object.class);
				var r = new JExpr.Read(new BytecodeWriter.LocalVar(1, Object.class, "r"));
				var c = new JExpr.Read(new BytecodeWriter.LocalVar(2, ClassLeekValue.class, "c"));
				var a = new ArrayList<JExpr>();
				for (int i = 0; i < dispatch.arity(); i++) a.add(new JExpr.Read(new BytecodeWriter.LocalVar(3 + i, Object.class, "a" + i)));

				// Classes de l'utilisateur d'abord (cf JavaWriter.writeDispatchFunctions)
				for (var branch : dispatch.user()) {
					var type = writer.typeNamed(branch.owner().getJavaTypeName());
					JExpr condition = new JExpr.InstanceOf(r, type);
					var checks = UserDispatch.bytecodeChecks(writer, branch.params(), a);
					if (checks != null) condition = new JExpr.Binary("&&", condition, checks);
					var next = writer.newLabel();
					writer.jump(condition, false, next);
					tryCall(writer, new JExpr.Call(new JExpr.Cast(type, r), "u_" + branch.name(), UserDispatch.bytecodeArguments(writer, branch.params(), a)), branch.returnType().equals("void"));
					writer.bind(next);
				}

				for (var branch : dispatch.branches()) {
					// if (r instanceof R && a0 instanceof C0 …) { ops(n); try { return <appel>; } catch (RuntimeException e) { addSystemLog(ERROR, e); return null; } }
					JExpr condition = new JExpr.InstanceOf(r, branch.receiver());
					for (int i = 0; i < dispatch.arity(); i++) {
						if (branch.checks()[i] != null) condition = new JExpr.Binary("&&", condition, new JExpr.InstanceOf(a.get(i), branch.checks()[i]));
					}
					var next = writer.newLabel();
					writer.jump(condition, false, next);
					writer.emitStatement(JExpr.call("ops", JExpr.of(branch.operations())));

					var method = branch.method();
					var types = method.getParameterTypes();
					var args = new ArrayList<JExpr>();
					args.add(writer.aiThis());
					int p = 1;
					if (branch.receiverArgument()) args.add(argument(r, branch.receiver(), types[p++]));
					for (int i = 0; i < dispatch.arity(); i++) args.add(argument(a.get(i), branch.checks()[i], types[p++]));
					JExpr call = branch.isStatic()
						? new JExpr.StaticCall(branch.owner(), method.getName(), args)
						: new JExpr.Call(new JExpr.Cast(branch.receiver(), r), method.getName(), args);

					tryCall(writer, call, method.getReturnType() == void.class);
					writer.bind(next);
				}

				var fallback = new ArrayList<JExpr>(List.of(r, JExpr.of(dispatch.name()), JExpr.of("u_" + dispatch.name()), c));
				fallback.addAll(a);
				writer.emitReturn(new JExpr.Call(null, "callObjectAccess", fallback), Object.class);
			});
		}
	}

	/** Les méthodes d'aiguillage des fonctions surchargées (JavaWriter.writeOverloadFunctions, cf OverloadDispatch). */
	public static void writeOverloads(ClassBuilder clb, BytecodeWriter writer) {
		for (var dispatch : writer.getOverloadFunctions()) {
			var parameters = dispatch.parameters();
			var params = new ClassDesc[parameters.size()];
			for (int i = 0; i < params.length; i++) params[i] = JTypes.desc(parameters.get(i));
			var returnClass = writer.primitiveClass(dispatch.returnType());
			clb.withMethodBody(dispatch.methodName(), MethodTypeDesc.of(JTypes.desc(returnClass), params), ClassFile.ACC_PRIVATE, cb -> {
				writer.begin(cb, 1 + params.length, returnClass);
				var a = new ArrayList<JExpr>();
				for (int i = 0; i < params.length; i++) a.add(new JExpr.Read(new BytecodeWriter.LocalVar(1 + i, Object.class, "a" + i)));
				dispatch.writeBytecode(writer, a);
			});
		}
	}

	/** `try { return <call>; } catch (RuntimeException e) { addSystemLog(ERROR, e); return null; }` (un appel void rend null). */
	private static void tryCall(BytecodeWriter writer, JExpr call, boolean isVoid) {
		writer.tryCatchRuntime(() -> {
			if (isVoid) {
				writer.emitStatement(call);
				writer.emitReturn(JExpr.nul(), Object.class);
			} else {
				writer.emitReturn(call, Object.class);
			}
		}, e -> {
			writer.emitStatement(JExpr.call("addSystemLog", JExpr.of(AILog.ERROR), new JExpr.Read(e)));
			writer.emitReturn(JExpr.nul(), Object.class);
		});
	}

	/**
	 * Les méthodes de lecture d'un champ sur un receveur non typé (JavaWriter.writeFieldFunctions) :
	 * `getField_<x>(Object r, ClassLeekValue c)`.
	 */
	public static void writeFields(ClassBuilder clb, BytecodeWriter writer) {
		for (var entry : writer.getFieldFunctions().entrySet()) {
			var params = new ClassDesc[] { JTypes.desc(Object.class), JTypes.desc(ClassLeekValue.class) };
			clb.withMethodBody(UserDispatch.fieldMethodName(entry.getKey()), MethodTypeDesc.of(JTypes.desc(Object.class), params), ClassFile.ACC_PRIVATE, cb -> {
				writer.begin(cb, 3, Object.class);
				var r = new JExpr.Read(new BytecodeWriter.LocalVar(1, Object.class, "r"));
				var c = new JExpr.Read(new BytecodeWriter.LocalVar(2, ClassLeekValue.class, "c"));
				for (var branch : entry.getValue()) {
					var type = writer.typeNamed(branch.owner().getJavaTypeName());
					var next = writer.newLabel();
					writer.jump(new JExpr.InstanceOf(r, type), false, next);
					writer.emitReturn(new JExpr.Read(writer.member(new JExpr.Cast(type, r), branch.name())), Object.class);
					writer.bind(next);
				}
				writer.emitReturn(JExpr.call("getField", r, JExpr.of(entry.getKey()), c), Object.class);
			});
		}
	}

	/** Un argument de classe `value` vers un paramètre `param`, casté comme Method.invoke le convertit. */
	private static JExpr argument(JExpr v, Class<?> value, Class<?> param) {
		var code = v;
		for (var cast : StandardDispatch.casts(value, param)) code = new JExpr.Cast(cast, code);
		return code;
	}
}
