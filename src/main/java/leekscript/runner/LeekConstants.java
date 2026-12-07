package leekscript.runner;

import java.util.HashMap;

import leekscript.common.Type;

public enum LeekConstants implements ILeekConstant {

	PI(Math.PI, Type.REAL),
	E(Math.E, Type.REAL),
	Infinity(Double.POSITIVE_INFINITY, Type.REAL),
	NaN(Double.NaN, Type.REAL),

	INSTRUCTIONS_LIMIT(300000, Type.INT),
	OPERATIONS_LIMIT(20000000, Type.INT),

	SORT_ASC(0, Type.INT),
	SORT_DESC(1, Type.INT),

	CELL_EMPTY(0, Type.INT),
	CELL_PLAYER(1, Type.INT),
	CELL_OBSTACLE(2, Type.INT),

	COLOR_RED(0xFF0000, Type.INT),
	COLOR_GREEN(0x00FF00, Type.INT),
	COLOR_BLUE(0x0000FF, Type.INT),
	// v5 seulement : en v1-4, ces noms restent libres (des IA déclarent déjà leur propre
	// `global COLOR_BLACK`) et une IA qui ne les déclare pas garde une variable inconnue.
	COLOR_BLACK(0x000000, Type.INT, 5),
	COLOR_WHITE(0xFFFFFF, Type.INT, 5),
	COLOR_GRAY(0x808080, Type.INT, 5),
	COLOR_YELLOW(0xFFFF00, Type.INT, 5),
	COLOR_CYAN(0x00FFFF, Type.INT, 5),
	COLOR_MAGENTA(0xFF00FF, Type.INT, 5),
	COLOR_ORANGE(0xFFA500, Type.INT, 5),
	COLOR_PURPLE(0x800080, Type.INT, 5),
	COLOR_PINK(0xFFC0CB, Type.INT, 5),
	COLOR_BROWN(0xA52A2A, Type.INT, 5),

	TYPE_NULL(0, Type.INT),
	TYPE_NUMBER(1, Type.INT),
	TYPE_BOOLEAN(2, Type.INT),
	TYPE_STRING(3, Type.INT),
	TYPE_ARRAY(4, Type.INT),
	TYPE_FUNCTION(5, Type.INT),
	TYPE_CLASS(6, Type.INT),
	TYPE_OBJECT(7, Type.INT),
	TYPE_MAP(8, Type.INT),
	TYPE_SET(9, Type.INT),
	TYPE_INTERVAL(10, Type.INT);

	private static HashMap<String, ILeekConstant> extraConstants = new HashMap<String, ILeekConstant>();
	private static final HashMap<String, LeekConstants> byName = new HashMap<>();
	static {
		for (LeekConstants c : values()) byName.put(c.name(), c);
	}

	/**
	 * Constantes exposées par le namespace `Math` en v5 (accès de champ `Math.PI`...).
	 * Source UNIQUE, consommée à la fois côté compile (MainLeekBlock, typage) et runtime
	 * (AI, valeur) : éviter une double déclaration divergente. NaN exclu (non représentable
	 * en littéral Java côté codegen).
	 */
	public static final LeekConstants[] MATH_NAMESPACE = { PI, E, Infinity };

	private final double value;
	private final Type type;
	/** Première version de LeekScript où le nom désigne cette constante. */
	private final int minVersion;

	LeekConstants(double value, Type type) {
		this(value, type, 1);
	}

	LeekConstants(double value, Type type, int minVersion) {
		this.value = value;
		this.type = type;
		this.minVersion = minVersion;
	}

	public int getMinVersion() {
		return minVersion;
	}

	@Override
	public double getValue() {
		return value;
	}

	@Override
	public int getIntValue() {
		return (int) value;
	}

	@Override
	public Type getType() {
		return type;
	}

	public static void setExtraConstants(String extraConstantsClass) {
		try {
			Class<?> extra = Class.forName(extraConstantsClass);
			for (Object constant : extra.getEnumConstants()) {
				extraConstants.put(constant.toString(), (ILeekConstant) constant);
			}
		} catch (ClassNotFoundException e) {
			e.printStackTrace();
		}
	}

	/** Toutes versions confondues : pour le codegen d'une variable déjà résolue en SYSTEM_CONSTANT. */
	public static ILeekConstant get(String name) {
		var c = byName.get(name);
		if (c != null) return c;
		return extraConstants.get(name);
	}

	/** La constante que désigne le nom dans cette version de LeekScript, null s'il n'en désigne aucune. */
	public static ILeekConstant get(String name, int version) {
		var c = byName.get(name);
		if (c != null) return version >= c.minVersion ? c : null;
		return extraConstants.get(name);
	}
}
