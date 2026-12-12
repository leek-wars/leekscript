package leekscript.compiler.expression;

import leekscript.compiler.AnalyzeError;
import leekscript.compiler.Complete;
import leekscript.compiler.Hover;
import leekscript.compiler.Token;
import leekscript.compiler.JavaWriter;
import leekscript.compiler.UserDispatch;
import leekscript.compiler.Location;
import leekscript.compiler.NarrowingInfo;
import leekscript.compiler.WordCompiler;
import leekscript.compiler.AnalyzeError.AnalyzeErrorLevel;
import leekscript.compiler.bloc.MainLeekBlock;
import leekscript.compiler.exceptions.LeekCompilerException;
import leekscript.compiler.expression.LeekVariable.VariableType;
import leekscript.common.ClassType;
import leekscript.common.ClassValueType;
import leekscript.common.Error;
import leekscript.common.LanguageFeature;
import leekscript.common.FunctionType;
import leekscript.common.Type;
import leekscript.runner.AI;
import leekscript.compiler.bytecode.BytecodeWriter;
import leekscript.compiler.bytecode.JExpr;
import leekscript.compiler.bytecode.Unsupported;
import java.util.List;

public class LeekObjectAccess extends Expression {

	private Expression object;
	private Token dot;
	private Token field;
	private Type type = Type.ANY;
	private Type warningType = null; // cf getWarningType
	private boolean isFinal = false;
	private boolean isLeftValue = true;
	private boolean optional = false; // accès optionnel `obj?.field`
	private LeekVariable variable;
	private ClassType resolvedOnClassType; // ClassType used for field resolution during analysis
	private boolean calledAsMethod = false; // cet accès est la cible d'un appel `obj.field(...)`

	// Signalé par LeekFunctionCall avant l'analyse : quand l'accès est appelé, un nom
	// partagé entre un champ et une méthode doit se résoudre sur la méthode.
	public void setCalledAsMethod(boolean calledAsMethod) {
		this.calledAsMethod = calledAsMethod;
	}

	// v5 (3c) : `Ns.membre` quand `object` est un namespace de module (import * as Ns).
	private leekscript.compiler.bloc.FunctionBlock namespaceFunction;
	private LeekVariable namespaceGlobal;
	private leekscript.compiler.instruction.ClassDeclarationInstruction namespaceClass;

	public leekscript.compiler.bloc.FunctionBlock getNamespaceFunction() {
		return namespaceFunction;
	}

	public LeekObjectAccess(Expression object, Token dot, Token field) {
		this(object, dot, field, false);
	}

	public LeekObjectAccess(Expression object, Token dot, Token field, boolean optional) {
		this.object = object;
		this.field = field;
		this.dot = dot;
		this.optional = optional;
		dot.setExpression(this);
		if (field != null) {
			field.setExpression(this);
		}
	}

	public boolean isOptional() {
		return optional;
	}

	@Override
	public int getNature() {
		return OBJECT_ACCESS;
	}

	@Override
	public Type getType() {
		return type;
	}

	/** Champ d'une lecture `m[k]` sous mapContainsKey (cf LeekArrayAccess.getWarningType) : son type sur la valeur sans null. */
	@Override
	public Type getWarningType() {
		return warningType != null && !optional ? warningType : type;
	}

	@Override
	public String toString() {
		return object.toString() + "." + (field != null ? field.getWord() : "");
	}

	public Expression getObject() {
		return object;
	}

	@Override
	public boolean validExpression(WordCompiler compiler, MainLeekBlock mainblock) throws LeekExpressionException {
		return object.validExpression(compiler, mainblock);
	}

	@Override
	public boolean isLeftValue() {
		return isLeftValue;
	}

	@Override
	public boolean isFinal() {
		return isFinal;
	}

	@Override
	public boolean nullable() {
		return optional || object.nullable();
	}


	@Override
	public void preAnalyze(WordCompiler compiler) throws LeekCompilerException {

		object.preAnalyze(compiler);

		if (field != null && field.getWord().equals("class")) {
			return; // .class is available everywhere
		}
	}

	@Override
	public void analyze(WordCompiler compiler) throws LeekCompilerException {

		// System.out.println("oa " + getString());
		warningType = null;
		object.analyze(compiler);
		operations = 1 + object.operations;

		// Expression incomplète
		if (field == null) return;

		// v5 : méthode d'une valeur d'enum, déclarée (`c.isRed()`, appelée sur l'objet de sa constante)
		// ou de l'API (`c.name()`), et fonction de l'API de l'enum (`Color.values()`) : cf LeekFunctionCall
		if (calledAsMethod && compiler.getMainBlock().hasEnums()) {
			var valueEnum = object.getEnum();
			if (valueEnum != null && valueEnum.getMethod(field.getWord()) != null) {
				object = new LeekEnumReceiver(object, valueEnum);
				object.analyze(compiler);
				operations = 1 + object.operations;
			} else if (EnumCases.resolve(object, field.getWord()) != null) {
				this.type = Type.FUNCTION;
				this.isLeftValue = false;
				return;
			}
		}

		// v5 (pilier 2, stdlib objet) : accès à une fonction de namespace built-in,
		// `Math.sqrt`, `Math.rand`... Le membre n'existe pas au sens classique mais
		// la fonction est valide (callable) ; la résolution réelle de l'appel est
		// faite par LeekFunctionCall. On évite ici de signaler un membre inexistant.
		if (object instanceof LeekVariable nv && nv.getVariableType() == VariableType.CLASS
				&& leekscript.common.LanguageFeature.OO_STDLIB.enabledIn(compiler.getVersion())
				&& leekscript.runner.LeekFunctions.namespaceFunction(nv.getName(), field.getWord()) != null) {
			this.type = Type.FUNCTION;
			this.isLeftValue = false;
			return;
		}

		// v5 (3c) : membre d'un namespace de module, `Ns.clamp`, `Ns.hp`, `Ns.Vec`.
		if (object instanceof LeekVariable nsv && nsv.getVariableType() == VariableType.MODULE_NAMESPACE) {
			var nsModule = nsv.getNamespaceModule();
			var fieldName = field.getWord();
			var main = compiler.getMainBlock();
			this.isLeftValue = false;
			if (nsModule.isExportedFunction(fieldName)) {
				this.namespaceFunction = main.getUserFunction(fieldName, nsModule);
				this.type = Type.FUNCTION;
			} else if (nsModule.isExportedVar(fieldName)) {
				this.namespaceGlobal = main.getGlobal(fieldName, nsModule);
				this.type = this.namespaceGlobal != null ? this.namespaceGlobal.getType() : Type.ANY;
			} else if (nsModule.isExportedClass(fieldName)) {
				this.namespaceClass = main.getDeclaredClass(fieldName, nsModule);
				this.type = this.namespaceClass != null ? this.namespaceClass.classValueType : Type.CLASS;
			} else {
				compiler.addError(new AnalyzeError(field, AnalyzeErrorLevel.ERROR, Error.SYMBOL_NOT_EXPORTED, new String[] { fieldName }));
			}
			return;
		}

		if (field.getWord().equals("class")) {
			var clazz = object.getType().getClassDeclaration();
			type = clazz == null ? Type.CLASS : clazz.getClassValueType();
			return; // .class is available everywhere
		}
		if (object instanceof LeekVariable) {
			var v = (LeekVariable) object;
			if (v.getVariableType() == VariableType.CLASS || v.getVariableType() == VariableType.THIS_CLASS) {
				operations -= 1;
			}
		}

		boolean isSuper = object instanceof LeekVariable v && v.getVariableType() == VariableType.SUPER;
		var objectType = object.getType();
		ClassType objectClassType = objectType instanceof ClassType ct ? ct : null;
		// si un champ et une méthode portent le même nom, getMember privilégie
		// le champ. Quand cet accès est la cible d'un appel (`obj.nom()`), il doit viser
		// la méthode, sinon la résolution sur le champ (ex. `private integer`) émet des
		// erreurs trompeuses (« champ privé », « valeur non appelable »). On ne bascule
		// que dans ce cas d'appel : la lecture/écriture d'un champ homonyme garde sa
		// sémantique de champ (priorité au champ).
		boolean resolvedToMethod = false;
		if (objectClassType != null || isSuper) {
			// this, check field exists in class
			var clazz = objectClassType != null ? objectClassType.getClassDeclaration() : compiler.getCurrentClass().getParent();
			if (objectClassType != null) {
				this.resolvedOnClassType = objectClassType;
			}
			if (clazz != null) {
				this.variable = clazz.getMember(field.getWord());
				if (this.calledAsMethod && this.variable != null && this.variable.getVariableType() == VariableType.FIELD) {
					var methodVariable = clazz.getMethodMember(field.getWord());
					if (methodVariable != null) {
						this.variable = methodVariable;
						resolvedToMethod = true;
					}
				}
				if (this.variable == null) {
					var level = compiler.getMainBlock().isStrict() ? AnalyzeErrorLevel.ERROR : AnalyzeErrorLevel.WARNING;
					compiler.addError(new AnalyzeError(field, level, Error.CLASS_MEMBER_DOES_NOT_EXIST, new String[] {
						field.getWord(),
						object.toString(),
						clazz.getName()
					}));
				} else {
					// Résolu sur la méthode homonyme : le contrôle d'accès « champ » ne
					// s'applique pas (la visibilité de la méthode est vérifiée à l'appel).
					if (!resolvedToMethod) {
						var error = clazz.canAccessField(field.getWord(), compiler.getCurrentClass());
						if (error != null) {
							compiler.addError(new AnalyzeError(this.getLocation(), AnalyzeErrorLevel.ERROR, error, new String[] { clazz.getName(), field.getWord() }));
						}
					}
					this.isFinal = this.variable.isFinal();
					this.isLeftValue = this.variable.isLeftValue();
					this.type = this.variable.getType();
				}
			}
		} else if (objectType instanceof ClassValueType cvt) {

			var clazz = cvt.getClassDeclaration();

			this.variable = clazz != null ? clazz.getStaticMember(field.getWord()) : null;
			if (this.variable != null) {
				this.type = this.variable.getType();
				this.isFinal = this.variable.isFinal();
				// Visibilité de `A.champ` : avertissement hors strict pour ne pas refuser
				// des IA qui compilaient ; l'appel `A.champ()` est déjà contrôlé par LeekFunctionCall.
				if (this.variable.getVariableType() == VariableType.STATIC_FIELD && !this.calledAsMethod) {
					var error = clazz.canAccessStaticField(field.getWord(), compiler.getCurrentClass());
					if (error != null) {
						// v5 : erreur dans tous les modes, l'exécution refuse aussi l'écriture
						var level = compiler.getMainBlock().isStrict() || LanguageFeature.STATIC_FIELD_VISIBILITY.enabledIn(compiler.getVersion()) ? AnalyzeErrorLevel.ERROR : AnalyzeErrorLevel.WARNING;
						compiler.addError(new AnalyzeError(this.getLocation(), level, error, new String[] { clazz.getName(), field.getWord() }));
					}
				}
			} else {
				this.variable = compiler.getMainBlock().getUserClass("Class").getMember(field.getWord());
				if (this.variable != null) {
					this.type = this.variable.getType();
					this.isFinal = this.variable.isFinal();
				} else {
					// `A.m` : la méthode peut être HÉRITÉE, on remonte la hiérarchie — sans quoi
					// `B.m` était refusé à la compilation alors que le runtime sait la résoudre.
					var declaration = clazz;
					var m = declaration != null ? declaration.getMethod(field.getWord()) : null;
					while (m == null && declaration != null && declaration.getParent() != null) {
						declaration = declaration.getParent();
						m = declaration.getMethod(field.getWord());
					}
					if (m != null) {
						this.isLeftValue = false;
						for (var mm : m.entrySet()) {
							this.type = mm.getValue().block.getType();
							break;
						}
					} else {
						compiler.addError(new AnalyzeError(field, AnalyzeErrorLevel.ERROR, Error.CLASS_STATIC_MEMBER_DOES_NOT_EXIST, new String[] {
							clazz == null ? "?" : clazz.getName(),
							field.getWord()
						}));
					}
				}
			}
		}

		// get type of member
		// quand on a basculé sur la méthode homonyme (appel), on conserve le
		// type de la méthode déjà posé plus haut ; objectType.member() renverrait le
		// type du champ (priorité au champ) et rendrait this.type/this.variable
		// incohérents (type scalaire pour une méthode → faux « non appelable »).
		if (!resolvedToMethod) {
			var fieldWord = field.getWord();
			var superClassDecl = isSuper ? objectType.getClassDeclaration() : null;
			var memberType = superClassDecl != null ? superClassDecl.getType().member(fieldWord)
				: sharesFieldNarrowing() ? objectType.member(fieldWord)
				// v5 : `x.f` lit le champ d'un autre objet, sous son type déclaré
				: this.variable.underDeclaredType(() -> objectType.member(fieldWord));
			// Méthode de bibliothèque standard sur un type natif (v5, OO stdlib) : `count`
			// n'est pas un "membre" d'Array au sens classique mais une méthode valide, on
			// ne doit donc pas la signaler comme membre inexistant.
			if (memberType.isWarning() && leekscript.common.LanguageFeature.OO_STDLIB.enabledIn(compiler.getVersion())
					&& leekscript.runner.LeekFunctions.methodFor(objectType, fieldWord) != null) {
				// Type callable (la résolution réelle de l'appel est faite par LeekFunctionCall).
				memberType = Type.FUNCTION;
			}
			if (memberType.isWarning()) {

				// Champ d'une lecture `m[k]` sous mapContainsKey : avertissement selon la valeur sans null
				var warningObjectType = object.getWarningType();
				var warningMemberType = warningObjectType == objectType ? memberType : warningObjectType.member(fieldWord);
				if (memberType != Type.ERROR && !warningMemberType.isWarning()) warningType = warningMemberType;
				if (memberType == Type.ERROR || compiler.getMainBlock().isStrict() && warningMemberType.isWarning()) {
					var level = memberType == Type.ERROR && compiler.getMainBlock().isStrict() ? AnalyzeErrorLevel.ERROR : AnalyzeErrorLevel.WARNING;
					var error = memberType == Type.ERROR ? Error.CLASS_MEMBER_DOES_NOT_EXIST : Error.FIELD_MAY_NOT_EXIST;

					compiler.addError(new AnalyzeError(field, level, error, new String[] {
						fieldWord,
						object.toString(),
						objectType.toString(),
					}));
				}
				memberType = Type.replaceErrors(memberType);
			}
			this.type = memberType;
		}

		// Case 6: Check for property narrowing from enclosing conditional block
		if (object instanceof LeekVariable lv) {
			var declVar = lv.getVariable();
			if (declVar != null && field != null) {
				String key = declVar.getName() + "." + field.getWord();
				var narrowedType = compiler.getCurrentBlock().getNarrowedPropertyType(key);
				if (narrowedType != null) {
					this.type = narrowedType;
				}
			}
		}

		// Accès optionnel `obj?.field` : court-circuite à null si l'objet est null,
		// le résultat est donc explicitement typé `membre | null` (cohérent avec
		// l'accès indexé optionnel `a?[b]`, cf. LeekArrayAccess). On conserve le type
		// du membre au lieu de retomber sur ANY, pour que `obj?.methode()` se résolve
		// correctement en mode strict ; l'expression passe par le chemin
		// dynamique null-safe et n'est pas assignable.
		if (optional) {
			this.type = Type.compound(this.type, Type.NULL);
			this.isLeftValue = false;
		}
	}

	@Override
	public leekscript.compiler.instruction.ClassDeclarationInstruction getEnum() {
		// Une constante d'enum, `Color.RED`
		if (variable != null && variable.getVariableType() == VariableType.STATIC_FIELD && field != null) {
			var clazz = variable.getClassDeclaration();
			if (clazz != null && clazz.isEnum() && clazz.getEnumConstants().containsKey(field.getWord())) return clazz;
		}
		return null;
	}

	public String getField() {
		return field == null ? "" : field.getWord();
	}

	public Token getFieldToken() {
		return field;
	}

	// un champ n'est ni polymorphe ni shadowable (FIELD_ALREADY_EXISTS),
	// donc `super.champ` désigne le même stockage que `this.champ`. `super` seul
	// s'émet en valeur de classe parente (u_Parent, pour le dispatch de méthodes) :
	// l'utiliser comme receveur d'un accès CHAMP D'INSTANCE plantait au runtime
	// (UNKNOWN_FIELD / IMPOSSIBLE_CAST). On ne traite le receveur SUPER comme THIS
	// que dans ce cas précis : membre résolu = champ d'instance (getMember exclut
	// les statiques) ET contexte d'instance (pas de `this` en méthode statique).
	// Tout le reste (membre statique, membre inconnu, méthode statique) garde le
	// receveur u_Parent d'origine, qui résout les statiques au runtime.
	private boolean isSuperInstanceReceiver(JavaWriter writer) {
		return object instanceof LeekVariable v && v.getVariableType() == VariableType.SUPER
			&& this.variable != null && this.variable.getVariableType() == VariableType.FIELD
			&& writer.inInstanceContext();
	}

	private boolean isThisLikeReceiver(JavaWriter writer) {
		return (object instanceof LeekVariable v && v.getVariableType() == VariableType.THIS)
			|| isSuperInstanceReceiver(writer);
	}

	/**
	 * L'affinage de la variable du champ (posé par `f` ou `this.f`) vaut-il pour cet accès ? Oui
	 * pour `this.f`, `super.f` et un champ statique, qui désignent le même emplacement. En v5,
	 * pas pour `x.f` : c'est le champ d'un autre objet, affiné à part sous la clé `x.f` (cf
	 * NarrowingInfo.extractPropertyKey). Avant la v5 la variable n'est pas suivie, et tout accès
	 * au champ partage son affinage.
	 */
	public boolean sharesFieldNarrowing() {
		return variable == null || !variable.isNarrowingTracked() || variable.getVariableType() != VariableType.FIELD || hasThisReceiver();
	}

	/** `this.f` ou `super.f` : le champ de l'objet courant. */
	public boolean hasThisReceiver() {
		return object instanceof LeekVariable receiver
			&& (receiver.getVariableType() == VariableType.THIS || receiver.getVariableType() == VariableType.SUPER);
	}

	/**
	 * L'analyse a-t-elle narrowé cet accès (`if (obj.champ instanceof B)`) vers un type
	 * plus précis que celui du champ ? Le champ Java, lui, garde son type déclaré : il
	 * faut alors caster le résultat pour que javac trouve les membres du type narrowé.
	 */
	private boolean needsNarrowedResultCast() {
		return variable != null && type instanceof ClassType && variable.getType() != type
			// Cast seulement s'il est légal depuis le type du champ : un `instanceof` toujours
			// faux (`integer m; if (m instanceof B)`) narrowe vers un type sans lien, et le cast
			// ferait échouer javac sur du code mort.
			&& variable.getType().castableFrom(type);
	}

	/**
	 * Champ narrowé vers un primitif (`if (obj.champ != null)` sur un `real?`) : le champ Java
	 * reste boxé (Double) et writeJavaCode le lit tel quel (accès direct au champ Java). Pas de
	 * conversion à la lecture : elle rendrait 0 au lieu de null si le champ est remis à null sous
	 * le narrowing.
	 */
	@Override
	public boolean hasBoxedJavaResult() {
		var slot = boxedSlotType();
		return slot != null && slot == type;
	}

	/**
	 * Comme LeekVariable.hasObjectJavaResult, pour un champ any (ou union) narrowé vers un
	 * primitif ou une string par `instanceof` et lu tel quel (accès direct au champ Java) :
	 * seule une destination qui exige le type (`length(this.f)`, paramètre ou retour string)
	 * le convertit, comme une valeur any. Une destination non typée (`var x = this.f`) le
	 * reçoit tel quel, même si un appel a réassigné le champ entre-temps.
	 */
	@Override
	public boolean hasObjectJavaResult() {
		if (variable == null || variable.getVariableType() != VariableType.FIELD) return false;
		if (type.isPrimitive()) return !variable.getDeclaredType().assertNotNull().isPrimitive();
		return type == Type.STRING && variable.getDeclaredType().assertNotNull() != Type.STRING;
	}

	/**
	 * Primitif dont le champ Java est la boîte (champ `T?`, rangé en Long, Double ou Boolean) :
	 * sa lecture directe, comme son affectation par compileSet, rend ce type boxé.
	 */
	public Type boxedSlotType() {
		return variable != null && variable.getVariableType() == VariableType.FIELD ? variable.getDeclaredType().boxedPrimitive() : null;
	}

	/**
	 * Primitif dont une écriture sur ce champ rend la boîte : `=` direct sur un champ `T?` (cf
	 * compileSet), incrément par field_inc casté vers le type boîte de l'accès (cf compileIncrement).
	 */
	public Type boxedWriteType(int operator) {
		if (Operators.isIncrement(operator)) return type.isPrimitive() ? type : type.boxedPrimitive();
		return operator == Operators.ASSIGN ? boxedSlotType() : null;
	}

	// Émission du receveur pour les chemins dynamiques (getField/setField/field_*) :
	// SUPER en contexte d'instance → l'objet courant, sinon l'expression telle quelle.
	private void writeReceiver(MainLeekBlock mainblock, JavaWriter writer) {
		if (isSuperInstanceReceiver(writer)) {
			writer.addCode(mainblock.getWordCompiler().getCurrentClassVariable() + ".this");
		} else {
			object.writeJavaCode(mainblock, writer, false);
		}
	}

	@Override
	public void writeJavaCode(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		// v5 (3c) : membre d'un namespace de module en position de valeur.
		if (namespaceGlobal != null) {
			writer.addCode(namespaceGlobal.globalName(writer));
			return;
		}
		if (namespaceClass != null) {
			writer.addCode(writer.ref(namespaceClass.getModule()) + "u_" + namespaceClass.getInternalName());
			return;
		}
		if (namespaceFunction != null) {
			writer.generateAnonymousUserFunction(namespaceFunction);
			writer.addCode(writer.ref(namespaceFunction.getModule()) + "ufunction_" + namespaceFunction.getInternalName());
			return;
		}
		if (optional && field != null && !field.getWord().equals("class")) {
			// Accès optionnel `obj?.field` : null si l'objet est null, sinon getField
			writer.addCode("getFieldNullSafe(");
			writeReceiver(mainblock, writer);
			writer.addCode(", \"" + field.getWord() + "\", " + mainblock.getWordCompiler().getCurrentClassVariable() + ")");
			return;
		}
		// Champ statique `Classe.CHAMP` static final à initialiseur littéral :
		// inliné (cf ConstantFolder). Résolution statique seulement (receveur =
		// variable de classe, pas `class` dont la valeur dépend du runtime).
		if (this.variable != null && this.variable.getVariableType() == VariableType.STATIC_FIELD
			&& object instanceof LeekVariable classVariable && classVariable.getVariableType() == VariableType.CLASS) {
			var constant = ConstantFolder.staticFinalLiteral(classVariable.getClassDeclaration(), field.getWord(), mainblock.getWordCompiler().getCurrentClass());
			if (constant != null) {
				writer.addCode("(");
				constant.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
				return;
			}
		}
		if (mainblock.getWordCompiler().getVersion() >= 2 && field.getWord().equals("class")) {
			writer.addCode("classOf(");
			object.writeJavaCode(mainblock, writer, false);
			writer.addCode(")");
		} else {
			// Méthode utilisée comme VALEUR (`obj.m`, `this.m`) : elle passe par le chemin
			// dynamique ci-dessous, seul à savoir la lier à son receveur. L'ancien
			// code émettait ici `<classe courante>.getField("m")`, qui ignorait le receveur :
			// depuis une autre classe, `t.m` cherchait `m` dans la mauvaise classe (null).
			boolean methodValue = this.variable != null && this.variable.getVariableType() == VariableType.METHOD;
			if (this.variable != null && !methodValue && (isThisLikeReceiver(writer)
					// TODO : mieux détecter les méthodes
					|| (object.getType() instanceof ClassType && !(type instanceof FunctionType)))) {
				// Accès direct au champ Java, qui garde son type déclaré : si l'analyse a narrowé
				// le type (instanceof), il faut caster le résultat. Vaut pour `this.champ` comme
				// pour `obj.champ` — seul le receveur diffère.
				boolean needResultCast = needsNarrowedResultCast();
				// Champ d'une classe générique instanciée (receveur `Box<integer>`, champ
				// déclaré `T` -> effacé `Object` en Java) : on caste vers le type concret
				// inféré, sinon affecter le champ `Object` à un primitif casse au javac.
				boolean needGenericCast = object.getType() instanceof leekscript.common.ParameterizedClassType
						&& variable.getType().containsTypeVariable()
						&& type != Type.ANY && type != Type.VOID;
				if (needResultCast || needGenericCast) {
					writer.addCode("((");
					writer.addCode(type.getJavaName(mainblock.getVersion()));
					writer.addCode(") ");
				}
				if (isThisLikeReceiver(writer)) {
					writer.addCode(LeekVariable.qualifiedField(mainblock, field.getWord()));
				} else {
					writeObjectWithNarrowingCast(mainblock, writer);
					writer.addCode(".");
					writer.addCode(field.getWord());
				}
				if (needResultCast || needGenericCast) {
					writer.addCode(")");
				}
			} else if (type == Type.BIG_INT) {
				// Champ lu par le chemin dynamique (Object) : une valeur rangée par
				// `/=` ou `??=` peut être un Long ou un Double. On convertit au lieu
				// de caster, sinon ClassCastException.
				writer.addCode("BigIntegerValue.valueOf(" + writer.getAIThis() + ", ");
				writeDynamicRead(mainblock, writer);
				writer.addCode(")");
			} else if (type == Type.INT || type == Type.REAL) {
				// Idem pour les champs numériques : `Z.b /= 4` range un Double dans un
				// champ integer, `Z.r \= 2` un Long dans un champ real. On convertit
				// plutôt que de caster.
				writer.addCode("((Number) ");
				writeDynamicRead(mainblock, writer);
				writer.addCode(")." + (type == Type.INT ? "longValue()" : "doubleValue()"));
			} else {
				if (type != Type.ANY) {
					if (parenthesis) writer.addCode("(");
					if (type.isPrimitive()) {
						writer.addCode("(" + type.getJavaPrimitiveName(mainblock.getVersion()) + ") ");
					}
					writer.addCode("(" + type.getJavaName(mainblock.getVersion()) + ") ");
				}
				writeDynamicRead(mainblock, writer);
				if (type != Type.ANY) {
					if (parenthesis) writer.addCode(")");
				}
			}
		}
	}


	// ---- Backend bytecode ----

	private boolean isNamespaceMember() {
		return namespaceGlobal != null || namespaceClass != null || namespaceFunction != null;
	}

	private boolean bytecodeSuperReceiver(BytecodeWriter writer) {
		return object instanceof LeekVariable v && v.getVariableType() == VariableType.SUPER
			&& this.variable != null && this.variable.getVariableType() == VariableType.FIELD && writer.inInstanceContext();
	}

	private boolean bytecodeThisLike(BytecodeWriter writer) {
		return (object instanceof LeekVariable v && v.getVariableType() == VariableType.THIS) || bytecodeSuperReceiver(writer);
	}

	/** writeReceiver : `u_X.this` pour `super.champ`, l'objet sinon. */
	private JExpr bytecodeReceiver(MainLeekBlock mainblock, BytecodeWriter writer) {
		if (bytecodeSuperReceiver(writer)) return writer.thisOf(writer.typeNamed(mainblock.getWordCompiler().getCurrentClassVariable()));
		return writer.expr(mainblock, object);
	}

	/** writeObjectWithNarrowingCast. */
	private JExpr bytecodeNarrowedObject(MainLeekBlock mainblock, BytecodeWriter writer) {
		if (object.getType() instanceof ClassType ct) {
			ClassType castTarget = null;
			if (object instanceof LeekObjectAccess oa && oa.getVariable() != null && oa.getVariable().getType() != ct) castTarget = ct;
			if (castTarget == null && object instanceof LeekVariable lv && lv.getVariable() != null && lv.getVariable().getType() != ct) castTarget = ct;
			if (castTarget == null && resolvedOnClassType != null && resolvedOnClassType != ct) castTarget = resolvedOnClassType;
			if (castTarget != null) return new JExpr.Cast(writer.typeNamed(castTarget.getJavaName(mainblock.getVersion())), writer.expr(mainblock, object));
		}
		return writer.castReceiver(mainblock, object);
	}

	/** Le champ Java lu directement (`x` dans la classe, `o.x` sur un objet de classe connue), null sinon. */
	private BytecodeWriter.Slot bytecodeDirectField(MainLeekBlock mainblock, BytecodeWriter writer) {
		if (this.variable == null) return null;
		if (bytecodeThisLike(writer)) return LeekVariable.bytecodeField(mainblock, writer, field.getWord());
		if (object.getType() instanceof ClassType) return writer.member(bytecodeNarrowedObject(mainblock, writer), field.getWord());
		return null;
	}

	private JExpr bytecodeDynamicRead(MainLeekBlock mainblock, BytecodeWriter writer) {
		var currentClass = mainblock.getWordCompiler().getCurrentClass();
		if (variable != null && variable.getVariableType() == VariableType.STATIC_FIELD
				&& LeekVariable.isStaticClassReference(object, writer) && object.getType() instanceof ClassValueType cvt && cvt.getClassDeclaration() != null
				&& cvt.getClassDeclaration().hasStaticFieldBox(field.getWord(), currentClass)) {
			return new JExpr.Call(new JExpr.Read(writer.field(cvt.getClassDeclaration().getModule(), cvt.getClassDeclaration().staticFieldBoxField(field.getWord()))), "get", List.of());
		}
		var branches = UserDispatch.fields(mainblock, writer.module, field.getWord());
		if (!branches.isEmpty()) return writer.fieldFunction(field.getWord(), branches, bytecodeReceiver(mainblock, writer), writer.classVariable(mainblock));
		return JExpr.call("getField", bytecodeReceiver(mainblock, writer), JExpr.of(field.getWord()), writer.classVariable(mainblock));
	}

	@Override
	public JExpr toBytecode(MainLeekBlock mainblock, BytecodeWriter writer) {
		// v5 : membre d'un namespace de module (cf writeJavaCode)
		if (namespaceGlobal != null) return new JExpr.Read(namespaceGlobal.bytecodeGlobalField(writer));
		if (namespaceClass != null) return new JExpr.Read(writer.field(namespaceClass.getModule(), "u_" + namespaceClass.getInternalName()));
		if (namespaceFunction != null) {
			final var function = namespaceFunction;
			return new JExpr.Read(writer.functionValue(function, w -> function.bytecodeFunctionValue(mainblock, w)));
		}
		if (optional && field != null && !field.getWord().equals("class")) {
			return JExpr.call("getFieldNullSafe", bytecodeReceiver(mainblock, writer), JExpr.of(field.getWord()), writer.classVariable(mainblock));
		}
		if (this.variable != null && this.variable.getVariableType() == VariableType.STATIC_FIELD
			&& object instanceof LeekVariable classVariable && classVariable.getVariableType() == VariableType.CLASS) {
			var constant = ConstantFolder.staticFinalLiteral(classVariable.getClassDeclaration(), field.getWord(), mainblock.getWordCompiler().getCurrentClass());
			if (constant != null) return writer.expr(mainblock, constant);
		}
		if (mainblock.getWordCompiler().getVersion() >= 2 && field.getWord().equals("class")) {
			return JExpr.call("classOf", writer.expr(mainblock, object));
		}
		boolean methodValue = this.variable != null && this.variable.getVariableType() == VariableType.METHOD;
		if (this.variable != null && !methodValue && (bytecodeThisLike(writer) || (object.getType() instanceof ClassType && !(type instanceof FunctionType)))) {
			JExpr read = new JExpr.Read(bytecodeDirectField(mainblock, writer));
			boolean needGenericCast = object.getType() instanceof leekscript.common.ParameterizedClassType
				&& variable.getType().containsTypeVariable() && type != Type.ANY && type != Type.VOID;
			if (needsNarrowedResultCast() || needGenericCast) read = new JExpr.Cast(writer.javaClass(type), read);
			return read;
		}
		var dynamic = bytecodeDynamicRead(mainblock, writer);
		if (type == Type.BIG_INT) return new JExpr.StaticCall(leekscript.runner.values.BigIntegerValue.class, "valueOf", List.of(writer.aiThis(), dynamic));
		if (type == Type.INT || type == Type.REAL) return new JExpr.Call(new JExpr.Cast(Number.class, dynamic), type == Type.INT ? "longValue" : "doubleValue", List.of());
		if (type != Type.ANY) {
			dynamic = new JExpr.Cast(writer.javaClass(type), dynamic);
			if (type.isPrimitive()) dynamic = new JExpr.Cast(writer.primitiveClass(type), dynamic);
		}
		return dynamic;
	}

	@Override
	public JExpr bytecodeL(MainLeekBlock mainblock, BytecodeWriter writer) {
		if (isNamespaceMember()) throw new Unsupported("l-value de module");
		if (mainblock.getWordCompiler().getVersion() >= 2 && field.getWord().equals("class")) return JExpr.call("classOf", writer.expr(mainblock, object));
		var direct = this.variable != null && (bytecodeThisLike(writer) || object.getType() instanceof ClassType);
		if (direct) return new JExpr.Read(bytecodeDirectField(mainblock, writer));
		return JExpr.call("getField", bytecodeReceiver(mainblock, writer), JExpr.of(field.getWord()), writer.classVariable(mainblock));
	}

	@Override
	public JExpr bytecodeAssign(MainLeekBlock mainblock, BytecodeWriter writer, int operator, Expression value) {
		if (isNamespaceMember()) throw new Unsupported("affectation de module");
		var classVariable = writer.classVariable(mainblock);
		switch (operator) {
			case Operators.COALESCE_ASSIGN: return bytecodeCoalesceEq(mainblock, writer, value);
			case Operators.ASSIGN: {
				var fieldType = (this.variable != null) ? this.variable.getDeclaredType() : this.type;
				if (this.variable != null && (bytecodeThisLike(writer) || object.getType() instanceof ClassType)) {
					return new JExpr.Assign(bytecodeDirectField(mainblock, writer), writer.compileConvertTyped(mainblock, 0, value, fieldType));
				}
				var call = JExpr.call("setField", bytecodeReceiver(mainblock, writer), JExpr.of(field.getWord()), writer.compileConvert(mainblock, 0, value, this.type), classVariable);
				return writer.fieldResultConversion(this.type, call);
			}
			case Operators.INCREMENT: case Operators.PRE_INCREMENT: case Operators.DECREMENT: case Operators.PRE_DECREMENT: {
				var helper = switch (operator) {
					case Operators.INCREMENT -> "field_inc";
					case Operators.PRE_INCREMENT -> "field_pre_inc";
					case Operators.DECREMENT -> "field_dec";
					default -> "field_pre_dec";
				};
				JExpr call = JExpr.call(helper, bytecodeReceiver(mainblock, writer), JExpr.of(field.getWord()), classVariable);
				if (this.type != Type.ANY) call = new JExpr.Cast(writer.javaClass(this.type), call);
				return call;
			}
		}
		var declared = staticFieldType();
		String helper;
		String converted;
		Enum<?> operation;
		Type target;
		switch (operator) {
			case Operators.ADDASSIGN -> { helper = "field_add_eq"; operation = AI.ArithmeticOperation.ADD; }
			case Operators.MINUSASSIGN -> { helper = "field_sub_eq"; operation = AI.ArithmeticOperation.SUB; }
			case Operators.MULTIPLIEASSIGN -> { helper = "field_mul_eq"; operation = AI.ArithmeticOperation.MUL; }
			case Operators.POWERASSIGN -> { helper = "field_pow_eq"; operation = AI.ArithmeticOperation.POW; }
			case Operators.DIVIDEASSIGN -> { helper = "field_div_eq"; operation = AI.ArithmeticOperation.DIV; }
			case Operators.MODULUSASSIGN -> { helper = "field_mod_eq"; operation = AI.ArithmeticOperation.MOD; }
			case Operators.INTEGER_DIVISION_EQ -> { helper = "field_intdiv_eq"; operation = AI.BitOperation.INTDIV; }
			case Operators.BITOR_ASSIGN -> { helper = "field_bor_eq"; operation = AI.BitOperation.BOR; }
			case Operators.BITAND_ASSIGN -> { helper = "field_band_eq"; operation = AI.BitOperation.BAND; }
			case Operators.BITXOR_ASSIGN -> { helper = "field_bxor_eq"; operation = AI.BitOperation.BXOR; }
			case Operators.SHIFT_LEFT_ASSIGN -> { helper = "field_shl_eq"; operation = AI.BitOperation.SHL; }
			case Operators.SHIFT_RIGHT_ASSIGN -> { helper = "field_shr_eq"; operation = AI.BitOperation.SHR; }
			case Operators.SHIFT_UNSIGNED_RIGHT_ASSIGN -> { helper = "field_ushr_eq"; operation = AI.BitOperation.USHR; }
			default -> throw new Unsupported("affectation de champ " + operator);
		}
		if (operation instanceof AI.ArithmeticOperation arithmetic) {
			converted = "field_arithmetic_eq";
			target = declared == null ? null : JavaWriter.staticFieldArithmeticConversion(declared, value.getType(), arithmetic);
		} else {
			converted = "field_bit_eq";
			target = declared == null ? null : JavaWriter.containerBitConversion(declared);
		}
		if (target == null) {
			var call = JExpr.call(helper, bytecodeReceiver(mainblock, writer), JExpr.of(field.getWord()), writer.expr(mainblock, value), classVariable);
			return writer.fieldResultConversion(this.type, call);
		}
		String typeName = target == Type.BOOL ? "BOOL" : target == Type.INT ? "INT" : target == Type.REAL ? "REAL" : "BIG_INT";
		return new JExpr.Call(bytecodeReceiver(mainblock, writer), converted, List.of(JExpr.of(field.getWord()), writer.expr(mainblock, value),
			new JExpr.GetStatic(operation.getDeclaringClass(), operation.name()), new JExpr.GetStatic(Type.class, typeName)));
	}

	/**
	 * compileCoalesceEq : `field_coalesce_eq(o, "f", field_coalesce_needed(o, "f") ? b : null, classe)`,
	 * `b` évaluée seulement si le champ est null ; l'objet relu, ou lié s'il a un effet.
	 */
	private JExpr bytecodeCoalesceEq(MainLeekBlock mainblock, BytecodeWriter writer, Expression expr) {
		var fromClass = mainblock.getWordCompiler().getCurrentClass();
		boolean lazy = !ConstantFolder.isHarmlessValue(expr, fromClass);
		boolean bind = lazy && !ConstantFolder.isSilentRead(object, fromClass);
		java.util.function.Supplier<JExpr> receiver = () -> bytecodeReceiver(mainblock, writer);
		var statements = new java.util.ArrayList<JExpr>();
		if (bind) {
			var r = writer.bind(statements, "$r", receiver.get());
			receiver = () -> r;
		}
		var name = JExpr.of(field.getWord());
		var target = receiver.get();
		JExpr needed = lazy ? JExpr.call("field_coalesce_needed", receiver.get(), name) : null;
		JExpr value = writer.expr(mainblock, expr);
		if (lazy) value = new JExpr.Cond(needed, value, JExpr.nul());
		JExpr call = writer.fieldResultConversion(this.type, JExpr.call("field_coalesce_eq", target, name, value, writer.classVariable(mainblock)));
		return JExpr.yielding(statements, call);
	}

	/**
	 * Lecture d'un champ hors accès direct au champ Java, en Object : la boîte du champ statique quand
	 * le receveur est une classe connue à la compilation (cf ClassDeclarationInstruction.staticFieldBox),
	 * sinon `getField(receveur, "x", classe courante)`.
	 */
	private void writeDynamicRead(MainLeekBlock mainblock, JavaWriter writer) {
		var currentClass = mainblock.getWordCompiler().getCurrentClass();
		if (variable != null && variable.getVariableType() == VariableType.STATIC_FIELD
				&& LeekVariable.isStaticClassReference(object, writer) && object.getType() instanceof ClassValueType cvt && cvt.getClassDeclaration() != null) {
			var box = cvt.getClassDeclaration().staticFieldBox(field.getWord(), currentClass, writer);
			if (box != null) {
				writer.addCode(box + ".get()");
				return;
			}
		}
		// Champ des classes de l'utilisateur : par la méthode de lecture, qui retombe sur getField
		var branches = UserDispatch.fields(mainblock, writer.getModule(), field.getWord());
		writer.addCode(branches.isEmpty() ? "getField(" : writer.fieldFunction(field.getWord(), branches) + "(");
		writeReceiver(mainblock, writer);
		if (branches.isEmpty()) writer.addCode(", \"" + field.getWord() + "\"");
		writer.addCode(", " + mainblock.getWordCompiler().getCurrentClassVariable() + ")");
	}

	@Override
	public void compileL(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		// assert (object.isLeftValue() && !object.nullable());

		if (mainblock.getWordCompiler().getVersion() >= 2 && field.getWord().equals("class")) {
			writer.addCode("classOf(");
			object.writeJavaCode(mainblock, writer, false);
			writer.addCode(")");
		} else {
			if (isThisLikeReceiver(writer) && this.variable != null) {
				writer.addCode(LeekVariable.qualifiedField(mainblock, field.getWord()));
			} else if (object.getType() instanceof ClassType && this.variable != null) {
				writeObjectWithNarrowingCast(mainblock, writer);
				writer.addCode(".");
				writer.addCode(field.getWord());
			} else {
				writer.addCode("getField(");
				writeReceiver(mainblock, writer);
				writer.addCode(", \"" + field.getWord() + "\", " + mainblock.getWordCompiler().getCurrentClassVariable() + ")");
			}
		}
	}

	@Override
	public void compileSet(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		// assert (object.isLeftValue() && !object.nullable());

		// Use the declared type of the field for conversion, not the narrowed type
		// (e.g., inside `if (this.config == null)`, this.type is narrowed to null/Object
		// but the Java field is declared with the original type)
		var fieldType = (this.variable != null) ? this.variable.getDeclaredType() : this.type;

		if (isThisLikeReceiver(writer) && this.variable != null) {
			if (parenthesis) writer.addCode("(");
			writer.addCode(LeekVariable.qualifiedField(mainblock, field.getWord()) + " = ");
			writer.compileConvertTyped(mainblock, 0, expr, fieldType, false);
			if (parenthesis) writer.addCode(")");
		} else if (object.getType() instanceof ClassType && this.variable != null) {
			if (parenthesis) writer.addCode("(");
			writeObjectWithNarrowingCast(mainblock, writer);
			writer.addCode("." + field.getWord() + " = ");
			writer.compileConvertTyped(mainblock, 0, expr, fieldType, false);
			if (parenthesis) writer.addCode(")");
		} else {
			var close = writer.openFieldResultConversion(this.type);
			writer.addCode("setField(");
			writeReceiver(mainblock, writer);
			writer.addCode(", \"" + field.getWord() + "\", ");
			writer.compileConvert(mainblock, 0, expr, this.type, false);
			// expr.writeJavaCode(mainblock, writer);
			writer.addCode(", " + mainblock.getWordCompiler().getCurrentClassVariable() + ")" + close);
		}
	}

	@Override
	public void compileIncrement(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		// assert (object.isLeftValue() && !object.nullable());

		if (this.type != Type.ANY) {
			if (parenthesis) writer.addCode("(");
			writer.addCode("(" + this.type.getJavaName(mainblock.getVersion()) + ") ");
		}
		writer.addCode("field_inc(");
		writeReceiver(mainblock, writer);
		writer.addCode(", \"" + field.getWord() + "\", " + mainblock.getWordCompiler().getCurrentClassVariable() + ")");
		if (this.type != Type.ANY) {
			if (parenthesis) writer.addCode(")");
		}
	}

	@Override
	public void compilePreIncrement(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		// assert (object.isLeftValue() && !object.nullable());

		if (this.type != Type.ANY) {
			if (parenthesis) writer.addCode("(");
			writer.addCode("(" + this.type.getJavaName(mainblock.getVersion()) + ") ");
		}
		writer.addCode("field_pre_inc(");
		writeReceiver(mainblock, writer);
		writer.addCode(", \"" + field.getWord() + "\", " + mainblock.getWordCompiler().getCurrentClassVariable() + ")");
		if (this.type != Type.ANY) {
			if (parenthesis) writer.addCode(")");
		}
	}

	@Override
	public void compileDecrement(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		// assert (object.isLeftValue() && !object.nullable());

		if (this.type != Type.ANY) {
			if (parenthesis) writer.addCode("(");
			writer.addCode("(" + this.type.getJavaName(mainblock.getVersion()) + ") ");
		}
		writer.addCode("field_dec(");
		writeReceiver(mainblock, writer);
		writer.addCode(", \"" + field.getWord() + "\", " + mainblock.getWordCompiler().getCurrentClassVariable() + ")");
		if (this.type != Type.ANY) {
			if (parenthesis) writer.addCode(")");
		}
	}

	@Override
	public void compilePreDecrement(MainLeekBlock mainblock, JavaWriter writer, boolean parenthesis) {
		// assert (object.isLeftValue() && !object.nullable());

		if (this.type != Type.ANY) {
			if (parenthesis) writer.addCode("(");
			writer.addCode("(" + this.type.getJavaName(mainblock.getVersion()) + ") ");
		}
		writer.addCode("field_pre_dec(");
		writeReceiver(mainblock, writer);
		writer.addCode(", \"" + field.getWord() + "\", " + mainblock.getWordCompiler().getCurrentClassVariable() + ")");
		if (this.type != Type.ANY) {
			if (parenthesis) writer.addCode(")");
		}
	}

	@Override
	public void compileAddEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, Type t, boolean parenthesis) {
		compileFieldArithmeticOperation(mainblock, writer, expr, "field_add_eq", AI.ArithmeticOperation.ADD);
	}

	@Override

	public void compileSubEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compileFieldArithmeticOperation(mainblock, writer, expr, "field_sub_eq", AI.ArithmeticOperation.SUB);
	}

	@Override

	public void compileMulEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, Type t, boolean parenthesis) {
		compileFieldArithmeticOperation(mainblock, writer, expr, "field_mul_eq", AI.ArithmeticOperation.MUL);
	}

	@Override

	public void compilePowEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, Type t, boolean parenthesis) {
		compileFieldArithmeticOperation(mainblock, writer, expr, "field_pow_eq", AI.ArithmeticOperation.POW);
	}

	@Override

	public void compileDivEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compileFieldArithmeticOperation(mainblock, writer, expr, "field_div_eq", AI.ArithmeticOperation.DIV);
	}

	@Override

	public void compileIntDivEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compileFieldBitOperation(mainblock, writer, expr, "field_intdiv_eq", AI.BitOperation.INTDIV);
	}

	@Override

	public void compileModEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compileFieldArithmeticOperation(mainblock, writer, expr, "field_mod_eq", AI.ArithmeticOperation.MOD);
	}

	@Override

	public void compileBitOrEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compileFieldBitOperation(mainblock, writer, expr, "field_bor_eq", AI.BitOperation.BOR);
	}

	@Override

	public void compileBitAndEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compileFieldBitOperation(mainblock, writer, expr, "field_band_eq", AI.BitOperation.BAND);
	}

	@Override

	public void compileBitXorEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compileFieldBitOperation(mainblock, writer, expr, "field_bxor_eq", AI.BitOperation.BXOR);
	}

	@Override

	public void compileShiftLeftEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compileFieldBitOperation(mainblock, writer, expr, "field_shl_eq", AI.BitOperation.SHL);
	}

	@Override

	public void compileShiftRightEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compileFieldBitOperation(mainblock, writer, expr, "field_shr_eq", AI.BitOperation.SHR);
	}

	@Override

	public void compileShiftUnsignedRightEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		compileFieldBitOperation(mainblock, writer, expr, "field_ushr_eq", AI.BitOperation.USHR);
	}

	@Override
	public void compileCoalesceEq(MainLeekBlock mainblock, JavaWriter writer, Expression expr, boolean parenthesis) {
		var fromClass = mainblock.getWordCompiler().getCurrentClass();
		// `b` n'est évaluée que si le champ est null, sauf si l'évaluer ne se voit pas. Le test
		// relit l'objet ; s'il ne se relit pas sans effet, sa valeur est gardée dans une locale Java,
		// celle d'une expression switch
		boolean lazy = !ConstantFolder.isHarmlessValue(expr, fromClass);
		if (!lazy || ConstantFolder.isSilentRead(object, fromClass)) {
			compileFieldOperation(mainblock, writer, "field_coalesce_eq", expr, lazy, () -> writeReceiver(mainblock, writer));
		} else {
			var receiver = "$r" + writer.nextId(mainblock);
			writer.addCode("(switch (0) { default -> { Object " + receiver + " = ");
			writeReceiver(mainblock, writer);
			writer.addCode("; yield ");
			compileFieldOperation(mainblock, writer, "field_coalesce_eq", expr, true, () -> writer.addCode(receiver));
			writer.addCode("; } })");
		}
	}

	private void compileFieldOperation(MainLeekBlock mainblock, JavaWriter writer, String helper, Expression expr) {
		compileFieldOperation(mainblock, writer, helper, expr, false, () -> writeReceiver(mainblock, writer));
	}

	/**
	 * `objet.champ <op>= v` par le helper `helper` du runtime (field_bor_eq…). Sur un champ
	 * statique (`A.champ`) booléen, réel ou `big_integer?`, que sa Box ne connaît pas (cf
	 * JavaWriter.containerBitConversion), par field_bit_eq qui convertit le résultat. Un champ
	 * d'instance est converti par setFieldConverted.
	 */
	private void compileFieldBitOperation(MainLeekBlock mainblock, JavaWriter writer, Expression expr, String helper, AI.BitOperation operation) {
		var declared = staticFieldType();
		compileStaticFieldOperation(mainblock, writer, expr, helper, "field_bit_eq", operation, declared == null ? null : JavaWriter.containerBitConversion(declared));
	}

	/** Comme compileFieldBitOperation pour `+=`…, par field_arithmetic_eq (cf JavaWriter.staticFieldArithmeticConversion). */
	private void compileFieldArithmeticOperation(MainLeekBlock mainblock, JavaWriter writer, Expression expr, String helper, AI.ArithmeticOperation operation) {
		var declared = staticFieldType();
		compileStaticFieldOperation(mainblock, writer, expr, helper, "field_arithmetic_eq", operation, declared == null ? null : JavaWriter.staticFieldArithmeticConversion(declared, expr.getType(), operation));
	}

	/** Type déclaré du champ statique `A.champ` (receveur classe), null pour un autre accès. */
	private Type staticFieldType() {
		return this.variable != null && this.variable.getVariableType() == VariableType.STATIC_FIELD
			&& object instanceof LeekVariable v && (v.getVariableType() == VariableType.CLASS || v.getVariableType() == VariableType.THIS_CLASS)
			? this.variable.getDeclaredType() : null;
	}

	/** `converted` (field_bit_eq…) vers `target` sur le champ statique, ou `helper` par compileFieldOperation sans cible. */
	private void compileStaticFieldOperation(MainLeekBlock mainblock, JavaWriter writer, Expression expr, String helper, String converted, Enum<?> operation, Type target) {
		if (target == null) {
			compileFieldOperation(mainblock, writer, helper, expr);
			return;
		}
		writeReceiver(mainblock, writer);
		writer.addCode("." + converted + "(\"" + field.getWord() + "\", ");
		expr.writeJavaCode(mainblock, writer, false);
		writer.addCode(JavaWriter.operationArguments(operation, target) + ")");
	}

	/**
	 * Écriture composée `objet.champ <op>= valeur` : tous les opérateurs passent par le
	 * même helper de runtime, au nom près. `coalesceNeeded` : la valeur n'est évaluée que
	 * si le champ est null (`??=`), et `receiver` écrit alors l'objet deux fois.
	 */
	private void compileFieldOperation(MainLeekBlock mainblock, JavaWriter writer, String helper, Expression expr, boolean coalesceNeeded, Runnable receiver) {
		var close = writer.openFieldResultConversion(this.type);
		writer.addCode(helper + "(");
		receiver.run();
		writer.addCode(", \"" + field.getWord() + "\", ");
		if (coalesceNeeded) {
			writer.addCode("field_coalesce_needed(");
			receiver.run();
			writer.addCode(", \"" + field.getWord() + "\") ? ");
		}
		expr.writeJavaCode(mainblock, writer, false);
		writer.addCode((coalesceNeeded ? " : null" : "") + ", " + mainblock.getWordCompiler().getCurrentClassVariable() + ")" + close);
	}

	@Override
	public Location getLocation() {
		if (field == null) {
			return new Location(object.getLocation(), dot.getLocation());
		}
		return new Location(object.getLocation(), field.getLocation());
	}

	@Override
	public Hover hover(Token token) {
		// `field` est nul sur un accès inachevé (`A.` en cours de frappe, que le parseur
		// construit tel quel), et la classe n'est résolue que par l'analyse : l'éditeur
		// interroge les deux états.
		if (object instanceof LeekVariable && field != null) {
			var v = (LeekVariable) object;
			if (v.getVariableType() == VariableType.CLASS) {
				var clazz = v.getClassDeclaration();

				var staticMember = clazz == null ? null : clazz.getStaticMember(field.getWord());
				if (staticMember != null) {
					return new Hover(staticMember.getType(), getLocation(), staticMember.getLocation());
				}
			}
		}
		// Survol d'un arbre jamais analysé : aucune expression n'a de type. Le survol
		// est le seul chemin qui y accède (le compilateur, lui, analyse toujours
		// avant), d'où le même garde-fou que `complete()` plus bas.
		var objectType = object.getType();
		var clazz = objectType == null ? null : objectType.getClassDeclaration();
		if (clazz != null && field != null) {
			var member = clazz.getMember(field.getWord());
			if (member != null) {
				return new Hover(member.getType(), getLocation(), member.getLocation());
			}
			member = clazz.getStaticMember(field.getWord());
			if (member != null) {
				return new Hover(member.getType(), getLocation(), member.getLocation());
			}
		}
		return new Hover(getType(), getLocation());
	}


	@Override
	public Complete complete(Token token) {
		var objectType = this.object.getType();
		if (objectType == null) {
			return new Complete(Type.ANY);
		}
		return objectType.complete();
	}

	public LeekVariable getVariable() {
		return this.variable;
	}

	public Token getDot() {
		return this.dot;
	}

	/**
	 * Write Java code for the object expression, adding a cast if the object's
	 * type was narrowed during analysis (e.g., from instanceof) but the Java
	 * code still produces the original (non-narrowed) type.
	 */
	private void writeObjectWithNarrowingCast(MainLeekBlock mainblock, JavaWriter writer) {
		if (object.getType() instanceof ClassType ct) {
			ClassType castTarget = null;

			// Case 1: object is a LeekObjectAccess whose type was narrowed (persisted on AST node)
			if (object instanceof LeekObjectAccess oa) {
				var fieldVar = oa.getVariable();
				if (fieldVar != null && fieldVar.getType() != ct) {
					castTarget = ct;
				}
			}
			// Case 2: object is a LeekVariable whose AST type is stale from narrowing
			// (the declaration variable's type was restored but the AST node's copy wasn't)
			if (castTarget == null && object instanceof LeekVariable lv) {
				var declVar = lv.getVariable();
				if (declVar != null && declVar.getType() != ct) {
					castTarget = ct;
				}
			}
			// Case 3: field was resolved on a different ClassType during analysis
			if (castTarget == null && resolvedOnClassType != null && resolvedOnClassType != ct) {
				castTarget = resolvedOnClassType;
			}

			if (castTarget != null) {
				writer.addCode("((");
				writer.addCode(castTarget.getJavaName(mainblock.getVersion()));
				writer.addCode(") ");
				object.writeJavaCode(mainblock, writer, false);
				writer.addCode(")");
				return;
			}
		}
		writer.writeCastReceiver(mainblock, object);
	}

	public Token getLastToken() {
		if (this.field != null) {
			return this.field;
		}
		return this.dot;
	}
}
