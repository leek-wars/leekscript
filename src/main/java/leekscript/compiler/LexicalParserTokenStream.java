package leekscript.compiler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class LexicalParserTokenStream {
	private ArrayList<Token> tokens;
	private Token EOFToken;
	private int cursor = 0;
	// matchingBracket[i] = (index du `}`/`)`/`]` matchant) + 1, ou (index du `{`/`(`/`[`
	// matchant) + 1, ou 0 si pas une bracket / pas de match. Le +1 permet d'utiliser
	// l'init zéro du new int[] et d'éviter Arrays.fill(-1). Pré-calculé O(n) à la lex.
	private final int[] matchingBracket;
	// arrowAhead[i] = réponse de isArrowFunctionAhead() au curseur i. Pré-calculé O(n).
	private final boolean[] arrowAhead;

	public LexicalParserTokenStream(ArrayList<Token> tokens, Token EOFToken, int[] matchingBracket) {
		this(tokens, EOFToken, matchingBracket, computeArrowAhead(tokens));
	}

	private LexicalParserTokenStream(ArrayList<Token> tokens, Token EOFToken, int[] matchingBracket, boolean[] arrowAhead) {
		this.tokens = tokens;
		this.EOFToken = EOFToken;
		this.matchingBracket = matchingBracket;
		this.arrowAhead = arrowAhead;
	}

	/**
	 * Index du token de fermeture/ouverture matchant celui en `index`.
	 * -1 si pas une bracket ou pas de match.
	 */
	public int getMatchingBracket(int index) {
		return matchingBracket[index] - 1;
	}

	/** Les mêmes jetons, avec un curseur à soi : le flux d'un fichier sert à toutes les compilations qui le lisent. */
	public LexicalParserTokenStream reader() {
		return new LexicalParserTokenStream(tokens, EOFToken, matchingBracket, arrowAhead);
	}

	public int getCursor() {
		return cursor;
	}

	public void setCursor(int cursor) {
		this.cursor = cursor;
	}

	public Token eat() {
		// Lit le token courant puis avance — évite get(-1) qui re-fait l'addition
		// et le bounds check du cursor + (-1).
		Token t;
		if (cursor < tokens.size()) {
			t = tokens.get(cursor);
		} else {
			t = EOFToken;
		}
		cursor++;
		return t;
	}

	public void skip() {
		cursor++;
	}

	public void unskip() {
		cursor--;

		if (cursor < 0) {
			cursor = 0;
		}
	}

	public void reset() {
		cursor = 0;
	}

	public Token getEndOfFileToken() {
		return EOFToken;
	}

	public Token get() {
		// Variante sans offset : skip l'addition et le check negative-index.
		// Hot path appelé des centaines de milliers de fois pendant firstPass+secondPass.
		return cursor < tokens.size() ? tokens.get(cursor) : EOFToken;
	}

	public Token get(int offset) {
		var index = cursor + offset;
		if (index < 0 || index >= tokens.size()) {
			return EOFToken;
		}
		return tokens.get(index);
	}

	public boolean hasMoreTokens() {
		return cursor < tokens.size();
	}

	/** Délie les jetons de l'AST de la dernière analyse, qu'ils retiennent sinon tout entier. */
	public void clearAnalysis() {
		for (var token : tokens) token.clearAnalysis();
		EOFToken.clearAnalysis();
	}

	public List<Token> getTokens() {
		return Collections.unmodifiableList(tokens);
	}

	public Token atLocation(int line, int column) {
		if (tokens.isEmpty()) {
			return null;
		}

		int start = 0;
		int end = tokens.size() - 1;
		while (true) {
			var middle = (end + start) / 2;
			var token = tokens.get(middle);

			var relativePosition = token.getLocation().compare(line, column);

			if (start >= end && relativePosition != Location.RelativePosition.INSIDE) {
				return null;
			}

			if (relativePosition == Location.RelativePosition.BEFORE) {
				end = middle - 1;
			} else if (relativePosition == Location.RelativePosition.AFTER) {
				start = middle + 1;
			} else {
				return token;
			}
		}
	}

	/**
	 * Vrai ssi un ARROW apparaît avant le premier PAR_RIGHT non balancé à partir du
	 * curseur (en partant à level=1), c'est-à-dire avant la fin de la parenthèse qui
	 * contient le curseur.
	 *
	 * Lu dans un tableau pré-calculé : le scan avant, appelé à chaque `var x = ...`,
	 * allait hors de toute parenthèse (dans le corps d'une fonction comme au niveau du
	 * fichier) jusqu'au prochain ARROW ou jusqu'à la fin du fichier, d'où une analyse
	 * quadratique en la taille de l'IA.
	 */
	public boolean isArrowFunctionAhead() {
		return cursor < arrowAhead.length && arrowAhead[cursor];
	}

	/**
	 * Les réponses de isArrowFunctionAhead() en chaque position, en un seul parcours
	 * arrière, O(n). Le scan avant parti de i s'arrête sur le premier PAR_RIGHT qui
	 * ferme une parenthèse ouverte avant i : en remontant les jetons, c'est le sommet
	 * de la pile des PAR_RIGHT pas encore appariés (un PAR_LEFT dépile le sien ; un
	 * PAR_RIGHT en i est lui-même ce sommet). La réponse en i est alors : le prochain
	 * ARROW à partir de i vient avant ce PAR_RIGHT, ou existe s'il n'y a pas de tel
	 * PAR_RIGHT. Mêmes réponses que le scan, parenthèses non balancées comprises.
	 */
	private static boolean[] computeArrowAhead(List<Token> tokens) {
		int n = tokens.size();
		boolean[] ahead = new boolean[n];
		int[] unmatchedRight = new int[64];
		int sp = 0;
		int nextArrow = n;
		for (int i = n - 1; i >= 0; i--) {
			TokenType type = tokens.get(i).getType();
			if (type == TokenType.ARROW) {
				nextArrow = i;
			} else if (type == TokenType.PAR_RIGHT) {
				if (sp == unmatchedRight.length) unmatchedRight = Arrays.copyOf(unmatchedRight, sp * 2);
				unmatchedRight[sp++] = i;
			} else if (type == TokenType.PAR_LEFT && sp > 0) {
				sp--;
			}
			ahead[i] = nextArrow < (sp > 0 ? unmatchedRight[sp - 1] : n);
		}
		return ahead;
	}

	@Override
	public String toString() {
		return "Tokens current=" + get();
	}

	public LexicalParserTokenStreamPosition getPosition() {
		return new LexicalParserTokenStreamPosition(cursor);
	}

	public void setPosition(LexicalParserTokenStreamPosition position) {
		cursor = position.cursor;
	}

	public record LexicalParserTokenStreamPosition(int cursor) {}
}