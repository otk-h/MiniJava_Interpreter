package cn.edu.nju.cs;

class ReturnValue extends RuntimeException {
    MiniJavaObject value;
    ReturnValue(MiniJavaObject v) { this.value = v; }
}
