package com.sofia.mediacardgate;

import android.app.Notification;
import android.content.Context;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.StatusBarNotification;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * MediaCardGate v2 — 媒体卡片白名单（会话过滤 + 媒体通知显示过滤）
 *
 * HyperOS 的「媒体卡片」在经典控制中心下是由应用的 MediaStyle 通知渲染出来的，
 * 只过滤 MediaSession 不够，所以再加一层：在 SystemUI 里截断非白名单应用的媒体通知。
 */
public class Gate implements IXposedHookLoadPackage {

    static final String TAG = "MediaCardGate";

    static final String KEY_LIST = "media_card_whitelist";
    static final String KEY_PAUSED = "media_card_allow_paused";
    static final String KEY_STRICT = "media_card_strict_notif";
    static final String DEFAULT_LIST = "com.tencent.qqmusic,com.netease.cloudmusic";

    static final Set<String> TARGETS = new HashSet<>(Arrays.asList(
            "com.android.systemui",
            "miui.systemui.plugin"));

    static volatile Set<String> sList = new HashSet<>();
    static volatile boolean sAllowPaused = false;
    static volatile long sCfgAt = -1000000L;
    static volatile Context sCtx;
    static volatile long sLastLogAt = 0L;

    static final Map<Object, Object> sOrigToProxy = new IdentityHashMap<>();
    static final Map<Object, Object> sProxyToOrig = new IdentityHashMap<>();

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (lp == null || lp.packageName == null) return;
        if (!TARGETS.contains(lp.packageName)) return;
        try {
            installSessionHooks(lp.classLoader);
            installNotificationHooks(lp.classLoader);
            XposedBridge.log(TAG + ": hooks installed in " + lp.packageName);
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": install failed -> " + t);
        }
    }

    /* ---------------- 第一层：MediaSession 过滤 ---------------- */

    static void installSessionHooks(ClassLoader cl) throws Throwable {
        Class<?> msm = Class.forName("android.media.session.MediaSessionManager", false, cl);

        XC_MethodHook filterHook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                Object r = param.getResult();
                if (!(r instanceof List)) return;
                try {
                    param.setResult(filterList((List<?>) r));
                } catch (Throwable t) {
                    XposedBridge.log(TAG + ": filter error -> " + t);
                }
            }
        };
        XposedBridge.hookAllMethods(msm, "getActiveSessions", filterHook);
        XposedBridge.hookAllMethods(msm, "getActiveSessionsForUser", filterHook);

        XposedBridge.hookAllMethods(msm, "addOnActiveSessionsChangedListener", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args == null || param.args.length == 0) return;
                Object a = param.args[0];
                if (!(a instanceof MediaSessionManager.OnActiveSessionsChangedListener)) return;
                param.args[0] = proxyFor((MediaSessionManager.OnActiveSessionsChangedListener) a);
            }
        });

        XposedBridge.hookAllMethods(msm, "removeOnActiveSessionsChangedListener", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args == null || param.args.length == 0) return;
                Object a = param.args[0];
                if (a == null) return;
                Object p = sOrigToProxy.get(a);
                if (p != null) param.args[0] = p;
            }
        });
    }

    /* ---------------- 第二层：媒体通知显示过滤 ---------------- */

    static void installNotificationHooks(final ClassLoader cl) {
        final XC_MethodHook notifHook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                StatusBarNotification sbn = null;
                Object[] a = param.args;
                if (a != null) {
                    for (Object o : a) {
                        if (o instanceof StatusBarNotification) {
                            sbn = (StatusBarNotification) o;
                            break;
                        }
                    }
                }
                if (sbn == null) return;
                try {
                    if (suppressNotif(sbn)) {
                        param.setResult(null);
                        logThrottled("drop notif " + sbn.getPackageName());
                    }
                } catch (Throwable t) {
                    XposedBridge.log(TAG + ": notif hook error -> " + t);
                }
            }
        };

        // A. 框架层入口：SystemUI 的 NotificationListener 收到每条通知都走这里（不依赖 ROM 类名）
        try {
            Class<?> w = Class.forName(
                    "android.service.notification.NotificationListenerService$NotificationListenerWrapper",
                    false, cl);
            Object hooked = XposedBridge.hookAllMethods(w, "onNotificationPosted", notifHook);
            XposedBridge.log(TAG + ": hooked framework wrapper -> " + hooked);
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": wrapper hook fail -> " + t);
        }

        // B. 兜底：等 SystemUI 起来后扫 APK 里的 Listener 类再挂一遍（防 MIUI 走自己的通道）
        Thread th = new Thread(new Runnable() {
            @Override
            public void run() {
                for (int i = 0; i < 40; i++) {
                    try {
                        Thread.sleep(500L);
                    } catch (InterruptedException ignored) {
                    }
                    List<String> all = dexClassNames(cl);
                    if (all.isEmpty()) continue;
                    int n = 0;
                    for (String name : all) {
                        String simple = name.substring(name.lastIndexOf('.') + 1);
                        boolean hit = simple.contains("NotificationListener")
                                || simple.equals("NotifCollection");
                        if (!hit) continue;
                        try {
                            Class<?> c = Class.forName(name, false, cl);
                            Object h1 = XposedBridge.hookAllMethods(c, "onNotificationPosted", notifHook);
                            Object h2 = XposedBridge.hookAllMethods(c, "postNotification", notifHook);
                            XposedBridge.log(TAG + ": hooked " + name + " -> " + h1 + "/" + h2);
                            n++;
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + ": hook fail " + name + " -> " + t);
                        }
                    }
                    XposedBridge.log(TAG + ": dex scan " + all.size() + " classes, hooked " + n);
                    if (n > 0) return;
                }
            }
        }, "MediaCardGateScan");
        th.setDaemon(true);
        th.start();
    }

    static boolean suppressNotif(StatusBarNotification sbn) {
        String pkg;
        try {
            pkg = sbn.getPackageName();
        } catch (Throwable t) {
            return false;
        }
        if (pkg == null || pkg.isEmpty()) return false;
        ensureConfig();
        if (sList.contains(pkg)) return false;

        Notification n = sbn.getNotification();
        if (n == null) return false;

        boolean media = false;
        try {
            if (Notification.CATEGORY_TRANSPORT.equals(n.category)) media = true;
        } catch (Throwable ignored) {
        }
        if (!media && n.extras != null) {
            try {
                String tpl = n.extras.getString(Notification.EXTRA_TEMPLATE);
                if (tpl != null && tpl.contains("MediaStyle")) media = true;
            } catch (Throwable ignored) {
            }
            try {
                if (n.extras.getParcelable("android.mediaSession") != null) media = true;
            } catch (Throwable ignored) {
            }
        }
        return media;
    }

    /* ---------------- 白名单/配置 ---------------- */

    static void ensureConfig() {
        long now = SystemClock.uptimeMillis();
        if (now - sCfgAt < 2000L) return;
        sCfgAt = now;
        String raw = null;
        int paused = 0;
        try {
            Context ctx = ctx();
            if (ctx != null) {
                raw = providerList(ctx);
                if (raw == null || raw.trim().isEmpty()) {
                    raw = Settings.Global.getString(ctx.getContentResolver(), KEY_LIST);
                }
                paused = Settings.Global.getInt(ctx.getContentResolver(), KEY_PAUSED, 0);
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": config read failed -> " + t);
        }
        if (raw == null || raw.trim().isEmpty()) raw = DEFAULT_LIST;
        HashSet<String> next = new HashSet<>();
        for (String s : raw.split("[,;\\s]+")) {
            s = s.trim();
            if (!s.isEmpty()) next.add(s);
        }
        if (next.isEmpty()) {
            for (String s : DEFAULT_LIST.split(",")) next.add(s.trim());
        }
        sList = next;
        sAllowPaused = paused == 1;
    }

    /** GUI 保存的白名单（ContentProvider 跨进程可读，SystemUI 有权限查） */
    static String providerList(Context ctx) {
        android.database.Cursor c = null;
        try {
            c = ctx.getContentResolver().query(
                    android.net.Uri.parse("content://com.sofia.mediacardgate.whitelist/list"),
                    null, null, null, null);
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": provider read failed -> " + t.getMessage());
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    /* ---------------- 会话过滤 ---------------- */

    static MediaSessionManager.OnActiveSessionsChangedListener proxyFor(
            MediaSessionManager.OnActiveSessionsChangedListener orig) {
        Object existing = sOrigToProxy.get(orig);
        if (existing instanceof MediaSessionManager.OnActiveSessionsChangedListener) {
            return (MediaSessionManager.OnActiveSessionsChangedListener) existing;
        }
        Proxy p = new Proxy(orig);
        sOrigToProxy.put(orig, p);
        sProxyToOrig.put(p, orig);
        return p;
    }

    static final class Proxy implements MediaSessionManager.OnActiveSessionsChangedListener {
        private final MediaSessionManager.OnActiveSessionsChangedListener orig;

        Proxy(MediaSessionManager.OnActiveSessionsChangedListener o) {
            this.orig = o;
        }

        @Override
        public void onActiveSessionsChanged(List<MediaController> controllers) {
            List<MediaController> out;
            try {
                out = filterList(controllers);
            } catch (Throwable t) {
                out = new ArrayList<>();
            }
            try {
                orig.onActiveSessionsChanged(out);
            } catch (Throwable t) {
                XposedBridge.log(TAG + ": proxy dispatch error -> " + t);
            }
        }
    }

    static List<MediaController> filterList(List<?> in) {
        if (in == null) return null;
        ensureConfig();
        ArrayList<MediaController> out = new ArrayList<>(in.size());
        for (Object o : in) {
            if (!(o instanceof MediaController)) continue;
            MediaController c = (MediaController) o;
            if (allowed(c)) out.add(c);
        }
        if (out.size() != in.size()) logThrottled("session keep " + out.size() + "/" + in.size());
        return out;
    }

    static boolean allowed(MediaController c) {
        String pkg = pkgOf(c);
        if (pkg == null || !sList.contains(pkg)) return false;
        switch (stateOfInt(c)) {
            case PlaybackState.STATE_PLAYING:
            case PlaybackState.STATE_BUFFERING:
            case PlaybackState.STATE_FAST_FORWARDING:
            case PlaybackState.STATE_REWINDING:
            case PlaybackState.STATE_SKIPPING_TO_NEXT:
            case PlaybackState.STATE_SKIPPING_TO_PREVIOUS:
            case PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM:
                return true;
            case PlaybackState.STATE_PAUSED:
                return sAllowPaused;
            default:
                return false;
        }
    }

    static String pkgOf(MediaController c) {
        try {
            return c.getPackageName();
        } catch (Throwable t) {
            return null;
        }
    }

    static int stateOfInt(MediaController c) {
        try {
            PlaybackState ps = c.getPlaybackState();
            return ps == null ? PlaybackState.STATE_NONE : ps.getState();
        } catch (Throwable t) {
            return PlaybackState.STATE_NONE;
        }
    }

    static void logThrottled(String s) {
        long now = SystemClock.uptimeMillis();
        if (now - sLastLogAt < 1500L) return;
        sLastLogAt = now;
        XposedBridge.log(TAG + ": " + s);
    }

    static Context ctx() {
        Context c = sCtx;
        if (c != null) return c;
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object th = at.getDeclaredMethod("currentActivityThread").invoke(null);
            if (th != null) {
                try {
                    Object app = at.getDeclaredMethod("getApplication").invoke(th);
                    if (app instanceof Context) {
                        sCtx = (Context) app;
                        return sCtx;
                    }
                } catch (Throwable ignored) {
                }
                try {
                    Object sys = at.getDeclaredMethod("getSystemContext").invoke(th);
                    if (sys instanceof Context) {
                        sCtx = (Context) sys;
                        return sCtx;
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /* ---------------- 简易 DEX 扫描：只取类名 ---------------- */

    static List<String> dexClassNames(ClassLoader cl) {
        ArrayList<String> out = new ArrayList<>();
        ArrayList<String> paths = new ArrayList<>();
        try {
            Context ctx = ctx();
            if (ctx != null) {
                paths.add(ctx.getPackageManager()
                        .getApplicationInfo("com.android.systemui", 0).sourceDir);
            }
        } catch (Throwable ignored) {
        }
        paths.add("/system_ext/priv-app/MiuiSystemUI/MiuiSystemUI.apk");
        paths.add("/system/priv-app/MiuiSystemUI/MiuiSystemUI.apk");
        paths.add("/product/priv-app/MiuiSystemUI/MiuiSystemUI.apk");
        for (String apk : paths) {
            try {
                ZipFile zf = new ZipFile(apk);
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry ze = en.nextElement();
                    String nm = ze.getName();
                    if (!nm.startsWith("classes") || !nm.endsWith(".dex")) continue;
                    InputStream is = zf.getInputStream(ze);
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] buf = new byte[16384];
                    int r;
                    while ((r = is.read(buf)) > 0) bo.write(buf, 0, r);
                    is.close();
                    parseDex(bo.toByteArray(), out);
                }
                zf.close();
                if (!out.isEmpty()) return out;
            } catch (Throwable t) {
                XposedBridge.log(TAG + ": dex read fail " + apk + " -> " + t.getMessage());
            }
        }
        return out;
    }

    static void parseDex(byte[] d, List<String> out) {
        try {
            if (d.length < 0x70) return;
            int strIdsSize = le32(d, 0x38);
            int strIdsOff = le32(d, 0x3c);
            int typeIdsSize = le32(d, 0x40);
            int typeIdsOff = le32(d, 0x44);
            int classDefsSize = le32(d, 0x60);
            int classDefsOff = le32(d, 0x64);
            for (int i = 0; i < classDefsSize; i++) {
                int off = classDefsOff + i * 32;
                if (off + 4 > d.length) break;
                int classIdx = le32(d, off);
                if (classIdx < 0 || classIdx >= typeIdsSize) continue;
                int descIdx = le32(d, typeIdsOff + classIdx * 4);
                if (descIdx < 0 || descIdx >= strIdsSize) continue;
                int strOff = le32(d, strIdsOff + descIdx * 4);
                String desc = readStr(d, strOff);
                if (desc == null || desc.length() < 3 || desc.charAt(0) != 'L') continue;
                out.add(desc.substring(1, desc.length() - 1).replace('/', '.'));
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": dex parse error -> " + t);
        }
    }

    static int le32(byte[] d, int off) {
        return (d[off] & 0xff) | ((d[off + 1] & 0xff) << 8)
                | ((d[off + 2] & 0xff) << 16) | ((d[off + 3] & 0xff) << 24);
    }

    static String readStr(byte[] d, int off) {
        int p = off;
        while (p < d.length && (d[p] & 0x80) != 0) p++;   // 跳过 uleb128 长度
        p++;
        int start = p;
        while (p < d.length && d[p] != 0) p++;
        return new String(d, start, p - start, java.nio.charset.StandardCharsets.UTF_8);
    }
}
