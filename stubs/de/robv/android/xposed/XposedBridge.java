package de.robv.android.xposed;

import java.util.Set;

/** 编译期桩：真正的实现在 Xposed/LSPosed 里 */
public final class XposedBridge {

    private XposedBridge() {
    }

    public static void log(String text) {
    }

    public static void log(Throwable t) {
    }

    public static Set<XC_MethodHook.Unhook> hookAllMethods(
            Class<?> hookClass, String methodName, XC_MethodHook callback) {
        return null;
    }
}
