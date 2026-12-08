package test;

import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;

import leekscript.common.Error;

@ExtendWith(SummaryExtension.class)
public class TestPragmas extends TestCommon {

	@Test
	public void run() throws Exception {

		section("Pragmas");

		// Valid pragmas should not produce errors
		code("// @version:4\nreturn 1;").equals("1");
		code("// @strict\nvar x = 1; return x;").equals("1");
		code("// @version:4\n// @strict\nvar x = 1; return x;").equals("1");

		// Pragma anywhere in file
		code("var x = 1;\n// @strict\nreturn x;").equals("1");

		// Duplicate pragmas are errors
		code("// @version:4\n// @version:3\nreturn 1;").error(Error.PRAGMA_DUPLICATE);
		code("// @strict\n// @strict\nreturn 1;").error(Error.PRAGMA_DUPLICATE);

		// Unknown pragma is a warning
		code("// @foo\nreturn 1;").warning(Error.PRAGMA_UNKNOWN);
		code("// @bar:42\nreturn 1;").warning(Error.PRAGMA_UNKNOWN);

		// Invalid values are errors
		code("// @version:abc\nreturn 1;").error(Error.PRAGMA_INVALID_VALUE);
		code("// @version:99\nreturn 1;").error(Error.PRAGMA_INVALID_VALUE);
		code("// @version:0\nreturn 1;").error(Error.PRAGMA_INVALID_VALUE);
		code("// @version\nreturn 1;").error(Error.PRAGMA_INVALID_VALUE);
		code("// @strict:true\nreturn 1;").error(Error.PRAGMA_INVALID_VALUE);

		// Non-pragma comments should not interfere
		code("// just a comment\nreturn 1;").equals("1");
		code("// @ not a pragma\nreturn 1;").equals("1");
		code("/* @version:3 */ return 1;").equals("1");
	}

	@Test
	public void pragmasOnlyInCode() throws Exception {
		// Une ligne `// @…` dans un commentaire bloc ou dans une chaîne n'est pas un pragma
		section("Pragmas in block comments and strings");
		code("// @strict\n/*\n// @strict\n*/\nreturn 1;").equals("1");
		code("// @strict\nvar s = 'a\n// @strict\nb'\nreturn 1;").equals("1");
		code("// @strict\nvar s = \"a \\\" \n// @strict\nb\"\nreturn 1;").equals("1");
		// Toujours des pragmas : après la fin du commentaire, de la chaîne, ou après une apostrophe en commentaire de ligne
		code("/* a\n*/\n// @strict\n// @strict\nreturn 1;").error(Error.PRAGMA_DUPLICATE);
		code("var s = 'a\nb'\n// @strict\n// @strict\nreturn 1;").error(Error.PRAGMA_DUPLICATE);
		code("// it's \"here\n// @strict\n// @strict\nreturn 1;").error(Error.PRAGMA_DUPLICATE);
		code("var a = 1 /* x */\n// @strict\n// @strict\nreturn 1;").error(Error.PRAGMA_DUPLICATE);
		// v1 : `/*/` est un commentaire complet ; v5 : une interpolation contient du code, et ses chaînes
		code_v1("var a = 1 /*/\n// @strict\n// @strict\nreturn 1;").error(Error.PRAGMA_DUPLICATE);
		code_v2_("var a = 1 /*/\n// @strict\n*/\nreturn 1;").equals("1");
		code_v5_("var s = \"${\"it's\"}\"\n// @strict\n// @strict\nreturn 1;").error(Error.PRAGMA_DUPLICATE);
		code_v5_("var s = \"a ${ [1, {b: '}'}] } b\n// @strict\n\"\n// @strict\nreturn 1;").equals("1");
		// BOM UTF-8 devant le premier pragma
		code("\uFEFF// @strict\n// @strict\nreturn 1;").error(Error.PRAGMA_DUPLICATE);
		code_v4("\uFEFF// @version:2\nvar a = true return a AND a;").equals("true");
	}

}
