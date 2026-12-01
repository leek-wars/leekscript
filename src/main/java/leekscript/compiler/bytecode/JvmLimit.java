package leekscript.compiler.bytecode;

/**
 * Le programme dépasse une limite de la JVM (chaîne littérale de plus de 65 535 octets) : il est
 * refusé avec CODE_TOO_LARGE, comme javac le refuserait.
 */
public class JvmLimit extends RuntimeException {

	public JvmLimit(String what) {
		super(what, null, false, false);
	}
}
