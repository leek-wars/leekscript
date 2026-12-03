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
import leekscript.compiler.expression.LeekType;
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

public class ForeachKeyBlock extends AbstractLeekBlock {

	private final Token token;
	private Token mIterator;
	private Expression mArray;
	private boolean mIsDeclaration = false;
	private Token mKeyIterator = null;
	private boolean mIsKeyDeclaration = false;
	private boolean mKeyReference = false;
	private boolean mValueReference = false;
	private LeekVariableDeclarationInstruction iteratorDeclaration;
	private LeekVariableDeclarationInstruction iteratorKeyDeclaration;

	public ForeachKeyBlock(AbstractLeekBlock parent, MainLeekBlock main, boolean isKeyDeclaration, boolean isValueDeclaration, Token token, boolean keyReference, boolean valueReference) {
		super(parent, main);
		mIsDeclaration = isValueDeclaration;
		mIsKeyDeclaration = isKeyDeclaration;
		mKeyReference = keyReference;
		mValueReference = valueReference;
		this.token = token;
	}

	public void setValueIterator(WordCompiler compiler, Token iterator, boolean declaration, LeekType type) {
		if (declaration) {
			iteratorDeclaration = new LeekVariableDeclarationInstruction(compiler, iterator, compiler.getCurrentFunction(), type);
			iteratorDeclaration.setIterator();
			// En v1, rangé dans un Box brut (cf writeJavaCode)
			if (compiler.getVersion() == 1) iteratorDeclaration.setUntypedBox();
			// addVariable(new LeekVariable(iterator, VariableType.ITERATOR, iteratorDeclaration));
		}
		mIterator = iterator;
	}

	public void setKeyIterator(WordCompiler compiler, Token iterator, boolean declaration, LeekType type) {
		if (declaration) {
			iteratorKeyDeclaration = new LeekVariableDeclarationInstruction(compiler, iterator, compiler.getCurrentFunction(), type);
			iteratorKeyDeclaration.setIterator();
			if (compiler.getVersion() == 1) iteratorKeyDeclaration.setUntypedBox();
			// addVariable(new LeekVariable(iterator, VariableType.ITERATOR, iteratorKeyDeclaration));
		}
		mKeyIterator = iterator;
	}

	public void setArray(Expression exp) {
		mArray = exp;
	}

	@Override
	public String getCode() {
		return "for (" + (mIsKeyDeclaration ? "var " : "") + mKeyIterator + " : " + (mIsDeclaration ? "var " : "") + mIterator + " in " + mArray.toString() + ") {\n" + super.getCode() + "}";
	}

	public void preAnalyze(WordCompiler compiler) throws LeekCompilerException {
		beginLoopEffects(compiler);
		AbstractLeekBlock initialBlock = compiler.getCurrentBlock();
		compiler.setCurrentBlock(this);

		// On analyse d'abord le container puis la variable
		mArray.preAnalyze(compiler);
		LeekVariable.addEntryPreservingUse(mArray); // parcourir une map ne lui retire aucune clé

		// Si c'est une déclaration on vérifie que le nom est disponible
		if (mIsKeyDeclaration) {
			if (LeekVariableDeclarationInstruction.isIteratorNameTaken(compiler, mKeyIterator)) {
				compiler.addError(new AnalyzeError(mKeyIterator, AnalyzeErrorLevel.ERROR, Error.VARIABLE_NAME_UNAVAILABLE, new String[] { mKeyIterator.getWord() }));
			} else {
				// this.addVariable(new LeekVariable(mKeyIterator, VariableType.LOCAL, iteratorKeyDeclaration));
			}
			iteratorKeyDeclaration.preAnalyze(compiler);
		} else {
			ForeachBlock.checkIterator(compiler, mKeyIterator);
		}
		// Si c'est une déclaration on vérifie que le nom est disponnible
		if (mIsDeclaration) {
			if (LeekVariableDeclarationInstruction.isIteratorNameTaken(compiler, mIterator)) {
				compiler.addError(new AnalyzeError(mIterator, AnalyzeErrorLevel.ERROR, Error.VARIABLE_NAME_UNAVAILABLE, new String[] { mIterator.getWord() }));
			} else {
				// this.addVariable(new LeekVariable(mIterator, VariableType.LOCAL, iteratorDeclaration));
			}
			iteratorDeclaration.preAnalyze(compiler);
		} else {
			ForeachBlock.checkIterator(compiler, mIterator);
		}
		if (iteratorDeclaration != null)
			iteratorDeclaration.setFunction(compiler.getCurrentFunction());
		if (iteratorKeyDeclaration != null)
			iteratorKeyDeclaration.setFunction(compiler.getCurrentFunction());

		compiler.setCurrentBlock(initialBlock);
		super.preAnalyze(compiler);
		endLoopEffects(compiler);
	}

	public void analyze(WordCompiler compiler) throws LeekCompilerException {
		invalidateLoopEffects(compiler);
		// Les itérateurs sont réécrits à chaque tour
		compiler.getMainBlock().invalidateNarrowingsThrough(mIterator.getWord());
		compiler.getMainBlock().invalidateNarrowingsThrough(mKeyIterator.getWord());
		AbstractLeekBlock initialBlock = compiler.getCurrentBlock();
		compiler.setCurrentBlock(this);
		mArray.analyze(compiler);

		if (!mArray.getType().canBeIterable()) {
			var level = compiler.getMainBlock().isStrict() ? AnalyzeErrorLevel.ERROR : AnalyzeErrorLevel.WARNING;
			compiler.addError(new AnalyzeError(mArray.getLocation(), level, Error.NOT_ITERABLE, new String[] { mArray.getType().toString() } ));
		}
		if (compiler.getMainBlock().isStrict() && !mArray.getType().isIterable() && !mArray.getWarningType().isIterable()) {
			compiler.addError(new AnalyzeError(mArray.getLocation(), AnalyzeErrorLevel.WARNING, Error.MAY_NOT_BE_ITERABLE, new String[] {
				mArray.toString(),
				mArray.getType().toString()
			} ));
		}

		if (mIsDeclaration && iteratorDeclaration.getVariable() != null) {

			var cast = mArray.getType().element().accepts(iteratorDeclaration.getVariable().getType());
			if (cast == CastType.INCOMPATIBLE) {
				compiler.addError(new AnalyzeError(iteratorDeclaration.getLocation(), AnalyzeErrorLevel.WARNING, Error.INCOMPATIBLE_TYPE, new String[] {
					mArray.getType().element().toString(),
					iteratorDeclaration.getVariable().getType().toString()
				}));
			}
			// LS5+ : Le type est forcé par le conteneur
			if (compiler.getMainBlock().isStrict() && iteratorDeclaration.getVariable().getType() == Type.ANY) {
				iteratorDeclaration.getVariable().setType(mArray.getType().element());
			}
		}

		if (mIsKeyDeclaration && iteratorKeyDeclaration.getVariable() != null) {

			var cast = mArray.getType().key().accepts(iteratorKeyDeclaration.getVariable().getType());
			if (cast == CastType.INCOMPATIBLE) {
				compiler.addError(new AnalyzeError(iteratorKeyDeclaration.getLocation(), AnalyzeErrorLevel.WARNING, Error.INCOMPATIBLE_TYPE, new String[] {
					mArray.getType().key().toString(),
					iteratorKeyDeclaration.getVariable().getType().toString()
				}));
			}
			// LS5+ : Le type est forcé par le conteneur
			if (compiler.getMainBlock().isStrict() && iteratorKeyDeclaration.getVariable().getType() == Type.ANY) {
				iteratorKeyDeclaration.getVariable().setType(mArray.getType().key());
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

		String key_iterator = mainblock.hasGlobal(mKeyIterator.getWord()) ? ("g_" + mKeyIterator) : ("u_" + mKeyIterator);
		String val_iterator = mainblock.hasGlobal(mIterator.getWord()) ? ("g_" + mIterator) : ("u_" + mIterator);

		var iteratorVariable = mainblock.getWordCompiler().getCurrentBlock().getVariable(mIterator.getWord(), false);
		var iteratorKeyVariable = mainblock.getWordCompiler().getCurrentBlock().getVariable(mKeyIterator.getWord(), false);

		// Container
		writer.addCode("final var " + ar + " = ops(");
		if (mainblock.getVersion() >= 2) {
			mArray.writeJavaCode(mainblock, writer, false);
		} else {
			writer.compileLoad(mainblock, mArray, false);
		}
		writer.addCode(", " + mArray.getOperations() + ");");

		StringBuilder sb = new StringBuilder();
		sb.append("if (isIterable(").append(ar).append(")) {");
		// Clé
		if (mIsKeyDeclaration) {
			if (iteratorKeyVariable != null && iteratorKeyVariable.getDeclaration() != null && iteratorKeyVariable.getDeclaration().isCaptured()) {
				sb.append("final Wrapper<" + iteratorKeyDeclaration.getVariable().getType().getJavaName(mainblock.getVersion()) + "> " + key_iterator + " = new Wrapper<" + iteratorKeyDeclaration.getVariable().getType().getJavaName(mainblock.getVersion()) + ">(new Box(" + writer.getAIThis() + ", null));");
			} else if (mainblock.getVersion() <= 1) {
				sb.append("var " + key_iterator + " = new Box(" + writer.getAIThis() + ", null);");
			} else {
				sb.append(iteratorKeyDeclaration.getIteratorJavaName(mainblock.getVersion()) + " ").append(key_iterator).append(" = null; ops(1); ");
			}
		}
		// Valeur
		if (mIsDeclaration) {
			if (iteratorVariable != null && iteratorVariable.getDeclaration() != null && iteratorVariable.getDeclaration().isCaptured()) {
				sb.append("final Wrapper<" + iteratorDeclaration.getVariable().getType().getJavaName(mainblock.getVersion()) + "> " + val_iterator + " = new Wrapper<" + iteratorDeclaration.getVariable().getType().getJavaName(mainblock.getVersion()) + ">(new Box(" + writer.getAIThis() + ", null));");
			} else if (mainblock.getVersion() >= 2) {
				sb.append(iteratorDeclaration.getIteratorJavaName(mainblock.getVersion()) + " " + val_iterator + " = null; ops(1);");
			} else {
				sb.append("var " + val_iterator + " = new Box(" + writer.getAIThis() + ", null);");
			}
		}

		// On fait le parcours
		String key, value;
		if (ForeachBlock.isIndexed(mainblock, mArray)) {
			sb.append("var ").append(it).append(" = foreachIterator(").append(ar).append("); int ").append(index).append(" = 0; while (foreachHasNext(").append(it).append(", ").append(index).append(")) { var ").append(var).append(" = foreachEntry(").append(it).append("); ");
			key = "foreachKey(" + var + ", " + index + ")";
			value = "foreachEntryValue(" + var + ", " + index + "++)";
		} else {
			sb.append("var ").append(it).append(" = iterator(").append(ar).append("); while (").append(it).append(".hasNext()) { var ").append(var).append(" = ").append(it).append(".next(); ");
			key = var + ".getKey()";
			value = var + ".getValue()";
		}

		// Maj de la clé
		if (mainblock.getVersion() >= 4) {
			if (iteratorKeyVariable != null && iteratorKeyVariable.isBox()) {
				sb.append(key_iterator).append(".set(").append(key).append("); ");
			} else {
				sb.append(key_iterator).append(" = ").append(JavaWriter.castObject(iteratorKeyVariable.getType().getJavaName(mainblock.getVersion()), key)).append("; ");
			}
		} else if (mainblock.getVersion() >= 2) {
			if (iteratorKeyVariable != null && iteratorKeyVariable.isBox()) {
				sb.append(key_iterator).append(".set(").append(key).append("); ");
			} else if (mIsKeyDeclaration) {
				sb.append(key_iterator).append(" = ").append(JavaWriter.castObject(iteratorKeyDeclaration.getVariable().getType().getJavaName(mainblock.getVersion()), key)).append("; ");
			} else {
				sb.append(key_iterator).append(" = ").append(key).append("; ");
			}
		} else {
			// v1 : une clé capturée compte son opération même par référence
			boolean captured = iteratorKeyVariable != null && iteratorKeyVariable.getDeclaration() != null && iteratorKeyVariable.getDeclaration().isCaptured();
			if (mKeyReference && !captured) {
				sb.append(key_iterator).append(".set(").append(key).append("); ");
			} else {
				sb.append(key_iterator).append(".set(").append(key).append("); ops(1); ");
			}
		}
		// Maj de la valeur (indexé : `$k++` se fait ici, donc après la lecture de la clé)
		if (mainblock.getVersion() >= 2) {
			if (iteratorVariable != null && iteratorVariable.isBox()) {
				sb.append(val_iterator).append(".set(").append(value).append(");");
			} else {
				sb.append(val_iterator).append(" = ").append(JavaWriter.castObject(iteratorVariable.getType().getJavaName(mainblock.getVersion()), value)).append(";");
			}
		} else {
			if (mValueReference) {
				sb.append(val_iterator).append(".set(").append(value).append(");");
			} else {
				sb.append(val_iterator).append(".set(").append(value).append("); ops(1);");
			}
		}

		mainblock.getWordCompiler().setCurrentBlock(initialBlock);

		// Le compteur va dans le corps de la boucle (une opération par tour), comme ForeachBlock
		writer.addCode(sb.toString());
		writer.addCounter(1);
		writer.addLine("", getLocation());
		
		// Instructions
		super.writeJavaCode(mainblock, writer, false);

		// Fin
		writer.addLine("}}");
	}

	/** La variable d'itération (clé ou valeur) : son emplacement, et si c'est une boîte (Wrapper capturé). */
	private record IterationSlot(BytecodeWriter.Slot slot, boolean box) {}

	private IterationSlot foreachSlot(MainLeekBlock mainblock, BytecodeWriter writer, boolean declared, LeekVariableDeclarationInstruction declaration, Token token, LeekVariable variable, int version) {
		if (declared) {
			if (mainblock.hasGlobal(token.getWord())) throw new Unsupported("itérateur homonyme d'une globale");
			if (version < 2 && !declaration.isCaptured()) {
				// `var u_x = new Box(ai, null);`
				var box = writer.declare(declaration, leekscript.runner.values.Box.class, token.getWord(), writer.boxGeneric(leekscript.runner.values.Box.class, declaration.getVariable().getType().getJavaName(version)));
				writer.emitStatement(new JExpr.Assign(box, new JExpr.New(leekscript.runner.values.Box.class, List.of(writer.aiThis(), JExpr.nul()))));
				return new IterationSlot(box, true);
			}
			if (declaration.isCaptured()) {
				var javaType = writer.boxGeneric(leekscript.runner.Wrapper.class, declaration.getVariable().getType().getJavaName(version));
				var wrapper = writer.declare(declaration, leekscript.runner.Wrapper.class, token.getWord(), javaType);
				writer.emitStatement(new JExpr.Assign(wrapper, new JExpr.New(leekscript.runner.Wrapper.class, List.of(new JExpr.New(leekscript.runner.values.Box.class, List.of(writer.aiThis(), JExpr.nul()))))));
				return new IterationSlot(wrapper, true);
			}
			var slot = writer.declare(declaration, writer.typeNamed(declaration.getIteratorJavaName(version)), token.getWord());
			writer.emitStatement(new JExpr.Assign(slot, JExpr.nul()));
			writer.counter(1);
			return new IterationSlot(slot, false);
		}
		var box = variable.bytecodeIteratorBox(mainblock, writer);
		if (box != null) return new IterationSlot(box, true);
		return new IterationSlot(variable.bytecodeIteratorSlot(mainblock, writer), false);
	}

	@Override
	public void writeBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		int version = mainblock.getVersion();
		AbstractLeekBlock initialBlock = mainblock.getWordCompiler().getCurrentBlock();
		mainblock.getWordCompiler().setCurrentBlock(this);
		var iteratorVariable = mainblock.getWordCompiler().getCurrentBlock().getVariable(mIterator.getWord(), false);
		var iteratorKeyVariable = mainblock.getWordCompiler().getCurrentBlock().getVariable(mKeyIterator.getWord(), false);
		if (iteratorVariable == null || iteratorKeyVariable == null) throw new Unsupported("itérateur inconnu");

		writer.line(getLocation());
		writer.openScope();
		var end = writer.newLabel();
		var ar = writer.foreachContainer(version < 2 ? writer.compileLoad(mainblock, mArray) : writer.expr(mainblock, mArray), mArray.getOperations(), end);
		var key = foreachSlot(mainblock, writer, mIsKeyDeclaration, iteratorKeyDeclaration, mKeyIterator, iteratorKeyVariable, version);
		var value = foreachSlot(mainblock, writer, mIsDeclaration, iteratorDeclaration, mIterator, iteratorVariable, version);
		var test = writer.newLabel();
		JExpr keyValue, valueValue;
		if (ForeachBlock.isIndexed(mainblock, mArray)) {
			var loop = writer.foreachIndexed(ar);
			writer.foreachIndexedTest(loop, test, end);
			var entry = writer.foreachIndexedEntry(loop);
			keyValue = writer.foreachIndexedKey(loop, entry);
			valueValue = writer.foreachIndexedEntryValue(loop, entry);
		} else {
			var entry = writer.foreachNext(writer.foreachIterator(ar), test, end);
			keyValue = new JExpr.Call(new JExpr.Read(entry), "getKey", List.of());
			valueValue = new JExpr.Call(new JExpr.Read(entry), "getValue", List.of());
		}
		if (key.box()) {
			writer.emitStatement(new JExpr.Call(new JExpr.Read(key.slot()), "set", List.of(keyValue)));
			// v1 : une clé capturée compte son opération même par référence (le Java teste la capture d'abord)
			boolean captured = iteratorKeyVariable.getDeclaration() != null && iteratorKeyVariable.getDeclaration().isCaptured();
			if (version < 2 && (!mKeyReference || captured)) writer.counter(1);
		} else {
			if (version >= 4) keyValue = writer.castObject(iteratorKeyVariable.getType().getJavaName(version), keyValue);
			else if (mIsKeyDeclaration) keyValue = writer.castObject(iteratorKeyDeclaration.getVariable().getType().getJavaName(version), keyValue);
			writer.emitStatement(new JExpr.Assign(key.slot(), keyValue));
		}
		if (value.box()) {
			writer.emitStatement(new JExpr.Call(new JExpr.Read(value.slot()), "set", List.of(valueValue)));
			if (version < 2 && !mValueReference) writer.counter(1);
		}
		else writer.emitStatement(new JExpr.Assign(value.slot(), writer.castObject(iteratorVariable.getType().getJavaName(version), valueValue)));
		mainblock.getWordCompiler().setCurrentBlock(initialBlock);
		writer.counter(1);

		writer.pushLoop(new BytecodeWriter.Loop(end, test));
		writeBlockBytecode(mainblock, writer);
		writer.popLoop();
		if (writer.isAlive()) writer.goto_(test);
		writer.bind(end);
		writer.closeScope();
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

	@Override
	public Location getLocation() {
		return token.getLocation();
	}

	@Override
	public int getNature() {
		// TODO Auto-generated method stub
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
