package leekscript.runner.values;

import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.ListIterator;
import java.util.NoSuchElementException;
import java.util.Spliterator;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

import leekscript.runner.AI;
import leekscript.runner.LeekRunException;

/**
 * Tableau (v5) rangé dans un tableau Java primitif tant que toutes ses cases sont d'un même genre :
 * des entiers (`long[]`), des réels (`double[]`) ou des booléens (`boolean[]`). Créé par le code
 * généré quand le type statique du tableau le permet ; le type d'un tableau ne garantit pourtant pas
 * son contenu (un alias non typé peut y ranger n'importe quoi). Dès qu'une valeur d'un autre genre
 * entre, le tableau recopie ses cases, emballées, dans la liste héritée d'ArrayList et ne la quitte
 * plus (« repli ») : c'est alors un ArrayLeekValue ordinaire.
 *
 * Tant qu'il est primitif, la liste héritée reste vide et chaque méthode publique d'ArrayList est
 * redéfinie ici (cf TestPrimitiveArray, qui le vérifie par réflexion), ainsi que les méthodes
 * d'ArrayLeekValue qui lisent la liste héritée sans passer par une méthode redéfinissable. Les
 * lectures génériques emballent la case à la volée ; les accès typés (getLong… des sous-classes)
 * n'emballent rien. Opérations et RAM comptées : celles d'ArrayLeekValue, inchangées.
 */
public abstract class PrimitiveArrayLeekValue extends ArrayLeekValue {

	/**
	 * Écriture composée d'une case de nombre (`a[i] += x`, `a[i]++`…), et la méthode
	 * d'ArrayLeekValue qui la fait sur une case emballée (tableau replié, index hors bornes).
	 */
	public enum Update {
		ADD, SUB, MUL, DIV, INC, PRE_INC, DEC, PRE_DEC;

		/** `a[i]++` et `a[i]--` rendent la valeur d'avant. */
		public boolean returnsPrevious() {
			return this == INC || this == DEC;
		}

		/**
		 * La forme générique, telle que le code générique l'appelle : AI.put_add_eq & co, qui traitent
		 * aussi un tableau null (la valeur est 1 pour ++ et --, ignorée).
		 */
		public Object generic(AI ai, Object array, long i, Object value) throws LeekRunException {
			return switch (this) {
				case ADD -> ai.put_add_eq(array, i, value, null);
				case SUB -> ai.put_sub_eq(array, i, value, null);
				case MUL -> ai.put_mul_eq(array, i, value, null);
				case DIV -> ai.put_div_eq(array, i, value, null);
				case INC -> ai.put_inc(array, i, null);
				case PRE_INC -> ai.put_pre_inc(array, i, null);
				case DEC -> ai.put_dec(array, i, null);
				case PRE_DEC -> ai.put_pre_dec(array, i, null);
			};
		}
	}

	/** Nombre de cases (la liste héritée est vide tant que le tableau est primitif). */
	protected int size;

	protected PrimitiveArrayLeekValue(AI ai, int elements) throws LeekRunException {
		super(ai, elements, true);
	}

	/** Le tableau est-il encore rangé dans son tableau primitif ? */
	public abstract boolean isPrimitive();

	/** La valeur peut-elle être rangée telle quelle (sans changer ce qu'on relira) ? */
	protected abstract boolean fits(Object value);

	/** La case `i` emballée. */
	protected abstract Object box(int i);

	/** Range `value` (qui convient, cf fits) dans la case `i`. */
	protected abstract void store(int i, Object value);

	protected abstract int capacity();

	/** Nouveau stockage primitif de `capacity` cases, les `size` premières gardées. */
	protected abstract void resize(int capacity);

	/** System.arraycopy dans le stockage primitif. */
	protected abstract void move(int from, int to, int length);

	/** Lâche le stockage primitif (isPrimitive devient faux). */
	protected abstract void release();


	/** Case lue par `get(i)` (index long, négatif compté depuis la fin) si le tableau est primitif et qu'elle existe, sinon -1. */
	protected final int readSlot(long i) {
		if (!isPrimitive()) return -1;
		if (i < 0) i += size;
		return i >= 0 && i < size ? (int) i : -1;
	}

	/** Case écrite par `put(i, …)` et `put_*_eq` (index d'abord ramené à un int, cf AI.integer), ou -1. */
	protected final int writeSlot(long i) {
		if (!isPrimitive()) return -1;
		int j = (int) i;
		if (j < 0) j += size;
		return j >= 0 && j < size ? j : -1;
	}

	/** Comme le grow d'ArrayList : 1,5 fois la capacité, au moins `min`. */
	protected final void ensure(int min) {
		int capacity = capacity();
		if (min <= capacity) return;
		int grown = capacity + (capacity >> 1);
		resize(Math.max(min, Math.max(grown, 10)));
	}

	/**
	 * Repli : les cases, emballées, passent dans la liste héritée, définitivement. Ne compte ni
	 * opérations ni RAM, et garde modCount (un itérateur en cours n'y voit pas de modification).
	 */
	public final void inflate() {
		if (!isPrimitive()) return;
		int count = modCount;
		int n = size;
		var boxed = new Object[n];
		for (int i = 0; i < n; i++) boxed[i] = box(i);
		release();
		size = 0;
		super.ensureCapacity(n);
		for (var value : boxed) super.add(value);
		modCount = count;
	}

	private void checkIndex(int index) {
		if (index < 0 || index >= size) throw new IndexOutOfBoundsException("Index " + index + " out of bounds for length " + size);
	}

	private void checkPositionIndex(int index) {
		if (index < 0 || index > size) throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
	}

	private boolean fitsAll(Collection<?> values) {
		for (var value : values) {
			if (!fits(value)) return false;
		}
		return true;
	}

	// ---- java.util.List ----

	@Override
	public int size() {
		return isPrimitive() ? size : super.size();
	}

	@Override
	public boolean isEmpty() {
		return isPrimitive() ? size == 0 : super.isEmpty();
	}

	@Override
	public Object get(int index) {
		if (!isPrimitive()) return super.get(index);
		checkIndex(index);
		return box(index);
	}

	@Override
	public Object set(int index, Object value) {
		if (isPrimitive()) {
			checkIndex(index);
			var previous = box(index);
			if (fits(value)) {
				store(index, value);
				return previous;
			}
			inflate();
		}
		return super.set(index, value);
	}

	@Override
	public boolean add(Object value) {
		if (isPrimitive()) {
			if (fits(value)) {
				modCount++;
				ensure(size + 1);
				store(size++, value);
				return true;
			}
			inflate();
		}
		return super.add(value);
	}

	@Override
	public void add(int index, Object value) {
		if (isPrimitive()) {
			checkPositionIndex(index);
			if (fits(value)) {
				modCount++;
				ensure(size + 1);
				move(index, index + 1, size - index);
				store(index, value);
				size++;
				return;
			}
			inflate();
		}
		super.add(index, value);
	}

	@Override
	public void addFirst(Object value) {
		add(0, value);
	}

	@Override
	public void addLast(Object value) {
		add(value);
	}

	@Override
	public Object getFirst() {
		if (!isPrimitive()) return super.getFirst();
		if (size == 0) throw new NoSuchElementException();
		return box(0);
	}

	@Override
	public Object getLast() {
		if (!isPrimitive()) return super.getLast();
		if (size == 0) throw new NoSuchElementException();
		return box(size - 1);
	}

	@Override
	public Object removeFirst() {
		if (!isPrimitive()) return super.removeFirst();
		if (size == 0) throw new NoSuchElementException();
		return remove(0);
	}

	@Override
	public Object removeLast() {
		if (!isPrimitive()) return super.removeLast();
		if (size == 0) throw new NoSuchElementException();
		return remove(size - 1);
	}

	@Override
	public Object remove(int index) {
		if (!isPrimitive()) return super.remove(index);
		checkIndex(index);
		var previous = box(index);
		modCount++;
		move(index + 1, index, size - index - 1);
		size--;
		return previous;
	}

	@Override
	public boolean remove(Object value) {
		if (!isPrimitive()) return super.remove(value);
		int index = indexOf(value);
		if (index < 0) return false;
		remove(index);
		return true;
	}

	/** `value.equals(box(i))`, sans emballer, pour une valeur qui convient (cf fits). */
	protected abstract boolean equalsAt(int i, Object value);

	/** Échange les cases `i` et `j`. */
	protected abstract void swap(int i, int j);

	@Override
	public int indexOf(Object value) {
		if (!isPrimitive()) return super.indexOf(value);
		if (!fits(value)) return -1; // ArrayList compare par equals : un autre genre n'est égal à aucune case
		for (int i = 0; i < size; i++) {
			if (equalsAt(i, value)) return i;
		}
		return -1;
	}

	@Override
	public int lastIndexOf(Object value) {
		if (!isPrimitive()) return super.lastIndexOf(value);
		if (!fits(value)) return -1;
		for (int i = size - 1; i >= 0; i--) {
			if (equalsAt(i, value)) return i;
		}
		return -1;
	}

	@Override
	public boolean contains(Object value) {
		return indexOf(value) >= 0;
	}

	@Override
	public void clear() {
		if (!isPrimitive()) {
			super.clear();
			return;
		}
		modCount++;
		size = 0;
	}

	@Override
	public void ensureCapacity(int capacity) {
		if (!isPrimitive()) {
			super.ensureCapacity(capacity);
			return;
		}
		if (capacity > capacity()) {
			modCount++;
			resize(capacity);
		}
	}

	@Override
	public void trimToSize() {
		if (!isPrimitive()) {
			super.trimToSize();
			return;
		}
		modCount++;
		if (size < capacity()) resize(size);
	}

	@Override
	protected void removeRange(int from, int to) {
		if (!isPrimitive()) {
			super.removeRange(from, to);
			return;
		}
		if (from > to) throw new IndexOutOfBoundsException("From Index: " + from + " > To Index: " + to);
		modCount++;
		move(to, from, size - to);
		size -= to - from;
	}

	@Override
	public boolean addAll(Collection<? extends Object> values) {
		if (isPrimitive()) {
			if (fitsAll(values)) {
				var array = values.toArray();
				modCount++;
				if (array.length == 0) return false;
				ensure(size + array.length);
				for (var value : array) store(size++, value);
				return true;
			}
			inflate();
		}
		return super.addAll(values);
	}

	@Override
	public boolean addAll(int index, Collection<? extends Object> values) {
		inflate();
		return super.addAll(index, values);
	}

	@Override
	public Object[] toArray() {
		if (!isPrimitive()) return super.toArray();
		var array = new Object[size];
		for (int i = 0; i < size; i++) array[i] = box(i);
		return array;
	}

	@Override
	@SuppressWarnings("unchecked")
	public <T> T[] toArray(T[] array) {
		if (!isPrimitive()) return super.toArray(array);
		var boxed = toArray();
		if (array.length < size) return (T[]) Arrays.copyOf(boxed, size, array.getClass());
		System.arraycopy(boxed, 0, array, 0, size);
		if (array.length > size) array[size] = null;
		return array;
	}

	/** Comme l'itérateur d'ArrayList : mêmes ConcurrentModificationException. */
	private class Itr implements Iterator<Object> {
		int cursor;
		int lastReturned = -1;
		int expectedModCount = modCount;

		@Override
		public boolean hasNext() {
			return cursor != size();
		}

		@Override
		public Object next() {
			if (modCount != expectedModCount) throw new ConcurrentModificationException();
			int i = cursor;
			if (i >= size()) throw new NoSuchElementException();
			cursor = i + 1;
			return get(lastReturned = i);
		}

		@Override
		public void remove() {
			if (lastReturned < 0) throw new IllegalStateException();
			if (modCount != expectedModCount) throw new ConcurrentModificationException();
			PrimitiveArrayLeekValue.this.remove(lastReturned);
			cursor = lastReturned;
			lastReturned = -1;
			expectedModCount = modCount;
		}
	}

	@Override
	public Iterator<Object> iterator() {
		return isPrimitive() ? new Itr() : super.iterator();
	}

	@Override
	public void forEach(Consumer<? super Object> action) {
		if (!isPrimitive()) {
			super.forEach(action);
			return;
		}
		int expected = modCount;
		int n = size;
		for (int i = 0; modCount == expected && i < n; i++) action.accept(get(i));
		if (modCount != expected) throw new ConcurrentModificationException();
	}

	/**
	 * Tri des `size` cases dans l'ordre de Long.compare, Double.compare ou Boolean.compare (décroissant
	 * si `descending`) : celui d'ElementComparator sur des cases d'un même genre. Des cases égales y sont
	 * indiscernables, la stabilité du tri ne se voit donc pas.
	 */
	protected abstract void sortNatural(boolean descending);

	@Override
	public void sort(Comparator<? super Object> comparator) {
		if (!isPrimitive()) {
			super.sort(comparator);
			return;
		}
		if (comparator instanceof ElementComparator natural) {
			sortNatural(natural.descending());
			modCount++;
			return;
		}
		int expected = modCount;
		var boxed = toArray();
		Arrays.sort(boxed, comparator);
		if (modCount != expected) throw new ConcurrentModificationException();
		if (isPrimitive()) {
			for (int i = 0; i < boxed.length; i++) store(i, boxed[i]);
		} else {
			for (int i = 0; i < boxed.length; i++) super.set(i, boxed[i]);
		}
		modCount++;
	}

	// Rares : repli, puis ArrayList.

	@Override
	public ListIterator<Object> listIterator() {
		inflate();
		return super.listIterator();
	}

	@Override
	public ListIterator<Object> listIterator(int index) {
		inflate();
		return super.listIterator(index);
	}

	@Override
	public java.util.List<Object> subList(int from, int to) {
		inflate();
		return super.subList(from, to);
	}

	@Override
	public Spliterator<Object> spliterator() {
		inflate();
		return super.spliterator();
	}

	@Override
	public boolean removeIf(Predicate<? super Object> filter) {
		inflate();
		return super.removeIf(filter);
	}

	@Override
	public void replaceAll(UnaryOperator<Object> operator) {
		inflate();
		super.replaceAll(operator);
	}

	@Override
	public boolean removeAll(Collection<?> values) {
		inflate();
		return super.removeAll(values);
	}

	@Override
	public boolean retainAll(Collection<?> values) {
		inflate();
		return super.retainAll(values);
	}

	@Override
	public Object clone() {
		inflate();
		return super.clone();
	}

	@Override
	public String toString() {
		return isPrimitive() ? Arrays.toString(toArray()) : super.toString();
	}

	/** Le même tableau primitif : ses `size` premières cases, dans un tableau Java neuf. */
	protected abstract PrimitiveArrayLeekValue copyPrimitive(AI ai) throws LeekRunException;

	@Override
	public ArrayLeekValue copyArray(AI ai, int level) throws LeekRunException {
		// Des nombres ou des booléens : copiés à tout niveau, ils restent les mêmes
		return isPrimitive() ? copyPrimitive(ai) : super.copyArray(ai, level);
	}

	// ---- ArrayLeekValue : méthodes qui lisent la liste héritée par super.get / super.set ----

	@Override
	public Object get(AI ai, Object key) throws LeekRunException {
		if (!isPrimitive()) return super.get(ai, key);
		ai.opsNoCheck(1);
		var i = ai.longint(key);
		if (i < 0) i += size;
		if (i < 0 || i >= size) {
			wrongIndexError(ai, i);
			return null;
		}
		return box((int) i);
	}

	@Override
	public Object get(Object key) throws LeekRunException {
		if (!isPrimitive()) return super.get(key);
		return get(ai(), key);
	}

	@Override
	public Object get(long index) throws LeekRunException {
		if (!isPrimitive()) return super.get(index);
		var ai = ai();
		ai.opsNoCheck(1);
		if (index < 0) index += size;
		if (index < 0 || index >= size) {
			wrongIndexError(ai, index);
			return null;
		}
		return box((int) index);
	}

	@Override
	public Object arrayGet(AI ai, long index, Object defaultValue) throws LeekRunException {
		if (!isPrimitive()) return super.arrayGet(ai, index, defaultValue);
		if (index < 0) index += size;
		if (index < 0 || index >= size) return defaultValue;
		return box((int) index);
	}

	@Override
	public Object arrayRemoveAll(AI ai, Object value) throws LeekRunException {
		inflate();
		return super.arrayRemoveAll(ai, value);
	}

	@Override
	public Object reverse(AI ai) throws LeekRunException {
		if (!isPrimitive()) return super.reverse(ai);
		ai.ops(1 + size);
		// Collections.reverse échange les cases deux à deux par set : même résultat
		for (int i = 0, j = size - 1; i < j; i++, j--) swap(i, j);
		return null;
	}
}
