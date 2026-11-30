# 结构说明

这份文件只说三件事：代码分几块、每块负责什么、判断写在哪儿。

## 进程

| 进程 | 安装器 | 负责 |
|---|---|---|
| system_server | SystemServerHookInstaller | 启动参数注入、窗口数量与准入、窗外关闭、收窗、扇形协调 |
| com.android.systemui | SystemUiHookInstaller | 底角触摸采集、通知点击转场 |
| com.android.launcher | LauncherHookInstaller | 桌面侧底角触摸、桌面页面状态上报 |
| com.coloros.smartsidebar:ui | SidebarHookInstaller | 「更多」面板、面板工具小窗 |

跨进程只有两条路：侧边栏走 Binder；配置走广播加远程 SharedPreferences。

## 代码分层

- `logic/`：纯 Kotlin，不碰反射，可以被单测直接调用（`LauncherIcon` 例外：它直接读 PackageManager 的组件状态）
- `platform/coloros/`：只负责"读状态"和"执行动作"，不做判断
- `hook/`：只挂钩子、转发参数，不写业务判断

判断分布在纯逻辑里：`FanLaunchPolicy`（扇形点应用之后做什么）、`ClosePolicy`（系统要收浮标时做什么）、
`AutoDockPolicy`（回桌面那一下该不该把这个应用收成浮标）、`StatusScrollFilter`（哪些应用的通知不滚）、
`PanelListPolicy`（面板列表隐藏与去重）。

## 扇形点应用之后做什么

协调器复用一次任务树快照，按当前形态选择系统入口：

- 前台全屏任务：调用 `switchFocusedTaskToZoom` 就地切为普通小窗。
- 可见普通小窗：调用系统 `switchState` 切为迷你窗。
- 迷你窗或隐藏浮动任务：优先通过系统 `switchState` 恢复普通小窗。
- 贴边浮标：调用 `startActivityByFloatInfo`，沿用系统的浮标展开流程。
- 无可恢复任务：由启动器按窗口状态策略选择前置、恢复或厂商小窗启动。

任务可能脱离当前任务树，因此浮标恢复还需查询浮标控制器；不能仅按可见性或任务 bounds 判断形态。

## 系统要收浮标时做什么

「自动收窗」打开时，凡是系统自己裁决要收成浮标的退出，都改成关闭，并在同一帧隐藏该任务的 surface。

不看这次退出由谁触发。扇形、更多面板、桌面、通知、应用内跳转都可能触发，逐个识别必然会漏。
用户手动拖到边缘走的是拖拽入口，不属于系统裁决，保持原样。

退出动作由系统执行。模块按设置替换退场策略，保留系统的退场动画和任务状态迁移。

## 回桌面时收成贴边浮标

`AutoDockHook` 观察 `setLastResumedActivityUncheckLocked`：新前台为桌面、上一个前台在名单内且任务为全屏时，才投递收窗操作。持锁钩子只读任务，窗口动作在主线程下一轮执行；切应用、锁屏和应用互跳不接管。

主路径由系统直接建立浮标：先 `addFloatHandle(info, 1, true)` 入列，再 `exitFlexibleTask(task, true, 16, 1)` 迁移任务，顺序不能颠倒。`launchBounds` 留空，让系统点开浮标时重算普通小窗尺寸。

直建失败才回退「全屏 → 小窗 → 浮标」。迁移失败时，任务仍可见则撤浮标并兜底，任务已隐藏则保留浮标入口。回桌面转场本身会设置动画标志，不能据此直接放弃转换。

## 几条硬规则

1. 模块不创建、不移动、不缩放窗口
2. 新增反射前先用 dex 反编译工具在真机 jar 里确认方法签名
3. hook 进程里的跨进程 SharedPreferences 监听不可靠，实时同步只靠广播，且发送端要 `setShareIdentityEnabled`
4. 每个分支都要有一条能搜到的日志码

## 改动顺序

下一步是把状态判断继续搬进 `logic/`，让它们在 JVM 单测里可直接验证。
