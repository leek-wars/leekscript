package leekscript.runner.values;

import java.util.Iterator;
import java.util.Map.Entry;

import leekscript.runner.AI;
import leekscript.runner.LeekRunException;

public abstract class IntervalLeekValue implements LeekValue {

	protected final AI ai;
	protected final int id;
	protected final boolean minClosed;
	protected final boolean maxClosed;

	public IntervalLeekValue(AI ai, boolean minClosed, boolean maxClosed) {
		this.ai = ai;
		this.id = ai.getNextObjectID();
		this.minClosed = minClosed;
		this.maxClosed = maxClosed;
	}

	public abstract Iterator<Entry<Object, Object>> iterator();

	public abstract boolean intervalIsEmpty(AI ai);

	public abstract boolean intervalContains(AI ai, long x) throws LeekRunException;

	public abstract boolean intervalContains(AI ai, double x) throws LeekRunException;

	public boolean intervalContains(AI ai, Number value) throws LeekRunException {
		if (value instanceof Long l) {
			return intervalContains(ai, (long) l);
		}
		return intervalContains(ai, value.doubleValue());
	}

	public abstract double intervalAverage(AI ai) throws LeekRunException;

	public abstract boolean intervalIsBounded(AI ai);

	public abstract boolean intervalIsRightBounded(AI ai);

	public abstract boolean intervalIsLeftBounded(AI ai);

	public abstract boolean intervalIsClosed(AI ai);

	public abstract boolean intervalIsLeftClosed(AI ai);

	public abstract boolean intervalIsRightClosed(AI ai);

	public abstract ArrayLeekValue range(AI ai, Object start, Object object, Object stride) throws LeekRunException;

	/**
	 * Tranche `[start:end:stride]` des valeurs de `from` à `to` (`span` : leur écart, calculé dans le type des
	 * bornes). En v5, en indices long : au-delà de 2^31 valeurs, la taille convertie en int saturait et le
	 * `+ 1` débordait (tranche vide).
	 */
	protected static ArrayLeekValue range(AI ai, double from, double to, double span, Object start, Object end, Object strideObject) throws LeekRunException {
		var step = nonZeroStep(ai.real(strideObject));

		long maxSize, startAsInteger, endAsInteger;
		if (ai.getVersion() >= 5) {
			maxSize = (long) (span / Math.abs(step)) + 1;
			startAsInteger = start == null ? 0 : ai.longint(start);
			endAsInteger = end == null ? maxSize : ai.longint(end);
		} else {
			// Jusqu'à la v4, en int comme avant (débordement compris) : les IA existantes gardent leurs résultats
			int size = (int) (span / Math.abs(step)) + 1;
			maxSize = size;
			startAsInteger = start == null ? 0 : ai.integer(start);
			endAsInteger = end == null ? size : ai.integer(end);
		}

		long minIdx = Math.max(0, startAsInteger < 0 ? maxSize + startAsInteger : startAsInteger);
		long maxIdx = Math.min(maxSize, endAsInteger < 0 ? maxSize + endAsInteger : endAsInteger);

		var array = new ArrayLeekValue(ai, (int) Math.min(Integer.MAX_VALUE, Math.max(0, maxIdx - minIdx)));

		if (step >= 0) {
			for (var i = minIdx; i < maxIdx; ++i) {
				array.push(ai, from + i * step);
			}
		} else {
			for (var i = minIdx; i < maxIdx; ++i) {
				array.push(ai, to + i * step);
			}
		}

		ai.ops(array.size() * 2);

		return array;
	}

	/** Pas d'itération (intervalToArray, intervalToSet) : un pas nul ne progresserait pas, il vaut 1 comme dans range(). */
	protected static long nonZeroStep(long step) {
		return step == 0 ? 1 : step;
	}

	protected static double nonZeroStep(double step) {
		return step == 0 ? 1 : step;
	}

}
