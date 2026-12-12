package leekscript.runner.values;

import java.math.BigInteger;
import java.util.Set;

import leekscript.AILog;
import leekscript.common.Error;
import leekscript.runner.AI;
import leekscript.runner.LeekRunException;

/**
 * Entier de taille arbitraire (limité uniquement par la mémoire et le coût en
 * opérations). Implémentation actuelle : wrapper immutable sur {@link BigInteger}.
 *
 * Le modèle de coût (ops / RAM) est proportionnel à la taille en bits du nombre :
 * une multiplication ou un décalage sur un très grand nombre coûte cher, ce qui
 * garantit l'équité en combat.
 *
 * Conçu initialement par Batary (bat_jarry@hotmail.fr), réimplémenté proprement
 * sur la base actuelle.
 *
 * @see BigInteger
 */
public class BigIntegerValue extends Number implements LeekValue, Comparable<BigIntegerValue> {

	private final BigInteger value;
	// hashCode de BigInteger n'est pas mis en cache et parcourt tous les mots
	private int hash;
	private boolean hashed;
	// chaîne tronquée d'un très grand nombre, calculée au premier string()
	private String cropped;
	private final AI ai;

	// nombre de chiffres conservés au début et à la fin lors de la conversion en
	// chaîne d'un très grand nombre (évite des conversions lentes/énormes)
	private final static int STRING_CROP_LIMIT = 10;
	private final static BigInteger STRING_CROP_VALUE = BigInteger.TEN.pow(STRING_CROP_LIMIT);
	private final static double BASE_FACTOR = Math.log10(2); // conversion base 2 -> base 10
	private final static double BIT_LIMIT = STRING_CROP_LIMIT * 2 / BASE_FACTOR; // bits correspondant au crop limit

	// Taille maximale (en bits) d'un big_integer. ~1 million de bits = ~315 000
	// chiffres décimaux : largement suffisant pour tout usage légitime, mais borne
	// le coût CPU/RAM d'une opération unique (une multiplication de deux nombres de
	// cette taille reste de l'ordre de la dizaine de ms). Empêche qu'un calcul comme
	// `n *= n` en boucle ne génère un nombre gigantesque qui ferait ramer le serveur.
	public final static long MAX_BITLENGTH = 1L << 20;

	// Coûts mesurés par rapport à une opération arithmétique ordinaire. Créer un
	// big_integer alloue le BigInteger, son tableau de mots et le suivi RAM (~40 ops
	// réelles quelle que soit la taille) ; une opération linéaire (& | ^ ~ + -) coûte
	// ensuite 2 à 3,5 ops par mot de 64 bits, un décalage environ 0,5.
	private final static int CREATION_OPS = 16;
	private final static int OPS_PER_WORD = 3;

	public BigIntegerValue(AI ai, String val, int radix) throws LeekRunException {
		this.ai = ai;
		checkDigits(val, radix);
		this.value = new BigInteger(val, radix);
		register();
	}

	public BigIntegerValue(AI ai, String val) throws LeekRunException {
		this(ai, val, 10);
	}

	public BigIntegerValue(AI ai, double val) throws LeekRunException {
		this.ai = ai;
		// BigDecimal.valueOf() puis troncature : préserve la partie entière même
		// pour les grands réels (un simple `(long) val` saturerait à Long.MAX/MIN).
		// Infinity/NaN ne sont pas représentables : on garde la saturation `(long)`.
		this.value = Double.isFinite(val) ? java.math.BigDecimal.valueOf(val).toBigInteger() : BigInteger.valueOf((long) val);
		register();
	}

	public BigIntegerValue(AI ai, long val) throws LeekRunException {
		this.ai = ai;
		this.value = BigInteger.valueOf(val);
		register();
	}

	public BigIntegerValue(AI ai, BigInteger val) throws LeekRunException {
		this.ai = ai;
		this.value = val;
		register();
	}

	public BigIntegerValue add(BigIntegerValue val) throws LeekRunException {
		linearOps(val);
		return new BigIntegerValue(ai, value.add(val.value));
	}

	public BigIntegerValue subtract(BigIntegerValue val) throws LeekRunException {
		linearOps(val);
		return new BigIntegerValue(ai, value.subtract(val.value));
	}

	public BigIntegerValue multiply(BigIntegerValue val) throws LeekRunException {
		long bitsA = value.bitLength();
		long bitsB = val.value.bitLength();
		// Refuse de produire un nombre dépassant la taille max AVANT de lancer la
		// multiplication (sinon le calcul Java, très coûteux en CPU et en mémoire
		// transitoire, aurait déjà eu lieu au moment de construire le résultat).
		checkResultSize(bitsA + bitsB);
		// Coût quadratique (cf mulCost) : un coût linéaire laissait `n *= n` atteindre des
		// nombres de plusieurs centaines de Mo avant que la limite d'opérations ne réagisse.
		ai.ops(mulCost(bitsA, bitsB));
		return new BigIntegerValue(ai, value.multiply(val.value));
	}

	public BigIntegerValue divide(BigIntegerValue val) throws LeekRunException {
		ai.ops(divCost(val));
		return new BigIntegerValue(ai, value.divide(val.value));
	}

	/**
	 * Exposant positif ramené dans l'int. `(int)` le changerait (2^32 → 0) ; le plus grand int de même
	 * parité donne le même résultat pour -1, 0 et 1, et dépasse la taille maximale pour toute autre base.
	 */
	public static int intExponent(long exponent) {
		if (exponent <= Integer.MAX_VALUE) return (int) exponent;
		return exponent % 2 == 0 ? Integer.MAX_VALUE - 1 : Integer.MAX_VALUE;
	}

	public BigIntegerValue pow(int exponent) throws LeekRunException {
		long baseBits = value.bitLength();
		// base ∈ {-1, 0, 1} ou exposant ≤ 0 : résultat trivial (instantané), on garde
		// le comportement existant (value.pow(exponent) lève si exponent < 0).
		if (baseBits <= 1 || exponent <= 0) {
			ai.ops(1);
			return new BigIntegerValue(ai, value.pow(exponent));
		}
		// Taille du résultat ~ exponent * bits de la base. On refuse les résultats
		// trop grands AVANT le calcul, et on facture le coût du dernier carré
		// (qui domine l'exponentiation rapide) plutôt qu'un coût linéaire qui rendait
		// `2L ** 1000000` quasi gratuit.
		long resultBits = (long) exponent * baseBits;
		checkResultSize(resultBits);
		ai.ops(mulCost(resultBits / 2, resultBits / 2));
		return new BigIntegerValue(ai, value.pow(exponent));
	}

	public BigIntegerValue abs() throws LeekRunException {
		return new BigIntegerValue(ai, value.abs());
	}

	public BigIntegerValue negate() throws LeekRunException {
		return new BigIntegerValue(ai, value.negate());
	}

	public BigIntegerValue mod(BigIntegerValue m) throws LeekRunException {
		ai.ops(divCost(m));
		return new BigIntegerValue(ai, value.mod(m.value));
	}

	/**
	 * Reste de la division (opérateur `%`) : le signe suit le dividende, comme
	 * l'opérateur `%` sur les entiers. À distinguer de {@link #mod} (toujours positif).
	 */
	public BigIntegerValue remainder(BigIntegerValue m) throws LeekRunException {
		ai.ops(divCost(m));
		return new BigIntegerValue(ai, value.remainder(m.value));
	}

	public BigIntegerValue shiftLeft(int n) throws LeekRunException {
		shiftOps(n);
		return new BigIntegerValue(ai, value.shiftLeft(n));
	}

	public BigIntegerValue shiftRight(int n) throws LeekRunException {
		shiftOps(-(long) n);
		return new BigIntegerValue(ai, value.shiftRight(n));
	}

	public BigIntegerValue and(BigIntegerValue val) throws LeekRunException {
		linearOps(val);
		return new BigIntegerValue(ai, value.and(val.value));
	}

	public BigIntegerValue or(BigIntegerValue val) throws LeekRunException {
		linearOps(val);
		return new BigIntegerValue(ai, value.or(val.value));
	}

	public BigIntegerValue xor(BigIntegerValue val) throws LeekRunException {
		linearOps(val);
		return new BigIntegerValue(ai, value.xor(val.value));
	}

	public BigIntegerValue not() throws LeekRunException {
		ai.ops(linearCost(value.bitLength()));
		return new BigIntegerValue(ai, value.not());
	}

	/** Bit n en complément à deux : au-delà de la longueur, le bit de signe ; une position négative n'a pas de bit. */
	public boolean testBit(long n) {
		if (n < 0) return false;
		if (n >= value.bitLength()) return value.signum() < 0;
		return value.testBit((int) n);
	}

	public BigIntegerValue setBit(long n, boolean val) throws LeekRunException {
		// Rien à changer : pas de nouveau nombre (BigInteger alloue n bits même pour effacer un bit déjà nul)
		if (n < 0 || testBit(n) == val) {
			ai.ops(1);
			return this;
		}
		// min : n + 1 déborderait pour n = Long.MAX_VALUE
		long bits = Math.max(value.bitLength(), Math.min(n, MAX_BITLENGTH) + 1);
		checkResultSize(bits);
		ai.ops(1 + 2 * words(bits)); // recopie le tableau de mots du résultat
		return new BigIntegerValue(ai, val ? value.setBit((int) n) : value.clearBit((int) n));
	}

	public BigIntegerValue min(BigIntegerValue val) throws LeekRunException {
		return new BigIntegerValue(ai, value.min(val.value));
	}

	public BigIntegerValue max(BigIntegerValue val) throws LeekRunException {
		return new BigIntegerValue(ai, value.max(val.value));
	}

	public static BigIntegerValue valueOf(AI ai, String val) throws LeekRunException {
		return new BigIntegerValue(ai, val);
	}

	public static BigIntegerValue valueOf(AI ai, double val) throws LeekRunException {
		return new BigIntegerValue(ai, val);
	}

	public static BigIntegerValue valueOf(AI ai, long val) throws LeekRunException {
		return new BigIntegerValue(ai, val);
	}

	public static BigIntegerValue valueOf(AI ai, BigInteger val) throws LeekRunException {
		return new BigIntegerValue(ai, val);
	}

	public static BigIntegerValue valueOf(AI ai, BigIntegerValue val) {
		return val; // BigInteger immutable : sûr
	}

	public static BigIntegerValue valueOf(AI ai, Object val) throws LeekRunException {
		if (val instanceof Double)
			return new BigIntegerValue(ai, (Double) val);
		if (val instanceof Long)
			return new BigIntegerValue(ai, (Long) val);
		if (val instanceof BigIntegerValue)
			return (BigIntegerValue) val;
		if (val instanceof Boolean)
			return new BigIntegerValue(ai, ((Boolean) val) ? 1L : 0L);
		if (val instanceof String)
			return new BigIntegerValue(ai, (String) val);
		ai.getLogs().addLog(AILog.ERROR, "Cannot cast \"" + val + "\" to BigInteger");
		return new BigIntegerValue(ai, 0);
	}

	public BigInteger getValue() {
		return value;
	}

	/** Vrai si la valeur est un entier exact (Long, big_integer ou booléen). */
	public static boolean isIntegerLike(Object v) {
		return v instanceof Long || v instanceof BigIntegerValue || v instanceof Boolean;
	}

	/** Vue BigInteger d'une valeur entière exacte (sans AI, pour la comparaison/tri). */
	public static BigInteger toBigInteger(Object v) {
		if (v instanceof BigIntegerValue bv) return bv.value;
		if (v instanceof Long l) return BigInteger.valueOf(l);
		if (v instanceof Boolean b) return b ? BigInteger.ONE : BigInteger.ZERO;
		return BigInteger.ZERO;
	}

	/** Comparaison EXACTE de deux entiers exacts (cf. {@link #isIntegerLike}). */
	public static int compareIntegers(Object v1, Object v2) {
		return toBigInteger(v1).compareTo(toBigInteger(v2));
	}

	public int signum() {
		return value.signum();
	}

	public long bitLength() {
		return value.bitLength();
	}

	public long bitCount() {
		return value.bitCount();
	}

	public long getLowestSetBit() {
		return value.getLowestSetBit();
	}

	// Comparable : dans une map ou un ensemble, des clés de même hash sont rangées en arbre trié
	// (recherche en log n, ordre déterministe) au lieu d'être toutes parcourues avec equals
	@Override
	public int compareTo(BigIntegerValue y) {
		return value.compareTo(y.value);
	}

	@Override
	public int intValue() {
		return value.intValue();
	}

	@Override
	public long longValue() {
		return value.longValue();
	}

	@Override
	public float floatValue() {
		return value.floatValue();
	}

	@Override
	public double doubleValue() {
		return value.doubleValue();
	}

	public boolean isZero() {
		return value.signum() == 0;
	}

	@Override
	public String toString() {
		ai.opsNoCheck(10);
		if (value.bitLength() <= BIT_LIMIT) {
			return value.toString();
		}
		long bits = value.bitLength();
		ai.opsNoCheck(100 + (int) (bits / 128));
		if (cropped == null) {
			// Premiers chiffres : division par une puissance de 10 de la taille du nombre,
			// en ~bits^1.5. Le nombre est immuable : calculée une fois, la chaîne est gardée.
			ai.opsNoCheck((int) Math.max(0, bits * (long) Math.sqrt(bits) / 4096 - bits / 128));
			// n'affiche que les premiers et derniers chiffres pour éviter une
			// conversion en chaîne énorme et lente
			int digitLength = (int) Math.floor(bits * BASE_FACTOR);
			String firstDigits = value.divide(BigInteger.TEN.pow(digitLength - STRING_CROP_LIMIT)).toString()
					.substring(0, STRING_CROP_LIMIT - Math.min(0, value.signum()));
			cropped = firstDigits + "..." + String.format("%0" + STRING_CROP_LIMIT + "d", value.abs().mod(STRING_CROP_VALUE));
		}
		return cropped;
	}

	public String toString(int radix) throws LeekRunException {
		ai.ops(2 + (int) Math.pow(value.bitLength(), 2) / 400 / radix + value.bitLength() / 1000);
		return value.toString(radix);
	}

	@Override
	public String string(AI ai, Set<Object> visited) throws LeekRunException {
		return this.toString();
	}

	@Override
	public boolean equals(Object obj) {
		return obj instanceof BigIntegerValue && value.equals(((BigIntegerValue) obj).value);
	}

	@Override
	public int hashCode() {
		if (!hashed) {
			hash = value.hashCode();
			hashed = true;
		}
		return hash;
	}

	/**
	 * Coût et garde-fou de taille d'un décalage. `shift` est le décalage EFFECTIF
	 * vers la gauche, négatif pour un décalage vers la droite.
	 *
	 * Un montant négatif décale dans l'AUTRE sens (`x >> -n` fait exactement le
	 * travail de `x << n`) : c'est donc ce décalage effectif, et non le montant
	 * écrit, qui détermine le coût — sinon deux écritures du même calcul se
	 * facturent différemment.
	 *
	 * Le coût suit la taille du résultat, qui est recopié mot à mot. Seul un
	 * décalage vers la gauche peut dépasser la taille max. Le contrôle a lieu
	 * AVANT le calcul Java, car le clamp de `AI.intShift` laisse passer des montants
	 * de l'ordre de 2³¹, dont l'allocation (des centaines de Mo) aurait déjà eu lieu
	 * au moment où le constructeur du résultat vérifie la taille.
	 */
	private void shiftOps(long shift) throws LeekRunException {
		long resultBits = Math.max(0, value.bitLength() + shift);
		if (shift > 0) checkResultSize(resultBits); // à droite, le résultat ne fait que rétrécir
		ai.ops(1 + words(resultBits));
	}

	/**
	 * Coût d'une multiplication (ou division/modulo) de deux nombres de tailles
	 * données, proportionnel au produit des tailles en mots de 64 bits : le coût
	 * quadratique stoppe net les carrés successifs. Java passe en Karatsuba/Toom-Cook
	 * au-delà de quelques milliers de bits, le coût réel y croît moins vite : facturé
	 * ~1,4 fois le réel à 65 536 bits, mais encore sous le réel en dessous de
	 * quelques milliers de bits, où l'allocation domine.
	 */
	private static long mulCost(long bitsA, long bitsB) {
		long wa = Math.max(1, bitsA / 64);
		long wb = Math.max(1, bitsB / 64);
		return 1 + wa * wb / 2;
	}

	/** Division ou reste : comme une multiplication, et au moins un parcours du dividende (petit diviseur). */
	private long divCost(BigIntegerValue divisor) {
		return Math.max(mulCost(value.bitLength(), divisor.value.bitLength()), linearCost(value.bitLength()));
	}

	/** Nombre de mots de 64 bits d'un nombre de `bits` bits. */
	private static long words(long bits) {
		return (bits + 63) >> 6;
	}

	/** Coût d'un parcours mot à mot d'un nombre de `bits` bits (& | ^ ~ + -). */
	private static long linearCost(long bits) {
		return 1 + OPS_PER_WORD * words(bits);
	}

	/** Opération qui parcourt les mots des deux opérandes. */
	private void linearOps(BigIntegerValue val) throws LeekRunException {
		ai.ops(linearCost(Math.max(value.bitLength(), val.value.bitLength())));
	}

	/** Refuse, AVANT le calcul, une opération qui produirait un nombre trop grand. */
	private void checkResultSize(long resultBits) throws LeekRunException {
		if (resultBits > MAX_BITLENGTH) {
			ai.getLogs().addLog(AILog.WARNING, "[BigInteger] résultat trop grand : " + resultBits + " bits (max " + MAX_BITLENGTH + ")");
			throw new LeekRunException(Error.OUT_OF_MEMORY);
		}
	}

	/** Refuse avant l'analyse (quadratique) une chaîne trop longue : n chiffres en base b valent plus de (n - 1) × log2(b) bits. */
	private void checkDigits(String val, int radix) throws LeekRunException {
		// longueur - 2 : un signe éventuel ; floor(log2(b)) sans flottant, les littéraux passent ici à chaque évaluation
		checkResultSize((long) (val.length() - 2) * (31 - Integer.numberOfLeadingZeros(radix)));
	}

	/** Enregistre un nouveau big_integer : vérifie la taille puis facture ops + RAM. */
	private void register() throws LeekRunException {
		checkResultSize(value.bitLength());
		ai.ops(CREATION_OPS); // la taille est facturée par l'opération qui produit le nombre
		ai.allocateRAM(this, value.bitLength() / 64);
	}
}
