package cn.edu.nju.cs;

import java.util.Stack;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

import org.antlr.v4.runtime.tree.AbstractParseTreeVisitor;

public class MiniJavaParserExtendVisitor extends AbstractParseTreeVisitor<MiniJavaObject>
	   implements MiniJavaParserVisitor<MiniJavaObject> {

    private final Map<String, List<MethodInfo>> methodRegistry = new HashMap<>();
    private final Map<String, ClassInfo> classRegistry = new HashMap<>();
    private final Stack<MethodState> callStack = new Stack<>();
    private String arrayInitElemType = null; // expected element type for array initializer

	public MiniJavaParserExtendVisitor() { }

    @Override
    public MiniJavaObject visitCompilationUnit(MiniJavaParser.CompilationUnitContext ctx) {
        // 1. First pass: register all class declarations
        for (MiniJavaParser.ClassDeclarationContext cdCtx : ctx.classDeclaration()) {
            visitClassDeclaration(cdCtx);
        }

        // 2. Register global methods
        for (MiniJavaParser.MethodDeclarationContext mdCtx : ctx.methodDeclaration()) {
            visitMethodDeclaration(mdCtx);
        }

        // 3. Start the interpretation from the "main" method
        MiniJavaObject returnValue;
        List<MethodInfo> mains = methodRegistry.get("main");
        if (mains == null) RuntimeError.error();

        MethodInfo mainMethod = null;
        for (MethodInfo mi : mains) {
            if (mi.paramTypes.isEmpty()) {
                mainMethod = mi;
                break;
            }
        }
        if (mainMethod == null) RuntimeError.error();
        if (!"int".equals(mainMethod.returnType)) RuntimeError.error();

        returnValue = callMethod(mainMethod, new ArrayList<>(), null);

        int exitCode = 0;
        if (returnValue != null && MiniJavaObject.TypeUnit.isInteger(returnValue)) {
            exitCode = MiniJavaObject.TypeUnit.toInteger(returnValue);
        }

        System.out.println("Process exits with " + exitCode + ".");
        System.exit(exitCode & 0xFF);
        return null;
    }

    @Override
    public MiniJavaObject visitClassDeclaration(MiniJavaParser.ClassDeclarationContext ctx) {
        String className = ctx.identifier().getText();
        if (classRegistry.containsKey(className)) RuntimeError.error();

        ClassInfo ci = new ClassInfo();
        ci.name = className;
        ci.parentName = ctx.parentClassDeclaration() != null ? ctx.parentClassDeclaration().identifier().getText() : null;

        for (MiniJavaParser.ClassBodyDeclarationContext bdCtx : ctx.classBody().classBodyDeclaration()) {
            if (bdCtx.fieldDeclaration() != null) {
                // fieldDeclaration: typeType variableDeclarator ';'
                String fieldType = MiniJavaObject.TypeUnit.typeTypeToString(bdCtx.fieldDeclaration().typeType());
                String fieldName = bdCtx.fieldDeclaration().variableDeclarator().identifier().getText();
                if (ci.fields.containsKey(fieldName)) RuntimeError.error();
                ci.fields.put(fieldName, fieldType);
                if (bdCtx.fieldDeclaration().variableDeclarator().variableInitializer() != null) {
                    ci.fieldInitializers.put(fieldName, bdCtx.fieldDeclaration().variableDeclarator().variableInitializer());
                }
            } else if (bdCtx.methodDeclaration() != null) {
                MethodInfo mi = BuiltinMethods.makeMethodInfo(bdCtx.methodDeclaration());
                mi.className = className;
                // Duplicate method in same class: first definition wins
                boolean dup = ci.methods.stream().anyMatch(existing -> existing.name.equals(mi.name) && existing.paramTypes.equals(mi.paramTypes));
                if (!dup) ci.methods.add(mi);
            } else if (bdCtx.constructorDeclaration() != null) {
                ConstructorInfo cInfo = new ConstructorInfo();
                cInfo.className = className;
                cInfo.paramTypes = new ArrayList<>();
                cInfo.paramNames = new ArrayList<>();
                var fp = bdCtx.constructorDeclaration().formalParameters();
                if (fp.formalParameterList() != null) {
                    for (MiniJavaParser.FormalParameterContext pCtx : fp.formalParameterList().formalParameter()) {
                        cInfo.paramTypes.add(MiniJavaObject.TypeUnit.typeTypeToString(pCtx.typeType()));
                        cInfo.paramNames.add(pCtx.identifier().getText());
                    }
                }
                cInfo.body = bdCtx.constructorDeclaration().constructorBody;
                // Duplicate constructor in same class: first definition wins
                boolean dup = ci.constructors.stream().anyMatch(existing -> existing.paramTypes.equals(cInfo.paramTypes));
                if (!dup) ci.constructors.add(cInfo);
            }
        }

        classRegistry.put(className, ci);

        // Register class methods in the global method registry for method call resolution
        for (MethodInfo mi : ci.methods) {
            methodRegistry.computeIfAbsent(mi.name, k -> new ArrayList<>()).add(mi);
        }

        return null;
    }

    @Override
    public MiniJavaObject visitBlock(MiniJavaParser.BlockContext ctx) {
        MethodState ms = callStack.peek();
        ms.pushScope();
        try {
            visitChildren(ctx);
        } catch (ReturnValue rv) {
            ms.popScope();
            throw rv;
        }
        ms.popScope();
        return null;
    }

	@Override
	public MiniJavaObject visitBlockStatement(MiniJavaParser.BlockStatementContext ctx) {
        MethodState ms = callStack.peek();
        if (!ms.loopStack.empty() && ms.loopStack.peek() != MethodState.LoopState.LOOPING) { return null; }

		if (ctx.localVariableDeclaration() != null) {
			return visit(ctx.localVariableDeclaration());
		} else if (ctx.statement() != null) {
			return visit(ctx.statement());
		}
		return null;
	}

    @Override
    public MiniJavaObject visitLocalVariableDeclaration(MiniJavaParser.LocalVariableDeclarationContext ctx) {
        MethodState ms = callStack.peek();
        var topSymbolTable = ms.currentScope();

        if (ctx.VAR() != null) {
            // var identifier = expression
			String id = ctx.identifier().getText();
			if (topSymbolTable.containsKey(id)) { RuntimeError.error(); }
			if (ctx.expression() == null) { RuntimeError.error(); }
			MiniJavaObject rObj = visit(ctx.expression());
			if (rObj.type.equals("null")) { RuntimeError.error(); }
			rObj = evaluateCast(rObj.type, rObj, 1);
			topSymbolTable.put(id, rObj);
			return null;
        }

        // typeType variableDeclarator
        String fullType = MiniJavaObject.TypeUnit.typeTypeToString(ctx.typeType());
        String id = ctx.variableDeclarator().identifier().getText();
        if (topSymbolTable.containsKey(id)) { RuntimeError.error(); }

        if (ctx.variableDeclarator().variableInitializer() != null) {
            String savedElemType = arrayInitElemType;
            if (fullType.endsWith("[]")) {
                arrayInitElemType = fullType.substring(0, fullType.length() - 2);
            }
            MiniJavaObject initVal = visit(ctx.variableDeclarator().variableInitializer());
            arrayInitElemType = savedElemType;
            MiniJavaObject casted = evaluateCast(fullType, initVal, 0);
            topSymbolTable.put(id, casted);
        } else {
            // Default initialization
            MiniJavaObject defaultVal = MiniJavaObject.defaultValue(fullType);
            if (defaultVal == null) { RuntimeError.error(); }
            topSymbolTable.put(id, defaultVal);
        }
        return null;
    }

    @Override
    public MiniJavaObject visitVariableInitializer(MiniJavaParser.VariableInitializerContext ctx) {
        if (ctx.expression() != null) {
            return visit(ctx.expression());
        } else if (ctx.arrayInitializer() != null) {
            return visit(ctx.arrayInitializer());
        }
        return null;
    }

    @Override
    public MiniJavaObject visitArrayInitializer(MiniJavaParser.ArrayInitializerContext ctx) {
        List<MiniJavaParser.VariableInitializerContext> inits = ctx.variableInitializer();
        if (inits == null || inits.isEmpty()) {
            return new MiniJavaObject("[]", new MiniJavaObject[0]);
        }

        String savedElemType = arrayInitElemType;
        String innerElemType = null;
        if (savedElemType != null && savedElemType.endsWith("[]")) {
            innerElemType = savedElemType.substring(0, savedElemType.length() - 2);
        } else if (savedElemType != null) {
            innerElemType = savedElemType;
        }
        arrayInitElemType = innerElemType;

        // Evaluate all initializers
        List<MiniJavaObject> elements = new ArrayList<>();
        String commonType = null;
        for (MiniJavaParser.VariableInitializerContext init : inits) {
            MiniJavaObject val = visit(init);
            if (val == null) {
                elements.add(null);
            } else {
                if (innerElemType != null && !innerElemType.endsWith("[]")
                    && !val.type.endsWith("[]") && !val.type.equals("null")) {
                    val = evaluateCast(innerElemType, val, 0);
                }
                elements.add(val);
                if (commonType == null) {
                    commonType = val.type;
                }
            }
        }

        arrayInitElemType = savedElemType;

        String elemType;
        if (savedElemType != null) {
            elemType = savedElemType;
        } else if (commonType == null) {
            Object[] arr = new Object[elements.size()];
            return new MiniJavaObject("[]", arr);
        } else {
            elemType = commonType;
        }

        return MiniJavaObject.ArrayUnit.buildTypedArray(elements, elemType);
    }

    @Override
    public MiniJavaObject visitCreator(MiniJavaParser.CreatorContext ctx) {
        String baseType = ctx.createdName().primitiveType() != null
            ? ctx.createdName().primitiveType().getText()
            : ctx.createdName().identifier().getText();

        if (ctx.arrayCreatorRest() != null) {
            return visitArrayCreatorRest(ctx.arrayCreatorRest(), baseType);
        }

        // classCreatorRest: new ClassName(args)
        if (ctx.classCreatorRest() != null) {
            return createObject(baseType, ctx.classCreatorRest());
        }

        RuntimeError.error();
        return null;
    }

    private MiniJavaObject visitArrayCreatorRest(MiniJavaParser.ArrayCreatorRestContext ctx, String baseType) {
        // Count '[' ']' pairs
        int dimExprCount = ctx.expression().size();
        // Count '[' tokens directly (not from text, to avoid literals like '[')
        int totalDims = ctx.LBRACK().size();

        boolean hasInitializer = ctx.arrayInitializer() != null;

        if (hasInitializer) {
            // new int[] {1,2,3} or new int[][] {{1},{2}}
            String expectedType = baseType;
            for (int i = 0; i < totalDims; i++) expectedType += "[]";
            String savedElemType = arrayInitElemType;
            if (totalDims > 0) {
                arrayInitElemType = expectedType.substring(0, expectedType.length() - 2);
            }
            MiniJavaObject initVal = visit(ctx.arrayInitializer());
            arrayInitElemType = savedElemType;
            return evaluateCast(expectedType, initVal, 0);
        } else {
            // new int[5] or new int[5][] etc.
            if (dimExprCount == 0) {
                RuntimeError.error();
                return null;
            }
            // Evaluate dimension expressions
            int[] dims = new int[dimExprCount];
            for (int i = 0; i < dimExprCount; i++) {
                MiniJavaObject dimVal = visit(ctx.expression(i));
                if (!MiniJavaObject.TypeUnit.isInteger(dimVal)) RuntimeError.error();
                dims[i] = MiniJavaObject.TypeUnit.toInteger(dimVal);
                if (dims[i] < 0) RuntimeError.error();
            }

            String fullType = baseType;
            for (int i = 0; i < totalDims; i++) fullType += "[]";
            return MiniJavaObject.ArrayUnit.buildDefaultArray(fullType, dims);
        }
    }

    @Override
    public MiniJavaObject visitMethodCall(MiniJavaParser.MethodCallContext ctx) {
        List<MiniJavaObject> args = new ArrayList<>();
        if (ctx.arguments().expressionList() != null) {
            for (MiniJavaParser.ExpressionContext expCtx : ctx.arguments().expressionList().expression()) {
                args.add(visit(expCtx));
            }
        }

        // Handle super() — parent constructor call
        if (ctx.SUPER() != null) {
            MethodState ms = callStack.peek();
            MiniJavaObject thisObj = ms.currentThis;
            if (thisObj == null || thisObj.superObj == null) RuntimeError.error();
            // Find the parent class and its matching constructor
            ClassInfo parentCi = classRegistry.get(thisObj.superObj.type);
            if (parentCi == null) RuntimeError.error();
            // Overload resolution: find best matching constructor
            List<ConstructorInfo> bestCons = findBestByConversion(parentCi.constructors, args, c -> c.paramTypes);
            ConstructorInfo matchedConstr = null;
            if (bestCons.isEmpty()) {
                if (args.isEmpty() && parentCi.constructors.isEmpty()) {
                    return null; // default constructor, nothing to do
                }
                RuntimeError.error();
            } else if (bestCons.size() > 1) {
                RuntimeError.error(); // ambiguous even with conversion counts
            } else {
                matchedConstr = bestCons.get(0);
            }
            callConstructor(matchedConstr, args, thisObj.superObj);
            return null;
        }

        // Handle this() — constructor delegation
        if (ctx.THIS() != null) {
            MethodState ms = callStack.peek();
            MiniJavaObject thisObj = ms.currentThis;
            if (thisObj == null) RuntimeError.error();

            ClassInfo ci = classRegistry.get(thisObj.type);
            if (ci == null) RuntimeError.error();

            // Find matching constructor using overload resolution
            List<ConstructorInfo> best = findBestByConversion(ci.constructors, args, c -> c.paramTypes);
            if (best.isEmpty()) RuntimeError.error();
            if (best.size() > 1) RuntimeError.error();
            ConstructorInfo matched = best.get(0);
            callConstructor(matched, args, thisObj);
            return null;
        }

        String methodName = ctx.identifier().getText();

        // Try built-in methods first
        if (BuiltinMethods.isBuiltin(methodName)) {
            return BuiltinMethods.callBuiltinMethod(methodName, args, this::convertToStringIfObject);
        }

        // Overload resolution: find compatible user-defined methods
        List<MethodInfo> candidates = methodRegistry.get(methodName);
        if (candidates == null) RuntimeError.error();

        // When inside an instance method, restrict candidates to methods from
        // the current class hierarchy plus global methods to avoid ambiguity
        // when unrelated classes define methods with the same name/signature.
        // Phase 1 uses the DECLARED type (defining class), not the real type.
        MethodState ms = callStack.peek();
        if (ms.currentThis != null) {
            List<MethodInfo> filtered = new ArrayList<>();
            for (MethodInfo mi : candidates) {
                if (mi.className == null) {
                    filtered.add(mi);
                } else if (ClassHierarchy.isSubclassOf(ms.currentClassName, mi.className, classRegistry)) {
                    filtered.add(mi);
                }
            }
            if (filtered.isEmpty()) RuntimeError.error();
            candidates = filtered;
        }

        List<MethodInfo> best = findBestByConversion(candidates, args, m -> m.paramTypes);
        if (best.isEmpty()) RuntimeError.error();
        if (best.size() > 1) {
            // Prefer most derived class's method for same-signature overrides
            MethodInfo mostDerived = best.get(0);
            for (MethodInfo mi : best) {
                if (mi.className != null && mostDerived.className != null
                    && ClassHierarchy.isSubclassOf(mi.className, mostDerived.className, classRegistry)) {
                    mostDerived = mi;
                }
            }
            for (MethodInfo mi : best) {
                if (mi != mostDerived) {
                    if (mi.className == null || mostDerived.className == null
                        || !ClassHierarchy.isSubclassOf(mostDerived.className, mi.className, classRegistry)) {
                        RuntimeError.error();
                    }
                }
            }
            MethodInfo selected = mostDerived;
            if (selected.className != null) {
                MiniJavaObject thisObj = ms.currentThis;
                if (thisObj == null) RuntimeError.error();
                return callMethod(selected, args, thisObj);
            }
            return callMethod(selected, args, null);
        }
        MethodInfo selected = best.get(0);
        if (selected.className != null) {
            MiniJavaObject thisObj = ms.currentThis;
            if (thisObj == null) RuntimeError.error();
            return callMethod(selected, args, thisObj);
        }
        return callMethod(selected, args, null);
    }

    @Override
    public MiniJavaObject visitStatement(MiniJavaParser.StatementContext ctx) {
        if        (ctx.block()      != null) { return visit(ctx.block());
        } else if (ctx.IF()         != null) { return visitStatementIF(ctx);
        } else if (ctx.WHILE()      != null) { return visitStatementWHILE(ctx);
        } else if (ctx.FOR()        != null) { return visitStatementFOR(ctx);
        } else if (ctx.RETURN()     != null) { return visitStatementRETURN(ctx);
        } else if (ctx.BREAK()      != null) { return visitStatementBREAK(ctx);
        } else if (ctx.CONTINUE()   != null) { return visitStatementCONTINUE(ctx);
        } else if (ctx.expression() != null) { return visit(ctx.expression());
        } else if (ctx.SEMI()       != null && ctx.getChildCount() == 1) {
        } else { RuntimeError.error(); }

        return null;
    }

	@Override
	public MiniJavaObject visitForInit(MiniJavaParser.ForInitContext ctx) {
		if (ctx.localVariableDeclaration() != null) {
			visit(ctx.localVariableDeclaration());
		} else if (ctx.expressionList() != null) {
			visit(ctx.expressionList());
		}
		return null;
	}

    @Override
    public MiniJavaObject visitLiteral(MiniJavaParser.LiteralContext ctx) {
        if (ctx.DECIMAL_LITERAL() != null) {
            return new MiniJavaObject("int", Integer.parseInt(ctx.getText()), true);
        } else if (ctx.STRING_LITERAL() != null) {
            String lit = ctx.getText();
            return new MiniJavaObject("string", lit.substring(1, lit.length() - 1), true);
        } else if (ctx.BOOL_LITERAL() != null) {
            return new MiniJavaObject("boolean", "true".equals(ctx.getText()), true);
        } else if (ctx.CHAR_LITERAL() != null) {
            String lit = ctx.getText();
            char charValue = lit.charAt(1);
            return new MiniJavaObject("char", (int) charValue, true);
        } else if (ctx.NULL_LITERAL() != null) {
            return new MiniJavaObject("null", null, true);
        }
        return null;
    }

    @Override
    public MiniJavaObject visitIdentifier(MiniJavaParser.IdentifierContext ctx) {
        String id = ctx.getText();
        MiniJavaObject result = callStack.peek().lookupVariable(id);
        if (result != null) return result;
        RuntimeError.error();
        return null;
    }

    @Override
    public MiniJavaObject visitPrimitiveType(MiniJavaParser.PrimitiveTypeContext ctx) {
        String type = ctx.getText();
        return MiniJavaObject.defaultValue(type);
    }

    @Override
    public MiniJavaObject visitPrimary(MiniJavaParser.PrimaryContext ctx) {
		if (ctx.getChildCount() == 3) {
            if (ctx.LPAREN() != null || ctx.expression() != null) {
                return visit(ctx.expression());
            }
        }
        // Handle "this" keyword
        if (ctx.THIS() != null) {
            MethodState ms = callStack.peek();
            if (ms.currentThis == null) RuntimeError.error();
            return ms.currentThis;
        }

        // Handle "super" keyword (standalone — used as left side of dot expressions)
        if (ctx.SUPER() != null) {
            MethodState ms = callStack.peek();
            if (ms.currentThis == null) RuntimeError.error();
            return ms.currentThis;
        }

        return visitChildren(ctx);
    }

    @Override
    public MiniJavaObject visitExpression(MiniJavaParser.ExpressionContext ctx) {
        // methodCall as expression (child 0 is MethodCallContext)
        if (ctx.methodCall() != null && ctx.getChildCount() == 1) {
            return visit(ctx.methodCall());
        }

        // NEW creator
        if (ctx.NEW() != null && ctx.creator() != null && ctx.getChildCount() <= 2) {
            return visit(ctx.creator());
        }

        // Ternary expression: expr ? expr : expr
        if (ctx.getChildCount() == 5 && ctx.getChild(1).getText().equals("?")) {
            return evaluateExpression3(ctx);
        }

        // Array access: expression '[' expression ']'
        if (ctx.LBRACK() != null && ctx.RBRACK() != null && ctx.expression().size() == 2) {
            return evaluateArrayAccess(ctx);
        }

        // Prefix unary
        if (ctx.prefix != null) {
            String op = ctx.prefix.getText();
            return evaluatePrefixUnary(op, ctx.expression(0));
        }

        // Postfix unary
        if (ctx.postfix != null) {
            String op = ctx.postfix.getText();
            return evaluatePostfixUnary(op, ctx.expression(0));
        }

        // Instanceof: expression instanceof typeType
        if (ctx.INSTANCEOF() != null) {
            return evaluateInstanceOf(ctx);
        }

        // Cast: (type) expression
        if (ctx.typeType() != null) {
            return evaluateCast(MiniJavaObject.TypeUnit.typeTypeToString(ctx.typeType()), visit(ctx.expression(0)), 1);
        }

        // Simple primary
        if (ctx.bop == null) {
            return visitChildren(ctx);
        }

        // Dot expression: obj.field or obj.method()
        if (ctx.bop.getType() == MiniJavaParser.DOT) {
            return evaluateDotExpression(ctx);
        }

        // Binary operations
        int opType = ctx.bop.getType();
        switch (opType) {
            case MiniJavaParser.AND:
            case MiniJavaParser.OR:
                return evaluateLogical(opType, ctx);
            case MiniJavaParser.ASSIGN:
            case MiniJavaParser.ADD_ASSIGN:
            case MiniJavaParser.SUB_ASSIGN:
            case MiniJavaParser.MUL_ASSIGN:
            case MiniJavaParser.DIV_ASSIGN:
            case MiniJavaParser.AND_ASSIGN:
            case MiniJavaParser.OR_ASSIGN:
            case MiniJavaParser.XOR_ASSIGN:
            case MiniJavaParser.MOD_ASSIGN:
            case MiniJavaParser.LSHIFT_ASSIGN:
            case MiniJavaParser.RSHIFT_ASSIGN:
            case MiniJavaParser.URSHIFT_ASSIGN:
                return evaluateAssignment(opType, ctx);
            default:
                MiniJavaObject left = visit(ctx.expression(0));
                MiniJavaObject right = visit(ctx.expression(1));
                if (opType != MiniJavaParser.EQUAL && opType != MiniJavaParser.NOTEQUAL) {
                    if (left.value == null || right.value == null) {
                        // Allow null in string concatenation: "hello" + null → "hellonull"
                        if (!(opType == MiniJavaParser.ADD
                              && (MiniJavaObject.TypeUnit.isString(left)
                                  || MiniJavaObject.TypeUnit.isString(right)))) {
                            RuntimeError.error();
                        }
                    }
                }
                return TypeOperations.evaluateBinary(opType, left, right, classRegistry);
        }
    }

	@Override
	public MiniJavaObject visitExpressionList(MiniJavaParser.ExpressionListContext ctx) {
		if (ctx.expression() != null) {
			for (MiniJavaParser.ExpressionContext expCtx : ctx.expression()) {
				visit(expCtx);
			}
		}
		return null;
	}

    @Override
    public MiniJavaObject visitMethodDeclaration(MiniJavaParser.MethodDeclarationContext ctx) {
        BuiltinMethods.registerMethod(ctx, methodRegistry, null);
        return null;
    }

    @Override public MiniJavaObject visitParExpression(MiniJavaParser.ParExpressionContext ctx)                     { return visit(ctx.expression()); }
    @Override public MiniJavaObject visitFormalParameters(MiniJavaParser.FormalParametersContext ctx)               { return visitChildren(ctx); }
    @Override public MiniJavaObject visitFormalParameterList(MiniJavaParser.FormalParameterListContext ctx)         { return visitChildren(ctx); }
    @Override public MiniJavaObject visitFormalParameter(MiniJavaParser.FormalParameterContext ctx)                 { return visitChildren(ctx); }
    @Override public MiniJavaObject visitTypeType(MiniJavaParser.TypeTypeContext ctx)                               { return visitChildren(ctx); }
    @Override public MiniJavaObject visitVariableDeclarator(MiniJavaParser.VariableDeclaratorContext ctx)           { return visitChildren(ctx); }
    @Override public MiniJavaObject visitCreatedName(MiniJavaParser.CreatedNameContext ctx)                         { return visitChildren(ctx); }
    @Override public MiniJavaObject visitArguments(MiniJavaParser.ArgumentsContext ctx)                             { return visitChildren(ctx); }
    @Override public MiniJavaObject visitArrayCreatorRest(MiniJavaParser.ArrayCreatorRestContext ctx)               { return null; }
    @Override public MiniJavaObject visitClassCreatorRest(MiniJavaParser.ClassCreatorRestContext ctx)               { return null; }
    @Override public MiniJavaObject visitForControl(MiniJavaParser.ForControlContext ctx)                           { return null; }
    @Override public MiniJavaObject visitParentClassDeclaration(MiniJavaParser.ParentClassDeclarationContext ctx)   { return visitChildren(ctx); }
    @Override public MiniJavaObject visitClassBody(MiniJavaParser.ClassBodyContext ctx)                             { return visitChildren(ctx); }
    @Override public MiniJavaObject visitClassBodyDeclaration(MiniJavaParser.ClassBodyDeclarationContext ctx)       { return visitChildren(ctx); }
    @Override public MiniJavaObject visitFieldDeclaration(MiniJavaParser.FieldDeclarationContext ctx)               { return visitChildren(ctx); }
    @Override public MiniJavaObject visitConstructorDeclaration(MiniJavaParser.ConstructorDeclarationContext ctx)   { return visitChildren(ctx); }

    private MiniJavaObject callMethod(MethodInfo mi, List<MiniJavaObject> args, MiniJavaObject instance) {
        if (instance != null && !instance.isClassInstance()) RuntimeError.error();

        MethodState ms = new MethodState();
        callStack.push(ms);
        try {
            ms.pushScope();

            if (instance != null) {
                // If it's an instance method, bind "this" to the instance
                ms.currentThis = instance;
                ms.currentScope().put("this", instance);
                ms.currentClassName = mi.className; // class that defines this method
            }

            // Bind arguments with implicit conversion
            for (int i = 0; i < mi.paramNames.size(); i++) {
                String paramName = mi.paramNames.get(i);
                String paramType = mi.paramTypes.get(i);
                MiniJavaObject arg = args.get(i);
                MiniJavaObject bound = evaluateCast(paramType, arg, 2);
                ms.currentScope().put(paramName, bound);
            }

            try {
                // Interpret the method body
                for (MiniJavaParser.BlockStatementContext bsCtx : mi.body.blockStatement()) {
                    if (!ms.loopStack.empty() && ms.loopStack.peek() != MethodState.LoopState.LOOPING) continue;
                    visit(bsCtx);
                }
            } catch (ReturnValue rv) {
                // Check return
                MiniJavaObject ret = rv.value;
                if ("void".equals(mi.returnType)) {
                    if (ret != null) RuntimeError.error();
                } else {
                    if (ret == null) RuntimeError.error();
                    ret = evaluateCast(mi.returnType, ret, 0);
                }
                return ret;
            }

            if ("void".equals(mi.returnType)) { return null; }
            RuntimeError.error();
            return null;
        } finally {
            callStack.pop();
        }
    }

    private void callConstructor(ConstructorInfo cInfo, List<MiniJavaObject> args, MiniJavaObject instance) {
        MethodState ms = new MethodState();
        callStack.push(ms);
        try {
            ms.pushScope();

            ms.currentThis = instance;
            ms.currentClassName = cInfo.className;

            // Bind arguments
            for (int i = 0; i < cInfo.paramNames.size(); i++) {
                String paramName = cInfo.paramNames.get(i);
                String paramType = cInfo.paramTypes.get(i);
                MiniJavaObject arg = args.get(i);
                MiniJavaObject bound = evaluateCast(paramType, arg, 2);
                ms.currentScope().put(paramName, bound);
            }

            // Steps 1-2: constructor chaining and superclass constructor call
            List<MiniJavaParser.BlockStatementContext> statements = cInfo.body.blockStatement();
            boolean hasExplicitSuper = false;
            boolean hasExplicitThis = false;
            int startIndex = 0;

            if (!statements.isEmpty()) {
                MiniJavaParser.BlockStatementContext first = statements.get(0);
                if (first.statement() != null && first.statement().expression() != null) {
                    MiniJavaParser.ExpressionContext expCtx = first.statement().expression();
                    if (expCtx.methodCall() != null) {
                        if (expCtx.methodCall().SUPER() != null) {
                            hasExplicitSuper = true;
                        } else if (expCtx.methodCall().THIS() != null) {
                            hasExplicitThis = true;
                        }
                    }
                }
            }

            if (hasExplicitThis) {
                // Step 1: this() delegates to another constructor
                visit(statements.get(0));
                startIndex = 1;
                // Steps 2-3 skipped (handled by delegated constructor)
            } else {
                if (hasExplicitSuper) {
                    // Step 1: super() explicit parent constructor invocation
                    visit(statements.get(0));
                    startIndex = 1;
                } else if (instance.superObj != null) {
                    // Step 2: implicitly call parent's no-arg constructor
                    ClassInfo parentCi = classRegistry.get(instance.superObj.type);
                    if (parentCi != null) {
                        ConstructorInfo parentConstr = null;
                        for (ConstructorInfo pc : parentCi.constructors) {
                            if (pc.paramTypes.isEmpty()) { parentConstr = pc; break; }
                        }
                        if (parentConstr != null) {
                            callConstructor(parentConstr, new ArrayList<>(), instance.superObj);
                        } else if (parentCi.constructors.isEmpty()) {
                            executeDefaultConstructorChain(parentCi, instance.superObj);
                        } else {
                            RuntimeError.error();
                        }
                    }
                }

                // Step 3: execute field initializers for this class
                executeFieldInitializers(cInfo.className);
            }

            // this()/super() must be the first statement — check remaining statements
            for (int i = startIndex; i < statements.size(); i++) {
                MiniJavaParser.BlockStatementContext stmt = statements.get(i);
                if (stmt.statement() != null && stmt.statement().expression() != null) {
                    MiniJavaParser.ExpressionContext expCtx = stmt.statement().expression();
                    if (expCtx.methodCall() != null) {
                        if (expCtx.methodCall().THIS() != null || expCtx.methodCall().SUPER() != null) {
                            RuntimeError.error();
                        }
                    }
                }
            }

            // Step 4: execute remaining constructor body
            try {
                for (int i = startIndex; i < statements.size(); i++) {
                    if (!ms.loopStack.empty() && ms.loopStack.peek() != MethodState.LoopState.LOOPING) continue;
                    visit(statements.get(i));
                }
            } catch (ReturnValue rv) {
                // Constructors don't return values
                RuntimeError.error();
            }
        } finally {
            callStack.pop();
        }
    }

    // ==================== STATEMENT HELPERS ====================

    private void executeFieldInitializers(String className) {
        ClassInfo ci = classRegistry.get(className);
        if (ci == null) return;
        for (Map.Entry<String, MiniJavaParser.VariableInitializerContext> entry : ci.fieldInitializers.entrySet()) {
            String fieldName = entry.getKey();
            String fieldType = ci.fields.get(fieldName);
            MiniJavaParser.VariableInitializerContext initCtx = entry.getValue();
            MiniJavaObject initVal = visit(initCtx);
            MiniJavaObject casted = evaluateCast(fieldType, initVal, 0);
            callStack.peek().currentThis.putField(fieldName, casted);
        }
    }

    private void executeDefaultConstructorChain(ClassInfo ci, MiniJavaObject instance) {
        MethodState ms = new MethodState();
        callStack.push(ms);
        try {
            ms.pushScope();
            ms.currentThis = instance;
            ms.currentClassName = ci.name;

            // Step 2: implicitly call parent's no-arg constructor
            if (instance.superObj != null) {
                ClassInfo parentCi = classRegistry.get(instance.superObj.type);
                if (parentCi != null) {
                    ConstructorInfo parentConstr = null;
                    for (ConstructorInfo pc : parentCi.constructors) {
                        if (pc.paramTypes.isEmpty()) { parentConstr = pc; break; }
                    }
                    if (parentConstr != null) {
                        callConstructor(parentConstr, new ArrayList<>(), instance.superObj);
                    } else if (parentCi.constructors.isEmpty()) {
                        executeDefaultConstructorChain(parentCi, instance.superObj);
                    } else {
                        RuntimeError.error();
                    }
                }
            }

            // Step 3: execute field initializers for this class
            executeFieldInitializers(ci.name);
        } finally {
            callStack.pop();
        }
    }

    private MiniJavaObject visitStatementRETURN(MiniJavaParser.StatementContext ctx) {
        MiniJavaObject retVal = null;
        if (ctx.expression() != null) {
            retVal = visit(ctx.expression());
        }
        throw new ReturnValue(retVal);
    }

    private MiniJavaObject visitStatementIF(MiniJavaParser.StatementContext ctx) {
        var condition = visit(ctx.parExpression());
        if (!MiniJavaObject.TypeUnit.isBoolean(condition) || condition.value == null) {
            RuntimeError.error();
        }

        if (condition.value.equals(true)) {
            return visit(ctx.statement(0));
        } else if (ctx.statement(1) != null) {
            return visit(ctx.statement(1));
        }
        return null;
    }

    private MiniJavaObject visitStatementWHILE(MiniJavaParser.StatementContext ctx) {
        MethodState ms = callStack.peek();
        while (true) {
            var condition = visit(ctx.parExpression());
            if (!MiniJavaObject.TypeUnit.isBoolean(condition) || condition.value == null) {
                RuntimeError.error();
            }

            if (condition.value.equals(true)) {
                ms.loopStack.push(MethodState.LoopState.LOOPING);
                try {
                    visit(ctx.statement(0));
                } catch (ReturnValue rv) {
                    ms.loopStack.pop();
                    throw rv;
                }
                MethodState.LoopState state = ms.loopStack.pop();
                if (state == MethodState.LoopState.BREAK_VISITED) { break; }
            } else {
                break;
            }
        }
        return null;
    }

    private MiniJavaObject visitStatementFOR(MiniJavaParser.StatementContext ctx) {
        MethodState ms = callStack.peek();
        ms.pushScope();
        var forInit = ctx.forControl().forInit();
        if (forInit != null) { visit(forInit); }

        try {
            while (true) {
                var forCondition = ctx.forControl().expression();
                if (forCondition != null) {
                    var condition = visit(forCondition);
                    if (!MiniJavaObject.TypeUnit.isBoolean(condition) || condition.value == null) {
                        RuntimeError.error();
                    }
                    if (condition.value.equals(false)) { break; }
                }

                ms.loopStack.push(MethodState.LoopState.LOOPING);
                try {
                    visit(ctx.statement(0));
                } catch (ReturnValue rv) {
                    ms.loopStack.pop();
                    throw rv;
                }
                MethodState.LoopState state = ms.loopStack.pop();
                if (state == MethodState.LoopState.BREAK_VISITED) { break; }

                var forUpdate = ctx.forControl().forUpdate;
                if (forUpdate != null) { visit(forUpdate); }
            }
        } finally {
            ms.popScope();
        }
        return null;
    }

    private MiniJavaObject visitLoopJump(MiniJavaParser.StatementContext ctx, MethodState.LoopState target) {
        MethodState ms = callStack.peek();
        if (ms.loopStack.empty()) { RuntimeError.error(); }
        ms.loopStack.pop();
        ms.loopStack.push(target);
        return null;
    }

    private MiniJavaObject visitStatementBREAK(MiniJavaParser.StatementContext ctx) {
        return visitLoopJump(ctx, MethodState.LoopState.BREAK_VISITED);
    }

    private MiniJavaObject visitStatementCONTINUE(MiniJavaParser.StatementContext ctx) {
        return visitLoopJump(ctx, MethodState.LoopState.CONTINUE_VISITED);
    }

    // ==================== EXPRESSION EVALUATION HELPERS ====================

    private MiniJavaObject evaluateArrayAccess(MiniJavaParser.ExpressionContext ctx) {
        MiniJavaObject array = visit(ctx.expression(0));
        MiniJavaObject index = visit(ctx.expression(1));
        if (!MiniJavaObject.TypeUnit.isInteger(index)) RuntimeError.error();
        int idx = MiniJavaObject.TypeUnit.toInteger(index);
        if (array == null || array.value == null) RuntimeError.error();

        if (array.value instanceof int[] arr) {
            if (idx < 0 || idx >= arr.length) RuntimeError.error();
            return new MiniJavaObject("int", arr[idx]);
        } else if (array.value instanceof char[] arr) {
            if (idx < 0 || idx >= arr.length) RuntimeError.error();
            return new MiniJavaObject("char", (int) arr[idx]);
        } else if (array.value instanceof boolean[] arr) {
            if (idx < 0 || idx >= arr.length) RuntimeError.error();
            return new MiniJavaObject("boolean", arr[idx]);
        } else if (array.value instanceof String[] arr) {
            if (idx < 0 || idx >= arr.length) RuntimeError.error();
            return new MiniJavaObject("string", arr[idx]);
        } else if (array.value instanceof Object[] arr) {
            if (idx < 0 || idx >= arr.length) RuntimeError.error();
            if (arr[idx] instanceof MiniJavaObject mo) return mo;
            if (arr[idx] instanceof int[] ia) return new MiniJavaObject("int[]", ia);
            if (arr[idx] instanceof char[] ca) return new MiniJavaObject("char[]", ca);
            if (arr[idx] instanceof boolean[] ba) return new MiniJavaObject("boolean[]", ba);
            if (arr[idx] instanceof String[] sa) return new MiniJavaObject("string[]", sa);
            if (arr[idx] instanceof Object[] oa) {
                // Infer type from the outer array's type
                String outerType = array.type;
                String innerType = outerType.endsWith("[]") ? outerType.substring(0, outerType.length() - 2) : "[]";
                return new MiniJavaObject(innerType, oa);
            }
            return new MiniJavaObject("null", arr[idx]);
        }
        RuntimeError.error();
        return null;
    }

    private MiniJavaObject evaluateExpression3(MiniJavaParser.ExpressionContext ctx) {
        MiniJavaObject condition = visit(ctx.expression(0));
        if (!MiniJavaObject.TypeUnit.isBoolean(condition)) { RuntimeError.error(); }
        boolean cond = (boolean) condition.value;
        if (cond) {
            return visit(ctx.expression(1));
        } else {
            return visit(ctx.expression(2));
        }
    }

    private MiniJavaObject evaluatePrefixUnary(String op, MiniJavaParser.ExpressionContext ctx) {
        return evaluateUnary(op, ctx, true);
    }

    private MiniJavaObject evaluatePostfixUnary(String op, MiniJavaParser.ExpressionContext ctx) {
        return evaluateUnary(op, ctx, false);
    }

    private MiniJavaObject evaluateUnary(String op, MiniJavaParser.ExpressionContext ctx, boolean isPrefix) {
        MiniJavaObject operand = visit(ctx);
        switch (op) {
            case "+":
                if (MiniJavaObject.TypeUnit.isInteger(operand))
                    return new MiniJavaObject("int", MiniJavaObject.TypeUnit.toInteger(operand));
                break;
            case "-":
                if (MiniJavaObject.TypeUnit.isInteger(operand))
                    return new MiniJavaObject("int", -MiniJavaObject.TypeUnit.toInteger(operand));
                break;
            case "~":
                if (MiniJavaObject.TypeUnit.isInteger(operand))
                    return new MiniJavaObject("int", ~MiniJavaObject.TypeUnit.toInteger(operand));
                break;
            case "not":
                if (MiniJavaObject.TypeUnit.isBoolean(operand))
                    return new MiniJavaObject("boolean", !MiniJavaObject.TypeUnit.toBoolean(operand));
                break;
            case "++":
                if (MiniJavaObject.TypeUnit.isInteger(operand)) {
                    int newVal = MiniJavaObject.TypeUnit.toInteger(operand) + 1;
                    MiniJavaObject newObj = new MiniJavaObject(operand.type, newVal);
                    updateScope(ctx, newObj);
                    return isPrefix ? newObj : operand;
                }
                break;
            case "--":
                if (MiniJavaObject.TypeUnit.isInteger(operand)) {
                    int newVal = MiniJavaObject.TypeUnit.toInteger(operand) - 1;
                    MiniJavaObject newObj = new MiniJavaObject(operand.type, newVal);
                    updateScope(ctx, newObj);
                    return isPrefix ? newObj : operand;
                }
                break;
            default: break;
        }
        RuntimeError.error();
        return null;
    }

    private MiniJavaObject evaluateCast(String targetType, MiniJavaObject operand, int mode) {
        if (operand == null) RuntimeError.error();
        // Object type casting (upcasting): (ParentType) childObj
        // Must be checked BEFORE the null-value check since class instances have null value
        if (operand.isClassInstance()) {
            if (targetType.equals(operand.type)) {
                return operand;
            }
            if (classRegistry.containsKey(targetType)) {
                if (ClassHierarchy.isInstanceOf(operand, targetType)) {
                    // Upcast: return shallow copy with updated declared type
                    // so the caller's reference is not affected
                    MiniJavaObject upcasted = new MiniJavaObject(operand.type, operand.value);
                    upcasted.superObj = operand.superObj;
                    upcasted.declType = targetType;
                    return upcasted;
                }
                RuntimeError.error();
            }
            RuntimeError.error();
        }

        if (operand.value == null) {
            // null can be cast to any array type or class type
            if (targetType.endsWith("[]")) {
                return new MiniJavaObject(targetType, null);
            }
            if (classRegistry.containsKey(targetType)) {
                return new MiniJavaObject(targetType, null);
            }
            RuntimeError.error();
        }
        if (targetType.equals(operand.type)) {
            return new MiniJavaObject(operand.type, operand.value);
        }
        // Array to array assignment
        if (targetType.endsWith("[]") && operand.type.endsWith("[]")) {
            return new MiniJavaObject(targetType, operand.value);
        }
        // int <-> char: char->int always allowed (widening); int->char gated by mode
        // mode 0=only literals, mode 1=always, mode 2=never
        if ("int".equals(operand.type) && "char".equals(targetType)) {
            if (mode == 2) { RuntimeError.error(); }
            if (mode == 0 && !operand.isLiteral) { RuntimeError.error(); }
            if (mode == 0 && operand.isLiteral) {
                int ival = MiniJavaObject.TypeUnit.toInteger(operand);
                if (ival < -128 || ival > 127) { RuntimeError.error(); }
            }
        }
        if (("int".equals(targetType) || "char".equals(targetType)) && MiniJavaObject.TypeUnit.isInteger(operand)) {
            int val = MiniJavaObject.TypeUnit.toInteger(operand);
            if ("int".equals(targetType)) {
                return new MiniJavaObject("int", val);
            } else {
                return new MiniJavaObject("char", (int)(byte) val);
            }
        }
        RuntimeError.error();
        return null;
    }

    private MiniJavaObject evaluateLogical(int opType, MiniJavaParser.ExpressionContext ctx) {
        MiniJavaObject obj1 = visit(ctx.expression(0));
        if (!MiniJavaObject.TypeUnit.isBoolean(obj1)) { RuntimeError.error(); }
        Boolean leftValue = (Boolean) obj1.value;

        switch (opType) {
            case MiniJavaParser.AND:
                if (leftValue) {
                    MiniJavaObject obj2 = visit(ctx.expression(1));
                    if (!MiniJavaObject.TypeUnit.isBoolean(obj2)) { RuntimeError.error(); }
                    return obj2;
                } else {
                    return new MiniJavaObject("boolean", false);
                }
            case MiniJavaParser.OR:
                if (!leftValue) {
                    MiniJavaObject obj2 = visit(ctx.expression(1));
                    if (!MiniJavaObject.TypeUnit.isBoolean(obj2)) { RuntimeError.error(); }
                    return obj2;
                } else {
                    return new MiniJavaObject("boolean", true);
                }
            default:
                RuntimeError.error();
        }
        return null;
    }

    private MiniJavaObject evaluateAssignment(int opType, MiniJavaParser.ExpressionContext ctx) {
        // For array access assignment, handle differently
        if (ctx.expression(0).LBRACK() != null) {
            return evaluateArrayAssignment(opType, ctx);
        }

        // For field assignment (obj.field = value)
        if (ctx.expression(0).bop != null
            && ctx.expression(0).bop.getType() == MiniJavaParser.DOT
            && ctx.expression(0).identifier() != null
        ) {
            return evaluateFieldAssignment(opType, ctx);
        }

        MiniJavaObject obj1 = visit(ctx.expression(0));
        MiniJavaObject obj2 = visit(ctx.expression(1));
        MiniJavaObject result;

        if (opType == MiniJavaParser.ASSIGN) {
            // Use declared type of LHS for compatibility check, not the runtime type.
            String lhsDeclType = obj1.effectiveDeclType();
            result = evaluateCast(lhsDeclType, obj2, 0);
            updateScope(ctx.expression(0), result);
            return result;
        }

        if (MiniJavaObject.TypeUnit.isString(obj1)) {
            switch (opType) {
                case MiniJavaParser.ADD_ASSIGN: {
                    String resultString = MiniJavaObject.TypeUnit.toString(obj1) + MiniJavaObject.TypeUnit.toString(obj2);
                    result = new MiniJavaObject("string", resultString);
                    updateScope(ctx.expression(0), result);
                    return result;
                }
                default:
                    RuntimeError.error();
            }
        }

        if (!MiniJavaObject.TypeUnit.isInteger(obj1) || !MiniJavaObject.TypeUnit.isInteger(obj2)) {
            RuntimeError.error();
        }

        int lValue = MiniJavaObject.TypeUnit.toInteger(obj1);
        int rValue = MiniJavaObject.TypeUnit.toInteger(obj2);
        int resultInteger = MiniJavaObject.CalculateUnit.evaluateIntegerAssignmentOperation(opType, lValue, rValue);
        result = evaluateCast(obj1.type, new MiniJavaObject("int", resultInteger), 1);
        updateScope(ctx.expression(0), result);
        return result;
    }

    private MiniJavaObject evaluateArrayAssignment(int opType, MiniJavaParser.ExpressionContext ctx) {
        MiniJavaObject array = visit(ctx.expression(0).expression(0));
        MiniJavaObject index = visit(ctx.expression(0).expression(1));
        if (!MiniJavaObject.TypeUnit.isInteger(index)) RuntimeError.error();
        int idx = MiniJavaObject.TypeUnit.toInteger(index);
        if (array == null || array.value == null) RuntimeError.error();

        MiniJavaObject value = visit(ctx.expression(1));
        MiniJavaObject result;

        if (opType == MiniJavaParser.ASSIGN) {
            String elemType = array.type.substring(0, array.type.length() - 2); // Remove "[]"
            value = evaluateCast(elemType, value, 0);
            MiniJavaObject.ArrayUnit.setArrayElement(array, idx, value);
            return value;
        }

        // Compound assignment: read current value, compute, store
        MiniJavaObject current = evaluateArrayAccess(ctx.expression(0));
        if (opType == MiniJavaParser.ADD_ASSIGN && MiniJavaObject.TypeUnit.isString(current) && MiniJavaObject.TypeUnit.isString(value)) {
            String resultString = (String) current.value + MiniJavaObject.TypeUnit.toString(value);
            result = new MiniJavaObject("string", resultString);
        } else if (MiniJavaObject.TypeUnit.isInteger(current) && MiniJavaObject.TypeUnit.isInteger(value)) {
            int lVal = MiniJavaObject.TypeUnit.toInteger(current);
            int rVal = MiniJavaObject.TypeUnit.toInteger(value);
            int resultInt = MiniJavaObject.CalculateUnit.evaluateIntegerAssignmentOperation(opType, lVal, rVal);
            result = evaluateCast(current.type, new MiniJavaObject("int", resultInt), 1);
        } else {
            RuntimeError.error();
            return null;
        }
        MiniJavaObject.ArrayUnit.setArrayElement(array, idx, result);
        return result;
    }

    private MiniJavaObject evaluateFieldAssignment(int opType, MiniJavaParser.ExpressionContext ctx) {
        // ctx.expression(0) is the dot expression: obj.field
        MiniJavaObject obj = visit(ctx.expression(0).expression(0));
        String fieldName = ctx.expression(0).identifier().getText();
        MethodState ms = callStack.peek();

        String startType = obj.effectiveDeclType();

        // Handle SUPER.field assignment: start lookup from parent
        if (ctx.expression(0).expression(0).getChildCount() == 1
            && ctx.expression(0).expression(0).primary() != null
            && ctx.expression(0).expression(0).primary().SUPER() != null) {
            if (obj == null || obj.superObj == null) RuntimeError.error();
            obj = obj.superObj;
            startType = obj.type;
        } else if (ctx.expression(0).expression(0).getChildCount() == 1
                   && ctx.expression(0).expression(0).primary() != null
                   && ctx.expression(0).expression(0).primary().THIS() != null) {
            startType = ms.currentClassName;
        }

        MiniJavaObject value = visit(ctx.expression(1));
        MiniJavaObject result;

        if (opType == MiniJavaParser.ASSIGN) {
            result = evaluateCast(getFieldDeclaredType(obj, fieldName), value, 0);
            ClassHierarchy.setFieldValue(obj, fieldName, result, startType);
            return result;
        }

        // Compound assignment: read current, compute, store
        MiniJavaObject current = ClassHierarchy.getFieldValue(obj, fieldName, startType);
        if (opType == MiniJavaParser.ADD_ASSIGN && MiniJavaObject.TypeUnit.isString(current) && MiniJavaObject.TypeUnit.isString(value)) {
            String resultString = (String) current.value + MiniJavaObject.TypeUnit.toString(value);
            result = new MiniJavaObject("string", resultString);
        } else if (MiniJavaObject.TypeUnit.isInteger(current) && MiniJavaObject.TypeUnit.isInteger(value)) {
            int lVal = MiniJavaObject.TypeUnit.toInteger(current);
            int rVal = MiniJavaObject.TypeUnit.toInteger(value);
            int resultInt = MiniJavaObject.CalculateUnit.evaluateIntegerAssignmentOperation(opType, lVal, rVal);
            result = evaluateCast(getFieldDeclaredType(obj, fieldName), new MiniJavaObject("int", resultInt), 1);
        } else {
            RuntimeError.error();
            return null;
        }
        ClassHierarchy.setFieldValue(obj, fieldName, result, startType);
        return result;
    }

    private String getIdentifierName(MiniJavaParser.ExpressionContext ctx) {
        if (ctx.primary() != null) {
            if (ctx.primary().identifier() != null) {
                return ctx.primary().identifier().getText();
            } else if (ctx.primary().getChildCount() == 3 && ctx.LPAREN() != null && ctx.primary().expression() != null) {
                return getIdentifierName(ctx.primary().expression());
            }
        }
        if (ctx.expression() != null && !ctx.expression().isEmpty() && ctx.getChildCount() == 1) {
            return getIdentifierName(ctx.expression(0));
        }
        // For array access like a[i] = ..., get "a"
        if (ctx.LBRACK() != null && ctx.expression(0) != null) {
            return getIdentifierName(ctx.expression(0));
        }
        RuntimeError.error();
        return null;
    }

	private void updateScope(MiniJavaParser.ExpressionContext ctx, MiniJavaObject newObj) {
		String idName = getIdentifierName(ctx);
        if (!callStack.peek().updateVariable(idName, newObj)) {
            RuntimeError.error();
        }
	}

    // ==================== DOT / INSTANCEOF EVALUATION ====================

    private MiniJavaObject evaluateDotExpression(MiniJavaParser.ExpressionContext ctx) {
        MiniJavaObject obj = visit(ctx.expression(0));
        MethodState ms = callStack.peek();

        if (ctx.identifier() != null) {
            // obj.field — field access
            String fieldName = ctx.identifier().getText();

            // SUPER.field: start field lookup from superclass of the enclosing method's class
            if (ctx.expression(0).getChildCount() == 1
                && ctx.expression(0).primary() != null
                && ctx.expression(0).primary().SUPER() != null) {
                if (obj == null || obj.superObj == null) RuntimeError.error();
                return ClassHierarchy.getFieldValue(obj.superObj, fieldName);
            }

            // Determine start type for field lookup:
            // For THIS.field or unqualified-identifier-that-resolved-to-field:
            // use the method's defining class.
            // For variable.field: use the declared type of the variable.
            String startType = null;
            if (ctx.expression(0).getChildCount() == 1
                && ctx.expression(0).primary() != null
                && ctx.expression(0).primary().THIS() != null) {
                // this.field — use the method's defining class
                startType = ms.currentClassName;
            } else {
                // v.field — use the declared type of the reference
                startType = obj.effectiveDeclType();
            }
            return ClassHierarchy.getFieldValue(obj, fieldName, startType);
        } else if (ctx.methodCall() != null) {
            // obj.method() — instance method call
            String methodName = ctx.methodCall().identifier().getText();
            List<MiniJavaObject> args = new ArrayList<>();
            if (ctx.methodCall().arguments().expressionList() != null) {
                for (MiniJavaParser.ExpressionContext expCtx : ctx.methodCall().arguments().expressionList().expression()) {
                    args.add(visit(expCtx));
                }
            }

            // Handle SUPER.method() — resolve method starting from parent class,
            // but pass the full child object as 'this' for correct virtual dispatch
            MiniJavaObject target = obj;
            MiniJavaObject thisObj = obj;
            String phase1StartType = obj.effectiveDeclType(); // declared type for overload resolution
            if (ctx.expression(0).getChildCount() == 1
                && ctx.expression(0).primary() != null
                && ctx.expression(0).primary().SUPER() != null) {
                if (obj == null || obj.superObj == null) RuntimeError.error();
                target = obj.superObj;
                phase1StartType = target.type; // parent class for super.method() Phase 1
                // thisObj stays as 'obj' — the full child object
            } else if (ctx.expression(0).getChildCount() == 1
                       && ctx.expression(0).primary() != null
                       && ctx.expression(0).primary().THIS() != null) {
                // this.method() — use the method's defining class for Phase 1
                phase1StartType = ms.currentClassName;
            }

            return callMethodOnObject(target, methodName, args, thisObj, phase1StartType);
        }

        RuntimeError.error();
        return null;
    }

    private MiniJavaObject evaluateInstanceOf(MiniJavaParser.ExpressionContext ctx) {
        MiniJavaObject obj = visit(ctx.expression(0));
        String targetType = MiniJavaObject.TypeUnit.typeTypeToString(ctx.typeType());

        // null instanceof C => false (always legal)
        if ("null".equals(obj.type)) {
            return new MiniJavaObject("boolean", false);
        }

        // Rule 1 (Task 7.2): decl(obj) must be a class type
        if (!classRegistry.containsKey(obj.type)) {
            RuntimeError.error();
        }

        // Rule 2 (Task 7.2): TargetType must be a class type
        if (!classRegistry.containsKey(targetType)) {
            RuntimeError.error();
        }

        // Rule 3 (Task 7.2): decl(obj) and TargetType must share an inheritance tree
        if (!ClassHierarchy.areInSameInheritanceTree(obj.type, targetType, classRegistry)) {
            RuntimeError.error();
        }

        boolean result = ClassHierarchy.isInstanceOf(obj, targetType);
        return new MiniJavaObject("boolean", result);
    }

    private MiniJavaObject callMethodOnObject(MiniJavaObject obj, String methodName, List<MiniJavaObject> args, MiniJavaObject thisObj) {
        return callMethodOnObject(obj, methodName, args, thisObj, null);
    }

    private MiniJavaObject callMethodOnObject(MiniJavaObject obj, String methodName, List<MiniJavaObject> args, MiniJavaObject thisObj, String phase1StartType) {
        if (obj == null || !obj.isClassInstance()) RuntimeError.error();

        // Phase 1: overload resolution — use declared type (phase1StartType) to collect candidates
        String startType = phase1StartType != null ? phase1StartType : (obj.declType != null ? obj.declType : obj.type);
        List<MethodInfo> candidates = ClassHierarchy.collectInstanceMethods(startType, methodName, classRegistry);

        // Filter by compatibility
        List<MethodInfo> best = findBestByConversion(candidates, args, m -> m.paramTypes);
        if (best.isEmpty()) RuntimeError.error();
        if (best.size() > 1) {
            // Prefer most derived class's method
            MethodInfo mostDerived = best.get(0);
            for (MethodInfo mi : best) {
                if (ClassHierarchy.isSubclassOf(mi.className, mostDerived.className, classRegistry)) {
                    mostDerived = mi;
                }
            }
            return callMethod(mostDerived, args, thisObj);
        }
        return callMethod(best.get(0), args, thisObj);
    }

    // ==================== CLASS / OBJECT HELPERS ====================

    private String getFieldDeclaredType(MiniJavaObject obj, String fieldName) {
        String className = obj.effectiveDeclType();
        while (className != null) {
            ClassInfo ci = classRegistry.get(className);
            if (ci != null && ci.fields.containsKey(fieldName)) {
                return ci.fields.get(fieldName);
            }
            if (ci != null && ci.parentName != null) {
                className = ci.parentName;
            } else {
                className = null;
            }
        }
        RuntimeError.error();
        return null;
    }

    private MiniJavaObject createObject(String className, MiniJavaParser.ClassCreatorRestContext ccRest) {
        ClassInfo ci = classRegistry.get(className);
        if (ci == null) RuntimeError.error();

        // Evaluate constructor arguments
        List<MiniJavaObject> args = new ArrayList<>();
        if (ccRest.expressionList() != null) {
            for (MiniJavaParser.ExpressionContext expCtx : ccRest.expressionList().expression()) {
                args.add(visit(expCtx));
            }
        }

        return callConstructorForHierarchy(ci, args);
    }

    private MiniJavaObject rebuildObjectHierarchy(ClassInfo ci) {
        // Build the inheritance chain from top to bottom
        List<ClassInfo> hierarchy = new ArrayList<>();
        ClassInfo current = ci;
        while (current != null) {
            hierarchy.add(0, current);
            if (current.parentName != null) {
                current = classRegistry.get(current.parentName);
                if (current == null) RuntimeError.error();
            } else {
                current = null;
            }
        }

        // Build from top parent to most derived
        MiniJavaObject derivedObj = null;
        for (int i = 0; i < hierarchy.size(); i++) {
            ClassInfo hci = hierarchy.get(i);
            MiniJavaObject obj = MiniJavaObject.createInstance(hci.name);
            for (Map.Entry<String, String> entry : hci.fields.entrySet()) {
                MiniJavaObject defaultVal = MiniJavaObject.defaultValue(entry.getValue());
                if (defaultVal == null) RuntimeError.error();
                obj.putField(entry.getKey(), defaultVal);
            }
            if (i > 0) {
                // Child (obj) → parent (derivedObj, the previous level's object)
                obj.superObj = derivedObj;
            }
            derivedObj = obj;
        }

        return derivedObj;
    }

    private MiniJavaObject callConstructorForHierarchy(ClassInfo ci, List<MiniJavaObject> args) {
        // Build the object hierarchy
        MiniJavaObject instance = rebuildObjectHierarchy(ci);

        // Find matching constructor (use overload resolution with conversion counts)
        List<ConstructorInfo> best = findBestByConversion(ci.constructors, args, c -> c.paramTypes);

        ConstructorInfo matchedConstr = null;
        if (best.isEmpty()) {
            // No matching constructor found, but if args are empty and no constructors, that's OK (default)
            if (args.isEmpty() && ci.constructors.isEmpty()) {
                executeDefaultConstructorChain(ci, instance);
                return instance;
            }
            RuntimeError.error();
        } else if (best.size() > 1) {
            RuntimeError.error(); // ambiguous even with conversion counts
        } else {
            matchedConstr = best.get(0);
        }

        callConstructor(matchedConstr, args, instance);
        return instance;
    }

    private MiniJavaObject invokeToString(MiniJavaObject obj) {
        if (obj == null || !obj.isClassInstance()) return null;
        // Look for to_string() method in the object's class hierarchy
        String className = obj.type;
        while (className != null) {
            ClassInfo ci = classRegistry.get(className);
            if (ci != null) {
                for (MethodInfo mi : ci.methods) {
                    if ("to_string".equals(mi.name) && mi.paramTypes.isEmpty() && "string".equals(mi.returnType)) {
                        return callMethod(mi, new ArrayList<>(), obj);
                    }
                }
            }
            // Try parent
            ClassInfo currentCi = classRegistry.get(className);
            if (currentCi != null && currentCi.parentName != null) {
                className = currentCi.parentName;
            } else {
                className = null;
            }
        }
        return null;
    }

    // Find best-matching candidates by parameter conversion counts.
    // Returns empty list if none compatible, singleton if unique best,
    // or multiple if tied on minimum conversion count.
    private <T> List<T> findBestByConversion(List<T> candidates, List<MiniJavaObject> args,
                                              Function<T, List<String>> getParamTypes) {
        List<T> compatible = new ArrayList<>();
        List<Integer> counts = new ArrayList<>();
        for (T cand : candidates) {
            List<String> paramTypes = getParamTypes.apply(cand);
            if (paramTypes.size() != args.size()) continue;
            int count = 0;
            boolean ok = true;
            for (int i = 0; i < args.size(); i++) {
                int conv = TypeOperations.getConversionCount(args.get(i), paramTypes.get(i), classRegistry);
                if (conv < 0) { ok = false; break; }
                count += conv;
            }
            if (ok) { compatible.add(cand); counts.add(count); }
        }
        if (compatible.isEmpty()) return Collections.emptyList();
        if (compatible.size() == 1) return Collections.singletonList(compatible.get(0));
        int minCount = Collections.min(counts);
        List<T> best = new ArrayList<>();
        for (int i = 0; i < compatible.size(); i++) {
            if (counts.get(i) == minCount) best.add(compatible.get(i));
        }
        return best;
    }

    // Convert an object to its string representation via to_string(), or return class name if no to_string()
    private MiniJavaObject convertToStringIfObject(MiniJavaObject obj) {
        if (obj == null || !obj.isClassInstance()) return null;
        MiniJavaObject result = invokeToString(obj);
        if (result == null) {
            // No to_string() method — use the class name
            return new MiniJavaObject("string", obj.type);
        }
        return result;
    }
}
