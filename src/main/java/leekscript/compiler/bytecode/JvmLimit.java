package leekscript.compiler.bytecode;

/**
 * Le programme dépasse une limite de la JVM que le backend voit en écrivant (chaîne littérale de plus de
 * 65 535 octets) : il est refusé avec CODE_TOO_LARGE. Les limites que l'API Class-File signale (taille
 * de méthode, paramètres, constantes) sont reconnues à leur message, cf BytecodeBackend.jvmLimit.
 */
public class JvmLimit extends RuntimeException {

	public JvmLimit(String what) {
		super(what, null, false, false);
	}
}
