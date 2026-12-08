# MediaCardGate · 媒体卡片白名单

HyperOS 的「媒体卡片」（控制中心 / 锁屏那条正在播放）默认把所有在播 App 都摊出来。
这是一个 LSPosed 模块，把它改成**白名单制**：只有名单里的包能显示媒体卡片，其余的一律不显示。

| 项 | 值 |
|---|---|
| 包名 | `com.sofia.mediacardgate` |
| 版本 | 4.0（versionCode 4） |
| 发行文件 | `MediaCardGate-4.0.apk` |
| 要求 | Android 13+（minSdk 33 / targetSdk 35）、LSPosed（xposedminversion 93） |
| 作用域 | `com.android.systemui`、`miui.systemui.plugin` |

## 安装

1. 安装 `MediaCardGate-4.0.apk`。
2. LSPosed 管理器里启用本模块，作用域勾上 `com.android.systemui` 和 `miui.systemui.plugin`。
3. 重启手机（或至少重启 SystemUI）。
4. 桌面打开「媒体卡片白名单」，输入包名点「保存」即加入。

## 用法

- 输入包名 → 保存 → **2 秒内生效，不用重启**。
- 列表里每条右边有「删除」。
- 「恢复默认」= `com.tencent.qqmusic` + `com.netease.cloudmusic`。
- 名单为空时，任何 App 都不会显示媒体卡片。

## 原理

HyperOS 的媒体卡片不是靠一个固定类渲染的，所以拆成两层拦：

1. **MediaSession 层** — hook `MediaSessionManager#getActiveSessions` / `getActiveSessionsForUser`，把返回列表里非白名单的会话剔掉；同时对 `addOnActiveSessionsChangedListener` / `removeOnActiveSessionsChangedListener` 成对包了一层代理（否则回调里又会把原会话带回来，且后面 remove 不掉）。
2. **通知层** — 媒体卡片在经典控制中心下是由应用的 MediaStyle 通知渲染的，只过滤 MediaSession 不够。这里 hook `NotificationListenerService$NotificationListenerWrapper#onNotificationPosted`，判断是媒体通知（`CATEGORY_TRANSPORT` / `EXTRA_TEMPLATE` 含 `MediaStyle` / extras 里有 `android.mediaSession`）且包不在名单 → `setResult(null)` 直接丢掉；另起线程扫一遍 APK 里的类名，命中 `*NotificationListener*` / `NotifCollection` 的再挂一遍，兜住 MIUI 自己的通道。

配置跨进程传递：`ConfigActivity` 写 `SharedPreferences("wl") / "packages"`，SystemUI 侧的 hook 通过 `content://com.sofia.mediacardgate.whitelist/list`（`WhitelistProvider`）读，带 2 秒缓存 —— 所以改完不用重启。

## 构建

`build.sh` 在 Ubuntu arm64 proot 里跑，依赖 `/opt/abuild`（android-35 的 `android.jar` + `d8.jar`）、`aapt`、`zipalign`、`apksigner`：

```bash
javac  # 编译 stubs/（Xposed API 桩）和 src/
d8     # 出 classes.dex，--min-api 33
aapt   # 用 AndroidManifest.xml + assets/xposed_init 打壳
zip    # 把 classes.dex 塞进去
zipalign -p 4
apksigner sign --ks debug.keystore   # 产物 MediaCardGate-4.0.apk
```

签名密钥 `debug.keystore` 放在仓库根目录、**不入库**（`.gitignore` 已排除），口令 `android` / 别名 `mck`。
保住它就保住了升级签名 —— 换了密钥，已装的版本只能卸载重装。

## 目录

```
AndroidManifest.xml                 模块声明、xposed 元数据、ConfigActivity、WhitelistProvider
assets/xposed_init                  模块入口类名
src/com/sofia/mediacardgate/
  Gate.java                         两层 hook 主体 + 白名单读取
  ConfigActivity.java               白名单配置界面
  WhitelistProvider.java            把名单交给 SystemUI 侧的 ContentProvider
stubs/de/robv/android/xposed/       编译期用的 Xposed API 桩（不打包进 APK）
build.sh                            一键构建 + 签名
```

## 说明

- 只对 HyperOS（Redmi Note 12 Turbo / Android 15 实测）调过，其它 ROM 的媒体卡片实现不同，不保证生效。
- 模块不联网、不上传任何数据。清单里声明了 `QUERY_ALL_PACKAGES`（留给后续做「从已装应用里选包」），当前配置界面是手输包名，只做格式校验。
