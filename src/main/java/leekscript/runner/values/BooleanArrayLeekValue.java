package leekscript.runner.values;

import java.util.Arrays;

import leekscript.runner.AI;
import leekscript.runner.LeekRunException;

/** Tableau de booléens rangé dans un `boolean[]` (cf PrimitiveArrayLeekValue). */
public final class BooleanArrayLeekValue extends PrimitiveArrayLeekValue {

	private static final boolean[] EMPTY = {};

	/** null après le repli. */
	private boolean[] data;

	public BooleanArrayLeekValue(AI ai) throws LeekRunException {
		super(ai, 0);
		data = EMPTY;
	}

	/** Littéral : `values` est gardé tel quel, la RAM comptée comme pour `new ArrayLeekValue(ai, Object[])`. */
	public BooleanArrayLeekValue(AI ai, boolean[] values) throws LeekRunException {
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
		return value instanceof Boolean;
	}

	@Override
	protected Object box(int i) {
		return data[i];
	}

	@Override
	protected void store(int i, Object value) {
		data[i] = (Boolean) value;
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

	// ---- Accès typés (cf AI.array_bool_*) : chemin rapide, sinon null pour la forme générique ----

	/** La case `i` (index négatif compté depuis la fin) si elle existe et que le tableau est primitif, sinon -1. */
	private int slot(long i) {
		if (data == null) return -1;
		if (i < 0) i += size;
		return i >= 0 && i < size ? (int) i : -1;
	}

	/** `(boolean) (Boolean) get(i)` : 1 opération. */
	public boolean getBoolean(AI ai, long i) throws LeekRunException {
		int s = slot(i);
		if (s < 0) return (boolean) (Boolean) get(i);
		ai.opsNoCheck(1);
		return data[s];
	}

	/** `(boolean) (Boolean) put(i, value)` en strict : 2 opérations. */
	public boolean setBoolean(AI ai, long i, boolean value) throws LeekRunException {
		int s = slot(i);
		if (s < 0) return (boolean) (Boolean) put(i, value);
		ai.opsNoCheck(2);
		data[s] = value;
		return value;
	}
}
