package leekscript.compiler;

import java.util.Set;

import leekscript.common.Error;
import leekscript.compiler.AnalyzeError.AnalyzeErrorLevel;
import leekscript.compiler.bloc.AbstractLeekBlock;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.Expression;
import leekscript.compiler.expression.LeekArrayAccess;
import leekscript.compiler.expression.LeekExpression;
import leekscript.compiler.expression.LeekObjectAccess;
import leekscript.compiler.expression.LeekParenthesis;
import leekscript.compiler.expression.LeekVariable;
import leekscript.compiler.expression.LeekVariable.VariableType;
import leekscript.compiler.expression.Operators;
import leekscript.runner.LeekFunctions;

/**
 * Static purity analysis for the {@code @pure} annotation. A function annotated
 * {@code @pure} is expected to be free of observable side effects; this checker
 * detects the side effects that can be determined statically and emits an
 * {@link Error#ANNOTATION_NOT_PURE} warning otherwise.
 *
 * The checks are performed during the normal {@code analyze()} traversal: each
 * relevant node asks {@link WordCompiler#getCurrentPureFunction()} whether it is
 * inside a {@code @pure} function and, if so, reports any side effect it
 * introduces. A function is considered impure when its body, directly:
 * <ul>
 *   <li>assigns to / increments a variable that lives outside the function:
 *       a global, an object field, a static field, {@code this}, or a variable
 *       captured from an enclosing scope, or writes into the value of a parameter
 *       (the caller's array, map or object); assigning the
 *       function's own locals and parameters is pure;</li>
 *   <li>calls a built-in function that performs I/O, an action declared impure by
 *       the host, or a mutator applied to such outside state
 *       (see {@link #IO_FUNCTIONS} and {@link #MUTATING_FUNCTIONS});</li>
 *   <li>calls another user function that is not itself {@code @pure}.</li>
 * </ul>
 * Side effects hidden behind dynamic/method calls or aliasing are not detected,
 * so the check is intentionally conservative (it may miss impurities but does not
 * flag pure code).
 */
public class PurityChecker {

	// Standard-library builtins with an observable effect whatever their arguments: I/O.
	private static final Set<String> IO_FUNCTIONS = Set.of("debug", "debugW", "debugE", "debugC");

	// Standard-library builtins that mutate their first argument (the receiver of the v5
	// method form) in place. Listed here because the standard library registers them without
	// purity metadata (return type is not a reliable signal: pop/setPut mutate but return a
	// value). The call is a side effect only when that container is visible outside the
	// function, like an assignment `a[i] = x`. Extra functions provided by a host (e.g. the
	// Leek Wars generator's actions) declare themselves impure via setImpure() instead.
	private static final Set<String> MUTATING_FUNCTIONS = Set.of(
		// Array mutators
		"push", "pushAll", "pop", "shift", "unshift", "insert",
		"remove", "removeElement", "removeKey", "fill", "sort",
		"shuffle", "reverse", "arrayClear", "arrayRemoveAll",
		"assocSort", "assocReverse", "keySort",
		// Map mutators
		"mapClear", "mapPut", "mapPutAll", "mapRemove", "mapRemoveAll",
		"mapReplace", "mapReplaceAll", "mapFill",
		// Set mutators
		"setPut", "setPutAll", "setRemove", "setClear"
	);

	/**
	 * Whether calling the builtin {@code function}, whose first argument (or receiver) is
	 * {@code target}, is a side effect for {@code currentFunction}. A method form or a version
	 * variant is judged by its declared function ({@code a.clear()} is arrayClear).
	 */
	public static boolean isImpureSystemCall(LeekFunctions function, Expression target, AbstractLeekBlock currentFunction) {
		var declared = function.getDeclared();
		if (!declared.isPure() || IO_FUNCTIONS.contains(declared.getName())) return true;
		if (!MUTATING_FUNCTIONS.contains(declared.getName())) return false;
		var root = rootVariable(target);
		return root != null && externalMutation(root, true, currentFunction) != null;
	}

	/**
	 * If an assignment or increment whose target is {@code target} mutates state
	 * visible outside {@code currentFunction}, returns the name of the mutated
	 * symbol; otherwise returns null.
	 */
	public static String externalMutation(Expression target, AbstractLeekBlock currentFunction) {
		var root = rootVariable(target);
		if (root == null) return null;
		// `x = …` replaces the variable; `x[i] = …`, `x.f = …` write into the value it holds
		return externalMutation(root, !(unwrap(target) instanceof LeekVariable), currentFunction);
	}

	private static String externalMutation(LeekVariable root, boolean throughValue, AbstractLeekBlock currentFunction) {
		switch (root.getVariableType()) {
			case GLOBAL:
			case FIELD:
			case STATIC_FIELD:
			case THIS:
				return root.getName();
			case LOCAL:
			case ARGUMENT:
			case ITERATOR:
				// Impure if captured from an enclosing scope
				var declaration = root.getDeclaration();
				if (declaration != null && declaration.getFunction() != currentFunction) {
					return root.getName();
				}
				// An array, map or object argument is the caller's value, not a copy
				if (root.getVariableType() == VariableType.ARGUMENT && throughValue) {
					return root.getName();
				}
				return null;
			default:
				return null;
		}
	}

	private static Expression unwrap(Expression e) {
		while (true) {
			if (e instanceof LeekParenthesis p) { e = p.getExpression(); continue; }
			if (e instanceof LeekExpression x && x.getOperator() == Operators.NON_NULL_ASSERTION) { e = x.getExpression2(); continue; }
			return e;
		}
	}

	/**
	 * Walks an l-value down to the variable whose state it ultimately mutates:
	 * {@code arr[i]} → {@code arr}, {@code obj.field} → {@code obj}, etc. Returns
	 * null when no underlying variable can be determined, e.g. a call result, which
	 * may be a fresh value.
	 */
	private static LeekVariable rootVariable(Expression e) {
		while (true) {
			if (e instanceof LeekVariable v) return v;
			if (e instanceof LeekParenthesis p) { e = p.getExpression(); continue; }
			if (e instanceof LeekArrayAccess a) { e = a.getTabular(); continue; }
			if (e instanceof LeekObjectAccess o) { e = o.getObject(); continue; }
			if (e instanceof LeekExpression x && x.getOperator() == Operators.NON_NULL_ASSERTION) { e = x.getExpression2(); continue; }
			return null;
		}
	}

	public static void reportNotPure(WordCompiler compiler, Location location, String detail) throws LeekCompilerException {
		compiler.addError(new AnalyzeError(location, AnalyzeErrorLevel.WARNING, Error.ANNOTATION_NOT_PURE, new String[] { detail }));
	}
}
