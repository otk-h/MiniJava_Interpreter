package cn.edu.nju.cs;

import java.util.List;

class MethodInfo {
    String name;
    String returnType;
    List<String> paramTypes;
    List<String> paramNames;
    MiniJavaParser.BlockContext body;
    String className; // non-null if this is an instance method of a class
}
