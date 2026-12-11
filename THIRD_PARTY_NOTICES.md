# 第三方资源声明

## 概览

项目代码直接依赖的第三方库只有两个：

| 库 | 用途 | 许可 |
|---|---|---|
| COUI 2.0.0（4 个模块：ui / preference / icons / blur） | 设置页与弹层的界面组件 | Apache-2.0 |
| DexKit 2.3.0 | 在桌面与侧边栏 APK 里定位混淆成员 | Apache-2.0 / LGPL-3.0 |

其余条目（Miuix、FlatBuffers、libcxx-prefab）是上面两个库自身的依赖，随构建传递进来，
项目代码不直接引用；它们仍按各自的许可随 APK 附带许可文本。AndroidX / Compose 等
标准 Android 组件同样以 Apache-2.0 分发，属于常规平台依赖。

## BubbleNotify

气泡通知的视觉与动效层转写自 congree-ci 的 [BubbleNotify](https://github.com/congree-ci/BubbleNotify)（GPL-3.0）：主气泡 `BubbleSurfaceView`、堆叠层 `BubbleStackOverlay`、内容浮层 `NotificationPreviewView`、状态栏滚动 `StatusScrollOverlay`、调色板 `MaterialPalette`、图标透镜 `BubbleIconRenderer` 与即时建议字形 `MaterialSuggestionIcon` 的形状、色值与动画曲线均取自该项目，按本项目的进程/设置架构重新接入。本项目同以 GPL-3.0 发布，完整协议文本见仓库根目录的 `LICENSE`。

## coloros-mod

贴边白条（小窗贴边浮标收起时显示为白色竖条）的外观与实现思路参考自 rikumi 的 [coloros-mod](https://github.com/rikumi/coloros-mod/)（MIT）。本项目按自己的浮标/设置架构重写：只在半隐藏态压成白条，展开与点开仍交给厂商原有逻辑，没有照搬参考实现里会破坏点开行为的部分。

参考项目以 MIT 许可证发布，其版权归原作者所有；本项目使用其设计思路与外观参数，未直接复制其源码文件。

## DexKit

本项目使用 LuckyPray 的 [DexKit 2.3.0](https://github.com/LuckyPray/DexKit/tree/2.3.0) 定位桌面 APK 中的混淆输入成员，使用 Maven Central 发布的原始 AAR，未修改库源码。

根据该版本发布配置，`Core/` 使用 LGPL-3.0，其余部分使用 Apache-2.0。部分源文件还保留 LGPL 声明，原始版权与许可声明以对应版本源码为准。完整源码可从上述版本链接取得；APK 的 `assets/licenses/` 附带 Apache-2.0、LGPL-3.0 与 GPL-3.0 文本。

其传递依赖包括 [FlatBuffers](https://github.com/google/flatbuffers)（Apache-2.0）和 [libcxx Prefab](https://github.com/RikkaW/libcxx-prefab)（发布元数据声明 Apache-2.0）。

## COUI

界面层使用 suqi8 的 [COUI 2.0.0](https://github.com/suqi8/coui)（Apache-2.0），使用 Maven Central 发布的原始 AAR，未修改库源码。APK 的 `assets/licenses/coui-APACHE-2.0.txt` 附带完整许可文本。

COUI 是 ColorOS 17 风格的 Compose Multiplatform 组件库，构建在 [Miuix](https://github.com/compose-miuix-ui/miuix)（同为 Apache-2.0）之上；两者均以 Apache-2.0 分发，许可文本相同。

## 应用图标

应用图标按参考图重绘：前景是 `res/mipmap-*/ic_launcher_foreground.png`（位图，五档密度），背景为纯色 `ic_launcher_background.xml`，主题单色层为矢量 `ic_launcher_monochrome.xml`。不包含任何第三方厂商的图标素材。

ColorOS 小窗（Free）是面向 ColorOS 的非官方独立实现，与魅族、Flyme、OPPO、ColorOS 及其关联方无关。

## 单色通知（状态栏图标）

「单色通知」不包含任何第三方厂商的图标素材：绝大多数图标都是运行时从该应用自己的图标或
通知自带的 `smallIcon` 里取图形（自适应图标的前景/单色层 → smallIcon → 区域生长去底板 →
照片式亮度映射），取不出来时使用程序绘制的气泡占位。仓库里没有任何预制图片素材。

少数「自动取图认不出来」的应用，由本项目作者在代码里按几何图形手绘，统一登记在
`hook/NotificationIconOverrides.kt` 的 `GLYPHS` 表里（聊天气泡、听筒、软件版本数字、
商店袋形、机器人脑袋等，坐标基于 24×24 网格）。这些只是通用几何形状，未从任何图标库
或厂商固件复制路径数据；以后新增的手绘字形同样登记在这张表里。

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