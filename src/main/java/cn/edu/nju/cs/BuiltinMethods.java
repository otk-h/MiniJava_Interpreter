package cn.edu.nju.cs;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

class BuiltinMethods {
    protected static boolean isBuiltin(String name) {
        return name.equals("print") || name.equals("println")
            || name.equals("itoa") || name.equals("atoi")
            || name.equals("to_string") || name.equals("to_char_array")
            || name.equals("length") || name.equals("assert");
    }

    protected static MethodInfo makeMethodInfo(MiniJavaParser.MethodDeclarationContext ctx) {
        MethodInfo mi = new MethodInfo();
        mi.name = ctx.identifier().getText();

        if (ctx.VOID() != null) {
            mi.returnType = "void";
        } else {
            mi.returnType = MiniJavaObject.TypeUnit.typeTypeToString(ctx.typeType());
        }

        mi.paramTypes = new ArrayList<>();
        mi.paramNames = new ArrayList<>();
        if (ctx.formalParameters().formalParameterList() != null) {
            for (MiniJavaParser.FormalParameterContext fpCtx :
                    ctx.formalParameters().formalParameterList().formalParameter()) {
                mi.paramTypes.add(MiniJavaObject.TypeUnit.typeTypeToString(fpCtx.typeType()));
                mi.paramNames.add(fpCtx.identifier().getText());
            }
        }
        mi.body = ctx.methodBody;
        return mi;
    }

    protected static void registerMethod(MiniJavaParser.MethodDeclarationContext ctx,
                                Map<String, List<MethodInfo>> methodRegistry,
                                String className) {
        MethodInfo mi = makeMethodInfo(ctx);
        mi.className = className;

        // Allow duplicate method signatures — ambiguity resolved at call time
        methodRegistry.computeIfAbsent(mi.name, k -> new ArrayList<>()).add(mi);
    }

    protected static MiniJavaObject callBuiltinMethod(String name, List<MiniJavaObject> args,
                                              Function<MiniJavaObject, MiniJavaObject> convertToString) {
        switch (name) {
            case "print": {
                if (args.size() != 1) RuntimeError.error();
                MiniJavaObject arg = args.get(0);
                MiniJavaObject formatted = convertToString.apply(arg);
                System.out.print(MiniJavaObject.format(formatted != null ? formatted : arg));
                return null;
            }
            case "println": {
                if (args.isEmpty()) {
                    System.out.println();
                } else if (args.size() == 1) {
                    MiniJavaObject arg = args.get(0);
                    MiniJavaObject formatted = convertToString.apply(arg);
                    System.out.println(MiniJavaObject.format(formatted != null ? formatted : arg));
                } else {
                    RuntimeError.error();
                }
                return null;
            }
            case "itoa": {
                if (args.size() != 1) RuntimeError.error();
                MiniJavaObject a = args.get(0);
                if (MiniJavaObject.TypeUnit.isInteger(a)) {
                    return new MiniJavaObject("string", String.valueOf(MiniJavaObject.TypeUnit.toInteger(a)));
                }
                RuntimeError.error();
                return null;
            }
            case "atoi": {
                if (args.size() != 1) RuntimeError.error();
                MiniJavaObject a = args.get(0);
                if (MiniJavaObject.TypeUnit.isString(a)) {
                    try {
                        return new MiniJavaObject("int", Integer.parseInt(MiniJavaObject.TypeUnit.toString(a)));
                    } catch (NumberFormatException e) {
                        RuntimeError.error();
                    }
                }
                RuntimeError.error();
                return null;
            }
            case "to_string": {
                if (args.size() != 1) RuntimeError.error();
                MiniJavaObject a = args.get(0);
                if (a.value == null) RuntimeError.error();
                if ("char[]".equals(a.type)) {
                    char[] arr = (char[]) a.value;
                    return new MiniJavaObject("string", new String(arr));
                }
                RuntimeError.error();
                return null;
            }
            case "to_char_array": {
                if (args.size() != 1) RuntimeError.error();
                MiniJavaObject a = args.get(0);
                if (MiniJavaObject.TypeUnit.isString(a)) {
                    String s = MiniJavaObject.TypeUnit.toString(a);
                    return new MiniJavaObject("char[]", s.toCharArray());
                }
                RuntimeError.error();
                return null;
            }
            case "length": {
                if (args.size() != 1) RuntimeError.error();
                MiniJavaObject a = args.get(0);
                if (a.value == null) RuntimeError.error();
                if (MiniJavaObject.TypeUnit.isString(a)) {
                    return new MiniJavaObject("int", MiniJavaObject.TypeUnit.toString(a).length());
                }
                if (a.type != null && a.type.endsWith("[]") && a.value.getClass().isArray()) {
                    return new MiniJavaObject("int", java.lang.reflect.Array.getLength(a.value));
                }
                RuntimeError.error();
                return null;
            }
            case "assert": {
                if (args.size() != 1) RuntimeError.error();
                MiniJavaObject a = args.get(0);
                if (!MiniJavaObject.TypeUnit.isBoolean(a) || a.value == null) RuntimeError.error();
                if (!(Boolean) a.value) RuntimeError.assertError();
                return null;
            }
            default:
                return null;
        }
    }
}
