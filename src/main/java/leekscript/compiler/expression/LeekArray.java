package leekscript.compiler.expression;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.stream.Collectors;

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

	private boolean strict;
	private int version;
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
		this.strict = compiler.getMainBlock().isStrict();
		this.version = compiler.getMainBlock().getVersion();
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
			for (var value : mValues) {
				if (value.trim() instanceof LeekArray array) array.setTarget(element());
			}
		}
	}

	/** Le type d'élément rangé : celui de la cible s'il y en a une, sinon celui du littéral. */
	private Type element() {
		return ((ArrayType) (target != null ? target : type)).element();
	}

	/** v5 : un entier (au Java primitif) rangé dans un `Array<real>` devient un réel. */
	private boolean toReal(Expression value) {
		return version >= 5 && element() == Type.REAL && value.getType() == Type.INT && JavaWriter.writesPrimitive(value);
	}

	/**
	 * v5 strict : la classe du tableau primitif où ranger le littéral (cf PrimitiveArrayLeekValue),
	 * quand son élément est integer, real ou boolean et que chaque valeur s'écrit en primitif de ce
	 * genre (un entier vers real compris) ; null sinon, et le littéral est un ArrayLeekValue.
	 */
	private Class<?> primitiveClass() {
		if (!strict || version < 5 || !(type instanceof ArrayType)) return null;
		var element = element();
		for (var value : mValues) {
			if (!JavaWriter.writesPrimitive(value) || value.getType() != element && !toReal(value)) return null;
		}
		return primitiveClass(element);
	}

	/** La classe du tableau primitif d'élément `element`, ou null. */
	public static Class<?> primitiveClass(Type element) {
		if (element == Type.INT) return LongArrayLeekValue.class;
		if (element == Type.REAL) return RealArrayLeekValue.class;
		if (element == Type.BOOL) return BooleanArrayLeekValue.class;
		return null;
	}

	/** `long`, `double` ou `boolean` : le composant du tableau Java d'un littéral primitif. */
	private static Class<?> component(Class<?> arrayClass) {
		return arrayClass == LongArrayLeekValue.class ? long.class : arrayClass == RealArrayLeekValue.class ? double.class : boolean.class;
	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		var primitive = primitiveClass();
		if (primitive != null) {
			writer.addCode("new " + primitive.getSimpleName() + "(" + writer.getAIThis());
			if (!mValues.isEmpty()) {
				writer.addCode(", new " + component(primitive) + "[] { ");
				for (int i = 0; i < mValues.size(); i++) {
					if (i != 0) writer.addCode(", ");
					writeValue(mainblock, writer, mValues.get(i));
				}
				writer.addCode(" }");
			}
			writer.addCode(")");
			return;
		}
		if (mValues.isEmpty()) {
			writer.addCode("new ArrayLeekValue(" + writer.getAIThis() + ")");
			return;
		}

		writer.addCode("new ArrayLeekValue(" + writer.getAIThis() + ", new Object[] { ");
		for (int i = 0; i < mValues.size(); i++) {
			if (i != 0) writer.addCode(", ");
			writeValue(mainblock, writer, mValues.get(i));
		}
		writer.addCode(" })");
	}

	private void writeValue(MainLeekBlock mainblock, JavaWriter writer, Expression value) {
		if (toReal(value)) writer.compileConvert(mainblock, 0, value, Type.REAL, false);
		else value.writeJavaCode(mainblock, writer, false);
	}

	private JExpr value(MainLeekBlock mainblock, BytecodeWriter writer, Expression value) {
		return toReal(value) ? writer.compileConvert(mainblock, 0, value, Type.REAL) : writer.expr(mainblock, value);
	}

	@Override
	public JExpr toBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		var values = mValues.stream().map(value -> value(mainblock, writer, value)).toList();
		var primitive = primitiveClass();
		if (primitive != null) {
			if (mValues.isEmpty()) return new JExpr.New(primitive, List.of(writer.aiThis()));
			return new JExpr.New(primitive, List.of(writer.aiThis(), new JExpr.NewArray(component(primitive), values)));
		}
		if (mValues.isEmpty()) return new JExpr.New(ArrayLeekValue.class, List.of(writer.aiThis()));
		return new JExpr.New(ArrayLeekValue.class, List.of(writer.aiThis(), new JExpr.NewArray(Object.class, values)));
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
