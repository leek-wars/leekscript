package leekscript.compiler.bloc;

import leekscript.compiler.AnalyzeError;
import leekscript.compiler.Token;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.Location;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.AnalyzeError.AnalyzeErrorLevel;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.Expression;
import leekscript.compiler.expression.LeekExpressionException;
import leekscript.compiler.expression.LeekVariable;
import leekscript.common.Error;
import leekscript.common.Type;
import leekscript.common.Type.CastType;
import leekscript.compiler.instruction.LeekVariableDeclarationInstruction;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;
import leekscript.compiler.bytecode.JTypes;
import leekscript.compiler.bytecode.Unsupported;
import java.util.List;

public class ForeachBlock extends AbstractLeekBlock {

	private final Token token;
	private Token mIterator;
	private Expression mArray;
	private final boolean mIsDeclaration;
	private boolean mReference = false;
	private LeekVariableDeclarationInstruction declaration;
	private LeekVariable iteratorVariable;

	public ForeachBlock(AbstractLeekBlock parent, MainLeekBlock main, boolean isDeclaration, Token token, boolean reference) {
		super(parent, main);
		mIsDeclaration = isDeclaration;
		mReference = reference;
		this.token = token;
	}

	public void setIterator(WordCompiler compiler, Token iterator, Type type) {
		mIterator = iterator;
		if (mIsDeclaration) {
			declaration = new LeekVariableDeclarationInstruction(compiler, iterator, compiler.getCurrentFunction(), type);
			declaration.setIterator();
			// En v1, rangé dans un Box brut (cf writeJavaCode)
			if (compiler.getVersion() == 1) declaration.setUntypedBox();
		}
	}

	/** Le type écrit de la variable de boucle (`for (Color c in …)`), pour son enum. */
	public void setIteratorDeclaredType(leekscript.compiler.expression.LeekType type) {
		if (declaration != null) declaration.setDeclaredType(type);
	}

	public void setArray(Expression exp) {
		mArray = exp;
	}

	@Override
	public String getCode() {
		return "for (" + (mIsDeclaration ? "var " : "") + mIterator + " in " + mArray.toString() + ") {\n" + super.getCode() + "}";
	}

	@Override
	public boolean isBreakable() {
		return true;
	}

	@Override
	public boolean isContinuable() {
		return true;
	}

	@Override
	public boolean capturesBreak() {
		return true;
	}

	@Override
	public boolean capturesContinue() {
		return true;
	}

	@Override
	public int getEndBlock() {
		return 0;
	}

	public void preAnalyze(WordCompiler compiler) throws LeekCompilerException {
		beginLoopEffects(compiler);
		AbstractLeekBlock initialBlock = compiler.getCurrentBlock();
		compiler.setCurrentBlock(this);

		// On analyse d'abord le container puis la variable
		mArray.preAnalyze(compiler);
		LeekVariable.addEntryPreservingUse(mArray); // parcourir une map ne lui retire aucune clé

		// Si c'est une déclaration on vérifie que le nom est disponible
		if (mIsDeclaration) {
			if (LeekVariableDeclarationInstruction.isIteratorNameTaken(compiler, mIterator)) {
				compiler.addError(new AnalyzeError(mIterator, AnalyzeErrorLevel.ERROR, Error.VARIABLE_NAME_UNAVAILABLE, new String[] { mIterator.getWord() }));
			} else {
				// this.addVariable(new LeekVariable(mIterator, VariableType.LOCAL, declaration));
			}
			declaration.setFunction(compiler.getCurrentFunction());
			declaration.preAnalyze(compiler);
		} else {
			checkIterator(compiler, mIterator);
		}
		compiler.setCurrentBlock(initialBlock);

		super.preAnalyze(compiler);
		endLoopEffects(compiler);
	}

	/**
	 * Variable de boucle sans `var` : un local ou une globale, que le codegen affecte comme tel.
	 * Un champ (statique ou d'instance) n'est pas une cible valide, comme `for (T.champ in …)` :
	 * erreur claire plutôt qu'une variable inconnue ; le contournement reste
	 * `for (var x in …) { champ = x }`.
	 * Résolue sans les membres de classe (getVariable(…, false)), comme dans analyze() : sinon le codegen resterait sans variable.
	 * La variable est alors réécrite à chaque tour (LeekVariable.setReassigned).
	 */
	static void checkIterator(WordCompiler compiler, Token iterator) throws LeekCompilerException {
		var variable = compiler.getCurrentBlock().getVariable(iterator.getWord(), false);
		if (variable != null) {
			variable.setReassigned(); // `for (x in t)` sans `var` réécrit x à chaque tour
			compiler.getMainBlock().varInference(compiler).overwritten(variable.getDeclaration());
			return;
		}
		if (compiler.getCurrentBlock().getVariable(iterator.getWord(), true) != null) {
			compiler.addError(new AnalyzeError(iterator, AnalyzeErrorLevel.ERROR, Error.VARIABLE_NAME_EXPECTED));
		} else {
			compiler.addError(new AnalyzeError(iterator, AnalyzeErrorLevel.ERROR, Error.UNKNOWN_VARIABLE_OR_FUNCTION, new String[] { iterator.getWord() }));
		}
	}

	public void analyze(WordCompiler compiler) throws LeekCompilerException {
		invalidateLoopEffects(compiler);
		compiler.getMainBlock().invalidateNarrowingsThrough(mIterator.getWord()); // l'itérateur est réécrit à chaque tour
		AbstractLeekBlock initialBlock = compiler.getCurrentBlock();
		compiler.setCurrentBlock(this);
		mArray.analyze(compiler);
		this.iteratorVariable = compiler.getCurrentBlock().getVariable(mIterator.getWord(), false);

		if (compiler.getMainBlock().isStrict() && !mArray.getType().isIterable()) {
			if (!mArray.getWarningType().isIterable()) {
				compiler.addError(new AnalyzeError(mArray.getLocation(), AnalyzeErrorLevel.WARNING, Error.MAY_NOT_BE_ITERABLE, new String[] {
					mArray.toString(),
					mArray.getType().toString()
				} ));
			}
		} else if (!mArray.getType().canBeIterable()) {
			var level = compiler.getMainBlock().isStrict() ? AnalyzeErrorLevel.ERROR : AnalyzeErrorLevel.WARNING;
			compiler.addError(new AnalyzeError(mArray.getLocation(), level, Error.NOT_ITERABLE, new String[] { mArray.getType().toString() } ));
		}

		if (this.iteratorVariable != null) {

			var cast = mArray.getType().element().accepts(iteratorVariable.getType());
			if (cast == CastType.INCOMPATIBLE) {
				compiler.addError(new AnalyzeError(mIterator, AnalyzeErrorLevel.WARNING, Error.INCOMPATIBLE_TYPE, new String[] {
					mArray.getType().element().toString(),
					iteratorVariable.getType().toString()
				}));
			}
			// LS5+ : Le type est forcé par le conteneur
			if (compiler.getMainBlock().isStrict() && iteratorVariable.getType() == Type.ANY) {
				iteratorVariable.setType(mArray.getType().element());
			}
		}

		compiler.setCurrentBlock(initialBlock);
		super.analyze(compiler);
	}


	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {

		AbstractLeekBlock initialBlock = mainblock.getWordCompiler().getCurrentBlock();
		mainblock.getWordCompiler().setCurrentBlock(this);

		// On prend un nombre unique pour les noms de variables temporaires, préfixés par `$` pour ne
		// masquer aucun champ (cf. LeekFunctionCall)
		int block_count = writer.nextId(mainblock);
		String var = "$v" + block_count;
		String it = "$i" + block_count;
		String index = "$k" + block_count;
		String ar = "$ar" + block_count;
		String iterator_name = mainblock.hasGlobal(mIterator.getWord()) ? ("g_" + mIterator) : "u_" + mIterator;
		// Filet defensif : iteratorVariable ne devrait plus etre null ici
		// (preAnalyze emet une erreur d'analyse propre), mais on degrade en cast Object
		// plutot que de crasher le worker a la generation de code si un autre chemin le laissait null.
		String iterJavaType = iteratorVariable != null ? iteratorVariable.getType().getJavaName(mainblock.getVersion()) : "Object";

		// Container
		writer.addCode("final var " + ar + " = ops(");
		if (mainblock.getVersion() >= 2) {
			mArray.writeJavaCode(mainblock, writer, false);
		} else {
			writer.compileLoad(mainblock, mArray, false);
		}
		writer.addCode(", " + mArray.getOperations() + ");");

		writer.addCode("if (isIterable(" + ar + ")) { ");
		if (mIsDeclaration) {
			if (declaration.isCaptured()) {
				writer.addCode("final Wrapper<" + iterJavaType + "> " + iterator_name + " = new Wrapper<" + iterJavaType + ">(new Box(" + writer.getAIThis() + ", null));");
			} else if (mainblock.getVersion() >= 2) {
				writer.addCode(declaration.getIteratorJavaName(mainblock.getVersion()) + " " + iterator_name + " = null;");
				writer.addCounter(1);
			} else {
				writer.addCode("var " + iterator_name + " = new Box(" + writer.getAIThis() + ", null);");
			}
		} else {
			writer.addCounter(1);
		}

		// On fait le parcours
		String value;
		if (isIndexed(mainblock, mArray)) {
			writer.addCode("var " + it + " = foreachIterator(" + ar + "); int " + index + " = 0; while (foreachHasNext(" + it + ", " + index + ")) { ");
			value = "foreachValue(" + it + ", " + index + "++)";
		} else {
			writer.addCode("var " + it + " = iterator(" + ar + "); while (" + it + ".hasNext()) { var " + var + " = " + it + ".next(); ");
			value = var + ".getValue()";
		}

		if (mainblock.getVersion() >= 2) {
			// Box : variable capturée, paramètre @ ou variable de session de la console
			if (iteratorVariable != null && iteratorVariable.isBox()) {
				writer.addCode(iterator_name + ".set(" + value + ");");
			} else {
				writer.addCode(iterator_name + " = " + JavaWriter.castObject(iterJavaType, value) + ";");
			}
		} else {
			if (mReference) {
				writer.addCode(iterator_name + ".set(" + value + ");");
			} else {
				writer.addCode(iterator_name + ".set(" + value + ");");
				writer.addCounter(1);
			}
		}
		writer.addCounter(1);
		writer.addLine("", mIterator.getLocation());

		mainblock.getWordCompiler().setCurrentBlock(initialBlock);

		super.writeJavaCode(mainblock, writer, false);

		writer.addLine("}}");
	}

	@Override
	public void writeBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		boolean v1 = mainblock.getVersion() < 2;
		AbstractLeekBlock initialBlock = mainblock.getWordCompiler().getCurrentBlock();
		mainblock.getWordCompiler().setCurrentBlock(this);
		if (iteratorVariable == null) throw new Unsupported("itérateur inconnu");
		var iterJavaType = iteratorVariable.getType().getJavaName(mainblock.getVersion());

		writer.line(mIterator.getLocation());
		writer.openScope();
		var end = writer.newLabel();
		var ar = writer.foreachContainer(v1 ? writer.compileLoad(mainblock, mArray) : writer.expr(mainblock, mArray), mArray.getOperations(), end);
		BytecodeWriter.Slot iterator = null;
		BytecodeWriter.Slot iteratorBox = null;
		if (mIsDeclaration) {
			if (mainblock.hasGlobal(mIterator.getWord())) throw new Unsupported("itérateur homonyme d'une globale");
			if (v1 && !declaration.isCaptured()) {
				// `var u_x = new Box(ai, null);`
				iteratorBox = writer.declare(declaration, leekscript.runner.values.Box.class, mIterator.getWord(), writer.boxGeneric(leekscript.runner.values.Box.class, iterJavaType));
				writer.emitStatement(new JExpr.Assign(iteratorBox, new JExpr.New(leekscript.runner.values.Box.class, List.of(writer.aiThis(), JExpr.nul()))));
			} else if (declaration.isCaptured()) {
				// `final Wrapper<T> u_x = new Wrapper<T>(new Box(ai, null));`, mis à jour par set()
				iteratorBox = writer.declare(declaration, leekscript.runner.Wrapper.class, mIterator.getWord(), writer.boxGeneric(leekscript.runner.Wrapper.class, iterJavaType));
				writer.emitStatement(new JExpr.Assign(iteratorBox, new JExpr.New(leekscript.runner.Wrapper.class, List.of(new JExpr.New(leekscript.runner.values.Box.class, List.of(writer.aiThis(), JExpr.nul()))))));
			} else {
				iterator = writer.declare(declaration, writer.typeNamed(declaration.getIteratorJavaName(mainblock.getVersion())), mIterator.getWord());
				writer.emitStatement(new JExpr.Assign(iterator, JExpr.nul()));
				writer.counter(1);
			}
		} else {
			writer.counter(1);
			iteratorBox = iteratorVariable.bytecodeIteratorBox(mainblock, writer);
			if (iteratorBox == null) iterator = iteratorVariable.bytecodeIteratorSlot(mainblock, writer);
		}
		var test = writer.newLabel();
		JExpr value;
		if (isIndexed(mainblock, mArray)) {
			var loop = writer.foreachIndexed(ar);
			writer.foreachIndexedTest(loop, test, end);
			value = writer.foreachIndexedValue(loop);
		} else {
			var entry = writer.foreachNext(writer.foreachIterator(ar), test, end);
			value = new JExpr.Call(new JExpr.Read(entry), "getValue", List.of());
		}
		if (iteratorBox != null) writer.emitStatement(new JExpr.Call(new JExpr.Read(iteratorBox), "set", List.of(value)));
		else writer.emitStatement(new JExpr.Assign(iterator, writer.castObject(iterJavaType, value)));
		if (v1 && !mReference) writer.counter(1);
		writer.counter(1);
		mainblock.getWordCompiler().setCurrentBlock(initialBlock);

		writer.pushLoop(new BytecodeWriter.Loop(end, test));
		writeBlockBytecode(mainblock, writer);
		writer.popLoop();
		if (writer.isAlive()) writer.goto_(test);
		writer.bind(end);
		writer.closeScope();
	}

	/**
	 * Parcours par AI.foreachIterator (un tableau par index, sans itérateur) à partir de la v4 (avant,
	 * un tableau est un LegacyArrayLeekValue), quand le conteneur peut être un tableau : typé tableau,
	 * ou `any` (toute variable `var` hors mode strict). Un conteneur typé map, set ou intervalle garde
	 * l'itérateur, appelé directement par la boucle.
	 */
	static boolean isIndexed(MainLeekBlock mainblock, Expression container) {
		var type = container.getType();
		return mainblock.getVersion() >= 4 && (type == Type.ANY || type.isArray() || type.isArrayOrNull());
	}

	@Override
	public Location getLocation() {
		return token.getLocation();
	}

	@Override
	public int getNature() {
		return 0;
	}

	@Override
	public Type getType() {
		return Type.VOID;
	}

	@Override
	public String toString() {
		// TODO Auto-generated method stub
		return null;
	}

	@Override
	public boolean validExpression(WordCompiler compiler, MainLeekBlock mainblock) throws LeekExpressionException {
		// TODO Auto-generated method stub
		return false;
	}
}
