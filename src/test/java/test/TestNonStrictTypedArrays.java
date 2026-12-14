package test;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import leekscript.common.Error;

/**
 * v5 non strict : les tableaux typés Array<integer|real|boolean> rangés en tableaux primitifs et lus ou
 * écrits par les helpers array_*_getv4 / get0 / putv4 / equals gardent exactement les résultats, erreurs,
 * logs et opérations de la forme générique non strict : case lue hors bornes (null après un log), écriture
 * hors bornes ignorée, tableau replié par un alias non typé, ligne nulle, calculs où null vaut 0 (ZeroReads).
 * Valeurs attendues relevées avec le compilateur d'avant ces chemins.
 */
@ExtendWith(SummaryExtension.class)
public class TestNonStrictTypedArrays extends TestCommon {

	@Test
	public void testNonStrictTypedArrays() throws Exception {
		section("v5 non strict : cases de tableaux typés, hors bornes, replis, lignes nulles");
		code_v5("Array<integer> a = [1, 2, 3]; a[7] = 5; return a").equals("[1, 2, 3]");
		code_v5("Array<integer> a = [1, 2, 3]; a[7] = 5; return a").ops(10010);
		code_v5("Array<boolean> a = [true, false, true]; if (a[7]) return 'oui'; return 'non'").equals("\"non\"");
		code_v5("Array<boolean> a = [true, false, true]; if (a[7]) return 'oui'; return 'non'").ops(10009);
		code_v5("Array<boolean> a = [true, false, true]; if (a[-1]) return 'oui'; return 'non'").equals("\"oui\"");
		code_v5("Array<boolean> a = [true, false, true]; if (a[-1]) return 'oui'; return 'non'").ops(9);
		code_v5("Array<integer> a = [1, 2, 3]; Array<integer> c = [1, 2, 3]; c[0] = a[1]; return c").equals("[2, 2, 3]");
		code_v5("Array<integer> a = [1, 2, 3]; Array<integer> c = [1, 2, 3]; c[0] = a[1]; return c").ops(18);
		code_v5("Array<real> a = [1.5, 2.5, 3.5]; Array<real> c = [1.5, 2.5, 3.5]; c[0] = a[-1]; return c").equals("[3.5, 2.5, 3.5]");
		code_v5("Array<real> a = [1.5, 2.5, 3.5]; Array<real> c = [1.5, 2.5, 3.5]; c[0] = a[-1]; return c").ops(18);
		code_v5("Array<boolean> a = [true, false, true]; Array<boolean> c = [true, false, true]; c[0] = a[7]; return c").error(Error.IMPOSSIBLE_CAST);
		code_v5("Array<real> a = [1.5, 2.5, 3.5]; var b = a; b[1] = 'x'; real t = a[1]; return [t, a]").error(Error.IMPOSSIBLE_CAST);
		code_v5("Array<integer> a = [1, 2, 3]; var b = a; b[1] = 2.5; a[0] = 5; a[2] = a[0]; return a").equals("[5, 2.5, 5]");
		code_v5("Array<integer> a = [1, 2, 3]; var b = a; b[1] = 2.5; a[0] = 5; a[2] = a[0]; return a").ops(18);
		code_v5("Array<boolean> a = [true, false, true]; var b = a; b[1] = 0; if (a[1]) return 'oui'; return 'non'").error(Error.IMPOSSIBLE_CAST);
		code_v5("Array<Array<integer>> m = []; m[3][1] = 5; return m").equals("[]");
		code_v5("Array<Array<integer>> m = []; m[3][1] = 5; return m").ops(20003);
		code_v5("Array<Array<real>> m = [[5.5]]; var b = m; b[0] = null; m[0][0] = 5.5; return m").equals("[null]");
		code_v5("Array<Array<real>> m = [[5.5]]; var b = m; b[0] = null; m[0][0] = 5.5; return m").ops(10011);
		code_v5("Array<integer> a = [1, 2]; var x = a[0] += 5; var y = a[9] += 1; var z = a[1]++; return [x, y, z, a]").equals("[6, null, 2, [6, 3]]");
		code_v5("Array<integer> a = [1, 2]; var x = a[0] += 5; var y = a[9] += 1; var z = a[1]++; return [x, y, z, a]").ops(10025);
		code_v5("Array<real> a = [1.5, 2.5]; var b = a; b[0] = 'x'; a[0] += 1; a[1] += 1.5; return a").equals("[\"x1\", 4.0]");
		code_v5("Array<real> a = [1.5, 2.5]; var b = a; b[0] = 'x'; a[0] += 1; a[1] += 1.5; return a").ops(20);
		code_v5("Array<integer> a = [1, 2]; var x = (a[0] = 3); var y = (a[9] = 4); return [x, y, a]").equals("[3, null, [3, 2]]");
		code_v5("Array<integer> a = [1, 2]; var x = (a[0] = 3); var y = (a[9] = 4); return [x, y, a]").ops(10019);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; return a[9] * a[8]").equals("0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; return a[9] * a[8]").ops(20024);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; return r[9] * r[8]").equals("0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; return r[9] * r[8]").ops(20024);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; return (r[9] * r[8]) * -2.0").equals("-0.0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; return (r[9] * r[8]) * -2.0").ops(20026);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; return r[9] * -1.5").equals("-0.0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; return r[9] * -1.5").ops(10023);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; return a[9] < -1").equals("false");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; return a[9] < -1").ops(10022);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; return r[1] < a[1]").equals("true");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; return r[1] < a[1]").ops(23);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; real s = -0.0; s += r[9] * r[8]; return s").equals("0.0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; real s = -0.0; s += r[9] * r[8]; return s").ops(20026);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer c = 9007199254740993; c += a[9]; return c").equals("9007199254740993");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer c = 9007199254740993; c += a[9]; return c").ops(10023);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; var t = r[9] * r[8] + 0.5; return t").equals("0.5");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; var t = r[9] * r[8] + 0.5; return t").ops(20026);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; var t = r[9] * r[8]; return t").equals("0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; var t = r[9] * r[8]; return t").ops(20025);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; return r[1] + 1").equals("-1.5");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; return r[1] + 1").ops(22);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = 'x'; return a[9] * a[8]").equals("0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = 'x'; return a[9] * a[8]").ops(20027);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = 'x'; return r[9] * r[8]").equals("0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = 'x'; return r[9] * r[8]").ops(20027);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = 'x'; return (r[9] * r[8]) * -2.0").equals("-0.0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = 'x'; return (r[9] * r[8]) * -2.0").ops(20029);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = 'x'; return r[9] * -1.5").equals("-0.0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = 'x'; return r[9] * -1.5").ops(10026);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = 'x'; return a[9] < -1").equals("false");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = 'x'; return a[9] < -1").ops(10025);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = 'x'; return r[1] < a[1]").error(Error.IMPOSSIBLE_CAST);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = 'x'; real s = -0.0; s += r[9] * r[8]; return s").equals("0.0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = 'x'; real s = -0.0; s += r[9] * r[8]; return s").ops(20029);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = 'x'; integer c = 9007199254740993; c += a[9]; return c").equals("9007199254740993");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = 'x'; integer c = 9007199254740993; c += a[9]; return c").ops(10026);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = 'x'; var t = r[9] * r[8] + 0.5; return t").equals("0.5");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = 'x'; var t = r[9] * r[8] + 0.5; return t").ops(20029);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = 'x'; var t = r[9] * r[8]; return t").equals("0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = 'x'; var t = r[9] * r[8]; return t").ops(20028);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = 'x'; return r[1] + 1").equals("-1.5");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = 'x'; return r[1] + 1").ops(25);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; br[1] = 7; return a[9] * a[8]").equals("0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; br[1] = 7; return a[9] * a[8]").ops(20027);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; br[1] = 7; return r[9] * r[8]").equals("0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; br[1] = 7; return r[9] * r[8]").ops(20027);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; br[1] = 7; return (r[9] * r[8]) * -2.0").equals("-0.0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; br[1] = 7; return (r[9] * r[8]) * -2.0").ops(20029);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; br[1] = 7; return r[9] * -1.5").equals("-0.0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; br[1] = 7; return r[9] * -1.5").ops(10026);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; br[1] = 7; return a[9] < -1").equals("false");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; br[1] = 7; return a[9] < -1").ops(10025);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; br[1] = 7; return r[1] < a[1]").equals("false");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; br[1] = 7; return r[1] < a[1]").ops(26);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; br[1] = 7; real s = -0.0; s += r[9] * r[8]; return s").equals("0.0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; br[1] = 7; real s = -0.0; s += r[9] * r[8]; return s").ops(20029);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; br[1] = 7; integer c = 9007199254740993; c += a[9]; return c").equals("9007199254740993");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; br[1] = 7; integer c = 9007199254740993; c += a[9]; return c").ops(10026);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; br[1] = 7; var t = r[9] * r[8] + 0.5; return t").equals("0.5");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; br[1] = 7; var t = r[9] * r[8] + 0.5; return t").ops(20029);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; br[1] = 7; var t = r[9] * r[8]; return t").equals("0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; br[1] = 7; var t = r[9] * r[8]; return t").ops(20028);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; br[1] = 7; return r[1] + 1").equals("8.0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; br[1] = 7; return r[1] + 1").ops(25);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = null; br[1] = null; return a[9] * a[8]").equals("0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = null; br[1] = null; return a[9] * a[8]").ops(20030);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = null; br[1] = null; return r[9] * r[8]").equals("0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = null; br[1] = null; return r[9] * r[8]").ops(20030);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = null; br[1] = null; return (r[9] * r[8]) * -2.0").equals("-0.0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = null; br[1] = null; return (r[9] * r[8]) * -2.0").ops(20032);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = null; br[1] = null; return r[9] * -1.5").equals("-0.0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = null; br[1] = null; return r[9] * -1.5").ops(10029);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = null; br[1] = null; return a[9] < -1").equals("false");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = null; br[1] = null; return a[9] < -1").ops(10028);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = null; br[1] = null; return r[1] < a[1]").equals("false");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = null; br[1] = null; return r[1] < a[1]").ops(29);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = null; br[1] = null; real s = -0.0; s += r[9] * r[8]; return s").equals("0.0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = null; br[1] = null; real s = -0.0; s += r[9] * r[8]; return s").ops(20032);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = null; br[1] = null; integer c = 9007199254740993; c += a[9]; return c").equals("9007199254740993");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = null; br[1] = null; integer c = 9007199254740993; c += a[9]; return c").ops(10029);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = null; br[1] = null; var t = r[9] * r[8] + 0.5; return t").equals("0.5");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = null; br[1] = null; var t = r[9] * r[8] + 0.5; return t").ops(20032);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = null; br[1] = null; var t = r[9] * r[8]; return t").equals("0");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = null; br[1] = null; var t = r[9] * r[8]; return t").ops(20031);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = null; br[1] = null; return r[1] + 1").equals("1");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; ba[1] = null; br[1] = null; return r[1] + 1").ops(28);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; return a[9] == 0").equals("false");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; return a[9] == 0").ops(10024);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; return k == a[3]").equals("true");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; return k == a[3]").ops(24);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; return a[1] != -2").equals("false");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; return a[1] != -2").ops(24);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; return r[2] == -0.0").equals("true");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; return r[2] == -0.0").ops(24);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; return a[1] == 2.5").equals("false");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; return a[1] == 2.5").ops(24);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; ba[1] = 'x'; return a[9] == 0").equals("false");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; ba[1] = 'x'; return a[9] == 0").ops(10027);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; ba[1] = 'x'; return k == a[3]").equals("true");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; ba[1] = 'x'; return k == a[3]").ops(27);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; ba[1] = 'x'; return a[1] != -2").error(Error.IMPOSSIBLE_CAST);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; ba[1] = 'x'; return r[2] == -0.0").equals("true");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; ba[1] = 'x'; return r[2] == -0.0").ops(27);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; ba[1] = 'x'; return a[1] == 2.5").error(Error.IMPOSSIBLE_CAST);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; ba[1] = null; br[1] = null; ba[3] = true; return a[9] == 0").equals("false");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; ba[1] = null; br[1] = null; ba[3] = true; return a[9] == 0").ops(10033);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; ba[1] = null; br[1] = null; ba[3] = true; return k == a[3]").error(Error.IMPOSSIBLE_CAST);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; ba[1] = null; br[1] = null; ba[3] = true; return a[1] != -2").equals("true");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; ba[1] = null; br[1] = null; ba[3] = true; return a[1] != -2").ops(33);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; ba[1] = null; br[1] = null; ba[3] = true; return r[2] == -0.0").equals("true");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; ba[1] = null; br[1] = null; ba[3] = true; return r[2] == -0.0").ops(33);
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; ba[1] = null; br[1] = null; ba[3] = true; return a[1] == 2.5").equals("false");
		code_v5("Array<integer> a = [1, -2, 9007199254740993, 0]; Array<real> r = [1.5, -2.5, 0.0, -0.0]; var ba = a; var br = r; integer k = 0; real z = 0.0; ba[1] = null; br[1] = null; ba[3] = true; return a[1] == 2.5").ops(33);
		code_v5("Array<integer> a = [5, 6, 7]; var s = 0; for (var i = 0; i < 4; i++) { s += a[i]; if (i == 1) i = 2.5 } return s").equals("11");
		code_v5("Array<integer> a = [5, 6, 7]; var s = 0; for (var i = 0; i < 4; i++) { s += a[i]; if (i == 1) i = 2.5 } return s").ops(10032);
		code_v5("Array<integer> a = [1, 2]; var i = 4294967297; a[i] = 9; return [a, a[i]]").equals("[[1, 9], null]");
		code_v5("Array<integer> a = [1, 2]; var i = 4294967297; a[i] = 9; return [a, a[i]]").ops(10014);
		code_v5("Array<Array<integer>> m = [[1, 2], [3, 4]]; var t = 0; for (var i = 0; i < 3; i++) for (var j = 0; j < 3; j++) t += m[i][j] * (i + j); return t").equals("13");
		code_v5("Array<Array<integer>> m = [[1, 2], [3, 4]]; var t = 0; for (var i = 0; i < 3; i++) for (var j = 0; j < 3; j++) t += m[i][j] * (i + j); return t").ops(80109);

		section("v5 non strict : lignes nullables, ordre d'évaluation, parenthèses");
		code_v5("Array<Array<integer>> m = [[1]]; Array<integer> b = [1]; m[0][0] = b[7]; return m").equals("[[null]]");
		code_v5("Array<Array<integer>> m = [[1, 2]]; Array<integer> b = [1]; m[0][1] = b[0]; return m").equals("[[1, 1]]");
		code_v5("Array<Array<real>> m = [[1.5]]; m[0][0] = 5; return m").equals("[[5]]");
		code_v5("Array<Array<real>> m = [[1.5]]; m[0][0] = 5; m[0][0] += 1.5; return [m, m[0][0] * 2.0]").equals("[[[6.5]], 13.0]");
		code_v5("Array<Array<boolean>> m = [[true]]; Array<boolean> b = [true]; m[0][0] = b[3]; return m").equals("[[null]]");
		code_v5("global Array<integer> a = [1]; function g() => integer { a[0] = 5; return 5 } return a[0] == g()").equals("false");
		code_v5("global Array<integer> a = [1]; function g() => integer { a[0] = 5; return 5 } return g() == a[0]").equals("true");
		code_v5("Array<integer> a = [0, 1]; integer k = 0; return k == a[k++]").equals("true");
		code_v5("Array<integer> a = [0, 1]; integer k = 0; return a[k++] == k").equals("false");
		code_v5("global integer k = 0; Array<integer> a = [0, 1]; function f() => integer { k = 1; return 0 } return k == a[f()]").equals("true");
		code_v5("Array<integer> a = [0, 1]; integer k = 1; return [a[1] == k, k == a[1], a[7] == k, k != a[0]]").equals("[true, true, false, true]");
		code_v5("Array<integer> a = [3, 4]; integer x = (a[1]); if ((a[0]) > 2) x++; return x").equals("5");
		code_v5("Array<boolean> b = [true, false]; if ((b[1])) return 1; return ((b[0])) ? 2 : 3").equals("2");
		code_v5("Array<Array<integer>> m = [[1, 2], [3]]; var c = 0; for (var i = 0; i < 3; i++) { if (m[i][1] == 2) c++; if (m[0][i] != 1) c += 10 } return c").equals("21");
		code_v5("global Array<real> r = [1.5, 2.5]; real s = 0; function h() => real { r[1] = 10.0; return 1.0 } s += r[1] * h(); return s").equals("2.5");
		code_v5("Array<integer> a = [1, 2]; integer s = 10; s += a[0] * a[1] - a[7]; s -= a[1]; return s").equals("10");
	}
}
