# 第三方资源声明

## 概览

项目代码不直接依赖第三方运行时库，界面组件、DEX 解析与查询引擎全部由本项目自行实现。
AndroidX / Jetpack Compose 等标准 Android 组件以 Apache-2.0 分发，属于常规平台依赖。
以下条目为设计参考或转写来源，按各自许可列在下方。

## BubbleNotify

气泡通知的视觉与动效层转写自 congree-ci 的 [BubbleNotify](https://github.com/congree-ci/BubbleNotify)（GPL-3.0）：主气泡 `BubbleSurfaceView`、堆叠层 `BubbleStackOverlay`、内容浮层 `NotificationPreviewView`、状态栏滚动 `StatusScrollOverlay`、调色板 `MaterialPalette`、图标透镜 `BubbleIconRenderer` 与即时建议字形 `MaterialSuggestionIcon` 的形状、色值与动画曲线均取自该项目，按本项目的进程/设置架构重新接入。本项目同以 GPL-3.0 发布，完整协议文本见仓库根目录的 `LICENSE`。

## coloros-mod

贴边白条（小窗贴边浮标收起时显示为白色竖条）的外观与实现思路参考自 rikumi 的 [coloros-mod](https://github.com/rikumi/coloros-mod/)（MIT）。本项目按自己的浮标/设置架构重写：只在半隐藏态压成白条，展开与点开仍交给厂商原有逻辑，没有照搬参考实现里会破坏点开行为的部分。

参考项目以 MIT 许可证发布，版权归其权利人所有；本项目使用其设计思路与外观参数，未直接复制其源码文件。

## DEX 解析

桌面与侧边栏 APK 的 DEX 解析与结构化查询由本项目以纯 Kotlin 自行实现（`app/src/main/kotlin/io/github/hoerire/free/dex/`），不依赖第三方库或任何原生 `.so`，不包含第三方项目的代码或二进制。APK 只附带本项目 GPL-3.0 与参考项目许可文本。

## 应用图标

应用图标按参考图重绘：前景是矢量 `res/drawable/ic_launcher_foreground.xml`（三道光弧），背景为纯色 `ic_launcher_background.xml`（深浅色分别适配），主题单色层为矢量 `ic_launcher_monochrome.xml`。不包含任何第三方厂商的图标素材。

Free 是面向 ColorOS 的非官方独立实现，与魅族、Flyme、OPPO、ColorOS 及其关联方无关。

## 通知图标（状态栏与息屏显示）

「通知图标」的「单色图标」模式不包含任何第三方厂商的图标素材：绝大多数图标都是运行时从该应用自己的图标或
通知自带的 `smallIcon` 里取图形（自适应图标的前景/单色层 → smallIcon → 区域生长去底板 →
照片式亮度映射），复杂或照片式图标回退为原图黑白灰，取不出来时使用程序绘制的气泡占位。仓库里没有任何预制图片素材。

少数「自动取图认不出来」的应用，由本项目按几何图形手绘或按原图标描摹，统一登记在
`hook/NotificationIconOverrides.kt` 的 `GLYPHS` / `TRACED_GLYPHS` 表里（聊天气泡、听筒、软件版本数字、
商店袋形、机器人脑袋、时钟、淘宝、天气、豆包、京东等，坐标基于 24×24 网格或按原图标描摹）。这些只是通用几何形状，
未从任何图标库或厂商固件复制路径数据；以后新增的手绘字形同样登记在这张表里。

## ColorOS-Enhance（状态栏图标方案参考，MIT）

「隐藏图标」的两部分实现参考了 Howard-Tse 的
[ColorOS-Enhance](https://github.com/Howard-Tse/ColorOS-Enhance)
（MIT License, Copyright (c) 2026 Howard）：

- **下拉/展开进度**：`OplusPanelAnimationExImpl$PanelExpandedFraction` 的
  `PanelExpandedFractionChangeListener`、`OplusSeparateNotificationAndQSExImpl.updateQSExpandFraction`、
  `OplusLockscreenShadeTransitionControllerExImpl.setRawFraction`；
- **绘制层**：`ViewGroup.drawChild` 的 alpha 隐藏、`StatusBarFakeFrame` / `NotificationFakeFrame` /
  `SystemIconFakeFrame` 的 `dispatchDraw` 与 `getMView` 镜像源、fraction 变化时对缓存绘制
  标脏重录，以及「按被隐藏图标的宽度补偿邻居」的空档回收思路。

本项目用 Kotlin 独立实现，未复制其 Java 源码文件；接口名、hook 点与设计思路来自其实现。
MIT 许可文本随 APK 附带于 `assets/licenses/coloros-enhance-MIT.txt`。