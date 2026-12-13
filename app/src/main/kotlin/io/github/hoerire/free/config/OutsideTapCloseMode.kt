package io.github.hoerire.free.config

/**
 * 窗外短点击关闭协议。
 *
 * [storedValue] 属于已发布的配置格式：数值本身是对外含义，不得改作他用，
 * 新增档位只能往后追加。
 */
internal enum class OutsideTapCloseMode(val storedValue: Int) {
    Disabled(0),
    SingleTap(1),
    DoubleTap(2),

    /**
     * 底部关闭：只认"点小窗底部横条"。
     *
     * 与单击/双击三选一。这一档**不做防穿透**：触摸区保持窗口原样，
     * 窗外点击照常落到下层应用，模块只处理横条上的那一下。
     */
    BottomTap(3),
    ;

    companion object {
        /** 取值不再线性扫描：存储值唯一，映射延迟建一次。 */
        private val byStoredValue by lazy { OutsideTapCloseMode.entries.associateBy { it.storedValue } }

        fun fromStoredValue(value: Int): OutsideTapCloseMode = byStoredValue[value] ?: Disabled
    }
}
