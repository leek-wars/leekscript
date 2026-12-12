package leekscript.compiler;

import java.util.ArrayList;
import java.util.List;

/**
 * Les FunctionLeekValue sans capture d'une classe racine (l'IA, un module), regroupées : chaque groupe
 * devient une classe interne `Fn<k>` dont `run` choisit le corps par un `switch` sur le numéro de la
 * valeur, au lieu d'une classe anonyme par valeur (une classe coûte ~1,8 Ko de métaspace et sa définition).
 * Un groupe s'arrête à {@link #BYTES} octets de bytecode estimés, loin de la taille au-delà de laquelle
 * le JIT ne compile plus une méthode (8 000 octets). Même découpage pour JavaWriter et le backend bytecode.
 */
public final class SharedFunctions<T> {

	public static final int BYTES = Integer.getInteger("leekscript.sharedFunctionBytes", 3000);

	/** La place d'une valeur : son groupe et son numéro dans le groupe. */
	public record Slot(int group, int id) {}

	private final ArrayList<ArrayList<T>> groups = new ArrayList<>();
	private int cost = 0;
	private boolean taken = false;

	public static String className(int group) {
		return "Fn" + group;
	}

	/** `simpleName` (après le dernier `$`) est-il celui d'une classe de groupe (`Fn<k>`) ? */
	public static boolean isClassName(String simpleName) {
		if (!simpleName.startsWith("Fn") || simpleName.length() == 2) return false;
		for (int i = 2; i < simpleName.length(); i++) if (!Character.isDigit(simpleName.charAt(i))) return false;
		return true;
	}

	/** Taille estimée d'une enveloppe de méthode à `arity` arguments (cast de chacun, appel, return). */
	public static int wrapperBytes(int arity) {
		return 16 + 12 * arity;
	}

	/** Taille estimée de la valeur d'une fonction nommée (chaque argument ou son défaut). */
	public static int functionValueBytes(int count) {
		return 16 + 20 * count;
	}

	/** Taille estimée de la valeur d'une fonction système : ops, puis un appel par groupe d'arité. */
	public static int systemValueBytes(List<Integer> arities) {
		int bytes = 24;
		for (int arity : arities) bytes += 16 + 12 * arity;
		return bytes;
	}

	public Slot add(int cost, T body) {
		if (taken) throw new IllegalStateException("valeur fonction partagée après l'écriture des classes partagées");
		if (groups.isEmpty() || this.cost + cost > BYTES) {
			groups.add(new ArrayList<>());
			this.cost = 0;
		}
		this.cost += cost;
		var group = groups.get(groups.size() - 1);
		group.add(body);
		return new Slot(groups.size() - 1, group.size() - 1);
	}

	/** Les groupes, rendus une fois pour être écrits : la liste est vidée (les corps ne restent pas en mémoire). */
	public List<ArrayList<T>> take() {
		taken = true;
		var all = new ArrayList<>(groups);
		groups.clear();
		return all;
	}
}
