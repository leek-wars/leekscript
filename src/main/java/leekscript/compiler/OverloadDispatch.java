package leekscript.compiler;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

import leekscript.common.CompoundType;
import leekscript.common.Type;
import leekscript.common.Type.CastType;
import leekscript.compiler.bloc.FunctionBlock;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;

/**
 * Appel d'une fonction surchargée (v5) dont un argument est une union de nombres (`integer |
 * big_integer` d'un `\` sur un any, `integer | real`…) : la surcharge la plus proche dépend de la
 * valeur. L'appel passe par `ovl_…(Object a0, …)`, qui teste la classe de chaque argument union
 * et appelle la surcharge choisie pour cette combinaison de membres ; la dernière branche, sans
 * test, couvre la combinaison restante.
 *
 * Proche de {@link UserDispatch} et de {@link StandardDispatch}, mais le test porte sur le membre
 * de l'union que la valeur est, pas sur le type du paramètre. Une union qui contient null reste
 * choisie à la compilation, comme avant.
 */
public record OverloadDispatch(List<Branch> branches, Type returnType) {

	/** Une combinaison : le membre de chaque argument union (null pour un autre argument) et la surcharge appelée. */
	public record Branch(Type[] members, FunctionBlock target) {}

	/** Au-delà, l'appel garde la surcharge choisie à la compilation. */
	private static final int MAX_COMBINATIONS = 9;

	public int arity() {
		return branches.get(0).members().length;
	}

	/** `ovl_<arité>_<surcharge>_<membre par argument>_…` : un nom par aiguillage. */
	public String methodName() {
		var name = new StringBuilder("ovl_").append(arity());
		for (var branch : branches) {
			name.append('_').append(branch.target().getInternalName()).append('_');
			for (var member : branch.members()) name.append(member == null ? "x" : member == Type.INT ? "L" : member == Type.REAL ? "D" : "B");
		}
		return name.toString();
	}

	public List<Class<?>> parameters() {
		return Collections.nCopies(arity(), Object.class);
	}

	/**
	 * Les branches de l'appel d'arguments `types` : la surcharge que `best` choisit pour chaque
	 * combinaison de membres des unions de nombres (null : pas de surcharge unique). Null si c'est
	 * toujours `chosen`, si une combinaison n'a pas de surcharge unique, ou si une surcharge ne se
	 * remplit pas depuis un Object comme par l'appel direct (cf {@link #dispatchable}). Enum rendu,
	 * garde de type et retour générique sont lus sur la surcharge choisie à la compilation : pas
	 * d'aiguillage avec eux.
	 */
	public static List<Branch> branches(List<Type> types, FunctionBlock chosen, Function<List<Type>, FunctionBlock> best, int version) {
		int combinations = 1;
		for (var t : types) {
			if (t instanceof CompoundType ct && ct.isNumber()) combinations *= ct.getTypes().size();
		}
		if (combinations == 1 || combinations > MAX_COMBINATIONS) return null;
		int n = types.size();
		var members = new ArrayList<List<Type>>(n);
		for (var t : types) {
			if (t instanceof CompoundType ct && ct.isNumber()) {
				var list = new ArrayList<>(ct.getTypes());
				list.sort(Comparator.comparing(Type::toString));
				members.add(list);
			} else {
				members.add(null);
			}
		}
		var branches = new ArrayList<Branch>(combinations);
		var narrowed = new ArrayList<Type>(types);
		for (int c = 0; c < combinations; c++) {
			var combination = new Type[n];
			int rest = c;
			for (int i = 0; i < n; i++) {
				if (members.get(i) == null) continue;
				combination[i] = members.get(i).get(rest % members.get(i).size());
				rest /= members.get(i).size();
				narrowed.set(i, combination[i]);
			}
			var target = best.apply(narrowed);
			if (target == null) return null;
			if (target.getReturnEnum() != null || target.getTypeGuardParam() >= 0 || target.getType().returnType().containsTypeVariable()) return null;
			for (int i = 0; i < n; i++) {
				if (!dispatchable(target.getParametersDeclarations().get(i).getType(), types.get(i), combination[i] != null, version)) return null;
			}
			branches.add(new Branch(combination, target));
		}
		return branches.stream().allMatch(b -> b.target() == chosen) ? null : branches;
	}

	/**
	 * La méthode remplit-elle ce paramètre depuis l'Object de l'argument comme l'appel direct ? Un
	 * membre d'union vers un nombre ou un any ; hors union, un nombre non nullable vers un nombre qui
	 * l'accepte sans perte (longint, real, valueOf), un any, ou un même type déjà en Object.
	 */
	private static boolean dispatchable(Type parameter, Type argument, boolean union, int version) {
		if (parameter == Type.ANY) return true;
		if (union) return parameter.isNumber();
		if (parameter.isNumber() && argument.isNumber()) {
			var cast = parameter.accepts(argument);
			return cast == CastType.EQUALS || cast == CastType.UPCAST;
		}
		return !parameter.isNumber() && parameter.equals(argument) && parameter.getJavaPrimitiveName(version).equals("Object");
	}

	private static Type parameterType(Branch branch, int i) {
		return branch.target().getParametersDeclarations().get(i).getType();
	}

	// ---- Java ----

	public void writeJava(JavaWriter writer, int version) {
		writer.addCode("private " + returnType.getJavaPrimitiveName(version) + " " + methodName() + "(");
		for (int i = 0; i < arity(); i++) writer.addCode((i > 0 ? ", " : "") + "Object a" + i);
		writer.addLine(") throws LeekRunException {");
		for (int b = 0; b < branches.size(); b++) {
			var branch = branches.get(b);
			if (b < branches.size() - 1) {
				var checks = new ArrayList<String>();
				for (int i = 0; i < arity(); i++) {
					if (branch.members()[i] != null) checks.add("a" + i + " instanceof " + branch.members()[i].getJavaName(version));
				}
				writer.addCode("if (" + String.join(" && ", checks) + ") ");
			}
			var args = new ArrayList<String>();
			for (int i = 0; i < arity(); i++) args.add(javaArgument(writer, parameterType(branch, i), branch.members()[i], "a" + i, version));
			var call = writer.ref(branch.target().getModule()) + "f_" + branch.target().getInternalName() + "(" + String.join(", ", args) + ")";
			writer.addLine(returnType == Type.VOID ? "{ " + call + "; return; }" : "return " + call + ";");
		}
		writer.addLine("}");
		writer.addLine();
	}

	/** L'argument `a` vers le paramètre : tel quel, déballé (le test a vu ce membre), sinon converti. */
	private static String javaArgument(JavaWriter writer, Type parameter, Type member, String a, int version) {
		if (!parameter.isNumber()) return a;
		if (member == parameter) return "((" + parameter.getJavaName(version) + ") " + a + ")";
		return writer.callConversionPrefix(parameter) + a + ")";
	}

	// ---- Bytecode ----

	public void writeBytecode(BytecodeWriter writer, List<JExpr> a) {
		var returnClass = writer.primitiveClass(returnType);
		for (int b = 0; b < branches.size(); b++) {
			var branch = branches.get(b);
			var next = b < branches.size() - 1 ? writer.newLabel() : null;
			if (next != null) {
				JExpr condition = null;
				for (int i = 0; i < arity(); i++) {
					if (branch.members()[i] == null) continue;
					JExpr check = new JExpr.InstanceOf(a.get(i), writer.javaClass(branch.members()[i]));
					condition = condition == null ? check : new JExpr.Binary("&&", condition, check);
				}
				writer.jump(condition, false, next);
			}
			var target = branch.target();
			var args = new ArrayList<JExpr>();
			for (int i = 0; i < arity(); i++) args.add(bytecodeArgument(writer, parameterType(branch, i), branch.members()[i], a.get(i)));
			JExpr call = writer.self(target.getModule(), "f_" + target.getInternalName(), target.bytecodeParameters(writer, arity()),
				writer.primitiveClass(target.getType().returnType()), args);
			if (returnType == Type.VOID) {
				writer.emitStatement(call);
				writer.emitReturn(null, void.class);
			} else {
				writer.emitReturn(call, returnClass);
			}
			if (next != null) writer.bind(next);
		}
	}

	private static JExpr bytecodeArgument(BytecodeWriter writer, Type parameter, Type member, JExpr a) {
		if (!parameter.isNumber()) return a;
		if (member == parameter) return new JExpr.Cast(writer.primitiveClass(parameter), a);
		return writer.callConversion(parameter, a);
	}
}
