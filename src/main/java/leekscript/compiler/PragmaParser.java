package leekscript.compiler;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import leekscript.common.Error;
import leekscript.compiler.AnalyzeError.AnalyzeErrorLevel;

/**
 * Parses LeekScript source-level pragmas of the form <code>// @name</code> or
 * <code>// @name:value</code>. Pragmas can appear anywhere in the file but a given
 * pragma may only be declared once.
 *
 * Supported pragmas:
 *   <code>// @version:N</code> — selects the LeekScript language version (1..LATEST_VERSION)
 *   <code>// @strict</code>    — enables strict mode
 */
public class PragmaParser {

	private static final Pattern PRAGMA_PATTERN = Pattern.compile(
		"^\\s*//\\s*@([A-Za-z_][A-Za-z0-9_]*)(?:\\s*:\\s*(\\S+))?\\s*$"
	);

	/** Un pragma trouvé dans le code, avec sa position (colonnes à base 1, fin exclusive). */
	private record Pragma(String name, String value, int line, int startCol, int endCol) {}

	/** Pragmas lus dans `code`, gardés sur le fichier. `rules` : la tranche de version qui change la lecture (cf rules). */
	private record Scan(String code, int rules, List<Pragma> pragmas) {}

	// v1 (commentaire `/*` + `/` complet), v2 à v4, v5 et suivantes (interpolations) : les seules différences de lecture
	private static int rules(int version) {
		return version < 2 ? 1 : version < 5 ? 2 : 5;
	}

	/**
	 * Tous les pragmas du fichier, dans l'ordre. Seule lecture du code : apply et declaredVersion en
	 * dépendent. Une ligne commencée dans un commentaire bloc ou une chaîne n'est pas un commentaire `//`.
	 * Le code se lit dans la version du fichier, que ses pragmas `@version` remplacent au fil de la lecture.
	 */
	private static List<Pragma> scan(AIFile file) {
		String code = file.getCode();
		if (code == null || code.indexOf("//") < 0) return List.of();
		int rules = rules(file.getVersion());
		if (file.pragmaScan instanceof Scan cached && cached.code() == code && cached.rules() == rules) return cached.pragmas();
		var pragmas = new ArrayList<Pragma>();
		String[] lines = code.split("\n", -1);
		var open = new StringBuilder();
		int lexVersion = file.getVersion();
		for (int i = 0; i < lines.length; i++) {
			String line = lines[i];
			// Le BOM UTF-8 en tête de fichier est ignoré, comme par le lexer
			if (i == 0 && line.startsWith("\uFEFF")) line = line.substring(1);
			if (open.isEmpty()) {
				Matcher m = PRAGMA_PATTERN.matcher(line);
				if (m.matches()) {
					pragmas.add(new Pragma(m.group(1), m.group(2), i + 1, line.indexOf('@') + 1, line.length() + 1));
					if (m.group(1).equals("version")) {
						Integer v = parseVersion(m.group(2), file);
						if (v != null) lexVersion = v;
					}
				}
			}
			skipLine(line, open, lexVersion);
		}
		var result = List.copyOf(pragmas);
		file.pragmaScan = new Scan(code, rules, result);
		return result;
	}

	/**
	 * Avance d'une ligne avec les règles du lexer (cf LexicalParser). `open` est la pile de ce qui est
	 * ouvert : un guillemet (chaîne), `*` (commentaire bloc), `{` (code d'une interpolation `${…}`, v5).
	 */
	private static void skipLine(String line, StringBuilder open, int version) {
		for (int j = 0; j < line.length(); j++) {
			char c = line.charAt(j);
			char next = j + 1 < line.length() ? line.charAt(j + 1) : 0;
			char top = open.isEmpty() ? 0 : open.charAt(open.length() - 1);
			if (top == '*') {
				if (c == '*' && next == '/') {
					open.setLength(open.length() - 1);
					j++;
				}
			} else if (top == '"' || top == '\'') {
				if (c == '\\') {
					j++;
				} else if (c == top) {
					open.setLength(open.length() - 1);
				} else if (top == '"' && version >= 5 && c == '$' && next == '{') {
					open.append('{');
					j++;
				}
			} else if (c == '/' && next == '/') {
				return;
			} else if (c == '/' && next == '*') {
				j++;
				// v1 : `/*/` est un commentaire complet
				if (version < 2 && j + 1 < line.length() && line.charAt(j + 1) == '/') j++;
				else open.append('*');
			} else if (c == '"' || c == '\'' || (c == '{' && top == '{')) {
				open.append(c);
			} else if (c == '}' && top == '{') {
				open.setLength(open.length() - 1);
			}
		}
	}

	/**
	 * Valeur d'un <code>@version:N</code> si elle est un entier de 1 à LATEST_VERSION, ou jusqu'à
	 * MAX_VERSION pour un propriétaire qui y a accès (cf LeekScript.canUseVersion), sinon null.
	 */
	private static Integer parseVersion(String value, AIFile file) {
		if (value == null) return null;
		try {
			int v = Integer.parseInt(value);
			return LeekScript.canUseVersion(v, file.getOwner()) ? v : null;
		} catch (NumberFormatException e) {
			return null;
		}
	}

	/**
	 * Version déclarée par le premier pragma <code>// @version:N</code> valide du fichier, ou
	 * null s'il n'en déclare aucune. Même règle qu'{@link #apply} (une valeur invalide y produit
	 * une erreur sans fixer la version, le pragma valide suivant compte), mais sans effet de
	 * bord : ni erreur ajoutée au fichier, ni version modifiée.
	 */
	public static Integer declaredVersion(AIFile file) {
		for (var pragma : scan(file)) {
			if (!pragma.name().equals("version")) continue;
			Integer v = parseVersion(pragma.value(), file);
			if (v != null) return v;
		}
		return null;
	}

	/**
	 * Version dans laquelle lire le fichier hors de sa compilation, sans effet de bord : celle qu'il
	 * déclare, sinon la sienne si son propriétaire y a accès, sinon la version par défaut (comme
	 * {@link #apply}).
	 */
	public static int readVersion(AIFile file) {
		Integer declared = declaredVersion(file);
		if (declared != null) return declared;
		return LeekScript.canUseVersion(file.getVersion(), file.getOwner()) ? file.getVersion() : LeekScript.LATEST_VERSION;
	}

	/**
	 * Le fichier se déclare-t-il <code>// @strict</code> ? Même règle qu'{@link #apply} partant d'un
	 * fichier remis aux valeurs par défaut (comme le fait l'analyse), sans effet de bord.
	 */
	public static boolean declaresStrict(AIFile file) {
		for (var pragma : scan(file)) {
			if (pragma.name().equals("strict") && pragma.value() == null) return true;
		}
		return false;
	}

	public static void apply(AIFile file) {

		Integer version = null;
		int versionLine = -1;
		boolean strict = false;
		int strictLine = -1;

		for (var pragma : scan(file)) {
			Location loc = new Location(file, pragma.line(), pragma.startCol(), pragma.line(), pragma.endCol());
			String name = pragma.name();
			String value = pragma.value();

			switch (name) {
				case "version": {
					if (versionLine != -1) {
						file.getErrors().add(new AnalyzeError(loc, AnalyzeErrorLevel.ERROR, Error.PRAGMA_DUPLICATE, new String[]{"version"}));
						break;
					}
					Integer v = parseVersion(value, file);
					if (v == null) {
						file.getErrors().add(new AnalyzeError(loc, AnalyzeErrorLevel.ERROR, Error.PRAGMA_INVALID_VALUE, new String[]{"version", value == null ? "" : value}));
						break;
					}
					version = v;
					versionLine = pragma.line();
					break;
				}
				case "strict": {
					if (strictLine != -1) {
						file.getErrors().add(new AnalyzeError(loc, AnalyzeErrorLevel.ERROR, Error.PRAGMA_DUPLICATE, new String[]{"strict"}));
						break;
					}
					if (value != null) {
						file.getErrors().add(new AnalyzeError(loc, AnalyzeErrorLevel.ERROR, Error.PRAGMA_INVALID_VALUE, new String[]{"strict", value}));
						break;
					}
					strict = true;
					strictLine = pragma.line();
					break;
				}
				default:
					file.getErrors().add(new AnalyzeError(loc, AnalyzeErrorLevel.WARNING, Error.PRAGMA_UNKNOWN, new String[]{name}));
			}
		}

		if (version != null || strictLine != -1) {
			int finalVersion = version != null ? version : file.getVersion();
			boolean finalStrict = strictLine != -1 ? strict : file.isStrict();
			file.setVersion(finalVersion, finalStrict);
		}
		// Version reçue d'ailleurs que du pragma (base, options) : une version pas encore publique
		// sans accès retombe sur la version par défaut
		if (!LeekScript.canUseVersion(file.getVersion(), file.getOwner())) {
			file.setVersion(LeekScript.LATEST_VERSION, file.isStrict());
		}
	}
}
