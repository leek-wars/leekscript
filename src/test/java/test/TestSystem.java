package test;


import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;

import leekscript.common.Error;

@ExtendWith(SummaryExtension.class)
public class TestSystem extends TestCommon {


	@Test
	public void run() throws Exception {

		section("debug()");
		code("return debug(null)").equals("null");

		section("getUsedDebug() / getMaxDebug()");
		code("return getMaxDebug()").equals("500000");
		code("return getUsedDebug()").equals("0");
		// 20 par message en plus de son texte, comme la limite du journal
		code("debug('abc') return getUsedDebug()").equals("23");
		code("debug('abc') debugW('') debugE('x') debugC('yz', 1) return getUsedDebug()").equals("86");
		code("return getUsedDebug()").ops(1);
		code("return getMaxDebug()").ops(1);
		// Plein : l'utilisé rejoint le maximum, et y reste
		code_v2_("var s = 'x' for (var i = 0; i < 15; i++) { s += s } for (var i = 0; i < 20; i++) { debug(s) } return [getUsedDebug() == getMaxDebug(), debug('a'), getUsedDebug() == getMaxDebug()]").equals("[true, null, true]");
		code_v3_("getUsedDebug(1)").error(Error.INVALID_PARAMETER_COUNT);
		// Une fonction ou une variable du joueur du même nom reste prioritaire
		code("function getUsedDebug() { return 'mine' } return getUsedDebug()").equals("\"mine\"");
		code("var getMaxDebug = 12 return getMaxDebug").equals("12");
		code("global getUsedDebug = 7 return getUsedDebug").equals("7");

	}

	@Test
	public void testSourcePosition() throws Exception {
		section("getSourceFile()");
		// Un extrait compilé seul porte un nom à numéro (« <snippet N> ») : seul le « / » de tête est stable
		code_v1_4("return substring(getSourceFile(), 0, 1)").equals("\"/\"");
		code("return getSourceFile()").ops(1);
		code("function getSourceFile() { return 'mine' } return getSourceFile()").equals("\"mine\"");
		code("var getSourceFile = 12 return getSourceFile").equals("12");
		code_v3_("getSourceFile(1)").error(Error.INVALID_PARAMETER_COUNT);

		section("getSourceLine()");
		code("return getSourceLine()").equals("1");
		code("\n\nreturn getSourceLine()").equals("3");
		code("var a = getSourceLine()\nvar b = getSourceLine()\n\nreturn [a, b, getSourceLine()]").equals("[1, 2, 4]");
		code("return getSourceLine(\n)").equals("1");
		code("getSourceLine()\nreturn getSourceLine() + 1").equals("3");
		code("return [getSourceLine(), getSourceLine() + 1, -getSourceLine(), 'l' + getSourceLine(), getSourceLine() == 1]").equals("[1, 2, -1, \"l1\", true]");
		code("var n = 0\nfor (var i = 0; i < 2; getSourceLine()) { i++ n++ }\nreturn n").equals("2");
		code_v1("function f(@x) { return x }\nreturn f(getSourceLine())").equals("2");
		code("function f() {\n\treturn getSourceLine()\n}\nreturn f()").equals("2");
		code_v2_("var f = () -> getSourceLine()\n\nreturn f()").equals("1");
		code_v2_("class A {\n\tm() {\n\t\treturn getSourceLine()\n\t}\n\tstatic s() { return getSourceLine() }\n}\nreturn [new A().m(), A.s()]").equals("[3, 5]");
		code_strict_v2_("integer l = getSourceLine() return l").equals("1");
		code_strict_v2_("real r = getSourceLine() return r").equals("1.0");
		code_v2_4("return sqrt(getSourceLine() + 3)").equals("2.0");
		code_v2_("function f(integer x) { return x * 10 } return f(getSourceLine())").equals("10");
		code("return getSourceLine()").ops(1);
		code_v3_("getSourceLine(1)").error(Error.INVALID_PARAMETER_COUNT);
		// Prise comme valeur, la ligne de l'appel est cherchée dans la pile, bien plus cher (cf TestIncludeCache)
		code_v2_("var f = getSourceLine f()").ops(102);
		code("var f = getSourceLine return f()").error(Error.NONE);
		code_strict("var f = getSourceLine return f()").error(Error.NONE);
		// Une fonction, une variable ou une méthode du joueur du même nom reste prioritaire
		code("function getSourceLine() { return 'mine' } return getSourceLine()").equals("\"mine\"");
		code_strict("function getSourceLine() { return 'mine' } return getSourceLine()").equals("\"mine\"");
		code("function getSourceLine(x) { return x * 2 } return getSourceLine(21)").equals("42");
		code("var getSourceLine = 12 return getSourceLine").equals("12");
		code_strict("var getSourceLine = 12 return getSourceLine").equals("12");
		code("global getSourceLine = 7 return getSourceLine").equals("7");
		code("function f(getSourceLine) { return getSourceLine } return f(3)").equals("3");
		code_v1_3("getSourceLine = function() { return 'redefined' } return getSourceLine()").equals("\"redefined\"");
		code_v2_("class A { getSourceLine() { return 'method' } m() { return getSourceLine() } } return new A().m()").equals("\"method\"");
		code_v2_("class A { static getSourceLine() { return 'static' } static m() { return getSourceLine() } } return A.m()").equals("\"static\"");
	}
}
