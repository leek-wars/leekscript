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
	protected boolean equalsAt(int i, Object value) {
		return data[i] == (Boolean) value;
	}

	@Override
	protected void swap(int i, int j) {
		var t = data[i];
		data[i] = data[j];
		data[j] = t;
	}

	@Override
	protected PrimitiveArrayLeekValue copyPrimitive(AI ai) throws LeekRunException {
		return new BooleanArrayLeekValue(ai, Arrays.copyOf(data, size));
	}

	@Override
	protected void sortNatural(boolean descending) {
		int trues = 0;
		for (int i = 0; i < size; i++) if (data[i]) trues++;
		// false < true
		int split = descending ? trues : size - trues;
		for (int i = 0; i < size; i++) data[i] = descending ? i < split : i >= split;
	}


	// ---- Accès typés (cf AI.array_bool_*) : mêmes opérations, sinon la forme générique ----

	/** `(boolean) (Boolean) get(i)` : 1 opération. */
	public boolean getBoolean(AI ai, long i) throws LeekRunException {
		int s = readSlot(i);
		if (s < 0) return (boolean) (Boolean) get(i);
		ai.opsNoCheck(1);
		return data[s];
	}

	/** `(boolean) (Boolean) put(i, value)` en strict : 2 opérations. */
	public boolean setBoolean(AI ai, long i, boolean value) throws LeekRunException {
		int s = writeSlot(i);
		if (s < 0) return (boolean) (Boolean) put(i, value);
		ai.opsNoCheck(2);
		data[s] = value;
		return value;
	}
}
