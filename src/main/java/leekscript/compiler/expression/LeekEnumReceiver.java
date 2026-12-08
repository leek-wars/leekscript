package leekscript.compiler.expression;

import java.util.List;

import leekscript.common.Type;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.Location;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;
import leekscript.compiler.instruction.ClassDeclarationInstruction;

/**
 * v5 : receveur d'un appel de méthode déclarée dans une enum, `c.m()`. La valeur `c` (un entier
 * ou une chaîne) est remplacée par l'objet unique de sa constante (ClassLeekValue.enumObject), une
 * instance de la classe Java de l'enum : l'appel suit alors le chemin d'une méthode de classe, et
 * `this` y relit la valeur. L'objet ne sort jamais de l'appel.
 */
public class LeekEnumReceiver extends Expression {

	private final Expression value;
	private final ClassDeclarationInstruction enumClass;

	public LeekEnumReceiver(Expression value, ClassDeclarationInstruction enumClass) {
		this.value = value;
		this.enumClass = enumClass;
	}

	@Override
	public int getNature() {
		return EXPRESSION;
	}

	@Override
	public Type getType() {
		return enumClass.getType();
	}

	@Override
	public ClassDeclarationInstruction getEnum() {
		return enumClass;
	}

	@Override
	public String toString() {
		return value.toString();
	}

	@Override
	public boolean validExpression(WordCompiler compiler, MainLeekBlock mainblock) throws LeekExpressionException {
		return value.validExpression(compiler, mainblock);
	}

	@Override
	public void analyze(WordCompiler compiler) {
		// La valeur est déjà analysée (cf LeekObjectAccess.analyze) ; la recherche de sa constante est facturée à l'exécution
		operations = value.getOperations();
	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		writer.addCode("((" + enumClass.getType().getJavaName(mainblock.getVersion()) + ") " + enumClass.javaClassValue(writer) + ".enumObject(");
		writer.compileConvert(mainblock, 0, value, Type.ANY, false);
		writer.addCode("))");
	}

	@Override
	public JExpr toBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		var object = new JExpr.Call(enumClass.bytecodeClassValue(writer), "enumObject", List.of(writer.compileConvert(mainblock, 0, value, Type.ANY)));
		return new JExpr.Cast(writer.javaClass(enumClass.getType()), object);
	}

	@Override
	public Location getLocation() {
		return value.getLocation();
	}
}
