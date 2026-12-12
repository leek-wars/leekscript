package test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Random;

import org.junit.jupiter.api.Test;

import leekscript.common.Error;
import leekscript.compiler.LeekScript;
import leekscript.compiler.Options;
import leekscript.runner.AI;
import leekscript.runner.LeekRunException;
import leekscript.runner.Session;
import leekscript.runner.values.ArrayLeekValue;
import leekscript.runner.values.LegacyArrayLeekValue;
import leekscript.runner.values.SetLeekValue;

/**
 * RAM suivie par AI.allocateRAM / RamUsage.free : libérations dans le désordre (le dernier du
 * tableau vient boucher le trou) et au-delà de la capacité initiale du tableau, sans perte ni
 * double comptage. Le tableau est privé : son invariant (case i ↔ slot i, rien au-delà du
 * compte) est relu par réflexion, un emplacement mal recalé ne se voyant pas dans le compte.
 * Un tableau v1-v3 refusé faute de RAM reste intact. Le code compilé se partage entre les entités qui l'exécutent.
 * Suivi coupé (Options#enableRAM, exécution locale) : rien n'est suivi, compté ni limité ; il reste
 * actif par défaut, comme pour une IA de combat.
 */
public class TestRamTracking {

	@Test
	public void freeInAnyOrder() throws Exception {
		var ai = newAI(4);
		long ram = ai.getUsedRAM();
		var referents = new ArrayList<Object>();
		var usages = new ArrayList<AI.RamUsage>();
		for (int i = 0; i < 5000; i++) {
			var o = new Object();
			referents.add(o); // référents gardés vivants : seul free() rend la RAM
			usages.add(ai.allocateRAM(o, 3));
		}
		assertEquals(ram + 3 * 5000, ai.getUsedRAM());
		checkSlots(ai);

		Collections.shuffle(usages, new Random(42));
		for (int i = 0; i < 2500; i++) usages.get(i).free(ai);
		assertEquals(ram + 3 * 2500, ai.getUsedRAM());
		checkSlots(ai);

		usages.get(0).free(ai); // déjà libéré : rien de plus
		assertEquals(ram + 3 * 2500, ai.getUsedRAM());

		for (int i = 2500; i < 5000; i++) usages.get(i).free(ai);
		assertEquals(ram, ai.getUsedRAM());
		checkSlots(ai);
	}

	@Test
	public void collectedObjectsFreedAfterGC() throws Exception {
		var ai = newAI(4);
		// Point de départ après GC : rien de ce que newAI aurait laissé de ramassable ne tombe en cours de test
		for (int i = 0; i < 3; i++) {
			System.gc();
			Thread.sleep(10);
		}
		long ram = ai.getUsedRAM();
		var kept = new ArrayList<Object>();
		for (int i = 0; i < 5000; i++) {
			var o = new Object();
			if (i % 2 == 0) kept.add(o); // une moitié reste joignable, l'autre est ramassable
			ai.allocateRAM(o, 3);
		}
		assertEquals(ram + 3 * 5000, ai.getUsedRAM());
		// Le GC efface les références des objets ramassés : getUsedRAM les rend, et seulement eux
		for (int i = 0; i < 50 && ai.getUsedRAM() > ram + 3 * 2500; i++) {
			System.gc();
			Thread.sleep(10);
		}
		assertEquals(ram + 3 * 2500, ai.getUsedRAM());
		checkSlots(ai);
		kept.clear();
	}

	@Test
	public void legacyArrayIntactWhenOutOfMemory() throws Exception {
		var ai = newAI(3);
		var array = new LegacyArrayLeekValue(ai);
		// La limite tombe au milieu du 6e élément
		ai.setMaxRAM((int) ai.getUsedRAM() + 5 * LegacyArrayLeekValue.ELEMENT_RAM + 1);
		for (int i = 0; i < 5; i++) array.push(ai, (long) i);
		var e = assertThrows(LeekRunException.class, () -> array.push(ai, 5l));
		assertEquals(Error.OUT_OF_MEMORY, e.getError());
		// Le refus n'a pas ajouté d'élément (sa RAM reste comptée, comme en v4), le tableau reste utilisable
		assertEquals(5, array.size());
		long ram = ai.getUsedRAM();
		array.removeIndex(ai, 0);
		assertEquals(4, array.size());
		assertEquals(ram - LegacyArrayLeekValue.ELEMENT_RAM, ai.getUsedRAM());
	}

	@Test
	public void setOperationsChargeTheirResult() throws Exception {
		var ai = newAI(4);
		var ramField = SetLeekValue.class.getDeclaredField("ram");
		ramField.setAccessible(true);
		var a = new SetLeekValue(ai, new Object[] { 1l, 2l, 3l });
		var b = new SetLeekValue(ai, new Object[] { 3l, 4l });
		long ram = ai.getUsedRAM();
		var results = new SetLeekValue[] { a.setUnion(ai, b), a.setIntersection(ai, b), a.setDifference(ai, b), a.setDisjunction(ai, b) };
		// Libérer les résultats rend toute leur RAM : rien n'est resté compté sur `a`
		for (var result : results) ((AI.RamUsage) ramField.get(result)).free(ai);
		assertEquals(ram, ai.getUsedRAM());
	}

	@Test
	public void sharedCodeRAM() throws Exception {
		var ai = newAI(4);
		long base = ai.getUsedRAM();
		ai.chargeCodeRAM(4000);
		ai.shareCodeRAM(4);
		assertEquals(250, ai.getCodeRAM());
		assertEquals(base + 250, ai.getUsedRAM());
	}

	@Test
	public void untrackedRAM() throws Exception {
		var ai = newAI(4);
		ai.disableRamTracking();
		long ram = ai.getUsedRAM();
		ai.maxRAM = ram + 10;
		var arrays = new ArrayList<ArrayLeekValue>();
		for (int i = 0; i < 1000; i++) {
			var array = new ArrayLeekValue(ai);
			array.push(ai, (long) i);
			arrays.add(array);
		}
		for (var array : arrays) array.arrayClear(ai);
		assertEquals(ram, ai.getUsedRAM());
		var countField = AI.class.getDeclaredField("ramUsagesCount");
		countField.setAccessible(true);
		assertEquals(0, countField.getInt(ai));
	}

	@Test
	public void ramCountedUnlessDisabledInOptions() throws Exception {
		// Constructeur des combats (EntityAI) : la RAM y est toujours suivie, et limitée
		var counted = compile(new Options(LeekScript.LATEST_VERSION, false, false, true, null, true));
		counted.maxRAM = counted.getUsedRAM() + 1000;
		var e = assertThrows(LeekRunException.class, () -> counted.runIA(null));
		assertEquals(Error.OUT_OF_MEMORY, e.getError());

		var untracked = compile(new Options(LeekScript.LATEST_VERSION, false, false, true, null, true, false, false));
		long ram = untracked.getUsedRAM();
		untracked.maxRAM = ram + 1000;
		assertEquals(10000l, untracked.runIA(null));
		assertEquals(ram, untracked.getUsedRAM());
	}

	private static AI compile(Options options) throws Exception {
		var ai = LeekScript.compileSnippet("var a = []; for (var i = 0; i < 10000; i++) { push(a, [i]) } return count(a)", "AI", options);
		ai.init();
		ai.staticInit();
		return ai;
	}

	private static AI newAI(int version) throws Exception {
		return new AI(0, version) {
			@Override
			public Object runIA(Session session) {
				return null;
			}
		};
	}

	private static void checkSlots(AI ai) throws Exception {
		var arrayField = AI.class.getDeclaredField("ramUsages");
		var countField = AI.class.getDeclaredField("ramUsagesCount");
		var slotField = AI.RamUsage.class.getDeclaredField("slot");
		arrayField.setAccessible(true);
		countField.setAccessible(true);
		slotField.setAccessible(true);
		var array = (Object[]) arrayField.get(ai);
		int count = countField.getInt(ai);
		for (int i = 0; i < count; i++) assertEquals(i, slotField.getInt(array[i]), "case " + i);
		for (int i = count; i < array.length; i++) assertNull(array[i], "case " + i);
	}
}
