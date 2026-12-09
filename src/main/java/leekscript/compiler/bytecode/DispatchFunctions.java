package leekscript.compiler.bytecode;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;

import leekscript.AILog;
import leekscript.compiler.StandardDispatch;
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

					var start = writer.newLabel();
					var end = writer.newLabel();
					var handler = writer.newLabel();
					writer.bind(start);
					if (method.getReturnType() == void.class) {
						writer.emitStatement(call);
						writer.emitReturn(JExpr.nul(), Object.class);
					} else {
						writer.emitReturn(call, Object.class);
					}
					writer.bind(end);
					writer.bind(handler);
					var e = writer.declare(new Object(), RuntimeException.class, "e");
					cb.astore(e.slot());
					writer.emitStatement(JExpr.call("addSystemLog", JExpr.of(AILog.ERROR), new JExpr.Read(e)));
					writer.emitReturn(JExpr.nul(), Object.class);
					cb.exceptionCatch(start, end, handler, JTypes.desc(RuntimeException.class));
					writer.bind(next);
				}

				var fallback = new ArrayList<JExpr>(List.of(r, JExpr.of(dispatch.name()), JExpr.of("u_" + dispatch.name()), c));
				fallback.addAll(a);
				writer.emitReturn(new JExpr.Call(null, "callObjectAccess", fallback), Object.class);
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
