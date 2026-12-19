package io.github.hoerire.free.logic

/**
 * 侧边栏目录涉及的用户编号换算：进程 uid 与用户 id 互转、分身用户 id 的有效范围。
 *
 * 换算只做整数运算，不依赖 android.*；UserHandle 一类的系统类由调用方按换算结果使用。
 */
internal object SidebarToolUserIds {
    /** 每个用户占用的 uid 段长度，uid 除以它得到用户 id。 */
    const val USER_OFFSET = 100_000

    /** 分身用户 id 的上限（含）；0 是主用户，不在分身范围内。 */
    const val MAX_USER_ID = 21_474

    /** 读取目录的进程所属用户：进程 uid 除以每个用户的 uid 段长度。 */
    fun userIdOfUid(uid: Int): Int = uid / USER_OFFSET

    /** 用户 id 所在 uid 段的起点；UserHandle.getUserHandleForUid 以它定位用户。 */
    fun uidOfUserId(userId: Int): Int = userId * USER_OFFSET

    /** 用户 id 能否作为分身目标：落在 1 到 [MAX_USER_ID] 之间（含两端）。 */
    fun isCloneUserId(userId: Int): Boolean = userId in 1..MAX_USER_ID
}
