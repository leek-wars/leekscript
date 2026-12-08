package test;

import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;

import leekscript.common.Error;

/**
 * Enums (v5) : une constante est sa valeur, un entier ou une chaîne nommée. Cas repris en partie
 * de la PR #39 (syntaxe, valeurs par défaut et explicites, switch, erreurs de déclaration).
 */
@ExtendWith(SummaryExtension.class)
public class TestEnum extends TestCommon {

	@Test
	public void run() throws Exception {

		section("Enum : valeurs entières");
		code_v5("enum Color { RED, GREEN, BLUE } return [Color.RED, Color.GREEN, Color.BLUE]").equals("[0, 1, 2]");
		code_v5("enum Color { RED = 1, GREEN = 2, BLUE = 3 } return Color.GREEN").equals("2");
		code_v5("enum Mixed { A, B = 2, C } return [Mixed.A, Mixed.B, Mixed.C]").equals("[0, 2, 3]");
		code_v5("enum Status { OK = 200, FAIL = 500 } return Status.FAIL").equals("500");
		code_v5("enum E { A = -3, B, C = 10 } return [E.A, E.B, E.C]").equals("[-3, -2, 10]");
		code_v5("enum E { A, B, } return E.B").equals("1");
		code_v5("enum E {\n  A,\n  B,\n  C\n} return E.C").equals("2");

		section("Enum : valeurs chaînes");
		code_v5("enum Dir { UP = \"up\", DOWN = \"down\" } return [Dir.UP, Dir.DOWN]").equals("[\"up\", \"down\"]");
		code_v5("enum Dir { UP = 'u' } return Dir.UP == \"u\"").equals("true");

		section("Enum : un entier nommé");
		code_v5("enum Num { ONE = 1 } return Num.ONE + 1").equals("2");
		code_v5("enum Color { RED, GREEN } return [Color.RED == 0, Color.GREEN != 0, Color.GREEN > Color.RED]").equals("[true, true, true]");
		code_v5("enum A { X = 1 } enum B { Y = 1 } return A.X == B.Y").equals("true");
		code_v5("enum Color { RED, GREEN } return [typeOf(Color.RED) == TYPE_NUMBER, string(Color.GREEN), jsonEncode([Color.GREEN])]").equals("[true, \"1\", \"[1]\"]");
		code_v5("enum Color { RED, GREEN } var m = [Color.RED: \"r\", Color.GREEN: \"g\"] return [m[0], m[Color.GREEN], m.keys()]").equals("[\"r\", \"g\", [0, 1]]");
		code_v5("enum Color { RED, GREEN, BLUE } var a = [Color.BLUE, Color.RED, Color.GREEN] a.sort() return a").equals("[0, 1, 2]");
		code_v5("enum Color { RED, GREEN } return [1, 2, 3][Color.GREEN]").equals("2");
		code_v5("enum Color { RED, GREEN } return Color.RED === 0").equals("true");
		code_v5("enum Color { RED, GREEN } var c = Color.GREEN return clone(c) == Color.GREEN").equals("true");
		code_v5("enum Flag { A = 1, B = 2, C = 4 } return Flag.A | Flag.C").equals("5");

		section("Enum : API");
		code_v5("enum Color { RED, GREEN = 5, BLUE } Color c = Color.BLUE return [c.value(), c.name(), c.ordinal()]").equals("[6, \"BLUE\", 2]");
		code_v5("enum Color { RED, GREEN = 5, BLUE } return Color.values()").equals("[0, 5, 6]");
		code_v5("enum Color { RED, GREEN = 5, BLUE } return [Color.fromValue(5), Color.fromValue(7), Color.fromValue(5.0)]").equals("[5, null, null]");
		code_v5("enum Color { RED, GREEN } return [Color.fromName(\"GREEN\"), Color.fromName(\"PINK\")]").equals("[1, null]");
		code_v5("enum Color { RED, GREEN } var x = 1 var y = 9 return [Color.nameOf(x), Color.nameOf(y)]").equals("[\"GREEN\", null]");
		code_v5("enum Color { RED, GREEN } return Color.GREEN.name()").equals("\"GREEN\"");
		code_v5("enum Dir { UP = \"up\" } Dir d = Dir.UP return [d.name(), d.value(), Dir.fromValue(\"up\"), Dir.values()]").equals("[\"UP\", \"up\", \"up\", [\"up\"]]");
		code_v5("enum Color { RED, GREEN } function f(Color c) { return c.name() } return f(Color.GREEN)").equals("\"GREEN\"");
		code_v5("enum Color { RED, GREEN } function f() -> Color { return Color.GREEN } return f().name()").equals("\"GREEN\"");
		code_v5("enum Color { RED, GREEN } Color c = Color.RED return c.name(1)").error(Error.INVALID_PARAMETER_COUNT);
		code_v5("enum Color { RED, GREEN } return Color.fromValue()").error(Error.INVALID_PARAMETER_COUNT);

		section("Enum : instanceof");
		code_v5("enum Color { RED, GREEN = 4 } var x = 4 var y = 3 return [x instanceof Color, y instanceof Color, \"a\" instanceof Color]").equals("[true, false, false]");
		code_v5("enum Dir { UP = \"u\" } var s = \"u\" return s instanceof Dir").equals("true");

		section("Enum : méthodes");
		code_v5("enum Color {\n RED, GREEN\n isRed() { return this == Color.RED }\n static first() { return Color.RED }\n}\nColor g = Color.GREEN\nreturn [Color.RED.isRed(), g.isRed(), Color.first()]").equals("[true, false, 0]");
		code_v5("enum Color { RED, GREEN; label() { return \"c:\" + this.name() } } return Color.GREEN.label()").equals("\"c:GREEN\"");
		code_v5("enum Color { RED, GREEN; Color next() { return this == RED ? GREEN : RED } } Color c = Color.RED return [c.next(), c.next().next()]").equals("[1, 0]");
		code_v5("enum Dir { UP = \"up\"; shout() { return this + \"!\" } } return Dir.UP.shout()").equals("\"up!\"");
		code_v5("enum Color { RED, GREEN; isRed() { return this == Color.RED } } var x = 7 Color k = x return k.isRed()").error(Error.ENUM_UNKNOWN_VALUE);

		section("Enum : switch et match");
		code_v5("enum Color { RED = 1, GREEN = 2, BLUE = 3 } var c = Color.GREEN switch (c) { case Color.RED: return 1 case Color.GREEN: return 2 default: return 3 }").equals("2");
		code_v5("enum Color { RED, GREEN, BLUE } Color c = Color.RED switch (c) { case Color.RED: return 1 case Color.GREEN: return 2 } return 3").warning(Error.ENUM_NOT_EXHAUSTIVE);
		code_v5("enum Color { RED, GREEN, BLUE } Color c = Color.BLUE switch (c) { case Color.RED: return 1 case Color.GREEN: return 2 } return 3").equals("3");
		code_v5("enum Color { RED, GREEN, BLUE } Color c = Color.BLUE return match (c) { Color.RED -> 1, Color.GREEN -> 2 }").warning(Error.ENUM_NOT_EXHAUSTIVE);
		code_v5("enum Color { RED, GREEN, BLUE } Color c = Color.BLUE return match (c) { Color.RED -> 1, Color.GREEN, Color.BLUE -> 2 }").equals("2");
		code_v5("enum Color { RED, GREEN, BLUE } Color c = Color.BLUE return match (c) { Color.RED -> 1, _ -> 2 }").equals("2");
		code_v5("enum Color { RED, GREEN } var c = Color.GREEN return match (c) { Color.RED -> \"r\", Color.GREEN -> \"g\" }").equals("\"g\"");

		section("Enum : mélange avec le type de base");
		code_v5("enum Color { RED, GREEN } Color c = 0 return c").warning(Error.ENUM_TYPE_MISMATCH);
		code_strict_v5_("enum Color { RED, GREEN } Color c = 0 return c").error(Error.ENUM_TYPE_MISMATCH);
		code_strict_v5_("enum Color { RED } enum Size { S } Color c = Size.S return c").error(Error.ENUM_TYPE_MISMATCH);
		code_strict_v5_("enum Color { RED } integer i = Color.RED return i").error(Error.ENUM_TYPE_MISMATCH);
		code_strict_v5_("enum Color { RED, GREEN } function f(integer x) { return x } return f(Color.GREEN)").error(Error.ENUM_TYPE_MISMATCH);
		code_strict_v5_("enum Color { RED, GREEN } function f(Color x) { return x } return f(1)").error(Error.ENUM_TYPE_MISMATCH);
		code_strict_v5_("enum Color { RED, GREEN } function f() -> integer { return Color.RED } return f()").error(Error.ENUM_TYPE_MISMATCH);
		code_strict_v5_("enum Dir { UP = \"u\" } string s = Dir.UP return s").error(Error.ENUM_TYPE_MISMATCH);
		code_strict_v5_("enum Color { RED, GREEN } Color c = Color.RED c = Color.GREEN return c").equals("1");
		code_strict_v5_("enum Color { RED, GREEN } var b = true Color c = b ? Color.RED : Color.GREEN return c").equals("0");
		code_strict_v5_("enum Color { RED, GREEN } Color c = Color.fromValue(7) ?? Color.GREEN return c").equals("1");
		code_strict_v5_("enum Color { RED, GREEN } var b = true Color c = b ? Color.RED : 1 return c").error(Error.ENUM_TYPE_MISMATCH);
		code_strict_v5_("enum Color { RED, GREEN } var c = Color.RED c = 5 var i = 3 i = Color.GREEN return [c, i, Color.RED + 1]").equals("[5, 1, 1]");

		section("Enum : cas relevés en revue");
		code_v5("enum Dir { UP = (\"up\"), DOWN = (\"down\") } Dir d = Dir.UP return [d, d.name()]").equals("[\"up\", \"UP\"]");
		code_strict_v5_("enum Color { RED, GREEN } Color c = Color.GREEN integer i = c.value() return i + 1").equals("2");
		code_v5("enum Color { RED, GREEN } var c = Color.fromValue(1) real r = c.value() + 0.5 return r").equals("1.5");
		code_v5("enum Color { RED } enum Size { S, M } var c = Color.RED c = Size.M return Color.nameOf(c)").equals("null");
		code_v5("enum Color { RED, GREEN } Color? c = Color.fromValue(9) return [c, c == null]").equals("[null, true]");
		code_v5("enum Color { RED, GREEN } Color? c = Color.fromValue(1) return c.name()").equals("\"GREEN\"");
		code_v5("enum Color { RED, GREEN } return [Color.RED, Color.GREEN].map((Color c) => c.name())").equals("[\"RED\", \"GREEN\"]");
		code_v5("enum Color { RED, GREEN } var r = [] for (Color c in Color.values()) { r.push(c.name()) } return r").equals("[\"RED\", \"GREEN\"]");
		code_strict_v5_("enum Color { RED, GREEN } global integer g = 0 g = Color.RED return g").error(Error.ENUM_TYPE_MISMATCH);
		code_strict_v5_("enum Color { RED, GREEN } Color c = Color.RED c += 1 return c").error(Error.ENUM_TYPE_MISMATCH);
		code_strict_v5_("enum Color { RED, GREEN } Color c = Color.RED c++ return c").error(Error.ENUM_TYPE_MISMATCH);
		code_strict_v5_("enum Color { RED, GREEN } Color? c = null c ??= Color.GREEN return c").equals("1");
		// instanceof : 2 opérations, plus une pour la table de l'enum, quelle que soit sa taille
		code_v5("enum Color { RED } var x = 2 return x instanceof Color").ops(5);
		code_v5("enum Color { RED, GREEN, BLUE, PINK, GREY } var x = 2 return x instanceof Color").ops(5);

		section("Enum : erreurs de déclaration");
		code_v5("enum Color { RED, GREEN } return Color.BLUE").error(Error.CLASS_STATIC_MEMBER_DOES_NOT_EXIST);
		code_v5("enum Color { RED, RED } return 0").error(Error.FIELD_ALREADY_EXISTS);
		code_v5("enum A { X = 1, Y = 1 } return 0").error(Error.ENUM_DUPLICATE_VALUE);
		code_v5("enum A { X, Y = 0 } return 0").error(Error.ENUM_DUPLICATE_VALUE);
		code_v5("enum A { X = 1.5 } return 0").error(Error.ENUM_INVALID_VALUE);
		code_v5("var v = 2 enum A { X = v } return 0").error(Error.ENUM_INVALID_VALUE);
		code_v5("enum A { X = 1, Y = \"a\" } return 0").error(Error.ENUM_MIXED_VALUES);
		code_v5("enum A { X = \"a\", Y } return 0").error(Error.ENUM_MIXED_VALUES);
		code_v5("enum A { X, Y; z = 2 } return 0").error(Error.ENUM_RESTRICTED);
		code_v5("enum A { X; constructor() {} } return 0").error(Error.ENUM_RESTRICTED);
		code_v5("enum Color { RED } return new Color()").error(Error.ENUM_RESTRICTED);
		code_v5("enum Color { RED } class X extends Color {} return 0").error(Error.ENUM_RESTRICTED);

		section("Enum : avant la v5, `enum` reste un mot réservé sans déclaration");
		code_v3_4("enum Color { RED } return 1").error(Error.VALUE_EXPECTED);
	}
}
