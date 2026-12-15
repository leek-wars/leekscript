package leekscript.runner.classes;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

import leekscript.runner.AI;
import leekscript.runner.LeekRunException;
import leekscript.runner.values.ArrayLeekValue;
import leekscript.runner.values.LegacyArrayLeekValue;

public class StringClass {

	// Chaînes d'un caractère Latin-1, partagées : un parcours caractère par caractère n'en alloue pas une
	// par caractère. Sans effet visible : les chaînes se comparent par contenu (AI#stringEquals)
	private static final String[] LATIN1_CHARS = new String[256];
	static {
		for (int c = 0; c < 256; c++) LATIN1_CHARS[c] = String.valueOf((char) c);
	}

	/** Le caractère `c` en chaîne (`charAt`, `s[i]`). */
	public static String charString(char c) {
		return c < 256 ? LATIN1_CHARS[c] : String.valueOf(c);
	}

	public static String charAt(AI ai, String string, long index) {
		if (index < 0 || index >= string.length())
			return null;
		return charString(string.charAt((int) index));
	}

	public static long codePointAt(AI ai, String string) {
		if (string.length() == 0)
			return 0;
		return string.codePointAt(0);
	}

	public static long codePointAt(AI ai, String string, long index) {
		if (index < 0 || index >= string.length())
			return 0;
		return string.codePointAt((int) index);
	}

	public static String fromCodePoint(AI ai, long codePoint) {
		if (codePoint < 0 || codePoint > Character.MAX_CODE_POINT || (codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE))
			return null;
		if (codePoint <= Character.MAX_VALUE) return charString((char) codePoint);
		return new String(Character.toChars((int) codePoint));
	}

	public static long length(AI ai, String string) throws LeekRunException {
		ai.ops(1);
		return string.length();
	}

	public static String substring(AI ai, String string, long index) throws LeekRunException {
		boolean valid = index >= 0 && index < string.length();
		// Facturé sur ce qui est copié : un appel invalide (null) ne coûte que le minimum
		ai.ops(substringOps(valid ? string.length() - (int) index : 0));
		if (!valid) {
			return null;
		}
		return string.substring((int) index, string.length());
	}

	public static String substring(AI ai, String string, long index, long length) throws LeekRunException {
		boolean valid = index >= 0 && index < string.length() && length >= 0 && index + length <= string.length();
		ai.ops(substringOps(valid ? (int) length : 0));
		if (!valid) {
			return null;
		}
		return string.substring((int) index, (int) index + (int) length);
	}

	public static String replace(AI ai, String string, String search, String replace) throws LeekRunException {
		// Worst case for output size: every char in `string` is replaced by `replace`
		// (when search="" this is exactly what happens). Bill the upper bound so a
		// hostile AI can't amplify memory faster than its ops budget.
		ai.ops(Math.max(1L, (long) string.length() * Math.max(1, replace.length())) + searchOps(string.length(), search.length()));
		return string.replace(search, replace);
	}

	/**
	 * Coûts calibrés par BenchStringCosts (générateur) : fabriquer une chaîne coûte ~4 ops, copier
	 * ~0,25 op par caractère ; un morceau de split (une chaîne + sa place dans le tableau) ~30 ops.
	 */
	private static final int SPLIT_PART_OPS = 30;

	private static long substringOps(int length) {
		return 4 + length / 4;
	}

	/** startsWith / endsWith ne comparent que le préfixe (ou le suffixe). */
	private static long prefixOps(String string, String prefix) {
		return 1 + Math.min(string.length(), prefix.length());
	}

	/**
	 * Changer la casse : ~1 op par caractère ASCII, mais 5 à 25 au-delà (tables Unicode ; certains
	 * caractères Latin-1 comme ÿ, µ ou ß sortent aussi du Latin-1 ou allongent le résultat). Le
	 * décompte des caractères non ASCII est un parcours bon marché.
	 */
	private static long caseOps(String string) {
		int wide = 0;
		for (int i = 0; i < string.length(); i++) {
			if (string.charAt(i) > 0x7F) wide++;
		}
		return 1 + string.length() + 8L * wide;
	}

	/**
	 * String.indexOf compare naïvement : au pire (n - m + 1) × m caractères (botte « aaa…a »,
	 * aiguille « aa…ab »), quadratique pour une longue aiguille ; le Boyer-Moore du split par
	 * motif littéral aussi (aiguille « baa…a »). Facturé sur ce pire cas, au
	 * dixième d'op par caractère du simple balayage : une aiguille d'un caractère coûte n / 10.
	 */
	private static long searchOps(int length, int needleLength) {
		if (needleLength == 0 || needleLength > length) return 1;
		return 1 + (long) (length - needleLength + 1) * needleLength / 10;
	}

	public static long indexOf(AI ai, String string, String needle) throws LeekRunException {
		ai.ops(searchOps(string.length(), needle.length()));
		return string.indexOf(needle);
	}

	public static long indexOf(AI ai, String string, String needle, long from) throws LeekRunException {
		// Bornage identique à String.indexOf (négatif = 0), sans le cast long → int qui boucle
		int start = (int) Math.clamp(from, 0, string.length());
		ai.ops(searchOps(string.length() - start, needle.length()));
		return string.indexOf(needle, start);
	}

	public static boolean contains(AI ai, String string, String needle) throws LeekRunException {
		ai.ops(searchOps(string.length(), needle.length()));
		return string.contains(needle);
	}

	public static LegacyArrayLeekValue split_v1_3(AI ai, String string, String delimiter) throws LeekRunException {
		return split_v1_3(ai, string, delimiter, 0);
	}

	public static LegacyArrayLeekValue split_v1_3(AI ai, String string, String delimiter, long limit) throws LeekRunException {
		var parts = chargedSplit(ai, string, delimiter, limit);
		var result = new LegacyArrayLeekValue(ai);
		for (var element : parts) {
			result.pushNoClone(ai, element);
		}
		return result;
	}

	public static ArrayLeekValue split(AI ai, String string, String delimiter) throws LeekRunException {
		// LS5 : limite par défaut -1 → conserve les chaînes vides en fin (`"a,b,".split(",")`
		// = ["a", "b", ""]). v4 (gelé) : 0 → Java supprime les vides de fin (["a", "b"]).
		return split(ai, string, delimiter, ai.getVersion() >= 5 ? -1 : 0);
	}

	public static ArrayLeekValue split(AI ai, String string, String delimiter, long limit) throws LeekRunException {
		var parts = chargedSplit(ai, string, delimiter, limit);
		var result = new ArrayLeekValue(ai, parts.size());
		for (var element : parts) {
			result.pushNoClone(ai, element);
		}
		return result;
	}

	/** Les morceaux d'un split, facturés : la recherche du séparateur, puis chaque morceau. */
	private static List<String> chargedSplit(AI ai, String string, String delimiter, long limit) throws LeekRunException {
		ai.ops(Math.max(1 + string.length(), searchOps(string.length(), delimiter.length())));
		var parts = splitLiteral(string, delimiter, (int) limit);
		ai.ops(SPLIT_PART_OPS * parts.size());
		return parts;
	}

	/**
	 * `string.split(Pattern.quote(delimiter), limit)` sans expression régulière (ni Pattern compilé ni
	 * Matcher à chaque appel) : mêmes morceaux, même traitement de la limite (cf Pattern#split).
	 * Un séparateur vide garde le chemin de Java, dont les correspondances vides ont leurs règles.
	 */
	public static List<String> splitLiteral(String string, String delimiter, int limit) {
		if (delimiter.isEmpty()) return Arrays.asList(string.split(Pattern.quote(delimiter), limit));
		int start = string.indexOf(delimiter);
		if (start < 0) return List.of(string);
		var parts = new java.util.ArrayList<String>();
		int index = 0;
		for (; start >= 0 && (limit <= 0 || parts.size() < limit - 1); start = string.indexOf(delimiter, index)) {
			parts.add(string.substring(index, start));
			index = start + delimiter.length();
		}
		parts.add(string.substring(index));
		if (limit == 0) {
			while (!parts.isEmpty() && parts.getLast().isEmpty()) parts.removeLast();
		}
		return parts;
	}

	public static String toLower(AI ai, String string) throws LeekRunException {
		ai.ops(caseOps(string));
		return string.toLowerCase();
	}

	public static String toUpper(AI ai, String string) throws LeekRunException {
		ai.ops(caseOps(string));
		return string.toUpperCase();
	}

	public static boolean startsWith(AI ai, String string, String prefix) throws LeekRunException {
		ai.ops(prefixOps(string, prefix));
		return string.startsWith(prefix);
	}

	public static boolean endsWith(AI ai, String string, String prefix) throws LeekRunException {
		ai.ops(prefixOps(string, prefix));
		return string.endsWith(prefix);
	}

	public static String trim(AI ai, String string) throws LeekRunException {
		ai.stringOps(string.length());
		return string.trim();
	}
}
