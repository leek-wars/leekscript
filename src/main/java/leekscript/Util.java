package leekscript;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Field;
import java.lang.reflect.Member;
import java.lang.reflect.Modifier;

import java.time.Duration;

public class Util {


	public static String formatDurationNanos(long t) {
		return (t / 1_000_000) + " ms";
		// return Duration.ofNanos(t).toString().substring(2).replaceAll("(\\d[HMS])(?!$)", "$1 ").replaceAll("\\.\\d+", "").toLowerCase();
	}

	/**
	 * Sans le drapeau d'accès, Field.get/set, Method.invoke et Constructor.newInstance refont un contrôle
	 * d'accès à chaque appel (2 à 3 fois le coût de l'appel hors du code optimisé par C2). Posé seulement
	 * là où il ne change rien : un membre public d'une classe publique, déjà accessible, et pas un champ
	 * final, qui deviendrait sinon inscriptible.
	 */
	public static <T extends AccessibleObject & Member> void skipAccessCheck(T member) {
		int modifiers = member.getModifiers();
		if (!Modifier.isPublic(modifiers) || !Modifier.isPublic(member.getDeclaringClass().getModifiers())) return;
		if (member instanceof Field && Modifier.isFinal(modifiers)) return;
		member.trySetAccessible();
	}
}
