package io.github.hoerire.free.bubble

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.logic.BubbleSettingsRules

/**
 * 设置与免打扰变化后的同步：设置快照变更、游戏模式开关变更。
 *
 * 设置实时生效：快照一变就重新计算哪些条目应保留，并把不再符合设置的气泡与内容卡收回；
 * 进入游戏模式时收回屏幕上已有的气泡，退出游戏后新通知照常出气泡。
 *
 * @param context 被注入进程（SystemUI）的上下文，用于注册游戏模式观察者。
 * @param handler 主线程 Handler；游戏模式观察者与延迟任务都经它投递。
 * @param access 协调器提供的共享状态与动作入口。
 */
internal class BubbleCoordinatorSettingsSync(
    private val context: Context,
    private val handler: Handler,
    private val access: BubbleCoordinatorAccess,
) {
    /** 游戏模式开关变化时清掉环境缓存的判定，并在开启「游戏」免打扰时收回气泡。 */
    private val gameModeObserver =
        object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                handler.post {
                    access.environment.invalidateGameCache()
                    if (!access.currentSettings.skipGame) return@post
                    if (access.environment.isGameMode()) {
                        access.dismissAll(keepCalls = true)
                        access.statusTicker?.removeAll()
                        access.log("BUBBLE_DISMISSED_GAME_MODE", null)
                    }
                }
            }
        }

    /** 注册游戏模式开关的观察者。 */
    fun registerGameModeObserver() {
        runCatching {
            context.contentResolver.registerContentObserver(
                BubbleEnvironmentGate.gameModeUri(context),
                false,
                gameModeObserver,
            )
        }.onFailure { access.log("BUBBLE_GAME_OBSERVER_FAILED", it) }
    }

    /**
     * 设置快照变更后的同步。
     *
     * 队列按条目类型剪枝：通话只认「来电通知」接管，即时建议只认建议总开关与对应类型开关，
     * 普通通知才受「应用范围」名单约束（[BubbleSettings.accepts] 已含气泡通知总闸）。
     */
    fun applySettings(next: ModuleSettingsSnapshot) {
        val updated = BubbleSettings.from(next)
        val previous = access.replaceSettings(updated)
        if (updated.active != previous.active) {
            access.log(if (updated.active) "BUBBLE_FEATURE_ON" else "BUBBLE_FEATURE_OFF", null)
        }
        access.statusTicker?.applySettings(updated)
        access.windows.preview?.setScrollSpeed(updated.statusScrollSpeed)
        // 保持常亮建议的轮询跟随开关：关闭后立即停止，并释放已经取得的常亮。
        access.suggestionController?.onSettingsChanged()
        val queue = access.queue
        queue.prune { item ->
            BubbleSettingsRules.keepsAfterSettingsChange(
                isCall = item.isCall,
                suggestionType = item.suggestionId?.substringBefore(":"),
                takeoverApplies = updated.takeoverFullscreen,
                suggestionsActive = updated.suggestionsActive,
                suggestionEnabled = { type -> updated.isSuggestionEnabled(type) },
                bubbleAccepts = { updated.accepts(item.identity) },
            )
        }
        if (!updated.active && queue.head == null) {
            // 队列已空但窗口可能仍在（例如刚切换开关时），一并收回，避免留下孤儿气泡。
            if (previous.active || access.windows.bubble != null) access.dismissAll(keepCalls = false)
            return
        }
        if (access.retireShownHeadIfReplaced()) return
        access.refreshShownHeadForSettings(previous, updated)
    }
}
