package ua.lezneve.pluginguard;
final class NativeAnalyzer {
    static { System.loadLibrary("plugin_analyzer_android"); }
    static native byte[] analyze(byte[] bytes, int engine);
    private NativeAnalyzer() {}
}
