package leekscript.compiler.resolver;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import leekscript.compiler.AIFile;
import leekscript.compiler.Folder;
import leekscript.compiler.LeekScript;

/**
 * Les fichiers d'un dossier du disque (CLI, combats locaux). Tout ce qui se lit reste sous la
 * racine, liens symboliques résolus : un lien qui sort de la racine est introuvable. Le chemin
 * d'un fichier (AIFile#getPath) est relatif à la racine, séparé par des `/`, comme sur le serveur.
 */
public class NativeFileSystem extends FileSystem {

	/** Au-delà, le listage de la racine (graphe des includes, fichiers des IA JS/Python) s'arrête. */
	static final int MAX_LISTED_FILES = 20_000;
	static final int MAX_LISTED_DEPTH = 32;
	/** Plus gros, un fichier n'est pas listé : ce n'est pas une IA. */
	static final long MAX_LISTED_SIZE = 4 << 20;
	/** Fichiers binaires courants, jamais listés : le graphe des includes lirait tout le reste comme du LeekScript. */
	private static final java.util.Set<String> BINARY_EXTENSIONS = java.util.Set.of("jar", "class", "zip", "gz", "tgz", "xz", "7z",
		"png", "jpg", "jpeg", "gif", "webp", "ico", "pdf", "so", "dll", "dylib", "exe", "bin", "o", "a", "pyc", "mp3", "mp4", "wav", "ogg");

	private static boolean listed(String name, long size) {
		if (size > MAX_LISTED_SIZE) return false;
		int dot = name.lastIndexOf('.');
		return dot <= 0 || !BINARY_EXTENSIONS.contains(name.substring(dot + 1).toLowerCase(java.util.Locale.ROOT));
	}

	/** Racine dont le listage a déjà été tronqué (signalé une fois). */
	private volatile boolean truncationReported = false;

	private final Folder root;

	/** Racine : le dossier courant, sans propriétaire. */
	public NativeFileSystem() {
		root = new Folder(0, this);
	}

	/** Racine : le dossier `path`, dont les fichiers et les sous-dossiers appartiennent à `owner`. */
	public NativeFileSystem(String path, int owner) {
		root = new Folder(0, owner, path, null, null, this, System.currentTimeMillis());
		root.setParent(root);
		root.setRoot(root);
	}

	@Override
	public Folder getRoot() {
		return root;
	}

	@Override
	public Folder getRoot(int owner, int farmer) {
		// Pas de permission, une seule racine
		return root;
	}

	@Override
	public AIFile getFileById(int id, int farmer) {
		return null;
	}

	@Override
	public Folder getRoot(int owner) {
		return root;
	}

	/** La racine d'un dossier : l'ancêtre qui est son propre parent. */
	private static Folder topOf(Folder folder) {
		var current = folder;
		for (int i = 0; i < 10_000 && current.getParent() != null && current.getParent() != current; i++) {
			current = current.getParent();
		}
		return current;
	}

	private static Path absolute(Folder folder) {
		return Paths.get(folder.getName()).toAbsolutePath().normalize();
	}

	/**
	 * `name` résolu depuis le dossier `folder`, s'il reste sous la racine de `folder`, liens
	 * symboliques compris ; sinon (ou s'il n'existe pas) null.
	 */
	private static Path resolveSafe(Folder folder, String name) {
		try {
			Path rootPath = absolute(topOf(folder));
			Path resolved = absolute(folder).resolve(name).normalize();
			if (!resolved.startsWith(rootPath)) return null;
			if (!resolved.toRealPath().startsWith(rootPath.toRealPath())) return null;
			return resolved;
		} catch (Exception e) {
			return null;
		}
	}

	/** Chemin de `path` depuis la racine de `folder`, avec des `/`. */
	private static String relativePath(Folder folder, Path path) {
		return relativePath(absolute(topOf(folder)), path);
	}

	/** Chemin de `path` depuis le dossier `root`, avec des `/` comme dans un include. */
	public static String relativePath(Path root, Path path) {
		return root.relativize(path).toString().replace(path.getFileSystem().getSeparator(), "/");
	}

	/** Le dernier élément d'un chemin, le chemin lui-même s'il n'en a pas (racine). */
	public static String baseName(Path path) {
		var last = path.getFileName();
		return last != null ? last.toString() : path.toString();
	}

	@Override
	public Folder findFolder(String name, Folder folder) {
		Path resolvedPath = resolveSafe(folder, name);
		if (resolvedPath == null || !Files.isDirectory(resolvedPath)) return null;
		return new Folder(0, folder.getOwner(), resolvedPath.toString(), baseName(resolvedPath), folder, topOf(folder), this, System.currentTimeMillis());
	}

	@Override
	public AIFile findFile(String name, Folder folder) throws FileNotFoundException {
		Path resolvedPath = resolveSafe(folder, name);
		if (resolvedPath == null || !Files.isRegularFile(resolvedPath)) throw new FileNotFoundException(name);
		try {
			String code = Files.readString(resolvedPath, StandardCharsets.UTF_8);
			long timestamp = Files.getLastModifiedTime(resolvedPath).toMillis();
			return new AIFile(relativePath(folder, resolvedPath), code, timestamp, LeekScript.LATEST_VERSION, folder, folder.getOwner(), resolvedPath.toString().hashCode() & 0xfffffff, false);
		} catch (Exception e) {
			throw new FileNotFoundException(name);
		}
	}

	@Override
	public Folder getFolderById(int id, int farmer) {
		return root;
	}

	@Override
	public long getAITimestamp(AIFile ai) {
		// Le mtime réel, pour que le cache de Folder.resolve serve : avec 0, chaque include relance
		// findFile() et crée un nouvel AIFile, et chaque classe est analysée une fois par chemin d'include
		if (ai.getFolder() == null) return 0;
		Path resolved = resolveSafe(topOf(ai.getFolder()), ai.getPath());
		if (resolved == null) return 0;
		try {
			return Files.getLastModifiedTime(resolved).toMillis();
		} catch (IOException e) {
			return 0;
		}
	}

	@Override
	public void loadDependencies(AIFile ai) {}

	@Override
	public long getFolderTimestamp(Folder folder) {
		return 0;
	}

	/**
	 * Les fichiers sous la racine, chemin → mtime, liens symboliques suivis (un lien qui sort de la
	 * racine se liste mais ne se lit pas), sans entrer dans `.git` ou `node_modules` (les autres
	 * fichiers « point » s'incluent comme les autres), ni les binaires (cf listed). Borné : sur un
	 * dossier immense, le listage s'arrête (signalé) plutôt que de tout parcourir à chaque requête
	 * du graphe des includes.
	 */
	@Override
	public Map<String, Long> listAllTimestamps(int owner) {
		var folder = getRoot(owner);
		var result = new LinkedHashMap<String, Long>();
		if (folder == null) return result;
		Path rootPath = absolute(folder);
		try {
			Files.walkFileTree(rootPath, java.util.EnumSet.of(java.nio.file.FileVisitOption.FOLLOW_LINKS), MAX_LISTED_DEPTH, new SimpleFileVisitor<>() {
				@Override
				public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
					if (dir.equals(rootPath)) return FileVisitResult.CONTINUE;
					var name = baseName(dir);
					return name.equals(".git") || name.equals("node_modules") ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
				}
				@Override
				public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
					if (!attrs.isRegularFile() || !listed(baseName(file), attrs.size())) return FileVisitResult.CONTINUE;
					result.put(relativePath(folder, file.normalize()), attrs.lastModifiedTime().toMillis());
					if (result.size() < MAX_LISTED_FILES) return FileVisitResult.CONTINUE;
					if (!truncationReported) {
						truncationReported = true;
						System.err.println("More than " + MAX_LISTED_FILES + " files under " + rootPath + ": includes beyond are not tracked by the compiled AI cache");
					}
					return FileVisitResult.TERMINATE;
				}
				@Override
				public FileVisitResult visitFileFailed(Path file, IOException e) {
					return FileVisitResult.CONTINUE;
				}
			});
		} catch (IOException e) {
			// Racine illisible : rien à lister
		}
		return result;
	}

	@Override
	public Iterable<AIFile> listAllFiles(int owner) {
		var folder = getRoot(owner);
		List<AIFile> files = new ArrayList<>();
		if (folder == null) return files;
		for (var path : listAllTimestamps(owner).keySet()) {
			var file = resolveOrNull(folder, path);
			if (file != null) files.add(file);
		}
		return files;
	}
}
