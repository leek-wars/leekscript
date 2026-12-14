package test;

import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;

import leekscript.common.Error;

/**
 * Tests des entiers de taille arbitraire `big_integer` (#bigint).
 * Conçu initialement par Batary (bat_jarry@hotmail.fr).
 *
 * M1 (tranche verticale) : type, littéraux `L`, déclaration/affectation,
 * conversions, string(), égalité. L'arithmétique et les opérations binaires
 * sont testées dans les milestones suivants.
 */
@ExtendWith(SummaryExtension.class)
public class TestBigInt extends TestCommon {

	@Test
	public void testInit() throws Exception {
		header("Big Integers");
	}

	@Test
	public void testLiterals() throws Exception {
		section("Littéraux L");
		code_v4_("return 5L").equals("5");
		code_v4_("return 0L").equals("0");
		// Hexadécimal et binaire
		code_v4_("return 0xFFL").equals("255");
		code_v4_("return 0b101L").equals("5");
		// Séparateurs
		code_v4_("return 1_000_000L").equals("1000000");
		// Au-delà des 64 bits d'un long
		code_v4_("return 1000000000000000000L").equals("1000000000000000000");
		code_v4_("return 100000000000000000000000L == 100000000000000000000000L").equals("true");
		// Très grand nombre : affichage tronqué (début ... fin) pour éviter une
		// conversion en chaîne énorme
		code_v4_("return string(123456789012345678901234567890L)").equals("\"1234567890...1234567890\"");
	}

	@Test
	public void testDeclaration() throws Exception {
		section("Déclaration / affectation");
		code_v4_("big_integer a = 5L return a").equals("5");
		// Inférence depuis un littéral L
		code_v4_("var a = 5L return a").equals("5");
		// Affectation entre big_integer
		code_v4_("big_integer a = 5L big_integer b = a return b").equals("5");
		// Réaffectation
		code_v4_("big_integer a = 5L a = 9L return a").equals("9");
		// Valeur par défaut
		code_v4_("big_integer a return a").equals("0");
		// Constructeur BigInteger() -> 0
		code_v4_("return BigInteger()").equals("0");
		code_v4_("var x = BigInteger() return x instanceof BigInteger").equals("true");
		code_v4_("return (BigInteger() + 1) << 100 == 1L << 100").equals("true");
	}

	@Test
	public void testConversions() throws Exception {
		section("Conversions");
		// integer -> big_integer (élargissement sans perte)
		code_v4_("big_integer a = 5 return a").equals("5");
		// big_integer -> integer (downcast)
		code_v4_("integer a = 5L return a").equals("5");
		// real -> big_integer (troncature de la partie décimale)
		code_v4_("big_integer a = 5.7 return a").equals("5");
		// real -> big_integer pour un grand réel (ne doit pas saturer à Long.MAX)
		code_v4_("big_integer a = 1000000000000000000000.0 return string(a)").equals("\"1000000000...0000000000\"");
		// big_integer -> real
		code_v4_("real a = 5L return a").equals("5.0");
		// big_integer -> string
		code_v4_("return string(5L)").equals("\"5\"");
		code_v4_("big_integer a = 42L return string(a)").equals("\"42\"");
		// string -> big_integer (opérande d'une opération binaire big_integer)
		code_v4_("var s = \"12\" return 1L | s").equals("13");
		code_v4_("var s = \"-12\" return 0L | s").equals("-12");
		// Chaîne trop longue : refusée avant l'analyse (quadratique), comme le résultat le serait
		code_v4_("var s = \"1\" for (var i = 0; i < 19; i++) s += s return 1L | s").error(Error.OUT_OF_MEMORY);
		// Un grand nombre sous MAX_BITLENGTH reste accepté
		code_v4_("var s = \"9\" for (var i = 0; i < 14; i++) s += s return (0L | s) > 0").equals("true");
	}

	@Test
	public void testEquality() throws Exception {
		section("Égalité");
		code_v4_("return 5L == 5L").equals("true");
		code_v4_("return 5L == 6L").equals("false");
		// Égalité mixte big_integer <-> integer
		code_v4_("return 5L == 5").equals("true");
		code_v4_("return 5 == 5L").equals("true");
		code_v4_("return 5L != 6").equals("true");
		code_v4_("big_integer a = 100L return a == 100").equals("true");
		// Grands nombres égaux
		code_v4_("return 123456789012345678901234567890L == 123456789012345678901234567890L").equals("true");
		code_v4_("return 123456789012345678901234567890L == 123456789012345678901234567891L").equals("false");
	}

	@Test
	public void testArithmetic() throws Exception {
		section("Arithmétique");
		// + - * : résultat big_integer (promotion)
		code_v4_("return 2L + 5").equals("7");
		code_v4_("return 5L + 5").equals("10");
		code_v4_("return 10 - 3L").equals("7");
		code_v4_("return 5 * 5L").equals("25");
		code_v4_("var x = 5L + 5 return x instanceof BigInteger").equals("true");
		code_v4_("var x = 5 * 5L return x instanceof BigInteger").equals("true");
		// `/` = division flottante → real
		code_v4_("return 15L / 3").equals("5.0");
		code_v4_("return 15L / 2").equals("7.5");
		code_v4_("var x = 15L / 3 return x instanceof Real").equals("true");
		// `%` = reste → big_integer
		code_v4_("return 15L % 4").equals("3");
		code_v4_("return 17L % 5").equals("2");
		// `**` puissance → big_integer
		code_v4_("return 12L ** 2").equals("144");
		code_v4_("return 2 ** 10L").equals("1024");
		// Négation
		code_v4_("return -5L").equals("-5");
		code_v4_("return -(-1L)").equals("1");
		code_v4_("return -12L * 2").equals("-24");
		code_v4_("return -12L ** 2").equals("144");
		code_v4_("return -12L + 2").equals("-10");
		// Au-delà de 2^63 (le gros intérêt du big_integer)
		code_v4_("return 9223372036854775807L + 1 == 9223372036854775808L").equals("true");
		code_v4_("big_integer a = 1000000000000L return a * a == 1000000000000000000000000L").equals("true");
	}

	@Test
	public void testComparisons() throws Exception {
		section("Comparaisons");
		code_v4_("return 2L < 5").equals("true");
		code_v4_("return 12 < 5L").equals("false");
		code_v4_("return 5L > 2").equals("true");
		code_v4_("return 2L >= 2").equals("true");
		code_v4_("return 2L <= 2").equals("true");
		code_v4_("return 3L <= 2").equals("false");
		// Exactitude au-delà de 2^53 (où une comparaison en double échouerait)
		code_v4_("return 9007199254740993L > 9007199254740992L").equals("true");
		code_v4_("return 100000000000000000000L + 1 > 100000000000000000000L").equals("true");
		code_v4_("return 1267650600228229401496703205376L > 1267650600228229401496703205375L").equals("true");
		// instanceof
		code_v4_("return 5L instanceof BigInteger").equals("true");
		code_v4_("return 5L instanceof Number").equals("true");
		code_v4_("return 5 instanceof BigInteger").equals("false");
	}

	@Test
	public void testBitwise() throws Exception {
		section("Opérations binaires");
		// Division entière `\` → big_integer
		code_v4_("return 15L \\ 3").equals("5");
		code_v4_("return 17L \\ 5").equals("3");
		code_v4_("var x = 15L \\ 3 return x instanceof BigInteger").equals("true");
		// ET / OU / XOR / NON
		code_v4_("return 12L & 10").equals("8");
		code_v4_("return 12L | 1").equals("13");
		code_v4_("return 12L ^ 10").equals("6");
		code_v4_("return ~5L").equals("-6");
		code_v4_("return ~(~12L)").equals("12");
		// Décalages — au-delà de 64 bits (le cœur du big_integer)
		code_v4_("return 1L << 100 == 1267650600228229401496703205376L").equals("true");
		code_v4_("big_integer x = 1 return x << 150 == 1427247692705959881058285969449495136382746624L").equals("true");
		code_v4_("return (1L << 200) >> 100 == 1L << 100").equals("true");
		code_v4_("return (1L << 64) >> 64").equals("1");
		// Combinaison
		code_v4_("return ((1L << 80) | 1) & 1").equals("1");
	}

	@Test
	public void testBitwiseAssign() throws Exception {
		section("Assignations composées binaires big_integer");
		// Variable locale
		code_v4_("big_integer x = 12L x &= 10 return x").equals("8");
		code_v4_("big_integer x = 12L x |= 1 return x").equals("13");
		code_v4_("big_integer x = 12L x ^= 10 return x").equals("6");
		code_v4_("big_integer x = 1L x <<= 100 return x == 1267650600228229401496703205376L").equals("true");
		code_v4_("big_integer x = 1L << 200 x >>= 100 return x == 1L << 100").equals("true");
		code_v4_("big_integer x = 1L << 200 x >>>= 100 return x == 1L << 100").equals("true");
		// Décalage au-delà de 64 bits en membre droit (le cas qui plantait la compilation)
		code_v4_("big_integer x = 0L x ^= 1L << 100 return x == 1L << 100").equals("true");
		// Variable globale typée big_integer
		code_v4_("global big_integer g = 5L g ^= 3 return g").equals("6");
		code_v4_("global big_integer g = 0L g ^= 1L << 100 return g == 1L << 100").equals("true");
		code_v4_("global big_integer g = 1L g <<= 100 return g == 1267650600228229401496703205376L").equals("true");
		// Champ de classe (le cas exact du rapport d'erreur : `bitMask ^= 1L << cell`)
		code_v4_("class A { big_integer bitMask = 0L; f(c) { bitMask ^= 1L << c return bitMask } } var a = new A() return a.f(100) == 1L << 100").equals("true");
		code_v4_("class A { big_integer mask = 12L; f() { mask &= 10 return mask } } var a = new A() return a.f()").equals("8");
		code_v4_("class A { big_integer mask = 1L; f() { mask <<= 100 return mask } } var a = new A() return a.f() == 1L << 100").equals("true");
	}

	@Test
	public void testBuiltins() throws Exception {
		section("Fonctions built-in");
		// abs / min / max -> big_integer
		code_v4("return abs(-5L)").equals("5");
		code_v4("var x = abs(-5L) return x instanceof BigInteger").equals("true");
		code_v4("return abs(5L)").equals("5");
		code_v4("return min(5L, 3L)").equals("3");
		code_v4("return max(5L, 3L)").equals("5");
		code_v4("var x = max(5L, 3L) return x instanceof BigInteger").equals("true");
		// pow (fonction) -> big_integer
		code_v4("return pow(2L, 10)").equals("1024");
		code_v4("return pow(2L, 100) == 1L << 100").equals("true");
		// binString / hexString sans troncature au-delà de 64 bits
		code_v4_("return binString(5L)").equals("\"101\"");
		code_v4_("return hexString(255L)").equals("\"ff\"");
		code_v4_("return hexString(1L << 80)").equals("\"100000000000000000000\"");
		// LS4 inchangé (les versions integer/real restent sélectionnées)
		code_v4("return abs(-5)").equals("5");
		code_v4("return max(5, 3)").equals("5");
		code_v4("return pow(5, 3)").equals("125.0");

		section("Conteneurs et clone");
		// Tableaux et maps de big_integer
		code_v4_("var a = [5L, 3L, 1L] return a[0] + a[2]").equals("6");
		code_v4("var a = [5L, 3L, 1L] return arrayMax(a) == 5L").equals("true");
		code_v4_("var m = [:] m['x'] = 1000000000000000000000L return m['x'] == 1000000000000000000000L").equals("true");
		// clone (big_integer immutable)
		code_v4_("var a = 5L var b = clone(a) return b == 5L").equals("true");
		// JSON
		code_v4_("return jsonEncode(5L)").equals("\"5\"");
	}

	@Test
	public void testBitFunctions() throws Exception {
		section("Fonctions de bits big_integer (héritées de Batary)");
		// bitLength
		code_v4_("return bitLength(255L)").equals("8");
		code_v4_("return bitLength(5L)").equals("3");
		code_v4_("return bitLength(1L << 100)").equals("101");
		// bitCount
		code_v4_("return bitCount(255L)").equals("8");
		code_v4_("return bitCount((1L << 100) - 1L)").equals("100");
		// trailingZeros (lowest set bit)
		code_v4_("return trailingZeros(8L)").equals("3");
		code_v4_("return trailingZeros(1L << 100)").equals("100");
		// signum
		code_v4("return signum(-5L)").equals("-1");
		code_v4("return signum(0L)").equals("0");
		code_v4("return signum(5L)").equals("1");
		// setBit -> big_integer
		code_v4_("return setBit(0L, 100) == 1L << 100").equals("true");
		code_v4_("var x = setBit(0L, 100) return x instanceof BigInteger").equals("true");
		code_v4_("return setBit(5L, 0, false)").equals("4");
		code_v4_("return setBit(0L, 1, true)").equals("2");
		// testBit
		code_v4_("return testBit(5L, 0)").equals("true");
		code_v4_("return testBit(5L, 1)").equals("false");
		code_v4_("return testBit(1L << 100, 100)").equals("true");
		code_v4_("return testBit(1L << 100, 99)").equals("false");
		// Positions négatives ou au-delà de 2^31 ; résultat trop grand refusé avant le calcul
		code_v4_("return testBit(1L, -1)").equals("false");
		code_v4_("return testBit(-1L, 5000000000)").equals("true");
		code_v4_("return testBit(5L, 5000000000)").equals("false");
		code_v4_("return setBit(5L, -1)").equals("5");
		code_v4_("return setBit(5L, 3000000000, false)").equals("5");
		code_v4_("return setBit(-1L, 4294967296)").equals("-1");
		code_v4_("return setBit(0L, 100, 1) == 1L << 100").equals("true");
		code_v4_("return setBit(0L, 2000000)").error(Error.OUT_OF_MEMORY);
		code_v4_("return setBit(1L, 4294967296)").error(Error.OUT_OF_MEMORY);
		code_v4_("return setBit(-1L, 3000000, false)").error(Error.OUT_OF_MEMORY);
		code_v4_("return setBit(0L, 9223372036854775807)").error(Error.OUT_OF_MEMORY);
		code_v4_("return setBit(-1L, 9223372036854775807, false)").error(Error.OUT_OF_MEMORY);
		// versions integer (LS4) — nouvellement disponibles, comportement standard
		code_v4_("return bitLength(255)").equals("8");
		code_v4_("return bitCount(7)").equals("3");
		code_v4("return signum(-5)").equals("-1");
		code_v4_("return testBit(5, 0)").equals("true");
		code_v4_("return setBit(0, 3)").equals("8");
		// setBit integer au-delà de 31 bits (1L << pos, sinon débordement int)
		code_v4_("return setBit(0, 40)").equals("1099511627776");
	}

	@Test
	public void testIncrementDecrement() throws Exception {
		section("Increment / decrement (#bug trouvé : ne compilait pas)");
		code_v4_("big_integer a = 5L a++ return a").equals("6");
		code_v4_("big_integer a = 5L a-- return a").equals("4");
		code_v4_("big_integer a = 5L return ++a").equals("6");
		code_v4_("big_integer a = 5L return --a").equals("4");
		// post-fixe retourne l'ancienne valeur
		code_v4_("big_integer a = 5L return a++").equals("5");
		code_v4_("big_integer a = 5L return a--").equals("5");
		// au-delà de 64 bits
		code_v4_("big_integer a = (1L << 100) a++ return a == (1L << 100) + 1").equals("true");
		code_v4_("big_integer a = (1L << 100) a-- return a == (1L << 100) - 1").equals("true");
		// boucle d'incrément
		code_v4_("big_integer a = 0L for (var i = 0; i < 1000; i++) a++ return a").equals("1000");
		// global
		code_v4_("global g = 5L g++ return g").equals("6");
	}

	@Test
	public void testBooleanContext() throws Exception {
		section("Contexte booléen (#bug trouvé : bigint toujours falsy)");
		code_v4_("if (5L) { return 1 } else { return 0 }").equals("1");
		code_v4_("if (0L) { return 1 } else { return 0 }").equals("0");
		code_v4_("if (1L << 100) { return 1 } else { return 0 }").equals("1");
		code_v4_("return !5L").equals("false");
		code_v4_("return !0L").equals("true");
		code_v4_("return 5L && true").equals("true");
		code_v4_("return 0L && true").equals("false");
		code_v4_("return 0L || true").equals("true");
		code_v4_("return 5L ? \"a\" : \"b\"").equals("\"a\"");
		code_v4_("return 0L ? \"a\" : \"b\"").equals("\"b\"");
	}

	@Test
	public void testMixedArgs() throws Exception {
		section("Arguments mixtes bigint/integer (#bug trouvé : troncature)");
		// max/min avec un bigint et un integer : l'integer est promu, le bigint
		// n'est PAS tronqué.
		code_v4("return max(1L << 100, 5) == 1L << 100").equals("true");
		code_v4("return max(5, 1L << 100) == 1L << 100").equals("true");
		code_v4("return min(1L << 100, 5) == 5L").equals("true");
		code_v4("var x = max(1L << 100, 5) return x instanceof BigInteger").equals("true");
		// pow avec exposant integer ou bigint
		code_v4("return pow(2L, 100) == 1L << 100").equals("true");
		code_v4("return pow(2, 10L) == 1024L").equals("true");
		code_v4("return pow(2L, 10L) == 1024L").equals("true");
		// abs
		code_v4("return abs(1L << 100) == 1L << 100").equals("true");
		code_v4("return abs(-(1L << 100)) == 1L << 100").equals("true");
	}

	@Test
	public void testEdgeCases() throws Exception {
		section("Cas limites");
		// puissances signées
		code_v4_("return (-1L) ** 100 == 1L").equals("true");
		code_v4_("return (-1L) ** 101 == -1L").equals("true");
		code_v4_("return 0L ** 5").equals("0");
		code_v4_("return 5L ** 0").equals("1");
		// modulo négatif : signe du dividende (comme integer)
		code_v4_("return -7L % 3L").equals("-1");
		code_v4_("return 7L % -3L").equals("1");
		code_v4_("return -7L \\ 2L").equals("-3");
		// gros modulo
		code_v4_("return (1L << 1000) % 1000000007L").equals("688423210");
		// factorielle 50 exacte
		code_v4_("big_integer f = 1 for (var i = 2; i <= 50; i++) f = f * i return f == 30414093201713378043612608166064768844377641568960512000000000000L").equals("true");
		// clone (immutable) et conteneurs
		code_v4_("var a = [1L, [2L, 3L]] var b = clone(a, 2) return b[1][0] == 2L").equals("true");
		code_v4_("return \"x=\" + (1L << 64)").equals("\"x=18446744073709551616\"");
		// big_integer comme clé de map (hashCode/equals)
		code_v4_("var m = [(1L << 100): \"ok\"] return m[1L << 100]").equals("\"ok\"");
		// dédup dans un set
		code_v4("return setSize(<5L, 5L, 3L>)").equals("2");
		code_v4("return setSize(<(1L << 100), (1L << 100)>)").equals("1");
	}

	@Test
	public void testDosGuards() throws Exception {
		section("Garde-fous DoS (carrés successifs, puissance, taille max)");
		// Scénario joueur : n *= n en boucle. La taille double à chaque tour, donc le
		// plafond de taille coupe net (avant de générer un nombre gigantesque qui ferait
		// ramer le serveur), en quelques ms au lieu de plusieurs secondes.
		code_v4_("big_integer n = 100000L for (var i in [0..100]) { n *= n } return n")
			.error(leekscript.common.Error.OUT_OF_MEMORY);
		// Puissance produisant un résultat démesuré : refusée AVANT le calcul.
		code_v4_("return 2L ** 100000000").error(leekscript.common.Error.OUT_OF_MEMORY);
		// Décalage produisant un nombre au-delà de la taille max : refusé.
		code_v4_("return 1L << 2000000").error(leekscript.common.Error.OUT_OF_MEMORY);
		// Les usages raisonnables restent OK (2 * 2^1000 = 2^1001 -> 1002 bits).
		code_v4_("big_integer n = 2L for (var i = 0; i < 1000; i++) n *= 2 return bitLength(n)").equals("1002");
		code_v4_("return 2L ** 10000 == 1L << 10000").equals("true");
		// Décalage vers la gauche écrit avec un montant négatif : même garde-fou.
		code_v4_("return 1L >> -2000000").error(leekscript.common.Error.OUT_OF_MEMORY);
	}

	/**
	 * deux écritures du MÊME décalage doivent coûter le même nombre
	 * d'opérations. Le coût se calculait sur le montant signé, si bien qu'un montant
	 * négatif — qui décale dans l'autre sens — tombait dans la branche « petit
	 * décalage » et se facturait 1 op quelle que soit son amplitude.
	 */
	@Test
	public void testShiftCostSymmetry() throws Exception {
		section("Coût symétrique des décalages");
		// `x >> -n` fait le travail de `x << n` : même résultat, même coût
		// (le montant négatif est préparé hors mesure : le moins unaire est lui-même
		// une opération, il coûterait 1 op de plus sans rapport avec le décalage)
		code_v4_("var p = 20000 var m = -20000 big_integer x = 0xfffffffffL var a = getOperations() var l = x << p var b = getOperations() var r = x >> m var c = getOperations() return l == r and (b - a) == (c - b)").equals("true");
		// et réciproquement `x << -n` fait le travail de `x >> n`
		code_v4_("var p = 20000 var m = -20000 big_integer x = 1L << 40000 var a = getOperations() var l = x >> p var b = getOperations() var r = x << m var c = getOperations() return l == r and (b - a) == (c - b)").equals("true");
	}

	/** Opérations de `expr` sur a et b, deux big_integer typés de `bits` bits (6 ops de mesure comprises). */
	private static String bigOps(int bits, String expr) {
		return "big_integer a = (1L << " + bits + ") - 12345L big_integer b = (1L << " + bits + ") - 6789L "
			+ "var before = getOperations() var r = " + expr + " return getOperations() - before";
	}

	/**
	 * Le coût suit la taille : une opération linéaire paie 3 ops par mot de 64 bits, un décalage
	 * 1 op par mot du résultat, et chaque résultat 16 ops de création. Un masque
	 * de 640 bits ne remplace plus pour rien une boucle sur dix entiers.
	 */
	@Test
	public void testCostPerWord() throws Exception {
		section("Coût par mot de 64 bits");
		for (var op : new String[] { "a & b", "a | b", "a ^ b", "a + b", "a - b", "~a" }) {
			// 6 + 1 + 3 × 10 mots + 16
			code_v4_(bigOps(640, op)).equals("53");
		}
		// 6 + 1 + 3 × 1000 mots + 16
		code_v4_(bigOps(64000, "a & b")).equals("3023");
		code_v4_(bigOps(64000, "a + b")).equals("3023");
		code_v4_(bigOps(64000, "a ^ b")).equals("3023");
		// 6 + 1 + 11 (ou 10) mots du résultat + 16
		code_v4_(bigOps(640, "a << 7")).equals("34");
		code_v4_(bigOps(640, "a >> 7")).equals("33");
		// 1 + 10 × 10 / 2, plus la création du résultat et la mesure
		code_v4_(bigOps(640, "a * b")).equals("74");
		// Diviser par un petit nombre parcourt quand même tout le dividende : 1 + 3 × 1000 mots, plus
		// les créations du littéral 3L et du résultat
		code_v4_(bigOps(64000, "a \\ 3L")).equals("3043");
		code_v4_(bigOps(64000, "a % 3L")).equals("3043");
		// Un petit big_integer reste bon marché
		code_v4_(bigOps(60, "a | b")).equals("26");
	}

	/**
	 * Deux variables non typées qui contiennent des big_integer : avant la v5, l'opération de bits
	 * calcule sur 64 bits et tronque (comportement conservé) ; en v5 elle promeut à l'exécution.
	 */
	@Test
	public void testBitOpsOnUntypedVariables() throws Exception {
		section("Opérateurs de bits sur des variables non typées");
		var setup = "var t = 1L << 100 var u = t + 5 ";
		code_v4(setup + "return bitLength(t & u)").equals("0");
		code_v5_(setup + "return bitLength(t & u)").equals("101");
		code_v5_(setup + "return bitLength(t | u)").equals("101");
		code_v5_(setup + "return bitLength(t ^ u)").equals("3");
		code_v5_(setup + "return bitLength(t << 2)").equals("103");
		code_v5_(setup + "return bitLength(u >> 1)").equals("100");
		code_v5_(setup + "return ~t == -t - 1").equals("true");
		code_v5_(setup + "return t \\ 2 == 1L << 99").equals("true");
		// Des entiers ordinaires donnent toujours des entiers
		code_v5_("var x = [12, 10] return [x[0] & x[1], x[0] | x[1], x[0] << 2, ~x[0]]").equals("[8, 14, 48, -13]");
		code_v5_("function f(x) { return x & 1 } return [f(5), f(1L << 70)]").equals("[1, 0]");
		// Le résultat d'une opération sur un non typé se range toujours dans un integer, un index, une native
		code_v5_("function f(c) { integer x = c & 255 return x } return f(1000)").equals("232");
		code_v5_("function f(c) { var t = [10, 20, 30] return t[c & 1] } return f(3)").equals("20");
		code_v5_("function f(c) { return Math.abs(c >> 1) } return f(-8)").equals("4");
		code_v5_("function f(c) => integer { return c | 1 } return f(4)").equals("5");
		code_v5_("function f(c) { var s = 0 for (var i = 0; i < (c & 7); i++) s += i return s } return f(13)").equals("10");
		// abs/min/max d'un `integer | big_integer` : un entier reste un entier (un index), un big_integer reste exact
		code_v5_("global W = 50 function f(c) { var t = [10, 20, 30] return t[Math.abs(c \\ W)] } return f(-103)").equals("30");
		code_v5_("function f(c) { var t = [10, 20, 30] return [t[Math.min(c \\ 2, 2)], t[Math.max(0, c >> 1)]] } return f(3)").equals("[20, 20]");
		code_v5_("function f(c) { return Math.abs(c \\ 1) == 1L << 70 } return f(-(1L << 70))").equals("true");
		code_v5_("function f(c) { return [Math.min(c >> 1, 3), Math.max(c >> 1, 3) == 1L << 69] } return f(1L << 70)").equals("[3, true]");
		code_v5_("function g(big_integer z) { return z + 1 } function f(c) { big_integer z = Math.abs(c \\ 1) return [z, g(Math.max(c \\ 1, 0))] } return f(-8)").equals("[8, 1]");
		code_v5_("function f(c) { return Math.pow(c >> 1, 2) } return f(-8)").equals("16.0");
		// Forme méthode : le receveur integer | big_integer compilait vers une surcharge Java introuvable
		code_v5_("global W = 50 function f(c) { var t = [10, 20, 30] return [t[(c \\ W).abs()], t[(c >> 1).min(2)], t[(c >> 6).setBit(0)]] } return f(103)").equals("[30, 30, 20]");
		code_v5_("function f(c) { return [(c \\ 1).abs() == 1L << 70, (c >> 1).max(3) == 1L << 69] } return f(-(1L << 70))").equals("[true, false]");
		// abs/min/max d'un `integer | real` : un entier reste un entier en v5
		code_v5_("function f(c) { var x = c > 0 ? -2 : 1.5 return [Math.abs(x), Math.min(x, 1), x.abs()] } return [f(1), f(-1)]").equals("[[2, -2, 2], [1.5, 1.0, 1.5]]");
		code_v5_("global t = [10, 20, 30] function g(integer | real y) { return t[Math.abs(y)] } return [g(-2), g(1.0)]").equals("[30, 20]");
	}

	@Test
	public void testSortAndJson() throws Exception {
		section("Tri par défaut (#bug : comparaison double lossy)");
		code_v4("return arraySort([3L, 1L, 2L])").equals("[1, 2, 3]");
		// Gros bigints différant en deçà de la précision double : doivent être
		// triés EXACTEMENT (une comparaison double les verrait égaux).
		code_v4("return arraySort([(1L << 70) + 2, (1L << 70) + 1, (1L << 70)])[0] == 1L << 70").equals("true");
		code_v4("var a = arraySort([(1L << 70) + 1, (1L << 70)]) return a[0] == 1L << 70").equals("true");
		code_v4("return arraySort([(1L << 100), 5L, (1L << 50)])[0] == 5L").equals("true");

		section("jsonEncode (#bug : valeur tronquée -> JSON invalide)");
		code_v4_("return jsonEncode(5L)").equals("\"5\"");
		// Au-delà de 64 bits : le nombre COMPLET (pas la string cropée) -> JSON valide
		code_v4_("return jsonEncode(1L << 70)").equals("\"1180591620717411303424\"");
		code_v4_("return jsonEncode([5L, (1L << 80)])").equals("\"[5,1208925819614629174706176]\"");
		// round-trip : encode produit du JSON valide (le décode d'un entier
		// surdimensionné donne un real, JSON n'ayant pas de type entier arbitraire)
		code_v4_("return jsonEncode(jsonDecode(jsonEncode(123L)))").equals("\"123\"");
	}

	/**
	 * un big_integer rangé dans un emplacement non typé en Java (champ
	 * statique, champ d'objet dynamique, case de tableau, valeur de map, globale,
	 * box) était tronqué à 64 bits par les opérations binaires composées, ce qui
	 * faisait ensuite planter la lecture du champ (castée en BigIntegerValue).
	 */
	@Test
	public void testCompoundAssignOnUntypedSlots() throws Exception {
		section("Opérations composées sur des emplacements non typés");

		// Le repro du rapport
		code_v4_("class Z { private static BigInteger bigInt = 0L; public static BigInteger t() { debug(Z.bigInt); Z.bigInt |= 1; debug(Z.bigInt); return Z.bigInt; } } return Z.t();").equals("1");

		// Champ statique, accès qualifié et non qualifié
		code_v4_("class Z { public static BigInteger b = 1L << 100; public static void t() { Z.b |= 1; } } Z.t(); return Z.b == (1L << 100) + 1;").equals("true");
		code_v4_("class Z { public static BigInteger b = 1L << 100; public static void t() { b |= 1; } } Z.t(); return Z.b == (1L << 100) + 1;").equals("true");
		code_v4_("class Z { public static BigInteger b = 0xFFL; public static void t() { Z.b &= 0x0FL; } } Z.t(); return Z.b;").equals("15");
		code_v4_("class Z { public static BigInteger b = 0xFFL; public static void t() { Z.b ^= 0x0FL; } } Z.t(); return Z.b;").equals("240");
		code_v4_("class Z { public static BigInteger b = 1L; public static void t() { Z.b <<= 100; } } Z.t(); return Z.b == 1L << 100;").equals("true");
		code_v4_("class Z { public static BigInteger b = 1L << 100; public static void t() { Z.b >>= 100; } } Z.t(); return Z.b;").equals("1");
		code_v4_("class Z { public static BigInteger b = 1L << 100; public static void t() { Z.b \\= 1L << 50; } } Z.t(); return Z.b == 1L << 50;").equals("true");
		code_v4_("class Z { public static BigInteger b = 1L << 100; public static void t() { Z.b++; } } Z.t(); return Z.b == (1L << 100) + 1;").equals("true");
		code_v4_("class Z { public static BigInteger b = 1L << 100; public static void t() { Z.b--; } } Z.t(); return Z.b == (1L << 100) - 1;").equals("true");
		// Héritage : champ déclaré dans la classe parente
		code_v4_("class A { public static BigInteger b = 1L << 100; } class B extends A {} B.b |= 1; return B.b == (1L << 100) + 1;").equals("true");
		// Boucle mêlant décalage et ou binaire : 201 bits à 1
		code_v4_("class Z { public static BigInteger b = 1L; public static BigInteger t() { for (var i = 0; i < 200; i++) { b <<= 1; b |= 1; } return b; } } return Z.t() == (1L << 201) - 1;").equals("true");

		// Champ d'instance lu/écrit par le chemin dynamique
		code_v4_("class Z { public BigInteger b = 1L << 100; public void t() { this.b |= 1; } } var z = new Z(); z.t(); return z.b == (1L << 100) + 1;").equals("true");
		code_v4_("class Z { public BigInteger b = 1L << 100; } var z = new Z(); z.b |= 1; return z.b == (1L << 100) + 1;").equals("true");

		// Globale, case de tableau, valeur de map, variable capturée (box)
		code_v4_("global g = 1L << 100; g |= 1; return g == (1L << 100) + 1;").equals("true");
		code_v4_("var a = [1L << 100]; a[0] |= 1; return a[0] == (1L << 100) + 1;").equals("true");
		code_v4_("var a = [1L << 100]; a[0]++; return a[0] == (1L << 100) + 1;").equals("true");
		code_v4_("var m = ['k': 1L << 100]; m['k'] |= 1; return m['k'] == (1L << 100) + 1;").equals("true");
		code_v4_("var m = ['k': 1L << 100]; m['k']++; return m['k'] == (1L << 100) + 1;").equals("true");
		code_v4_("var x = 1L << 100; var f = function() { x |= 1; }; f(); return x == (1L << 100) + 1;").equals("true");
		code_v4_("class Z { public static Array<BigInteger> a = [1L << 100]; } Z.a[0] |= 1; return Z.a[0] == (1L << 100) + 1;").equals("true");

		// Non-régression : sans big_integer, les entiers restent sur 64 bits
		code_v4_("var a = [12]; a[0] |= 1; return a[0];").equals("13");
		code_v4_("var m = ['k': 12]; m['k'] <<= 2; return m['k'];").equals("48");
		code_v4_("var a = [-1]; a[0] >>>= 60; return a[0];").equals("15");
		code_v4_("var a = [7]; a[0] \\= 2; return a[0];").equals("3");
		code_v4_("global g = 12; g |= 1; return g;").equals("13");
		code_v4_("class Z { public static integer b = 12; public static void t() { b |= 1; } } Z.t(); return Z.b;").equals("13");
	}

	/** Un entier rangé dans une case big_integer ne compilait pas (COMPILE_JAVA) : `(BigIntegerValue) m.set(2l, k)`. */
	@Test
	public void testIntegerStoredInBigIntegerElement() throws Exception {
		section("Entier rangé dans une case de Map/Array<big_integer>");

		for (var c : new String[] {
			"Map<integer, big_integer> m = [:]; integer k = 5; m[2] = k; return m[2] + (1L << 100) == (1L << 100) + 5;",
			"Map<integer, big_integer> m = [:]; integer k = 5; return (m[2] = k) + (1L << 100) == (1L << 100) + 5;",
			"Array<big_integer> a = [0L, 0L, 0L]; integer k = 5; a[2] = k; return a[2] + (1L << 100) == (1L << 100) + 5;",
			"Array<big_integer> a = [0L, 0L, 0L]; integer k = 5; return (a[2] = k) + (1L << 100) == (1L << 100) + 5;",
			"Map<integer, big_integer> m = [:]; m[2] = 5; return m[2] instanceof BigInteger;",
			"Map<integer, big_integer> m = [:]; big_integer k = 1L << 100; m[2] = k; return m[2] == 1L << 100;",
			"Array<big_integer> a = [0L]; real r = 3.0; a[0] = r; return a[0] + (1L << 100) == (1L << 100) + 3;",
			"Map<integer, big_integer?> m = [:]; integer k = 5; m[2] = k; return m[2] + (1L << 100) == (1L << 100) + 5;",
		}) {
			code_v4_(c).equals("true");
			code_strict_v4_(c).equals("true");
		}
		// null et any gardent l'écriture brute
		code_v4_("Map<integer, big_integer?> m = [:]; m[2] = null; return m[2];").equals("null");
		code_v4_("Array<big_integer> a = [0L]; var x = 7L << 80; a[0] = x; return a[0] == 7L << 80;").equals("true");
	}

	/** `big_integer?` ne compilait pas (COMPILE_JAVA), une union tronquait à 64 bits. */
	@Test
	public void testCompoundBitAssignOnNullableAndUnion() throws Exception {
		section("Opérations composées de bits sur big_integer? et sur une union");

		// Le motif de l'IA en prod
		var prod = "function f(Array<integer> blockers, integer tb) { Map<integer, big_integer> shadows = [1: 5L]; big_integer? hidden = 2L; for (var b in blockers) { var sh = shadows[b - tb]; (sh != null) && (hidden |= sh!); } return hidden; } return f([1, 2], 0);";
		code_v4_(prod).equals("7");
		code_strict_v4_(prod).equals("7");

		// Locale, les six opérateurs
		code_v4_("big_integer? h = 1L << 100; h |= 1; return h == (1L << 100) + 1;").equals("true");
		code_v4_("big_integer? h = 12L; h &= 10L; return h;").equals("8");
		code_v4_("big_integer? h = 12L; h ^= 10L; return h;").equals("6");
		code_v4_("big_integer? h = 1L; h <<= 100; return h == 1L << 100;").equals("true");
		code_v4_("big_integer? h = 1L << 100; h >>= 99; return h;").equals("2");
		code_v4_("big_integer? h = 1L << 100; h >>>= 99; return h;").equals("2");
		code_strict_v4_("big_integer? h = 1L << 100; h |= 1; return h == (1L << 100) + 1;").equals("true");
		// Valeur de l'affectation, narrowing vers null
		code_v4_("big_integer? h = 3L; var r = (h |= 4); return r;").equals("7");
		code_v4_("big_integer? h = 3L; if (h == null) { h |= 5 } return h;").equals("3");

		// Paramètre, champ sans `this`, globale
		code_v4_("function f(big_integer? h) { h <<= 100; return h == 1L << 100; } return f(1L);").equals("true");
		code_v4_("class A { big_integer? f = 1L << 100; m() { f |= 1; return f == (1L << 100) + 1; } } return new A().m();").equals("true");
		// Champ narrowé vers null : le résultat est casté vers son type déclaré
		code_v4_("class A { big_integer? f = null; m() { if (f == null) { f |= 5 } return f; } } return new A().m();").equals("5");
		code_v4_("class A { integer? f = null; m() { if (f == null) { f |= 5 } return f; } } return new A().m();").equals("5");
		code_v4_("global big_integer? g = 1L; function f() { g <<= 100; } f(); return g == 1L << 100;").equals("true");
		code_strict_v4_("global big_integer? g = 1L << 100; g |= 1; return g == (1L << 100) + 1;").equals("true");

		// Union contenant big_integer : promotion au runtime, sans troncature
		code_v4_("integer | big_integer h = 1L << 100; h |= 1; return h == (1L << 100) + 1;").equals("true");
		code_v4_("integer | big_integer h = 1L << 100; h >>= 99; return h;").equals("2");
		code_v4_("integer | big_integer h = 5L; h <<= 100; return h == 5L << 100;").equals("true");
		code_v4_("big_integer | string h = 1L << 100; h |= 1; return h == (1L << 100) + 1;").equals("true");
		code_v4_("global integer | big_integer g = 1L << 100; g |= 1; return g == (1L << 100) + 1;").equals("true");
		code_v4_("class A { integer | big_integer f = 1L << 100; m() { f |= 1; return f == (1L << 100) + 1; } } return new A().m();").equals("true");
		code_v4_("integer | big_integer h = 12; h |= 1; return h;").equals("13");

		// Non-régression : sans big_integer possible, la variante long reste
		code_v4_("integer? h = 12; h |= 1; return h;").equals("13");
		code_v4_("integer | real h = 12; h |= 1; return h;").equals("13");
		code_v4_("global integer? g = 12; g |= 1; return g;").equals("13");
		code_v4_("class A { integer? f = 12; m() { f |= 1; return f; } } return new A().m();").equals("13");
	}

	/** Un opérande `big_integer?` fait un big_integer : `m[k] | 1` sur une `Map<integer, big_integer>`. */
	@Test
	public void testBitOpsOnNullableBigInt() throws Exception {
		section("Opérateurs de bits sur big_integer?");
		code_v4_("big_integer? h = 1L << 100; return (h | 1) == (1L << 100) + 1;").equals("true");
		code_v4_("big_integer? h = 1L << 100; return (1 | h) == (1L << 100) + 1;").equals("true");
		code_v4_("big_integer? h = 1L << 100; return (h ^ 1) == (1L << 100) + 1;").equals("true");
		code_v4_("big_integer? h = 1L; return (h << 100) == 1L << 100;").equals("true");
		code_v4_("big_integer? h = 1L << 100; return h >> 99;").equals("2");
		code_v4_("big_integer? h = 1L << 100; return h >>> 99;").equals("2");
		code_v4_("big_integer? h = 1L << 100; return (h \\ 2) == 1L << 99;").equals("true");
		code_v4_("big_integer? h = 1L << 100; return ~h == -(1L << 100) - 1;").equals("true");
		code_strict_v4_("function f(big_integer? h) { return h | 1; } return f(1L << 100) == (1L << 100) + 1;").equals("true");
		code_v4_("Map<integer, big_integer> m = [1: 1L << 100]; return (m[1] | 1) == (1L << 100) + 1;").equals("true");
		// null vaut 0, sans erreur
		code_v4_("big_integer? h = null; return h | 5;").equals("5");
		code_v4_("big_integer? h = null; h |= 5; return h;").equals("5");
		// Le résultat reste utilisable comme un integer
		code_v4_("Array<integer> a = [10, 20, 30, 40]; big_integer? b = 7L; return a[b & 3];").equals("40");
		code_v4_("big_integer? b = 6L; if (b & 2) { return 1 } return 0;").equals("1");
		code_v4_("Map<integer, big_integer> m = [1: 6L]; integer x = m[1] & 3; return x;").equals("2");
	}

	/** `\=` passait par la variante long : refusée par javac sur un big_integer, tronquée sur any. */
	@Test
	public void testIntDivAssign() throws Exception {
		section("Division entière composée sur big_integer");
		code_v4_("big_integer h = 1L << 100; h \\= 3; return h == (1L << 100) \\ 3;").equals("true");
		code_v4_("big_integer? h = 10L; h \\= 3; return h;").equals("3");
		code_v4_("class A { big_integer f = 10L; m() { f \\= 3; return f; } } return new A().m();").equals("3");
		code_v4_("global big_integer? g = 10L; g \\= 3; return g;").equals("3");
		code_v4_("integer | big_integer h = 1L << 100; h \\= 2; return h == 1L << 99;").equals("true");
		code_v4_("any h = 1L << 100; h \\= 2; return h == 1L << 99;").equals("true");
		code_v4_("integer h = 10; h \\= 3; return h;").equals("3");
	}

	/** Le résultat d'une opération sur un `big_integer?` n'est jamais null : il se convertit en big_integer. */
	@Test
	public void testArithmeticAssignOnNullableBigInt() throws Exception {
		section("Opérations composées arithmétiques sur big_integer? null");
		code_v4_("big_integer? h = null; h += 5; return h;").equals("5");
		code_v4_("big_integer? h = null; h -= 5; return h;").equals("-5");
		code_v4_("big_integer? h = null; h *= 5; return h;").equals("0");
		code_v4_("big_integer? h = null; h++; return h;").equals("1");
		code_v4_("big_integer? h = 3L; h /= 2; return h;").equals("1");
		code_v4_("class A { big_integer? f = null; m() { f += 5; return f; } } return new A().m();").equals("5");
		code_v4_("class A { big_integer? f = null; m() { f++; return f; } } return new A().m();").equals("1");
		code_v4_("global big_integer? g = null; g += 5; return g;").equals("5");
		code_v4_("function f(big_integer? h) { h += 5; return h; } return f(null);").equals("5");
		code_v4_("big_integer? h = 1L << 100; h += 1; return h == (1L << 100) + 1;").equals("true");
		// null vaut 0, sans erreur journalisée, aussi face à un grand nombre
		code_v4_("big_integer? h = null; h += 1L << 100; return h == 1L << 100;").equals("true");
	}

	/** Une union d'entiers déclarée (`integer | big_integer`) promeut au runtime, sans troncature. */
	@Test
	public void testBitOpsOnIntegerUnion() throws Exception {
		section("Opérateurs de bits sur une union integer | big_integer");
		code_v4_("integer | big_integer h = 1L << 100; return (h | 1) == (1L << 100) + 1;").equals("true");
		code_v4_("integer | big_integer h = 1L; return (h << 100) == 1L << 100;").equals("true");
		code_v4_("integer | big_integer h = 1L << 100; return h >> 99;").equals("2");
		code_v4_("integer | big_integer h = 1L << 100; return (h \\ 2) == 1L << 99;").equals("true");
		code_v4_("integer | big_integer h = 1L << 100; return ~h == -(1L << 100) - 1;").equals("true");
		code_v4_("integer | big_integer | null h = 1L << 100; return (h | 1) == (1L << 100) + 1;").equals("true");
		code_v4_("integer | big_integer h = 12; return h | 1;").equals("13");
		code_v4_("integer | big_integer h = 5; return ~h;").equals("-6");
		// Un retour de native surchargée (integer | real | big_integer) reste un integer
		code_v4("var x = abs(-5); return x | 1;").equals("5");
	}

	/** Le champ statique et la variable capturée `big_integer?` ne connaissent pas leur type. */
	@Test
	public void testBitAssignOnNullableBigIntBox() throws Exception {
		section("Opérations composées de bits sur un champ statique ou une variable capturée big_integer?");
		code_v4_("class A { static big_integer? f = null; static m() { f |= 5; return f; } } return A.m();").equals("5");
		code_v4_("class A { static big_integer? f = 1L << 100; static m() { f |= 1; return f == (1L << 100) + 1; } } return A.m();").equals("true");
		code_v4_("big_integer? h = null; var g = function() { h |= 5; }; g(); return h;").equals("5");
		code_v4_("big_integer h = 1L << 100; var g = function() { h |= 1; }; g(); return h == (1L << 100) + 1;").equals("true");
	}

	/** Une clé absente de map ou un null rangé dans un Box se convertit en big_integer. */
	@Test
	public void testCompoundAssignOnBigIntContainers() throws Exception {
		section("Opérations composées sur une map, un tableau, un champ statique ou une variable capturée big_integer");
		code_v4_("Map<integer, big_integer> m = [:]; m[1] |= 1; big_integer x = m[1]; return x;").equals("1");
		code_v4_("Map<integer, big_integer> m = [:]; m[1] += 1; return m[1] instanceof BigInteger;").equals("true");
		code_v4_("Map<integer, big_integer> m = [1: 1L << 100]; m[1] |= 1; return m[1] == (1L << 100) + 1;").equals("true");
		code_v4_("big_integer h = 10L; var g = function() { h /= 4; }; g(); return h;").equals("2");
		code_v4_("big_integer? h = null; var g = function() { h += 5; }; g(); return h instanceof BigInteger;").equals("true");
		code_v4_("class A { static big_integer? f = null; static m() { f += 5; return f; } } return A.m();").equals("5");
		code_v4_("Map<integer, big_integer> m = [:]; var r = (m[1] |= 1); return [r, m[1] instanceof BigInteger];").equals("[1, true]");
		code_v4_("function f(real x) { return x; } Array<big_integer> a = [10L]; return [f(a[0] /= 4), a[0]];").equals("[2.5, 2]");
	}

	/** affectations dans un champ statique big_integer (stocké en Object). */
	@Test
	public void testStaticFieldAssign() throws Exception {
		section("Affectation d'un champ statique big_integer");
		code_v4_("class Z { public static BigInteger b = 0L; } Z.b = 5; return Z.b;").equals("5");
		code_v4_("class Z { public static BigInteger b = 0L; public static void t() { b = 5; } } Z.t(); return Z.b;").equals("5");
		code_v4_("class Z { public BigInteger b = 0L; } var z = new Z(); z.b = 5; return z.b;").equals("5");
		code_v4_("class Z { public BigInteger b = 0L; public void t() { b = 5; } } var z = new Z(); z.t(); return z.b;").equals("5");
		code_v4_("class Z { public static BigInteger b = 10L; public static void t() { Z.b += 1; } } Z.t(); return Z.b;").equals("11");
		code_v4_("class Z { public static BigInteger b = 10L; public static void t() { Z.b -= 3; } } Z.t(); return Z.b;").equals("7");
		code_v4_("class Z { public static BigInteger b = 10L; public static void t() { Z.b *= 3; } } Z.t(); return Z.b;").equals("30");
		code_v4_("class Z { public static BigInteger b = 10L; public static void t() { Z.b %= 3; } } Z.t(); return Z.b;").equals("1");
		code_v4_("class Z { public static BigInteger b = 2L; public static void t() { Z.b **= 10; } } Z.t(); return Z.b;").equals("1024");
		// `/` renvoie un real : la division tronque vers le big_integer
		code_v4_("big_integer x = 10L; x /= 2; return x;").equals("5");
		code_v4_("big_integer x = 7L; x /= 2; return x;").equals("3");
		code_v4_("class Z { public static BigInteger b = 10L; } Z.b /= 4; return Z.b;").equals("2");
		code_v4_("class Z { public static BigInteger b = 10L; } Z.b /= 4; return Z.b + 1;").equals("3");
	}

	/** `??=` sur un champ statique ne compilait pas, quel que soit le type. */
	@Test
	public void testCoalesceAssignStaticField() throws Exception {
		section("`??=` sur un champ statique");
		// Un champ statique numérique vaut 0 (pas null) : `??=` ne le remplace donc pas
		code_v4_("class Z { public static BigInteger b; public static BigInteger t() { b ??= 5; return b; } } return Z.t();").equals("0");
		code_v4_("class Z { public static BigInteger b = 7L; public static BigInteger t() { b ??= 5; return b; } } return Z.t();").equals("7");
		code_v4_("class Z { public static integer b; public static integer t() { b ??= 5; return b; } } return Z.t();").equals("0");
		code_v4_("class Z { public static integer b = 3; public static integer t() { b ??= 5; return b; } } return Z.t();").equals("3");
		code_v4_("class Z { public static integer b; } Z.b ??= 5; return Z.b;").equals("0");
		code_v4("class Z { public static string s; public static string t() { s ??= 'x'; return s; } } return Z.t();").equals("\"x\"");
		// v5 : un champ string ou Array non initialisé vaut "" / [] et non null
		code_v5_("class Z { public static string s; public static string t() { s ??= 'x'; return s; } } return Z.t();").equals("\"\"");
		code_v4_("class Z { public static b; public static t() { b ??= 5; return b; } } return Z.t();").equals("5");
		code_v4("class Z { public static Array a; public static Array t() { a ??= [1]; return a; } } return Z.t();").equals("[1]");
		code_v5_("class Z { public static Array a; public static Array t() { a ??= [1]; return a; } } return Z.t();").equals("[]");
		code_v5_("class Z { public static Array? a; public static Array? t() { a ??= [1]; return a; } } return Z.t();").equals("[1]");
	}
}
