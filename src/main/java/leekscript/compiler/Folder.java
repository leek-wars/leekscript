package leekscript.compiler;

import java.io.FileNotFoundException;
import java.lang.ref.SoftReference;
import java.util.concurrent.ConcurrentHashMap;

import leekscript.compiler.resolver.FileSystem;

public class Folder {

	protected FileSystem fs;
	private final int id;
	private final int owner;
	private String name;
	private final String baseName; // cf getBaseName
	private Folder parent = null;
	private Folder root = null;
	private ConcurrentHashMap<String, SoftReference<AIFile>> files = new ConcurrentHashMap<>();
	protected ConcurrentHashMap<String, Folder> folders = new ConcurrentHashMap<>();
	private long timestamp;

	public Folder(int owner, FileSystem fs) {
		this.fs = fs;
		this.id = 0;
		this.owner = owner;
		this.name = ".";
		this.baseName = this.name;
		this.parent = this;
		this.root = this;
		this.timestamp = 0;
	}

	public Folder(int id, int owner, String name, Folder parent, Folder root, FileSystem fs, long timestamp) {
		this(id, owner, name, name, parent, root, fs, timestamp);
	}

	/** `baseName` : nom du dossier dans son parent, quand `name` est autre chose (un chemin complet). */
	public Folder(int id, int owner, String name, String baseName, Folder parent, Folder root, FileSystem fs, long timestamp) {
		this.fs = fs;
		this.id = id;
		this.owner = owner;
		this.name = name;
		this.baseName = baseName;
		this.parent = parent;
		this.root = root;
		this.timestamp = timestamp;
	}

	public void setParent(Folder folder) {
		this.parent = folder;
	}

	public void setRoot(Folder root) {
		this.root = root;
	}

	public AIFile resolve(String path) throws FileNotFoundException {

		// Parcours itératif sur un index : un préfixe par pas, sans recopier la fin du chemin
		Folder folder = this;
		int start = 0;
		while (true) {
			// Chemin qui commence par / : on repart de la racine
			if (path.startsWith("/", start)) {
				folder = folder.root;
				start += 1;
				continue;
			}
			// Chemin qui commence par ./ : ignoré
			if (path.startsWith("./", start)) {
				start += 2;
				continue;
			}
			// Chemin qui commence par ../ : on cherche dans le parent
			if (path.startsWith("../", start)) {
				folder = folder.parent;
				start += 3;
				continue;
			}
			// Découpage des sous-dossiers
			// Certaines anciennes IA ont des / dans le nom, ils ont été remplacés par \/
			// On ne fait donc pas un split classique, les \/ sont ignorés
			int slash = -1;
			for (int i = start + 1; i < path.length(); ++i) {
				if (path.charAt(i) == '/' && path.charAt(i - 1) != '\\') {
					slash = i;
					break;
				}
			}
			if (slash == -1) break;
			var subFolder = folder.getFolder(path.substring(start, slash));
			if (subFolder == null) {
				throw new FileNotFoundException();
			}
			folder = subFolder;
			start = slash + 1;
		}
		return folder.resolveFile(path.substring(start));
	}

	private AIFile resolveFile(String path) throws FileNotFoundException {

		String name = path.replace("\\/", "/"); // On convertit les \/ en / à nouveau

		// Recherche dans le cache
		var ref = files.get(name);
		var ai = ref != null ? ref.get() : null;
		if (ai != null) {
			// Cache valide ssi mtime exact match. Un `<=` laisserait passer un git
			// checkout vers une ancienne révision (mtime recule), retournant un
			// AIFile dont .code reflète l'ancien contenu.
			long currentTimestamp = fs.getAITimestamp(ai);
			if (currentTimestamp > 0 && currentTimestamp == ai.getTimestamp()) {
				return ai;
			}
		}

		// Recherche d'un nouveau fichier
		ai = fs.findFile(name, this); // Throw si pas trouvé
		if (ai == null) throw new FileNotFoundException(name);

		this.files.put(name, new SoftReference<>(ai));
		return ai;
	}

	public Folder getFolder(String name) {

		var folder = this.folders.get(name);
		if (folder != null) {
			// Dossier pas modifié (supprimé) ?
			if (fs.getFolderTimestamp(folder) <= folder.getTimestamp()) {
				// System.out.println("Dossier " + folder.getName() + " en cache " + folder.getTimestamp());
				return folder;
			}
			// System.out.println("Dossier " + folder.getName() + " expiré");
		}

		// Recherche du dossier
		folder = fs.findFolder(name, this);
		if (folder == null) return null;

		this.folders.put(name, folder);
		return folder;
	}

	public long getTimestamp() {
		return this.timestamp;
	}

	public AIFile getFileById(int id) {
		return null;
	}

	public boolean isLoaded(int id) {
		return false;
	}

	public Folder getFolderById(int folder) {

		return null;
	}

	public void addFile(AIFile file) {
		files.put(file.getName(), new SoftReference<>(file));
	}

	public int getId() {
		return id;
	}

	public int getOwner() {
		return owner;
	}

	public void removeFile(String name) {
		files.remove(name);
	}

	public void removeFolder(Folder folder) {
		folders.remove(folder.getName());
	}

	public String getName() {
		return name;
	}

	/**
	 * Nom du dossier dans son parent, tel qu'un chemin le nomme (`test` dans `scoring/test/x`).
	 * getName rend autre chose sur NativeFileSystem et ResourceFileSystem : le chemin complet.
	 */
	public String getBaseName() {
		return baseName;
	}

	@Override
	public String toString() {
		return name;
	}

	public Folder getParent() {
		return parent;
	}
}
