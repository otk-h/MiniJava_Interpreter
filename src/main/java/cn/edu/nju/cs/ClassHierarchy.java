package cn.edu.nju.cs;

import java.util.List;
import java.util.Map;
import java.util.ArrayList;

class ClassHierarchy {

    protected static MiniJavaObject getFieldValue(MiniJavaObject obj, String fieldName) {
        return getFieldValue(obj, fieldName, null);
    }

    protected static MiniJavaObject getFieldValue(MiniJavaObject obj, String fieldName, String startType) {
        if (obj == null || !obj.isClassInstance()) RuntimeError.error();
        String start = startType != null ? startType : obj.effectiveDeclType();
        MiniJavaObject result = obj.getField(fieldName, start);
        if (result == null) RuntimeError.error();
        return result;
    }

    protected static void setFieldValue(MiniJavaObject obj, String fieldName, MiniJavaObject value) {
        setFieldValue(obj, fieldName, value, null);
    }

    protected static void setFieldValue(MiniJavaObject obj, String fieldName, MiniJavaObject value, String startType) {
        if (obj == null || !obj.isClassInstance()) RuntimeError.error();
        String start = startType != null ? startType : obj.effectiveDeclType();
        if (!obj.hasField(fieldName)) RuntimeError.error();
        obj.setField(fieldName, value, start);
    }

    protected static boolean isSubclassOf(String childClass, String parentClass, Map<String, ClassInfo> classRegistry) {
        if (childClass.equals(parentClass)) return true;
        ClassInfo ci = classRegistry.get(childClass);
        if (ci == null) return false;
        if (ci.parentName == null) return false;
        return isSubclassOf(ci.parentName, parentClass, classRegistry);
    }

    protected static boolean isInstanceOf(MiniJavaObject obj, String className) {
        if (obj == null || !obj.isClassInstance()) return false;
        if (obj.type.equals(className)) return true;
        MiniJavaObject parent = obj.superObj;
        while (parent != null) {
            if (parent.type.equals(className)) return true;
            parent = parent.superObj;
        }
        return false;
    }

    protected static boolean areInSameInheritanceTree(String class1, String class2,
                                                       Map<String, ClassInfo> classRegistry) {
        String curr = class1;
        while (curr != null) {
            if (curr.equals(class2)) return true;
            ClassInfo ci = classRegistry.get(curr);
            curr = (ci != null) ? ci.parentName : null;
        }
        curr = class2;
        while (curr != null) {
            if (curr.equals(class1)) return true;
            ClassInfo ci = classRegistry.get(curr);
            curr = (ci != null) ? ci.parentName : null;
        }
        return false;
    }

    protected static List<MethodInfo> collectInstanceMethods(String className, String methodName,
                                        Map<String, ClassInfo> classRegistry) {
        List<MethodInfo> result = new ArrayList<>();
        ClassInfo ci = classRegistry.get(className);
        if (ci != null) {
            for (MethodInfo mi : ci.methods) {
                if (mi.name.equals(methodName)) {
                    result.add(mi);
                }
            }
            if (ci.parentName != null) {
                result.addAll(collectInstanceMethods(ci.parentName, methodName, classRegistry));
            }
        }
        return result;
    }

    // Walk down the superObj chain to find the node whose type matches startType,
    // return that type (or the outermost type if not found).
    protected static String resolveStartType(MiniJavaObject obj, String startType) {
        if (startType != null) return startType;
        if (obj == null) return null;
        return obj.effectiveDeclType();
    }
}
