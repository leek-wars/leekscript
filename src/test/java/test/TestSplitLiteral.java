package test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.Random;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import leekscript.runner.classes.StringClass;

/** StringClass.splitLiteral découpe comme `split(Pattern.quote(séparateur), limite)`, qu'il remplace. */
public class TestSplitLiteral {

	@Test
	public void sameAsQuotedPattern() {
		var random = new Random(42);
		String alphabet = "ab,;";
		String[] fixed = { "", ",", ",,", "a", "a,", ",a", "a,,b,", ",,a,,", "aaa", "abab" };
		String[] delimiters = { ",", ",,", "a", "ab", "aa", "", ".", "\\", "$" };
		for (int round = 0; round < 20000; round++) {
			String string;
			if (round < fixed.length) string = fixed[round];
			else {
				var sb = new StringBuilder();
				int length = random.nextInt(12);
				for (int i = 0; i < length; i++) sb.append(alphabet.charAt(random.nextInt(alphabet.length())));
				string = sb.toString();
			}
			String delimiter = round % 3 == 0 ? delimiters[random.nextInt(delimiters.length)] : randomDelimiter(random, alphabet);
			for (int limit = -2; limit <= 5; limit++) {
				assertArrayEquals(string.split(Pattern.quote(delimiter), limit), StringClass.splitLiteral(string, delimiter, limit).toArray(),
					"\"" + string + "\" / \"" + delimiter + "\" / " + limit);
			}
		}
	}

	@Test
	public void charStringLatin1Shared() {
		assertSame(StringClass.charAt(null, "x9", 1), StringClass.charString('9'));
		assertEquals("é", StringClass.charString('é'));
		assertEquals("€", StringClass.charString('€'));
	}

	private static String randomDelimiter(Random random, String alphabet) {
		var sb = new StringBuilder();
		int length = 1 + random.nextInt(3);
		for (int i = 0; i < length; i++) sb.append(alphabet.charAt(random.nextInt(alphabet.length())));
		return sb.toString();
	}
}
