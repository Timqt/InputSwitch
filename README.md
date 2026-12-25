# InputSwitch

**[中文](#中文) | [English](#english)**

---

<a name="english"></a>
## English

A tiny, open-source Android tool for **switching input methods (keyboards) in one tap**.

Android's built-in switching flow is buried in system settings or takes several taps. InputSwitch gives you three fast entry points:

- **Floating bubble** — always there while the floating switch is on, showing the icon of the keyboard currently in use. With exactly two keyboards a tap flips straight to the other one and a long press opens the panel listing all keyboards; with more, a tap opens the panel and a long press flips back to the previous keyboard (without direct switching a tap opens the system picker instead). The panel's last row opens the system's keyboard settings. Drag the bubble to the bottom of the screen to turn it off. It tucks itself into a thin sliver at the nearest edge when idle, and while InputSwitch's own screen is in front.
- **Quick Settings tile** — add the tile to your notification shade; it always shows the current keyboard, and one tap cycles back to the previous keyboard.
- **Persistent notification** — buttons for up to 3 keyboards plus an "Other…" picker action, right in the notification shade (without direct switching it is a single "Choose keyboard…" action).

### How switching works

Since Android 10, a normal app cannot silently change the system keyboard. InputSwitch supports two modes:

| Mode | Requirement | Experience |
| --- | --- | --- |
| **Direct switching** (recommended) | Grant `WRITE_SECURE_SETTINGS` once — via **Shizuku** or **ADB** | True one-tap switch, no dialogs |
| **System picker** (fallback) | Nothing — works out of the box | Every switch opens the system IME picker (one extra tap) |

Open InputSwitch and switch **Direct switching** on. The app takes the shortest route that works on your device:

| Route | When it is offered |
| --- | --- |
| **Shizuku** (no computer needed) | Shizuku is installed — and it is the first choice once it is running |
| **Root** (one tap) | The device has `su` |
| **ADB** (about 30 seconds) | Neither of the above, or as a fallback |

**Option A — Shizuku (no computer needed):**

1. Install [Shizuku](https://github.com/RikkaApps/Shizuku) and start it (via wireless debugging on Android 11+, or root).
2. Open InputSwitch → switch **Direct switching** on. If Shizuku still has to be started or authorized, the app says so and continues on its own once you come back.

**Option B — Root (one tap):**

1. On a rooted device, open InputSwitch → switch **Direct switching** on and confirm the superuser prompt.

**Option C — ADB (about 30 seconds):**

1. Enable USB or wireless debugging on your phone.
2. From a computer with ADB installed, run:

   ```bash
   adb shell pm grant com.inputswitch.app android.permission.WRITE_SECURE_SETTINGS
   ```

3. Reopen InputSwitch — the app shows the same command with a copy button.

Switching **Direct switching** off revokes the permission the same way (via Shizuku, Root, or a copyable ADB command); Shizuku stops at every reboot, so start it again first if the app asks.

### Install

Grab the APK from [GitHub Releases](../../releases) and install it. Every release is signed with the same key, so newer versions install straight over older ones.

### Build from source

```bash
./gradlew assembleRelease
# output: app/build/outputs/apk/release/
```

### Privacy

InputSwitch is ad-free and tracking-free. Its **only** network requests are GitHub Releases: checking for a newer version and downloading that release's APK when you tap it (a red stamp on the header marks a new version; tapping it downloads and installs without leaving the app). Permissions used:

| Permission | Why |
| --- | --- |
| `INTERNET` | Update check + in-app APK download (GitHub Releases) |
| `REQUEST_INSTALL_PACKAGES` | Installing the downloaded APK |
| `WRITE_SECURE_SETTINGS` | Direct IME switching (optional, via Shizuku, Root or ADB) |
| `SYSTEM_ALERT_WINDOW` | Floating bubble |
| `POST_NOTIFICATIONS` | Persistent switcher notification |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE` | Keeps the bubble / notification alive |
| `RECEIVE_BOOT_COMPLETED` | Restores them after reboot |


### Requirements

- Android 8.0+ (API 26)
- Only third-party code: the official, tiny Shizuku API (optional, ~50 KB)

## About the author

**TimQ** — GitHub: [@Timqt](https://github.com/Timqt)

This project: <https://github.com/Timqt/InputSwitch>

## License

[MIT](LICENSE)

---

<a name="中文"></a>
## 中文

一个轻量的安卓开源小工具：**一键快速切换输入法**。

系统自带的切换入口要么藏在设置深处，要么要点好几下。InputSwitch 提供三个快速入口：

- **悬浮球** —— 悬浮开关打开时常驻，显示当前输入法的图标。只有两个输入法时，点击直接切到另一个，长按打开面板；输入法更多时，点击打开面板列出所有输入法并点选即切，长按切回上一个输入法（未授权一键直切时，点击直接弹系统选择器）。面板最后一行可打开系统的输入法设置。把悬浮球拖到屏幕底部中间即可关闭。闲置后自动贴边收成小条，在 InputSwitch 自己的界面里也会收起，不挡内容。
- **快捷设置磁贴** —— 添加到下拉通知栏，磁贴始终显示当前输入法，单击即可切回上一个输入法。
- **常驻通知** —— 通知栏直接放置最多 3 个输入法按钮，外加一个「其他…」弹出选择器（未授权一键直切时只有一个「选择输入法…」按钮）。

### 切换原理

安卓 10 以后，普通应用无法静默修改系统输入法。InputSwitch 支持两种模式：

| 模式 | 前提 | 体验 |
| --- | --- | --- |
| **一键直切**（推荐） | 授权一次 `WRITE_SECURE_SETTINGS` —— **Shizuku** 或 **ADB** 任选 | 真正的一键切换，无任何弹窗 |
| **系统选择器**（回退） | 无需任何操作，开箱即用 | 每次切换弹出系统输入法选择框（多一步） |

打开 InputSwitch，打开「一键直切」开关即可。应用会自动选择当前设备上最省事的方式：

| 方式 | 何时使用 |
| --- | --- |
| **Shizuku**（无需电脑） | 已安装 Shizuku；它运行时优先使用 |
| **Root**（点一下就行） | 设备有 `su` |
| **ADB**（约 30 秒） | 以上都没有，或作为备选 |

**方式一 —— Shizuku（无需电脑）：**

1. 安装并启动 [Shizuku](https://github.com/RikkaApps/Shizuku)（Android 11+ 可用无线调试启动，或 Root 启动）。
2. 打开 InputSwitch → 打开「一键直切」开关。如果 Shizuku 还需要启动或授权，应用会提示；完成后回到应用，会自动继续。

**方式二 —— Root（点一下就行）：**

1. 已 Root 的设备上，打开 InputSwitch → 打开「一键直切」开关，在弹出的授权框中允许即可。

**方式三 —— ADB（约 30 秒）：**

1. 手机开启 USB 调试或无线调试。
2. 电脑执行：

   ```bash
   adb shell pm grant com.inputswitch.app android.permission.WRITE_SECURE_SETTINGS
   ```

3. 重新打开 InputSwitch —— 应用内会显示同样这条命令，并带一键复制按钮。

关闭「一键直切」开关即撤销权限，同样会自动选择方式（Shizuku、Root 或可复制的 ADB 命令）；Shizuku 每次重启后都会停止，应用提示时请先重新启动它。

### 安装

前往 [GitHub Releases](../../releases) 下载 APK 安装即可。所有版本使用同一发布签名，新版本可直接覆盖安装升级。

### 从源码构建

```bash
./gradlew assembleRelease
# 产物：app/build/outputs/apk/release/
```

### 隐私

InputSwitch 无广告、无跟踪。**唯一**的网络请求是 GitHub Releases：检查新版本，以及点「下载 APK」时下载该版本的安装包（标题键帽角上盖一枚红色印章表示有新版本，点开即可在应用内下载安装）。使用的权限：

| 权限 | 用途 |
| --- | --- |
| `INTERNET` | 检查更新 + 应用内下载 APK（GitHub Releases） |
| `REQUEST_INSTALL_PACKAGES` | 安装下载到的 APK |
| `WRITE_SECURE_SETTINGS` | 一键直切输入法（可选，Shizuku、Root 或 ADB 授权） |
| `SYSTEM_ALERT_WINDOW` | 悬浮球 |
| `POST_NOTIFICATIONS` | 常驻切换通知 |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE` | 维持悬浮球 / 通知 |
| `RECEIVE_BOOT_COMPLETED` | 重启后自动恢复 |

### 系统要求

- Android 8.0+（API 26）
- 唯一的第三方依赖：官方 Shizuku API（可选功能，约 50 KB）

## 关于作者

**TimQ** —— GitHub：[@Timqt](https://github.com/Timqt)

本项目：<https://github.com/Timqt/InputSwitch>

## 许可证

[MIT](LICENSE)
