package io.github.hoerire.free.platform.coloros

/**
 * 面板会话的生命周期标志，由入口与各协作类共用。
 *
 * 关闭标志置位后，各协作类的回调、投递与宿主读取立即返回，不再改动已交给窗口释放的视图；
 * 加载标志记录宿主数据订阅是否已建立，关闭面板时据此决定是否解除订阅。
 *
 * 只在主线程读写，不做线程同步。
 */
internal class ColorOsAllAppsContentState {
    /** 面板是否已关闭。 */
    var closed: Boolean = false

    /** 宿主数据订阅是否已建立。 */
    var loading: Boolean = false
}
