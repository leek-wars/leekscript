package leekscript.compiler;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Comptage des opérations par groupe.
 *
 * Chaque instruction compte ses opérations par un appel à `ops(n)`. Un comptage peut glisser, en
 * avant comme en arrière, par-dessus du code « muet » : du code qui ne peut ni lever, ni écrire
 * ailleurs que dans ses variables locales Java, ni compter ou lire le compteur. Un dépassement un peu
 * plus tôt ou un peu plus tard n'y change rien d'observable : seules diffèrent des variables locales,
 * que l'exception fait disparaître.
 *
 * Les comptages d'une « région » (entre deux instructions non muettes d'un même bloc) se fusionnent :
 * `if (!opsGroup(total)) { ops(c1); ops(c2); … }`. Sous la limite, un seul ajout. Sinon le chemin lent
 * rejoue les comptages un par un, dans l'ordre et chacun à la ligne de son instruction : le dépassement
 * tombe sur la même instruction, avec la même valeur du compteur.
 */
public final class OpsGroups {

	/** Coupe-circuit, le temps de la validation. */
	private static final boolean ENABLED = !"false".equals(System.getProperty("leekscript.opsGroups"));

	/** Choix pour le fil courant, au-dessus de la propriété (tests : le même programme avec et sans groupes). */
	public static final ThreadLocal<Boolean> override = new ThreadLocal<>();

	public static boolean enabled() {
		var forced = override.get();
		return forced != null ? forced : ENABLED;
	}

	/** Remet `override` à `previous` (lu avant de le changer) : null le retire. */
	public static void restore(Boolean previous) {
		if (previous == null) override.remove();
		else override.set(previous);
	}

	/** Le code d'une expression dite muette ne l'est pas (cf BytecodeWriter.checkSilent) : le programme se réécrit sans groupes. */
	public static final class Mismatch extends RuntimeException {
		private static final long serialVersionUID = 1L;

		public Mismatch(String message) {
			super(message, null, false, false);
		}
	}

	/**
	 * Un comptage : son coût et l'instruction à laquelle le rejeu le rattache (null : aucune ligne).
	 * `lineSlot` (backend bytecode) : un repère réservé à prendre plutôt que la ligne de `location`.
	 */
	public record Count(int cost, Location location, int lineSlot) {

		public Count(int cost, Location location) {
			this(cost, location, 0);
		}
	}

	/** Ce qu'une instruction permet (cf LeekInstruction.opsStep). */
	public enum Kind {
		/** Code muet, son comptage après lui (ou aucun). */
		SILENT,
		/** Code quelconque, son comptage après lui : il ouvre une région. */
		HEAD,
		/** Comptages avant le code (return, break, continue, condition muette) : ils ferment la région. */
		PREFIX,
		/** Rien ne la traverse. */
		BOUNDARY
	}

	/**
	 * `counts` : les comptages de l'instruction dans l'ordre d'exécution. `moved` : ils n'ont pas de
	 * place à eux dans le code (rotation d'une boucle), ils sont donc toujours émis par le groupe.
	 */
	public record Step(Kind kind, List<Count> counts, boolean moved) {

		public static final Step BOUNDARY = new Step(Kind.BOUNDARY, List.of(), false);

		public static Step silent(int cost, Location location) {
			return new Step(Kind.SILENT, cost > 0 ? List.of(new Count(cost, location)) : List.of(), false);
		}

		public static Step head(int cost, Location location) {
			return new Step(Kind.HEAD, cost > 0 ? List.of(new Count(cost, location)) : List.of(), false);
		}

		public static Step prefix(List<Count> counts, boolean moved) {
			return new Step(Kind.PREFIX, counts, moved);
		}
	}

	/**
	 * Le plan d'un bloc : pour chaque instruction, son comptage est-il différé (émis par un groupe) ;
	 * le groupe à émettre avant elle ; celui de la fin du bloc. `entryDeferred` : le comptage d'entrée
	 * du bloc est dans le premier groupe (son conteneur ne l'émet pas).
	 */
	public static final class Plan {
		public final boolean[] deferred;
		public final List<List<Count>> before;
		public List<Count> end;
		public boolean entryDeferred;

		public Plan(int size) {
			deferred = new boolean[size];
			before = new ArrayList<>(size);
			for (int i = 0; i < size; i++) before.add(null);
		}
	}

	/** Ce que l'écriture d'un bloc fait des comptages : différer ceux de l'instruction en cours, la fin des boucles. */
	public static final class State {
		/** L'instruction en cours d'écriture n'émet pas ses comptages : un groupe les émet. */
		public boolean defer = false;
		/** Par boucle englobante (la plus proche en tête) : les comptages déplacés à sa fin d'itération (rotation), vide sinon. */
		public final ArrayDeque<List<Count>> loopTails = new ArrayDeque<>();

		public boolean takeDefer() {
			boolean d = defer;
			defer = false;
			return d;
		}

		/** Écrit le corps d'une boucle : un `continue` y émet `tail` (vide : rien de déplacé). */
		public void inLoop(List<Count> tail, Runnable body) {
			loopTails.push(tail);
			try {
				body.run();
			} finally {
				loopTails.pop();
			}
		}

		/** Les comptages qu'un `continue` doit émettre avant de sauter (fin d'itération de sa boucle). */
		public List<Count> continueTail() {
			var tail = loopTails.peek();
			return tail == null ? List.of() : tail;
		}
	}

	/**
	 * Construit le plan. `entry` : les comptages d'entrée du bloc (vide s'il n'y en a pas ou si son
	 * conteneur les émet lui-même), `tail` : les comptages déplacés en fin de bloc (fin d'itération d'une
	 * boucle tournée), `fallsThrough` : la fin du bloc est atteignable.
	 */
	public static Plan plan(List<Step> steps, List<Count> entry, List<Count> tail, boolean fallsThrough) {
		var plan = new Plan(steps.size());
		var region = new Region();
		if (!entry.isEmpty()) {
			region.counts.addAll(entry);
			region.entry = true;
		}
		for (int i = 0; i < steps.size(); i++) {
			var step = steps.get(i);
			switch (step.kind()) {
				case SILENT -> {
					region.counts.addAll(step.counts());
					region.members.add(i);
				}
				case HEAD -> {
					region.close(plan, i);
					region = new Region();
					region.counts.addAll(step.counts());
					region.members.add(i);
				}
				case PREFIX -> {
					region.counts.addAll(step.counts());
					region.members.add(i);
					region.moved |= step.moved();
					region.close(plan, i);
					region = new Region();
				}
				case BOUNDARY -> {
					region.close(plan, i);
					region = new Region();
				}
			}
		}
		if (fallsThrough && tail != null && !tail.isEmpty()) {
			region.counts.addAll(tail);
			region.moved = true;
		}
		region.close(plan, -1);
		return plan;
	}

	private static final class Region {
		final List<Count> counts = new ArrayList<>();
		final List<Integer> members = new ArrayList<>();
		boolean entry = false;
		boolean moved = false;

		/** Groupe émis avant l'instruction `at` (-1 : fin du bloc) si la région en vaut la peine. */
		void close(Plan plan, int at) {
			if (counts.isEmpty()) return;
			if (counts.size() < 2 && !moved) return; // un seul comptage : à sa place, comme sans groupe
			for (int m : members) plan.deferred[m] = true;
			if (entry) plan.entryDeferred = true;
			if (at < 0) plan.end = counts;
			else plan.before.set(at, counts);
		}
	}

	public static int total(List<Count> counts) {
		long total = 0;
		for (var c : counts) total += c.cost();
		return (int) Math.min(total, Integer.MAX_VALUE);
	}
}
