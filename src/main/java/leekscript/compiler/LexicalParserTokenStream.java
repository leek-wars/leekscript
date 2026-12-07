package leekscript.compiler;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public class LexicalParserTokenStream {
	private ArrayList<Token> tokens;
	private Token EOFToken;
	private int cursor = 0;
	// matchingBracket[i] = (index du `}`/`)`/`]` matchant) + 1, ou (index du `{`/`(`/`[`
	// matchant) + 1, ou 0 si pas une bracket / pas de match. Le +1 permet d'utiliser
	// l'init zéro du new int[] et d'éviter Arrays.fill(-1). Pré-calculé O(n) à la lex.
	private final int[] matchingBracket;
	// Bit i : cf isArrowFunctionAhead, avec le curseur en i. Pré-calculé avec les jetons.
	private final BitSet arrowAhead;
	// Les expressions des jetons viennent d'une analyse de l'éditeur (cf isAnalyzed). Partagé avec
	// les curseurs (reader) : ce sont les mêmes jetons.
	private final AtomicBoolean analyzed;

	public LexicalParserTokenStream(ArrayList<Token> tokens, Token EOFToken, int[] matchingBracket) {
		this(tokens, EOFToken, matchingBracket, computeArrowAhead(tokens, matchingBracket), new AtomicBoolean());
	}

	private LexicalParserTokenStream(ArrayList<Token> tokens, Token EOFToken, int[] matchingBracket, BitSet arrowAhead, AtomicBoolean analyzed) {
		this.tokens = tokens;
		this.EOFToken = EOFToken;
		this.matchingBracket = matchingBracket;
		this.arrowAhead = arrowAhead;
		this.analyzed = analyzed;
	}

	/**
	 * Un seul parcours à rebours. `close` : index de la `)` qui ramène le niveau à 0 en
	 * partant de i (-1 si aucune) ; une `(` saute à sa `)` appariée, une `(` jamais fermée
	 * ne redescend plus. Les parenthèses sont appariées par leur propre pile, comme le
	 * compteur de niveau.
	 */
	private static BitSet computeArrowAhead(ArrayList<Token> tokens, int[] matchingBracket) {
		int n = tokens.size();
		var ahead = new BitSet(n);
		var close = new int[n + 1];
		close[n] = -1;
		int nextArrow = -1;
		for (int i = n - 1; i >= 0; i--) {
			var type = tokens.get(i).getType();
			if (type == TokenType.ARROW) nextArrow = i;
			if (type == TokenType.PAR_RIGHT) {
				close[i] = i;
			} else if (type == TokenType.PAR_LEFT) {
				int match = matchingBracket[i] - 1;
				close[i] = match < 0 ? -1 : close[match + 1];
			} else {
				close[i] = close[i + 1];
			}
			if (nextArrow != -1 && (close[i] == -1 || nextArrow < close[i])) ahead.set(i);
		}
		return ahead;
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
		return new LexicalParserTokenStream(tokens, EOFToken, matchingBracket, arrowAhead, analyzed);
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
		analyzed.set(false);
		for (var token : tokens) token.clearAnalysis();
		EOFToken.clearAnalysis();
	}

	/**
	 * Les expressions des jetons sont celles d'une analyse de l'éditeur allée au bout (IACompiler.analyze),
	 * que lisent le survol et les références. Faux pour des jetons seulement lexés (graphe des
	 * includes, lecture d'un en-tête) ou réanalysés depuis par une compilation de combat.
	 */
	public boolean isAnalyzed() {
		return analyzed.get();
	}

	public void setAnalyzed(boolean analyzed) {
		this.analyzed.set(analyzed);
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
	 * Vrai ssi un ARROW apparaît avant une `)` non balancée, en partant du curseur au
	 * niveau 1. Lu dans le pré-calcul : un parcours depuis le curseur allait jusqu'à la
	 * fin du fichier à chaque `var x = …` sans flèche, quadratique sur un gros fichier.
	 */
	public boolean isArrowFunctionAhead() {
		return arrowAhead.get(cursor);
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