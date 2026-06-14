package cn.edu.nju.cs;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Stack;

class MethodState {
    final List<Map<String, MiniJavaObject>> symbolTableStack = new ArrayList<>();
    final Stack<MethodState.LoopState> loopStack = new Stack<>();
    MiniJavaObject currentThis = null; // current 'this' object for instance methods
    String currentClassName = null;   // class that defines the currently executing method

    enum LoopState {
        LOOPING,
        BREAK_VISITED,
        CONTINUE_VISITED,
    }

    Map<String, MiniJavaObject> currentScope() {
        return symbolTableStack.getLast();
    }

    void pushScope()    { symbolTableStack.add(new HashMap<>()); }
    void popScope()     { symbolTableStack.removeLast(); }

    protected MiniJavaObject lookupVariable(String id) {
        // "this" returns the current object
        if ("this".equals(id) && currentThis != null) return currentThis;
        for (int i = symbolTableStack.size() - 1; i >= 0; i--) {
            Map<String, MiniJavaObject> scope = symbolTableStack.get(i);
            if (scope.containsKey(id)) return scope.get(id);
        }
        // Search fields of currentThis — start from the method's defining class
        if (currentThis != null) {
            MiniJavaObject field = currentThis.getField(id, currentClassName);
            if (field != null) return field;
        }
        return null;
    }

    protected boolean updateVariable(String id, MiniJavaObject val) {
        for (int i = symbolTableStack.size() - 1; i >= 0; i--) {
            Map<String, MiniJavaObject> scope = symbolTableStack.get(i);
            if (scope.containsKey(id)) { scope.put(id, val); return true; }
        }
        // Update field of currentThis — start from the method's defining class
        if (currentThis != null && currentThis.hasField(id)) {
            currentThis.setField(id, val, currentClassName);
            return true;
        }
        return false;
    }
}
