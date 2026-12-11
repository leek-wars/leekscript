package leekscript.runner.values;

import java.util.Arrays;

import leekscript.runner.AI;
import leekscript.runner.LeekRunException;

/** Tableau d'entiers rangé dans un `long[]` (cf PrimitiveArrayLeekValue). */
public final class LongArrayLeekValue extends PrimitiveArrayLeekValue {

	private static final long[] EMPTY = {};

	/** null après le repli. */
	private long[] data;

	public LongArrayLeekValue(AI ai) throws LeekRunException {
		super(ai, 0);
		data = EMPTY;
	}

	/** Littéral : `values` est gardé tel quel, la RAM comptée comme pour `new ArrayLeekValue(ai, Object[])`. */
	public LongArrayLeekValue(AI ai, long[] values) throws LeekRunException {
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
		return value instanceof Long;
	}

	@Override
	protected Object box(int i) {
		return data[i];
	}

	@Override
	protected void store(int i, Object value) {
		data[i] = (Long) value;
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

	// ---- Accès typés (cf AI.array_int_*) : chemin rapide, sinon null pour la forme générique ----

	/** La case `i` (index négatif compté depuis la fin) si elle existe et que le tableau est primitif, sinon -1. */
	private int slot(long i) {
		if (data == null) return -1;
		if (i < 0) i += size;
		return i >= 0 && i < size ? (int) i : -1;
	}

	/** `(long) (Long) get(i)` : 1 opération. */
	public long getLong(AI ai, long i) throws LeekRunException {
		int s = slot(i);
		if (s < 0) return (long) (Long) get(i);
		ai.opsNoCheck(1);
		return data[s];
	}

	/** `(long) (Long) put(i, value)` en strict : 2 opérations. */
	public long setLong(AI ai, long i, long value) throws LeekRunException {
		int s = slot(i);
		if (s < 0) return (long) (Long) put(i, value);
		ai.opsNoCheck(2);
		data[s] = value;
		return value;
	}
}
