【底角手势 × 输入冲突 交接（2026-12-11 夜）】

一、问题（均来自测试用户机型，本机不可复现）
1. 系统「隐藏手势指示条」开启 + 底角手势开启 → 触发范围内点击下层应用无效/要连点。
   关掉任意一个即恢复。
2. 激活扇形到一半（往回滑/快速上下斜滑）→ 弹出「更多」面板。

二、根因结论
A. 隐藏横条下的点击丢失
   ColorOS 17.5.4+ 把手势判定搬进 UAH
   （com.android.server.oplus.uah.util.OplusUAwareInputHelper$UahExInputEventReceiver）。
   横条隐藏时，底部区域的触摸由 UAH 先收下，判定不是手势后通过 injectAllEvent
   把点击重新投给应用；横条显示时走普通窗口分发，不经过这条链。
   我们的 UahInputSuppressor hook 了 onInputEvent：一旦接管就把事件用
   finishInputEvent(event, true) 结算并跳过原方法 → UAH 永远拿不到 DOWN/UP，
   injectAllEvent 不执行 → 应用永远收不到这次点击。
   旧实现「按下就接管」→ 该区域完全点不到；后来「位移≥6dp 接管」→ 点按抖动
   越界时偶发丢点击（表现为要点好几次）。

B. 「更多」面板
   能弹面板的只有两处：
   - 桌面上下滑 handleDesktopVSwipe（上滑≥24dp 再下滑≥24dp，700ms）；
   - 返回手势·下拉更多 PredictiveBackSwipeHook → requestMorePanel。
   本机合成手势复现日志顺序是
     SYSTEM_PREDICTIVE_BACK_PANEL_OPEN_Lfalse
     SYSTEM_MORE_PANEL_REQUESTED
   且没有 DESKTOP_SWIPE_PANEL_TRIGGER → 主要是返回手势那条。
   扇形从右上/右下角斜推，系统可能同时判成侧滑返回，模块把「下拉」解释成
   「下拉更多」，且它的门槛比扇形激活（内向 14dp）更早，所以「划到一半」最容易中。

三、统一逻辑（本次实现）
   状态机：
     Idle ──按下且落在热区──▶ Armed（只标记归属，不吞任何事件）
     Armed ──扇形激活 或 形状判定通过──▶ Claimed（才允许吞/抢）
     Claimed/Armed ──抬手──▶ Idle
   状态载体：gesture/CornerGestureRuntime.active（跨进程可见）。
   规则：
   1. 点按永不接管：UAH 在 DOWN 一律 chain.proceed()。
   2. UAH 接管时机只有两个：
      a) 形状判定：连续 3 帧内向单调递增 + 方向带（upward/inward ∈ [0.25, 3]）
         + 内向 ≥ 8dp；
      b) 扇形真的激活（CornerGestureRuntime.active）。
      两者都会置位 active，并吞掉该流余下事件。
   3. SystemGestureSuppressor（WMS 指针监听）：DOWN 放行，仅当
      CornerGestureRuntime.active 才吞后续 MOVE/UP。
   4. 桌面上下滑：按下落在热区 → 整条流不跟踪（区域隔离）；另有
      CornerGestureRuntime 门禁兜底。
   5. 返回手势：按下落在热区 → 整条流不 arm、不注入取消；扇形进行中也不参与。
   6. 扇形抢流（pilferPointers）仍只在引擎 Activate（内向 14dp）那一帧。

四、改动文件
- gesture/CornerGestureRuntime.kt（新）：active 运行时状态。
- hook/UahInputSuppressor.kt：DOWN 放行；形状判定 + active 两种接管；抬手清状态。
- hook/SystemGestureSuppressor.kt：只在 active 后吞事件；DOWN 一律放行。
- hook/PredictiveBackSwipeHook.kt：热区起手整条跳过；active 期间不参与。
- platform/coloros/ColorOsFreeformCoordinator.kt：
  · 桌面上下滑热区隔离 + active 门禁；
  · 维护 CornerGestureRuntime.active（Activate/instant activate 置位，UP/CANCEL、
    cancelActiveGesture、resetActiveGestureState 清位）。
- 之前同日改动：扇形「完全展开才允许启动应用」、抢流改为引擎 Activate 触发、
  隐藏图标补位随宿主重排、软件更新「17」字形、滚动通知图标样式。

五、验证状态
- 本机：无法复现用户的两个问题（机型差异），只能验证不回归。
- 用户机型：待测（需要重启系统框架，UAH 在 system_server）。
- 日志判据（新版）：
  · 正常点按：不应出现 UAH_CLAIM_*；
  · 真手势：UAH_CLAIM_SHAPE_at..PX（约 8dp）或 UAH_CLAIM_ACTIVE_*；
  · 扇形进行中：SYSTEM_PILFER_AT_* 应在 60px 以上；
  · 不应出现 SYSTEM_MORE_PANEL_REQUESTED / DESKTOP_SWIPE_PANEL_TRIGGER。

六、构建 / 装机
- 构建：UB_CMD='/root/build-now.sh' UB_CWD=/root unshare -m /system/bin/sh /data/local/dsh-chroot/.ub-enter.sh
- 签名：tools/apksigner.jar，keystore=free-release.keystore，alias=free，密码在 signing.properties
- 本机装：cp 到 /data/local/tmp 后 pm install -r -d
- 生效范围：UAH/协调器在 system_server → 必须重启系统框架；SystemUI 侧改动重启 SystemUI 即可。

七、风险 / 回退
- 形状判定若在噪点更大的机型上仍误判，可把 SHAPE_MONOTONIC_SAMPLES 提到 4，
  或 SHAPE_INWARD_DP 提到 10。
- 若 UAH 绑死导致系统原厂底部手势先启动（回桌面），说明需要更早接管，
  此时只调形状判定，不要退回「按下就吞」。
- 回退方式：把 UahInputSuppressor 的 DOWN 分支恢复为 chain.proceed() 且删除
  claim 调用即可；其余几处 gate 可独立保留。

八、待办
- 用户机型验证后反馈日志。
- 气泡通知在小窗内「下滑关不掉」尚未处理（待确认：小窗内点气泡能否打开通知）。
