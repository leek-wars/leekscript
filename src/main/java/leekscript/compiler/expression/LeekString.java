package leekscript.compiler.expression;

import leekscript.util.Json;

import leekscript.common.Type;
import leekscript.compiler.Hover;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.Location;
import leekscript.compiler.Token;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;
import leekscript.compiler.bytecode.JTypes;

public class LeekString extends Expression {

	private final Token token;
	private final String mString;
	private final boolean doubleQuoted;

	public LeekString(Token token, String str) {
		this.token = token;
		mString = str.substring(1, str.length() - 1);
		doubleQuoted = str.charAt(0) == '"';
		token.setExpression(this);
	}

	@Override
	public int getNature() {
		return STRING;
	}

	@Override
	public Type getType() {
		return Type.STRING;
	}

	@Override
	public String toString() {
		return Json.toJson(mString);
	}

	@Override
	public boolean validExpression(WordCompiler compiler, MainLeekBlock mainblock) throws LeekExpressionException {
		// Pour une chaine de caractères pas de problèmes
		return true;
	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		writer.addCode(getJavaLiteral(mainblock));
	}

	@Override
	public boolean isSilent(MainLeekBlock mainblock) {
		return true;
	}

	@Override
	public JExpr toBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		return JExpr.of(JTypes.javaStringValue(getJavaLiteral(mainblock)));
	}

	/**
	 * Littéral Java correspondant à cette chaîne, guillemets compris.
	 * Extrait de writeJavaCode pour que SwitchBlock puisse l'utiliser comme label
	 * de `case` ET comme clé de déduplication, sans réimplémenter les échappements.
	 */
	public String getJavaLiteral(MainLeekBlock mainblock) {
		var str = new StringBuilder(mString.length() + 2).append('"');
		int len = mString.length() - 1;
		boolean v2plus = mainblock.getCompiler().getCurrentAI().getVersion() >= 2;
		// `\$` n'échappe qu'entre guillemets doubles, les seuls interpolés.
		boolean dollarEscape = doubleQuoted && mainblock.getCompiler().getCurrentAI().getVersion() >= 5;
		for (int i = 0; i < mString.length(); i++) {
			if (mString.charAt(i) == '\n') str.append("\\n");
			// \r est un terminateur de ligne pour javac : non échappé, il casse le littéral généré.
			else if (mString.charAt(i) == '\r') str.append("\\r");
			else if (mString.charAt(i) == '"') str.append("\\\"");
			else if (mString.charAt(i) == '\\') {
				if (len > i && mString.charAt(i + 1) == 'n') str.append("\\");
				else if (len > i && mString.charAt(i + 1) == 't') str.append("\\");
				// v2+ : `\"` est une vraie séquence d'échappement — on émet juste `"`.
				// (Le lexer skipe déjà le `\"` sans fermer la chaîne ; sans ce cas le
				// runtime gardait le backslash littéralement, donnant `length("a\"b") == 4`
				// au lieu de 3.) Comportement v1 préservé.
				else if (v2plus && len > i && mString.charAt(i + 1) == '"') {
					str.append("\\\"");
					i++;
				}
				// v5+ : `\$` échappe l'interpolation — on émet un `$` littéral.
				else if (dollarEscape && len > i && mString.charAt(i + 1) == '$') {
					str.append("$");
					i++;
				}
				else {
					if (v2plus) {
						if (len > i && mString.charAt(i + 1) == '\\') {
							str.append("\\\\");
							i++;
						} else {
							str.append("\\\\");
						}
					} else {
						// LeekScript 1.0 had a bug with "\\" strings producing 4 \
						str.append("\\\\");
					}
				}
			}
			else str.append(mString.charAt(i));
		}
		return str.append('"').toString();
	}

	@Override
	public void analyze(WordCompiler compiler) {

	}

	public boolean equals(Object o) {
		if (o instanceof LeekString) {
			return mString.equals(((LeekString) o).mString);
		}
		return false;
	}

	@Override
	public Location getLocation() {
		return token.getLocation();
	}

	@Override
	public Hover hover(Token token) {
		var hover = new Hover(getType(), getLocation(), toString());
		hover.setSize(mString.length());
		return hover;
	}

	public String getText() {
		return mString;
	}
}
