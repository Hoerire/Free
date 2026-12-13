package io.github.hoerire.free.hook

/** 结算失败后停止接管，后续事件由系统接收器处理，避免持续积压输入。 */
internal class InputEventCompletionGuard(private val onFailure: (Throwable) -> Unit) {
    @Volatile var disabled: Boolean = false
        private set

    fun tryFinish(finish: () -> Unit): Boolean {
        if (disabled) return false
        return try {
            finish()
            true
        } catch (error: RuntimeException) {
            disable(error)
        } catch (error: LinkageError) {
            disable(error)
        }
    }

    private fun disable(error: Throwable): Boolean {
        disabled = true
        onFailure(error)
        return false
    }
}
