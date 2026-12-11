package leekscript.runner.values;

import java.util.Arrays;

import leekscript.runner.AI;
import leekscript.runner.LeekRunException;

/** Tableau de réels rangé dans un `double[]` (cf PrimitiveArrayLeekValue). */
public final class RealArrayLeekValue extends PrimitiveArrayLeekValue {

	private static final double[] EMPTY = {};

	/** null après le repli. */
	private double[] data;

	public RealArrayLeekValue(AI ai) throws LeekRunException {
		super(ai, 0);
		data = EMPTY;
	}

	/** Littéral : `values` est gardé tel quel, la RAM comptée comme pour `new ArrayLeekValue(ai, Object[])`. */
	public RealArrayLeekValue(AI ai, double[] values) throws LeekRunException {
		super(ai, values.length);
		data = values;
		size = values.length;
	}

	@Override
	public boolean isPrimitive() {
		return data != null;
	}

	@Override
	protected boolean fits(Object value) {
		return value instanceof Double;
	}

	@Override
	protected Object box(int i) {
		return data[i];
	}

	@Override
	protected void store(int i, Object value) {
		data[i] = (Double) value;
	}

	@Override
	protected int capacity() {
		return data.length;
	}

	@Override
	protected void resize(int capacity) {
		data = Arrays.copyOf(data, capacity);
	}

	@Override
	protected void move(int from, int to, int length) {
		System.arraycopy(data, from, data, to, length);
	}

	@Override
	protected void release() {
		data = null;
	}

	@Override
	protected Object storage() {
		return data;
	}

	// ---- Accès typés (cf AI.array_real_*) : chemin rapide, sinon null pour la forme générique ----

	/** La case `i` (index négatif compté depuis la fin) si elle existe et que le tableau est primitif, sinon -1. */
	private int slot(long i) {
		if (data == null) return -1;
		if (i < 0) i += size;
		return i >= 0 && i < size ? (int) i : -1;
	}

	/** `(double) realBox(get(i))` : 1 opération. */
	public double getDouble(AI ai, long i) throws LeekRunException {
		int s = slot(i);
		if (s < 0) return (double) AI.realBox(get(i));
		ai.opsNoCheck(1);
		return data[s];
	}

	/** `(double) (Double) put(i, value)` en strict : 2 opérations. */
	public double setDouble(AI ai, long i, double value) throws LeekRunException {
		int s = slot(i);
		if (s < 0) return (double) (Double) put(i, value);
		ai.opsNoCheck(2);
		data[s] = value;
		return value;
	}
}
