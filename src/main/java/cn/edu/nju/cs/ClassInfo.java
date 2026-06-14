package cn.edu.nju.cs;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

class ClassInfo {
    String name;
    String parentName;
    Map<String, String> fields = new LinkedHashMap<>(); // fieldName -> type
    Map<String, MiniJavaParser.VariableInitializerContext> fieldInitializers = new LinkedHashMap<>();
    List<MethodInfo> methods = new ArrayList<>();
    List<ConstructorInfo> constructors = new ArrayList<>();
}
