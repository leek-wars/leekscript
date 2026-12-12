package leekscript.compiler;

import leekscript.runner.Session;

/**
 * `tests` : compilation des tests d'un module de test (TestRunner, lanceur de tests du générateur),
 * jamais d'une IA de combat. Elle seule ouvre les dépendances de test d'un package
 * (`depends test`, cf Package#getTestDepends) à une entrée de son dossier `test/`. L'analyse de
 * l'éditeur (IACompiler#analyze) tourne aussi en mode test : un module de `test/` qui importe une
 * dépendance de test y est sans erreur, mais refusé (TEST_DEPENDENCY_OUTSIDE_TESTS) si on le
 * choisit comme IA de combat.
 *
 * `enableRAM` : suivi de la RAM de l'IA (une référence faible par conteneur alloué) et sa limite.
 * Coupé, comme `enableOperations`, pour mesurer ou exécuter un programme en local (ligne de commande,
 * banc), jamais pour une IA de combat.
 */
public record Options(int version, boolean strict, boolean useCache, boolean enableOperations, Session session, boolean useExtra, boolean tests, boolean enableRAM) {

	public Options(int version, boolean strict, boolean useCache, boolean enableOperations, Session session, boolean useExtra) {
		this(version, strict, useCache, enableOperations, session, useExtra, false, true);
	}
	public Options() {
		this(LeekScript.LATEST_VERSION, false, false, false, null, true);
	}
	public Options(boolean operations) {
		this(LeekScript.LATEST_VERSION, false, false, operations, null, true);
	}
	public Options(Session session) {
		this(LeekScript.LATEST_VERSION, false, true, true, session, true);
	}

	/** Les mêmes options, pour compiler des tests. */
	public Options forTests() {
		return tests ? this : new Options(version, strict, useCache, enableOperations, session, useExtra, true, enableRAM);
	}
}
