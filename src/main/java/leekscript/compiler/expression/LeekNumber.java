package leekscript.compiler.expression;

import java.text.DecimalFormat;
import java.text.NumberFormat;
import java.util.Locale;

import leekscript.common.Type;
import leekscript.compiler.Hover;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.Location;
import leekscript.compiler.Token;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;

public class LeekNumber extends Expression {

	protected final Token token;
	private final Token sign; // Moins qui précède le nombre (-5), s'il y en a un : la position commence à lui
	private final double doubleValue;
	private final long longValue;
	private Type type;

	public LeekNumber(Token token, double doubleValue, long longValue, Type type) {
		this(null, token, doubleValue, longValue, type);
	}

	public LeekNumber(Token sign, Token token, double doubleValue, long longValue, Type type) {
		this.sign = sign;
		this.token = token;
		this.doubleValue = doubleValue;
		this.longValue = longValue;
		this.type = type;
		this.token.setExpression(this);
		if (sign != null) sign.setExpression(this);
	}

	@Override
	public int getNature() {
		return NUMBER;
	}

	@Override
	public Type getType() {
		return type;
	}

	public boolean isInfinity() {
		// Les deux signes : -1e999 est un littéral, et une borne infinie d'intervalle
		return Double.isInfinite(doubleValue);
	}

	public long getLongValue() {
		return longValue;
	}

	public double getDoubleValue() {
		return doubleValue;
	}

	@Override
	public String toString() {
		if (type == Type.REAL) {
			var formatter = (DecimalFormat) NumberFormat.getNumberInstance(Locale.US);
			formatter.setMaximumFractionDigits(15);
			formatter.setGroupingUsed(false);
			return formatter.format(doubleValue);
		} else {
			return String.valueOf(longValue);
		}
	}

	@Override
	public boolean validExpression(WordCompiler compiler, MainLeekBlock mainblock) throws LeekExpressionException {
		// Pour un nombre pas de soucis
		return true;
	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		if (type == Type.INT) {
			if (parenthesis && longValue < 0) {
				writer.addCode("(" + longValue + "l)");
			} else {
				writer.addCode(longValue + "l");
			}
		} else {
			if (doubleValue == Double.POSITIVE_INFINITY) {
				writer.addCode("Double.POSITIVE_INFINITY");
			} else if (doubleValue == Double.NEGATIVE_INFINITY) {
				// Littéral `-1e999`, ou synthétisé par ConstantFolder : String.valueOf
				// donnerait « -Infinity », invalide en Java.
				writer.addCode("Double.NEGATIVE_INFINITY");
			} else if (parenthesis && Double.compare(doubleValue, 0.0) < 0) {
				// -0.0 compris : `- -0.0` donnerait `--0.0`, que javac refuse
				writer.addCode("(" + doubleValue + ")");
			} else {
				writer.addCode(String.valueOf(doubleValue));
			}
		}
	}

	@Override
	public boolean isSilent(MainLeekBlock mainblock) {
		return type == Type.INT || type == Type.REAL;
	}

	@Override
	public JExpr toBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		if (type == Type.INT) return JExpr.of(longValue);
		if (doubleValue == Double.POSITIVE_INFINITY) return new JExpr.GetStatic(Double.class, "POSITIVE_INFINITY");
		if (doubleValue == Double.NEGATIVE_INFINITY) return new JExpr.GetStatic(Double.class, "NEGATIVE_INFINITY");
		return JExpr.of(doubleValue);
	}

	@Override
	public void analyze(WordCompiler compiler) {

	}

	public boolean equals(Object o) {
		if (o instanceof LeekNumber) {
			var n = (LeekNumber) o;
			if (type != n.type) return false;
			if (type == Type.INT) return longValue == n.longValue;
			return doubleValue == n.doubleValue;
		}
		return false;
	}

	@Override
	public Location getLocation() {
		return sign != null ? new Location(sign.getLocation(), token.getLocation()) : token.getLocation();
	}

	@Override
	public Hover hover(Token token) {
		return new Hover(getType(), getLocation(), toString());
	}
}
