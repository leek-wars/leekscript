package leekscript.runner.values;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.Map.Entry;

import leekscript.runner.AI;
import leekscript.runner.LeekOperations;
import leekscript.runner.LeekRunException;
import leekscript.runner.LeekValueComparator;
import leekscript.runner.LeekValueManager;
import leekscript.runner.AI.NativeObjectLeekValue;
import leekscript.runner.AI.RamUsage;

import leekscript.util.Json;
import tools.jackson.databind.node.ObjectNode;

public class LegacyArrayLeekValue implements Iterable<Entry<Object, Object>>, GenericArrayLeekValue, GenericMapLeekValue {

	public final static int ARRAY_CELL_ACCESS_OPERATIONS = 2;
	public final static int ARRAY_CELL_CREATE_OPERATIONS = 2; // + sqrt(size) / 5

	/** Opérations vérifiées de LeekOperations.clone d'un tableau de n cases, avant le constructeur de copie. */
	public static int copyOperations(int n) {
		return 1 + n * ARRAY_CELL_CREATE_OPERATIONS;
	}

	/** Opérations (sans vérification) de la création d'une case quand le tableau compte size cases avec elle. */
	private static int createOperations(int size) {
		return ARRAY_CELL_CREATE_OPERATIONS + (int) Math.sqrt(size) / 3;
	}

	/** Capacité posée par initTable(n) : puissance de 2, getIndex masque les bits de poids faible. */
	private static int tableCapacity(int n) {
		return Integer.highestOneBit(Math.max(START_CAPACITY, n) - 1) << 1;
	}

	/** Opérations (sans vérification) de initTable(n). */
	private static int initTableOperations(int n) {
		return Math.max(START_CAPACITY, n) / 5;
	}

	// Coûts en cases de RAM (8 octets) : le tableau vide (l'objet et son RamUsage), puis chaque
	// élément (Element, Box, valeur, place dans la table de hachage)
	private final static int BASE_RAM = 6;
	public final static int ELEMENT_RAM = 12;

	private final static int START_CAPACITY = 8; // puissance de 2, comme toute capacité de la table
	private final static int MAX_FREE_CHAIN = 8;

	public final static int ASC = 0;
	public final static int DESC = 1;
	public final static int RANDOM = 2;
	public final static int ASC_A = 3;
	public final static int DESC_A = 4;
	public final static int ASC_K = 5;
	public final static int DESC_K = 6;

	/**
	 * Parcours dans l'ordre. En mode table, un pointeur : next() rend l'Element visé et avance aussitôt sur son
	 * suivant (un ajout en fin après le dernier next() n'est donc pas vu, un élément supprimé déjà visé est quand même
	 * visité). En mode dense, la même chose par indices : cur est la case visée (-1 : fin).
	 * Tant qu'un itérateur dense est ouvert, seuls les ajouts en fin et les écritures de valeurs gardent le tableau
	 * dense, et ils ne changent pas l'élément visé ; tout autre changement de structure matérialise d'abord le tableau.
	 * L'itérateur passe alors aux pointeurs à son prochain appel, par l'instantané des Element de materialize().
	 */
	public static class ArrayIterator implements Iterator<Entry<Object, Object>>, Entry<Object, Object> {

		Element mElement;
		private LegacyArrayLeekValue array; // mode dense ; null en mode table
		private int cur = -1;
		private int ret = -1; // case rendue par le dernier next() dense : l'itérateur sert lui-même d'entrée
		private Element retElement;

		public ArrayIterator(Element head) {
			mElement = head;
		}

		/**
		 * Parcours d'un tableau, dans son mode. Une seule allocation pour les deux modes (cf iterator()) : le JIT
		 * remplace alors l'itérateur par des registres, ce qu'il ne fait pas d'un objet venu de deux allocations.
		 */
		private ArrayIterator(LegacyArrayLeekValue array) {
			if (array.dVals == null) {
				mElement = array.mHead;
			} else if (array.dLen > 0) {
				this.array = array; // ouvert tant que cur >= 0 : compté dans array.dOpenIters
				cur = 0;
				array.dOpenIters++;
			}
		}

		/** Fin de parcours anticipée : l'itérateur ne retient plus le tableau en mode dense. */
		public void close() {
			if (array != null && cur >= 0) {
				cur = -1;
				array.dOpenIters--;
			}
		}

		/** Vrai en mode dense ; sinon, si le tableau a été matérialisé depuis, passe aux pointeurs. */
		private boolean dense() {
			if (array == null) return false;
			if (array.dVals != null) return true;
			// Un itérateur ouvert (cur >= 0) retrouve ses Element dans l'instantané (le tableau n'a fait qu'ajouter en
			// fin tant qu'il était compté) ; un itérateur fermé reste au bout, sans entrée
			var a = array;
			array = null;
			if (cur >= 0) {
				var elements = a.dSnapshot;
				mElement = elements[cur];
				retElement = ret >= 0 ? elements[ret] : null;
				if (--a.dOpenIters == 0) a.dSnapshot = null; // plus personne pour y reprendre son parcours
			}
			return false;
		}

		// hasNext et next sont appelés à chaque tour de chaque foreach v1-3 : chemin dense court (inlining), le reste à part

		@Override
		public boolean hasNext() {
			var a = array;
			if (a != null && a.dVals != null) return cur >= 0;
			return hasNextSlow();
		}

		private boolean hasNextSlow() {
			return dense() ? cur >= 0 : mElement != null;
		}

		/**
		 * En mode dense, l'entrée rendue est l'itérateur lui-même (getKey et getValue de Entry : la case rendue) :
		 * elle ne vaut que jusqu'au next() suivant, et tous les appelants (foreach des deux backends, fonctions
		 * internes, générateur) lisent sa clé et sa valeur aussitôt.
		 */
		@Override
		public Entry<Object, Object> next() {
			var a = array;
			int c = cur;
			if (c < 0 || a == null || a.dVals == null) return nextSlow();
			cur = c + 1 < a.dLen ? c + 1 : end(a);
			ret = c;
			return this;
		}

		// Lues juste après next(), avant tout autre appel : le tableau n'a pas pu être matérialisé entre-temps
		@Override
		public Object getKey() {
			return array != null ? keyOf(ret) : retElement.getKey();
		}

		@Override
		public Object getValue() {
			var a = array;
			return a != null ? a.cell(ret) : retElement.getValue();
		}

		@Override
		public Object setValue(Object value) {
			return null;
		}

		/**
		 * Dernière case rendue : l'itérateur ne compte plus parmi les ouverts. Sans appel à close() : un appel non
		 * inliné qui reçoit l'itérateur l'empêcherait de vivre en registres dans la boucle du foreach.
		 */
		private static int end(LegacyArrayLeekValue a) {
			a.dOpenIters--;
			return -1;
		}

		private Entry<Object, Object> nextSlow() {
			if (dense()) return null; // dense et au bout
			var v = mElement;
			if (mElement != null)
				mElement = mElement.next;
			return v;
		}

		public Object getKey(AI ai) throws LeekRunException {
			if (dense()) return keyOf(at()); // LeekOperations.clone d'un Long le rend tel quel
			if (ai.getVersion() >= 2) {
				return mElement.getKey();
			} else {
				return LeekOperations.clone(ai, mElement.getKey());
			}
		}

		public Object key() {
			if (dense()) return keyOf(at());
			return mElement.keyObject();
		}

		public Object getValue(AI ai) throws LeekRunException {
			var value = value();
			if (ai.getVersion() >= 2) {
				return value;
			} else {
				return LeekOperations.clone(ai, value);
			}
		}

		/** Valeur de l'élément visé (le curseur, pas l'entrée rendue). */
		public Object value() {
			if (dense()) return array.cell(at());
			return mElement.getValue();
		}

		public Object getKeyRef() throws LeekRunException {
			if (dense()) return keyOf(at());
			return mElement.getKey();
		}

		public Object getValueBox() throws LeekRunException {
			if (dense()) return array.boxAt(at());
			return mElement.valueBox();
		}

		public void setValue(AI ai, Box value) throws LeekRunException {
			if (dense()) array.setCell(at(), value);
			else mElement.setValue(ai, value);
		}

		/** La case visée ; au bout, la NullPointerException que lève l'Element null du code d'origine. */
		private int at() {
			if (cur < 0) throw new NullPointerException();
			return cur;
		}

		/** L'élément visé est-il la tête du tableau ? */
		private boolean atHead(LegacyArrayLeekValue owner) {
			return dense() ? cur == 0 : mElement == owner.mHead;
		}
	}

	/** Clés des tableaux denses : les Long des petits indices sont partagés, comme le faisaient les Element. */
	private static final Long[] KEYS = new Long[4096];
	static {
		for (int i = 0; i < KEYS.length; i++) KEYS[i] = (long) i;
	}

	private static Long keyOf(int i) {
		return i < KEYS.length ? KEYS[i] : Long.valueOf(i);
	}

	private static class ElementComparatorV1 implements Comparator<Element> {

		private final int mOrder;

		public final static int SORT_ASC = 1;
		public final static int SORT_DESC = 2;

		public static final ElementComparatorV1 ASC_COMPARATOR = new ElementComparatorV1(SORT_ASC);
		public static final ElementComparatorV1 DESC_COMPARATOR = new ElementComparatorV1(SORT_DESC);

		public ElementComparatorV1(int order) {
			mOrder = order;
		}

		@Override
		public int compare(Element v1, Element v2) {
			return compareValues(v1.value.get(), v2.value.get());
		}

		public int compareValues(Object a, Object b) {
			try {
				if (mOrder == SORT_ASC)
					return compareAsc(a, b);
				else if (mOrder == SORT_DESC)
					return compareAsc(b, a);
			} catch (Exception e) {
				e.printStackTrace();
			}
			return 0;
		}

		public int compareAsc(Object v1, Object v2) throws LeekRunException {
			var type1 = LeekValueManager.getV1Type(v1);
			var type2 = LeekValueManager.getV1Type(v2);
			if (type1 != type2) return Integer.compare(type1, type2);
			if (type1 == LeekValueType.BOOLEAN_V1) {
				return Boolean.compare((Boolean) v1, (Boolean) v2);
			} else if (type1 == LeekValueType.NUMBER_V1) {
				if (v1 instanceof Long l1 && v2 instanceof Long l2) {
					return Long.compare(l1, l2);
				}
				return Double.compare(((Number) v1).doubleValue(), ((Number) v2).doubleValue());
			} else if (type1 == LeekValueType.STRING_V1) {
				return ((String) v1).compareTo((String) v2);
			} else if (type1 == LeekValueType.ARRAY_V1) {
				return Integer.compare(((LegacyArrayLeekValue) v1).size(), ((LegacyArrayLeekValue) v2).size());
			} else {
				return 0;
			}
		}
	}

	private static class ElementComparator implements Comparator<Element> {

		private final int mOrder;

		public final static int SORT_ASC = 1;
		public final static int SORT_DESC = 2;

		public static final ElementComparator ASC_COMPARATOR = new ElementComparator(SORT_ASC);
		public static final ElementComparator DESC_COMPARATOR = new ElementComparator(SORT_DESC);

		public ElementComparator(int order) {
			mOrder = order;
		}

		@Override
		public int compare(Element v1, Element v2) {
			return compareValues(v1.value.get(), v2.value.get());
		}

		public int compareValues(Object a, Object b) {
			try {
			if (mOrder == SORT_ASC)
				return compareAsc(a, b);
			else if (mOrder == SORT_DESC)
				return compareAsc(b, a);
			} catch (Exception e) {
				e.printStackTrace();
			}
			return 0;
		}

		public int compareAsc(Object v1, Object v2) throws LeekRunException {
			var type1 = LeekValueManager.getType(v1);
			var type2 = LeekValueManager.getType(v2);
			if (type1 != type2) return Integer.compare(type1, type2);
			if (type1 == LeekValueType.BOOLEAN) {
				return Boolean.compare((Boolean) v1, (Boolean) v2);
			} else if (type1 == LeekValueType.NUMBER) {
				if (v1 instanceof Long l1 && v2 instanceof Long l2) {
					return Long.compare(l1, l2);
				}
				return Double.compare(((Number) v1).doubleValue(), ((Number) v2).doubleValue());
			} else if (type1 == LeekValueType.STRING) {
				return ((String) v1).compareTo((String) v2);
			} else if (type1 == LeekValueType.ARRAY) {
				return Integer.compare(((LegacyArrayLeekValue) v1).size(), ((LegacyArrayLeekValue) v2).size());
			} else {
				return 0;
			}
		}
	}

	private static class KeyComparator implements Comparator<Element> {

		private final int mOrder;

		public final static int SORT_ASC = 1;
		public final static int SORT_DESC = 2;

		public static final KeyComparator ASC_COMPARATOR = new KeyComparator(SORT_ASC);
		public static final KeyComparator DESC_COMPARATOR = new KeyComparator(SORT_DESC);

		public KeyComparator(int order) {
			mOrder = order;
		}

		@Override
		public int compare(Element v1, Element v2) {
			if (mOrder == SORT_ASC)
				return compareAsc(v1.key, v2.key);
			else if (mOrder == SORT_DESC)
				return compareAsc(v2.key, v1.key);
			return 0;
		}

		public int compareAsc(Object v1, Object v2) {
			if (v1 instanceof String && v2 instanceof String)
				return ((String) v1).compareTo((String) v2);
			else if (v1 instanceof Long && v2 instanceof Long)
				return ((Long) v1).compareTo((Long) v2);
			else if (v1 instanceof Long)
				return -1;
			return 1;
		}
	}

	private class ReversedPhpIterator implements Iterator<Object> {

		private Element e = mEnd;

		@Override
		public boolean hasNext() {
			return e != null;
		}
		@Override
		public Object next() {
			var v = e.value.get();
			if (e != null)
				e = e.prev;
			return v;
		}
		@Override
		public void remove() {}
	}

	public static class Element implements Entry<Object, Object> {

		private Object key;
		private int hash;
		private boolean numeric = false;
		private Box value = null;

		private Element next = null;
		private Element prev = null;

		private Element hashNext = null;

		public Element next() {
			return next;
		}

		@Override
		public Object getKey() {
			return key;
		}

		public Object keyObject() {
			return key;
		}

		@Override
		public Object getValue() {
			return value.get();
		}

		public Object valueBox() {
			return value;
		}

		public void setValue(AI ai, Object v) throws LeekRunException {
			value.set(v);
		}

		public String toString() {
			return value.get().toString();
		}

		@Override
		public Object setValue(Object arg0) {
			return null;
		}
	}

	private AI ai;
	private Element mHead = null;
	private Element mEnd = null;
	private long mIndex = 0;
	private int mSize = 0;
	private int capacity = 0;
	private Element[] mTable = null;
	private final RamUsage ram;

	/*
	 * Mode dense : tant que les clés sont exactement 0..dLen-1 dans l'ordre d'itération, les valeurs vivent dans
	 * dVals, sans Element, sans table et sans clé emballée. Une case ne reçoit une Box que si on la demande
	 * (référence, getOrCreate, itérateur v1) : dBoxes[i] fait alors foi. capacity, mSize et mIndex suivent les mêmes
	 * règles que la table, qui reste virtuelle.
	 *
	 * Chaque chemin dense compte les mêmes opérations et la même RAM, dans le même ordre, que le code d'origine. Une
	 * clé de seau ne peut pas dépasser un maillon (clés 0..n-1 < capacity, et getIndex est injectif sur cet
	 * intervalle) : chargeChain ne facture rien, un accès coûte ARRAY_CELL_ACCESS_OPERATIONS.
	 *
	 * Ce que le mode dense ne sait pas faire passe par materialize(), qui reconstruit la table telle qu'elle serait
	 * (mêmes Element, Box, capacité, ordre), sans opération ni RAM, puis par le code d'origine. Le passage est à sens
	 * unique et invisible : matérialiser plus tôt que nécessaire ne coûte que de la vitesse.
	 */

	/** false : tout tableau naît en mode table (retour au comportement d'origine, code compris). */
	public static final boolean DENSE = true;
	private static final Object[] DENSE_EMPTY = new Object[0];

	private Object[] dVals = DENSE ? DENSE_EMPTY : null; // null : mode table
	private Box[] dBoxes = null;
	private int dLen = 0;
	/** Itérateurs denses ni au bout ni fermés (un foreach quitté par break le reste : on ne le sait pas). */
	private int dOpenIters = 0;
	/** Les Element créés par materialize() s'il restait des itérateurs ouverts : ils y reprennent leur parcours. */
	private Element[] dSnapshot;
	private int pendingSlot; // cf getOrCreateForSet
	private int pendingShape;
	/** Change à chaque changement de structure (ajout, retrait, permutation, matérialisation). */
	private int dShape;

	/*
	 * cell et setCell sont lus et écrits à chaque accès dense : ils restent sous la taille que le JIT inline partout.
	 * Tout ce qui est rare (Box d'une case, case virtuelle d'une copie paresseuse) passe par dBoxes != null : un
	 * tableau qui a des cases virtuelles a toujours un dBoxes, rendu à null quand il n'y en a plus (cf snapGone).
	 */
	private Object cell(int i) {
		if (dBoxes != null) return cellSlow(i);
		return dVals[i];
	}

	private Object cellSlow(int i) {
		var b = dBoxes[i];
		if (b != null) return b.mValue;
		var v = dVals[i];
		if (!(v instanceof Snap)) return v;
		// Tout le niveau d'un coup : le tableau repasse aussitôt par le chemin rapide (ses sous-tableaux restent paresseux)
		realizeAll();
		return dVals[i];
	}

	/*
	 * Copie paresseuse (v1) : une copie profonde v1 recopie tous les sous-tableaux. Elle naît ici dense, ses
	 * sous-tableaux restant des Snap (instantanés immuables) tant que personne ne les lit. Elle compte d'un coup les
	 * opérations et la RAM de la copie d'origine, et seulement quand celle-ci n'aurait pu lever aucune limite (cf
	 * lazyCopy) ; son RamUsage porte la RAM de tout son sous-arbre virtuel, qu'elle cède à chaque sous-tableau réalisé.
	 */

	/** false : toute copie v1 passe par le constructeur de copie d'origine. */
	public static final boolean LAZY_COPY = true;
	/** Au-delà, la copie d'origine (un cycle par référence la fait déborder de la pile : on la laisse faire). */
	private static final int FREEZE_MAX_DEPTH = 256;

	/**
	 * Cases encore virtuelles (Snap) : 0 pour tout tableau qui n'est pas né d'un instantané, ou dont tous les
	 * sous-tableaux ont été lus ou écrasés. Tant qu'il en reste, dBoxes n'est pas null (cf cell).
	 */
	private int dSnaps;

	/** Instantané immuable d'un tableau dense v1 : valeurs, sous-tableaux en Snap, coût de sa copie d'origine. */
	static final class Snap {
		final Object[] vals;
		final long ops;
		final long ram;
		/** Repris tel quel dans un autre instantané : vals est vu de deux tableaux, la réalisation le copie. */
		boolean shared;

		Snap(Object[] vals, long ops, long ram) {
			this.vals = vals;
			this.ops = ops;
			this.ram = ram;
		}
	}

	/**
	 * Copie profonde v1 (LeekOperations.cloneV1), paresseuse, ou null : tableau non gelable (mode table, valeur
	 * copiée autrement qu'à l'identique, trop profond ou cyclique), ou une limite d'opérations ou de RAM pourrait
	 * tomber pendant la copie. La copie d'origine la fait alors, et lève au même endroit que d'habitude.
	 */
	public LegacyArrayLeekValue lazyCopy(AI ai) throws LeekRunException {
		if (!LAZY_COPY) return null;
		Snap s;
		try {
			s = new Freezer(ai.operationsLeft(), ai.ramLeft()).freeze(this, 0);
		} catch (StackOverflowError e) {
			return null; // la copie d'origine débordera de la pile depuis le même cadre
		}
		if (s == null) return null;
		// Le Freezer a vérifié s.ops < operationsLeft() (< 2^31 tant qu'on compte) et s.ram <= ramLeft() : rien ne lève
		ai.opsNoCheck((int) Math.min(s.ops, Integer.MAX_VALUE));
		return new LegacyArrayLeekValue(ai, s.vals, (int) s.ram, null); // Snap neuf, vu de personne d'autre
	}

	/**
	 * Construit l'instantané d'un tableau et le coût de sa copie d'origine. Pour un tableau dense de n cases :
	 * copyOperations(n) de cloneSlow, allocateRAM(BASE_RAM), initTable(n) si n > 0, puis par case k = 1..n la copie
	 * de sa valeur, set (ARRAY_CELL_ACCESS_OPERATIONS), denseInsert (increaseRAM(ELEMENT_RAM), ops(1) de la Box,
	 * createOperations(k)). S'arrête dès que le coût dépasse ce que l'IA peut encore compter : la copie d'origine
	 * lèvera, et un tableau qui partage ses sous-tableaux par référence ne fait pas parcourir un arbre exponentiel.
	 */
	private static final class Freezer {
		private long opsLeft;
		private long ramLeft;

		Freezer(long opsLeft, long ramLeft) {
			this.opsLeft = opsLeft;
			this.ramLeft = ramLeft;
		}

		/** false si le budget est dépassé. */
		private boolean charge(long ops, long ram) {
			opsLeft -= ops;
			ramLeft -= ram;
			return opsLeft > 0 && ramLeft >= 0;
		}

		Snap freeze(LegacyArrayLeekValue a, int depth) {
			var src = a.dVals;
			if (src == null || depth > FREEZE_MAX_DEPTH) return null;
			int n = a.dLen;
			long ops = copyOperations(n) + (n > 0 ? initTableOperations(n) : 0) + cellsOperations(n);
			long ram = BASE_RAM + (long) ELEMENT_RAM * n;
			if (!charge(ops, ram)) return null;
			var boxes = a.dBoxes;
			var vals = new Object[n];
			for (int i = 0; i < n; i++) {
				Object v = src[i];
				if (boxes != null) {
					var b = boxes[i];
					if (b != null) v = b.mValue;
				}
				if (v instanceof LegacyArrayLeekValue sub) {
					var c = freeze(sub, depth + 1);
					if (c == null) return null;
					ops += c.ops;
					ram += c.ram;
					v = c;
				} else if (v instanceof Snap c) {
					if (!charge(c.ops, c.ram)) return null;
					c.shared = true;
					ops += c.ops;
					ram += c.ram;
				} else if (!(v == null || v instanceof Number || v instanceof Boolean || v instanceof String
						|| v instanceof FunctionLeekValue)) {
					return null; // copiée autrement que telle quelle (Box, tableau v4, map, objet…) : pas en v1
				}
				vals[i] = v;
			}
			return new Snap(vals, ops, ram);
		}
	}

	/** Opérations par case de la copie d'origine (set puis denseInsert), cumulées pour k = 1..n. */
	private static long cellsOperations(int n) {
		if (n < CELLS_OPERATIONS.length) return CELLS_OPERATIONS[n];
		long ops = CELLS_OPERATIONS[CELLS_OPERATIONS.length - 1];
		for (int k = CELLS_OPERATIONS.length; k <= n; k++) ops += cellOperations(k);
		return ops;
	}

	private static int cellOperations(int k) {
		return ARRAY_CELL_ACCESS_OPERATIONS + 1 + createOperations(k);
	}

	private static final long[] CELLS_OPERATIONS = new long[4096];
	static {
		for (int k = 1; k < CELLS_OPERATIONS.length; k++) CELLS_OPERATIONS[k] = CELLS_OPERATIONS[k - 1] + cellOperations(k);
	}

	/**
	 * L'état où la copie d'origine laisse un tableau de vals.length cases : dense, sans Box, clés 0..n-1, capacité de
	 * initTable(n). Sa RAM (tout le sous-arbre) est comptée à neuf (from null : lazyCopy) ou prise à from (réalisation).
	 */
	private LegacyArrayLeekValue(AI ai, Object[] vals, int ram, RamUsage from) throws LeekRunException {
		this.ai = ai;
		this.ram = from == null ? ai.allocateRAM(this, ram) : ai.transferRAM(from, this, ram);
		int n = vals.length;
		if (n > 0) {
			capacity = tableCapacity(n);
			dVals = vals;
			for (var v : vals) if (v instanceof Snap) dSnaps++;
			if (dSnaps > 0) dBoxes = new Box[n]; // les lectures et écritures passent par le chemin lent (cf cell)
		}
		dLen = n;
		mSize = n;
		mIndex = n;
	}

	/** La case i, un sous-tableau virtuel, devient un vrai tableau (paresseux à son tour). */
	private LegacyArrayLeekValue realize(int i, Snap s) {
		try {
			var vals = s.vals;
			if (s.shared) { // vals reste aussi à l'autre tableau : on le copie, ses sous-tableaux virtuels sont vus deux fois
				vals = vals.clone();
				for (var v : vals) if (v instanceof Snap c) c.shared = true;
			}
			var child = new LegacyArrayLeekValue(ai, vals, (int) s.ram, ram);
			dVals[i] = child;
			snapGone();
			return child;
		} catch (LeekRunException e) {
			throw new IllegalStateException(e); // transferRAM ne lève rien
		}
	}

	/** Toutes les cases virtuelles réalisées (avant un code qui lit dVals directement). */
	private void realizeAll() {
		if (dSnaps == 0) return;
		for (int i = 0; i < dLen; i++) {
			if (dVals[i] instanceof Snap s) realize(i, s);
		}
	}

	/**
	 * La case i va être écrasée : un sous-tableau virtuel qu'elle portait devient inaccessible. Sa RAM est rendue au
	 * prochain GC, comme celle de la copie d'origine qui ne serait plus référencée.
	 */
	private void dropCell(int i) {
		if (dVals[i] instanceof Snap s) {
			snapGone();
			ai.transferRAM(ram, new Object(), (int) s.ram);
		}
	}

	/** Une case virtuelle de moins ; à la dernière, sans Box de case, les accès reprennent le chemin rapide. */
	private void snapGone() {
		if (--dSnaps > 0) return;
		for (var b : dBoxes) if (b != null) return;
		dBoxes = null;
	}

	/** Element.value.set(value) d'une case existante. */
	private void setCell(int i, Object value) throws LeekRunException {
		if (dBoxes != null) {
			setCellSlow(i, value);
			return;
		}
		dVals[i] = Box.setValue(ai, value);
	}

	private void setCellSlow(int i, Object value) throws LeekRunException {
		var b = dBoxes[i];
		if (b != null) {
			b.set(value);
			return;
		}
		value = Box.setValue(ai, value);
		dropCell(i);
		dVals[i] = value;
	}

	/** Element.value.setRef(value) d'une case existante. */
	private void setCellRef(int i, Object value) throws LeekRunException {
		if (dBoxes != null) {
			var b = dBoxes[i];
			if (b != null) {
				b.setRef(value);
				return;
			}
		}
		value = Box.refValue(value);
		if (dBoxes != null) dropCell(i);
		dVals[i] = value;
	}

	/** La Box de la case, créée à la demande (son opération a été comptée à la création de la case). */
	private Box boxAt(int i) {
		if (dBoxes != null) {
			var b = dBoxes[i];
			if (b != null) return b;
		}
		var b = new Box(ai);
		b.mValue = cell(i); // réalise une case virtuelle, ce qui peut rendre dBoxes à null
		if (dBoxes == null) dBoxes = new Box[dVals.length];
		dVals[i] = null;
		dBoxes[i] = b;
		return b;
	}

	/**
	 * createElement(ai, key, value) puis son chaînage à la position pos, dans l'ordre de newElement : RAM (un
	 * dépassement laisse le tableau intact), capacité, taille, opération vérifiée du constructeur de la Box, index
	 * suivant, opérations de création. Si l'opération de la Box lève, la table d'origine garde mSize augmenté d'une
	 * case qui n'existe pas : on matérialise dans cet état.
	 */
	private void denseInsert(AI ai, int pos, long key, Object value) throws LeekRunException {
		ai.increaseRAM(ram, ELEMENT_RAM);
		if (mSize >= capacity) capacity = Math.max(START_CAPACITY, capacity * 2);
		mSize++;
		try {
			ai.ops(1);
			value = Box.initialValue(ai, value);
		} catch (Throwable t) {
			materialize();
			throw t;
		}
		int n = dLen;
		if (n == dVals.length) {
			int length = Math.max(START_CAPACITY, n + (n >> 1));
			dVals = Arrays.copyOf(dVals, length);
			if (dBoxes != null) dBoxes = Arrays.copyOf(dBoxes, length);
		}
		if (pos < n) {
			System.arraycopy(dVals, pos, dVals, pos + 1, n - pos);
			if (dBoxes != null) {
				System.arraycopy(dBoxes, pos, dBoxes, pos + 1, n - pos);
				dBoxes[pos] = null;
			}
		}
		dVals[pos] = value;
		dLen = n + 1;
		dShape++;
		if (key >= mIndex) mIndex = key + 1;
		ai.opsNoCheck(createOperations(mSize));
	}

	/** destroyElement + décrochage de la case i (sans reindex) ; rend sa valeur. */
	private Object denseRemove(int i) {
		var value = cell(i);
		mSize--;
		ai.decreaseRAM(ram, ELEMENT_RAM);
		int n = dLen - 1;
		System.arraycopy(dVals, i + 1, dVals, i, n - i);
		dVals[n] = null;
		if (dBoxes != null) {
			System.arraycopy(dBoxes, i + 1, dBoxes, i, n - i);
			dBoxes[n] = null;
		}
		dLen = n;
		dShape++;
		return value;
	}

	private static void reverseCells(Object[] cells, int n) {
		for (int i = 0, j = n - 1; i < j; i++, j--) {
			var t = cells[i];
			cells[i] = cells[j];
			cells[j] = t;
		}
	}

	/** reindex() d'un tableau dense : les clés sont déjà 0..n-1, aucun seau ne dépasse 2 maillons pendant le déplacement. */
	private void denseReindex(AI ai) {
		dShape++; // suit un retrait, un ajout ou une permutation
		ai.opsNoCheck(mSize);
		mIndex = dLen;
	}

	/**
	 * Avant un changement de structure autre qu'un ajout en fin (suppression, décalage, tri) : un itérateur dense
	 * ouvert doit suivre les pointeurs de la table, on matérialise. Vrai si le tableau est toujours dense.
	 */
	private boolean denseStructural() {
		if (dOpenIters > 0) materialize();
		return dVals != null;
	}

	/** Passe en mode table pour toujours : mêmes Element, Box, table et ordre. Sans opération ni RAM. */
	public void materialize() {
		if (dVals != null) materializeDense();
	}

	private void materializeDense() {
		realizeAll();
		var vals = dVals;
		var boxes = dBoxes;
		int n = dLen;
		dShape++;
		dVals = null;
		dBoxes = null;
		dLen = 0;
		if (capacity > 0) mTable = new Element[capacity];
		var elements = dOpenIters > 0 ? new Element[n] : null;
		for (int i = 0; i < n; i++) {
			Element e = new Element();
			Long key = keyOf(i);
			e.key = key;
			e.hash = key.hashCode();
			e.numeric = true;
			Box b = boxes != null ? boxes[i] : null;
			if (b == null) {
				b = new Box(ai);
				b.mValue = vals[i];
			}
			e.value = b;
			int index = getIndex(e.hash);
			e.hashNext = mTable[index];
			mTable[index] = e;
			pushElement(e);
			if (elements != null) elements[i] = e;
		}
		dSnapshot = elements;
	}

	/**
	 * Trie les cases comme Collections.sort trie la liste des Element (ArrayList.sort : Arrays.sort sur le
	 * tableau, même TimSort, donc mêmes comparaisons et même ordre final). Sur une copie : une exception du tri
	 * (comparateur incohérent) laisse le tableau intact, comme la liste chaînée d'origine.
	 */
	private void sortCells(Comparator<Object> c) {
		realizeAll();
		if (dBoxes == null) {
			var sorted = Arrays.copyOf(dVals, dVals.length);
			Arrays.sort(sorted, 0, dLen, c);
			dVals = sorted;
		} else {
			var perm = identityPermutation();
			Arrays.sort(perm, (x, y) -> c.compare(cell(x), cell(y)));
			applyPermutation(perm);
		}
	}

	private Integer[] identityPermutation() {
		var perm = new Integer[dLen];
		for (int i = 0; i < dLen; i++) perm[i] = i;
		return perm;
	}

	/** La case i reçoit l'ancienne case perm[i], avec sa Box. */
	private void applyPermutation(Integer[] perm) {
		dShape++;
		var vals = new Object[dVals.length];
		var boxes = dBoxes != null ? new Box[dBoxes.length] : null;
		for (int i = 0; i < dLen; i++) {
			vals[i] = dVals[perm[i]];
			if (boxes != null) boxes[i] = dBoxes[perm[i]];
		}
		dVals = vals;
		dBoxes = boxes;
	}

	public LegacyArrayLeekValue(AI ai) throws LeekRunException {
		this.ai = ai;
		this.ram = ai.allocateRAM(this, BASE_RAM);
	}

	public void rebind(AI ai, Set<Object> visited) {
		if (!visited.add(this)) return;
		// Les Box existantes gardent l'IA d'avant (Box.rebind n'est pas appelé) : on les crée avec elle
		materialize();
		this.ai = ai;
		for (var entry : this) {
			LeekOperations.rebind(ai, entry.getKey(), visited);
			LeekOperations.rebind(ai, entry.getValue(), visited);
		}
	}

	public LegacyArrayLeekValue(AI ai, Object values[]) throws LeekRunException {
		this(ai, values, false);
	}

	public LegacyArrayLeekValue(AI ai, Object values[], boolean isKeyValue) throws LeekRunException {
		this.ai = ai;
		this.ram = ai.allocateRAM(this, BASE_RAM);
		// 'if (capacity > 0)' était toujours faux (capacity = 0 par défaut) —
		// le check voulu était la taille des values. Pré-dimensionne la hash
		// table pour éviter plusieurs growCapacity (O(log N) re-hashings) lors
		// de la construction depuis un Object[].
		if (values.length > 0) {
			initTable(ai, values.length);
		}
		if (isKeyValue) {
			int i = 0;
			while (i < values.length) {
				setForSet(getOrCreateForSet(ai, values[i]), values[i + 1]);
				i += 2;
			}
		} else {
			for (int i = 0; i < values.length; i++) {
				pushNoClone(ai, values[i]);
			}
		}
	}

	public LegacyArrayLeekValue(AI ai, LegacyArrayLeekValue array, int level) throws LeekRunException {
		this.ai = ai;
		this.ram = ai.allocateRAM(this, BASE_RAM);
		boolean v2plus = ai.getVersion() >= 2;
		if (array.dVals != null) {
			if (array.dLen > 0) {
				initTable(ai, array.size());
				if (dVals != null) dVals = new Object[array.dLen];
			}
			for (int i = 0; i < array.dLen; i++) {
				set(ai, (long) i, copyValue(ai, array.cell(i), level, v2plus));
			}
			return;
		}
		if (array.size() > 0) {
			initTable(ai, array.size());
			Element e = array.mHead;
			while (e != null) {
				set(ai, e.key, copyValue(ai, e.value.get(), level, v2plus));
				e = e.next;
			}
		}
	}

	/** Valeur d'une case copiée : profondeur level en v2+, un niveau en v1. */
	private static Object copyValue(AI ai, Object v, int level, boolean v2plus) throws LeekRunException {
		if (v2plus) return level == 1 ? v : LeekOperations.clone(ai, v, level - 1);
		return LeekOperations.clone(ai, v);
	}

	public Object put(Object keyValue, Object value) throws LeekRunException {
		// ai.ops(1);
		var key = transformKey(ai, keyValue);
		if (ai.getVersion() == 1) {
			value = LeekOperations.clone(ai, value);
		}
		set(ai, key, value);
		return value;
	}

	/** put(Long, …) sans emballer la clé tant qu'elle existe : mêmes opérations dans le même ordre (cf set). */
	public Object putLong(long key, Object value) throws LeekRunException {
		if (ai.getVersion() == 1) {
			value = LeekOperations.clone(ai, value);
		}
		set(ai, key, value);
		return value;
	}

	public Object put_inc(AI ai, Object key) throws LeekRunException {
		return getOrCreate(ai, key).increment();
	}

	public Object put_pre_inc(AI ai, Object key) throws LeekRunException {
		return getOrCreate(ai, key).pre_increment();
	}

	public Object put_dec(AI ai, Object key) throws LeekRunException {
		return getOrCreate(ai, key).decrement();
	}

	public Object put_pre_dec(AI ai, Object key) throws LeekRunException {
		return getOrCreate(ai, key).pre_decrement();
	}

	public Object put_add_eq(AI ai, Object key, Object value) throws LeekRunException {
		return getOrCreate(ai, key).add_eq(value);
	}

	public Object put_sub_eq(AI ai, Object key, Object value) throws LeekRunException {
		return getOrCreate(ai, key).sub_eq(value);
	}

	public Object put_mul_eq(AI ai, Object key, Object value) throws LeekRunException {
		return getOrCreate(ai, key).mul_eq(value);
	}

	public Object put_pow_eq(AI ai, Object key, Object value) throws LeekRunException {
		return getOrCreate(ai, key).pow_eq(value);
	}

	public Object put_div_eq(AI ai, Object key, Object value) throws LeekRunException {
		return getOrCreate(ai, key).div_eq(value);
	}

	public Object put_intdiv_eq(AI ai, Object key, Object value) throws LeekRunException {
		return getOrCreate(ai, key).intdiv_eq(value);
	}

	public Object put_mod_eq(AI ai, Object key, Object value) throws LeekRunException {
		return getOrCreate(ai, key).mod_eq(value);
	}

	public Object put_bor_eq(AI ai, Object key, Object value) throws LeekRunException {
		return getOrCreate(ai, key).bor_eq(value);
	}

	public Object put_band_eq(AI ai, Object key, Object value) throws LeekRunException {
		return getOrCreate(ai, key).band_eq(value);
	}

	public Object put_bxor_eq(AI ai, Object key, Object value) throws LeekRunException {
		return getOrCreate(ai, key).bxor_eq(value);
	}

	public Object put_shl_eq(AI ai, Object key, Object value) throws LeekRunException {
		return getOrCreate(ai, key).shl_eq(value);
	}

	public Object put_shr_eq(AI ai, Object key, Object value) throws LeekRunException {
		return getOrCreate(ai, key).shr_eq(value);
	}

	public Object put_ushr_eq(AI ai, Object key, Object value) throws LeekRunException {
		return getOrCreate(ai, key).ushr_eq(value);
	}

	public Object put_coalesce_eq(AI ai, Object key, Object value) throws LeekRunException {
		var box = getOrCreate(ai, key);
		return box.coalesce_eq(value);
	}

	private Object transformKey(AI ai, Object key) throws LeekRunException {
		// Long est le cas largement majoritaire (index numérique) ; check en premier
		if (key instanceof Long) return key;
		if (key instanceof String || key instanceof ObjectLeekValue || key instanceof NativeObjectLeekValue) {
			return key;
		}
		return ai.longint(key);
	}

	public Object get(int value) throws LeekRunException {
		return get((long) value);
	}

	public Object remove(AI ai, long index) throws LeekRunException {
		int numMoved = size() - (int) index - 1;
		ai.ops(1 + Math.max(0, numMoved));
		return removeIndex(ai, (int) index);
	}

	public Object removeKey(AI ai, Object key) throws LeekRunException {
		ai.ops(1 + size());
		remove(ai, transformKey(ai, key));
		return null;
	}

	public Object shuffle(AI ai) throws LeekRunException {
		sort(ai, RANDOM);
		return null;
	}

	public String join(AI ai, String sep) throws LeekRunException {
		ai.ops(1 + size() * 2);
		StringBuilder sb = new StringBuilder();
		boolean first = true;
		for (var val : this) {
			if (!first)
				sb.append(sep);
			else
				first = false;
			sb.append(ai.string(val.getValue()));
			ai.checkStringLength(sb.length());
		}
		return ai.builtString(sb);
	}

	public String export(AI ai, Set<Object> visited) throws LeekRunException {
		visited.add(this);
		return toString(ai, visited, true);
	}

	public String string(AI ai, Set<Object> visited) throws LeekRunException {
		visited.add(this);
		return toString(ai, visited, false);
	}

	public boolean equals(AI ai, Object comp) throws LeekRunException {
		if (comp instanceof LegacyArrayLeekValue) {
			return equals(ai, ((LegacyArrayLeekValue) comp));
		} else if (size() == 1) { // Si y'a un seul élément dans le tableau
			var firstValue = firstValue();
			if (firstValue == null && comp == null) {
				return ai.getVersion() == 1; // Bug in LS1, [null] == null
			}
			return ai.eq(firstValue, comp);
		} else if (comp instanceof Boolean) {
			return ai.bool(comp) == ai.bool(this);
		} else if (comp instanceof String s) {
			boolean thisBool = ai.bool(this);
			if (s.equals("false") && !thisBool) return true;
			if (s.equals("true") && thisBool) return true;
			if (s.isEmpty() && size() == 0) return true;
		} else if (comp instanceof Number n) {
			if (size() == 0 && n.intValue() == 0)
				return true;
		}
		return false;
	}

	public Object add_eq(AI ai, Object value) throws LeekRunException {
		if (value instanceof LegacyArrayLeekValue) {
			var iterator = ((LegacyArrayLeekValue) value).iterator();
			while (iterator.hasNext()) {
				var k = iterator.key();
				if (k instanceof String) {
					// Pas besoin d'ai.string() — c'est déjà une String.
					setForSet(getOrCreateForSet(ai, k), iterator.getValue(ai));
				} else if (k instanceof ObjectLeekValue || k instanceof NativeObjectLeekValue) {
					setForSet(getOrCreateForSet(ai, ai.string(iterator.getKey(ai))), iterator.getValue(ai));
				} else {
					push(ai, iterator.getValue(ai));
				}
				iterator.next();
			}
		} else {
			push(ai, value);
		}
		return this;
	}

	public ArrayIterator iterator() {
		return new ArrayIterator(this);
	}

	/** iterator().next().getValue() sans ouvrir d'itérateur : NullPointerException sur un tableau vide, comme lui. */
	public Object firstValue() {
		if (dVals != null) {
			if (dLen == 0) throw new NullPointerException();
			return cell(0);
		}
		return mHead.getValue();
	}

	public Iterator<Object> getReversedIterator() {
		return reversedIterator();
	}

	public Object toJSON(AI ai) throws LeekRunException {
		return toJSON(ai, new HashSet<>());
	}

	public Object toJSON(AI ai, HashSet<Object> visited) throws LeekRunException {
		if (!visited.add(this)) return null;
		try {
			if (isAssociative()) {
				ObjectNode o = Json.createObject();
				var i = iterator();
				while (i.hasNext()) {
					var v = i.getValue(ai);
					o.putPOJO(i.key().toString(), ai.toJSON(v, visited));
					i.next();
				}
				return o;
			} else {
				var a = Json.createArray();
				for (var entry : this) {
					var v = entry.getValue();
					a.addPOJO(ai.toJSON(v, visited));
				}
				return a;
			}
		} finally {
			visited.remove(this);
		}
	}

	@Override
	public String toString() {
		var sb = new StringBuilder("[");
		boolean first = true;
		var assoc = isAssociative();
		var i = iterator();
		while (i.hasNext()) {
			if (first) first = false;
			else sb.append(", ");
			if (assoc) {
				sb.append(i.key()).append(": ");
			}
			sb.append(i.value());
			i.next();
		}
		return sb.append(']').toString();
	}

	private void initTable(AI ai, int capacity) throws LeekRunException {
		ai.opsNoCheck(initTableOperations(capacity));
		this.capacity = tableCapacity(capacity);
		if (dVals == null) mTable = new Element[this.capacity];
	}

	private void growCapacity(AI ai) throws LeekRunException {

		// On garde les Elements et leurs Boxes existants, on rebuild
		// uniquement la hash table — la chaîne mHead/mEnd reste valide.
		// Avant : set() recréait Element + Box par entrée (2 allocs × N).
		this.capacity = Math.max(START_CAPACITY, capacity * 2);
		mTable = new Element[this.capacity];
		Element e = mHead;
		while (e != null) {
			e.hashNext = null;
			addToHashMap(ai, e);
			e = e.next;
		}
	}

	/**
	 * Retourne le nombre d'éléments dans le tableau
	 *
	 * @return Nombre d'éléments
	 */
	public int size() {
		return mSize;
	}

	public long count(AI ai) {
		return mSize;
	}

	/**
	 * Retourne la valeur à pour une clé donnée
	 *
	 * @param key
	 *            Clé dont on veut la valeur
	 * @return Valeur à la clé donnée
	 * @throws LeekRunException
	 */
	public Object get(Object keyValue) throws LeekRunException {
		var key = transformKey(ai, keyValue);
		if (dVals != null) {
			ai.opsNoCheck(ARRAY_CELL_ACCESS_OPERATIONS);
			if (key instanceof Long l) return l >= 0 && l < dLen ? cell((int) (long) l) : null;
			return null; // une clé non entière n'égale aucune clé Long, sans opération (valueEquals)
		}
		Element e = getElement(ai, key);
		return e == null ? null : e.value.get();
	}

	/** get(Long) sans emballer la clé : mêmes opérations, même parcours du seau (cf findElement). */
	public Object getLong(long key) throws LeekRunException {
		if (dVals != null) {
			ai.opsNoCheck(ARRAY_CELL_ACCESS_OPERATIONS);
			return key >= 0 && key < dLen ? cell((int) key) : null;
		}
		Element e = getElement(ai, key);
		return e == null ? null : e.value.get();
	}

	/** Valeur à une clé déjà normalisée (Long ou String), sans coût (cf AI.put_coalesce_needed). */
	public Object getWithoutOperations(Object key) {
		if (dVals != null) {
			return key instanceof Long l && l >= 0 && l < dLen ? cell((int) (long) l) : null;
		}
		Element e = findElement(null, key);
		return e == null ? null : e.value.get();
	}

	public Box getBox(AI ai, Object keyValue) throws LeekRunException {
		var key = transformKey(ai, keyValue);
		if (dVals != null) {
			ai.opsNoCheck(ARRAY_CELL_ACCESS_OPERATIONS);
			if (key instanceof Long l && l >= 0 && l < dLen) return boxAt((int) (long) l);
			return new Box(ai);
		}
		Element e = getElement(ai, key);
		return e == null ? new Box(ai) : e.value;
	}

	/** Les boucles d'inArray (==) et de search (===) d'un tableau dense, mêmes opérations : la case trouvée ou -1. */
	private int denseIndexOf(AI ai, Object value, boolean strict) throws LeekRunException {
		ai.opsNoCheck(1);
		for (int i = 0; i < dLen; i++) {
			if (strict ? ai.equals_equals(cell(i), value) : ai.eq(cell(i), value)) {
				ai.ops(i);
				return i;
			}
		}
		ai.ops(size());
		return -1;
	}

	/** La boucle de search(value, pos) et de removeElement d'un tableau dense (sans opération) : la case ou -1. */
	private int denseFind(AI ai, Object value, int valueType, long from) throws LeekRunException {
		for (int p = (int) Math.max(0, Math.min(from, dLen)); p < dLen; p++) {
			Object v = cell(p);
			if (LeekValueManager.getType(v) == valueType && ai.eq(v, value)) return p;
		}
		return -1;
	}

	/**
	 * Vérifie si le tableau contient une valeur donnée
	 *
	 * @param value
	 *            Valeur à rechercher
	 * @return True si la valeur existe dans le tableau
	 * @throws LeekRunException
	 */
	public boolean inArray(AI ai, Object value) throws LeekRunException {
		if (dVals != null) return denseIndexOf(ai, value, false) >= 0;
		ai.opsNoCheck(1);
		Element e = mHead;
		int i = 0;
		while (e != null) {
			if (ai.eq(e.value.get(), value)) {
				ai.ops(i);
				return true;
			}
			e = e.next;
			i++;
		}
		ai.ops(size());
		return false;
	}

	public Object search(AI ai, Object value) throws LeekRunException {
		if (dVals != null) {
			int i = denseIndexOf(ai, value, true);
			return i < 0 ? null : keyOf(i);
		}
		ai.opsNoCheck(1);
		Element e = mHead;
		int i = 0;
		while (e != null) {
			if (ai.equals_equals(e.value.get(), value)) {
				ai.ops(i);
				return e.key;
			}
			e = e.next;
			i++;
		}
		ai.ops(size());
		return null;
	}

	/**
	 * Retourne la clé associé à une valeur
	 *
	 * @param value
	 *            Valeur à rechercher
	 * @param pos
	 * @return Clé associée à la valeur ou null si la valeur n'existe pas
	 * @throws LeekRunException
	 */
	public Object search(AI ai, Object value, long pos) throws LeekRunException {
		int valueType = LeekValueManager.getType(value);
		if (dVals != null) {
			int p = denseFind(ai, value, valueType, pos);
			return p < 0 ? null : keyOf(p);
		}
		Element e = mHead;
		int p = 0;
		while (e != null) {
			if (p >= pos) {
				// Cache e.value.get() — utilisé pour le type check ET pour eq.
				Object v = e.value.get();
				if (LeekValueManager.getType(v) == valueType && ai.eq(v, value)) {
					return e.key;
				}
			}
			e = e.next;
			p++;
		}
		return null;
	}

	public boolean operatorIn(Object value) throws LeekRunException {
		return search(ai, value) != null;
	}

	public Object removeIndex(AI ai, int index) throws LeekRunException {
		if (index >= mSize)
			return null;
		if (dVals != null) {
			if (index < 0) return null;
			if (denseStructural()) {
				var value = denseRemove(index);
				denseReindex(ai);
				return value;
			}
		}
		Element e = mHead;
		int p = 0;
		while (e != null) {
			if (p == index) {
				// Suppression inline : on a déjà l'Element, pas besoin de
				// re-walker via getElement(ai, e.key) comme remove(ai, key) le ferait.
				destroyElement(e);
				removeFromHashmap(ai, e);
				unlink(e);
				reindex(ai);
				return e.value.get();
			}
			e = e.next;
			p++;
		}
		return null;
	}

	/**
	 * Supprime un objet par sa clé
	 *
	 * @param key
	 *            Clé à supprimer
	 * @throws LeekRunException
	 */
	public void remove(AI ai, Object key) throws LeekRunException {
		if (dVals != null) {
			if (!(key instanceof Long l) || l < 0 || l >= dLen) {
				ai.opsNoCheck(ARRAY_CELL_ACCESS_OPERATIONS); // absente
				return;
			}
			// La dernière case s'enlève sans trou (mIndex ne bouge pas, comme dans la table)
			if (l == dLen - 1 && denseStructural()) {
				ai.opsNoCheck(ARRAY_CELL_ACCESS_OPERATIONS);
				denseRemove(dLen - 1);
				return;
			}
			materialize();
		}
		Element e = getElement(ai, key);
		if (e == null)
			return;

		destroyElement(e);
		removeFromHashmap(ai, e);
		unlink(e);
	}

	public Object arrayMin(AI ai) throws LeekRunException {
		ai.ops(1 + 2 * size());
		if (size() == 0) return null;
		var iterator = iterator();
		Object min_c = iterator.next().getValue();
		while (iterator.hasNext()) {
			var value = iterator.next().getValue();
			if (LeekValueComparator.compareAsc(value, min_c) < 0) {
				min_c = value;
			}
		}
		return LeekOperations.clone(ai, min_c);
	}


	public Object arrayMax(AI ai) throws LeekRunException {
		ai.ops(1 + 2 * size());
		if (size() == 0) return null;
		var iterator = iterator();
		Object max_c = iterator.next().getValue();
		while (iterator.hasNext()) {
			var value = iterator.next().getValue();
			if (LeekValueComparator.compareAsc(value, max_c) > 0) {
				max_c = value;
			}
		}
		return LeekOperations.clone(ai, max_c);
	}

	/**
	 * Trie le tableau
	 *
	 * @throws LeekRunException
	 */
	public Object sort(AI ai) throws LeekRunException {
		return sort(ai, ASC);
	}

	/**
	 * Trie le tableau
	 *
	 * @param comparator
	 * @throws LeekRunException
	 */
	public Object sort(AI ai, long comparator) throws LeekRunException {
		ai.ops(1 + (int) (5 * size() * Math.log(size())));
		if (mSize == 0) {
			return null;
		}
		if (dVals != null) {
			// Clés déjà croissantes : le tri stable par clé ne change rien, et il n'est pas suivi d'un reindex
			if (comparator == ASC_K) return null;
			if ((comparator == ASC || comparator == DESC || comparator == RANDOM) && denseStructural()) {
				if (comparator == RANDOM) {
					// Mêmes échanges que Collections.shuffle sur la liste des Element
					var random = new Random(ai.getRandom().getInt(0, Integer.MAX_VALUE - 1));
					if (dBoxes == null) {
						Collections.shuffle(Arrays.asList(dVals).subList(0, dLen), random);
					} else {
						var perm = identityPermutation();
						Collections.shuffle(Arrays.asList(perm), random);
						applyPermutation(perm);
					}
				} else {
					boolean asc = comparator == ASC;
					Comparator<Object> c;
					if (ai.getVersion() == 1) {
						var cmp = asc ? ElementComparatorV1.ASC_COMPARATOR : ElementComparatorV1.DESC_COMPARATOR;
						c = cmp::compareValues;
					} else {
						var cmp = asc ? ElementComparator.ASC_COMPARATOR : ElementComparator.DESC_COMPARATOR;
						c = cmp::compareValues;
					}
					sortCells(c);
				}
				denseReindex(ai);
				return null;
			}
		}
		materialize();
		// System.out.println("sort " + comparator);
		// création de la liste
		List<Element> liste = new ArrayList<Element>(mSize);
		Element elem = mHead;
		while (elem != null) {
			liste.add(elem);
			elem = elem.next;
		}
		// Trie de la liste
		if (comparator == RANDOM) {
			Collections.shuffle(liste, new Random(ai.getRandom().getInt(0, Integer.MAX_VALUE - 1)));
		} else if (comparator == ASC_K || comparator == DESC_K) {
			Collections.sort(liste, comparator == ASC_K ? KeyComparator.ASC_COMPARATOR : KeyComparator.DESC_COMPARATOR);
		} else {
			boolean asc = comparator == ASC || comparator == ASC_A;
			if (ai.getVersion() == 1) {
				Collections.sort(liste, asc ? ElementComparatorV1.ASC_COMPARATOR : ElementComparatorV1.DESC_COMPARATOR);
			} else {
				Collections.sort(liste, asc ? ElementComparator.ASC_COMPARATOR : ElementComparator.DESC_COMPARATOR);
			}
		}

		// Mise en place de la liste
		mHead = liste.get(0);
		Element prev = null;
		for (int i = 0; i < liste.size(); i++) {
			Element cur = liste.get(i);
			if (prev != null)
				prev.next = cur;
			cur.prev = prev;
			prev = cur;
		}
		prev.next = null;
		mEnd = prev;
		if (comparator == ASC || comparator == RANDOM || comparator == DESC) {
			this.reindex(ai);
		}
		return null;
	}

	/**
	 * Trie le tableau
	 *
	 * @param comparator
	 * @throws LeekRunException
	 */
	public void sort(AI ai, Comparator<Element> comparator) throws LeekRunException {
		materialize();
		if (mSize == 0)
			return;

		Element e = mHead;
		boolean isInOrder = true;
		var value = 0l;
		while (e != null) {
			if (!(e.key instanceof Long) || (Long) e.key != value) {
				isInOrder = false;
				break;
			}
			value++;
			e = e.next;
		}

		// création de la liste
		List<Element> liste = new ArrayList<Element>(mSize);
		Element elem = mHead;
		while (elem != null) {
			liste.add(elem);
			elem = elem.next;
		}

		// Tri de la liste
		Collections.sort(liste, comparator);

		// Mise en place de la liste
		mHead = liste.get(0);
		Element prev = null;
		for (int i = 0; i < liste.size(); i++) {
			Element cur = liste.get(i);
			if (prev != null)
				prev.next = cur;
			cur.prev = prev;
			prev = cur;
		}
		prev.next = null;
		mEnd = prev;
		if (isInOrder)
			reindex(ai);
	}

	/**
	 * sort(ai, Comparator) d'un tableau dense tout juste cloné (personne d'autre ne le voit) : la fonction reçoit
	 * les mêmes valeurs et clés, dans le même ordre d'appels ; les clés étaient 0..n-1 dans l'ordre, d'où le reindex.
	 */
	private void denseSortWith(AI ai, FunctionLeekValue function, boolean withKeys) throws LeekRunException {
		if (mSize == 0) return;
		var perm = identityPermutation();
		Arrays.sort(perm, (x, y) -> {
			try {
				if (withKeys) return ai.integer(function.run(ai, null, (long) x, cell(x), (long) y, cell(y)));
				return ai.integer(function.run(ai, null, cell(x), cell(y)));
			} catch (Exception e) {
				throw new RuntimeException(e);
			}
		});
		applyPermutation(perm);
		denseReindex(ai);
	}

	public LegacyArrayLeekValue arraySort_v1_3(AI ai) throws LeekRunException {
		ai.ops(1 + (int) (5 * size() * Math.log(size())));

		var array = (LegacyArrayLeekValue) LeekOperations.clone(ai, this);

		array.sort(ai);
		return array;
	}

	public LegacyArrayLeekValue arraySort_v1_3(AI ai, final FunctionLeekValue function) throws LeekRunException {
		ai.ops(1 + (int) (5 * size() * Math.log(size())));
		try {
			int nb = function.getArgumentsCount();
			if (nb == 2) {
				var array = (LegacyArrayLeekValue) LeekOperations.clone(ai, this);
				if (array.dVals != null) {
					array.denseSortWith(ai, function, false);
					return array;
				}
				array.sort(ai, new Comparator<Element>() {
					@Override
					public int compare(Element o1, Element o2) {
						try {
							return ai.integer(function.run(ai, null, o1.getValue(), o2.getValue()));
						} catch (Exception e) {
							throw new RuntimeException(e);
						}
					}
				});
				return array;
			} else if (nb == 4) {
				var array = (LegacyArrayLeekValue) LeekOperations.clone(ai, this);
				if (array.dVals != null) {
					array.denseSortWith(ai, function, true);
					return array;
				}
				array.sort(ai, new Comparator<Element>() {
					@Override
					public int compare(Element o1, Element o2) {
						try {
							return ai.integer(function.run(ai, null, o1.getKey(), o1.getValue(), o2.getKey(), o2.getValue()));
						} catch (Exception e) {
							throw new RuntimeException(e);
						}
					}
				});
				return array;
			}
		} catch (RuntimeException e) {
			if (e.getCause() instanceof LeekRunException) {
				throw (LeekRunException) e.getCause();
			}
		}
		return null;
	}

	/**
	 * Inverse l'ordre
	 *
	 * @throws LeekRunException
	 */
	public Object reverse(AI ai) throws LeekRunException {
		ai.ops(1 + size());
		if (mSize == 0) {
			return null;
		}
		if (dVals != null && denseStructural()) {
			reverseCells(dVals, dLen);
			if (dBoxes != null) reverseCells(dBoxes, dLen);
			denseReindex(ai);
			return null;
		}
		Element prev = null;
		Element current = mEnd;
		Element tmp;
		while (current != null) {
			// Fin de liste
			if (prev == null) {
				mHead = current;
			} else {
				prev.next = current;
			}
			tmp = prev;
			prev = current;
			current = current.prev;
			prev.prev = tmp;
		}
		prev.next = null;
		mEnd = prev;

		reindex(ai);
		return null;
	}

	public Object assocReverse(AI ai) throws LeekRunException {
		ai.ops(1 + size());
		if (mSize == 0)
			return null;
		if (dVals != null && dLen == 1) return null; // un seul élément : ni l'ordre ni les clés ne changent
		materialize();
		Element prev = null;
		Element current = mEnd;
		Element tmp;
		while (current != null) {
			// Fin de liste
			if (prev == null) {
				mHead = current;
			} else {
				prev.next = current;
			}
			tmp = prev;
			prev = current;
			current = current.prev;
			prev.prev = tmp;
		}
		prev.next = null;
		mEnd = prev;
		return null;
	}

	public Object removeElement(AI ai, Object value) throws LeekRunException {
		ai.ops(1 + size());
		int valueType = LeekValueManager.getType(value);
		if (dVals != null) {
			int found = denseFind(ai, value, valueType, 0);
			if (found < 0) return null;
			// La dernière case s'enlève sans trou ; sinon la clé manquera : mode table
			if (found == dLen - 1 && denseStructural()) {
				denseRemove(found);
				return null;
			}
			materialize();
			Element e = mHead;
			for (int i = 0; i < found; i++) e = e.next;
			removeFromHashmap(ai, e);
			destroyElement(e);
			unlink(e);
			return null;
		}
		Element e = mHead;
		while (e != null) {
			Object v = e.value.get();
			if (LeekValueManager.getType(v) == valueType && ai.eq(v, value)) {
				// On a notre élément à supprimer
				// On l'enleve de la HashMap
				removeFromHashmap(ai, e);
				destroyElement(e);
				unlink(e);
				return null;
			}
			e = e.next;
		}
		return null;
	}

	/**
	 * Ajouter un élément à la fin du array
	 *
	 * @param value
	 *            Element à ajouter
	 * @throws LeekRunException
	 */
	public Object push(AI ai, Object value) throws LeekRunException {
		if (ai.getVersion() == 1) {
			value = LeekOperations.clone(ai, value);
		}
		return pushNoClone(ai, value);
	}

	public Object pushNoClone(AI ai, Object value) throws LeekRunException {
		if (dVals != null) {
			if (mIndex == dLen) {
				denseInsert(ai, dLen, mIndex, value);
				return null;
			}
			materialize();
		}
		var key = Long.valueOf(mIndex);
		Element e = createElement(ai, key, value);
		pushElement(e);
		return null;
	}

	public Object pushAll(AI ai, LegacyArrayLeekValue other) throws LeekRunException {
		ai.ops(1 + other.size());
		// Hoist le clone v1 hors de la boucle (push() le faisait par iter)
		if (ai.getVersion() == 1) {
			for (var value : other) {
				pushNoClone(ai, LeekOperations.clone(ai, value.getValue()));
			}
		} else {
			for (var value : other) {
				pushNoClone(ai, value.getValue());
			}
		}
		return null;
	}

	/**
	 * Ajouter un élément au début du array (décale les index numériques)
	 *
	 * @param value
	 *            Element à ajouter
	 * @throws LeekRunException
	 */
	public Object unshift(AI ai, Object value) throws LeekRunException {
		ai.ops(1 + size());
		if (ai.getVersion() == 1) {
			value = LeekOperations.clone(ai, value);
		}
		if (dVals != null && denseStructural()) {
			denseInsert(ai, 0, 0, value);
			denseReindex(ai);
			return null;
		}
		var key = 0l;
		Element e = createElement(ai, key, value);
		unshiftElement(e);
		reindex(ai);
		return null;
	}

	/**
	 * Mettre à jour la valeur pour une clé donnée
	 *
	 * @param key
	 *            Clé (long, Double ou String)
	 * @param value
	 *            Valeur
	 * @throws LeekRunException
	 */
	public void set(AI ai, Object key, Object value) throws LeekRunException {
		if (dVals != null) {
			if (key instanceof Long l) {
				set(ai, (long) l, value);
				return;
			}
			materialize();
		}
		Element e = getElement(ai, key);
		// Si l'élément n'existe pas on le crée
		if (e == null) {
			e = createElement(ai, key, value);
			pushElement(e);
		} else {
			e.value.set(value);
		}
	}

	/** set(ai, Long, value) sans emballer la clé tant qu'elle existe. */
	private void set(AI ai, long key, Object value) throws LeekRunException {
		if (dVals != null) {
			if (key >= 0 && key <= dLen) {
				ai.opsNoCheck(ARRAY_CELL_ACCESS_OPERATIONS);
				if (key < dLen) setCell((int) key, value);
				else denseInsert(ai, dLen, key, value);
				return;
			}
			materialize();
		}
		Element e = getElement(ai, key);
		if (e == null) {
			e = createElement(ai, key, value);
			pushElement(e);
		} else {
			e.value.set(value);
		}
	}

	public Box getOrCreate(AI ai, Object keyValue) throws LeekRunException {
		var key = transformKey(ai, keyValue);
		if (dVals != null) {
			int i = denseSlot(ai, key);
			if (i >= 0) return boxAt(i);
			materialize();
		}
		Element e = getElement(ai, key);
		if (e == null) {
			e = createElement(ai, key, null);
			pushElement(e);
		}
		return e.value;
	}

	/**
	 * getOrCreate(ai, key) suivi plus tard de set(value) sur la Box rendue (setForSet), sans créer de Box sur un
	 * tableau dense : rend alors null et retient la case. La valeur s'évalue entre les deux appels, comme dans
	 * getOrCreate(…).set(…) (même ordre des opérations). Rien ne doit toucher le tableau entre les deux.
	 */
	public Box getOrCreateForSet(AI ai, Object keyValue) throws LeekRunException {
		if (dVals != null) {
			var key = transformKey(ai, keyValue);
			int i = denseSlot(ai, key);
			if (i >= 0) {
				pendingSlot = i;
				pendingShape = dShape;
				return null;
			}
			materialize();
			return getOrCreate(ai, key); // clé déjà normalisée : transformKey la rend telle quelle
		}
		return getOrCreate(ai, keyValue);
	}

	/** Box.set(value) sur la Box rendue par getOrCreateForSet, ou sur la case retenue. */
	public void setForSet(Box box, Object value) throws LeekRunException {
		if (box != null) box.set(value);
		else setCell(pendingSlot(), value);
	}

	/** Box.setRef(value) sur la Box rendue par getOrCreateForSet, ou sur la case retenue. */
	private void setRefForSet(Box box, Object value) throws LeekRunException {
		if (box != null) box.setRef(value);
		else setCellRef(pendingSlot(), value);
	}

	private int pendingSlot() {
		if (dVals == null || pendingShape != dShape) throw new IllegalStateException("tableau modifié entre getOrCreateForSet et setForSet");
		return pendingSlot;
	}

	/**
	 * Partie commune de getOrCreate sur un tableau dense, pour une clé déjà normalisée : accès compté, case créée
	 * (valeur null) si la clé est la suivante. -1, sans rien compter, si la clé sort du mode dense.
	 */
	private int denseSlot(AI ai, Object key) throws LeekRunException {
		if (!(key instanceof Long l) || l < 0 || l > dLen) return -1;
		ai.opsNoCheck(ARRAY_CELL_ACCESS_OPERATIONS);
		int i = (int) (long) l;
		if (i == dLen) denseInsert(ai, i, i, null);
		return i;
	}

	public Box end() {
		if (dVals != null) return dLen == 0 ? null : boxAt(dLen - 1);
		return mEnd == null ? null : mEnd.value;
	}

	public Box start() {
		if (dVals != null) return dLen == 0 ? null : boxAt(0);
		return mHead == null ? null : mHead.value;
	}

	public Object insert(AI ai, Object value, long position) throws LeekRunException {
		int shifted = size() - (int) position;
		ai.ops(1 + Math.max(0, shifted));
		if (position < 0) {
			return null;
		} else if (position >= mSize) {
			push(ai, value);
		} else if (dVals != null && denseStructural()) {
			// Pas de clone v1 ici (seul push clone), comme le code d'origine
			denseInsert(ai, (int) position, position == 0 ? 0 : mIndex, value);
			denseReindex(ai);
			return null;
		} else if (position == 0) {
			var key = 0l;
			Element e = createElement(ai, key, value);
			unshiftElement(e);
			reindex(ai);
			return null;
		} else {
			// On crée notre nouvel élément
			Element e = createElement(ai, mIndex, value);
			// On va rechercher l'élément avant lequel insérer
			Element i = mHead;
			for (int k = 0; k < position; k++)
				i = i.next;

			// On insert l'élément (normalement ça n'est ni la tête ni la queue)
			e.prev = i.prev;
			e.next = i;
			i.prev.next = e;
			i.prev = e;

			// On réindexe
			reindex(ai);
		}
		return null;
	}

	public LegacyArrayLeekValue subArray_v1_3(AI ai, long start, long end) throws LeekRunException {
		ai.ops(1 + Math.max(0, (int) (end - start)));
		if (start < 0 || end < start || end >= size())
			return null;
		LegacyArrayLeekValue retour = new LegacyArrayLeekValue(ai);
		if (dVals != null) {
			for (int i = (int) start; i <= end; i++) {
				retour.push(ai, LeekOperations.clone(ai, cell(i)));
				ai.ops(1);
			}
			return retour;
		}
		int i = 0;
		for (var val : this) {
			if (i > end) break;
			if (i >= start) {
				retour.push(ai, LeekOperations.clone(ai, val.getValue()));
				ai.ops(1);
			}
			i++;
		}
		return retour;
	}

	public boolean isEmpty(AI ai) {
		return size() == 0;
	}

	public Object fill(AI ai, Object value) throws LeekRunException {
		return fill(ai, value, size());
	}

	public Object fill(AI ai, Object value, long size) throws LeekRunException {
		for (long i = 0; i < size; i++) {
			put(i, value);
			ai.ops(3);
		}
		return null;
	}

	public double average(AI ai) throws LeekRunException {
		ai.ops(1 + 2 * size());
		double average = 0;
		for (var val : this) {
			average += ai.real(val.getValue());
		}
		if (average == 0)
			return 0.0;
		return average / size();
	}

	public double sum(AI ai) throws LeekRunException {
		ai.ops(1 + 2 * size());
		double somme = 0;
		for (var val : this) {
			somme += ai.real(val.getValue());
		}
		return somme;
	}

	public Object pop(AI ai) throws LeekRunException {
		return remove(ai, size() - 1);
	}

	public Object shift(AI ai) throws LeekRunException {
		ai.ops(1 + size());
		return removeIndex(ai, 0);
	}

	public Object arrayIter(AI ai, FunctionLeekValue function) throws LeekRunException {
		ai.ops(1 + size());
		if (ai.getVersion() >= 2) {
			var iterator = iterator();
			if (function == null) {
				return null;
			}
			int nb = function.getArgumentsCount();
			if (nb != 1 && nb != 2)
				return null;
			while (iterator.hasNext()) {
				var value = iterator.value();
				if (nb == 1) {
					function.run(ai, null, value);
				} else {
					function.run(ai, null, iterator.getKey(ai), value);
				}
				iterator.next();
			}
			return null;
		} else {
			var iterator = iterator();
			if (function == null) {
				return null;
			}
			int nb = function.getArgumentsCount();
			if (nb != 1 && nb != 2)
				return null;
			while (iterator.hasNext()) {
				var value = iterator.getValueBox();
				if (nb == 1) {
					function.run(ai, null, value);
				} else {
					function.run(ai, null, iterator.getKey(ai), value);
				}
				iterator.next();
			}
			return null;
		}
	}

	public LegacyArrayLeekValue arrayConcat_v1_3(AI ai, LegacyArrayLeekValue other) throws LeekRunException {
		return (LegacyArrayLeekValue) ai.add(this, other);
	}

	public LegacyArrayLeekValue arrayPartition_v1_3(AI ai, FunctionLeekValue function) throws LeekRunException {
		ai.ops(1 + 2 * size());
		if (ai.getVersion() >= 2) {
			var list1 = new LegacyArrayLeekValue(ai);
			var list2 = new LegacyArrayLeekValue(ai);
			int nb = function.getArgumentsCount();
			if (nb != 1 && nb != 2)
				return new LegacyArrayLeekValue(ai);
			ArrayIterator iterator = iterator();
			boolean b;
			while (iterator.hasNext()) {
				var value = iterator.value();
				var key = iterator.getKey(ai);
				if (nb == 1)
					b = ai.bool(function.run(ai, null, value));
				else
					b = ai.bool(function.run(ai, null, key, value));
				var list = b ? list1 : list2;
				list.setForSet(list.getOrCreateForSet(ai, key), iterator.getValue(ai));
				iterator.next();
			}
			return new LegacyArrayLeekValue(ai, new Object[] { list1, list2 }, false);
		} else {
			var list1 = new LegacyArrayLeekValue(ai);
			var list2 = new LegacyArrayLeekValue(ai);
			int nb = function.getArgumentsCount();
			if (nb != 1 && nb != 2)
				return new LegacyArrayLeekValue(ai);
			var iterator = iterator();
			boolean b;
			while (iterator.hasNext()) {
				var value = iterator.getValueBox();
				var key = iterator.getKey(ai);
				if (nb == 1)
					b = ai.bool(function.run(ai, null, value));
				else
					b = ai.bool(function.run(ai, null, key, value));
				var list = b ? list1 : list2;
				list.setForSet(list.getOrCreateForSet(ai, key), iterator.getValue(ai));
				iterator.next();
			}
			return new LegacyArrayLeekValue(ai, new Object[] { list1, list2 }, false);
		}
	}

	public Object arrayFoldLeft(AI ai, FunctionLeekValue function, Object start_value) throws LeekRunException {
		ai.ops(1 + 2 * size());
		Object result = LeekOperations.clone(ai, start_value);
		for (var value : this) {
			result = function.run(ai, null, result, value.getValue());
		}
		return result;
	}

	public Object arrayFoldRight(AI ai, FunctionLeekValue function, Object start_value) throws LeekRunException {
		ai.ops(1 + 2 * size());
		Object result = LeekOperations.clone(ai, start_value);
		var it = getReversedIterator();
		while (it.hasNext()) {
			result = function.run(ai, null, it.next(), result);
		}
		return result;
	}

	public LegacyArrayLeekValue arrayMap_v1_3(AI ai, FunctionLeekValue function) throws LeekRunException {
		ai.ops(1 + 2 * size());
		if (ai.getVersion() >= 2) {
			var retour = new LegacyArrayLeekValue(ai);
			var iterator = iterator();
			int nb = function.getArgumentsCount();
			while (iterator.hasNext()) {
				var value = iterator.value();
				var key = iterator.getKey(ai);
				if (nb >= 2) {
					retour.setForSet(retour.getOrCreateForSet(ai, key), function.run(ai, null, key, value));
				} else {
					retour.setForSet(retour.getOrCreateForSet(ai, key), function.run(ai, null, value));
				}
				iterator.next();
			}
			return retour;
		} else {
			var retour = new LegacyArrayLeekValue(ai);
			var iterator = iterator();
			int nb = function.getArgumentsCount();
			while (iterator.hasNext()) {
				var value = iterator.getValueBox();
				var key = iterator.getKey(ai);
				if (nb >= 2)
					retour.setRefForSet(retour.getOrCreateForSet(ai, key), function.run(ai, null, key, value));
				else
					retour.setRefForSet(retour.getOrCreateForSet(ai, key), function.run(ai, null, value));
				iterator.next();
			}
			return retour;
		}
	}

	public LegacyArrayLeekValue arrayFilter_v1_3(AI ai, FunctionLeekValue function) throws LeekRunException {
		ai.ops(1 + 2 * size());
		if (ai.getVersion() >= 2) {
			var retour = new LegacyArrayLeekValue(ai);
			var iterator = iterator();
			int nb = function.getArgumentsCount();
			if (nb != 1 && nb != 2)
				return retour;
			while (iterator.hasNext()) {
				var value = iterator.value();
				if (nb == 1) {
					if (ai.bool(function.run(ai, null, value))) {
						retour.push(ai, iterator.getValue(ai));
					}
				} else {
					if (ai.bool(function.run(ai, null, iterator.getKey(ai), value))) {
						retour.push(ai, iterator.getValue(ai));
					}
				}
				iterator.next();
			}
			return retour;
		} else {
			var retour = new LegacyArrayLeekValue(ai);
			var iterator = iterator();
			int nb = function.getArgumentsCount();
			if (nb != 1 && nb != 2)
				return retour;
			while (iterator.hasNext()) {
				var value = iterator.getValueBox();
				var key = iterator.getKey(ai);
				if (nb == 1) {
					if (ai.bool(function.run(ai, null, new Object[] { value }))) {
						// In LeekScript < 1.0, arrayFilter had a bug, the result array was not reindexed
						retour.setForSet(retour.getOrCreateForSet(ai, key), iterator.getValue(ai));
					}
				} else {
					if (ai.bool(function.run(ai, null, new Object[] { key, value }))) {
						retour.setForSet(retour.getOrCreateForSet(ai, key), iterator.getValue(ai));
					}
				}
				iterator.next();
			}
			return retour;
		}
	}

	public LegacyArrayLeekValue arrayFlatten_v1_3(AI ai) throws LeekRunException {
		return arrayFlatten_v1_3(ai, 1);
	}

	public LegacyArrayLeekValue arrayFlatten_v1_3(AI ai, long depth) throws LeekRunException {
		var result = new LegacyArrayLeekValue(ai);
		flatten_rec(ai, this, result, depth);
		return result;
	}

	private void flatten_rec(AI ai, LegacyArrayLeekValue array, LegacyArrayLeekValue result, long depth) throws LeekRunException {
		ai.ops(1 + 2 * array.size());
		for (var value : array) {
			var v = value.getValue();
			if (v instanceof LegacyArrayLeekValue inner && depth > 0) {
				flatten_rec(ai, inner, result, depth - 1);
			} else {
				result.push(ai, v);
			}
		}
	}

	public Object keySort(AI ai) throws LeekRunException {
		return keySort(ai, 0);
	}

	public Object keySort(AI ai, long comparator) throws LeekRunException {
		int type = comparator == 1 ? LegacyArrayLeekValue.DESC_K : LegacyArrayLeekValue.ASC_K;
		sort(ai, type);
		return null;
	}

	public Object assocSort(AI ai) throws LeekRunException {
		return assocSort(ai, 0);
	}

	public Object assocSort(AI ai, long comparator) throws LeekRunException {
		int type = comparator == 0 ? LegacyArrayLeekValue.ASC_A : LegacyArrayLeekValue.DESC_A;
		sort(ai, type);
		return null;
	}

	// Fonctions "briques de base"

	public void reindex(AI ai) throws LeekRunException {
		materialize();
		// Réindexer le tableau (Change l'index de toutes les valeurs numériques)
		Long new_index = 0l;

		ai.opsNoCheck(mSize);

		Element e = mHead;
		while (e != null) {
			if (e.numeric) {
				var new_key = new_index;
				// Changement de clé
				if (!e.key.equals(new_key)) {
					int newHash = new_key.hashCode();
					if (newHash != e.hash) {
						removeFromHashmap(ai, e);
						e.hash = newHash;
						addToHashMap(ai, e);
					}
					e.key = new_key;
				}
				new_index++;
			}
			e = e.next;
		}
		mIndex = new_index;
	}

	/** Décroche e de la liste (ses propres next et prev restent : un itérateur qui le vise continue après lui). */
	private void unlink(Element e) {
		if (e.prev == null) mHead = e.next;
		else e.prev.next = e.next;
		if (e.next == null) mEnd = e.prev;
		else e.next.prev = e.prev;
	}

	private void unshiftElement(Element e) { // Ajouter un élément au début
		if (mHead == null) { // Tableau vide
			mHead = e;
			mEnd = e;
		} else { // Ajouter au début
			mHead.prev = e;
			e.next = mHead;
			mHead = e;
		}
	}

	private void pushElement(Element e) {// Ajouter un élément à la fin
		if (mEnd == null) { // Tableau vide
			mHead = e;
			mEnd = e;
		} else { // Sinon on ajoute à la fin
			mEnd.next = e;
			e.prev = mEnd;
			mEnd = e;
		}
	}

	private Element createElement(AI ai, Object key, Object value) throws LeekRunException {
		materialize();
		// La RAM d'abord : un dépassement laisse le tableau intact
		ai.increaseRAM(ram, ELEMENT_RAM);
		return newElement(ai, key, value);
	}

	private Element newElement(AI ai, Object key, Object value) throws LeekRunException {
		if (mSize >= capacity) {
			growCapacity(ai);
		}
		mSize++;

		// On crée l'élément
		Element e = new Element();
		e.hash = key.hashCode();
		e.key = key;

		e.value = new Box(ai, value);
		if (key instanceof Long) {
			// On met à jour l'index suivant
			var index = (Long) key;
			if (index >= mIndex)
				mIndex = index + 1;
			e.numeric = true;
		}

		// On l'ajoute dans la hashmap
		addToHashMap(ai, e);

		// System.out.println("ops createElement");
		ai.opsNoCheck(createOperations(mSize));

		return e;
	}

	private void addToHashMap(AI ai, Element e) throws LeekRunException {
		if (mTable == null) {
			initTable(ai, START_CAPACITY);
		}
		// Ajouter dans la hashmap
		int index = getIndex(e.hash);
		// En tête de chaîne : rien à parcourir (les clés sont uniques, l'ordre du seau ne compte pas)
		e.hashNext = mTable[index];
		mTable[index] = e;
	}

	private void removeFromHashmap(AI ai, Element e) throws LeekRunException {
		materialize();
		if (mTable == null) {
			return; // nothing to to, empty array
		}
		// Remove from hash hashmap
		int index = getIndex(e.hash);
		Element f = mTable[index];
		if (f == null)
			return;
		else if (f == e) {
			mTable[index] = e.hashNext;
			e.hashNext = null;
		} else {
			int steps = 0;
			while (f.hashNext != e && f.hashNext != null) {
				f = f.hashNext;
				steps++;
			}
			chargeChain(ai, steps);
			if (f.hashNext == null) {
				return;
			}
			f.hashNext = f.hashNext.hashNext;
			e.hashNext = null;
		}
	}

	private void destroyElement(Element e) throws LeekRunException {
		mSize--;
		ai.decreaseRAM(ram, ELEMENT_RAM);
	}

	private Element getElement(AI ai, Object key) throws LeekRunException {
		materialize();

		// System.out.println("ops getElement");
		int operations = LegacyArrayLeekValue.ARRAY_CELL_ACCESS_OPERATIONS;
		ai.opsNoCheck(operations);

		return findElement(ai, key);
	}

	/** `ai` null : sans facturer le parcours (lecture préalable d'un accès qui le facture). */
	private Element findElement(AI ai, Object key) {
		if (mTable == null) {
			return null; // empty array
		}

		int hash = key == null ? 0 : key.hashCode();
		int index = getIndex(hash);

		Element f = mTable[index];

		int steps = 0;
		while (f != null) {
			if (f.hash == hash && (ai == null ? f.key.equals(key) : ai.valueEquals(f.key, key))) {
				chargeChain(ai, steps);
				return f;
			}
			f = f.hashNext;
			steps++;
		}
		chargeChain(ai, steps);
		return null;
	}

	private Element getElement(AI ai, long key) {
		materialize();
		ai.opsNoCheck(LegacyArrayLeekValue.ARRAY_CELL_ACCESS_OPERATIONS);
		return findElement(ai, key);
	}

	/**
	 * findElement(ai, Long.valueOf(key)) sans l'emballer : ai.valueEquals d'une clé Long et d'une autre clé
	 * se réduit à equals, vrai seulement pour une clé Long de même valeur, sans opération.
	 */
	private Element findElement(AI ai, long key) {
		if (mTable == null) {
			return null; // empty array
		}
		int hash = Long.hashCode(key);
		Element f = mTable[getIndex(hash)];
		int steps = 0;
		while (f != null) {
			if (f.hash == hash && f.key instanceof Long l && l == key) {
				chargeChain(ai, steps);
				return f;
			}
			f = f.hashNext;
			steps++;
		}
		chargeChain(ai, steps);
		return null;
	}

	/**
	 * Une chaîne de seau ne dépasse pas quelques maillons quand les clés se répartissent : au-delà
	 * (clés choisies pour tomber dans le même seau), chaque maillon parcouru coûte une opération.
	 */
	private static void chargeChain(AI ai, int steps) {
		if (ai != null && steps > MAX_FREE_CHAIN) ai.opsNoCheck(steps - MAX_FREE_CHAIN);
	}

	private int getIndex(int hash) {
		// Bits de poids fort mêlés aux bits de poids faible : des clés entières multiples d'une
		// puissance de 2 ne tombent pas toutes dans le même seau
		return (hash ^ (hash >>> 16)) & (capacity - 1);
	}

	public boolean some(AI ai, FunctionLeekValue function) throws LeekRunException {
		var it = iterator();
		try {
			while (it.hasNext()) {
				var entry = it.next();
				if (ai.bool(function.run(ai, null, entry.getKey(), entry.getValue(), this))) {
					return true;
				}
			}
			return false;
		} finally {
			it.close();
		}
	}

	/** Rend la même chose que some (vrai dès qu'un élément vérifie la fonction) : comportement des v1-3, figé. */
	public boolean every(AI ai, FunctionLeekValue function) throws LeekRunException {
		var it = iterator();
		try {
			while (it.hasNext()) {
				var entry = it.next();
				if (ai.bool(function.run(ai, null, entry.getKey(), entry.getValue(), this))) {
					return true;
				}
			}
			return false;
		} finally {
			it.close();
		}
	}

	public String toString(AI ai, Set<Object> visited, boolean export) throws LeekRunException {
		ai.ops(1 + mSize * 2);

		if (dVals != null) {
			// Dans l'ordre : pas de clés. string() d'un objet peut lancer du code qui modifie le tableau : on suit
			// l'itérateur, qui garde les pointeurs du code d'origine (« , » sauf devant l'élément de tête)
			var sb = new StringBuilder("[");
			var it = iterator();
			try {
				while (it.hasNext()) {
					if (!it.atHead(this)) sb.append(", ");
					appendValue(ai, sb, it.value(), visited, export);
					it.next();
				}
			} finally {
				it.close();
			}
			sb.append("]");
			return ai.builtString(sb);
		}

		StringBuilder sb = new StringBuilder();
		// On va regarder si le tableau est dans l'ordre
		Element e = mHead;

		boolean isInOrder = true;
		var value = 0l;
		while (e != null) {
			if (!(e.key instanceof Long) || (Long) e.key != value) {
				isInOrder = false;
				break;
			}
			value++;
			e = e.next;
		}

		sb.append("[");
		e = mHead;
		while (e != null) {
			if (e != mHead)
				sb.append(", ");
			if (!isInOrder) {
				if (export) {
					sb.append(ai.export(e.key, visited));
				} else {
					sb.append(ai.string(e.key, visited));
				}
				sb.append(" : ");
			}
			appendValue(ai, sb, e.value.get(), visited, export);
			e = e.next;
		}
		sb.append("]");
		return ai.builtString(sb);
	}

	private static void appendValue(AI ai, StringBuilder sb, Object v, Set<Object> visited, boolean export) throws LeekRunException {
		if (visited.contains(v)) {
			sb.append("<...>");
		} else {
			if (!ai.isPrimitive(v)) {
				visited.add(v);
			}
			sb.append(export ? ai.export(v, visited) : ai.string(v, visited));
		}
		ai.checkStringLength(sb.length());
	}

	public boolean isAssociative() {
		if (dVals != null) return false;

		Element e = mHead;
		var value = 0l;
		while (e != null) {
			if (!(e.key instanceof Long) || (Long) e.key != value) {
				return true;
			}
			value++;
			e = e.next;
		}
		return false;
	}

	public Iterator<Object> reversedIterator() {
		materialize();
		return new ReversedPhpIterator();
	}

	public boolean equals(AI ai, LegacyArrayLeekValue array) throws LeekRunException {
		// Case par case, chaque côté dense (par indice) ou en table (par Element), sans itérateur : equals sert aussi
		// aux boucles denses de search, inArray et removeElement, rien ne doit s'y ouvrir ni se matérialiser
		ai.ops(1);
		if (mSize != array.mSize) return false;
		if (mSize == 0) return true;
		ai.ops(mSize);
		boolean dense1 = dVals != null, dense2 = array.dVals != null;
		Element e1 = mHead, e2 = array.mHead;
		for (int i = 0; dense1 ? i < dLen : e1 != null; i++) {
			// Le code d'origine lisait e2.key : NullPointerException si l'autre tableau a une case fantôme
			if (dense2 ? i >= array.dLen : e2 == null) throw new NullPointerException();
			if (!(dense1 ? keyOf(i) : e1.key).equals(dense2 ? keyOf(i) : e2.key)) return false;
			if (!ai.eq(dense1 ? cell(i) : e1.value.get(), dense2 ? array.cell(i) : e2.value.get())) return false;
			if (!dense1) e1 = e1.next;
			if (!dense2) e2 = e2.next;
		}
		return true;
	}
}
