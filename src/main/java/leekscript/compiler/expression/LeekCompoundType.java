package leekscript.compiler.expression;

import leekscript.common.Type;
import leekscript.compiler.Location;
import leekscript.compiler.Token;

public class LeekCompoundType extends LeekType {

	public LeekType type1;
	public LeekType type2;

	public LeekCompoundType(LeekType type1, LeekType type2, Token pipe) {
		super(pipe);
		this.type1 = type1;
		this.type2 = type2;
		pipe.setExpression(this);
		this.type = Type.compound(type1.getType(), type2.getType());
	}

	/** `Color?`, `Color | null` : l'enum garde son nom, la valeur peut manquer. */
	@Override
	public leekscript.compiler.instruction.ClassDeclarationInstruction getEnum() {
		if (type2.getType() == leekscript.common.Type.NULL) return type1.getEnum();
		if (type1.getType() == leekscript.common.Type.NULL) return type2.getEnum();
		return null;
	}

	@Override
	public String toString() {
		return type.toString();
	}

	@Override
	public Location getLocation() {
		return new Location(this.type1.getLocation(), this.type2.getLocation());
	}
}
