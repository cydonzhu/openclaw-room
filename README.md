# OpenClaw Room

面向 **Android 10+（minSdk 29，针对华为 P20 / 18.7:9 横屏刘海屏优化）** 的 OpenClaw 智能房间桌面屏幕客户端。设计参考 [muserooms/android](https://github.com/muserooms/android)，协议对齐 [OpenClaw Gateway Protocol v4](https://github.com/openclaw/openclaw/tree/main/docs/gateway/protocol)。

## 功能概览

- **待机时钟与房间屏（Standby）**：
  - 大号数字时钟、日期、Gateway 状态徽章与动态呼吸状态光环（待机 / 聆听 / 思考 / 说话 / 离线）。
  - 支持从相册导入自定义**图片**或**静音循环视频**作为房间背景（拷贝至应用私有目录，适配 Android 10 分区存储）。
  - 支持空闲自动回到待机屏（关闭 / 1 / 5 / 15 分钟）与夜间微亮模式。
- **对话与实时字幕屏（Conversation）**：
  - 横屏双栏布局，兼容华为 P20 刘海屏安全区（`LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES`）。
  - 完整支持 OpenClaw Gateway v4 协议：
    - `connect.challenge` + Ed25519 设备身份 + v3 签名
    - 按 `gatewayId + deviceId + role` 隔离加密存储 `deviceToken`（`EncryptedSharedPreferences`）
    - 自动重连优先使用 `deviceToken`，`AUTH_TOKEN_MISMATCH` 单次 `deviceToken` 快速重试，凭证失效自动清理并暂停
    - `PAIRING_REQUIRED` 审批提示、一键复制审批命令、`waitForResolution` 在线等待 `device.pair.resolved`
    - `chat` 事件 `delta`（快照 + 增量 + `replace`）/ `final` / `aborted` / `error`（含 `errorDetail`）完整解析
    - `sessions.subscribe` / `sessions.list` / `sessions.messages.subscribe` / `chat.history` / `chat.send` / `chat.abort`
    - 心跳静音检测（基于 `policy.tickIntervalMs`）与指数退避自动重连
- **轻量原生语音交互（STT / TTS）**：
  - 自动检测系统语音识别可用性，针对无 GMS 的国行华为 P20 优雅降级并提示使用系统输入法语音或文字输入。
  - 原生 `TextToSpeech` 自动朗读开关、语速调节与 Markdown 文本清洗。
- **小组件、音乐与通知卡片**：
  - 通过 `NotificationListenerService` 监听系统 `MediaSession` 展示正在播放音乐与切歌/暂停控制，并在待机屏展示手机通知摘要。
  - 支持自定义 **HTTPS URL 或内联 HTML** 小组件卡片（受限 WebView，禁止 `http://`、本地文件访问与混合内容）。
  - 内置快捷指令芯片（今日摘要 / 天气提醒 / 晚安模式）。
- **Kiosk 与 ADB 管理**：
  - Android 10（`systemUiVisibility`）/ Android 11+（`WindowInsetsController`）双版本全屏沉浸隐藏系统栏与常亮开关。
  - 可选 4–6 位数字 PIN 设置页锁（加盐 SHA-256 存储）。
  - 可选 `DeviceAdminReceiver` / Device Owner 策略（默认不强制锁机，便于调试与日常使用）。
  - `AdminCommandReceiver`（受 `android.permission.DUMP` 保护，仅限 ADB / 系统调用）。

## 构建与测试

环境要求：JDK 17+（兼容 JDK 21）、Android SDK Platform 35、Build Tools 35.0.0。

在 `local.properties` 配置 SDK 路径：
```properties
sdk.dir=/path/to/Android/Sdk
```

运行单元测试与构建 Debug APK：
```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

安装到已连接的华为 P20：
```bash
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Debug APK 输出路径：
`app/build/outputs/apk/debug/app-debug.apk`

## 首次连接与配对

1. 启动应用，点击 **设置**。
2. 填写 Gateway 的 `wss://` 地址与首次引导用的 **Gateway Token**（仅使用受信任 TLS 证书）。
3. 保存并连接后，若出现「设备需要 Gateway 配对审批」，复制页面上的 `requestId` 并在 Gateway 主机执行：
   ```bash
   openclaw devices list
   openclaw devices approve <requestId>
   ```
4. 批准后应用会自动重连（或手动点击「重试」），此后会使用加密保存的 `deviceToken` 自动重连，无需再填写 Gateway Token。

## 华为 P20 使用建议

- **音乐与通知卡片**：进入应用「设置」→「前往开启『通知使用权』」，勾选 OpenClaw Room。
- **后台保活**：在 EMUI「设置 → 应用 → 应用启动管理」中将 OpenClaw Room 设为手动管理并允许后台活动/自启动；建议桌面常亮使用。
- **语音输入**：若国行 P20 未安装 Google 语音服务，可直接使用华为/讯飞等输入法自带的语音按钮输入，或后续扩展为录音上传转写。

## ADB 管理命令

```bash
# 切换待机 / 对话
adb shell am broadcast -n com.openclaw.display/.kiosk.AdminCommandReceiver -a com.openclaw.display.ACTION_SET_MODE --es mode standby
adb shell am broadcast -n com.openclaw.display/.kiosk.AdminCommandReceiver -a com.openclaw.display.ACTION_SET_MODE --es mode conversation

# 预览界面状态
adb shell am broadcast -n com.openclaw.display/.kiosk.AdminCommandReceiver -a com.openclaw.display.ACTION_PREVIEW_UI --es mode conversation

# 清除设置页 PIN
adb shell am broadcast -n com.openclaw.display/.kiosk.AdminCommandReceiver -a com.openclaw.display.ACTION_RESET_PIN

# 语音播报测试
adb shell am broadcast -n com.openclaw.display/.kiosk.AdminCommandReceiver -a com.openclaw.display.ACTION_SPEAK --es text "你好，欢迎回家"

# Device Owner Kiosk 控制（需先通过 adb shell dpm set-device-owner 激活）
adb shell am broadcast -n com.openclaw.display/.kiosk.AdminCommandReceiver -a com.openclaw.display.ACTION_KIOSK_ON
adb shell am broadcast -n com.openclaw.display/.kiosk.AdminCommandReceiver -a com.openclaw.display.ACTION_KIOSK_OFF
adb shell am broadcast -n com.openclaw.display/.kiosk.AdminCommandReceiver -a com.openclaw.display.ACTION_KIOSK_REMOVE_OWNER
```

## 致谢

- [muserooms/android](https://github.com/muserooms/android)（MIT）
- [openclaw/openclaw](https://github.com/openclaw/openclaw)
