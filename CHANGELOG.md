# Changelog

All notable changes to OpenClaw Room will be documented in this file.

## [0.1.0] - 2026-12-29

### Added
- **OpenClaw Gateway Protocol v4** 接入：Ed25519 设备身份、v3 签名、按 `gatewayId + deviceId + role` 隔离加密存储 `deviceToken`、自动重连与心跳看门狗、`PAIRING_REQUIRED` 审批提示与在线等待。
- **实时对话与多会话**：支持 `sessions.subscribe`、`sessions.list`、`sessions.messages.subscribe`、`chat.history`、`chat.send`、`chat.abort`，以及 `chat` 流式事件（`delta` / `replace` / `final` / `aborted` / `error`）与 `sessionKey` 规范化匹配。
- **待机房间屏**：大号时钟/日期、状态光晕环、相册自定义图片/静音循环视频背景、最近回复预览、空闲自动回待机与夜间微亮模式。
- **音乐、通知与小组件**：基于 `NotificationListenerService` 的 `MediaSession` 正在播放卡片与手机通知浮层、受限 HTTPS/HTML 自定义小组件、快捷指令芯片。
- **轻量语音与 Kiosk / ADB 管理**：原生 TTS 朗读、STT 可用性检测与降级、Android 10 / 11+ 双版本沉浸全屏与刘海屏避让、可选 PIN 设置锁、可选 Device Owner 策略与受 `DUMP` 权限保护的 ADB 管理广播。
- **单元测试**：覆盖 `DeviceAuthPayload`、`GatewayProtocol`、`ChatProtocol`、PIN 与小组件工具函数。
