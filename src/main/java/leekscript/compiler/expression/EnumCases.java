package leekscript.compiler.expression;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import leekscript.common.Error;
import leekscript.common.Type;
import leekscript.compiler.AnalyzeError;
import leekscript.compiler.AnalyzeError.AnalyzeErrorLevel;
import leekscript.compiler.Location;
import leekscript.compiler.Token;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.expression.LeekVariable.VariableType;
import leekscript.compiler.instruction.ClassDeclarationInstruction;

/** Enums (v5) à l'analyse : API, mélange avec le type de base, exhaustivité d'un `match` ou d'un `switch`. */
public final class EnumCases {

	private EnumCases() {}

	/** Les fonctions de l'API d'une enum : sur une valeur (`c.name()`) ou sur l'enum (`Color.values()`). */
	public enum Api {
		NAME("name", true, 0, "enumNameOf"),
		VALUE("value", true, 0, null), // la valeur elle-même, dans son type de base
		ORDINAL("ordinal", true, 0, "enumOrdinalOf"),
		VALUES("values", false, 0, "enumValues"),
		FROM_VALUE("fromValue", false, 1, "enumFromValue"),
		FROM_NAME("fromName", false, 1, "enumFromName"),
		NAME_OF("nameOf", false, 1, "enumNameOf");

		public final String name;
		/** Sur une valeur (`c.name()`), sinon sur l'enum (`Color.values()`). */
		public final boolean onValue;
		public final int arity;
		/** La méthode de ClassLeekValue qui la sert ; null pour `value()`. */
		public final String runtimeMethod;

		Api(String name, boolean onValue, int arity, String runtimeMethod) {
			this.name = name;
			this.onValue = onValue;
			this.arity = arity;
			this.runtimeMethod = runtimeMethod;
		}

		/** Le type rendu, pour une enum de valeurs `valueType` (integer ou string). */
		public Type returnType(Type valueType) {
			return switch (this) {
				case NAME -> Type.STRING;
				case VALUE -> valueType;
				case ORDINAL -> Type.INT;
				case VALUES -> Type.array(valueType);
				case NAME_OF -> Type.STRING_OR_NULL;
				case FROM_VALUE, FROM_NAME -> Type.compound(valueType, Type.NULL);
			};
		}

		/** Rend-elle une constante de l'enum (son nom se garde), et non une valeur de son type de base ? */
		public boolean returnsConstant() {
			return this == FROM_VALUE || this == FROM_NAME;
		}
	}

	/** Un appel d'une fonction de l'API : `receiver` est la valeur de `c.name()`, null pour `Color.values()`. */
	public record ApiCall(Api api, ClassDeclarationInstruction enumClass, Expression receiver) {}

	/**
	 * L'appel de l'API que désigne `object.field(…)`, null si ce n'en est pas un. Une méthode
	 * déclarée du même nom (d'instance ou statique) passe devant.
	 */
	public static ApiCall resolve(Expression object, String field) {
		var valueEnum = object instanceof LeekEnumReceiver ? null : object.getEnum();
		if (valueEnum != null) {
			if (valueEnum.getMethod(field) != null) return null;
			for (var api : Api.values()) if (api.onValue && api.name.equals(field)) return new ApiCall(api, valueEnum, object);
			return null;
		}
		if (!(object instanceof LeekVariable variable) || variable.getVariableType() != VariableType.CLASS) return null;
		var enumClass = variable.getClassDeclaration();
		if (!enumClass.isEnum() || enumClass.getStaticMethod(field) != null) return null;
		for (var api : Api.values()) if (!api.onValue && api.name.equals(field)) return new ApiCall(api, enumClass, null);
		return null;
	}

	/** L'enum commune à deux valeurs (`a ?? b`, `c ? a : b`), null s'ils n'en partagent pas. */
	public static ClassDeclarationInstruction common(Expression a, Expression b) {
		if (a == null || b == null) return null;
		var e = a.getEnum();
		return e != null && e == b.getEnum() ? e : null;
	}

	/**
	 * Mélange d'une enum avec son type de base ou une autre enum, à l'affectation de `value` à une
	 * cible d'enum `target` (null : aucune) et de type écrit `typed` : `Color c = 0`, `Color c = Size.S`,
	 * `integer i = Color.RED`. Avertissement, erreur en mode strict. Rien vers une cible sans type écrit.
	 */
	public static void checkMix(WordCompiler compiler, Location at, ClassDeclarationInstruction target, Type targetType, boolean typed, Expression value) throws leekscript.compiler.exceptions.LeekCompilerException {
		if (value == null || !typed) return;
		var source = value.getEnum();
		String expected = null, given = null;
		if (target != null) {
			if (source == target) return;
			if (source != null) {
				expected = target.getName();
				given = source.getName();
			} else if (value.getType() == target.getEnumValueType()) {
				expected = target.getName();
				given = value.getType().toString();
			}
		} else if (source != null && targetType == source.getEnumValueType()) {
			expected = targetType.toString();
			given = source.getName();
		}
		if (expected != null) mismatch(compiler, at, expected, given);
	}

	/** Avertissement, erreur en mode strict. */
	private static void mismatch(WordCompiler compiler, Location at, String expected, String given) throws leekscript.compiler.exceptions.LeekCompilerException {
		var level = compiler.getMainBlock().isStrict() ? AnalyzeErrorLevel.ERROR : AnalyzeErrorLevel.WARNING;
		compiler.addError(new AnalyzeError(at, level, Error.ENUM_TYPE_MISMATCH, new String[] { expected, given }));
	}

	/** Le nom de la constante de `enumClass` qu'un motif désigne (`Color.RED`, ou `RED` dans l'enum), null sinon. */
	private static String constantOf(Expression pattern, ClassDeclarationInstruction enumClass) {
		var expr = pattern.trim();
		if (expr instanceof LeekObjectAccess access && access.getVariable() != null
				&& access.getVariable().getVariableType() == VariableType.STATIC_FIELD
				&& access.getVariable().getClassDeclaration() == enumClass) {
			return access.getField();
		}
		if (expr instanceof LeekVariable variable && variable.getVariableType() == VariableType.STATIC_FIELD && variable.getClassDeclaration() == enumClass) {
			return variable.getName();
		}
		return null;
	}

	/** Un calcul affecté à une variable typée par une enum (`c += 1`, `c++`) : sa valeur est un integer (ou une string). */
	public static void checkComputed(WordCompiler compiler, Location at, ClassDeclarationInstruction target) throws leekscript.compiler.exceptions.LeekCompilerException {
		if (target != null) mismatch(compiler, at, target.getName(), target.getEnumValueType().toString());
	}

	/**
	 * Avertit si le sujet, une valeur d'enum connue à la compilation, n'a pas un cas par constante.
	 * `patterns` : les valeurs de tous les cas d'un match ou d'un switch sans cas par défaut.
	 */
	public static void check(WordCompiler compiler, Token at, Expression subject, List<Expression> patterns) throws leekscript.compiler.exceptions.LeekCompilerException {
		var enumClass = subject.getEnum();
		if (enumClass == null) return;
		var covered = new HashSet<String>();
		for (var pattern : patterns) {
			var name = constantOf(pattern, enumClass);
			if (name != null) covered.add(name);
		}
		var missing = new ArrayList<String>();
		for (var constant : enumClass.getEnumConstants().keySet()) {
			if (!covered.contains(constant)) missing.add(constant);
		}
		if (!missing.isEmpty()) {
			compiler.addError(new AnalyzeError(at, AnalyzeErrorLevel.WARNING, Error.ENUM_NOT_EXHAUSTIVE, new String[] { enumClass.getName(), String.join(", ", missing) }));
		}
	}
}
