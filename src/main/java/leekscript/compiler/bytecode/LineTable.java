package leekscript.compiler.bytecode;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import leekscript.compiler.AIFile;
import leekscript.compiler.LineMapping;

/**
 * Les lignes LeekScript d'une classe racine et de ses classes internes (cf runner.SourceLines). Pendant
 * l'émission, le backend pose des repères numérotés dans l'ordre, dont la ligne LeekScript n'est parfois
 * connue qu'après (BytecodeWriter.pendingLine, position) ; une fois la classe écrite, chaque repère est
 * remplacé dans la LineNumberTable par son numéro dans la plage de son fichier, à la même place.
 */
final class LineTable {

	/** Repère -> numéro écrit dans la LineNumberTable (0 : pas de ligne LeekScript). */
	final int[] numbers;
	/** Le contenu de `$lines()` (cf runner.SourceLines). */
	final String description;

	/** `lines` : repère -> ligne LeekScript et rang du fichier dans `files` ; `count` : nombre de repères posés + 1. */
	LineTable(TreeMap<Integer, LineMapping> lines, List<AIFile> files, int count) {
		// Les fichiers dans l'ordre de leur premier repère, chacun sur la plage de ses lignes utilisées
		var ranges = new LinkedHashMap<Integer, Range>();
		for (var mapping : lines.values()) {
			int line = mapping.getLeekScriptLine();
			var range = ranges.computeIfAbsent(mapping.getAI(), k -> new Range(line));
			range.first = Math.min(range.first, line);
			range.last = Math.max(range.last, line);
		}
		var description = new StringBuilder();
		int start = 0;
		for (Map.Entry<Integer, Range> e : ranges.entrySet()) {
			var range = e.getValue();
			range.start = start;
			var path = errorPath(files.get(e.getKey()));
			if (path.indexOf('\n') >= 0) throw new Unsupported("chemin de fichier sur plusieurs lignes");
			description.append(start).append(' ').append(range.first).append(' ').append(path).append('\n');
			start += range.last - range.first + 1;
		}
		// (LineNumberTable : numéros sur 2 octets ; constante de chaîne : 65 535 octets en UTF-8 modifié)
		if (start > 0xFFFF) throw new Unsupported("plus de 65 535 lignes LeekScript dans une classe");
		this.description = description.toString();
		if (this.description.getBytes(StandardCharsets.UTF_8).length > 0xFFFF) throw new Unsupported("table des fichiers de plus de 64 Ko");
		this.numbers = new int[count];
		for (var e : lines.entrySet()) {
			var range = ranges.get(e.getValue().getAI());
			numbers[e.getKey()] = range.start + e.getValue().getLeekScriptLine() - range.first + 1;
		}
	}

	/** Les lignes utilisées d'un fichier, et le début de sa plage de numéros. */
	private static final class Range {
		int first, last, start;

		Range(int line) {
			first = last = line;
		}
	}

	/** Le chemin d'un fichier dans les messages d'erreur (cf getErrorFiles). */
	static String errorPath(AIFile file) {
		return file.getPath().replace("\\/", "/");
	}

	/** Remplace, dans la LineNumberTable de chaque méthode de `bytes`, chaque repère par son numéro. */
	void apply(byte[] bytes) {
		new Patcher(bytes).run();
	}

	/** Parcours du format class (JVMS 4) jusqu'aux LineNumberTable, réécrites sur place (même taille). */
	private final class Patcher {
		private final byte[] b;
		private int p = 8; // magic, minor, major
		private int code = -1, lineNumberTable = -1;

		Patcher(byte[] bytes) {
			this.b = bytes;
		}

		private int u2() {
			int v = (b[p] & 0xFF) << 8 | (b[p + 1] & 0xFF);
			p += 2;
			return v;
		}

		private int u4() {
			int v = (b[p] & 0xFF) << 24 | (b[p + 1] & 0xFF) << 16 | (b[p + 2] & 0xFF) << 8 | (b[p + 3] & 0xFF);
			p += 4;
			return v;
		}

		private boolean utf8(int start, int length, byte[] expected) {
			return length == expected.length && java.util.Arrays.equals(b, start, start + length, expected, 0, length);
		}

		void run() {
			int count = u2();
			for (int i = 1; i < count; i++) {
				int tag = b[p++] & 0xFF;
				switch (tag) {
					case 1 -> { // Utf8
						int length = u2();
						if (utf8(p, length, CODE)) code = i;
						else if (utf8(p, length, LINE_NUMBER_TABLE)) lineNumberTable = i;
						p += length;
					}
					case 3, 4, 9, 10, 11, 12, 17, 18 -> p += 4;
					case 5, 6 -> { p += 8; i++; } // Long, Double : deux entrées
					case 7, 8, 16, 19, 20 -> p += 2;
					case 15 -> p += 3;
					default -> throw new IllegalStateException("constante de tag " + tag);
				}
			}
			if (code < 0 || lineNumberTable < 0) return;
			p += 6; // accès, this, super
			int interfaces = u2();
			p += 2 * interfaces;
			skipMembers(false); // champs
			skipMembers(true); // méthodes
		}

		private void skipMembers(boolean methods) {
			int count = u2();
			for (int i = 0; i < count; i++) {
				p += 6; // accès, nom, descripteur
				int attributes = u2();
				for (int a = 0; a < attributes; a++) {
					int name = u2();
					int length = u4();
					int end = p + length;
					if (methods && name == code) codeAttribute();
					p = end;
				}
			}
		}

		private void codeAttribute() {
			p += 4; // max_stack, max_locals
			int codeLength = u4();
			p += codeLength;
			int exceptions = u2();
			p += 8 * exceptions;
			int attributes = u2();
			for (int a = 0; a < attributes; a++) {
				int name = u2();
				int length = u4();
				int end = p + length;
				if (name == lineNumberTable) {
					int entries = u2();
					for (int e = 0; e < entries; e++) {
						p += 2; // start_pc
						int marker = u2();
						// (un repère posé après l'écriture de la classe racine n'aurait pas de ligne)
						if (marker >= numbers.length) throw new IllegalStateException("repère de ligne " + marker + " hors de la table de la classe racine");
						int number = numbers[marker];
						b[p - 2] = (byte) (number >> 8);
						b[p - 1] = (byte) number;
					}
				}
				p = end;
			}
		}
	}

	private static final byte[] CODE = "Code".getBytes(StandardCharsets.US_ASCII);
	private static final byte[] LINE_NUMBER_TABLE = "LineNumberTable".getBytes(StandardCharsets.US_ASCII);
}
