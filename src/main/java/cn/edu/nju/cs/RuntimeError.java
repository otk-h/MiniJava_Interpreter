package cn.edu.nju.cs;

public class RuntimeError {
    protected static void error() {
        System.out.println("Process exits with 34.");
        System.exit(34);
    }

    protected static void assertError() {
        System.out.println("Process exits with 33.");
        System.exit(33);
    }
}
