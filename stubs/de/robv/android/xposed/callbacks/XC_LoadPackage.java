package de.robv.android.xposed.callbacks;

import android.content.pm.ApplicationInfo;

/** 编译期桩：真正的实现在 Xposed/LSPosed 里 */
public final class XC_LoadPackage {

    public static final class LoadPackageParam {
        public String packageName;
        public String processName;
        public ClassLoader classLoader;
        public ApplicationInfo appInfo;
        public boolean isFirstApplication;
    }
}
