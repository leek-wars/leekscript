package leekscript.compiler;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import leekscript.compiler.resolver.FileSystem;
import leekscript.runner.LeekFunctions;

/**
 * In-memory include graph for a single owner.
 *
 * Built lazily by walking the owner's AIFile list and extracting {@code include("...")}
 * calls via the LexicalParser. Re-scans only files whose mtime changed since last
 * refresh, so the incremental cost is proportional to churn, not graph size.
 */
public class IncludeGraph {

	private final FileSystem fs;
	private final int owner;

	// includer path -> set of included paths
	private final Map<String, Set<String>> forward = new HashMap<>();
	// included path -> set of includer paths
	private final Map<String, Set<String>> reverse = new HashMap<>();
	// Fichiers qui ne sont pas du LeekScript, ni lus ni lexés faute d'être inclus (cf refresh)
	private final Set<String> unread = new HashSet<>();
	// reader path -> files read by its file-argument calls (`getLoadout("x.json")`). Hors de
	// forward/reverse : ce ne sont que des dépendances de compilation, jamais des racines d'analyse.
	private final Map<String, Set<String>> fileDeps = new HashMap<>();
	// file read -> reader paths (reverse of fileDeps)
	private final Map<String, Set<String>> fileReaders = new HashMap<>();
	// path -> last seen mtime (used to detect adds/removes/modifies)
	private final Map<String, Long> seenMtimes = new HashMap<>();
	// includer paths whose last scan failed to resolve at least one include name.
	// When a new file appears, only these need to be rescanned — their unresolved
	// names might now resolve to the new file.
	private final Set<String> pathsWithUnresolved = new HashSet<>();

	public IncludeGraph(FileSystem fs, int owner) {
		this.fs = fs;
		this.owner = owner;
	}

	public synchronized Set<String> getDirectIncluders(String path) {
		refresh();
		var s = reverse.get(path);
		return s != null ? Collections.unmodifiableSet(s) : Set.of();
	}

	/**
	 * Returns the root entrypoints that transitively include any of {@code paths}
	 * (one refresh for all of them). A root entrypoint has no includer itself. A path
	 * with no includers at all adds nothing (caller should treat it as its own entrypoint).
	 */
	public synchronized Set<String> getRootEntrypoints(Collection<String> paths) {
		refresh();
		var roots = new LinkedHashSet<String>();
		for (var path : paths) collectRoots(path, roots, new HashSet<>());
		return roots;
	}

	private void collectRoots(String path, Set<String> roots, Set<String> visited) {
		if (!visited.add(path)) return;
		boolean included = false;
		for (var includer : reverse.getOrDefault(path, Set.of())) {
			if (!isRealIncluder(includer)) continue;
			included = true;
			collectRoots(includer, roots, visited);
		}
		// path itself has no real includer. It's a root only if it was reached from a
		// different starting point (via at least one step), and if it's LeekScript.
		if (!included && visited.size() > 1 && isLeekScriptPath(path)) roots.add(path);
	}

	/**
	 * Une doc qui cite `include("…")` en exemple n'inclut rien pour de vrai : un fichier
	 * qui n'est pas du LeekScript ne compte comme includer que s'il est lui-même inclus.
	 * Sinon la doc deviendrait la racine des analyses du fichier cité, et tout son texte
	 * serait compilé comme du LeekScript à chacune. (`reverse` ne garde aucun ensemble vide.)
	 */
	private boolean isRealIncluder(String includer) {
		return isLeekScriptPath(includer) || reverse.containsKey(includer);
	}

	/**
	 * Fichiers rangés avec les IA sans être du LeekScript : docs, specs (`main.leek.spec`), données,
	 * IA JavaScript, TypeScript ou Python. Jamais compilés seuls, ils ne sont jamais la racine d'une
	 * analyse. Même liste que l'API et l'éditeur, qui ne les compilent pas non plus : les garder en phase.
	 */
	private static final Set<String> NON_LEEKSCRIPT_EXTENSIONS = Set.of("md", "txt", "json", "yml", "yaml", "spec", "js", "mjs", "ts", "mts", "py");

	private static boolean isLeekScriptPath(String path) {
		int dot = path.lastIndexOf('.');
		if (dot <= path.lastIndexOf('/')) return true; // sans extension : LeekScript
		return !NON_LEEKSCRIPT_EXTENSIONS.contains(path.substring(dot + 1).toLowerCase(Locale.ROOT));
	}

	/**
	 * Fichiers qui lisent {@code path} par une fonction à argument fichier (`fileRead("x.json")`) :
	 * à ré-analyser quand il change. Seulement ceux qui sont du code LeekScript (une doc qui cite
	 * l'appel en exemple ne lit rien).
	 */
	public synchronized Set<String> getFileReaders(String path) {
		refresh();
		var result = new HashSet<String>();
		for (var reader : fileReaders.getOrDefault(path, Set.of())) {
			if (isRealIncluder(reader)) result.add(reader);
		}
		return result;
	}

	public synchronized Set<String> getIncluded(String path) {
		refresh();
		var s = forward.get(path);
		return s != null ? Collections.unmodifiableSet(s) : Set.of();
	}

	/**
	 * Returns all paths transitively included from {@code path} (excluding {@code path}
	 * itself). Used by JavaCompiler.effectiveTimestamp to invalidate the compiled cache
	 * when ANY file in the include chain changes — including grand-children and beyond.
	 *
	 * Without transitivity, modifying a leaf in Main → A → B → C only bumps C's mtime;
	 * Main's effectiveTimestamp only walks {A} and misses C entirely.
	 */
	public synchronized Set<String> getTransitivelyIncluded(String path) {
		return getTransitivelyIncluded(List.of(path));
	}

	/** Réunion des {@link #getTransitivelyIncluded(String)} de chaque chemin, en un seul rafraîchissement. */
	public synchronized Set<String> getTransitivelyIncluded(Collection<String> paths) {
		refresh();
		var result = new HashSet<String>();
		var queue = new java.util.ArrayDeque<String>(paths);
		while (!queue.isEmpty()) {
			var current = queue.poll();
			result.addAll(fileDeps.getOrDefault(current, Set.of()));
			var direct = forward.get(current);
			if (direct == null) continue;
			for (var inc : direct) {
				if (result.add(inc)) queue.add(inc);
			}
		}
		return result;
	}

	private void refresh() {
		var current = fs.listAllTimestamps(owner);

		// Files that disappeared since last scan
		var removed = new HashSet<String>(seenMtimes.keySet());
		removed.removeAll(current.keySet());
		for (var path : removed) dropFile(path);

		// New files since last scan: rescan only files that had unresolved includes,
		// since their unresolved names might now resolve to a newly-added file. Drop
		// their seenMtimes so the loop below picks them up regardless of mtime.
		// (Un nouveau chemin, pas seulement un compte en hausse : un renommage vers le nom
		// attendu ne change pas le nombre de fichiers.)
		if (!pathsWithUnresolved.isEmpty() && !seenMtimes.keySet().containsAll(current.keySet())) {
			pathsWithUnresolved.forEach(seenMtimes::remove);
		}

		// Files new or whose mtime changed
		// Seuls ces fichiers sont chargés : le parcours n'a lu que des mtimes
		Folder root = null;
		for (var entry : current.entrySet()) {
			var path = entry.getKey();
			long mtime = entry.getValue();
			var seen = seenMtimes.get(path);
			if (seen != null && seen == mtime) continue;
			// Ni lu ni lexé tant qu'aucun fichier ne l'inclut (doc, données) : cf plus bas
			if (!isRealIncluder(path)) {
				dropFile(path);
				unread.add(path);
			} else {
				if (root == null) root = fs.getRoot(owner);
				rescan(root, path);
			}
			seenMtimes.put(path, mtime);
		}
		// Un fichier qui n'est pas du LeekScript mais qu'un autre inclut se compile comme du LeekScript : ses
		// propres includes comptent. (Un tour par niveau d'includes de tels fichiers.)
		boolean added = !unread.isEmpty();
		while (added) {
			added = false;
			for (var path : new ArrayList<>(unread)) {
				if (!reverse.containsKey(path)) continue;
				if (root == null) root = fs.getRoot(owner);
				rescan(root, path);
				seenMtimes.put(path, current.get(path));
				added = true;
			}
		}
	}

	private void rescan(Folder root, String path) {
		var file = root != null ? FileSystem.resolveOrNull(root, path) : null;
		if (file == null) {
			// Disparu entre le parcours et le chargement, illisible (binaire, hors du dossier...) : un nœud sans arête, relu seulement à son prochain mtime
			dropFile(path);
		} else {
			rescanFile(file);
		}
	}

	private void dropFile(String path) {
		unread.remove(path);
		var oldFiles = fileDeps.remove(path);
		if (oldFiles != null) {
			for (var read : oldFiles) {
				var readers = fileReaders.get(read);
				if (readers != null) {
					readers.remove(path);
					if (readers.isEmpty()) fileReaders.remove(read);
				}
			}
		}
		var oldForward = forward.remove(path);
		if (oldForward != null) {
			for (var inc : oldForward) {
				var includers = reverse.get(inc);
				if (includers != null) {
					includers.remove(path);
					if (includers.isEmpty()) reverse.remove(inc);
				}
			}
		}
		seenMtimes.remove(path);
		pathsWithUnresolved.remove(path);
	}

	private void rescanFile(AIFile file) {
		dropFile(file.getPath());
		var refs = extractReferences(file);
		var includeSet = resolveAll(file, refs.includes());
		var fileSet = resolveAll(file, refs.files());
		boolean hasUnresolved = includeSet.size() < refs.includes().size() || fileSet.size() < refs.files().size();
		if (!fileSet.isEmpty()) fileDeps.put(file.getPath(), fileSet);
		for (var read : fileSet) {
			fileReaders.computeIfAbsent(read, k -> new HashSet<>()).add(file.getPath());
		}
		forward.put(file.getPath(), includeSet);
		for (var inc : includeSet) {
			reverse.computeIfAbsent(inc, k -> new HashSet<>()).add(file.getPath());
		}
		if (hasUnresolved) pathsWithUnresolved.add(file.getPath());
	}

	private record References(List<String> includes, List<String> files) {}

	private static Set<String> resolveAll(AIFile file, List<String> names) {
		var paths = new HashSet<String>();
		for (var name : names) {
			try {
				// `import … from "@nom"` : la racine du package déclaré par `depends`
				var target = name.startsWith("@") ? Package.resolveDependency(file, name.substring(1)) : file.getFolder().resolve(name);
				if (target != null) paths.add(target.getPath());
			} catch (Exception e) {
				// non résolu : compté par l'appelant
			}
		}
		return paths;
	}

	/**
	 * Les includes, imports et fichiers lus (non résolus) du code du fichier. Le graphe se rafraîchit
	 * hors du verrou des compilations (cf IACompiler), alors qu'une compilation du même propriétaire
	 * peut lire ce fichier : ni sa version ni ses erreurs ne changent, ses jetons ne sont posés que
	 * s'il n'en a pas, et ils se lisent avec un curseur à soi.
	 */
	private References extractReferences(AIFile file) {
		var result = new References(new ArrayList<>(), new ArrayList<>());
		var tokens = file.getTokenStream();
		if (tokens == null) {
			try {
				// Dans la version du fichier, comme sa propre compilation le lirait (un includer d'une autre
				// version le lirait autrement) ; gardés pour elle, sans rien changer d'autre. Qui lâche
				// l'analyse (cf JavaCompiler.releaseAnalysis) ne les garde pas : le fichier passe seulement
				// pour lexé, et des jetons lâchés se relexent dans leur version
				tokens = new LexicalParser(file, file.versionToLex()).parse(err -> {});
				if (JavaCompiler.releasesAnalysis()) file.markLexedIfAbsent(tokens.getVersion());
				else tokens = file.setTokenStreamIfAbsent(tokens);
			} catch (Exception e) {
				return result;
			}
		}
		// Un curseur à soi : celui du fichier est peut-être en train de servir à une compilation
		var stream = tokens.reader();
		while (stream.hasMoreTokens()) {
			var tok = stream.get();
			// Le fichier lu par une fonction à argument fichier (`getLoadout("x.json")`) : le modifier
			// doit invalider l'IA compilée. Le jeton seul ne distingue pas une méthode ou une fonction
			// homonyme du joueur : sans effet, la dépendance ne sert qu'au cache.
			var function = tok.getType() == TokenType.STRING ? LeekFunctions.getValue(tok.getWord(), true) : null;
			boolean fileArgument = function != null && function.hasFileArgument();
			if (tok.getType() == TokenType.IMPORT || tok.getType() == TokenType.EXPORT && stream.get(1).getType() == TokenType.ACCOLADE_LEFT) {
				// v5 : `import … from "chemin"` et le ré-export `export { … } from "chemin"`,
				// des dépendances comme un include
				stream.eat();
				while (stream.hasMoreTokens() && stream.get().getType() != TokenType.END_INSTRUCTION
						&& stream.get().getType() != TokenType.IMPORT && !stream.get().getWord().equals("from")) {
					stream.eat();
				}
				if (!stream.hasMoreTokens() || !stream.get().getWord().equals("from")) continue;
				stream.eat();
				if (stream.hasMoreTokens() && stream.get().getType() == TokenType.VAR_STRING) {
					var word = stream.eat().getWord();
					if (word.length() >= 2) result.includes().add(word.substring(1, word.length() - 1));
				}
			} else if (tok.getType() == TokenType.INCLUDE || fileArgument) {
				stream.eat();
				if (!stream.hasMoreTokens()) break;
				var lparen = stream.eat();
				if (lparen.getType() != TokenType.PAR_LEFT) continue;
				if (!stream.hasMoreTokens()) break;
				var arg = stream.eat();
				if (arg.getType() == TokenType.VAR_STRING) {
					var word = arg.getWord();
					if (word.length() >= 2) {
						(fileArgument ? result.files() : result.includes()).add(word.substring(1, word.length() - 1));
					}
				}
			} else {
				stream.eat();
			}
		}
		return result;
	}
}
