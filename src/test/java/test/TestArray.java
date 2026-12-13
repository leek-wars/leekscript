package test;


import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;

import leekscript.common.Error;

@ExtendWith(SummaryExtension.class)
public class TestArray extends TestCommon {


		@Test
	public void testLegacyArraySparseKeys() throws Exception {
		section("Tableau v1-3 : clés entières espacées");
		code_v1_3("var a = [] for (var i = 1; i <= 60000; i++) a[i * 65536] = i var s = 0 for (var k = 0; k < 60000; k++) s += a[60000 * 65536] return s").max_ops(50_000_000).equals("3600000000");
		// Clés de même hash (tout le seau) : le parcours de la chaîne se facture
		code_v1_3("var a = [] for (var i = 1; i <= 20000; i++) a[i * 4294967297] = i return count(a)").max_ops(20_000_000).error(Error.TOO_MUCH_OPERATIONS);
		code_v1_3("var a = [] for (var i = 5; i >= 1; i--) a[i * 65536] = i return a").equals("[327680 : 5, 262144 : 4, 196608 : 3, 131072 : 2, 65536 : 1]");
	}

	@Test
	public void addEqInPlaceEverywhereV5() throws Exception {
		// jusqu'à la v4, `x += y` n'étend un conteneur en place que sur une locale ;
		// ailleurs, une copie. En v5, en place partout.
		code_v4("var a = [1] var b = a a += 2 return b").equals("[1, 2]");
		code_v5_("var a = [1] var b = a a += 2 return b").equals("[1, 2]");
		code_v4("global a = [1] var b = a a += 2 return b").equals("[1]");
		code_v5_("global a = [1] var b = a a += 2 return b").equals("[1, 2]");
		code_v4("class A { x = [1] } var o = new A() var b = o.x o.x += 2 return b").equals("[1]");
		code_v5_("class A { x = [1] } var o = new A() var b = o.x o.x += 2 return b").equals("[1, 2]");
		code_v4("class A { x = [1] m() { var b = x x += 2 return b } } return new A().m()").equals("[1]");
		code_v5_("class A { x = [1] m() { var b = x x += 2 return b } } return new A().m()").equals("[1, 2]");
		code_v4("class A { static x = [1] } var b = A.x A.x += 2 return b").equals("[1]");
		code_v5_("class A { static x = [1] } var b = A.x A.x += 2 return b").equals("[1, 2]");
		code_v4("var a = [1] var b = a var f = function() { a += 2 } f() return b").equals("[1]");
		code_v5_("var a = [1] var b = a var f = function() { a += 2 } f() return b").equals("[1, 2]");
		code_v4("var m = [[1]] var b = m[0] m[0] += 2 return b").equals("[1]");
		code_v5_("var m = [[1]] var b = m[0] m[0] += 2 return b").equals("[1, 2]");
		code_v4("var m = ['k': [1]] var b = m['k'] m['k'] += 2 return b").equals("[1]");
		code_v5_("var m = ['k': [1]] var b = m['k'] m['k'] += 2 return b").equals("[1, 2]");
		code_v4("global m = [1: 1] var b = m m += [2: 2] return b").equals("[1 : 1]");
		code_v5_("global m = [1: 1] var b = m m += [2: 2] return b").equals("[1 : 1, 2 : 2]");
		code_v4("global s = <1> var b = s s += 2 return b").equals("<1>");
		code_v5_("global s = <1> var b = s s += 2 return b").equals("<1, 2>");
		code_v4("var o = {x: [1]} var b = o.x o.x += 2 return b").equals("[1]");
		code_v5_("var o = {x: [1]} var b = o.x o.x += 2 return b").equals("[1, 2]");
		// Valeurs non conteneurs : inchangé
		code_v5_("global a = 1 var b = a a += 2 return [a, b]").equals("[3, 1]");
		code_v5_("global a = 'x' var b = a a += 'y' return [a, b]").equals("[\"xy\", \"x\"]");
		code_v5_("class A { x = 1 } var o = new A() o.x += 2 return o.x").equals("3");
	}

	@Test
	public void testArray_constructor() throws Exception {
		section("Array.constructor()");
		code_v3_("return Array").equals("<class Array>");
		code_v3_("return Array()").equals("[]");
		code_v3_("return new Array").equals("[]");
		code_v3_("return new Array()").equals("[]");
		code_v3_("return new Array() + 1").equals("[1]");
		// Régression #new-array-inversion : `new Array` doit produire le même type que le
		// littéral [] — LegacyArrayLeekValue (associatif) en v3, ArrayLeekValue (dense) en v4+.
		// Les branches v3/v4 du codegen NEW étaient inversées. L'affectation éparse les départage :
		// associatif -> [100 : true], dense -> hors borne silencieux -> [].
		code_v3("var a = new Array a[100] = true return a").equals("[100 : true]");
		code_v4("var a = new Array a[100] = true return a").equals("[]");
		code("return [];").equals("[]");
		code("return [1];").equals("[1]");
		code("return [1, 2, 3];").equals("[1, 2, 3]");
		// DISABLED_code("[1l, 2l, 3l]").equals("[1, 2, 3]");
		code_v1("return [1.21, -5, 4.55, 12, -6.7];").equals("[1,21, -5, 4,55, 12, -6,7]");
		code_v2_("return [1.21, -5, 4.55, 12, -6.7];").equals("[1.21, -5, 4.55, 12, -6.7]");
		code("return [true, false, true];").equals("[true, false, true]");
		code_v2_("return [23, true, 'salut', {}, 123]").equals("[23, true, \"salut\", {}, 123]");
		// DISABLED_code("var a = x -> x [1, 2, a]").equals("[1, 2, <function>]");
		// DISABLED_code("[1m, 34324234m, 231232131232132134379897874534243257343341432423m]").equals("[1, 34324234, 231232131232132134379897874534243257343341432423]");
		// DISABLED_code("[true, 'hello', 231232131232132134379897874534243257343341432423m]").equals("[true, 'hello', 231232131232132134379897874534243257343341432423]");
	}

	@Test
	public void testArray_variables() throws Exception {
		section("Array & variables");
		code("var a = []; return a;").equals("[]");
		code_v1("var a = @[]; return a;").equals("[]");
		code_v1("var a = [1, 2, 3] var b = a push(b, 4) return a;").equals("[1, 2, 3]");
		code_v1("var a = [1, 2, 3] var b = (function() { return @a })() push(b, 4) return a;").equals("[1, 2, 3, 4]");
	}

	@Test
	public void testArray_operator_Plus() throws Exception {
		section("Array.operator +");
		code("return [1, 2, 3] + [4, 5, 6];").equals("[1, 2, 3, 4, 5, 6]");
		code("return [] + 1;").equals("[1]");
		code("return [] + 1 + 2 + 3;").equals("[1, 2, 3]");
		code("return [1] + 2;").equals("[1, 2]");
		code_v1("return [1] + 0.5;").equals("[1, 0,5]");
		code_v2_("return [1] + 0.5;").equals("[1, 0.5]");
		// code_v1("return [0.5] + 'a';").equals("[0,5, a]");
		// code_v2_("return [0.5] + 'a';").equals("[0.5, a]");
		code("return ['a'] + ['b'];").equals("[\"a\", \"b\"]");
		// code_v1("return [1] + 0.5 + 'a';").equals("[1, 0,5, a]");
		// code_v2_("return [1] + 0.5 + 'a';").equals("[1, 0.5, a]");
		// code_v1("return [1] + 0.5 + 'a' + 'b';").equals("[1, 0,5, a, b]");
		// code_v2_("return [1] + 0.5 + 'a' + 'b';").equals("[1, 0.5, a, b]");
		code("return [1] + null;").equals("[1, null]");
		code("return [1] + true;").equals("[1, true]");
		code("return [1] + [2] + [3];").equals("[1, 2, 3]");
		code_v1("return [1] + [2.5] + ['a'];").equals("[1, 2,5, \"a\"]");
		code_v2_("return [1] + [2.5] + ['a'];").equals("[1, 2.5, \"a\"]");
		code_v1("return ['a'] + [2.5] + [1];").equals("[\"a\", 2,5, 1]");
		code_v2_("return ['a'] + [2.5] + [1];").equals("[\"a\", 2.5, 1]");
		code("return [1] + ['a'];").equals("[1, \"a\"]");
		code("return ['a'] + [1];").equals("[\"a\", 1]");
		// DISABLED_code("return [12.5] + null;").equals("[12.5, null]");
		// DISABLED_code("var a = ['yo'] return a + null;").equals("['yo', null]");
		// DISABLED_code("return [12.5] + true;").equals("[12.5, true]");
		// DISABLED_code("return ['yo'] + true;").equals("['yo', true]");
		// DISABLED_code("var a = ['yo'] return a + true;").equals("['yo', true]");
		// DISABLED_code("return [15.5] + [12, ''][0];").equals("[15.5, 12]");
		// DISABLED_code("var a = [15.5] return a + [12, ''][0];").equals("[15.5, 12]");
		// DISABLED_code("var a = [1] return a + [12, ''][0];").equals("[1, 12]");
		// DISABLED_code("return ['yo'] + '!';").equals("['yo', '!']");
		// DISABLED_code("var a = ['yo'] return a + '!';").equals("['yo', '!']");
		code("var a = [5] var b = ['b'] return a + b;").equals("[5, \"b\"]");
		code("var a = ['a'] return a + ['b'];").equals("[\"a\", \"b\"]");
		code_v2_("return [1, 2] + {}").equals("[1, 2, {}]");
		code_v2_("var a = [1, 2] return a + {};").equals("[1, 2, {}]");
		code_v2_("return ['a', 'b'] + {}").equals("[\"a\", \"b\", {}]");
		code_v2_("var a = ['a', 'b'] return a + {}").equals("[\"a\", \"b\", {}]");
		// DISABLED_code("return ['a', 'b'] + (x -> x)").equals("['a', 'b', <function>]");
		// DISABLED_code("var a = ['a', 'b'] a + (x -> x)").equals("['a', 'b', <function>]");
		// DISABLED_code("['a', 'b'] + Number").equals("['a', 'b', <class Number>]");
		// DISABLED_code("var a = ['a', 'b'] a + Number").equals("['a', 'b', <class Number>]");
		// DISABLED_code("var a = [1, 2] return a + [3, 4];").equals("[1, 2, 3, 4]");
		// DISABLED_code("var a = ['a'] return [3.5, 4.6] + a;").equals("[3.5, 4.6, 'a']");
		// DISABLED_code("var pq = [] pq = pq + 1 return pq;").equals("[1]");
		// DISABLED_code("[1l] + 12l").equals("[1, 12]");
		// DISABLED_code("[] + 12l").equals("[12]");
	}

	@Test
	public void testNull_array() throws Exception {
		section("null array");
		code("var a = null return a[1]").equals("null");
		code("var a = null return a['a']").equals("null");
		code("var a = null return a[1] = 12").equals("null");
		code_strict("var a = null return a[1] = 12").error(Error.ASSIGNMENT_INCOMPATIBLE_TYPE);
	}

	@Test
	public void testArray_misc() throws Exception {
		section("Array misc");
		code("return [1, 2, 3] + null").equals("[1, 2, 3, null]");
		code("var a = [1] return a % 2").equals("1");
		code_v1("var a = [[1], [1]]; return (a[0] + a[2]) / 2").equals("1");
		code_v2_("var a = [[1], [1]]; return (a[0] + a[2]) / 2").equals("1.0");
		code_v1("var effects = [[1], [1]];\n\nreturn (effects[0] + effects[2]) /2;").equals("1");
		code_v2_("var effects = [[1], [1]];\n\nreturn (effects[0] + effects[2]) /2;").equals("1.0");
	}

	@Test
	public void testInfinite_array() throws Exception {
		section("Infinite array");
		code_v1("var a = [] push(a, a) return a").equals("[[]]");
		code_v2_4("var a = [] push(a, a) return a").equals("[<...>]");
		code_v1("var a = [] push(a, [a]) return a").equals("[[[]]]");
		code_v2_4("var a = [] push(a, [a]) return a").equals("[[<...>]]");
	}

	@Test
	public void testArray_operator() throws Exception {
		section("Array.operator []");
		code("return [1, 2, 3][1]").equals("2");
		code("var a = [1, 2, 3] return a[0]").equals("1");
		code_v1("var a = [1.6, 2.5, 3.4] return a[0]").equals("1,6");
		code_v2_("var a = [1.6, 2.5, 3.4] return a[0]").equals("1.6");
		code("var a = [1, 2, 3] a[0] = 5 return a[0]").equals("5");
		// code("var a = [23, 23, true, '', [], 123]; return |a|").equals("6");
		code("var a = [] return !a").equals("true");
		code("var a = [1, 2, 3] a[1] = 12 return a").equals("[1, 12, 3]");
		code_v1("return [1.2, 321.42, 23.15]").equals("[1,2, 321,42, 23,15]");
		code_v2_("return [1.2, 321.42, 23.15]").equals("[1.2, 321.42, 23.15]");
		// code("return [1, 2, 3, 4, 5][1:3]").equals("[2, 3, 4]");
		code("var a = [5, 'yolo', 12] return a[1]").equals("\"yolo\"");
		code("var a = [12]; a[0]++; return a").equals("[13]");
		// code("[1, 2, 'a'][['salut', 2][0]]").exception(ls::vm::Exception::ARRAY_KEY_IS_NOT_NUMBER);
		code("return ['a', 'b', 'c'][[2, ''][0]]").equals("\"c\"");
		code("var a = [[12], ''][0]; a[0]++; return a").equals("[13]");
		// code("var a = [[12], ''][0] a[a]++ a").exception(ls::vm::Exception::ARRAY_KEY_IS_NOT_NUMBER);
		code_v1("var a = [[12], [5.5], ['a']] a[0][0] += 1 a[1][0] += 1 a[2][0] += 1 return a").equals("[[13], [6,5], [\"a1\"]]");
		code_v2_("var a = [[12], [5.5], ['a']] a[0][0] += 1 a[1][0] += 1 a[2][0] += 1 return a").equals("[[13], [6.5], [\"a1\"]]");
		// code("var a = [1, 2, 3] return a[0l]").equals("1");
		// code("var a = [1, 2, 3] return a[1l]").equals("2");
		// code("var a = [1, 2, 3] return a[2m]").equals("3");
		code("var a = ['a', 'b', 'c'] return a[0.5]").equals("\"a\"");
		code("var a = ['a', 'b', 'c'] return a[1.9]").equals("\"b\"");
		code("return ['', [2][0]]").equals("[\"\", 2]");
		code_v1("return ['', [2.5][0]]").equals("[\"\", 2,5]");
		code_v2_("return ['', [2.5][0]]").equals("[\"\", 2.5]");
		code("var a = [1, 2, 3] return a[true]").equals("2");
		code_v1("return [1, 2.5][1]").equals("2,5");
		code_v2_("return [1, 2.5][1]").equals("2.5");
		code("return [1, true][0]").equals("1");
		code("return [1, true][1]").equals("true");
		// code("return [5l, 7l, 9l][2l]").equals("9");
		code("var a = [] return a[0] + 2").equals("2");
		code("var a = 5 return a[0] + 2").equals("2");
		code("var a = [1] return a[0] = 10").equals("10");
		code("var a = null return a[0]").equals("null");
		code("var a = [1, 2, 3] integer b = a[0] return b").equals("1");
	}

	/**
	 * Accès indexé optionnel `a?[b]` : au runtime identique à `a[b]` (l'indexation
	 * renvoie déjà null pour un conteneur null ou un index hors bornes), mais le
	 * résultat est typé `element | null`. Utile surtout en mode strict, où `a[b]`
	 * est sinon typé non-null. Le `?` doit être collé au `[` pour ne pas être
	 * confondu avec le ternaire `cond ? [..] : [..]`.
	 */
	@Test
	public void testOptional_array_access() throws Exception {
		section("Array.operator ?[]");
		// Au runtime, `a?[b]` se comporte exactement comme `a[b]`
		code_v4_("var a = [10, 20, 30] return a?[1]").equals("20");
		code_v4_("var a = [10, 20, 30] return a?[0] + a?[2]").equals("40");
		code_v4_("var a = null return a?[1]").equals("null");
		// Map
		code_v4_("var m = [\"x\": 5] return m?[\"x\"]").equals("5");
		code_v4_("Map<string, integer>? m = null return m?[\"x\"]").equals("null");
		// String
		code_v4_("var s = \"abc\" return s?[1]").equals("\"b\"");
		code_v4_("string? s = null return s?[1]").equals("null");
		// Tranche
		code_v4_("var a = [10, 20, 30] return a?[0:1]").equals("[10]");
		// Objet / classe : indexation par nom de membre
		code_v4_("class A { public x = 5 } var a = new A() return a?[\"x\"]").equals("5");
		code_v4_("class A { public x = 5 } A? a = null return a?[\"x\"]").equals("null");
		// Chaînage
		code_v4_("var a = [[1, 2], [3, 4]] return a?[0]?[1]").equals("2");
		code_v4_("var a = null return a?[0]?[1]").equals("null");
		// Le ternaire avec branches tableau reste non ambigu (espace entre `?` et `[`)
		code_v4_("var c = true return c ? [1, 2] : [3, 4]").equals("[1, 2]");
		code_v4_("return 1 > 2 ? [1, 2] : [3, 4]").equals("[3, 4]");
		// Accès optionnel non assignable
		code_v4_("var a = [1] a?[0] = 5 return a").error(Error.CANT_ASSIGN_VALUE);

		// Le `?` force le type `element | null`, visible en mode strict où `a[b]`
		// est sinon typé non-null :
		// `a[0]` y est non-null (assignable à integer sans broncher)...
		code_strict_v4_("Array<integer> a = [1] integer x = a[0] return x").equals("1");
		// ...alors que `a?[0]` est `integer | null` : assigner à un integer non-null
		// est une conversion descendante (avertissement en strict)...
		code_strict_v4_("Array<integer> a = [1] integer x = a?[0] return x").warning(Error.DANGEROUS_CONVERSION_VARIABLE);
		// ...et s'assigne sans broncher à un type nullable.
		code_strict_v4_("Array<integer> a = [1] integer? x = a?[0] return x").equals("1");
		// Classe en mode strict : `obj?[member]` est nullable
		code_strict_v4_("class A { public x = 5 } var a = new A() integer? x = a?[\"x\"] return x").equals("5");
	}

	/**
	 * Non-régression : un ternaire compact dont les branches sont des littéraux
	 * tableau (`cond?[a]:[b]`, sans espace) compilait avant l'ajout de `a?[b]` et
	 * doit continuer à se comporter comme un ternaire. L'accès optionnel ne doit
	 * revendiquer `?[` que lorsque le `?` ne possède pas de `:` de ternaire :
	 * autrement dit, seulement des séquences qui étaient déjà des erreurs.
	 */
	@Test
	public void testOptional_array_access_ternary_disambiguation() throws Exception {
		section("Array.operator ?[] vs ternaire compact");
		// Ternaire compact, branches tableau : reste un ternaire
		code_v4_("var c = true return c?[1]:[2]").equals("[1]");
		code_v4_("var c = false return c?[1]:[2]").equals("[2]");
		code_v4_("var c = true return c?[1, 2]:[3, 4]").equals("[1, 2]");
		code_v4_("return 1 > 2 ?[1, 2]:[3, 4]").equals("[3, 4]");
		// Condition entre parenthèses (le scan doit gérer la profondeur)
		code_v4_("var x = 1 return (x > 0)?[1]:[2]").equals("[1]");
		// Branche `then` tableau, branche `else` scalaire
		code_v4_("var c = true return c?[1]:9").equals("[1]");
		// Tranche dans la branche : le `:` interne ne doit pas être pris pour
		// le `:` du ternaire
		code_v4_("var c = true var a = [10, 20, 30] return c?[a[0]]:[a[1]]").equals("[10]");

		// Un `?.` (chaînage optionnel) dans la branche `then` ne doit pas être pris
		// pour un `?` de ternaire : `c?[g][0]?.h : 0` reste le ternaire valide
		// `c ? ([g][0]?.h) : 0` (et non un accès optionnel `c?[g]` cassé).
		code_v4_("class A { public h = 9 } var g = new A() var c = true return c?[g][0]?.h:0").equals("9");

		// ...mais l'accès optionnel reste fonctionnel quand il n'y a pas de `:`
		// de ternaire à voler (sinon on aurait sur-corrigé) :
		code_v4_("var a = [10, 20, 30] return a?[1]").equals("20");
		code_v4_("var a = [10, 20, 30] return a?[0] + a?[2]").equals("40");
		code_v4_("var a = [[1, 2], [3, 4]] return a?[0]?[1]").equals("2");
		code_v4_("var a = null return a?[1]").equals("null");
	}

	@Test
	public void testTyped_array_numeric_coercion() throws Exception {
		section("Typed array numeric coercion");
		// storing an int into Array<real> must coerce to real
		code_v4("Array<real> a = [0.0] a[0] = round(1.5) return a[0]").equals("2.0");
		code_v4_("Array<real> a = [0.0] a[0] = 5 return a[0]").equals("5.0");
		code_v4("Array<real> a = [0.0, 0.0] a[0] = round(1.5) a[1] = round(2.5) return a").equals("[2.0, 3.0]");
		// Un entier rangé tel quel dans un Array<real> (littéral, push) se lit en real
		// (ClassCastException Long -> Double auparavant)
		code_v4_("Array<real> tab = [1] real value = tab[0] return value").equals("1.0");
		code_strict_v4_("Array<real> tab = [1, 2.5] return tab[0] * 2").equals("2.0");
		code_v4("Array<real> tab = [1.5] push(tab, 2) real r = tab[1] return r").equals("2.0");
		code_v4_("Array<real?> tab = [1, null] return [tab[0], tab[1]]").equals("[1.0, null]");
		code_v4_("Array<real> tab = [1, 2.5] var s = 0.0 for (real x in tab) { s += x } return s").equals("3.5");
		code_v4_("Array<real> tab = [1, 2.5] var s = 0.0 for (var k : real x in tab) { s += x } return s").equals("3.5");
		code_v4_("var s = 0.0 for (real x in [1, 2]) { s += x } return s").equals("3.0");
		// reverse direction: real into Array<integer>
		code_v4_("Array<integer> a = [0] a[0] = 5.7 return a[0]").equals("5");
	}

	@Test
	public void testTyped_array_assign_value_into_nullable() throws Exception {
		section("Typed array assignment value into a nullable destination");
		// Hors strict, `t[k] = v` vaut `T | null` mais son Java (putv4) est un Object : une
		// destination `T?` le recevait tel quel et javac refusait (COMPILE_JAVA)
		code_v4_("Array<Array> D = [null] Array? e = null e = D[0] = [1] return e").equals("[1]");
		code_v4_("global Array<Array> D = [null] class C { static m() { Array? e = D[0] if (e == null) { e = D[0] = [] } return e } } return C.m()").equals("[]");
		code_v4_("Array<Map> D = [null] Map? m = null m = D[0] = [1: 2] return m").equals("[1 : 2]");
		code_v4_("Array<integer> D = [0] integer? i = null i = D[0] = 5 return i").equals("5");
		code_v4_("Array<real> D = [0.0] real? r = null r = D[0] = 2 return r").equals("2.0");
		code_v4_("Array<string> D = [''] string? s = null s = D[0] = 'a' return s").equals("\"a\"");
		code_v4_("Array<Array> D = [] Array? e = [] e = D[3] = [1] return e").equals("null");
		code_v4_("function g(Array? p) { return p } Array<Array> D = [null] return g(D[0] = [1])").equals("[1]");
		code_v4_("function f() => Array? { Array<Array> D = [null] return D[0] = [1] } return f()").equals("[1]");
	}

	@Test
	public void testOperator_on_unknown_arrays() throws Exception {
		section("[] operator on unknown arrays");
		code("var v = [['a', 'b'], 12] return v[0][0]").equals("\"a\"");
		code("var v = [['a', 'b'], 12] return v[0][1]").equals("\"b\"");
		code("var v = [['a', 'b'], 12] return v[0][true]").equals("\"b\"");
		// code("[['a', 'b'], 12][0][['yolo', 1][0]]").exception(ls::vm::Exception::ARRAY_KEY_IS_NOT_NUMBER);
		code("return [['a', 'b'], 12][0][2]").equals("null");
		code("var v = [['a', 'b'], 12] v[0][0] = 5 return v").equals("[[5, \"b\"], 12]");
		code_strict("any v = [['a', 'b'], 12] v[0][0] = 5 return v").equals("[[5, \"b\"], 12]");
		code_v1_3("var v = [['a', 'b'], 12] v[0][2] = 5 return v").equals("[[\"a\", \"b\", 5], 12]");
		code_v4_("var v = [['a', 'b'], 12] v[0][2] = 5 return v").equals("[[\"a\", \"b\"], 12]");
		code_strict_v4_("any v = [['a', 'b'], 12] v[0][2] = 5 return v").error(Error.ARRAY_OUT_OF_BOUND);
		// code("var a = [[12], [1..10]][1] return a[5]").equals("6");
	}

	@Test
	public void testOut_of_bounds_exception() throws Exception {
		section("Out of bounds exception");
		code("return [][1]").equals("null");
		code("return [1, 2, 3][100]").equals("null");
		code("var a = [1, 2, 3] return a[10]").equals("null");
		code("return [5.6, 7.2][-5]").equals("null");
		code("return ['hello', true][2]").equals("null");
		code_v1_3("var a = [1, 2, 3] return a[100] = 12").equals("12");
		code_v4_("var a = [1, 2, 3] return a[100] = 12").equals("null");
		code_strict_v4_("var a = [1, 2, 3] return a[100] = 12").error(Error.ARRAY_OUT_OF_BOUND);
		code_v1_3("var a = [1, 2, 3] return a[-100] = 12").equals("12");
		code_v4_("var a = [1, 2, 3] return a[-100] = 12").equals("null");
		code_strict_v4_("var a = [1, 2, 3] return a[-100] = 12").error(Error.ARRAY_OUT_OF_BOUND);
		code_v1_3("var a = [] a[100] = true return a").equals("[100 : true]");
		code_v4_("var a = [] a[100] = true return a").equals("[]");
		code_strict_v4_("any a = [] a[100] = true return a").error(Error.ARRAY_OUT_OF_BOUND);
		code_v1_3("var a = [1, 2, 3] a[100] = true return a").equals("[0 : 1, 1 : 2, 2 : 3, 100 : true]");
		code_v4_("var a = [1, 2, 3] a[100] = true return a").equals("[1, 2, 3]");
		code_strict_v4_("any a = [1, 2, 3] a[100] = true return a").error(Error.ARRAY_OUT_OF_BOUND);
		// code("var a = [[12], ''][0]; a[100]++; return a").equals("null");
		// code("var a = [5] var e = a[1] !? 5 return e").equals("5");
	}

	@Test
	public void testValueIsNotAnArrayLog() throws Exception {
		section("Indexing a non-array logs VALUE_IS_NOT_AN_ARRAY in v3+ (silent in v1-2)");
		// Différence runtime v2/v3 : indexer une valeur non-tableau retourne null dans
		// toutes les versions, mais v3+ LOGGE en plus une erreur VALUE_IS_NOT_AN_ARRAY
		// (AI.get, gate `version >= 3`) ; v1-2 sont silencieuses. Seul le log distingue.
		code_v3("var x = 5 return x[0]").logsError(Error.VALUE_IS_NOT_AN_ARRAY);
		code_v1_2("var x = 5 return x[0]").doesNotLog(Error.VALUE_IS_NOT_AN_ARRAY);
		// La valeur retournée est null des deux côtés (le log est la seule différence).
		code_v1_2("var x = 5 return x[0]").equals("null");
		code_v3("var x = 5 return x[0]").equals("null");
	}

	@Test
	public void testAccess_with_booleans() throws Exception {
		section("Access with booleans");
		code("return [1, 2, 3][false]").equals("1");
		code("return [1, 2, 3][true]").equals("2");
		code("return ['1', '2', '3'][false]").equals("\"1\"");
		code_v1("return [1.5, 2.5, 3.5][true]").equals("2,5");
		code_v2_("return [1.5, 2.5, 3.5][true]").equals("2.5");
	}

	@Test
	public void testAccess_negative_index() throws Exception {
		section("Access negative index");
		code_v4_("var a = [1, 2, 3, 4] return a[-1]").equals("4");
		code_v4_("var a = [1, 2, 3, 4] a[-1]++ return a").equals("[1, 2, 3, 5]");
		code_v4_("var a = [1, 2, 3, 4] a[-1]-- return a").equals("[1, 2, 3, 3]");
		code_v4_("var a = [1, 2, 3, 4]; ++a[-1] return a").equals("[1, 2, 3, 5]");
		code_v4_("var a = [1, 2, 3, 4]; --a[-1] return a").equals("[1, 2, 3, 3]");
		code_v4_("var a = [1, 2, 3, 4] a[-1] += 10 return a").equals("[1, 2, 3, 14]");
		code_v4_("var a = [1, 2, 3, 4] a[-1] -= 10 return a").equals("[1, 2, 3, -6]");
		code_v4_("var a = [1, 2, 3, 4] a[-1] *= 10 return a").equals("[1, 2, 3, 40]");
		code_v4_("var a = [1, 2, 3, 4] a[-1] /= 10 return a").equals("[1, 2, 3, 0.4]");
		code_v4_("var a = [1, 2, 3, 45] a[-1] %= 10 return a").equals("[1, 2, 3, 5]");
		code_v4_("var a = [1, 2, 3, 4] a[-1] **= 10 return a").equals("[1, 2, 3, 1048576]");
		code_v4_("var a = [1, 2, 3, 47] a[-1] |= 155 return a").equals("[1, 2, 3, 191]");
		code_v4_("var a = [1, 2, 3, 471] a[-1] &= 254 return a").equals("[1, 2, 3, 214]");
		code_v4_("var a = [1, 2, 3, 4] a[-1] ^= 10 return a").equals("[1, 2, 3, 14]");
		code_v4_("var a = [1, 2, 3, 4] a[-1] <<= 10 return a").equals("[1, 2, 3, 4096]");
		code_v4_("var a = [1, 2, 3, 4750] a[-1] >>= 5 return a").equals("[1, 2, 3, 148]");
		code_v4_("var a = [1, 2, 3, 4750] a[-1] >>>= 5 return a").equals("[1, 2, 3, 148]");
	}

	@Test
	public void testUnclosedArray() throws Exception {
		section("Unclosed array");
		// Un `)`, `;` ou `}` après le dernier élément : c'est la fermeture du tableau qui manque
		code_v4_("var a = 1 if (a in [1, 2, 3) return [] return [a]").compileError(Error.CLOSING_SQUARE_BRACKET_EXPECTED);
		code_v4_("var t = [1, 2; return t").compileError(Error.CLOSING_SQUARE_BRACKET_EXPECTED);
		code_v4_("function f() { return [1, 2 } return f()").compileError(Error.CLOSING_SQUARE_BRACKET_EXPECTED);
		code_v4_("var a = 1 if (a in [1: 2, 3: 4) return [] return [a]").compileError(Error.CLOSING_SQUARE_BRACKET_EXPECTED);
		code_v1_3("var a = 1 if (a in [1, 2, 3) return [] return [a]").compileError(Error.CLOSING_SQUARE_BRACKET_EXPECTED);
		code_v4_("var a = 1 if (a in [1, 2, 3]) return [] return [a]").equals("[]");
	}

	@Test
	public void testRange_access() throws Exception {
		section("Range access");
		code_v1_3("return [1, 2, 3, 4, 5, 6, 7, 8][0:5]").error(Error.CLOSING_SQUARE_BRACKET_EXPECTED);
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][0:0]").equals("[]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][0:1]").equals("[1]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][0:2]").equals("[1, 2]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][3:6]").equals("[4, 5, 6]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][0:]").equals("[1, 2, 3, 4, 5, 6, 7, 8]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][0::1]").equals("[1, 2, 3, 4, 5, 6, 7, 8]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][0::2]").equals("[1, 3, 5, 7]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][1::2]").equals("[2, 4, 6, 8]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][4::]").equals("[5, 6, 7, 8]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][1:]").equals("[2, 3, 4, 5, 6, 7, 8]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][4:]").equals("[5, 6, 7, 8]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][50:]").equals("[]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][-4:]").equals("[5, 6, 7, 8]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][-5:-1]").equals("[4, 5, 6, 7]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][:0]").equals("[]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][:1]").equals("[1]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][:5]").equals("[1, 2, 3, 4, 5]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][null:5]").equals("[1, 2, 3, 4, 5]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][:50]").equals("[1, 2, 3, 4, 5, 6, 7, 8]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][:-50]").equals("[]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][6:2]").equals("[]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][:5:]").equals("[1, 2, 3, 4, 5]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][:5:2]").equals("[1, 3, 5]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][:-2]").equals("[1, 2, 3, 4, 5, 6]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][1:-1:1]").equals("[2, 3, 4, 5, 6, 7]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][-1:1:-1]").equals("[8, 7, 6, 5, 4, 3]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][4:0:-1]").equals("[5, 4, 3, 2]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][4::-1]").equals("[5, 4, 3, 2, 1]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][:]").equals("[1, 2, 3, 4, 5, 6, 7, 8]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][null:]").equals("[1, 2, 3, 4, 5, 6, 7, 8]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][:null]").equals("[1, 2, 3, 4, 5, 6, 7, 8]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][null:null]").equals("[1, 2, 3, 4, 5, 6, 7, 8]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][::2]").equals("[1, 3, 5, 7]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][null::2]").equals("[1, 3, 5, 7]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][::3]").equals("[1, 4, 7]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][:null:3]").equals("[1, 4, 7]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][::5]").equals("[1, 6]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][null:null:5]").equals("[1, 6]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][::50]").equals("[1]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][50::-1]").equals("[8, 7, 6, 5, 4, 3, 2, 1]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][50:-50:-1]").equals("[8, 7, 6, 5, 4, 3, 2, 1]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][::-1]").equals("[8, 7, 6, 5, 4, 3, 2, 1]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][::]").equals("[1, 2, 3, 4, 5, 6, 7, 8]");
		code_v4_("return [1, 2, 3, 4, 5, 6, 7, 8][null:null:]").equals("[1, 2, 3, 4, 5, 6, 7, 8]");
	}

	@Test
	public void testArray_in() throws Exception {
		section("Array.in");
		code_v4_("return 1 in [1, 2];").equals("true");
		code_v4_("return 1 in [0, 1, 2];").equals("true");
		code_v4_("return 2 in [1, 2];").equals("true");
		code_v4_("return 3 in [1, 2];").equals("false");
		code_v4_("return 0 in [1, 2];").equals("false");
		code_v4_("return 1 in [1];").equals("true");
		code_v4_("return 1 in [];").equals("false");
		code_strict_v4_("boolean x = 1 in [0, 1, 2]; return x").equals("true");
	}

	@Test
	public void testArray_not_in() throws Exception {
		section("Array.not_in");
		code_v4_("return 3 not in [1, 2];").equals("true");
		code_v4_("return 1 not in [1, 2];").equals("false");
		code_v4_("return 1 not in [];").equals("true");
		code_v4_("return 0 not in [0, 1, 2];").equals("false");
		code_strict_v4_("boolean x = 3 not in [0, 1, 2]; return x").equals("true");

		// section("Push with empty array access");
		// code("var a = [] a[] = 12 return a").equals("[12]");
		// code("var a = [1, 2] a[] = 3 return a").equals("[1, 2, 3]");
		// code("var a = [1, 2] a[] = 3 return a").equals("[1, 2, 3]");
		// code("var a = [] a[] = 'a' return a").equals("[a]");
		// code("var a = ['a', 'b'] a[] = 'c' return a").equals("[a, b, c]");
		// code("var a = [1, 'b', true] a[] = function(x) { return x } return a").equals("[1, b, true, <function>]");
		// code("var a = ['a', 'b', 'c'] a[] = ['d'][0] return a").equals("[a, b, c, d]");
	}

	@Test
	public void testMethods_calls_on_unknown_array() throws Exception {
		section("Methods calls on unknown array");
		code_v1_4("var a = [1, [1, 2]] return count(a[1])").equals("2");
		code_v1_4("var a = [1, [1, 2]] push(a[1], 3) return a[1]").equals("[1, 2, 3]");
		code_v1_4("var a = [1, ['a', 'b']] push(a[1], 'c') return a[1]").equals("[\"a\", \"b\", \"c\"]");
		code_v1_4("var a = [[], ['a']] push(a[1], 'b') return a").equals("[[], [\"a\", \"b\"]]");
	}

	@Test
	public void testArray_operator_PlusEquals() throws Exception {
		section("Array.operator +=");
		// DISABLED_code("var a = [1.55] a += 12.9 return a;").equals("[1.55]");
		// DISABLED_code("var a = ['a'] a += 'b' return a;").equals("['a', 'b']");
		// DISABLED_code("var a = [1, 2, 3] a[0] += 5 return a[0];").equals("6");
		// DISABLED_code("var v = 12 var a = [v, 2, 3] a[0] += 5 return a[0];").equals("17");
		// DISABLED_code("var a = [1, 2, 3] a += 'hello' return a;").equals("[1, 2, 3, 'hello']");
		code_v1("var a = [1.5] a += ['a', 'b'] return a").equals("[1,5, \"a\", \"b\"]");
		code_v2_("var a = [1.5] a += ['a', 'b'] return a").equals("[1.5, \"a\", \"b\"]");
		// DISABLED_code("var a = [1.5] a += false return a;").equals("[1.5, false]");
		// DISABLED_code("var a = [1] a += <2, 3> a").equals("[1, 2, 3]");
		// DISABLED_code("var a = [1] a += <5.5, 7.314> a").equals("[1, 5.5, 7.314]");
		// DISABLED_code("var a = [1] a += <5, 7.314, 'hello'> a").equals("[1, 5, 7.314, 'hello']");
		// DISABLED_code("var a = [1] a += [<5, 7.314, 'hello'>, ''][0] a").equals("[1, 5, 7.314, 'hello']");
		// DISABLED_code("var a = [1] a += <'z', 'a'> a").equals("[1, 'a', 'z']");
		// DISABLED_code("var a = [1] a += 'a' return a;").equals("[1, 'a']");
		// DISABLED_code("var a = [[1]] a[0] += [12, ''][0] return a[0];").equals("[1, 12]");
		code_v1("var a = [1.11] a += [2, 3] return a").equals("[1,11, 2, 3]");
		code_v2_("var a = [1.11] a += [2, 3] return a").equals("[1.11, 2, 3]");
		// DISABLED_code("var a = [[1.55]] a[0] += [12.9, ''][0] return a[0];").equals("[1.55, 12.9]");
		// DISABLED_code("var a = [[1.55]] a[0] += [-1.5, 6.7] return a[0];").equals("[1.55, -1.5, 6.7]");
		// DISABLED_code("var a = [[1.55]] a[0] += <8, 4> a[0]").equals("[1.55, 4, 8]");
		// DISABLED_code("var a = [[1.55]] a[0] += < -8.5, 4.7> a[0]").equals("[1.55, -8.5, 4.7]");
		// DISABLED_code("var a = [[1.55]] a[0] += < -8.5, 4.7, 'hello'> a[0]").equals("[1.55, -8.5, 4.7, 'hello']");
		code("var a = ['a'] return a += [1, 2]").equals("[\"a\", 1, 2]");
		code_v1("var a = ['a'] return a += [1.5, 2.5]").equals("[\"a\", 1,5, 2,5]");
		code_v2_("var a = ['a'] return a += [1.5, 2.5]").equals("[\"a\", 1.5, 2.5]");
		// DISABLED_code("var a = ['a'] a += <1, 2>").equals("['a', 1, 2]");
		// DISABLED_code("var a = ['a'] a += <1.5, 2.5>").equals("['a', 1.5, 2.5]");
		// DISABLED_code("var a = ['a'] var b = <'b'> a += b a").equals("['a', 'b']");
		code("var a = ['a'] var b = [12] a += b return a").equals("[\"a\", 12]");
		// DISABLED_code("var a = [1, 2, 3] a[1] += 0.5 return a;").equals("[1, 2.5, 3]");
		code("var a = [1, 2, 3] a += [4] return a").equals("[1, 2, 3, 4]");
		// DISABLED_code("var a = [1, 2, 3] a[1] += 500l a").equals("[1, 502, 3]");
		// DISABLED_code("var a = [] if (true) a += 12 return a;").equals("[12]");
		// DISABLED_code("var a = [1] if (true) a += 12 return a;").equals("[1, 12]");
		// DISABLED_code("var a = ['a'] if (true) a += 12 return a;").equals("['a', 12]");
		code_v1("var a = [1.55]; a += 12.9; return a").equals("[1,55, 12,9]");
		code_v2_("var a = [1.55]; a += 12.9; return a").equals("[1.55, 12.9]");
	}

	@Test
	public void testArray_operator_PlusEquals_on_element() throws Exception {
		section("Array.operator += on element");
		code("var a = [5] a[0] += 1 return a;").equals("[6]");
		code("var a = [5, 6, 7] a[0] += 10 a[1] += 10 return a;").equals("[15, 16, 7]");
		code("var a = [[5]] a[0][0] += 1 return a;").equals("[[6]]");
		code_v1_3("var a = [] a[0] += 1 return a;").equals("[1]");
		code_v4_("var a = [] a[0] += 1 return a;").equals("[]");
	}

	@Test
	public void testArray_operator_PlusPlus_on_element() throws Exception {
		section("Array.operator ++ on element");
		code("var a = [5]; a[0]++; return a;").equals("[6]");
		code("var a = [5, 6, 7]; a[0]++; a[1]++; return a;").equals("[6, 7, 7]");
		code("var a = [[5]]; a[0][0]++; return a;").equals("[[6]]");
	}

	@Test
	public void testArray_operator_pre_PlusPlus_on_element() throws Exception {
		section("Array.operator pre ++ on element");
		code("var a = [5]; ++a[0]; return a;").equals("[6]");
		code("var a = [5]; return ++a[0];").equals("6");
		code("var a = [5, 6, 7]; ++a[0]; ++a[1]; return a;").equals("[6, 7, 7]");
		code("var a = [[5]]; ++a[0][0]; return a;").equals("[[6]]");
		code("var a = [[5]]; return ++a[0][0];").equals("6");
	}

	@Test
	public void testArray_operator_MinusMinus_on_element() throws Exception {
		section("Array.operator -- on element");
		code("var a = [5] a[0]-- return a;").equals("[4]");
		code("var a = [5, 6, 7] a[0]-- a[1]-- return a;").equals("[4, 5, 7]");
		code("var a = [[5]] a[0][0]-- return a;").equals("[[4]]");
	}

	@Test
	public void testArray_operator_pre_MinusMinus_on_element() throws Exception {
		section("Array.operator pre -- on element");
		code("var a = [5]; --a[0] return a;").equals("[4]");
		code("var a = [5] return --a[0];").equals("4");
		code("var a = [5, 6, 7]; --a[0]; --a[1] return a;").equals("[4, 5, 7]");
		code("var a = [[5]]; --a[0][0] return a;").equals("[[4]]");
		code("var a = [[5]] return --a[0][0];").equals("4");
	}

	@Test
	public void testArray_operator_MinusEquals_on_element() throws Exception {
		section("Array.operator -= on element");
		code("var a = [5] a[0] -= 1 return a;").equals("[4]");
		code("var a = [5, 6, 7] a[0] -= 10 a[1] -= 10 return a;").equals("[-5, -4, 7]");
		code("var a = [[5]] a[0][0] -= 1 return a;").equals("[[4]]");
		code_v1_3("var a = [] a[0] -= 1 return a;").equals("[-1]");
		code_v4_("var a = [] a[0] -= 1 return a;").equals("[]");
	}

	@Test
	public void testArray_operator_MultiplyEquals_on_element() throws Exception {
		section("Array.operator *= on element");
		code("var a = [5] a[0] *= 10 return a;").equals("[50]");
		code("var a = [5, 6, 7] a[0] *= 10 a[1] *= 10 return a;").equals("[50, 60, 7]");
		code("var a = [[5]] a[0][0] *= 10 return a;").equals("[[50]]");
	}

	@Test
	public void testArray_operator_DivideEquals_on_element() throws Exception {
		section("Array.operator /= on element");
		code_v1("var a = [5] a[0] /= 10 return a;").equals("[0,5]");
		code_v2_("var a = [5] a[0] /= 10 return a;").equals("[0.5]");
		code_v1("var a = [5, 6, 7] a[0] /= 10 a[1] /= 10 return a;").equals("[0,5, 0,6, 7]");
		code_v2_("var a = [5, 6, 7] a[0] /= 10 a[1] /= 10 return a;").equals("[0.5, 0.6, 7]");
		code_v1("var a = [[5]] a[0][0] /= 10 return a;").equals("[[0,5]]");
		code_v2_("var a = [[5]] a[0][0] /= 10 return a;").equals("[[0.5]]");
	}

	@Test
	public void testArray_operator_BackslashBackslashEquals_on_element() throws Exception {
		section("Array.operator \\= on element");
		code("var a = [10] a[0] \\= 3 return a;").equals("[3]");
		code("var a = [10, 12, 7] a[0] \\= 3 a[1] \\= 3 return a;").equals("[3, 4, 7]");
		code("var a = [[10]] a[0][0] \\= 3 return a;").equals("[[3]]");
	}

	@Test
	public void testArray_operator_ModuloEquals_on_element() throws Exception {
		section("Array.operator %= on element");
		code("var a = [5] a[0] %= 2 return a;").equals("[1]");
		code("var a = [5, 6, 7] a[0] %= 2 a[1] %= 2 return a;").equals("[1, 0, 7]");
		code("var a = [[5]] a[0][0] %= 2 return a;").equals("[[1]]");
	}

	@Test
	public void testArray_operator_MultiplyMultiplyEquals_on_element() throws Exception {
		section("Array.operator **= on element");
		code("var a = [5] a[0] **= 2 return a;").equals("[25]");
		code("var a = [5, 6, 7] a[0] **= 2 a[1] **= 2 return a;").equals("[25, 36, 7]");
		code("var a = [[5]] a[0][0] **= 2 return a;").equals("[[25]]");
	}

	@Test
	public void testArray_operator_OrEquals_on_element() throws Exception {
		section("Array.operator |= on element");
		code("var a = [5] a[0] |= 2 return a;").equals("[7]");
		code("var a = [5, 6, 7] a[0] |= 8 a[1] |= 8 return a;").equals("[13, 14, 7]");
		code("var a = [[5]] a[0][0] |= 2 return a;").equals("[[7]]");
		code_v1_3("var a = [] a[0] |= 1 return a;").equals("[1]");
		code_v4_("var a = [] a[0] |= 1 return a;").equals("[]");
	}

	@Test
	public void testArray_operator_AndEquals_on_element() throws Exception {
		section("Array.operator &= on element");
		code("var a = [87619] a[0] &= 18431 return a;").equals("[17987]");
	}

	@Test
	public void testArray_operator_XorEquals_on_element() throws Exception {
		section("Array.operator ^= on element");
		code_v1("var a = [876] a[0] ^= 3 return a;").equals("[672221376]");
		code_v2_("var a = [876] a[0] ^= 3 return a;").equals("[879]");
	}

	@Test
	public void testArray_operator_LtLtEquals_on_element() throws Exception {
		section("Array.operator <<= on element");
		code("var a = [123] a[0] <<= 12 return a;").equals("[503808]");
	}

	@Test
	public void testArray_operator_GtGtEquals_on_element() throws Exception {
		section("Array.operator >>= on element");
		code("var a = [123123123] a[0] >>= 5 return a;").equals("[3847597]");
	}

	@Test
	public void testArray_operator_GtGtGtEquals_on_element() throws Exception {
		section("Array.operator >>>= on element");
		code("var a = [-155] a[0] >>>= 5 return a;").equals("[576460752303423483]");

		/**
		 * Clone
		 */
	}

	@Test
	public void testArray_clone() throws Exception {
		section("Array clone()");
		code_v1_4("var a = [1, 2, 3] var b = clone(a) push(b, 4) return [a, b]").equals("[[1, 2, 3], [1, 2, 3, 4]]");

		/**
		 * JSON
		 */
	}

	@Test
	public void testArray_JSON() throws Exception {
		section("Array JSON");
		code("return jsonEncode([])").equals("\"[]\"");
		code("return jsonEncode([1, 2])").equals("\"[1,2]\"");
		code("return jsonEncode([1, 2, 3, 4, 5, 6])").equals("\"[1,2,3,4,5,6]\"");
		code("return jsonEncode(['a', 'b', 'c', 'd', 'e', 'f'])").equals("\"[\"a\",\"b\",\"c\",\"d\",\"e\",\"f\"]\"");
		code("var a = [1, 2, 3] return jsonEncode([1, a, 2, 3])").equals("\"[1,[1,2,3],2,3]\"");
		code("var a = [1] return jsonEncode([1, a, 2, a])").equals("\"[1,[1],2,[1]]\"");
		code_v1("var a = [] push(a, a) return jsonEncode(a)").equals("\"[[]]\"");
		code_v2_4("var a = [] push(a, a) return jsonEncode(a)").equals("\"[null]\"");

		/**
		 * Méthodes
		 */
	}

	@Test
	public void testArray_count() throws Exception {
		section("Array.count()");
		code_v1_4("return count([1, 2, 3, 4, 5]);").equals("5");
		code_v1_3("count([ 1 : 2, 3 : 4])").error(Error.NONE);
		code_v4("count([ 1 : 2, 3 : 4])").warning(Error.WRONG_ARGUMENT_TYPE);
		code_strict_v4("count([ 1 : 2, 3 : 4])").error(Error.WRONG_ARGUMENT_TYPE);
		code_v1_3("count(12)").error(Error.NONE);
		code_v4("count(12)").warning(Error.WRONG_ARGUMENT_TYPE);
		code_strict_v1_4("count(12)").error(Error.WRONG_ARGUMENT_TYPE);
		code_v4_("return clone(<>) as Array").error(Error.IMPOSSIBLE_CAST);
		code_v4_("return clone(<>) as Map").error(Error.IMPOSSIBLE_CAST);
		code_v1_3("count('hello')").error(Error.NONE);
		code_v4("count('hello')").warning(Error.WRONG_ARGUMENT_TYPE);
		code_strict_v1_4("count('hello')").error(Error.WRONG_ARGUMENT_TYPE);
		code_v1_4("return count(unknown('hello'))").error(Error.NONE);
		code_v1_4("return count(unknown([1, 2, 3]))").equals("3");
	}

	@Test
	public void testArray_get() throws Exception {
		section("Array.get");
		code_v1_3("var a = [1, 2, 3, 4, 5] return arrayGet(a, 0)").error(Error.FUNCTION_NOT_AVAILABLE);
		code_v4("var a = [1, 2, 3, 4, 5] return arrayGet(a, 0)").equals("1");
		code_v4("var a = [1, 2, 3, 4, 5] return arrayGet(a, 8)").equals("null");
		code_v4("var a = [1, 2, 3, 4, 5] return arrayGet(a, 8, 'default')").equals("\"default\"");
	}

	@Test
	public void testArray_push() throws Exception {
		section("Array.push()");
		code_v1_4("var a = [] push(a, 12) return a;").equals("[12]");
		code_v1_4("var a = [] push(a, 1) push(a, 2) push(a, 3) return a;").equals("[1, 2, 3]");
		code_v1_4("var a = [1, 2, 3] push(a, 4) return a;").equals("[1, 2, 3, 4]");
		code_v1_4("var a = [1, 2, 3] push(a, 'hello') return a;").equals("[1, 2, 3, \"hello\"]");
		code_v1_4("return push([], 'hello');").equals("null");
		code_v1_4("var a = [[]] push(a[0], 'hello') return a;").equals("[[\"hello\"]]");
		code_v1_4("var a = [[]] push(a, [1, 2, 3]) return a;").equals("[[], [1, 2, 3]]");
		code_v1_4("var a = [1, [1, 2]] push(a[1], 3) return a;").equals("[1, [1, 2, 3]]");
		code_v1_4("var a = [1, [1, 2]] push(a[1], 3) return a[1];").equals("[1, 2, 3]");
		code_v1_4("var a = [1, ['a', 'b']] push(a[1], 'c') return a[1];").equals("[\"a\", \"b\", \"c\"]");
		code_v1_4("var a = [[], ['a']] push(a[1], 'b') return a;").equals("[[], [\"a\", \"b\"]]");
		code_v1_4("return function() { var a = []; for (var i = 0; i < 100000; ++i) { push(a, i); } return a[91212]; }();").equals("91212");
		code_v1_4("return function() { var a = ['a','b','c','d']; push(a, 'b'); return a }();").equals("[\"a\", \"b\", \"c\", \"d\", \"b\"]");
	}

	@Test
	public void testArray_pushAll() throws Exception {
		section("Array.pushAll()");
		code_v1_4("var a = [] pushAll(a, [1, 2, 3]) return a;").equals("[1, 2, 3]");
		code_v1_4("var a = [1, 2, 3] pushAll(a, [4, 5, 6]) return a;").equals("[1, 2, 3, 4, 5, 6]");
		code_v1_4("var a = [] var b = [1, 2, 3] pushAll(a, b) return a;").equals("[1, 2, 3]");
		code_v1_4("var a = [1, 2, 3] var b = [4, 5, 6] pushAll(a, b) return a;").equals("[1, 2, 3, 4, 5, 6]");
		code_v1_4("var a = [[], ['a']] pushAll(a[1], ['b', 'c']) return a;").equals("[[], [\"a\", \"b\", \"c\"]]");
		code_v1_4("return function() { var a = [1, 2, 3]; pushAll(a, [5, 6, 7]); return a; }();").equals("[1, 2, 3, 5, 6, 7]");
	}

	@Test
	public void testArray_filter_v1_0() throws Exception {
		section("Array.filter() v1.0");
		code_v1("return arrayFilter([1, 2, 3, 4, 5, 6, 7, 8, 9], function(e) { return e > 5; });").equals("[5 : 6, 6 : 7, 7 : 8, 8 : 9]");
		code_v1("return arrayFilter([4, 5, 6, 'test', 8, 9], function(e) { return e == 'test'; });").equals("[3 : \"test\"]");
		code_v1("return arrayFilter(['a', 'b', 'c', 'd'], function(k, v) { return k == 3; });").equals("[3 : \"d\"]");
		code_v1("return function() { var t = ['a', 'b', 'c', 'd']; arrayFilter(t, function(k, @v) { v = 4; return k == 3; }); return t; }();").equals("[4, 4, 4, 4]");
		code_v1("return arrayFilter(['a', 'b', 'c', 'd'], function(k, @v) { v = 4; return k == 3; });").equals("[3 : 4]");
	}

	@Test
	public void testArray_filter_v1_1() throws Exception {
		section("Array.filter() v1.1");
		code_v2_4("return arrayFilter([1, 2, 3, 4, 5, 6, 7, 8, 9], function(e) { return e > 5; });").equals("[6, 7, 8, 9]");
		code_v2_4("return arrayFilter([4, 5, 6, 'test', 8, 9], function(e) { return e == 'test'; });").equals("[\"test\"]");
		code_v2_3("return arrayFilter(['a', 'b', 'c', 'd'], function(k, v) { return k == 3; });").equals("[\"d\"]");
		code_v4("return arrayFilter(['a', 'b', 'c', 'd'], function(v, k) { return k == 3; });").equals("[\"d\"]");
	}

	@Test
	public void testArray_flatten() throws Exception {
		section("Array.flatten()");
		code_v1_4("return arrayFlatten([6, 7, [8, 9]], 99)").equals("[6, 7, 8, 9]");
		code_v1_4("return arrayFlatten([6, [[7]], [8, 9]], 2)").equals("[6, 7, 8, 9]");
		code_v1_4("return arrayFlatten([6, [[7]], [8, 9]])").equals("[6, [7], 8, 9]");
		code_v1("var a = [] push(a, a) return arrayFlatten(a)").equals("[]");
		// Le niveau d'affichage est pas super important, tant que ça casse pas
		code_v2_3("var a = [] push(a, a) return arrayFlatten(a)").equals("[[<...>]]");
		code_v4("var a = [] push(a, a) return arrayFlatten(a)").equals("[[<...>]]");
	}

	@Test
	public void testArray_sort() throws Exception {
		section("Array.sort");
		code("return SORT_ASC").equals("0");
		code("return SORT_DESC").equals("1");
		code_v1("return function() { var t = [null, null, 4, 8, 9]; sort(t); return t; }();").equals("[4, 8, 9, null, null]");
		code_v2_4("return function() { var t = [null, null, 4, 8, 9]; sort(t); return t; }();").equals("[null, null, 4, 8, 9]");
		code_v1("return function() { var t = [4, null, 4, null, 4]; sort(t); return t; }();").equals("[4, 4, 4, null, null]");
		code_v2_4("return function() { var t = [4, null, 4, null, 4]; sort(t); return t; }();").equals("[null, null, 4, 4, 4]");
		code_v1("return function() { var t = [4, null, 5, null, 8]; sort(t, SORT_DESC); return t; }();").equals("[null, null, 8, 5, 4]");
		code_v2_4("return function() { var t = [4, null, 5, null, 8]; sort(t, SORT_DESC); return t; }();").equals("[8, 5, 4, null, null]");
	}

	@Test
	public void testArray_and_references() throws Exception {
		section("Array and references");
		code_v1("var t = [@3, @4, @5]; return t;").equals("[3, 4, 5]");
		code_v1("var t = [3, 4, 5]; var a = 12; t[1] = @a return t;").equals("[3, 12, 5]");
		code_v1("var t = [3, 4, 5]; var a = @t[1] a++ return t;").equals("[3, 4, 5]");
		code_v1("var t = [3, 4, 5]; var a = null a = @t[1] a++ return t;").equals("[3, 4, 5]");
		code_v1("var t = [3, 4, 5]; t[3] = [1, 2, 3, 4]; var r = @t[3]; r[4] = 'coucou'; return t;").equals("[3, 4, 5, [1, 2, 3, 4, \"coucou\"]]");
	}

	@Test
	public void testArray_map() throws Exception {
		section("Array.map()");
		code_v1_4("return arrayMap([1, 2, 3], function(v) { var r = [] return r })").equals("[[], [], []]");
		code_v1_4("return arrayMap([1, 2, 3], function(v) { var r = [1, 2, 3] return r })").equals("[[1, 2, 3], [1, 2, 3], [1, 2, 3]]");
		code_v1_4("var x = arrayMap([1, 2, 3], function(v) { var r = [1, 2, 3] return r }) push(x[0], 4) return x").equals("[[1, 2, 3, 4], [1, 2, 3], [1, 2, 3]]");
		code_v1_4("var r = [] var a = arrayMap([1, 2, 3], function(v) { return r }) push(r, 1) return a").equals("[[1], <...>, <...>]");
		code_v2_4("class A { name part constructor(name, part) { this.name = name this.part = part } } var list = [new A('foo', true), new A('bar', false), new A('baz', true)] return arrayMap(list, function(a) { return a.name })").equals("[\"foo\", \"bar\", \"baz\"]");
		code_v1_4("return arrayMap([1, 2, 3, 4], (v, k) => { return 12 })").equals("[12, 12, 12, 12]");
		code_v1_3("return arrayMap([1, 2, 3, 4], (v, k) => { return k + ';' + v })").equals("[\"1;0\", \"2;1\", \"3;2\", \"4;3\"]");
		code_v4("return arrayMap([1, 2, 3, 4], (v, k) => { return k + ';' + v })").equals("[\"0;1\", \"1;2\", \"2;3\", \"3;4\"]");
	}

	@Test
	public void testArray_map_v1_0() throws Exception {
		section("Array.map() v1.0");
		code_v1("return arrayMap([1, 2, 3, 4, 5], function(e) { return e * 2; });").equals("[2, 4, 6, 8, 10]");
		code_v1("return arrayMap([4, 9, 16], sqrt);").equals("[2, 3, 4]");
	}

	@Test
	public void testArray_map_v1_1() throws Exception {
		section("Array.map() v1.1");
		code_v2_4("return arrayMap([1, 2, 3, 4, 5], function(e) { return e * 2; });").equals("[2, 4, 6, 8, 10]");
		code_v2_4("return arrayMap([4, 9, 16], sqrt);").equals("[2.0, 3.0, 4.0]");
	}

	@Test
	public void testArray_foldLeft() throws Exception {
		section("Array.foldLeft()");
		code_v1_4("return arrayFoldLeft([6, 7, 8, 9], function(a, b) { return a + b; }, 0)").equals("30");
		code_v1_4("return arrayFoldLeft([1,0,1,2,5,7,9], function(a,b){return a+','+b;},'')").equals("\",1,0,1,2,5,7,9\"");
	}

	@Test
	public void testArray_foldRight() throws Exception {
		section("Array.foldRight()");
		code_v1_4("return arrayFoldRight([6,7,8,9], function(a,b){return a+b;},0)").equals("30");
		code_v1_4("return arrayFoldRight([1,0,1,2,5,7,9], function(a,b){return a+','+b;},'')").equals("\"1,0,1,2,5,7,9,\"");
	}

	@Test
	public void testArray_partition() throws Exception {
		section("Array.partition()");
		code_v1_3("return arrayPartition([6,7,8,9], function(a) { return a & 1 })").equals("[[1 : 7, 3 : 9], [0 : 6, 2 : 8]]");
		code_v4("return arrayPartition([6,7,8,9], function(a) { return a & 1 })").equals("[[7, 9], [6, 8]]");
		code_v1_3("return arrayPartition([6,7,8,9], function(k, v) { return k })").equals("[[1 : 7, 2 : 8, 3 : 9], [6]]");
		code_v4("return arrayPartition([6,7,8,9], function(v, k) { return k })").equals("[[7, 8, 9], [6]]");
		code_v1_3("return arrayPartition([4,3,2,1], function(k, v) { return k < v;})").equals("[[4, 3], [2 : 2, 3 : 1]]");
		code_v4("return arrayPartition([4,3,2,1], function(v, k) { return k < v;})").equals("[[4, 3], [2, 1]]");
		code_v1("return function(){var t=[1,2,3]; arrayPartition(t, function(@v){ v=3; }); return t;}()").equals("[3, 3, 3]");
		code_v1("return function(){var t=[1,2,3]; arrayPartition(t, function(k, @v){ v=3; }); return t;}()").equals("[3, 3, 3]");
		code_v1("return arrayPartition([4,3,2,1], function(k,@v){ v=3; return k<v;})").equals("[[3, 3, 3], [3 : 3]]");
		code_v2_3("class A { name part constructor(name, part) { this.name = name this.part = part } } var list = [new A('foo', true), new A('bar', false), new A('baz', true)] return arrayPartition(list, function(a) { return a.part })").equals("[[0 : A {name: \"foo\", part: true}, 2 : A {name: \"baz\", part: true}], [1 : A {name: \"bar\", part: false}]]");
		code_v4("class A { name part constructor(name, part) { this.name = name this.part = part } } var list = [new A('foo', true), new A('bar', false), new A('baz', true)] return arrayPartition(list, function(a) { return a.part })").equals("[[A {name: \"foo\", part: true}, A {name: \"baz\", part: true}], [A {name: \"bar\", part: false}]]");
	}

	@Test
	public void testArray_concat() throws Exception {
		section("Array.concat()");
		code("return [0] + [1, 2]").equals("[0, 1, 2]");
		code("return function() { var a = [0, 1]; a += [3]; return a }()").equals("[0, 1, 3]");
		code_v1_4("return arrayConcat([0], [1, 2])").equals("[0, 1, 2]");
	}

	@Test
	public void testArray_iter() throws Exception {
		section("Array.iter()");
		code_v1_4("var t = [1,2,3,4]; arrayIter(t, function(v) { v = 2; }); return t;").equals("[1, 2, 3, 4]");
		code_v1("var t = [1,2,3,4]; arrayIter(t, function(@v) { v = 2; }); return t;").equals("[2, 2, 2, 2]");
		code_v1("var t = [1,2,3,4]; arrayIter(t, function(k, @v){ v = k; }); return t;").equals("[0, 1, 2, 3]");
		code_v1_3("var t = [1, 2, 3, 4]; arrayIter(t, function(k, v) { v = k; }); return t;").equals("[1, 2, 3, 4]");
		code_v4("var t = [1, 2, 3, 4]; arrayIter(t, function(v, k) { v = k; }); return t;").equals("[1, 2, 3, 4]");
		code_v2_4("class A { name part constructor(name, part) { this.name = name this.part = part } } var list = [new A('foo', true), new A('bar', false), new A('baz', true)] var r = [] arrayIter(list, function(a) { push(r, a.name) }) return r").equals("[\"foo\", \"bar\", \"baz\"]");
	}

	@Test
	public void testArray_sort_2() throws Exception {
		section("Array.sort()");
		code_v1_4("var t = [0, 1, 2]; return arraySort(t,function(e, f){return (e>f)?(-1):(e<f)?1:0;})").equals("[2, 1, 0]");
		code_v1_3("var t = ['test', 't']; return arraySort(t,function(k1, v1, k2, v2){return (k1>k2)?(-1):(k1<k2)?1:0;})").equals("[\"t\", \"test\"]");
		code_v1_3("var t = [0, 1, 2]; t = arraySort(t, function(e, f){return (e>f)?(-1):(e<f)?1:0;}); return t;").equals("[2, 1, 0]");
		// captured parameter + arraySort assignment
		code_v2_3("function f(t) { var g = function() { return t; }; t = arraySort(t, function(c1, c2) { return c1 - c2; }); return t; } return f([3, 1, 2]);").equals("[1, 2, 3]");
		// V2+ reference parameter + arraySort (reference param is Box in Java)
		code_v2("function f(@t, toCell) { t =@ arraySort(t, @function(@c1, @c2) { return c1 - c2; }); return t; } return f([3, 1, 2], 0);").equals("[1, 2, 3]");
		code_v2_3("function f(t) { t = arraySort(t, function(c1, c2) { return c1 - c2; }); var g = function() { return t; }; return t; } return f([3, 1, 2]);").equals("[1, 2, 3]");
		code_v2_3("function f(t) { t = arraySort(t, function(c1, c2) { var x = t; return c1 - c2; }); return t; } return f([3, 1, 2]);").equals("[1, 2, 3]");
		// explicitly typed Array parameter
		code_v3("function f(Array t) { t = arraySort(t, function(c1, c2) { var x = t; return c1 - c2; }); return t; } return f([3, 1, 2]);").debug().equals("[1, 2, 3]");
		// class static method with captured Array parameter + arraySort
		code_v3("class C { public static Array execute(Array t) { var f = function() { return t; }; t = arraySort(t, function(a, b) { return a - b; }); return t; } } return C.execute([3, 1, 2]);").debug().equals("[1, 2, 3]");
		// class static method: local array captured, then reassigned with arraySort
		code_v3("class C { public static Array execute(Array items, integer factor) { var arr = items; var f = function() { return factor; }; arr = arraySort(arr, function(a, b) { return (a - b) * factor; }); return arr; } } return C.execute([3, 1, 2], 1);").debug().equals("[1, 2, 3]");
	}

	@Test
	public void testArray_typedParameter_variableArgument() throws Exception {
		// passing a variable (typed or var) to an explicitly typed Array
		// parameter must not break Java compilation, in every version.
		section("typed Array parameter, variable argument");
		code_v1_4("function doSomeThing(Array someData) { return count(someData); } return doSomeThing([5, 45]);").equals("2");
		code_v1_4("function doSomeThing(Array someData) { return count(someData); } Array test = [5, 45]; return doSomeThing(test);").equals("2");
		code_v1_4("function doSomeThing(Array someData) { return count(someData); } var testbis = [5, 45]; return doSomeThing(testbis);").equals("2");
	}

	@Test
	public void testArray_typedParameter_indexedAccess() throws Exception {
		// indexing a typed Array parameter (`someData[i]`) in the body must
		// not break Java compilation. In V1 the parameter was boxed with a raw
		// `new Box(...)`, so `u_someData.get()` was typed Object and `.get(i)`
		// (array access) could not resolve (`cannot find symbol method get(long)`).
		section("typed Array parameter, indexed access in body");
		code("function doSomeThing(Array someData) { return someData[2]; } return doSomeThing([5, 45, \"poire\", \"pomme\"]);").equals("\"poire\"");
		code("function doSomeThing(Array someData) { return @someData[2]; } return doSomeThing([5, 45, \"poire\", \"pomme\"]);").equals("\"poire\"");
		// Cas exact rapporté : V1, strict, opérateur @ sur paramètre `Array`.
		code_strict("function doSomeThing(Array someData) { return @someData[2]; } return doSomeThing([5, 45, \"poire\", \"pomme\"]);").equals("\"poire\"");
	}

	@Test
	public void testArray_remove() throws Exception {
		section("Array.remove()");
		code_v1_4("var r = ['a','b','c','d','e']; return remove(r, 1);").equals("\"b\"");
		code_v1_4("var r = ['a','b','c','d','e']; return remove(r, 55);").equals("null");
		code_v1_4("var r = ['a','b','c','d','e']; remove(r, 1); return r;").equals("[\"a\", \"c\", \"d\", \"e\"]");
	}

	@Test
	public void testArray_removeAll() throws Exception {
		section("Array.removeAll()");
		code_v4("var r = ['a','b','c','a','a']; arrayRemoveAll(r, 'a'); return r").equals("[\"b\", \"c\"]");
		code_v4("var r = ['a','b','c','d','e']; arrayRemoveAll(r, 'c'); return r").equals("[\"a\", \"b\", \"d\", \"e\"]");
		code_v4("var r = ['a','b','c','d','e']; arrayRemoveAll(r, 1); return r;").equals("[\"a\", \"b\", \"c\", \"d\", \"e\"]");
	}

	@Test
	public void testArray_count_2() throws Exception {
		section("Array.count()");
		code_v1_4("return count(['a','b','c','d','e'])").equals("5");
	}

	@Test
	public void testArray_join() throws Exception {
		section("Array.join()");
		code_v1_4("return join(['a','b','c','d','e'],'_')").equals("\"a_b_c_d_e\"");
		code_v1_4("return join(['a','b','c','d','e'],'_-')").equals("\"a_-b_-c_-d_-e\"");
	}

	@Test
	public void testArray_insert() throws Exception {
		section("Array.insert()");
		code_v1_4("var a = ['a','b','c','d']; insert(a, 'b', 1); return a;").equals("[\"a\", \"b\", \"b\", \"c\", \"d\"]");
	}

	@Test
	public void testArray_unshift() throws Exception {
		section("Array.unshift()");
		code_v1_4("var a = ['a','b','c','d']; unshift(a, 'b'); return a;").equals("[\"b\", \"a\", \"b\", \"c\", \"d\"]");
	}

	@Test
	public void testArray_shift() throws Exception {
		section("Array.shift()");
		code_v1_4("var a = [] return shift(a)").equals("null");
		code_v1_4("var a = [] shift(a) return a;").equals("[]");
		code_v1_4("var a = ['a','b','c','d']; shift(a); return a;").equals("[\"b\", \"c\", \"d\"]");
	}

	@Test
	public void testArray_pop() throws Exception {
		section("Array.pop()");
		code_v1_4("var a = [] return pop(a)").equals("null");
		code_v1_4("var a = [] pop(a) return a;").equals("[]");
		code_v1_4("var a = ['a','b','c','d']; pop(a); return a;").equals("[\"a\", \"b\", \"c\"]");
	}

	@Test
	public void testArray_removeElement() throws Exception {
		section("Array.removeElement()");
		code_v1_3("var a = ['a', 'b', 'c', 'd']; removeElement(a, 'c'); return a").equals("[0 : \"a\", 1 : \"b\", 3 : \"d\"]");
		code_v4("var a = ['a', 'b', 'c', 'd']; removeElement(a, 'c'); return a").equals("[\"a\", \"b\", \"d\"]");
	}

	@Test
	public void testArray_sort_3() throws Exception {
		section("Array.sort()");
		code_v1_4("var a = [8,6,2,3,7,1,0]; sort(a); return a").equals("[0, 1, 2, 3, 6, 7, 8]");
		code_v1_4("var a = [8,6,2,3,7,1,0]; sort(a, SORT_ASC); return a").equals("[0, 1, 2, 3, 6, 7, 8]");
		code_v1_4("var a = [8,6,2,3,7,1,0]; sort(a, SORT_DESC); return a").equals("[8, 7, 6, 3, 2, 1, 0]");
		code_v1("var a = [0, 1, 1, 1, 2, 2, 2, 2, 2, null, 3, 3, 3, 3, 3, 3, 3, 3, 3, null, 4, 4, 4, null, 4, 4, 4, 4, 4, 4, 4, 4, 4, 5, 5, 5, null, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, null, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6] sort(a) return a").equals("[0, 1, 1, 1, 2, 2, 2, 2, 2, 3, 3, 3, 3, 3, 3, 3, 3, 3, 4, 4, 4, 4, 4, 4, 4, 4, 4, 4, 4, 4, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, null, null, null, null, null]");
		code_v2_4("var a = [0, 1, 1, 1, 2, 2, 2, 2, 2, null, 3, 3, 3, 3, 3, 3, 3, 3, 3, null, 4, 4, 4, null, 4, 4, 4, 4, 4, 4, 4, 4, 4, 5, 5, 5, null, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, null, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6] sort(a) return a").equals("[null, null, null, null, null, 0, 1, 1, 1, 2, 2, 2, 2, 2, 3, 3, 3, 3, 3, 3, 3, 3, 3, 4, 4, 4, 4, 4, 4, 4, 4, 4, 4, 4, 4, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6]");
	}

	@Test
	public void testArray_search() throws Exception {
		section("Array.search()");
		code_v1_4("var a = ['a','b','c','d'] return search(a, 'c')").equals("2");
		code_v1_3("var a = ['a','b','c','d'] return search(a, 'c', 4)").equals("null");
		code_v4("var a = ['a','b','c','d'] return search(a, 'c', 4)").equals("-1");
		code_v1_4("var a = ['a','b','c','d'] return search(a, 'c', -4)").equals("2");
	}

	@Test
	public void testArray_inArray() throws Exception {
		section("Array.inArray()");
		code_v1_4("var a = ['a','b','c','d']; return inArray(a,'c')").equals("true");
	}

	@Test
	public void testArray_reverse() throws Exception {
		section("Array.reverse()");
		code_v1_4("var a = ['a','b','c','d']; reverse(a); return a").equals("[\"d\", \"c\", \"b\", \"a\"]");
	}

	@Test
	public void testArray_arrayMin() throws Exception {
		section("Array.arrayMin()");
		code_v1_4("return arrayMin([])").equals("null");
		code_v1_4("return arrayMin([8, 4, 3, -1, 8, 44])").equals("-1");
		code_v1_4("return arrayMin([1, 2, 3, 4, 5, null])").equals("null");
		code_v1_4("var a = arrayMin([1, 2, 3, 4, 5, null]) return a").equals("null");
		code_v1_4("return arrayMin([1, 2, 3, 4, 5, null])").equals("null");
		code_v1_4("return arrayMin([1, 2, 3, null, 4, 5])").equals("null");
		code_v1_4("return arrayMin([1, null, 5, 3, null, 2])").equals("null");
		code_v1_4("return arrayMin([null, 3, 4, 5, null, 1])").equals("null");
	}

	@Test
	public void testArray_arrayMax() throws Exception {
		section("Array.arrayMax()");
		code_v1_4("return arrayMax([])").equals("null");
		code_v1_4("return arrayMax([8, 4, 3, -1, 8, 44])").equals("44");
		code_v1_4("return arrayMax([1, 2, 3, 4, 5, null])").equals("5");
		code_v1_4("return arrayMax([1, 2, 3, null, 4, 5])").equals("5");
		code_v1_4("return arrayMax([1, null, 5, 3, null, 2])").equals("5");
		code_v1_4("return arrayMax([null, 3, 4, 5, null, 1])").equals("5");
		code_v1_4("var a = arrayMax([1, 2, 3, 4, 5, null]) return a").equals("5");
	}

	@Test
	public void testArray_sum() throws Exception {
		section("Array.sum()");
		code_v1("return sum([1,5,7])").equals("13");
		code_v2_4("return sum([1,5,7])").equals("13.0");
		code_v1("return sum([])").equals("0");
		code_v2_4("return sum([])").equals("0.0");
	}

	@Test
	public void testArray_average() throws Exception {
		section("Array.average()");
		code_v1("return average([2, 4, 6])").equals("4");
		code_v2_4("return average([2, 4, 6])").equals("4.0");
		code_v1("return average([])").equals("0");
		code_v2_4("return average([])").equals("0.0");
	}

	@Test
	public void testArray_fill() throws Exception {
		section("Array.fill()");
		code_v1_4("var a = [1,2,3]; fill(a, 'a'); return a").equals("[\"a\", \"a\", \"a\"]");
		code_v1_4("var a = [1,2,3]; fill(a, 'a', 2); return a").equals("[\"a\", \"a\", 3]");
		code_v1_4("var a = []; fill(a, 'a', 2); return a").equals("[\"a\", \"a\"]");
		// Une taille hors des int ne passe plus par un cast négatif qui fausse le compteur de RAM
		code_v4("var a = []; fill(a, 0, 2147483648)").error(Error.OUT_OF_MEMORY);
		code_v4("var a = []; fill(a, 0, 3000000000); var b = []; fill(b, 0, 15000000)").error(Error.OUT_OF_MEMORY);
		code_v5_("var a = []; a.fill(0, 3000000000); var b = []; b.fill(0, 15000000)").error(Error.OUT_OF_MEMORY);
	}

	@Test
	public void testArray_newSize() throws Exception {
		section("new Array(n, value)");
		code_v5_("return new Array(3)").equals("[null, null, null]");
		code_v5_("return new Array(3, true)").equals("[true, true, true]");
		code_v5_("return new Array(2, 1.5)").equals("[1.5, 1.5]");
		code_v5_("return new Array(2, 'a')").equals("[\"a\", \"a\"]");
		code_v5_("return new Array(0, 1)").equals("[]");
		code_v5_("return new Array(-2, 1)").equals("[]");
		code_v5_("var a = new Array(3, 0) a[1] = 5 a.push(2) return a").equals("[0, 5, 0, 2]");
		code_v5_("var a = new Array(2, 0) a[0] = 1.5 return a").equals("[1.5, 0]");
		// La même valeur dans chaque case, comme fill
		code_v5_("var a = new Array(2, [1]) a[0].push(2) return a").equals("[[1, 2], <...>]");
		code_strict_v5_("Array<integer> a = new Array(3, 0) a[2] = 4 return a").equals("[0, 0, 4]");
		code_strict_v5_("Array<boolean> a = new Array(4, true) a[1] = false return a.count()").equals("4");
		code_strict_v5_("Array<real> a = new Array(2, 0.5) return a[0] + a[1]").equals("1.0");
		code_strict_v5_("Array<string> a = new Array(2, 0)").error(Error.ASSIGNMENT_INCOMPATIBLE_TYPE);
		// Écrit pour un tableau typé : la valeur convertie ou contrôlée comme dans un littéral
		code_strict_v5_("Array<real> a = new Array(2, 1) return a").equals("[1.0, 1.0]");
		code_strict_v5_("Array<real> a = new Array(2, 1) return a.map((real x) => x / 2)").equals("[0.5, 0.5]");
		code_v5_("Array<real> a = new Array(2, 1) return a").equals("[1.0, 1.0]");
		code_strict_v5_("function f(Array<real> a) => real { return a[0] } return f(new Array(1, 3))").equals("3.0");
		code_strict_v5_("integer | null x = null Array<integer> a = new Array(2, x) return a").error(Error.IMPOSSIBLE_CAST);
		code_v5_("return new Array(null)").error(Error.IMPOSSIBLE_CAST);
		code_v5_("var C = Array return new C(3, 0)").equals("[0, 0, 0]");
		code_v5_("var C = Array return new C(2)").equals("[null, null]");
		code_v3_4("var C = Array return new C(3, 0)").equals("[]");
		code_strict_v5_("return new Array('x', 0)").error(Error.WRONG_ARGUMENT_TYPE);
		code_strict_v5_("real n = 2.7 return new Array(n, 0)").warning(Error.DANGEROUS_CONVERSION);
		code_v5_("var n = 2.7 return new Array(n, 0)").equals("[0, 0]");
		// n opérations, comme fill
		code_v5_("return new Array(10, 0)").ops(10);
		code_v5_("return new Array(20, 0)").ops(20);
		code_v5_("var a = [] a.fill(0, 20)").ops(21);
		code_v5_("return new Array(3000000000, 0)").error(Error.OUT_OF_MEMORY);
		code_v5_("var a = new Array(15000000, 0) var b = new Array(15000000, 0)").error(Error.OUT_OF_MEMORY);
		code_v3_4("return new Array(3)").error(Error.UNKNOWN_CONSTRUCTOR);
		code_v5_("return new Array(1, 2, 3)").error(Error.UNKNOWN_CONSTRUCTOR);
	}

	@Test
	public void testArray_isEmpty() throws Exception {
		section("Array.isEmpty()");
		code_v1_4("return isEmpty([2,4,6])").equals("false");
		code_v1_4("return isEmpty([])").equals("true");
	}

	@Test
	public void testArray_subArray_Divide_arraySlice() throws Exception {
		section("Array.subArray() / arraySlice()");
		code_v1_3("return subArray([1,2,3,4,5,6,7,8], 1, 3)").equals("[2, 3, 4]");
		code_v4("return arraySlice([1,2,3,4,5,6,7,8], 1, 3)").equals("[2, 3]");
		code_v1_3("return subArray([1,2,3,4,5,6,7,8], 3, 3)").equals("[4]");
		code_v4("return arraySlice([1,2,3,4,5,6,7,8], 3, 3)").equals("[]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], 0, 0)").equals("[]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], 0, 1)").equals("[1]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], 0, 2)").equals("[1, 2]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], 3, 6)").equals("[4, 5, 6]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], 0, null)").equals("[1, 2, 3, 4, 5, 6, 7, 8]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], 0, null, 1)").equals("[1, 2, 3, 4, 5, 6, 7, 8]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], 0, null, 2)").equals("[1, 3, 5, 7]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], 1, null, 2)").equals("[2, 4, 6, 8]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], 4, null, 1)").equals("[5, 6, 7, 8]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], 1, null)").equals("[2, 3, 4, 5, 6, 7, 8]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], 4, null)").equals("[5, 6, 7, 8]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], 50, null)").equals("[]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], -4, null)").equals("[5, 6, 7, 8]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], -5, -1)").equals("[4, 5, 6, 7]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], null, 0)").equals("[]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], null, 1)").equals("[1]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], null, 5)").equals("[1, 2, 3, 4, 5]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], null, 50)").equals("[1, 2, 3, 4, 5, 6, 7, 8]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], null, -50)").equals("[]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], 6, 2)").equals("[]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], null, 5)").equals("[1, 2, 3, 4, 5]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], null, 5, 2)").equals("[1, 3, 5]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], null, -2)").equals("[1, 2, 3, 4, 5, 6]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], 1, -1, 1)").equals("[2, 3, 4, 5, 6, 7]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], -1, 1, -1)").equals("[8, 7, 6, 5, 4, 3]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], 4, 0, -1)").equals("[5, 4, 3, 2]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], 4, null, -1)").equals("[5, 4, 3, 2, 1]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], null)").equals("[1, 2, 3, 4, 5, 6, 7, 8]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], null, null)").equals("[1, 2, 3, 4, 5, 6, 7, 8]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], null, null, 2)").equals("[1, 3, 5, 7]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], null, null, 3)").equals("[1, 4, 7]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], null, null, 5)").equals("[1, 6]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], null, null, 5)").equals("[1, 6]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], null, null, 50)").equals("[1]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], 50, null, -1)").equals("[8, 7, 6, 5, 4, 3, 2, 1]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], 50, -50, -1)").equals("[8, 7, 6, 5, 4, 3, 2, 1]");
		code_v4("return arraySlice([1, 2, 3, 4, 5, 6, 7, 8], null, null, -1)").equals("[8, 7, 6, 5, 4, 3, 2, 1]");
	}

	@Test
	public void testArray_assocReverse() throws Exception {
		section("Array.assocReverse()");
		code_v1_3("var a = [1, 2, 3]; assocReverse(a); return a;").equals("[2 : 3, 1 : 2, 0 : 1]");
	}

	@Test
	public void testArray_some() throws Exception {
		section("Array.some");
		code_v4("var a = [1, 2, 3, 4, 5, 6] return arraySome(a, function(v, k) { return v == 6 })").equals("true");
		code_v4("var a = [1, 2, 3, 4, 5, 6] return arraySome(a, function(v, k) { return v == 10 })").equals("false");
		code_v4("var a = [1, 2, 3, 4, 5, 6] return arraySome(a, function(v, k) { return k == 5 })").equals("true");
		code_v4("var a = [1, 2, 3, 4, 5, 6] return arraySome(a, function(v, k) { return k == 10 })").equals("false");
		code_v4("var a = [1, 2, 3, 4, 5, 6] return arraySome(a, function(v, k) { return v * k == 30 })").equals("true");
		code_v4("var a = [1, 2, 3, 4, 5, 6] return arraySome(a, function(v, k) { return v * k == 77 })").equals("false");
	}

	@Test
	public void testArray_find() throws Exception {
		section("Array.find");
		code_v4("return arrayFind([1, 2, 3, 4, 5], function(v) { return v > 3 })").equals("4");
		code_v4("return arrayFind([1, 2, 3, 4, 5], function(v) { return v > 10 })").equals("null");
		code_v4("return arrayFind(['a', 'b', 'c'], function(v, k) { return k == 2 })").equals("\"c\"");
		code_v4("return arrayFind([10, 20, 30], function(v) { return v == 20 })").equals("20");
		code_v4("return arrayFind([], function(v) { return v == 1 })").equals("null");
		code_v4("return arrayFind([1, 2, 3, 4, 5], x -> x % 2 == 0)").equals("2");
	}

	@Test
	public void testArray_every() throws Exception {
		section("Array.every");
		code_v4("var a = [1, 2, 3, 4, 5, 6] return arrayEvery(a, function(v, k) { return v >= 1 })").equals("true");
		code_v4("var a = [1, 2, 3, 4, 5, 6] return arrayEvery(a, function(v, k) { return v > 3 })").equals("false");
		code_v4("var a = [1, 2, 3, 4, 5, 6] return arrayEvery(a, function(v, k) { return k >= 0 })").equals("true");
		code_v4("var a = [1, 2, 3, 4, 5, 6] return arrayEvery(a, function(v, k) { return k > 2 })").equals("false");
		code_v4("var a = [1, 2, 3, 4, 5, 6] return arrayEvery(a, function(v, k) { return v * k == 30 })").equals("false");
		code_v4("var a = [1, 2, 3, 4, 5, 6] return arrayEvery(a, function(v, k) { return v == k + 1 })").equals("true");
	}

	@Test
	public void testArray_random() throws Exception {
		section("Array.random");
		code_v4("var a = [] return count(arrayRandom(a, 3))").equals("0");
		code_v4("var a = [1, 2, 3, 4, 5] return arrayRandom(a, 0)").equals("[]");
		code_v4("var a = [1, 2, 3, 4, 5] return count(arrayRandom(a, 3))").equals("3");
	}

	@Test
	public void testArray_frequencies() throws Exception {
		section("Array.frequencies");
		code_v4("var a = [] return arrayFrequencies(a)").equals("[:]");
		code_v4("var a = [1, 2, 1, 2, 1] return arrayFrequencies(a)").equals("[1 : 3, 2 : 2]");
		code_v4("var a = ['a', 'b', 'c', 'b', 'c'] return arrayFrequencies(a)").equals("[\"a\" : 1, \"b\" : 2, \"c\" : 2]");
	}

	@Test
	public void testArray_chunk() throws Exception {
		section("Array.chunk");
		code_v4("var a = [] return arrayChunk(a, 5)").equals("[]");
		code_v4("var a = [1, 2, 3, 4, 5, 6, 7, 8, 9] return arrayChunk(a, 3)").equals("[[1, 2, 3], [4, 5, 6], [7, 8, 9]]");
		code_v4("var a = [1, 2, 3, 4, 5, 6, 7, 8, 9] return arrayChunk(a, 1)").equals("[[1], [2], [3], [4], [5], [6], [7], [8], [9]]");
		code_v4("var a = [1, 2, 3, 4, 5, 6, 7, 8, 9] return arrayChunk(a, 0)").equals("[[1], [2], [3], [4], [5], [6], [7], [8], [9]]");
		code_v4("var a = [1, 2, 3, 4, 5, 6, 7, 8, 9] return arrayChunk(a, 100)").equals("[[1, 2, 3, 4, 5, 6, 7, 8, 9]]");
		code_v4("var a = ['a', 'b', 'c', 'd', 'e', 'f'] return arrayChunk(a, 4)").equals("[[\"a\", \"b\", \"c\", \"d\"], [\"e\", \"f\"]]");
	}

	@Test
	public void testArray_unique() throws Exception {
		section("Array.unique");
		code_v4("var a = [] return arrayUnique(a)").equals("[]");
		code_v4("var a = [1, 2] return arrayUnique(a)").equals("[1, 2]");
		code_v4("var a = [1, 1, 1, 2, 2, 2] return arrayUnique(a)").equals("[1, 2]");
		code_v4("var a = [1, 2, 3, 4, 5, 6] return arrayUnique(a)").equals("[1, 2, 3, 4, 5, 6]");
		code_v4("var a = [1, 2, 3, 4, 3, 2, 1] return arrayUnique(a)").equals("[1, 2, 3, 4]");
	}

	@Test
	public void testArray_rotate() throws Exception {
		section("Array.rotate");
		code_v4("return arrayRotate([0, 1, 2, 3], 1)").equals("[3, 0, 1, 2]");
		code_v4("return arrayRotate([0, 1, 2, 3], -1)").equals("[1, 2, 3, 0]");
		code_v4("return arrayRotate([0, 1, 2, 3], 0)").equals("[0, 1, 2, 3]");
		code_v4("return arrayRotate([0, 1, 2, 3], 4)").equals("[0, 1, 2, 3]");
		code_v4("return arrayRotate([0, 1, 2, 3], 6)").equals("[2, 3, 0, 1]");
		code_v4("return arrayRotate([0, 1, 2, 3], -5)").equals("[1, 2, 3, 0]");
		code_v4("return arrayRotate([0, 1, 2], 9223372036854775807)").equals("[2, 0, 1]");
		code_v4("return arrayRotate([0, 1, 2], -9223372036854775807 - 1)").equals("[2, 0, 1]");
		code_v4("return arrayRotate([], 3)").equals("[]");
		code_v4("return arrayRotate([], -3)").equals("[]");
		code_v4("return arrayRotate(['a'], -7)").equals("[\"a\"]");
		code_v4("return arrayRotate(['a', [2], <3>], 1)").equals("[<3>, \"a\", [2]]");
		// Un nouveau tableau : l'original ne bouge pas
		code_v4("var a = [1, 2, 3] var b = arrayRotate(a, 1) push(b, 4) return [a, b]").equals("[[1, 2, 3], [3, 1, 2, 4]]");
		code_v4("function f(x, n) { return arrayRotate(x, n) } return f([1, 2, 3], -1)").equals("[2, 3, 1]");
		code_strict_v4("Array<integer> a = [1, 2, 3] integer n = 2 return arrayRotate(a, n)").equals("[2, 3, 1]");
		// 1 + 1 par élément, comme reverse
		code_v4("var a = [1, 2, 3, 4] arrayRotate(a, 1)").ops(14);
		code_v4("var a = [1, 2, 3, 4] reverse(a)").ops(14);
		code_v4("var a = [1, 2, 3, 4, 5, 6, 7, 8] arrayRotate(a, -3)").ops(26);
		code_v4("var a = [] for (var i = 0; i < 100000; ++i) push(a, arrayRotate([1, 2, 3, 4, 5, 6, 7, 8], i))").max_ram(10_000).error(Error.OUT_OF_MEMORY);
		code_v1_3("return arrayRotate([1, 2], 1)").error(Error.FUNCTION_NOT_AVAILABLE);
		// v5 : forme méthode (la forme libre est retirée, comme ses voisines)
		code_v5("return [0, 1, 2, 3].rotate(1)").equals("[3, 0, 1, 2]");
		code_v5("var a = [0, 1, 2, 3] return a.rotate(-5)").equals("[1, 2, 3, 0]");
		code_strict_v5_("Array<integer> a = [1, 2, 3] Array<integer> b = a.rotate(2) return b").equals("[2, 3, 1]");
		code_v5("var a = [1, 2, 3, 4] a.rotate(1)").ops(14); // comme la forme libre
		code_v5("return arrayRotate([1, 2], 1)").error(Error.REMOVED_FUNCTION_REPLACEMENT);
		// Une fonction ou une variable du joueur du même nom reste prioritaire
		code("function arrayRotate(a, n) { return 'mine' } return arrayRotate([1, 2], 1)").equals("\"mine\"");
		code_strict("function arrayRotate(a, n) { return 'mine' } return arrayRotate([1, 2], 1)").equals("\"mine\"");
		code("var arrayRotate = 2 return arrayRotate").equals("2");
	}

	@Test
	public void testArray_types() throws Exception {
		section("Array types");
		code_v3_("Array a = [] return a").equals("[]");
		code_v3_("Array a = new Array() return a").equals("[]");
		code_v4_("Array<integer> array = [1, 2, 3] return array").equals("[1, 2, 3]");
		code_v4_("Array<Array<integer>> array = [[1], [2], [3]] return array").equals("[[1], [2], [3]]");
		code_v4_("Array<Array<Array<integer>>> array = [[[1]], [[2]], [[3]]] return array").equals("[[[1]], [[2]], [[3]]]");
	}

	@Test
	public void testExtends_Array_class() throws Exception {
		section("Extends Array class");
		code_v3_("class A extends Array {}").debug().equals("null");
		code_v3_("class A extends Array {} return new A()").equals("[]");
		code_v3_4("class A extends Array {} var a = new A() push(a, 12) return a").equals("[12]");
	}

	@Test
	public void testArray_arrayToSet() throws Exception {
		section("Array.arrayToSet()");
		code_v4("arrayToSet([])").equals("<>");
		code_v4("arrayToSet([1, 2, 3, 4])").equals("<1, 2, 3, 4>");
		code_v4("arrayToSet(['a', 'b', 'c'])").equals("<\"a\", \"b\", \"c\">");
	}

	@Test
	public void testArray_access_real_to_integer_cast() throws Exception {
		section("Array access real to integer cast");
		// Direct real array access assigned to integer variable
		code_v4_("Array<real> a = [1.0, 2.0, 3.0] integer b = a[1] return b").equals("2");
		code_v4_("Array<real> a = [5.9, 3.1] integer b = a[0] return b").equals("5");
		// Nested array access: Array<Array<real>>[i][j] to integer (the original bug)
		code_v4_("Array<Array<real>> a = [[1.0, 42.0], [3.0, 4.0]] integer b = a[0][1] return b").equals("42");
		code_v4_("Array<Array<real>> a = [[10.0, 20.0]] integer b = a[0][0] + a[0][1] return b").equals("30");
		// With 'as integer' explicit cast
		code_v4_("Array<Array<real>> a = [[1.0, 7.0]] integer b = a[0][1] as integer return b").equals("7");
		// Integer array access assigned to real variable
		code_v4_("Array<integer> a = [10, 20, 30] real b = a[1] return b").equals("20.0");
		// Nested integer array to real
		code_v4_("Array<Array<integer>> a = [[5, 15]] real b = a[0][1] return b").equals("15.0");
	}

	/**
	 * Une écriture composée dans un élément (`t[k] += v`, `t[k]++`, `t[k] ??= v`) passe par
	 * un helper runtime qui renvoie un Object, même typée integer ou boolean. Lue comme
	 * condition, elle était écrite `put_add_eq(…) != 0l` ou telle quelle : COMPILE_JAVA
	 * « bad operand types », et l'IA ne compilait plus du tout.
	 */
	@Test
	public void testArray_element_update_as_condition() throws Exception {
		section("Écriture composée dans un élément, lue comme condition");
		// Le cas de l'erreur prod : un compteur de profilage derrière un drapeau de debug
		var profiling = "global boolean T = true; global Array<integer> P = [0, 0]; global integer K = 1; function f() { integer p = 3; T && (P[K] += 10 - p); return P } return f()";
		code(profiling).equals("[0, 7]");
		code_strict(profiling).equals("[0, 7]");
		code("boolean t = false; Array<integer> a = [0, 2]; t || (a[1] -= 5); return a").equals("[0, -3]");
		code("Array<integer> a = [0, 2]; if (a[1] *= 3) { return a } return null").equals("[0, 6]");
		code("Array<integer> a = [0, 2]; return !(a[0] += 0)").equals("true");
		code("Array<integer> a = [0, 2]; return (a[1] **= 2) ? a : null").equals("[0, 4]");
		code("Array<integer> a = [3]; return (a[0] += 1) xor false").equals("true");
		// Conditions de boucle
		code("Array<integer> a = [3]; var n = 0; while (a[0] -= 1) { n++ } return [a, n]").equals("[[0], 2]");
		code("Array<integer> a = [3]; do { } while (a[0] -= 1); return a").equals("[0]");
		code("Array<integer> a = [3]; for (var i = 0; a[0] -= 1; i++) { } return a").equals("[0]");
		// Map et tableau imbriqué
		code_v4_("Map<integer, integer> m = [1: 2]; boolean t = true; t && (m[1] += 5); return m").equals("[1 : 7]");
		code("Array<Array<integer>> a = [[0, 2]]; boolean t = true; t && (a[0][1] += 5); return a").equals("[[0, 7]]");
		// ++, -- et ??= ne sont typés integer ou boolean qu'en strict
		code_strict("boolean t = true; Array<integer> a = [0, 2]; var r = t && (a[1]++) && (++a[1]) && (a[1]--) && (--a[1]); return [r, a]").equals("[true, [0, 2]]");
		code_strict("Array<integer> a = [0]; if (!(a[0]++)) { return a } return null").equals("[1]");
		code_strict("Array<integer> a = [3]; boolean t = true; t && (a[0] ??= 4); return a").equals("[3]");
		code_strict("Array<boolean> a = [false]; if (a[0] ??= true) { return 1 } return a").equals("[false]");
	}

	/**
	 * La même écriture composée, utilisée comme valeur : opérande d'un opérateur natif, valeur
	 * d'une variable, d'un paramètre, d'un retour ou d'un champ typés, argument d'une native,
	 * sous un `?:`, `??`, `as` ou `!`. L'Object du helper runtime y était écrit tel quel et
	 * javac le refusait. `==` (v4) comparait même deux Long par référence, sans
	 * erreur : vrai jusqu'à 127, faux au-delà.
	 */
	@Test
	public void testArray_element_update_as_value() throws Exception {
		section("Écriture composée dans un élément, utilisée comme valeur");
		var arithmetic = "Array<integer> a = [10, 20]; return [(a[1] += 2) + 1, 1 + (a[1] += 2), (a[1] -= 2) * 2, (a[1] *= 2) % 7, -(a[1] -= 50)]";
		code(arithmetic).equals("[23, 25, 44, 2, 6]");
		code_strict(arithmetic).equals("[23, 25, 44, 2, 6]");
		code("Array<integer> a = [10, 20]; return [(a[1] += 2) > 21, (a[1] += 2) < 21, (a[1] -= 2) >= 22, (a[1]++) <= 22]").equals("[true, false, true, true]");
		code("Array<integer> a = [10, 20]; return [(a[1] += 2) & 3, (a[1] += 2) << 1, (a[1] += 2) \\ 3]").equals("[2, 48, 8]");
		var equality = "Array<integer> a = [998, 998]; return (a[0] += 1) == (a[1] += 1)";
		code(equality).equals("true");
		code_strict(equality).equals("true");
		code("Array<integer> a = [998, 998]; integer x = 999; return [x == (a[1] += 1), (a[0] += 1) == 999]").equals("[true, true]");
		// Variables, paramètres, retours, méthodes et champs typés
		var typed = "Array<integer> a = [10, 20]; integer x = (a[1] += 2); var y = (a[1] ??= 5); integer? z = (a[1] -= 4); return [x, y, z]";
		code(typed).equals("[22, 22, 18]");
		code_strict(typed).equals("[22, 22, 18]");
		code_strict_v2_("Array<real> r = [1.5, 2.5]; real x = (r[1] += 2); return x").equals("4.5");
		code_strict("Array<integer> a = [10, 20]; integer x = 0; x = (a[1] += 2); integer y = 1; y += (a[1] += 2); return [x, y]").equals("[22, 25]");
		var calls = "global Array<integer> a = [10, 20]; function g(integer v) { return v + 1 } function h() => integer { return a[1] += 2 } return [g(a[1] += 2), h()]";
		code_v2_(calls).equals("[23, 24]");
		code_strict_v2_(calls).equals("[23, 24]");
		code_strict_v2_("class Mt { integer m(integer v) { return v + 1 } static integer s(integer v) { return v + 2 } } Array<integer> a = [10, 20]; Mt o = new Mt(); return [o.m(a[1] += 2), Mt.s(a[1] += 2)]").equals("[23, 26]");
		code_strict_v2_("class Cf { integer f = 0 } Array<integer> a = [10, 20]; Cf o = new Cf(); o.f = (a[1] += 2); return o.f").equals("22");
		// Affectations composées natives : %= d'une variable typée, opérations de bits d'une globale
		code("Array<integer> a = [10, 20]; integer x = 100; x %= (a[1] += 2); return x").equals("12");
		var globalBits = "global integer g = 7; Array<integer> a = [10, 20]; g |= (a[1] += 2); g &= (a[1]++); g ^= (a[0] -= 9); return g";
		code_v2_(globalBits).equals("23");
		code_strict_v2_(globalBits).equals("23");
		// Sous un ternaire, ??, as ou !
		var wrappers = "boolean c = true; Array<integer> a = [10, 20]; integer y = c ? (a[1] += 2) : 0; return [(c ? (a[1] += 2) : 0) + 1, y, ((a[1] += 2) ?? 0) + 1, ((a[1] += 2) as integer) + 1, ((a[1] += 2))! + 1]";
		code(wrappers).equals("[25, 22, 27, 29, 31]");
		code_strict(wrappers).equals("[25, 22, 27, 29, 31]");
		// Natives, chaînes, booléens, switch, map et tableau imbriqué
		code_strict_v1_4("Array<integer> a = [10, 20]; Array<real> r = [1.5, 2.5]; Array<string> s = ['a']; return [abs(a[1] -= 30), max(a[1] += 2, 1), floor(r[1] += 2), length(s[0] += 'b')]").equals("[10, 1, 4, 2]");
		code("Array<string> s = ['a']; function g(string v) { return v + '!' } return g(s[0] += 'b')").equals("\"ab!\"");
		code_strict("Array<boolean> b = [false]; boolean x = (b[0] ??= true); return x").equals("false");
		code_v3_("Array<integer> a = [10, 20]; switch (a[1] += 2) { case 22: return 'ok' } return 'ko'").equals("\"ok\"");
		code_strict_v4_("Map<integer, integer> m = [1: 20]; Array<Array<integer>> n = [[0, 20]]; return [(m[1] += 2) + 1, (n[0][1] += 2) > 21]").equals("[23, true]");
		code_strict_v4_("Array<integer|real> a = [10, 20.5]; Interval i = [1..100]; return intervalContains(i, a[1] += 2)").equals("true");
		// Non-régression : une destination qui accepte un Object garde l'écriture telle quelle
		code_strict("Array<integer> a = [10, 20]; Array<integer> b = [0]; b[0] = (a[1] += 2); debug(a[1] += 2); return [b, 'x' + (a[1] += 2), [a[1]++]]").equals("[[22], \"x26\", [26]]");
	}

	@Test
	public void testSortLongsAndRealsBeyond2p53() throws Exception {
		// v5 : un entier et un réel comparés exactement (en réel, l'ordre n'était plus transitif)
		section("Sort of integers and reals beyond 2^53");
		code_v5_("return [9007199254740993, 9007199254740992.0, 9007199254740992].sorted()").equals("[9.007199254740992E15, 9007199254740992, 9007199254740993]");
		code_v4("return arraySort([9007199254740993, 9007199254740992.0, 9007199254740992])").equals("[9007199254740993, 9.007199254740992E15, 9007199254740992]");
		code_v5_("return [9007199254740993, 9007199254740992.0].sorted()").equals("[9.007199254740992E15, 9007199254740993]");
		code_v5_("return [[9007199254740993, 9007199254740992.0].min(), [9007199254740992.0, 9007199254740993].max()]").equals("[9.007199254740992E15, 9007199254740993]");
		code_v5_("var a = [] for (var i = 0; i < 200; i++) { a.push(i % 2 ? 9007199254740992 + i : 9007199254740992.0 + i) } var b = a.sorted() return b[0] < b[199]").equals("true");
		code_v5_("return [1, 0.5, -0.0, 0, 2].sorted()").equals("[-0.0, 0, 0.5, 1, 2]");
	}

	@Test
	public void testSearchEqualityAndPosition() throws Exception {
		section("search(v, pos), removeAll : equality");
		// v1-4 inchangés : égalité stricte de valeur
		code_v4("return search([1, 2, 1], 1.0, 1)").equals("-1");
		code_v4("var a = [1, 2, 1.0] arrayRemoveAll(a, 1.0) return a").equals("[1, 2]");
		code_v4("var m = [1: 1, 2: 1.0, 3: 2] mapRemoveAll(m, 1.0) return m").equals("[1 : 1, 3 : 2]");
		// v5 : même égalité que search(v) et inArray
		code_v5_("return [1, 2, 1].search(1.0, 1)").equals("2");
		code_v5_("var a = [1, 2, 1.0, 3] a.removeAll(1) return a").equals("[2, 3]");
		code_v5_("var m = [1: 1, 2: 1.0, 3: 2] m.removeAll(1) return m").equals("[3 : 2]");
		section("search(v, pos) : position beyond int (v5)");
		code_v5_("return [1, 2, 1].search(1, 4294967296)").equals("-1");
		code_v4("return search([1, 2, 1], 1, 4294967296)").equals("0");
		code_v5_("return [1, 2, 1].search(1, -4294967295)").equals("0");
		section("Array slice with a stride beyond int (v5)");
		code_v5_("return [1, 2, 3][0:3:4294967296]").equals("[1]");
		code_v5_("return [1, 2, 3][2:-4:-4294967295]").equals("[3]");
		code_v4("return [1, 2, 3][0:3:4294967296]").error(Error.UNKNOWN_ERROR);
		code_v5_("return [][0:3:4294967296]").equals("[]");
	}

}
