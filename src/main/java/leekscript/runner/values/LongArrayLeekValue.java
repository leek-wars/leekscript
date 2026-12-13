package leekscript.runner.values;

import java.util.Arrays;

import leekscript.runner.AI;
import leekscript.runner.LeekRunException;

/** Tableau d'entiers rangé dans un `long[]` (cf PrimitiveArrayLeekValue). */
public final class LongArrayLeekValue extends PrimitiveArrayLeekValue {

	private static final long[] EMPTY = {};

	/** null après le repli (cf isPrimitive) ; lu directement par le chemin rapide d'AI.array_*. */
	public long[] data;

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
	protected void fillRange(int from, int to, Object value) {
		Arrays.fill(data, from, to, (Long) value);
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
		return data[i] == (Long) value;
	}

	@Override
	protected void swap(int i, int j) {
		var t = data[i];
		data[i] = data[j];
		data[j] = t;
	}

	@Override
	protected PrimitiveArrayLeekValue copyPrimitive(AI ai) throws LeekRunException {
		return new LongArrayLeekValue(ai, Arrays.copyOf(data, size));
	}

	@Override
	protected void sortAscending() {
		Arrays.sort(data, 0, size);
	}


	// ---- Accès typés (cf AI.array_int_*) : mêmes opérations, sinon la forme générique ----

	/** `(long) (Long) get(i)` : 1 opération. */
	public long getLong(AI ai, long i) throws LeekRunException {
		int s = readSlot(i);
		if (s < 0) return (long) (Long) get(i);
		ai.opsNoCheck(1);
		return data[s];
	}

	/** `(long) (Long) put(i, value)` en strict : 2 opérations. */
	public long setLong(AI ai, long i, long value) throws LeekRunException {
		int s = writeSlot(i);
		if (s < 0) return (long) (Long) put(i, value);
		ai.opsNoCheck(2);
		data[s] = value;
		return value;
	}

	/** put_add_eq, put_sub_eq, put_mul_eq, put_inc… (cf ArrayLeekValue) : 2 opérations. */
	public Object update(AI ai, long i, long value, Update update) throws LeekRunException {
		int s = writeSlot(i);
		if (s < 0) return update.generic(ai, this, i, value);
		long previous = data[s];
		long result = write(ai, s, value, update);
		return update.returnsPrevious() ? previous : result;
	}

	/**
	 * `update` dont la valeur est jetée (instruction `a[i] += x;`) : rien d'emballé. La forme générique
	 * est appelée telle quelle et sa valeur, non convertie, ignorée (0 est rendu).
	 */
	public long apply(AI ai, long i, long value, Update update) throws LeekRunException {
		int s = writeSlot(i);
		if (s < 0) {
			update.generic(ai, this, i, value);
			return 0;
		}
		return write(ai, s, value, update);
	}

	/** La case `s` mise à jour : 2 opérations, comme put_*_eq. */
	private long write(AI ai, int s, long value, Update update) {
		ai.opsNoCheck(2);
		long previous = data[s];
		long result = switch (update) {
			case ADD, INC, PRE_INC -> previous + value;
			case SUB, DEC, PRE_DEC -> previous - value;
			case MUL -> previous * value;
			case DIV -> throw new IllegalArgumentException(); // division entière : jamais émise (cf LeekArrayAccess.primitiveUpdate)
		};
		data[s] = result;
		return result;
	}
}
