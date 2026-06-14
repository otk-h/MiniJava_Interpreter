package cn.edu.nju.cs;

import java.util.Map;

class TypeOperations {
    protected static int getConversionCount(MiniJavaObject arg, String targetType,
                                              Map<String, ClassInfo> classRegistry) {
        String argType = arg.type;
        if (argType.equals(targetType)) return 0;
        if ("char".equals(argType) && "int".equals(targetType)) return 1;
        if ("null".equals(argType)) {
            if (targetType.endsWith("[]")) return 1;
            if (classRegistry.containsKey(targetType)) return 1;
            return -1;
        }
        if (ClassHierarchy.isInstanceOf(arg, targetType)) return 1;
        // Class-typed reference with null value: check static subtype compatibility
        if (arg.value == null && classRegistry.containsKey(argType) && classRegistry.containsKey(targetType)) {
            if (ClassHierarchy.isSubclassOf(argType, targetType, classRegistry)) return 1;
        }
        return -1;
    }

    protected static MiniJavaObject evaluateEquality(int opType, MiniJavaObject obj1, MiniJavaObject obj2,
                                                       Map<String, ClassInfo> classRegistry) {
        Boolean ans = false;

        boolean obj1isClass = obj1.isClassInstance() || classRegistry.containsKey(obj1.type);
        boolean obj2isClass = obj2.isClassInstance() || classRegistry.containsKey(obj2.type);

        if (obj1isClass && obj2isClass) {
            // Both class-typed: must share an inheritance tree (Task 6.3)
            if (!ClassHierarchy.areInSameInheritanceTree(obj1.type, obj2.type, classRegistry)) {
                RuntimeError.error();
            }
            // null == null across class-typed variables: both hold null
            if (obj1.value == null && obj2.value == null) {
                ans = true;
            } else {
                ans = (obj1 == obj2);
            }
        } else if (obj1isClass || obj2isClass) {
            // One class-typed, the other not: only null is legal (Task 6.3)
            if (obj1isClass && obj2.value != null) RuntimeError.error();
            if (obj2isClass && obj1.value != null) RuntimeError.error();
            ans = (obj1.value == null && obj2.value == null);
        } else if (obj1.value == null || obj2.value == null) {
            // Null comparison: only legal with null, array, or class types.
            // Class types were handled above; primitives (int/char/boolean/string) are not.
            if (obj1.value == null && obj2.value == null) {
                ans = true;
            } else if (obj1.value == null) {
                if (!obj2.type.endsWith("[]")) RuntimeError.error();
                ans = false;
            } else {
                if (!obj1.type.endsWith("[]")) RuntimeError.error();
                ans = false;
            }
        } else if (MiniJavaObject.TypeUnit.isInteger(obj1) && MiniJavaObject.TypeUnit.isInteger(obj2)) {
            ans = MiniJavaObject.TypeUnit.toInteger(obj1) == MiniJavaObject.TypeUnit.toInteger(obj2);
        } else if (MiniJavaObject.TypeUnit.isBoolean(obj1) && MiniJavaObject.TypeUnit.isBoolean(obj2)) {
            ans = MiniJavaObject.TypeUnit.toBoolean(obj1).equals(MiniJavaObject.TypeUnit.toBoolean(obj2));
        } else if (MiniJavaObject.TypeUnit.isString(obj1) && MiniJavaObject.TypeUnit.isString(obj2)) {
            ans = MiniJavaObject.TypeUnit.toString(obj1).equals(MiniJavaObject.TypeUnit.toString(obj2));
        } else if (obj1.type != null && obj1.type.endsWith("[]") && obj2.type != null && obj2.type.endsWith("[]")) {
            ans = (obj1.value == obj2.value);
        } else {
            RuntimeError.error();
        }

        if (opType == MiniJavaParser.NOTEQUAL) {
            ans = !ans;
        }
        return new MiniJavaObject("boolean", ans);
    }

    protected static MiniJavaObject evaluateBinary(int opType, MiniJavaObject obj1, MiniJavaObject obj2,
                                                     Map<String, ClassInfo> classRegistry) {
        String type = MiniJavaObject.TypeUnit.typeCast(opType, obj1, obj2);
        if (type == null) { RuntimeError.error(); }
        switch (type) {
            case "int": {
                int left = MiniJavaObject.TypeUnit.toInteger(obj1);
                int right = MiniJavaObject.TypeUnit.toInteger(obj2);
                return new MiniJavaObject(type, MiniJavaObject.CalculateUnit.evaluateIntegerOperation(opType, left, right));
            }
            case "string": {
                String left = MiniJavaObject.TypeUnit.toString(obj1);
                String right = MiniJavaObject.TypeUnit.toString(obj2);
                return new MiniJavaObject(type, MiniJavaObject.CalculateUnit.evaluateStringOperation(opType, left, right));
            }
            case "boolean":
                switch (opType) {
                    case MiniJavaParser.LT:
                    case MiniJavaParser.LE:
                    case MiniJavaParser.GT:
                    case MiniJavaParser.GE: {
                        int left = MiniJavaObject.TypeUnit.toInteger(obj1);
                        int right = MiniJavaObject.TypeUnit.toInteger(obj2);
                        return new MiniJavaObject(type, MiniJavaObject.CalculateUnit.evaluateCompareOperation(opType, left, right));
                    }
                    case MiniJavaParser.EQUAL:
                    case MiniJavaParser.NOTEQUAL:
                        return evaluateEquality(opType, obj1, obj2, classRegistry);
                    default:
                        RuntimeError.error();
                }
            default: RuntimeError.error();
        }
        return null;
    }
}
