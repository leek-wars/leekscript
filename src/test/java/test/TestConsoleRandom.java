package test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import leekscript.compiler.LeekScript;
import leekscript.compiler.Options;
import leekscript.runner.Session;

/**
 * Console : rejouées dans une nouvelle session avec leurs graines, les lignes retirent les mêmes
 * nombres. C'est ce qui rend ses variables à une console qui a perdu sa session.
 */
@ExtendWith(SummaryExtension.class)
public class TestConsoleRandom extends TestCommon {

	private static final String[] LINES = {
		"var f = function() { return randInt(0, 1000000) }",
		"class A { static x = randInt(0, 1000000) } A.x",
		"[rand(), randInt(0, 1000000), randReal(0, 10), f()]",
		"var t = [1, 2, 3, 4, 5, 6, 7, 8]; t.shuffle(); t",
		"[f(), rand()]",
	};

	/** Résultat de chaque ligne ; une ligne qui échoue rend `error`. */
	private static List<String> play(String[] lines, long[] seeds) throws Exception {
		var session = new Session(LeekScript.MAX_VERSION, false);
		var results = new ArrayList<String>();
		for (int i = 0; i < lines.length; i++) {
			try {
				session.seed(seeds[i]);
				var ai = LeekScript.compileSnippet(lines[i], "AI", new Options(session));
				ai.maxOperations = 1_000_000;
				ai.maxRAM = 1_000_000;
				ai.init();
				ai.staticInit();
				results.add(ai.export(ai.runIA(session)));
			} catch (Exception e) {
				results.add("error");
			}
		}
		return results;
	}

	@Test
	public void testReplayWithSeeds() throws Exception {
		section("Console : rejeu par les graines");
		long[] seeds = { 11, 22, 33, 44, 55 };
		var first = play(LINES, seeds);
		assertEquals(first, play(LINES, seeds));
		// Une autre graine, un autre tirage : la graine sert bien.
		assertNotEquals(first, play(LINES, new long[] { 11, 22, 34, 44, 55 }));
	}

	@Test
	public void testFailedLineDoesNotShiftReplay() throws Exception {
		section("Console : une ligne en erreur, non rejouée, ne décale pas les tirages");
		String[] withError = { LINES[0], "f(); while (true) {}", LINES[4] };
		String[] replayed = { LINES[0], LINES[4] };
		var live = play(withError, new long[] { 1, 2, 3 });
		var replay = play(replayed, new long[] { 1, 3 });
		assertEquals("error", live.get(1));
		assertEquals(live.get(2), replay.get(1));
	}
}
