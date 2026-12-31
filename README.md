<div align="center">

<img src="assets/icon.svg" width="84" height="84" alt="ShotNow" />

# ShotNow

Android 双悬浮球截图工具：区域框选即刻复制，全屏点击即刻保存。

[![Release](https://img.shields.io/github/v/release/WuCaiCaiCai/ShotNow?style=flat-square&label=Release&color=E97845)](https://github.com/WuCaiCaiCai/ShotNow/releases)
[![Android](https://img.shields.io/badge/Android-11%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](https://github.com/WuCaiCaiCai/ShotNow/releases)
[![Kotlin](https://img.shields.io/badge/Kotlin-100%25-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](#)
[![Build](https://img.shields.io/github/actions/workflow/status/WuCaiCaiCai/ShotNow/ci.yml?style=flat-square&label=Build)](https://github.com/WuCaiCaiCai/ShotNow/actions/workflows/ci.yml)
[![License](https://img.shields.io/github/license/WuCaiCaiCai/ShotNow?style=flat-square&color=5F5F5A)](LICENSE)

</div>

---

ShotNow 把日常最常用的两种截屏操作做成两个独立的悬浮球，随手一点就能完成，不需要反复弹窗授权录屏，也不会多出确认步骤。

## 主要功能

- **区域截图悬浮球**：点一下，屏幕变灰，拖出矩形后松手，选区自动复制到剪贴板，去聊天窗口或笔记软件直接粘贴。
- **全屏截图悬浮球**：点一下立刻截取全屏，伴随闪屏和左下角缩略图预览动画，自动保存为 PNG。
- **双球独立开关**：两个悬浮球可以单独开一个，也可以同时挂在屏幕上，各自记住拖动位置。截图前会自动隐藏所有悬浮球，不会拍进画面。
- **自定义保存目录**：全屏截图默认存入系统 `Pictures/ShotNow`（相册直接可见），也可以在首页指定任意文件夹，随时一键恢复默认。
- **外观调节**：支持调整悬浮球大小和透明度（最低 20%），提供焦糖橙、松石绿、雾蓝、砖红、石墨五种主题色，拖动滑块时悬浮球会跟着实时变化。
- **仅 S Pen 框选**：开启后，区域截图只响应 S Pen，手指和手掌扶屏幕不会误触。
- **掉线自动恢复**：可选通过 ADB 授一次权限，无障碍服务被系统关掉时自动重新拉起。

## 下载与安装

前往 [Releases](https://github.com/WuCaiCaiCai/ShotNow/releases) 下载最新的 `ShotNow-vX.Y.Z.apk`。

- 系统要求：Android 11 及以上
- 首次安装需在系统中允许「安装未知来源应用」

## 首次使用

1. 打开 ShotNow，点「悬浮窗权限」，允许显示在其他应用上层。
2. 点「无障碍服务」，找到「ShotNow 截图服务」并开启。
   - 如果系统提示「受限设置」导致开关灰掉，先到「系统设置 → 应用 → ShotNow → 右上角菜单 → 允许受限设置」，再回来开启。
3. 在首页按需要打开「区域截图悬浮球」或「全屏截图悬浮球」（Android 13 及以上首次开启时会请求通知权限，用于保持后台服务稳定运行）。
4. 拖动悬浮球放到顺手的位置即可开始使用。

## 仅 S Pen 框选

在首页「行为」里打开「仅 S Pen 框选」后：

- 区域截图时只识别 S Pen 画框，手掌压在屏幕上也不会误触发。
- 悬浮球本身仍支持手指点击和拖动。
- 框选提示会变为「仅 S Pen 可框选」。

适合在平板上刷题、看文献或记笔记时使用。

## 无障碍掉线自动恢复（可选）

部分手机或平板系统会在后台关闭无障碍服务。如果不想每次手动去设置里重开，可以给 ShotNow 授一次 `WRITE_SECURE_SETTINGS` 权限：

1. 设备连电脑，打开 USB 调试（或无线调试）。
2. 在电脑终端执行：

```bash
adb shell pm grant com.shotnow android.permission.WRITE_SECURE_SETTINGS
```

3. 回到 ShotNow（首页点「自动修复」可直接复制上面的命令），状态变为「已授权」即生效。
4. 授权完成后可以关闭 USB 调试和开发者选项。卸载重装或手动撤销权限后需要重新执行一次。

打开「掉线自动恢复」后，无障碍断连时，点球或打开 App 会自动重新绑定服务。

## 常见问题

**为什么需要开启无障碍服务？**

Android 10 之后，普通应用无法直接截屏。借助无障碍截屏接口，只需开启一次就能长期使用，不用每次点「立即开始录制屏幕」。

**两个悬浮球同时开，截图时会拍到悬浮球吗？**

不会。无论点击哪个悬浮球，抓取画面前都会先把两个悬浮球（以及上一张全屏预览浮层）全部隐藏，截完后再恢复显示。

**为什么部分页面截出来是黑屏或提示失败？**

银行、视频或加密文档类应用通常开启了系统防截屏保护（`FLAG_SECURE`），系统会直接拦截截图请求。

**手指在屏幕上画不出框选区域？**

检查首页「行为 → 仅 S Pen 框选」是否处于开启状态，开启时只接受 S Pen 输入。

**怎么关闭悬浮球？**

在 ShotNow 首页分别关闭对应开关，或在通知栏里点「停止全部」。

## 隐私说明

- 无网络权限，不联网，不上传任何数据。
- 区域截图仅写入本机应用缓存供剪贴板读取，缓存超过 1 小时自动清理；全屏截图仅保存在你指定的本地目录。
- 无障碍服务仅用于响应截屏操作，不读取屏幕文字或其他应用内容。
- 自动修复权限仅用于恢复 ShotNow 自身的无障碍开关，不改动其他无障碍服务或系统设置。

## 许可证

基于 [MIT](LICENSE) 协议开源。
