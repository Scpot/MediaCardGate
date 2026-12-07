package de.robv.android.xposed;

import java.lang.reflect.Member;

/** 编译期桩：真正的实现在 Xposed/LSPosed 里 */
public abstract class XC_MethodHook {

    protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
    }

    protected void afterHookedMethod(MethodHookParam param) throws Throwable {
    }

    public static class MethodHookParam {
        public Member method;
        public Object thisObject;
        public Object[] args;
        private Object result;
        private Throwable throwable;

        public Object getResult() {
            return result;
        }

        public void setResult(Object r) {
            result = r;
            throwable = null;
        }

        public Throwable getThrowable() {
            return throwable;
        }

        public void setThrowable(Throwable t) {
            throwable = t;
        }

        public boolean hasThrowable() {
            return throwable != null;
        }
    }

    public class Unhook {
    }
}
