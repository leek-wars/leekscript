package leekscript.runner;

/**
 * Les lignes d'une classe racine écrite par le backend bytecode (l'IA, un module) et de ses classes
 * internes : chaque fichier y occupe une plage de numéros de la LineNumberTable, de sa première à sa
 * dernière ligne utilisée. La classe décrit ses plages par sa méthode {@link #METHOD}, une ligne
 * `début premièreLigne chemin` par fichier, dans l'ordre des débuts : le numéro `début + k` est la
 * ligne LeekScript `premièreLigne + k - 1`. 0 = code sans ligne LeekScript.
 */
public final class SourceLines {

	/** `public static String $lines()` de la classe racine. */
	public static final String METHOD = "$lines";

	/** Une classe sans description : compilée par javac, ses lignes sont dans le fichier `.lines`. */
	public static final SourceLines NONE = new SourceLines(new int[0], new int[0], new String[0]);

	private final int[] starts;
	private final int[] firstLines;
	private final String[] files;

	private SourceLines(int[] starts, int[] firstLines, String[] files) {
		this.starts = starts;
		this.firstLines = firstLines;
		this.files = files;
	}

	/** La classe racine (l'IA, un module) d'une classe générée : la classe elle-même, ou celle qui l'englobe. */
	public static String rootClass(String javaClass) {
		int inner = javaClass.indexOf('$');
		return inner < 0 ? javaClass : javaClass.substring(0, inner);
	}

	/** Les lignes de la classe racine `root`, lues une fois par classe (cf AI.sourceLines). */
	static final ClassValue<SourceLines> BY_CLASS = new ClassValue<>() {
		@Override
		protected SourceLines computeValue(Class<?> root) {
			// (par la JVM, sans les données de réflexion de toutes les méthodes de la classe)
			try {
				var method = java.lang.invoke.MethodHandles.publicLookup().findStatic(root, METHOD, java.lang.invoke.MethodType.methodType(String.class));
				return parse((String) method.invoke());
			} catch (Throwable e) {
				return NONE;
			}
		}
	};

	private static SourceLines parse(String description) {
		var entries = description.isEmpty() ? new String[0] : description.split("\n");
		var starts = new int[entries.length];
		var firstLines = new int[entries.length];
		var files = new String[entries.length];
		for (int i = 0; i < entries.length; i++) {
			var parts = entries[i].split(" ", 3);
			starts[i] = Integer.parseInt(parts[0]);
			firstLines[i] = Integer.parseInt(parts[1]);
			files[i] = parts[2];
		}
		return new SourceLines(starts, firstLines, files);
	}

	/** La position LeekScript d'un numéro de la LineNumberTable, null s'il n'en a pas. */
	public AI.LeekScriptPosition position(int javaLine) {
		if (javaLine <= 0) return null;
		// Le dernier fichier dont la plage commence avant la ligne (débuts croissants)
		int search = java.util.Arrays.binarySearch(starts, javaLine);
		int found = (search >= 0 ? search : -search - 1) - 1;
		return found < 0 ? null : new AI.LeekScriptPosition(files[found], firstLines[found] + javaLine - starts[found] - 1);
	}
}
