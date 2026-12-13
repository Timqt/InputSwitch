# InputSwitch

**[中文](#中文) | [English](#english)**

---

<a name="english"></a>
## English

A tiny, open-source Android tool for **switching input methods (keyboards) in one tap**.

Android's built-in switching flow is buried in system settings or takes several taps. InputSwitch gives you three fast entry points:

- **Floating bubble** — a draggable bubble over any app; tap to expand a panel listing all keyboards, tap one to switch.
- **Quick Settings tile** — add the tile to your notification shade; it always shows the current keyboard, and one tap cycles back to the previous keyboard.
- **Persistent notification** — buttons for up to 3 keyboards plus a "Other…" picker action, right in the notification shade.

### How switching works

Since Android 10, a normal app cannot silently change the system keyboard. InputSwitch supports two modes:

| Mode | Requirement | Experience |
| --- | --- | --- |
| **Direct switching** (recommended) | One-time ADB grant of `WRITE_SECURE_SETTINGS` | True one-tap switch, no dialogs |
| **System picker** (fallback) | Nothing — works out of the box | Every switch opens the system IME picker (one extra tap) |

**One-time ADB grant** (about 30 seconds):

1. Enable USB or wireless debugging on your phone.
2. From a computer with ADB installed, run:

   ```bash
   adb shell pm grant com.inputswitch.app android.permission.WRITE_SECURE_SETTINGS
   ```

3. Reopen InputSwitch — the app shows the same command with a copy button.

### Install

Grab the APK from [GitHub Releases](../../releases) and install it. The APK is debug-signed for convenience.

### Build from source

```bash
./gradlew assembleRelease
# output: app/build/outputs/apk/release/
```

### Privacy

InputSwitch has **no network permission** at all — it cannot connect to the internet, contains no ads and no analytics. Permissions used:

| Permission | Why |
| --- | --- |
| `WRITE_SECURE_SETTINGS` | Direct IME switching (optional, via ADB) |
| `SYSTEM_ALERT_WINDOW` | Floating bubble |
| `POST_NOTIFICATIONS` | Persistent switcher notification |
| `FOREGROUND_SERVICE` | Keeps the bubble / notification alive |
| `RECEIVE_BOOT_COMPLETED` | Restores them after reboot |

### Requirements

- Android 8.0+ (API 26)
- No third-party libraries — only the Kotlin standard library

## License

[MIT](LICENSE)

---

<a name="中文"></a>
## 中文

一个轻量的安卓开源小工具：**一键快速切换输入法**。

系统自带的切换入口要么藏在设置深处，要么要点好几下。InputSwitch 提供三个快速入口：

- **悬浮球** —— 可拖动的悬浮球，点击展开面板列出所有输入法，点选即切。
- **快捷设置磁贴** —— 添加到下拉通知栏，磁贴始终显示当前输入法，单击即可切回上一个输入法。
- **常驻通知** —— 通知栏直接放置最多 3 个输入法按钮，外加一个「其他…」弹出选择器。

### 切换原理

安卓 10 以后，普通应用无法静默修改系统输入法。InputSwitch 支持两种模式：

| 模式 | 前提 | 体验 |
| --- | --- | --- |
| **一键直切**（推荐） | 通过 ADB 授权一次 `WRITE_SECURE_SETTINGS` | 真正的一键切换，无任何弹窗 |
| **系统选择器**（回退） | 无需任何操作，开箱即用 | 每次切换弹出系统输入法选择框（多一步） |

**一次性 ADB 授权**（约 30 秒）：

1. 手机开启 USB 调试或无线调试。
2. 电脑执行：

   ```bash
   adb shell pm grant com.inputswitch.app android.permission.WRITE_SECURE_SETTINGS
   ```

3. 重新打开 InputSwitch —— 应用内会显示同样这条命令，并带一键复制按钮。

### 安装

前往 [GitHub Releases](../../releases) 下载 APK 安装即可。APK 使用 debug 签名，下载后可直接安装。

### 从源码构建

```bash
./gradlew assembleRelease
# 产物：app/build/outputs/apk/release/
```

### 隐私

InputSwitch **没有申请网络权限** —— 无法联网，无广告、无统计。使用的权限：

| 权限 | 用途 |
| --- | --- |
| `WRITE_SECURE_SETTINGS` | 一键直切输入法（可选，ADB 授权） |
| `SYSTEM_ALERT_WINDOW` | 悬浮球 |
| `POST_NOTIFICATIONS` | 常驻切换通知 |
| `FOREGROUND_SERVICE` | 维持悬浮球 / 通知 |
| `RECEIVE_BOOT_COMPLETED` | 重启后自动恢复 |

### 系统要求

- Android 8.0+（API 26）
- 零第三方依赖 —— 仅使用 Kotlin 标准库

## 许可证

[MIT](LICENSE)
