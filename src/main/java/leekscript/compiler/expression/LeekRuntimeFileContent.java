package leekscript.compiler.expression;

import java.util.List;

import leekscript.common.Type;
import leekscript.compiler.Hover;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.Location;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.runner.classes.SystemClass;

/**
 * Contenu d'un fichier du joueur dont le chemin est calculé (`fileRead("data/" + name)`) : lu à
 * l'exécution par AI.runtimeFileContent, relatif au fichier qui contient l'appel. Le chemin littéral,
 * lui, est lu à la compilation (LeekFileContent).
 */
public class LeekRuntimeFileContent extends Expression {

	private final Expression path;
	// Dossier absolu du fichier de l'appel (include compris), « / » final compris
	private final String callerFolder;

	public LeekRuntimeFileContent(Expression path) {
		this.path = path;
		var file = path.getLocation().getFile();
		var callerPath = SystemClass.sourcePath(file == null || file.getPath() == null ? "" : file.getPath());
		this.callerFolder = callerPath.substring(0, callerPath.lastIndexOf('/') + 1);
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
		return path.toString();
	}

	@Override
	public boolean validExpression(WordCompiler compiler, MainLeekBlock mainblock) throws LeekExpressionException {
		return path.validExpression(compiler, mainblock);
	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		writer.addCode("runtimeFileContent(" + LeekFileContent.javaString(callerFolder) + ", ");
		writer.compileConvert(mainblock, 0, path, Type.ANY, false);
		writer.addCode(")");
	}

	@Override
	public JExpr toBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		return new JExpr.Call(null, "runtimeFileContent", List.of(BytecodeWriter.longString(callerFolder), writer.compileConvert(mainblock, 0, path, Type.ANY)));
	}

	@Override
	public void analyze(WordCompiler compiler) throws LeekCompilerException {
		path.analyze(compiler);
	}

	@Override
	public Location getLocation() {
		return path.getLocation();
	}

	@Override
	public Hover hover(leekscript.compiler.Token token) {
		return path.hover(token);
	}
}
