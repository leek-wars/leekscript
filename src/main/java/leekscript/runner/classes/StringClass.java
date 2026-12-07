package leekscript.runner.classes;

import java.util.regex.Pattern;

import leekscript.runner.AI;
import leekscript.runner.LeekRunException;
import leekscript.runner.values.ArrayLeekValue;
import leekscript.runner.values.LegacyArrayLeekValue;

public class StringClass {

	public static String charAt(AI ai, String string, long index) {
		if (index < 0 || index >= string.length())
			return null;
		return String.valueOf(string.charAt((int) index));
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
		return new String(Character.toChars((int) codePoint));
	}

	public static long length(AI ai, String string) throws LeekRunException {
		ai.ops(1);
		return string.length();
	}

	public static String substring(AI ai, String string, long index) throws LeekRunException {
		ai.ops(1 + Math.max(0, string.length() - (int) index) / 10);
		if (string.length() <= index || index < 0) {
			return null;
		}
		return string.substring((int) index, string.length());
	}

	public static String substring(AI ai, String string, long index, long length) throws LeekRunException {
		ai.ops(1 + Math.max(0, (int) length) / 10);
		if (string.length() <= index || index < 0 || index + length > string.length() || length < 0) {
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
		ai.ops(Math.max(1 + string.length(), searchOps(string.length(), delimiter.length())));
		var result = new LegacyArrayLeekValue(ai);
		for (var element : string.split(Pattern.quote(delimiter), (int) limit)) {
			result.pushNoClone(ai, element);
		}
		return result;
	}

	public static ArrayLeekValue split(AI ai, String string, String delimiter) throws LeekRunException {
		// LS5 (#3419) : limite par défaut -1 → conserve les chaînes vides en fin (`"a,b,".split(",")`
		// = ["a", "b", ""]). v4 (gelé) : 0 → Java supprime les vides de fin (["a", "b"]).
		return split(ai, string, delimiter, ai.getVersion() >= 5 ? -1 : 0);
	}

	public static ArrayLeekValue split(AI ai, String string, String delimiter, long limit) throws LeekRunException {
		ai.ops(Math.max(1 + string.length(), searchOps(string.length(), delimiter.length())));
		var parts = string.split(Pattern.quote(delimiter), (int) limit);
		var result = new ArrayLeekValue(ai, parts.length);
		for (var element : parts) {
			result.pushNoClone(ai, element);
		}
		return result;
	}

	public static String toLower(AI ai, String string) throws LeekRunException {
		ai.ops(1 + string.length());
		return string.toLowerCase();
	}

	public static String toUpper(AI ai, String string) throws LeekRunException {
		ai.ops(1 + string.length());
		return string.toUpperCase();
	}

	public static boolean startsWith(AI ai, String string, String prefix) throws LeekRunException {
		ai.ops(1 + string.length());
		return string.startsWith(prefix);
	}

	public static boolean endsWith(AI ai, String string, String prefix) throws LeekRunException {
		ai.ops(1 + string.length());
		return string.endsWith(prefix);
	}

	public static String trim(AI ai, String string) throws LeekRunException {
		int n = string.length() / AI.STRING_CHARS_PER_OPERATION;
		if (n > 0) ai.ops(n);
		return string.trim();
	}
}
