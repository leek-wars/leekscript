package test;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.lang.ref.Reference;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import leekscript.compiler.bytecode.BytecodeBackend;
import leekscript.compiler.AIFile;
import leekscript.compiler.LeekScript;
import leekscript.compiler.Options;
import leekscript.compiler.AnalyzeError.AnalyzeErrorLevel;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.runner.AI;
import leekscript.runner.LeekRunException;
import leekscript.common.Error;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class TestCommon {

	// Les tests couvrent aussi les versions pas encore publiques (`// @version:5`), sauf pour un
	// propriétaire réservé qui sert à tester le refus (réglage global : tests en parallèle)
	public static final int NO_UNRELEASED_ACCESS = 424242;

	static {
		openUnreleasedVersions();
	}

	public static void openUnreleasedVersions() {
		LeekScript.setUnreleasedAccess(owner -> owner != NO_UNRELEASED_ACCESS);
	}

	private static final AtomicInteger aiFileId = new AtomicInteger(990000);

	/** Une IA prête à compiler, pour les tests de l'éditeur (survol, complétion). */
	static AIFile aiFile(String name, String code) {
		var ai = aiFileId.incrementAndGet();
		var file = new AIFile(name, code, System.currentTimeMillis(), 4, ai, false);
		file.setJavaClass("AI_" + ai);
		file.setRootClass("AI");
		file.setId(ai);
		return file;
	}

	private static String GREEN_BOLD = "\033[1;32m";
	private static String C_RED = "\033[1;31m";
	private static String END_COLOR = "\033[0m";
	private static String C_PINK = "\033[1;95m";
	private static String C_GREY = "\033[0;90m";

	private static AtomicInteger tests = new AtomicInteger();
	private static AtomicInteger success = new AtomicInteger();
	private static AtomicInteger disabled = new AtomicInteger();
	private static AtomicLong analyze_time = new AtomicLong();
	private static AtomicLong compile_time = new AtomicLong();
	// private static long load_time = 0;
	private static AtomicLong execution_time = new AtomicLong();
	private static ArrayList<Long> operationsReference = new ArrayList<>();
	private static List<Long> operations = Collections.synchronizedList(new ArrayList<>());

	private static List<String> failedTests = new CopyOnWriteArrayList<>();
	/** `-Dleekscript.bytecode.diff` : chaque cas compilé et exécuté par javac puis par le backend bytecode, comparés. */
	private static final boolean DIFFERENTIAL = System.getProperty("leekscript.bytecode.diff") != null;
	private static final java.util.concurrent.atomic.AtomicInteger bytecodeCompared = new java.util.concurrent.atomic.AtomicInteger();
	private static List<String> disabledTests = new CopyOnWriteArrayList<>();
	/**
	 * `-Dleekscript.opsTrace=<fichier>` : chaque cas est rejoué sous une série de limites d'opérations, et
	 * chaque exécution note l'erreur, sa position, le compteur, les logs et les globales. Deux passes (deux
	 * compilateurs) donnent deux fichiers à trier puis comparer : le dépassement doit tomber au même endroit.
	 */
	private static final String OPS_TRACE = System.getProperty("leekscript.opsTrace");
	private static FileWriter opsTraceWriter;

	public static class Case {
		String code;
		boolean enabled = true;
		int version_min = 1;
		int version_max = LeekScript.MAX_VERSION;
		long maxOperations = Long.MAX_VALUE;
		long maxRAM = AI.MAX_RAM;
		boolean debug = false;
		boolean strict = false;

		public Case(String code, boolean enabled) {
			this.code = code;
			this.enabled = enabled;
		}

		public Case(String code, boolean enabled, int version_min, int version_max) {
			this.code = code;
			this.enabled = enabled;
			this.version_min = version_min;
			this.version_max = version_max;
		}

		public Case(String code, boolean enabled, int version_min, int version_max, boolean strict) {
			this.code = code;
			this.enabled = enabled;
			this.version_min = version_min;
			this.version_max = version_max;
			this.strict = strict;
		}

		public String equals(String expected) {
			return run(new Checker() {
				public boolean check(Result result) {
					return result.result.equals(expected);
				}
				public String getExpected() { return expected; }
				public String getResult(Result result) { return result.result; }
			});
		}

		public String error(Error type) {
			return errorWith(type, (String[]) null);
		}

		/**
		 * Erreur refusée à L'ANALYSE (donc soulignée dans l'éditeur), et pas
		 * seulement levée au runtime : `error()` accepte les deux, ce qui ne
		 * distingue pas un diagnostic manquant d'un diagnostic présent.
		 */
		public String compileError(Error type) {
			return run(new Checker() {
				public boolean check(Result result) {
					// Une erreur d'analyse fait échouer la compilation : pas d'AI produite
					return result.ai == null && result.error == type;
				}
				public String getExpected() { return "compile error " + type.name(); }
				public String getResult(Result result) {
					if (result.ai == null && result.error != Error.NONE) return "compile error " + result.error.name();
					if (result.error != Error.NONE) return "runtime error " + result.error.name();
					return "no error";
				}
			});
		}

		// parameters == null : seul le type est vérifié
		public String errorWith(Error type, String... parameters) {
			return run(new Checker() {
				public boolean check(Result result) {
					if (result.error != null) {
						return result.error == type && (parameters == null || Arrays.equals(result.parameters, parameters));
					} else if (result.ai != null) {
						var errors = result.ai.getFile().getErrors();
						return errors.size() > 0 && errors.get(0).level == AnalyzeErrorLevel.ERROR && errors.get(0).error == type
							&& (parameters == null || Arrays.equals(errors.get(0).parameters, parameters));
					}
					return false;
				}
				public String getExpected() { return "error " + type.name() + (parameters == null ? "" : " " + Arrays.toString(parameters)); }
				public String getResult(Result result) {
					if (result.error != null) {
						return "error " + result.error.name() + " " + Arrays.toString(result.parameters);
					} else if (result.ai != null) {
						var errors = result.ai.getFile().getErrors();
						if (errors.size() > 0) return "error " + errors.get(0).error.name() + " " + Arrays.toString(errors.get(0).parameters);
					}
					return "no error";
				}
			});
		}

		/**
		 * Comme {@link #error(Error)}, mais vérifie aussi les paramètres du message.
		 * Utile quand c'est le CONTENU qui compte : le nom de remplacement affiché par
		 * REMOVED_FUNCTION_REPLACEMENT doit être une forme réellement valide à la version
		 * compilée, pas un identifiant lui-même retiré.
		 */
		public String error(Error type, String... expectedParameters) {
			return run(new Checker() {
				private Object[] parametersOf(Result result) {
					// Selon le chemin de remontée, les paramètres arrivent soit sur le Result,
					// soit seulement sur l'AnalyzeError du fichier : on prend le premier non vide.
					if (result.error != null && result.parameters != null && result.parameters.length > 0) {
						return result.parameters;
					}
					if (result.ai != null) {
						var errors = result.ai.getFile().getErrors();
						if (errors.size() > 0 && errors.get(0).parameters != null) return errors.get(0).parameters;
					}
					return result.error != null ? result.parameters : null;
				}
				public boolean check(Result result) {
					var parameters = parametersOf(result);
					if (parameters == null) return false;
					if (result.error != null) {
						if (result.error != type) return false;
					} else if (result.ai != null) {
						var errors = result.ai.getFile().getErrors();
						if (errors.size() == 0 || errors.get(0).level != AnalyzeErrorLevel.ERROR || errors.get(0).error != type) return false;
					} else {
						return false;
					}
					for (var expected : expectedParameters) {
						boolean found = false;
						for (var parameter : parameters) {
							if (expected.equals(String.valueOf(parameter))) { found = true; break; }
						}
						if (!found) return false;
					}
					return true;
				}
				public String getExpected() { return "error " + type.name() + " " + Arrays.toString(expectedParameters); }
				public String getResult(Result result) {
					var parameters = parametersOf(result);
					return "error " + type.name() + " " + Arrays.toString(parameters);
				}
			});
		}

		public String warning(Error type) {
			return run(new Checker() {
				public boolean check(Result result) {
					if (result.ai != null) {
						var errors = result.ai.getFile().getErrors();
						return errors.size() > 0 && errors.get(0).level == AnalyzeErrorLevel.WARNING && errors.get(0).error == type;
					}
					return false;
				}
				public String getExpected() { return "warning " + type.name(); }
				public String getResult(Result result) {
					if (result.ai != null) {
						var errors = result.ai.getFile().getErrors();
						if (errors.size() > 0) return "warning " + errors.get(0).error.name();
					}
					if (result.error != Error.NONE) {
						return result.error.name();
					}
					return "no warning";
				}
			});
		}

		/** Exactement `count` diagnostics, tous des avertissements `type`. */
		public String warnings(Error type, int count) {
			return run(new Checker() {
				public boolean check(Result result) {
					if (result.ai == null) return false;
					var errors = result.ai.getFile().getErrors();
					return errors.size() == count && errors.stream().allMatch(e -> e.level == AnalyzeErrorLevel.WARNING && e.error == type);
				}
				public String getExpected() { return count + " × warning " + type.name(); }
				public String getResult(Result result) {
					if (result.ai == null) return result.error.name();
					return result.ai.getFile().getErrors().stream().map(e -> e.level + " " + e.error.name()).toList().toString();
				}
			});
		}

		public String noWarning() {
			return run(new Checker() {
				public boolean check(Result result) {
					if (result.ai != null) {
						var errors = result.ai.getFile().getErrors();
						return errors.isEmpty();
					}
					return result.error == Error.NONE;
				}
				public String getExpected() { return "no warning"; }
				public String getResult(Result result) {
					if (result.ai != null) {
						var errors = result.ai.getFile().getErrors();
						if (errors.size() > 0) return errors.get(0).level + " " + errors.get(0).error.name();
					}
					if (result.error != Error.NONE) {
						return result.error.name();
					}
					return "no warning";
				}
			});
		}

		public String any_error() {
			return run(new Checker() {
				public boolean check(Result result) {
					return result.error != Error.NONE;
				}
				public String getExpected() { return "no error"; }
				public String getResult(Result result) { return result.error.name(); }
			});
		}

		/** Vérifie qu'une erreur a été LOGGÉE au runtime (addSystemLog), p. ex. VALUE_IS_NOT_AN_ARRAY en v3+. */
		public String logsError(Error type) {
			return run(logChecker(type, true));
		}

		/** Vérifie qu'une erreur n'a PAS été loggée au runtime (côté v1-2 silencieux). */
		public String doesNotLog(Error type) {
			return run(logChecker(type, false));
		}

		private Checker logChecker(Error type, boolean shouldLog) {
			return new Checker() {
				public boolean check(Result result) { return result.loggedErrors.contains(type.ordinal()) == shouldLog; }
				public String getExpected() { return (shouldLog ? "logs " : "no log of ") + type.name(); }
				public String getResult(Result result) { return "logged ordinals " + result.loggedErrors; }
			};
		}

		public void almost(double expected) {
			almost(expected, 1e-10);
		}

		public void almost(double expected, double delta) {
			run(new Checker() {
				public boolean check(Result result) {
					try {
						double r = Double.parseDouble(result.result);
						return Math.abs(r - expected) < delta;
					} catch (Exception e) {
						return false;
					}
				}
				public String getExpected() { return String.valueOf(expected); }
				public String getResult(Result result) { return result.result; }
			});
		}

		public void ops(long ops) {
			run(new Checker() {
				public boolean check(Result result) {
					return result.operations == ops;
				}
				public String getExpected() { return String.valueOf(ops); }
				public String getResult(Result result) { return String.valueOf(result.operations); }
			});
		}

		public String run(Checker checker) {
			if (!enabled) {
				disabled.incrementAndGet();
				var s = C_PINK + "[DISA] " + END_COLOR + "[v" + version_min + "-" + version_max + "] " + code;
				System.out.println(s);
				disabledTests.add(s);
				return "disabled";
			}
			for (int v = version_min; v <= version_max - 1; ++v) {
				// v3 n'a que des bascules `>= 3` (jamais `== 3`) : son comportement est
				// identique à v4. Quand v3 n'est qu'une version intermédiaire d'une plage,
				// l'itération v4 co-couvre exactement ce que v3 vérifierait, on la saute donc
				// pour accélérer la suite. Les tests v3-exact (min == max == 3) passent par
				// run_version(version_max) ci-dessous et restent exécutés.
				if (v == 3) continue;
				run_version(v, checker);
			}
			return run_version(version_max, checker);
		}

		private Execution execute(int version) {
			int aiID = 0;
			String errorLocation = null;
			Result result;
			long compile_time = 0;
			long ops = 0;
			AI ai = null;
			List<String> ramErrors = List.of();
			var options = new Options(version, strict, this.debug, true, null, true);
			long t = System.nanoTime();
			try {
				boolean is_file = code.contains(".leek");

				ai = is_file ? LeekScript.compileFile(code, "AI", options) : LeekScript.compileSnippet(code, "AI", options);
				ai.init();
				if (DIFFERENTIAL) {
					// Même tirage pour les deux backends
					ai.getRandom().seed(42);
				}
				ai.staticInit();
				ai.resetCounter();
				aiID = ai.getId();

				compile_time = ai.getCompileTime() / 1000000;
				TestCommon.analyze_time.addAndGet(ai.getAnalyzeTime() / 1000000);
				TestCommon.compile_time.addAndGet(ai.getCompileTime() / 1000000);
				// TestCommon.load_time += ai.getLoadTime() / 1000000;

				ai.maxOperations = this.maxOperations;
				ai.maxRAM = this.maxRAM;

				// Capture des erreurs loggées au runtime : on remplace le stream par défaut
				// (System.out) du BasicAILog par un collecteur de la clé d'erreur (index 3).
				final var loggedErrors = new ArrayList<Integer>();
				ai.getLogs().setStream(a -> {
					if (a.size() > 3 && a.get(3).isNumber()) loggedErrors.add(a.get(3).intValue());
				});

				t = System.nanoTime();
				var v = ai.runIA();
				long exec_time = (System.nanoTime() - t) / 1000;
				TestCommon.execution_time.addAndGet(exec_time / 1000);

				ops = ai.operations();

				var vs = ai.export(v, new HashSet<>());
				result = new Result(vs, ai, Error.NONE, new String[0], ops, exec_time);
				// RAM de chaque conteneur v4 vivant = son coût réel (cf. RamInvariant), `v` gardé vivant jusque-là
				ramErrors = RamInvariant.violations(ai);
				Reference.reachabilityFence(v);
				result.loggedErrors = loggedErrors;

			} catch (LeekCompilerException e) {
				// e.printStackTrace();
				// System.out.println("Error = " + e.getError());
				result = new Result(e.getError().toString() + " " + Arrays.toString(e.getParameters()), ai, e.getError(), e.getParameters(), 0, 0);
			} catch (LeekRunException e) {
				long exec_time = (System.nanoTime() - t) / 1000;
				if (DIFFERENTIAL) errorLocation = ai.getErrorMessage(e);
				result = new Result(e.getError().toString(), ai, e.getError(), new String[0], ai.getOperations(), exec_time);
			} catch (Throwable e) {
				if (ai != null) {
					var error = ai.throwableToError(e);
					result = new Result(error.type.toString(), ai, error.type, error.parameters, 0, 0);
				} else {
					e.printStackTrace(System.out);
					result = new Result("unknown error!", ai, Error.UNKNOWN_ERROR, new String[0], 0, 0);
				}
			}

			boolean bytecode = ai != null && ai.getFile() != null && ai.getFile().getCompiledCode() != null && ai.getFile().getCompiledCode().isBytecode();
			long ram = ai != null ? ai.getUsedRAM() - ai.getCodeRAM() : 0;
			return new Execution(result, ramErrors, aiID, compile_time, ops, ram, errorLocation, bytecode);
		}

		private static long usedRAM(AI ai) {
			return ai != null ? ai.getUsedRAM() - ai.getCodeRAM() : 0;
		}

		private static String withoutSnippetId(String s) {
			return s == null ? null : s.replaceAll("<snippet \\d+>", "<snippet>");
		}

		private void compareBackends(int version, Execution javac, Execution bytecode) {
			bytecodeCompared.incrementAndGet();
			var a = javac.result();
			var b = bytecode.result();
			var diffs = new ArrayList<String>();
			// Chaque compilation d'un snippet a son numéro : `<snippet N>` diffère sans que le code y soit pour rien
			if (!java.util.Objects.equals(withoutSnippetId(a.result), withoutSnippetId(b.result))) diffs.add("résultat " + a.result + " / " + b.result);
			if (a.error != b.error) diffs.add("erreur " + a.error + " / " + b.error);
			// Deux OUT_OF_MEMORY : le bytecode n'a pas la taille de celui de javac, la RAM du code non plus,
			// donc la limite tombe à un autre moment de l'exécution
			boolean outOfMemory = a.error == Error.OUT_OF_MEMORY && b.error == Error.OUT_OF_MEMORY;
			if (a.operations != b.operations && !outOfMemory) diffs.add("opérations " + a.operations + " / " + b.operations);
			if (javac.ram() != bytecode.ram() && !outOfMemory) {
				// La RAM d'un objet ramassé est rendue au passage du GC : relue après un GC des deux côtés
				System.gc();
				try { Thread.sleep(20); } catch (InterruptedException e) {}
				long ramA = usedRAM(a.ai), ramB = usedRAM(b.ai);
				if (ramA != ramB) diffs.add("RAM hors code " + ramA + " / " + ramB);
			}
			if (!a.loggedErrors.equals(b.loggedErrors)) diffs.add("erreurs loggées " + a.loggedErrors + " / " + b.loggedErrors);
			if (!java.util.Objects.equals(withoutSnippetId(javac.errorLocation()), withoutSnippetId(bytecode.errorLocation()))) diffs.add("position d'erreur " + javac.errorLocation() + " / " + bytecode.errorLocation());
			if (diffs.isEmpty()) return;
			var err = C_RED + "[DIFF] " + END_COLOR + "[v" + version + "]" + (strict ? "[strict]" : "") + " " + code + " : javac / bytecode : " + String.join(", ", diffs);
			System.out.println(err);
			failedTests.add(err);
		}

		/** Une compilation et une exécution du cas, et ce que le mode différentiel compare. */
		private record Execution(Result result, List<String> ramErrors, int aiID, long compileTime, long ops, long ram, String errorLocation, boolean bytecode) {}

		public String run_version(int version, Checker checker) {
			tests.incrementAndGet();
			Execution execution;
			if (DIFFERENTIAL) {
				// Les deux backends sur le même cas : javac puis bytecode, comparés quand le second a servi
				BytecodeBackend.override.set(false);
				var javac = execute(version);
				BytecodeBackend.override.set(true);
				execution = execute(version);
				BytecodeBackend.override.remove();
				if (execution.bytecode()) compareBackends(version, javac, execution);
			} else {
				execution = execute(version);
			}
			var result = execution.result();
			var ramErrors = execution.ramErrors();
			int aiID = execution.aiID();
			long compile_time = execution.compileTime();
			long ops = execution.ops();

			if (checker.check(result) && ramErrors.isEmpty()) {
				int ops_per_ms = (int) Math.round(1000 * (double) result.operations / result.exec_time);
				System.out.println(GREEN_BOLD + " [OK]  " + END_COLOR + "[v" + version + "]" + (strict ? "[strict]" : "") + " " + code + " === " + checker.getResult(result) + "	" + C_GREY + compile_time + "ms + " + fn(result.exec_time) + "µs" + ", " + fn(result.operations) + " ops, " + ops_per_ms + " ops/ms" + END_COLOR);
				success.incrementAndGet();
				// assertTrue(true, "Test");
			} else {
				var got = ramErrors.isEmpty() ? checker.getResult(result) : "RAM " + ramErrors.size() + " " + ramErrors.subList(0, Math.min(3, ramErrors.size()));
				var err = C_RED + "[FAIL] " + END_COLOR + "[v" + version + "]" + (strict ? "[strict]" : "") + " " + code + " =/= " + checker.getExpected() + " got " + got + "\n" +
				"ai/AI_" + aiID + ".java";
				System.out.println(err);
				failedTests.add(err);
				// assertEquals(checker.getExpected(), checker.getResult(result), code);
			}

			operations.add(ops);
			if (OPS_TRACE != null) traceOperations(version, result.operations, result.exec_time);

			return result.result;
		}

		/** Une ligne du mode -Dleekscript.opsTrace par limite d'opérations (cf OPS_TRACE). */
		private void traceOperations(int version, long total, long micros) {
			var lines = new ArrayList<String>();
			var key = "v" + version + (strict ? "s" : "") + " " + Integer.toHexString(code.hashCode()) + " " + code.replace("\n", " ").substring(0, Math.min(60, code.length())).replace("\n", " ");
			try {
				var options = new Options(version, strict, false, true, null, true);
				AI model = code.contains(".leek") ? LeekScript.compileFile(code, "AI", options) : LeekScript.compileSnippet(code, "AI", options);
				var limits = new java.util.TreeSet<Long>();
				long top = Math.min(total, this.maxOperations);
				// Un cas lent (gros tableaux, limite de RAM) : quelques limites seulement
				int steps = micros > 20_000 ? 6 : 40;
				for (long l = 1; l <= Math.min(top, steps); l++) limits.add(l);
				for (int k = 1; k <= steps && top > steps; k++) limits.add(steps + (top - steps) * k / steps);
				limits.add(top + 1);
				for (long limit : limits) {
					lines.add(key + " L=" + limit + " " + traceRun(model, limit));
				}
			} catch (Throwable e) {
				lines.add(key + " compile " + e.getClass().getSimpleName());
			}
			synchronized (TestCommon.class) {
				try {
					if (opsTraceWriter == null) opsTraceWriter = new FileWriter(OPS_TRACE);
					for (var line : lines) opsTraceWriter.write(line + "\n");
					opsTraceWriter.flush();
				} catch (IOException e) {
					throw new RuntimeException(e);
				}
			}
		}

		private String traceRun(AI model, long limit) {
			AI ai;
			try {
				ai = model.getClass().getDeclaredConstructor().newInstance();
				ai.setFile(model.getFile());
				ai.setId(model.getId());
			} catch (Throwable e) {
				return "instance " + e.getClass().getSimpleName();
			}
			var logs = new ArrayList<String>();
			String outcome;
			try {
				ai.init();
				ai.getRandom().seed(42);
				ai.staticInit();
				ai.resetCounter();
				ai.maxOperations = limit;
				ai.maxRAM = this.maxRAM;
				ai.getLogs().setStream(a -> logs.add(a.toString()));
				var v = ai.runIA();
				outcome = "ok ops=" + ai.operations() + " r=" + Integer.toHexString(String.valueOf(ai.export(v, new HashSet<>())).hashCode());
			} catch (LeekRunException e) {
				String location;
				try {
					location = ai.getErrorMessage(e);
				} catch (Throwable t) {
					location = "?";
				}
				outcome = e.getError() + " ops=" + ai.getOperations() + " at=" + String.valueOf(location).replace("\n", " | ").replaceAll("<snippet \\d+>", "<snippet>");
			} catch (Throwable e) {
				outcome = "throw " + ai.throwableToError(e).type + " ops=" + ai.getOperations();
			}
			return outcome + " logs=" + Integer.toHexString(logs.toString().replaceAll("<snippet \\d+>", "<snippet>").hashCode()) + "/" + logs.size() + " globals=" + globals(ai);
		}

		/** Les globales de l'IA (champs g_*) : ce qu'un tour suivant verrait. */
		private static String globals(AI ai) {
			var sb = new StringBuilder();
			for (var field : ai.getClass().getDeclaredFields()) {
				if (!field.getName().startsWith("g_")) continue;
				try {
					field.setAccessible(true);
					var value = field.get(ai);
					String text;
					if (value == null || value instanceof Number || value instanceof Boolean || value instanceof String) text = String.valueOf(value);
					else {
						try {
							text = String.valueOf(ai.export(value, new HashSet<>()));
						} catch (Throwable t) {
							text = value.getClass().getSimpleName();
						}
					}
					sb.append(field.getName()).append('=').append(text).append(';');
				} catch (Throwable e) {
					sb.append(field.getName()).append("=?;");
				}
			}
			return Integer.toHexString(sb.toString().hashCode());
		}

		public Case max_ops(long ops) {
			this.maxOperations = ops;
			return this;
		}

		public Case max_ram(long ram) {
			this.maxRAM = ram;
			return this;
		}

		public Case debug() {
			this.debug = true;
			return this;
		}

		/**
		 * Cape la plage de versions à l'exécution, p. ex. `code("sqrt(x)").maxVersion(4)`
		 * pour un test qui n'a plus de sens en v5 (forme libre retirée). Évite de devoir
		 * échanger le helper (`code` -> `code_v1_4`) ou d'inventer un `code_vX_Y` par plage.
		 */
		public Case maxVersion(int version) {
			this.version_max = version;
			return this;
		}

		public Case minVersion(int version) {
			this.version_min = version;
			return this;
		}
	}

	public static class Result {
		String result;
		AI ai;
		Error error;
		Object[] parameters;
		long operations;
		long exec_time;
		// Ordinaux des erreurs loggées au runtime (addSystemLog), p. ex. VALUE_IS_NOT_AN_ARRAY
		// en v3+ : ce ne sont ni des erreurs d'analyse ni des exceptions, juste des logs.
		List<Integer> loggedErrors = Collections.emptyList();

		public Result(String result, AI ai, Error error, Object[] parameters, long operations, long exec_time) {
			this.result = result;
			this.ai = ai;
			this.operations = operations;
			this.exec_time = exec_time;
			this.error = error;
			this.parameters = parameters;
		}
	}

	public static interface Checker {
		public boolean check(Result result);

		public String getResult(Result result);

		public String getExpected();
	}

	public Case code(String code) {
		return new Case(code, true);
	}
	public Case code_strict(String code) {
		return new Case(code, true, 1, LeekScript.MAX_VERSION, true);
	}
	// Variantes capées à v4 (formes libres stdlib supprimées en v5).
	public Case code_strict_v1_4(String code) {
		return new Case(code, true, 1, 4, true);
	}
	public Case code_strict_v2_4(String code) {
		return new Case(code, true, 2, 4, true);
	}
	public Case code_v3_4(String code) {
		return new Case(code, true, 3, 4);
	}
	public Case file_v1_4(String code) {
		return new Case(code, true, 1, 4);
	}
	public Case file_v2_4(String code) {
		return new Case(code, true, 2, 4);
	}
	public Case file_v4(String code) {
		return new Case(code, true, 4, 4);
	}
	public Case file(String code) {
		return new Case(code, true);
	}
	public Case file_v1(String code) {
		return new Case(code, true, 1, 1);
	}
	public Case file_v2_(String code) {
		return new Case(code, true, 2, LeekScript.MAX_VERSION);
	}
	public Case file_v3(String code) {
		return new Case(code, true, 3, 3);
	}
	public Case file_v4_(String code) {
		return new Case(code, true, 4, LeekScript.MAX_VERSION);
	}
	public Case DISABLED_file(String code) {
		return new Case(code, false);
	}
	public Case DISABLED_file_v2_(String code) {
		return new Case(code, false, 2, LeekScript.MAX_VERSION);
	}
	public Case code_v1(String code) {
		return new Case(code, true, 1, 1);
	}
	public Case code_strict_v1(String code) {
		return new Case(code, true, 1, 1, true);
	}
	public Case code_v1_2(String code) {
		return new Case(code, true, 1, 2);
	}
	public Case code_v1_3(String code) {
		return new Case(code, true, 1, 3);
	}
	public Case code_v2(String code) {
		return new Case(code, true, 2, 2);
	}
	public Case code_v2_(String code) {
		return new Case(code, true, 2, LeekScript.MAX_VERSION);
	}
	public Case code_strict_v2_(String code) {
		return new Case(code, true, 2, LeekScript.MAX_VERSION, true);
	}
	public Case code_v2_3(String code) {
		return new Case(code, true, 2, 3);
	}
	public Case code_v2_4(String code) {
		return new Case(code, true, 2, 4);
	}
	public Case code_v3(String code) {
		return new Case(code, true, 3, 3);
	}
	public Case code_v3_(String code) {
		return new Case(code, true, 3, LeekScript.MAX_VERSION);
	}
	public Case code_v1_4(String code) {
		return new Case(code, true, 1, 4);
	}
	public Case code_v4(String code) {
		return new Case(code, true, 4, 4);
	}
	public Case code_v4_(String code) {
		return new Case(code, true, 4, LeekScript.MAX_VERSION);
	}
	public Case code_strict_v4_(String code) {
		return new Case(code, true, 4, LeekScript.MAX_VERSION, true);
	}
	public Case code_strict_v4(String code) {
		return new Case(code, true, 4, 4, true);
	}
	public Case code_v5(String code) {
		return new Case(code, true, 5, 5);
	}
	public Case code_v5_(String code) {
		return new Case(code, true, 5, LeekScript.MAX_VERSION);
	}
	public Case code_strict_v5_(String code) {
		return new Case(code, true, 5, LeekScript.MAX_VERSION, true);
	}
	public Case DISABLED_code_v4_(String code) {
		return new Case(code, false, 4, LeekScript.MAX_VERSION);
	}
	public Case DISABLED_code(String code) {
		return new Case(code, false);
	}
	public Case DISABLED_code_v1(String code) {
		return new Case(code, false, 1, 1);
	}
	public Case DISABLED_code_v2_(String code) {
		return new Case(code, false, 2, LeekScript.MAX_VERSION);
	}

	public void section(String title) {
		System.out.println("========== " + title + " ==========");
	}
	public void header(String title) {
		System.out.println("================================================");
		System.out.println("========== " + title + " ==========");
		System.out.println("================================================");
	}

	public static void summary() {
		int t = tests.get(), s = success.get(), d = disabled.get();
		long at = analyze_time.get(), ct = compile_time.get(), et = execution_time.get();
		System.out.println("================================================");
		System.out.println(s + " / " + t + " tests passed, " + (t - s) + " errors, " + d + " disabled");
		if (DIFFERENTIAL) System.out.println(bytecodeCompared.get() + " cas comparés javac / bytecode");
		System.out.println("Total time: " + fn(at + ct + et) + " ms"
			+ " = Analyze: " + fn(at) + " ms"
			+ " + Compile: " + fn(ct) + " ms"
			+ " + Execution: " + fn(et) + " ms");
		System.out.println("================================================");

		for (String test : disabledTests) {
			System.out.println(test);
		}
		for (String test : failedTests) {
			System.out.println(test);
		}
		assertEquals(t, s, "Some tests failed");
	}

	public static String fn(long n) {
		DecimalFormat formatter = (DecimalFormat) NumberFormat.getInstance(Locale.US);
		DecimalFormatSymbols symbols = formatter.getDecimalFormatSymbols();

		symbols.setGroupingSeparator(' ');
		formatter.setDecimalFormatSymbols(symbols);
		return formatter.format(n);
	}
	public static void ouputOperationsFile() {
		try {
			FileWriter myWriter = new FileWriter("opérations.txt");
			for (Long ops : operations) {
				myWriter.write(String.valueOf(ops) + "\n");
			}
			myWriter.close();
			System.out.println("opérations.txt written");
		} catch (IOException e) {
			System.out.println("An error occurred.");
			e.printStackTrace();
		}
	}
	public static void loadReferenceOperations() {
		BufferedReader reader;
		try {
			reader = new BufferedReader(new FileReader("opérations_v1.txt"));
			String line = reader.readLine();
			while (line != null) {
				operationsReference.add(Long.parseLong(line));
				line = reader.readLine();
			}
			System.out.println(operationsReference.size() + " test operations references loaded.");
			reader.close();
		} catch (IOException e) {
			e.printStackTrace();
		}
	}
}
