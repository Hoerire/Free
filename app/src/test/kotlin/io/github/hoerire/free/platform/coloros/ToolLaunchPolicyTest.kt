package io.github.hoerire.free.platform.coloros

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.platform.coloros.sidebar.ToolLaunchPolicy

class ToolLaunchPolicyTest {
    private fun facts(
        kind: ToolLaunchPolicy.Kind,
        action: String? = null,
        target: String? = null,
        componentPackage: String? = null,
        componentClass: String? = null,
        triggered: Boolean = false,
        packageName: Boolean = false,
        fromPackage: Boolean = false,
        extraFromPackage: Boolean = false,
    ) = ToolLaunchPolicy.Facts(
        kind = kind,
        action = action,
        targetPackage = target,
        componentPackage = componentPackage,
        componentClass = componentClass,
        hasTriggeredApp = triggered,
        hasPackageName = packageName,
        hasFromPackage = fromPackage,
        hasExtraFromPackage = extraFromPackage,
    )

    @Test
    fun `统一抓取接受任意未知工具目标并排除自引用与中继自身`() {
        // 不依赖 alias 白名单：未来新增的任意包名/action 都应被接管。
        assertTrue(
            ToolLaunchPolicy.shouldCapture(
                facts(
                    ToolLaunchPolicy.Kind.FOREGROUND_SERVICE,
                    action = "com.example.future.service.START",
                    target = "com.example.future",
                ),
            ),
        )
        // 只有 action 的隐式 Intent（如微信扫一扫）也允许交给系统解析。
        assertTrue(
            ToolLaunchPolicy.shouldCapture(
                facts(
                    ToolLaunchPolicy.Kind.ACTIVITY,
                    action = "com.tencent.mm.action.BIZSHORTCUT",
                ),
            ),
        )
        // 自引用 / 中继自身 / 空 Intent 必须安全回退原厂路径。
        assertFalse(
            ToolLaunchPolicy.shouldCapture(
                facts(
                    ToolLaunchPolicy.Kind.FOREGROUND_SERVICE,
                    action = "com.example.START",
                    target = ToolLaunchPolicy.SIDEBAR_PACKAGE,
                ),
            ),
        )
        assertFalse(
            ToolLaunchPolicy.shouldCapture(
                facts(
                    ToolLaunchPolicy.Kind.ACTIVITY,
                    action = ToolLaunchPolicy.COLD_START_ACTION,
                    target = "com.example.app",
                ),
            ),
        )
        assertFalse(ToolLaunchPolicy.shouldCapture(facts(ToolLaunchPolicy.Kind.SERVICE)))
    }

    @Test
    fun `colordirectservice 服务统一补 skip_gesture_check 与来源，但不覆盖工具自带来源`() {
        val noSource =
            facts(
                ToolLaunchPolicy.Kind.FOREGROUND_SERVICE,
                action = ToolLaunchPolicy.ACTION_SIDEBAR_SERVICE,
                target = ToolLaunchPolicy.DIRECT_SERVICE_PACKAGE,
            )
        val patch = ToolLaunchPolicy.coldPatch(noSource)
        assertEquals(true, patch[ToolLaunchPolicy.EXTRA_SKIP_GESTURE_CHECK])
        assertEquals(0, patch[ToolLaunchPolicy.EXTRA_START_UP_TYPE])
        assertEquals(
            ToolLaunchPolicy.SIDEBAR_PACKAGE,
            patch[ToolLaunchPolicy.EXTRA_TRIGGERED_APP],
        )
        assertEquals(ToolLaunchPolicy.SIDEBAR_PACKAGE, patch[ToolLaunchPolicy.EXTRA_FROM_PACKAGE])
        assertEquals(
            ToolLaunchPolicy.SIDEBAR_PACKAGE,
            patch[ToolLaunchPolicy.EXTRA_EXTRA_FROM_PACKAGE],
        )

        val withFromPackage =
            facts(
                ToolLaunchPolicy.Kind.FOREGROUND_SERVICE,
                action = ToolLaunchPolicy.ACTION_INVOKE_ENTRANCE,
                target = ToolLaunchPolicy.DIRECT_SERVICE_PACKAGE,
                fromPackage = true,
            )
        val patchExisting = ToolLaunchPolicy.coldPatch(withFromPackage)
        assertEquals(true, patchExisting[ToolLaunchPolicy.EXTRA_SKIP_GESTURE_CHECK])
        assertEquals(0, patchExisting[ToolLaunchPolicy.EXTRA_START_UP_TYPE])
        assertFalse(patchExisting.containsKey(ToolLaunchPolicy.EXTRA_TRIGGERED_APP))
        assertFalse(patchExisting.containsKey(ToolLaunchPolicy.EXTRA_FROM_PACKAGE))
        assertFalse(patchExisting.containsKey(ToolLaunchPolicy.EXTRA_EXTRA_FROM_PACKAGE))
    }

    @Test
    fun `组件类不对或不是服务时不能按 colordirectservice 契约补丁`() {
        val wrongClass =
            facts(
                ToolLaunchPolicy.Kind.FOREGROUND_SERVICE,
                action = ToolLaunchPolicy.ACTION_SIDEBAR_SERVICE,
                target = ToolLaunchPolicy.DIRECT_SERVICE_PACKAGE,
                componentPackage = ToolLaunchPolicy.DIRECT_SERVICE_PACKAGE,
                componentClass = "com.coloros.colordirectservice.OtherService",
            )
        assertFalse(ToolLaunchPolicy.isDirectServiceTarget(wrongClass))
        assertFalse(
            ToolLaunchPolicy.coldPatch(wrongClass)
                .containsKey(ToolLaunchPolicy.EXTRA_SKIP_GESTURE_CHECK),
        )

        val activity =
            facts(
                ToolLaunchPolicy.Kind.ACTIVITY,
                action = ToolLaunchPolicy.ACTION_SIDEBAR_SERVICE,
                target = ToolLaunchPolicy.DIRECT_SERVICE_PACKAGE,
                componentPackage = ToolLaunchPolicy.DIRECT_SERVICE_PACKAGE,
                componentClass = ToolLaunchPolicy.DIRECT_SERVICE_CLASS,
            )
        assertFalse(ToolLaunchPolicy.isDirectServiceTarget(activity))

        val correctComponent =
            facts(
                ToolLaunchPolicy.Kind.FOREGROUND_SERVICE,
                action = ToolLaunchPolicy.ACTION_INVOKE_ENTRANCE,
                componentPackage = ToolLaunchPolicy.DIRECT_SERVICE_PACKAGE,
                componentClass = ToolLaunchPolicy.DIRECT_SERVICE_CLASS,
            )
        assertTrue(ToolLaunchPolicy.isDirectServiceTarget(correctComponent))
    }

    @Test
    fun `未知服务与 Activity 工具原样转发，只补来源字段`() {
        // 类似 Omoji / 音乐面板 / 录音转文字等其它 OEM 服务：不注入识屏专用参数。
        val unknownService =
            facts(
                ToolLaunchPolicy.Kind.FOREGROUND_SERVICE,
                action = "com.oplus.omoji.panel",
                target = "com.oplus.omoji",
            )
        val servicePatch = ToolLaunchPolicy.coldPatch(unknownService)
        assertFalse(servicePatch.containsKey(ToolLaunchPolicy.EXTRA_SKIP_GESTURE_CHECK))
        assertFalse(servicePatch.containsKey(ToolLaunchPolicy.EXTRA_START_UP_TYPE))
        assertEquals(ToolLaunchPolicy.SIDEBAR_PACKAGE, servicePatch[ToolLaunchPolicy.EXTRA_FROM_PACKAGE])
        assertEquals(
            ToolLaunchPolicy.SIDEBAR_PACKAGE,
            servicePatch[ToolLaunchPolicy.EXTRA_EXTRA_FROM_PACKAGE],
        )

        // 类似支付宝扫一扫 / 微信扫一扫的 Activity：来源齐全时不加任何额外参数。
        val activity =
            facts(
                ToolLaunchPolicy.Kind.ACTIVITY,
                action = "com.tencent.mm.action.BIZSHORTCUT",
                target = "com.tencent.mm",
                fromPackage = true,
            )
        assertTrue(ToolLaunchPolicy.coldPatch(activity).isEmpty())
        assertTrue(ToolLaunchPolicy.requiresNewTask(activity.kind))
        assertFalse(ToolLaunchPolicy.requiresNewTask(ToolLaunchPolicy.Kind.FOREGROUND_SERVICE))
    }

    @Test
    fun `翻译服务走 SystemUI 中继，其余默认 system_server`() {
        val translation =
            facts(
                ToolLaunchPolicy.Kind.FOREGROUND_SERVICE,
                action = ToolLaunchPolicy.ACTION_GLOBAL_TRANSLATION,
                target = "com.coloros.translate",
            )
        assertEquals(
            ToolLaunchPolicy.Route.SYSTEM_UI_TRANSLATION,
            ToolLaunchPolicy.route(translation),
        )
        // 同名 action 的 Activity 路径不是 ScreenTranslationService，仍按普通 Activity 处理。
        val translationActivity =
            facts(
                ToolLaunchPolicy.Kind.ACTIVITY,
                action = ToolLaunchPolicy.ACTION_GLOBAL_TRANSLATION,
                target = "com.coloros.translate",
            )
        assertEquals(
            ToolLaunchPolicy.Route.SYSTEM_SERVER,
            ToolLaunchPolicy.route(translationActivity),
        )
        assertEquals(
            ToolLaunchPolicy.Route.SYSTEM_SERVER,
            ToolLaunchPolicy.route(
                facts(
                    ToolLaunchPolicy.Kind.FOREGROUND_SERVICE,
                    action = "com.oplus.intent.action.ACTION_MSS_PANEL",
                    target = "com.oplus.smartmediacontroller",
                ),
            ),
        )
    }

    @Test
    fun `正常启动失败后才走统一冷启动常量入口`() {
        // 正常路径成功：不触发兜底，避免多余干扰。
        assertNull(ToolLaunchPolicy.coldStartPlan(true, "com.tencent.mm"))
        // 正常路径失败：统一使用同一个 COLD_START_ACTION，并交给 SystemUI 兜底。
        val plan = ToolLaunchPolicy.coldStartPlan(false, "com.tencent.mm")
        assertTrue(plan != null)
        assertEquals(ToolLaunchPolicy.COLD_START_ACTION, plan!!.action)
        assertEquals(ToolLaunchPolicy.ROUTE_SYSTEM_UI, plan.route)
        assertTrue(plan.launchAppIfIntentFails)
        // 没有目标包时只重试原 Intent，不尝试拉起未知应用。
        assertFalse(ToolLaunchPolicy.coldStartPlan(false, null)!!.launchAppIfIntentFails)
        assertFalse(ToolLaunchPolicy.coldStartPlan(false, " ")!!.launchAppIfIntentFails)
        // 不能把侧边栏/模块自身当工具应用兜底拉起。
        assertFalse(
            ToolLaunchPolicy.coldStartPlan(false, ToolLaunchPolicy.SIDEBAR_PACKAGE)!!
                .launchAppIfIntentFails,
        )
        assertFalse(
            ToolLaunchPolicy.coldStartPlan(false, ToolLaunchPolicy.MODULE_PACKAGE)!!
                .launchAppIfIntentFails,
        )
    }

    @Test
    fun `启动 token 与中继发送方校验`() {
        assertTrue(ToolLaunchPolicy.isTrustedToken("secret", "secret"))
        assertFalse(ToolLaunchPolicy.isTrustedToken("other", "secret"))
        assertFalse(ToolLaunchPolicy.isTrustedToken(null, "secret"))
        assertFalse(ToolLaunchPolicy.isTrustedToken("", ""))
        assertFalse(ToolLaunchPolicy.isTrustedToken("secret", null))

        assertTrue(
            ToolLaunchPolicy.isTrustedSidebarRelaySender(
                1000,
                sidebarUid = 10214,
                moduleUid = 10300,
            ),
        )
        assertTrue(ToolLaunchPolicy.isTrustedSidebarRelaySender(10214, 10214, 10300))
        assertTrue(ToolLaunchPolicy.isTrustedSidebarRelaySender(10300, 10214, 10300))
        assertFalse(ToolLaunchPolicy.isTrustedSidebarRelaySender(10400, 10214, 10300))
        assertFalse(ToolLaunchPolicy.isTrustedSidebarRelaySender(-1, 10214, 10300))

        assertTrue(ToolLaunchPolicy.isTrustedSystemUiRelaySender(1000, 10300))
        assertTrue(ToolLaunchPolicy.isTrustedSystemUiRelaySender(10300, 10300))
        assertFalse(ToolLaunchPolicy.isTrustedSystemUiRelaySender(10214, 10300))
        assertTrue(ToolLaunchPolicy.isTrustedSystemUiRelaySender(1000, null))

        ToolLaunchPolicy.Kind.entries.forEach { kind ->
            assertEquals(kind, ToolLaunchPolicy.Kind.parse(kind.wire))
        }
        assertNull(ToolLaunchPolicy.Kind.parse("unknown"))
        assertNull(ToolLaunchPolicy.Kind.parse(null))
    }
}
