package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionTriggerRules

/**
 * 即时建议各场景触发与撤回条件的单测。
 *
 * 宿主读取以计数的 lambda 代替：既验证结论，也验证按需读取（前置条件不满足时不读取其后的宿主状态）。
 */
class ImmediateSuggestionTriggerRulesTest {
    // ---- 打开手电 ----

    @Test
    fun torchDisabledSkipsTorchStateAndForeground() {
        var torchReads = 0
        var foregroundReads = 0
        val allowed =
            ImmediateSuggestionTriggerRules.torchSuggestionAllowed(
                isEnabled = { false },
                torchActive = { torchReads++; true },
                foregroundPackage = { foregroundReads++; "com.android.camera" },
            )
        assertFalse(allowed)
        assertEquals(0, torchReads)
        assertEquals(0, foregroundReads)
    }

    @Test
    fun torchOffSkipsForegroundRead() {
        var foregroundReads = 0
        val allowed =
            ImmediateSuggestionTriggerRules.torchSuggestionAllowed(
                isEnabled = { true },
                torchActive = { false },
                foregroundPackage = { foregroundReads++; null },
            )
        assertFalse(allowed)
        assertEquals(0, foregroundReads)
    }

    @Test
    fun torchOnIsBlockedOnlyInCameraForeground() {
        assertFalse(torchAllowed(enabled = true, torchActive = true, foreground = "com.android.camera"))
        assertFalse(torchAllowed(enabled = true, torchActive = true, foreground = "Com.Oplus.Camera"))
        assertTrue(torchAllowed(enabled = true, torchActive = true, foreground = "com.example.reader"))
        assertTrue(torchAllowed(enabled = true, torchActive = true, foreground = null))
    }

    @Test
    fun cameraPackageMatchIgnoresCase() {
        assertTrue(ImmediateSuggestionTriggerRules.isCameraForeground("com.oplus.CAMERA"))
        assertFalse(ImmediateSuggestionTriggerRules.isCameraForeground("com.example.cam"))
        assertFalse(ImmediateSuggestionTriggerRules.isCameraForeground(null))
    }

    private fun torchAllowed(enabled: Boolean, torchActive: Boolean, foreground: String?): Boolean =
        ImmediateSuggestionTriggerRules.torchSuggestionAllowed(
            isEnabled = { enabled },
            torchActive = { torchActive },
            foregroundPackage = { foreground },
        )

    // ---- 耳机音乐 ----

    @Test
    fun musicDisabledSkipsAudioReads() {
        var audioReads = 0
        val allowed =
            ImmediateSuggestionTriggerRules.musicSuggestionAllowed(
                isEnabled = { false },
                hasAudioService = true,
                isMusicActive = { audioReads++; false },
                headsetConnected = { audioReads++; true },
            )
        assertFalse(allowed)
        assertEquals(0, audioReads)
    }

    @Test
    fun musicWithoutAudioServiceSkipsAudioReads() {
        var audioReads = 0
        val allowed =
            ImmediateSuggestionTriggerRules.musicSuggestionAllowed(
                isEnabled = { true },
                hasAudioService = false,
                isMusicActive = { audioReads++; false },
                headsetConnected = { audioReads++; true },
            )
        assertFalse(allowed)
        assertEquals(0, audioReads)
    }

    @Test
    fun musicPlayingSkipsHeadsetRead() {
        var headsetReads = 0
        val allowed =
            ImmediateSuggestionTriggerRules.musicSuggestionAllowed(
                isEnabled = { true },
                hasAudioService = true,
                isMusicActive = { true },
                headsetConnected = { headsetReads++; true },
            )
        assertFalse(allowed)
        assertEquals(0, headsetReads)
    }

    @Test
    fun musicNeedsIdlePlaybackAndConnectedHeadset() {
        assertFalse(musicAllowed(isMusicActive = false, headsetConnected = false))
        assertFalse(musicAllowed(isMusicActive = true, headsetConnected = false))
        assertTrue(musicAllowed(isMusicActive = false, headsetConnected = true))
    }

    @Test
    fun headsetTypeSetDecidesHeadsetPresence() {
        val headsetTypes = setOf(3, 4, 8)
        assertTrue(ImmediateSuggestionTriggerRules.containsHeadsetType(listOf(1, 8), headsetTypes))
        assertFalse(ImmediateSuggestionTriggerRules.containsHeadsetType(listOf(1, 2), headsetTypes))
        assertFalse(ImmediateSuggestionTriggerRules.containsHeadsetType(emptyList(), headsetTypes))
    }

    @Test
    fun musicSuggestionRevokedOnlyWithoutHeadset() {
        assertTrue(ImmediateSuggestionTriggerRules.musicSuggestionRevoked(headsetConnected = false))
        assertFalse(ImmediateSuggestionTriggerRules.musicSuggestionRevoked(headsetConnected = true))
    }

    private fun musicAllowed(isMusicActive: Boolean, headsetConnected: Boolean): Boolean =
        ImmediateSuggestionTriggerRules.musicSuggestionAllowed(
            isEnabled = { true },
            hasAudioService = true,
            isMusicActive = { isMusicActive },
            headsetConnected = { headsetConnected },
        )

    // ---- 应用安装 ----

    @Test
    fun installDisabledIsNeverAllowed() {
        var enabledReads = 0
        val allowed =
            ImmediateSuggestionTriggerRules.installedAppSuggestionAllowed(
                isEnabled = { enabledReads++; false },
                packageName = "com.example.new",
                foregroundAtReceive = "com.other",
            )
        assertFalse(allowed)
        assertEquals(1, enabledReads)
    }

    @Test
    fun installOfAppAlreadyInForegroundIsBlocked() {
        assertFalse(installAllowed(packageName = "com.example.new", foregroundAtReceive = "com.example.new"))
    }

    @Test
    fun installOfBackgroundAppIsAllowed() {
        assertTrue(installAllowed(packageName = "com.example.new", foregroundAtReceive = "com.other"))
        assertTrue(installAllowed(packageName = "com.example.new", foregroundAtReceive = null))
    }

    private fun installAllowed(packageName: String, foregroundAtReceive: String?): Boolean =
        ImmediateSuggestionTriggerRules.installedAppSuggestionAllowed(
            isEnabled = { true },
            packageName = packageName,
            foregroundAtReceive = foregroundAtReceive,
        )

    // ---- 文件保存 ----

    @Test
    fun savedFilePathRequiresSharedOrPrivateStorage() {
        assertFalse(ImmediateSuggestionTriggerRules.savedFilePathAccepted(""))
        assertTrue(ImmediateSuggestionTriggerRules.savedFilePathAccepted("/storage/emulated/0/Download/a.pdf"))
        assertTrue(ImmediateSuggestionTriggerRules.savedFilePathAccepted("/data/user/0/com.example/f.bin"))
        assertFalse(ImmediateSuggestionTriggerRules.savedFilePathAccepted("/data/data/com.example/f.bin"))
        assertFalse(ImmediateSuggestionTriggerRules.savedFilePathAccepted("storage/emulated/0/a.pdf"))
    }

    // ---- 复制内容 ----

    @Test
    fun clipboardTextRejectedBeforePayloadCheck() {
        var payloadReads = 0
        val payload = { text: String -> payloadReads++; false }
        assertFalse(ImmediateSuggestionTriggerRules.clipboardTextAccepted("", null, payload))
        assertFalse(ImmediateSuggestionTriggerRules.clipboardTextAccepted("a".repeat(4097), null, payload))
        assertFalse(ImmediateSuggestionTriggerRules.clipboardTextAccepted("same", "same", payload))
        assertEquals(0, payloadReads)
    }

    @Test
    fun clipboardFilePayloadIsRejected() {
        var payloadReads = 0
        val payload = { text: String -> payloadReads++; true }
        assertFalse(ImmediateSuggestionTriggerRules.clipboardTextAccepted("/storage/emulated/0/a.pdf", null, payload))
        assertEquals(1, payloadReads)
    }

    @Test
    fun clipboardPlainTextIsAccepted() {
        val payload = { text: String -> false }
        assertTrue(ImmediateSuggestionTriggerRules.clipboardTextAccepted("13800138000", "13900139000", payload))
        assertTrue(ImmediateSuggestionTriggerRules.clipboardTextAccepted("a".repeat(4096), null, payload))
        assertTrue(ImmediateSuggestionTriggerRules.clipboardTextAccepted("same", null, payload))
    }

    @Test
    fun emptySuggestionIdMeansMainClipboardEntry() {
        assertEquals("clipboard", ImmediateSuggestionTriggerRules.suggestionId(""))
        assertEquals("clipboard:link", ImmediateSuggestionTriggerRules.suggestionId("clipboard:link"))
    }

    @Test
    fun mainClipboardEntryYieldsToNativeSuggestion() {
        var availabilityReads = 0
        val available = { availabilityReads++; true }
        val unavailable = { availabilityReads++; false }
        assertTrue(ImmediateSuggestionTriggerRules.yieldsToNativeClipboard("clipboard", available))
        assertFalse(ImmediateSuggestionTriggerRules.yieldsToNativeClipboard("clipboard", unavailable))
        assertEquals(2, availabilityReads)
    }

    @Test
    fun secondaryClipboardEntryNeverYields() {
        var availabilityReads = 0
        val allowed =
            ImmediateSuggestionTriggerRules.yieldsToNativeClipboard("clipboard:link") {
                availabilityReads++
                true
            }
        assertFalse(allowed)
        assertEquals(0, availabilityReads)
    }

    // ---- 用户划掉 ----

    @Test
    fun onlyKeepAwakeReleasesCooldownOnUserDismiss() {
        assertTrue(ImmediateSuggestionTriggerRules.releasesCooldownOnUserDismiss("keep_awake"))
        for (id in listOf("flashlight", "music", "app_install", "clipboard", "clipboard:link", "file_save")) {
            assertFalse(id, ImmediateSuggestionTriggerRules.releasesCooldownOnUserDismiss(id))
        }
    }
}
