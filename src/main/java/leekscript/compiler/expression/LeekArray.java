package leekscript.compiler.expression;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.stream.Collectors;

import leekscript.common.LanguageFeature;
import leekscript.common.Type;
import leekscript.compiler.Hover;
import leekscript.compiler.Token;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.Location;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;
import leekscript.common.ArrayType;
import leekscript.runner.values.ArrayLeekValue;
import leekscript.runner.values.BooleanArrayLeekValue;
import leekscript.runner.values.LongArrayLeekValue;
import leekscript.runner.values.RealArrayLeekValue;
import java.util.List;

public class LeekArray extends Expression {

	private final ArrayList<Expression> mValues = new ArrayList<Expression>();
	private Token openingBracket;
	private Token closingBracket;

	public Type type = Type.ARRAY;

	/** Type de tableau vers lequel le littéral est converti (cf setTarget), null sinon. */
	private Type target;

	public LeekArray(Token openingBracket) {
		this.openingBracket = openingBracket;
	}

	public void addValue(Expression param) {
		mValues.add(param);
	}

	public boolean isEmpty() {
		return mValues.isEmpty();
	}

	public List<Expression> getValues() {
		return mValues;
	}

	public void setClosingBracket(Token closingBracket) {
		this.closingBracket = closingBracket;
		closingBracket.setExpression(this);
		openingBracket.setExpression(this);
	}

	@Override
	public int getNature() {
		return ARRAY;
	}

	@Override
	public Type getType() {
		return type;
	}

	@Override
	public String toString() {
		return mValues.stream().map(value -> value.toString()).collect(Collectors.joining(", ", "[", "]"));
	}

	@Override
	public boolean validExpression(WordCompiler compiler, MainLeekBlock mainblock) throws LeekExpressionException {
		for (Expression parameter : mValues) {
			parameter.validExpression(compiler, mainblock);
		}
		return true;
	}

	@Override
	public void preAnalyze(WordCompiler compiler) throws LeekCompilerException {
		for (var value : mValues) {
			value.preAnalyze(compiler);
		}
	}

	@Override
	public void analyze(WordCompiler compiler) throws LeekCompilerException {
		operations = 0;

		var types = new HashSet<Type>();
		for (var value : mValues) {
			value.analyze(compiler);
			operations += 2 + value.getOperations();
			types.add(value.getType());
		}

		this.type = Type.array(types.size() == 0 ? Type.VOID : Type.compound(types));
	}

	/**
	 * Le littéral est écrit pour être converti vers `arrayType` (déclaration, affectation, argument
	 * typés : cf JavaWriter.compileConvert). En v5, ses entiers rangés dans un `Array<real>` y
	 * deviennent des réels, comme `real r = 3` ; en strict, il peut naître primitif (cf primitiveClass).
	 */
	public void setTarget(Type arrayType) {
		this.target = arrayType.assertNotNull() instanceof ArrayType ? arrayType.assertNotNull() : null;
		// Un littéral imbriqué (`Array<Array<real>> m = [[1, 2]]`) vise l'élément
		if (target != null) {
			for (var value : mValues) JavaWriter.setLiteralTarget(value, element());
		}
	}

	/** Le type d'élément rangé : celui de la cible s'il y en a une, sinon celui du littéral. */
	private Type element() {
		return ((ArrayType) (target != null ? target : type)).element();
	}

	/**
	 * cf LanguageFeature.PRIMITIVE_ARRAYS : l'élément (integer, real ou boolean) du tableau primitif où ranger le littéral (cf
	 * PrimitiveArrayLeekValue), quand chaque valeur s'écrit en primitif de ce genre (cf
	 * JavaWriter.storesPrimitive) ; null sinon, et le littéral est un ArrayLeekValue. Strict ou non : le
	 * tableau primitif se replie de lui-même dès qu'une valeur d'un autre genre y entre. En non strict,
	 * seulement vers une destination typée (cf setTarget) : ailleurs ses cases seraient lues par le code
	 * générique, qui emballerait chaque valeur lue.
	 */
	private Type primitiveElement(MainLeekBlock mainblock) {
		if (!LanguageFeature.PRIMITIVE_ARRAYS.enabledIn(mainblock.getVersion()) || !(type instanceof ArrayType)) return null;
		if (!mainblock.isStrict() && target == null) return null;
		var element = element();
		if (primitiveClass(element) == null) return null;
		for (var value : mValues) {
			if (!JavaWriter.storesPrimitive(mainblock.getVersion(), element, value)) return null;
			// `t[i](x)` y serait écrit tel quel, un Object (seul l'entier vers real est converti)
			if (LeekFunctionCall.callsArrayElement(value) && !toReal(mainblock, value)) return null;
		}
		return element;
	}

	/** La classe du tableau primitif d'élément `element`, ou null. */
	public static Class<?> primitiveClass(Type element) {
		if (element == Type.INT) return LongArrayLeekValue.class;
		if (element == Type.REAL) return RealArrayLeekValue.class;
		if (element == Type.BOOL) return BooleanArrayLeekValue.class;
		return null;
	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		var element = primitiveElement(mainblock);
		var arrayClass = element != null ? primitiveClass(element).getSimpleName() : "ArrayLeekValue";
		writer.addCode("new " + arrayClass + "(" + writer.getAIThis());
		if (!mValues.isEmpty()) {
			writer.addCode(", new " + (element != null ? element.getJavaPrimitiveName(mainblock.getVersion()) : "Object") + "[] { ");
			for (int i = 0; i < mValues.size(); i++) {
				if (i != 0) writer.addCode(", ");
				var value = mValues.get(i);
				if (toReal(mainblock, value)) writer.compileConvert(mainblock, 0, value, Type.REAL, false);
				else value.writeJavaCode(mainblock, writer, false);
			}
			writer.addCode(" }");
		}
		writer.addCode(")");
	}

	@Override
	public JExpr toBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		var values = mValues.stream().map(value -> toReal(mainblock, value) ? writer.compileConvert(mainblock, 0, value, Type.REAL) : writer.expr(mainblock, value)).toList();
		var element = primitiveElement(mainblock);
		Class<?> arrayClass = element != null ? primitiveClass(element) : ArrayLeekValue.class;
		if (mValues.isEmpty()) return new JExpr.New(arrayClass, List.of(writer.aiThis()));
		return new JExpr.New(arrayClass, List.of(writer.aiThis(), new JExpr.NewArray(element != null ? writer.primitiveClass(element) : Object.class, values)));
	}

	/** cf JavaWriter.arrayIntToReal. */
	private boolean toReal(MainLeekBlock mainblock, Expression value) {
		return JavaWriter.arrayIntToReal(mainblock.getVersion(), element(), value);
	}

	@Override
	public Location getLocation() {
		return new Location(openingBracket.getLocation(), closingBracket.getLocation());
	}

	@Override
	public Hover hover(Token token) {
		var hover = new Hover(getType(), getLocation(), toString());
		hover.setSize(mValues.size());
		return hover;
	}
}
