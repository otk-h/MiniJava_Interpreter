package cn.edu.nju.cs;

import java.util.List;
import java.util.Map;
import java.util.HashMap;

public class MiniJavaObject {
    // "int", "char", "boolean", "string"
    // or array types like: int[], string[][]
    // or class name for class instances
    public String type = null;

    // "abc", 1, 2, 4, ..., true, false
    // For class instances: per-class-level field storage
    public Object value = null;

    // is literal value (e.g. 1, 'a', true, "abc") or not (e.g. variable reference, array reference)
    public boolean isLiteral = false;

    // For class instances: parent portion of the object (inheritance chain)
    public MiniJavaObject superObj = null;

    // Declared (static) type — used for field access and method overload resolution.
    // Set when an implicit upcast occurs (e.g. Animal a = new Dog()).
    // null means "same as type" (no upcast has been applied).
    public String declType = null;

    // constructor
    public MiniJavaObject(String ty, Object val) {
        this(ty, val, false);
    }

    public MiniJavaObject(String ty, Object val, boolean isLiteral) {
        this.type = ty;
        this.value = val;
        this.isLiteral = isLiteral;
    }

    public static MiniJavaObject defaultValue(String fullType) {
        if (fullType.endsWith("[]")) {
            return new MiniJavaObject(fullType, null);
        }
        switch (fullType) {
            case "int": return new MiniJavaObject("int", 0);
            case "char": return new MiniJavaObject("char", 0);
            case "boolean": return new MiniJavaObject("boolean", false);
            case "string": return new MiniJavaObject("string", "");
            default: return new MiniJavaObject(fullType, null);
        }
    }

    @Override
    public String toString() {
        if ("char".equals(type)) {
            return "" + (char) ((Integer) value).intValue();
        }
        if (isClassInstance()) {
            return type + "@" + Integer.toHexString(hashCode());
        }
        if (value == null) return "null";
        return value.toString();
    }

    // ==================== CLASS / OBJECT HELPERS ====================

    public boolean isClassInstance() {
        return value instanceof Map;
    }

    public static MiniJavaObject createInstance(String className) {
        return new MiniJavaObject(className, new HashMap<>());
    }

    @SuppressWarnings("unchecked")
    private Map<String, MiniJavaObject> getFields() {
        return isClassInstance() ? (Map<String, MiniJavaObject>) value : null;
    }

    @SuppressWarnings("unchecked")
    public void putField(String name, MiniJavaObject val) {
        ((Map<String, MiniJavaObject>) value).put(name, val);
    }

    // Find the node in the superObj chain whose type matches startType.
    // Returns this if startType is null or matches this.type.
    private MiniJavaObject resolveStartNode(String startType) {
        if (startType == null || startType.equals(this.type)) return this;
        MiniJavaObject node = this;
        while (node != null && !node.type.equals(startType)) {
            node = node.superObj;
        }
        return node;
    }

    public MiniJavaObject getField(String name) {
        return getField(name, null);
    }

    // Get field starting field lookup from the class matching startType (or from the top if null).
    public MiniJavaObject getField(String name, String startType) {
        MiniJavaObject node = resolveStartNode(startType);
        if (node == null) return null;
        Map<String, MiniJavaObject> f = node.getFields();
        if (f != null && f.containsKey(name)) {
            return f.get(name);
        }
        if (node.superObj != null) {
            return node.superObj.getField(name); // from parent, walk up normally
        }
        return null;
    }

    public void setField(String name, MiniJavaObject val) {
        setField(name, val, null);
    }

    public void setField(String name, MiniJavaObject val, String startType) {
        MiniJavaObject node = resolveStartNode(startType);
        if (node == null) return;
        Map<String, MiniJavaObject> f = node.getFields();
        if (f != null && f.containsKey(name)) {
            f.put(name, val);
            return;
        }
        if (node.superObj != null && node.superObj.hasField(name)) {
            node.superObj.setField(name, val);
            return;
        }
        if (f != null) {
            f.put(name, val);
        }
    }

    // Check if a field exists anywhere in the inheritance chain
    public boolean hasField(String name) {
        Map<String, MiniJavaObject> f = getFields();
        if (f != null && f.containsKey(name)) {
            return true;
        }
        if (superObj != null) {
            return superObj.hasField(name);
        }
        return false;
    }

    // Resolve the effective declared type (declType if set, otherwise type)
    public String effectiveDeclType() {
        return declType != null ? declType : type;
    }

    // ==================== UTILITIES ====================

    public static String format(MiniJavaObject obj) {
        if (obj == null || obj.value == null) return "null";
        return FormatUnit.formatValueRecursive(obj);
    }

    private static class FormatUnit {
        private static String formatValueRecursive(MiniJavaObject obj) {
            if (obj == null || obj.value == null) return "null";
            if ("char".equals(obj.type)) {
                return String.valueOf((char)(int)obj.value);
            }
            if ("int".equals(obj.type)) {
                return String.valueOf((int)obj.value);
            }
            if ("boolean".equals(obj.type)) {
                return String.valueOf((boolean)obj.value);
            }
            if ("string".equals(obj.type)) {
                return (String) obj.value;
            }
            if (obj.type != null && obj.type.endsWith("[]")) {
                return formatArray(obj);
            }
            return obj.value.toString();
        }

        private static String formatArray(MiniJavaObject obj) {
            if (obj.value == null) return "null";
            StringBuilder sb = new StringBuilder("[");
            if (obj.value instanceof Object[] arr) {
                for (int i = 0; i < arr.length; i++) {
                    if (i > 0) sb.append(", ");
                    if (arr[i] == null) {
                        sb.append("null");
                    } else if (arr[i] instanceof MiniJavaObject mo) {
                        sb.append(formatValueRecursive(mo));
                    } else if (arr[i] instanceof int[] ia) {
                        sb.append(formatArray(new MiniJavaObject("int[]", ia)));
                    } else if (arr[i] instanceof char[] ca) {
                        sb.append(formatArray(new MiniJavaObject("char[]", ca)));
                    } else if (arr[i] instanceof boolean[] ba) {
                        sb.append(formatArray(new MiniJavaObject("boolean[]", ba)));
                    } else if (arr[i] instanceof String[] sa) {
                        sb.append(formatArray(new MiniJavaObject("string[]", sa)));
                    } else if (arr[i] instanceof Object[] oa) {
                        sb.append(formatArray(new MiniJavaObject("[]", oa)));
                    }
                }
            } else if (obj.value.getClass().isArray()) {
                int len = java.lang.reflect.Array.getLength(obj.value);
                for (int i = 0; i < len; i++) {
                    if (i > 0) sb.append(", ");
                    Object elem = java.lang.reflect.Array.get(obj.value, i);
                    sb.append(elem != null ? elem : "null");
                }
            }
            sb.append("]");
            return sb.toString();
        }
    }

    protected static class ArrayUnit {
        protected static MiniJavaObject buildTypedArray(List<MiniJavaObject> elements, String elemType) {
            if (elemType.endsWith("[]")) {
                Object[] arr = new Object[elements.size()];
                for (int i = 0; i < elements.size(); i++) {
                    MiniJavaObject e = elements.get(i);
                    if (e != null) arr[i] = e;
                }
                return new MiniJavaObject(elemType + "[]", arr);
            }

            switch (elemType) {
                case "int": {
                    int[] arr = new int[elements.size()];
                    for (int i = 0; i < elements.size(); i++) {
                        MiniJavaObject e = elements.get(i);
                        arr[i] = (e != null) ? TypeUnit.toInteger(e) : 0;
                    }
                    return new MiniJavaObject("int[]", arr);
                }
                case "char": {
                    char[] arr = new char[elements.size()];
                    for (int i = 0; i < elements.size(); i++) {
                        MiniJavaObject e = elements.get(i);
                        arr[i] = (e != null && TypeUnit.isInteger(e)) ? (char) TypeUnit.toInteger(e) : '\0';
                    }
                    return new MiniJavaObject("char[]", arr);
                }
                case "boolean": {
                    boolean[] arr = new boolean[elements.size()];
                    for (int i = 0; i < elements.size(); i++) {
                        MiniJavaObject e = elements.get(i);
                        arr[i] = (e != null && TypeUnit.isBoolean(e)) ? TypeUnit.toBoolean(e) : false;
                    }
                    return new MiniJavaObject("boolean[]", arr);
                }
                case "string": {
                    String[] arr = new String[elements.size()];
                    for (int i = 0; i < elements.size(); i++) {
                        MiniJavaObject e = elements.get(i);
                        arr[i] = (e != null) ? TypeUnit.toString(e) : "";
                    }
                    return new MiniJavaObject("string[]", arr);
                }
                default:
                    RuntimeError.error();
                    return null;
            }
        }

        protected static MiniJavaObject buildDefaultArray(String fullType, int[] dims) {
            if (dims.length == 0) { return null; }
            if (dims.length == 1) {
                int size = dims[0];
                switch (fullType) {
                    case "int[]": {
                        int[] arr = new int[size];
                        return new MiniJavaObject("int[]", arr);
                    }
                    case "char[]": {
                        char[] arr = new char[size];
                        return new MiniJavaObject("char[]", arr);
                    }
                    case "boolean[]": {
                        boolean[] arr = new boolean[size];
                        return new MiniJavaObject("boolean[]", arr);
                    }
                    case "string[]": {
                        String[] arr = new String[size];
                        return new MiniJavaObject("string[]", arr);
                    }
                    default: {
                        // Array of arrays
                        Object[] arr = new Object[size];
                        return new MiniJavaObject(fullType, arr);
                    }
                }
            } else {
                // Multi-dimensional: create outer array first, then fill
                // e.g., new int[2][3] -> int[][] with 2 rows, each row is int[3]
                int outerSize = dims[0];
                Object[] outerArr = new Object[outerSize];
                // Determine inner full type (strip one "[]" from end)
                String innerType = fullType.substring(0, fullType.length() - 2);
                int[] innerDims = new int[dims.length - 1];
                System.arraycopy(dims, 1, innerDims, 0, innerDims.length);
                MiniJavaObject innerTemplate = buildDefaultArray(innerType, innerDims);
                for (int i = 0; i < outerSize; i++) {
                    // Deep copy inner template
                    outerArr[i] = deepCopyArrayValue(innerTemplate);
                }
                return new MiniJavaObject(fullType, outerArr);
            }
        }

        protected static Object deepCopyArrayValue(MiniJavaObject obj) {
            if (obj == null) return null;
            if (obj.value instanceof int[] arr) {
                int[] copy = new int[arr.length];
                System.arraycopy(arr, 0, copy, 0, arr.length);
                return copy;
            } else if (obj.value instanceof char[] arr) {
                char[] copy = new char[arr.length];
                System.arraycopy(arr, 0, copy, 0, arr.length);
                return copy;
            } else if (obj.value instanceof boolean[] arr) {
                boolean[] copy = new boolean[arr.length];
                System.arraycopy(arr, 0, copy, 0, arr.length);
                return copy;
            } else if (obj.value instanceof String[] arr) {
                String[] copy = new String[arr.length];
                System.arraycopy(arr, 0, copy, 0, arr.length);
                return copy;
            } else if (obj.value instanceof Object[] arr) {
                Object[] copy = new Object[arr.length];
                for (int i = 0; i < arr.length; i++) {
                    if (arr[i] instanceof MiniJavaObject mo) {
                        copy[i] = new MiniJavaObject(mo.type, deepCopyArrayValue(mo));
                    } else {
                        copy[i] = arr[i]; // primitive arrays are copied at their level
                    }
                }
                return copy;
            }
            return obj.value;
        }
    
        protected static void setArrayElement(MiniJavaObject array, int idx, MiniJavaObject value) {
            if (array.value instanceof int[] arr) {
                if (idx < 0 || idx >= arr.length) RuntimeError.error();
                arr[idx] = MiniJavaObject.TypeUnit.toInteger(value);
            } else if (array.value instanceof char[] arr) {
                if (idx < 0 || idx >= arr.length) RuntimeError.error();
                arr[idx] = (char) MiniJavaObject.TypeUnit.toInteger(value);
            } else if (array.value instanceof boolean[] arr) {
                if (idx < 0 || idx >= arr.length) RuntimeError.error();
                arr[idx] = MiniJavaObject.TypeUnit.toBoolean(value);
            } else if (array.value instanceof String[] arr) {
                if (idx < 0 || idx >= arr.length) RuntimeError.error();
                arr[idx] = MiniJavaObject.TypeUnit.toString(value);
            } else if (array.value instanceof Object[] arr) {
                if (idx < 0 || idx >= arr.length) RuntimeError.error();
                if (value == null || value.value == null) {
                    arr[idx] = null;
                } else {
                    arr[idx] = MiniJavaObject.ArrayUnit.deepCopyArrayValue(value);
                }
            } else {
                RuntimeError.error();
            }
        }
    }

	protected static class TypeUnit {
		protected static boolean isInteger(MiniJavaObject obj) {
			return "int".equals(obj.type) || "char".equals(obj.type);
		}

		protected static boolean isChar(MiniJavaObject obj) {
			return obj != null && "char".equals(obj.type);
		}

		protected static boolean isBoolean(MiniJavaObject obj) {
			return obj != null && "boolean".equals(obj.type);
		}

		protected static boolean isString(MiniJavaObject obj) {
			return obj != null && "string".equals(obj.type);
		}

        protected static int toInteger(MiniJavaObject obj) {
            return (Integer) obj.value;
        }

        protected static Boolean toBoolean(MiniJavaObject obj) {
            return (Boolean) obj.value;
        }

        protected static String toString(MiniJavaObject obj) {
            return obj.toString();
        }

		protected static String typeCast(int opType, MiniJavaObject obj1, MiniJavaObject obj2) {
			switch (opType) {
				case MiniJavaParser.ADD:
					if (isString(obj1) || isString(obj2)) { return "string"; }
					if (isInteger(obj1) && isInteger(obj2)) { return "int"; }
					break;
				case MiniJavaParser.SUB:
                case MiniJavaParser.MUL:
                case MiniJavaParser.DIV:
                case MiniJavaParser.MOD:
				case MiniJavaParser.LSHIFT:
                case MiniJavaParser.RSHIFT:
                case MiniJavaParser.URSHIFT:
				case MiniJavaParser.BITAND:
				case MiniJavaParser.BITOR:
				case MiniJavaParser.CARET:
					if (isInteger(obj1) && isInteger(obj2)) { return "int"; }
					break;
				case MiniJavaParser.LT:
                case MiniJavaParser.LE:
                case MiniJavaParser.GT:
                case MiniJavaParser.GE:
					if (isInteger(obj1) && isInteger(obj2)) { return "boolean"; }
					break;
				case MiniJavaParser.EQUAL:
                case MiniJavaParser.NOTEQUAL:
                    if ((obj1.value == null && obj2.value == null)
                        || (obj1.value == null && !isInteger(obj2) && !isBoolean(obj2) && !isString(obj2))
                        || (obj2.value == null && !isInteger(obj1) && !isBoolean(obj1) && !isString(obj1))
                        || (isInteger(obj1) && isInteger(obj2))
                        || (isBoolean(obj1) && isBoolean(obj2))
                        || (isString(obj1) && isString(obj2))
                        || (obj1.type != null && obj1.type.endsWith("[]")
                            && obj2.type != null && obj2.type.endsWith("[]"))
                        || (obj1.isClassInstance() && obj2.isClassInstance())
                    ) { return "boolean"; }
                    break;
                default: break;
            }
			RuntimeError.error();
			return null;
		}

        protected static String typeTypeToString(MiniJavaParser.TypeTypeContext ctx) {
            if (ctx == null) return "void";
            String base;
            if (ctx.primitiveType() != null) {
                base = ctx.primitiveType().getText();
            } else if (ctx.identifier() != null) {
                base = ctx.identifier().getText();
            } else {
                RuntimeError.error();
                return null;
            }
            int bracketCount = 0;
            for (int i = 0; i < ctx.getChildCount(); i++) {
                if (ctx.getChild(i).getText().equals("[")) bracketCount++;
            }
            StringBuilder sb = new StringBuilder(base);
            for (int i = 0; i < bracketCount; i++) sb.append("[]");
            return sb.toString();
        }
	}

    protected static class CalculateUnit {
        protected static int evaluateIntegerOperation(int opType, int left, int right) {
            return computeInteger(opType, left, right);
        }

        protected static int evaluateIntegerAssignmentOperation(int opType, int left, int right) {
            return computeInteger(opType, left, right);
        }

        private static int computeInteger(int opType, int left, int right) {
            try {
                switch (opType) {
                    case MiniJavaParser.ADD:
                    case MiniJavaParser.ADD_ASSIGN:     return left + right;
                    case MiniJavaParser.SUB:
                    case MiniJavaParser.SUB_ASSIGN:     return left - right;
                    case MiniJavaParser.MUL:
                    case MiniJavaParser.MUL_ASSIGN:     return left * right;
                    case MiniJavaParser.DIV:
                    case MiniJavaParser.DIV_ASSIGN:     return left / right;
                    case MiniJavaParser.MOD:
                    case MiniJavaParser.MOD_ASSIGN:     return left % right;
                    case MiniJavaParser.LSHIFT:
                    case MiniJavaParser.LSHIFT_ASSIGN:  return left << right;
                    case MiniJavaParser.RSHIFT:
                    case MiniJavaParser.RSHIFT_ASSIGN:  return left >> right;
                    case MiniJavaParser.URSHIFT:
                    case MiniJavaParser.URSHIFT_ASSIGN: return left >>> right;
                    case MiniJavaParser.BITAND:
                    case MiniJavaParser.AND_ASSIGN:     return left & right;
                    case MiniJavaParser.BITOR:
                    case MiniJavaParser.OR_ASSIGN:      return left | right;
                    case MiniJavaParser.CARET:
                    case MiniJavaParser.XOR_ASSIGN:     return left ^ right;
                    default: RuntimeError.error();
                }
            } catch (Exception e) {
                RuntimeError.error();
            }
            return 0;
        }

        protected static boolean evaluateCompareOperation(int opType, int obj1, int obj2) {
			try {
				switch (opType) {
					case MiniJavaParser.LT: return obj1 < obj2;
					case MiniJavaParser.LE: return obj1 <= obj2;
					case MiniJavaParser.GT: return obj1 > obj2;
					case MiniJavaParser.GE: return obj1 >= obj2;
					default: RuntimeError.error();
				}
			} catch (Exception e) {
				RuntimeError.error();
			}
            return false;
        }

        protected static String evaluateStringOperation(int opType, String obj1, String obj2) {
			try {
				switch (opType) {
					case MiniJavaParser.ADD: return obj1 + obj2;
					default: RuntimeError.error();
            	}
			} catch (Exception e) {
				RuntimeError.error();
			}
            return null;
        }
    }
}
