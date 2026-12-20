package io.github.hoerire.free.config

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

// ==== 来源：config/ModulePreferencesCodecTest.kt ====
/** 名单编解码的边界：空输入、非法条目、重复项、条数上限、固定输出顺序与往返一致。 */
class ModulePreferencesCodecTest {
    @Test
    fun nullAndBlankInputDecodeToEmptyAndEmptyInputEncodesToEmptyString() {
        assertEquals(emptyList<String>(), ModulePreferences.decodePackages(null))
        assertEquals(emptyList<String>(), ModulePreferences.decodePackages(" \n\n"))
        assertEquals(emptyList<String>(), ModulePreferences.decodeBubbleKeys(null))
        assertEquals(emptyList<String>(), ModulePreferences.decodeStatusIcons(null))
        assertEquals(
            emptyMap<ZoomScenario, List<String>>(),
            ModulePreferences.decodeZoomSceneExcluded(null),
        )
        assertEquals("", ModulePreferences.encodePackages(emptyList()))
        assertEquals("", ModulePreferences.encodeBubbleKeys(emptyList()))
        assertEquals("", ModulePreferences.encodeStatusIcons(emptyList()))
        assertEquals("", ModulePreferences.encodeZoomSceneExcluded(emptyMap()))
    }

    @Test
    fun packageListsKeepWellFormedNamesOnceInFirstSeenOrder() {
        val raw =
            " com.example.b \n" +
                "not-a-package\n" +
                "com\n" +
                "com.example.a\n" +
                "Com.Example_1\n" +
                "1com.example\n" +
                "com.1example\n" +
                "com..example\n" +
                "com.example.b"

        assertEquals(
            listOf("com.example.b", "com.example.a", "Com.Example_1"),
            ModulePreferences.decodePackages(raw),
        )
    }

    @Test
    fun packageListsRoundTrip() {
        val packages = listOf("com.example.a", "com.example.b", "org.example.c")

        assertEquals(
            packages,
            ModulePreferences.decodePackages(ModulePreferences.encodePackages(packages)),
        )
        assertEquals(
            "com.example.a\ncom.example.b",
            ModulePreferences.encodePackages(
                listOf("com.example.a", "bad", "com.example.b", "com.example.a"),
            ),
        )
    }

    @Test
    fun packageListsStopAtTwoHundredEntries() {
        val packages = (1..250).map { "com.example.app$it" }
        val encoded = ModulePreferences.encodePackages(packages)
        val decoded = ModulePreferences.decodePackages(packages.joinToString("\n"))

        assertEquals(200, decoded.size)
        assertEquals("com.example.app1", decoded.first())
        assertEquals("com.example.app200", decoded.last())
        assertEquals(decoded, ModulePreferences.decodePackages(encoded))
    }

    @Test
    fun bubbleKeysDistinguishMainAppFromClone() {
        val raw =
            "com.example.chat\n" +
                "com.example.chat#999\n" +
                "com.example.chat#999999\n" +
                "com.example.chat#0\n" +
                "com.example.chat#1000000\n" +
                "plain\n" +
                "com.example.chat\n"

        assertEquals(
            listOf("com.example.chat", "com.example.chat#999", "com.example.chat#999999"),
            ModulePreferences.decodeBubbleKeys(raw),
        )
    }

    @Test
    fun bubbleKeysRoundTripAndStopAtTwoHundredEntries() {
        val keys = (1..250).map { "com.example.app$it" } + "com.example.app1#999"
        val encoded = ModulePreferences.encodeBubbleKeys(keys)

        assertEquals(
            "com.example.app1#999",
            ModulePreferences.encodeBubbleKeys(listOf("com.example.app1#999")),
        )
        assertEquals(200, ModulePreferences.decodeBubbleKeys(encoded).size)
        assertEquals(keys.take(200), ModulePreferences.decodeBubbleKeys(encoded))
    }

    @Test
    fun statusIconsDropUnknownKeysAndDuplicates() {
        val signal = StatusIconOption.Signal.key
        val battery = StatusIconOption.Battery.key

        assertEquals(
            listOf(signal, battery),
            ModulePreferences.decodeStatusIcons(" $signal , $battery , unknown, $signal ,"),
        )
        assertEquals(
            "$battery,$signal",
            ModulePreferences.encodeStatusIcons(listOf(" $battery ", "unknown", battery, signal)),
        )
    }

    @Test
    fun zoomSceneExcludedEncodesInFixedScenarioOrder() {
        val excluded =
            mapOf(
                ZoomScenario.Clipboard to listOf("com.example.c"),
                ZoomScenario.Notice to listOf("com.example.a", "com.example.a"),
            )

        assertEquals(
            "notice:com.example.a\nclipboard:com.example.c",
            ModulePreferences.encodeZoomSceneExcluded(excluded),
        )
    }

    @Test
    fun zoomSceneExcludedDropsBrokenLinesAndCapsEachScenario() {
        val broken =
            ":com.example.a\n" +
                "notice\n" +
                "notice:\n" +
                "notice:com.example.a:b\n" +
                "\n" +
                "control_center:com.example.b"

        assertEquals(
            mapOf(ZoomScenario.ControlCenter to listOf("com.example.b")),
            ModulePreferences.decodeZoomSceneExcluded(broken),
        )

        val capped =
            (1..250).map { "notice:com.example.app$it" }.joinToString("\n") +
                "\nheads_up:com.example.keep"
        val decoded = ModulePreferences.decodeZoomSceneExcluded(capped)
        assertEquals(200, decoded.getValue(ZoomScenario.Notice).size)
        assertEquals("com.example.app200", decoded.getValue(ZoomScenario.Notice).last())
        assertEquals(listOf("com.example.keep"), decoded.getValue(ZoomScenario.HeadsUp))
    }
}

// ==== 来源：config/ModulePreferencesNumbersTest.kt ====
/**
 * 收口与换算的边界：区间内原样返回，区间外夹到端点，极值不溢出，默认值落在区间内。
 *
 * 上下限写成字面量而不引用常量：收口区间一旦收窄，已保存的设置读出时就会被改写，
 * 因此区间值被改动时用例必须失败。
 */
class ModulePreferencesNumbersTest {
    private class Range(
        val name: String,
        val coerce: (Int) -> Int,
        val min: Int,
        val max: Int,
        val default: Int,
    )

    private val ranges =
        listOf(
            Range(
                "coercePredictiveBackSwipeDistanceDp",
                ModulePreferences::coercePredictiveBackSwipeDistanceDp,
                16, 200, ModulePreferences.DEFAULT_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
            ),
            Range(
                "coerceFloatHandleWhiteBarAlpha", ModulePreferences::coerceFloatHandleWhiteBarAlpha,
                0, 100, ModulePreferences.DEFAULT_FLOAT_HANDLE_WHITE_BAR_ALPHA,
            ),
            Range(
                "coerceBubbleSizePercent", ModulePreferences::coerceBubbleSizePercent,
                60, 140, ModulePreferences.DEFAULT_BUBBLE_SIZE_PERCENT,
            ),
            Range(
                "coerceBubbleIconPercent", ModulePreferences::coerceBubbleIconPercent,
                60, 150, ModulePreferences.DEFAULT_BUBBLE_ICON_PERCENT,
            ),
            Range(
                "coerceBubbleBadgePercent", ModulePreferences::coerceBubbleBadgePercent,
                50, 180, ModulePreferences.DEFAULT_BUBBLE_BADGE_PERCENT,
            ),
            Range(
                "coerceBubbleTimeoutSeconds", ModulePreferences::coerceBubbleTimeoutSeconds,
                3, 60, ModulePreferences.DEFAULT_BUBBLE_TIMEOUT_SECONDS,
            ),
            Range(
                "coerceBubblePreviewAlpha", ModulePreferences::coerceBubblePreviewAlpha,
                35, 100, ModulePreferences.DEFAULT_BUBBLE_PREVIEW_ALPHA,
            ),
            Range(
                "coerceStatusScrollRounds", ModulePreferences::coerceStatusScrollRounds,
                1, 5, ModulePreferences.DEFAULT_STATUS_SCROLL_ROUNDS,
            ),
            Range(
                "coerceStatusScrollSpeed", ModulePreferences::coerceStatusScrollSpeed,
                100, 500, ModulePreferences.DEFAULT_STATUS_SCROLL_SPEED,
            ),
            Range(
                "coerceStatusTickerDwellSeconds", ModulePreferences::coerceStatusTickerDwellSeconds,
                1, 15, ModulePreferences.DEFAULT_STATUS_TICKER_DWELL_SECONDS,
            ),
            Range(
                "coerceRadialRadiusPercent", ModulePreferences::coerceRadialRadiusPercent,
                70, 140, ModulePreferences.DEFAULT_RADIAL_RADIUS_PERCENT,
            ),
            Range(
                "coerceCornerTriggerRangeDp", ModulePreferences::coerceCornerTriggerRangeDp,
                24, 160, ModulePreferences.DEFAULT_CORNER_TRIGGER_RANGE_DP,
            ),
            Range(
                "coerceRadialHitRangeDp", ModulePreferences::coerceRadialHitRangeDp,
                40, 220, ModulePreferences.DEFAULT_RADIAL_HIT_RANGE_DP,
            ),
            Range(
                "coerceRadialIconSizeDp", ModulePreferences::coerceRadialIconSizeDp,
                32, 56, ModulePreferences.DEFAULT_RADIAL_ICON_SIZE_DP,
            ),
            Range(
                "coerceRadialExpandDurationMs", ModulePreferences::coerceRadialExpandDurationMs,
                100, 1000, ModulePreferences.DEFAULT_RADIAL_EXPAND_DURATION_MS,
            ),
            Range(
                "coerceRadialRetractDurationMs", ModulePreferences::coerceRadialRetractDurationMs,
                100, 1000, ModulePreferences.DEFAULT_RADIAL_RETRACT_DURATION_MS,
            ),
            Range(
                "coerceFloatHandleMaxCount", ModulePreferences::coerceFloatHandleMaxCount,
                2, 12, ModulePreferences.DEFAULT_FLOAT_HANDLE_MAX_COUNT,
            ),
            Range(
                "coerceZoomMaxWindowCount", ModulePreferences::coerceZoomMaxWindowCount,
                1, 12, ModulePreferences.DEFAULT_ZOOM_MAX_WINDOW_COUNT,
            ),
            Range(
                "coerceBackdropLevel", ModulePreferences::coerceBackdropLevel,
                -100, 100, ModulePreferences.DEFAULT_BACKDROP_LEVEL,
            ),
        )

    @Test
    fun valuesInsideRangeAreReturnedUnchanged() {
        ranges.forEach { range ->
            val inside =
                listOf(
                    range.min,
                    range.min + 1,
                    (range.min + range.max) / 2,
                    range.max - 1,
                    range.max,
                )
            inside.forEach { value ->
                assertEquals(range.name, value, range.coerce(value))
            }
        }
    }

    @Test
    fun valuesOutsideRangeAreClampedToTheNearestBound() {
        ranges.forEach { range ->
            assertEquals(range.name, range.min, range.coerce(range.min - 1))
            assertEquals(range.name, range.max, range.coerce(range.max + 1))
            assertEquals(range.name, range.min, range.coerce(Int.MIN_VALUE))
            assertEquals(range.name, range.max, range.coerce(Int.MAX_VALUE))
        }
    }

    @Test
    fun defaultsFallInsideTheirRanges() {
        ranges.forEach { range ->
            assertEquals(range.name, range.default, range.coerce(range.default))
        }
    }

    @Test
    fun whiteBarOpacityRunsFromOpaqueToTransparent() {
        assertEquals(1f, ModulePreferences.floatHandleWhiteBarOpacity(0), 0f)
        assertEquals(0.5f, ModulePreferences.floatHandleWhiteBarOpacity(50), 0.0001f)
        assertEquals(0f, ModulePreferences.floatHandleWhiteBarOpacity(100), 0f)
    }

    @Test
    fun conversionsClampInputFirstSoExtremeValuesStayInBounds() {
        assertEquals(1f, ModulePreferences.floatHandleWhiteBarOpacity(-1), 0f)
        assertEquals(1f, ModulePreferences.floatHandleWhiteBarOpacity(Int.MIN_VALUE), 0f)
        assertEquals(0f, ModulePreferences.floatHandleWhiteBarOpacity(Int.MAX_VALUE), 0f)
        assertEquals(1f, ModulePreferences.backdropShadeAlpha(Int.MIN_VALUE), 0f)
        assertEquals(0f, ModulePreferences.backdropShadeAlpha(Int.MAX_VALUE), 0f)
        assertEquals(0, ModulePreferences.backdropBlurDp(Int.MIN_VALUE))
        assertEquals(
            ModulePreferences.MAX_RADIAL_BLUR_DP,
            ModulePreferences.backdropBlurDp(Int.MAX_VALUE),
        )
    }
}

// ==== 来源：config/ModuleSettingsSnapshotCodecTest.kt ====
/**
 * 设置快照分组写入的前提。
 *
 * 写入按功能组分段调用，各段的先后不影响结果，依据是同一个键在一次写入里只被写或删一次；
 * 出现第二次写入或先写后删时结果会取决于分段顺序，因此直接断言该前提成立。
 */
class ModuleSettingsSnapshotCodecTest {
    @Test
    fun `一次写入里每个键只被写或删一次`() {
        for (pinsSaved in listOf(false, true)) {
            val editor = RecordingEditor()
            ModuleSettingsSnapshot(pinsSaved = pinsSaved).writeTo(editor)
            val repeated = editor.touchedKeys.groupBy { it }.filterValues { it.size > 1 }.keys
            assertTrue("pinsSaved=$pinsSaved 时重复出现的键：$repeated", repeated.isEmpty())
        }
    }

    @Test
    fun `写入入口返回调用方传入的编辑器`() {
        val editor = RecordingEditor()
        assertSame(editor, ModuleSettingsSnapshot().writeTo(editor))
    }
}

/** 只记录被操作键的编辑器；读写实现只调用 put 与 remove，不需要真正的存储。 */
private class RecordingEditor : SharedPreferences.Editor {
    val touchedKeys = ArrayList<String>()

    override fun putString(key: String, value: String?): SharedPreferences.Editor = record(key)

    override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor =
        record(key)

    override fun putInt(key: String, value: Int): SharedPreferences.Editor = record(key)

    override fun putLong(key: String, value: Long): SharedPreferences.Editor = record(key)

    override fun putFloat(key: String, value: Float): SharedPreferences.Editor = record(key)

    override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = record(key)

    override fun remove(key: String): SharedPreferences.Editor = record(key)

    override fun clear(): SharedPreferences.Editor = record("")

    override fun commit(): Boolean = true

    override fun apply() = Unit

    private fun record(key: String): SharedPreferences.Editor {
        touchedKeys += key
        return this
    }
}

// ==== 来源：config/ModuleSettingsSnapshotTest.kt ====
/**
 * 设置快照的读写契约。
 *
 * 覆盖四类行为：读取时的迁移与钳位、写入后的往返一致性、总闸派生值（xxxEffective），
 * 以及固定项分组。全部断言只走 [ModuleSettingsSnapshot] 与 [ModulePreferences] 的公开面。
 */
class ModuleSettingsSnapshotTest {
    private fun store(vararg entries: Pair<String, Any>): FakePreferences = FakePreferences(*entries)

    private fun load(preferences: FakePreferences): ModuleSettingsSnapshot =
        ModuleSettingsSnapshot.readFrom(preferences)

    /** 写回磁盘后再读一次，模拟「重启后重新加载」。 */
    private fun roundTrip(
        snapshot: ModuleSettingsSnapshot,
        preferences: FakePreferences,
    ): ModuleSettingsSnapshot {
        snapshot.writeTo(preferences.edit()).commit()
        return load(preferences)
    }

    @Test
    fun `旧版底角固定项首次写盘时迁移并保持原顺序`() {
        val preferences = store(ModulePreferences.KEY_CORNER_PINS to "com.first/.A\ncom.second/.B")
        val migrated = load(preferences)
        assertTrue("读到旧键就算已保存", migrated.pinsSaved)
        assertEquals(
            listOf(
                PinnedTarget.App("com.first", "com.first.A"),
                PinnedTarget.App("com.second", "com.second.B"),
            ),
            migrated.pinnedTargets,
        )
        roundTrip(migrated, preferences)
        assertFalse("旧键写回后应被清掉", preferences.contains(ModulePreferences.KEY_CORNER_PINS))
        assertTrue("新键应已落盘", preferences.contains(ModulePreferences.KEY_PINNED_TARGETS))
        assertEquals(migrated, load(preferences))
    }

    @Test
    fun `显式保存的空固定项会压过旧键且保持为空`() {
        val preferences = store(
            ModulePreferences.KEY_PINNED_TARGETS to "",
            ModulePreferences.KEY_CORNER_PINS to "com.old/.Main",
        )
        val emptied = load(preferences)
        assertTrue(emptied.pinsSaved)
        assertTrue(emptied.pinnedTargets.isEmpty())
        roundTrip(emptied, preferences)
        assertEquals(emptied, load(preferences))
    }

    @Test
    fun `无关设置写盘不会丢掉解析不到的固定项`() {
        val targets = listOf(
            PinnedTarget.App("com.example", "com.example.Main"),
            PinnedTarget.Sidebar(PinnedTarget.Kind.Shortcut, "com.example_note", 0),
            PinnedTarget.Sidebar(PinnedTarget.Kind.Tool, "capture", 0),
        )
        val preferences = store()
        roundTrip(ModuleSettingsSnapshot(pinsSaved = true, pinnedTargets = targets), preferences)
        // 只改一个不相干开关，固定项应原样保留。
        roundTrip(load(preferences).copy(pauseInLandscape = false), preferences)
        assertEquals(targets, load(preferences).pinnedTargets)
    }

    @Test
    fun `动画时长读入时钳位并且往返不变`() {
        val preferences = store(
            ModulePreferences.KEY_RADIAL_EXPAND_DURATION_MS to 5000,
            ModulePreferences.KEY_RADIAL_RETRACT_DURATION_MS to 20,
        )
        val loaded = load(preferences)
        assertEquals(ModulePreferences.MAX_RADIAL_DURATION_MS, loaded.radialExpandDurationMs)
        assertEquals(ModulePreferences.MIN_RADIAL_DURATION_MS, loaded.radialRetractDurationMs)
        assertEquals(loaded, roundTrip(loaded, preferences))
    }

    @Test
    fun `缺省键全部取产品默认值`() {
        val defaults = load(store())
        assertEquals(84, defaults.cornerTriggerRangeDp)
        assertEquals(ModulePreferences.DEFAULT_RADIAL_EXPAND_DURATION_MS, defaults.radialExpandDurationMs)
        assertEquals(ModulePreferences.DEFAULT_RADIAL_RETRACT_DURATION_MS, defaults.radialRetractDurationMs)
        assertEquals(OutsideTapCloseMode.Disabled, defaults.outsideTapCloseMode)
        assertFalse(defaults.handleSwipeUpToMiniEnabled)
        assertTrue(defaults.pauseInLandscape)
        assertTrue(defaults.pauseInGameMode)
    }

    @Test
    fun `已下线的外观键既不参与读取也不会被写回抹掉`() {
        val retiredKeys = listOf(
            "radial_icon_mask_scale_percent",
            "radial_icon_content_scale_percent",
            "radial_circular_icons_enabled",
            "radial_icon_size_percent_v1",
            "radial_icon_roundness_percent_v1",
        )
        val preferences = seededWith(retiredKeys, "retired")
        val expected = load(store())
        val actual = load(preferences)
        assertEquals(expected, actual)
        roundTrip(actual, preferences)
        assertEquals(expected, load(preferences))
        assertEquals("retired", preferences.getString("radial_icon_size_percent_v1", null))
        assertEquals("retired", preferences.getString("radial_icon_roundness_percent_v1", null))
    }

    @Test
    fun `点击关闭模式与上滑转迷你独立往返`() {
        val preferences = store()
        roundTrip(
            ModuleSettingsSnapshot(
                outsideTapCloseMode = OutsideTapCloseMode.DoubleTap,
                handleSwipeUpToMiniEnabled = false,
            ),
            preferences,
        )
        val restored = load(preferences)
        assertEquals(OutsideTapCloseMode.DoubleTap, restored.outsideTapCloseMode)
        assertFalse(restored.handleSwipeUpToMiniEnabled)
    }

    @Test
    fun `两个暂停开关互不覆盖`() {
        for (landscape in listOf(false, true)) {
            for (gameMode in listOf(false, true)) {
                val preferences = store()
                val expected = ModuleSettingsSnapshot(
                    enabled = true,
                    pauseInLandscape = landscape,
                    pauseInGameMode = gameMode,
                )
                assertEquals(expected, roundTrip(expected, preferences))
            }
        }
    }

    @Test
    fun `任一暂停规则命中都会按环境暂停`() {
        val cases = listOf(
            PauseCase(pauseRotation = true, pauseGame = true, landscape = false, gameMode = false, paused = false),
            PauseCase(pauseRotation = true, pauseGame = true, landscape = true, gameMode = false, paused = true),
            PauseCase(pauseRotation = true, pauseGame = true, landscape = false, gameMode = true, paused = true),
            PauseCase(pauseRotation = false, pauseGame = true, landscape = true, gameMode = false, paused = false),
            PauseCase(pauseRotation = false, pauseGame = true, landscape = true, gameMode = true, paused = true),
            PauseCase(pauseRotation = true, pauseGame = false, landscape = false, gameMode = true, paused = false),
            PauseCase(pauseRotation = true, pauseGame = false, landscape = true, gameMode = true, paused = true),
            PauseCase(pauseRotation = false, pauseGame = false, landscape = true, gameMode = true, paused = false),
        )
        val base = ModuleSettingsSnapshot()
        for (case in cases) {
            val settings = base.copy(
                pauseInLandscape = case.pauseRotation,
                pauseInGameMode = case.pauseGame,
            )
            assertEquals(case.toString(), case.paused, settings.isPausedByEnvironment(case.landscape, case.gameMode))
        }
    }

    @Test
    fun `未知的点击关闭模式按禁用处理`() {
        val preferences = store(ModulePreferences.KEY_OUTSIDE_TAP_CLOSE_MODE to 99)
        assertEquals(OutsideTapCloseMode.Disabled, load(preferences).outsideTapCloseMode)
    }

    @Test
    fun `底角触发范围读入时钳到下限`() {
        val preferences = store(ModulePreferences.KEY_CORNER_TRIGGER_RANGE_DP to 8)
        assertEquals(24, load(preferences).cornerTriggerRangeDp)
    }

    @Test
    fun `两侧角区都存成关闭时归一为都开启`() {
        val preferences = store(
            ModulePreferences.KEY_LEFT_CORNER_ENABLED to false,
            ModulePreferences.KEY_RIGHT_CORNER_ENABLED to false,
        )
        val settings = load(preferences)
        assertTrue(settings.leftCornerEnabled)
        assertTrue(settings.rightCornerEnabled)
    }

    @Test
    fun `底角触发范围写盘时钳到上限并可读回`() {
        val preferences = store()
        roundTrip(ModuleSettingsSnapshot(cornerTriggerRangeDp = 200), preferences)
        assertEquals(160, preferences.getInt(ModulePreferences.KEY_CORNER_TRIGGER_RANGE_DP, 0))
        assertEquals(160, load(preferences).cornerTriggerRangeDp)
    }

    @Test
    fun `第二组固定项与生效侧各自独立往返`() {
        val alternate = listOf(
            PinnedTarget.App("com.alt", "com.alt.Main"),
            PinnedTarget.Sidebar(PinnedTarget.Kind.Tool, "capture", 0),
        )
        val expected = ModuleSettingsSnapshot(
            pinsSaved = true,
            pinnedTargets = listOf(PinnedTarget.App("com.main", "com.main.Main")),
            alternatePinnedTargets = alternate,
            secondaryGroupSide = RadialGroupSide.Right,
        )
        val preferences = store()
        val restored = roundTrip(expected, preferences)
        assertEquals(expected, restored)
        assertEquals(expected.pinnedTargets, restored.pinsFor(RadialGroup.Primary))
        assertEquals(alternate, restored.pinsFor(RadialGroup.Alternate))
        assertEquals(RadialGroupSide.Right, restored.secondaryGroupSide)
        // 右侧换成第二组，左侧仍是默认组。
        assertEquals(RadialGroup.Primary, restored.groupForSide(true))
        assertEquals(RadialGroup.Alternate, restored.groupForSide(false))
    }

    @Test
    fun `没有第二组配置时默认组不受影响`() {
        val preferences = store(ModulePreferences.KEY_PINNED_TARGETS to "A|com.a/com.a.A")
        val settings = load(preferences)
        assertTrue(settings.alternatePinnedTargets.isEmpty())
        assertEquals(listOf(PinnedTarget.App("com.a", "com.a.A")), settings.pinnedTargets)
        assertEquals(RadialGroupSide.Disabled, settings.secondaryGroupSide)
        assertEquals(RadialGroup.Primary, settings.groupForSide(true))
        assertEquals(RadialGroup.Primary, settings.groupForSide(false))
    }

    @Test
    fun `未知的生效侧回落到不启用`() {
        val preferences = store(ModulePreferences.KEY_SECONDARY_GROUP_SIDE to 99)
        val settings = load(preferences)
        assertEquals(RadialGroupSide.Disabled, settings.secondaryGroupSide)
        assertEquals(RadialGroup.Primary, settings.groupForSide(true))
        assertEquals(RadialGroup.Primary, settings.groupForSide(false))
    }

    @Test
    fun `固定项判定同时覆盖两组`() {
        val primaryPin = PinnedTarget.App("com.main", "com.main.Main")
        // 第二组里的工具曾被准入校验当成「不在固定项」，点了没反应。
        val alternatePin = PinnedTarget.Sidebar(PinnedTarget.Kind.Tool, "capture", 0)
        val settings = ModuleSettingsSnapshot(
            pinsSaved = true,
            pinnedTargets = listOf(primaryPin),
            alternatePinnedTargets = listOf(alternatePin),
        )
        assertTrue(settings.isPinned(primaryPin))
        assertTrue(settings.isPinned(alternatePin))
        assertFalse(settings.isPinned(PinnedTarget.App("com.other", "com.other.Main")))
    }

    @Test
    fun `第二组放在左侧时右侧保持默认组`() {
        val settings = ModuleSettingsSnapshot(secondaryGroupSide = RadialGroupSide.Left)
        assertEquals(RadialGroup.Alternate, settings.groupForSide(true))
        assertEquals(RadialGroup.Primary, settings.groupForSide(false))
    }

    @Test
    fun `灵动小窗总闸一次性停掉整组改写`() {
        // 子开关默认多为关闭，这里全部显式打开，才看得见总闸的作用范围。
        val allOn = ModuleSettingsSnapshot(
            enabled = true,
            externalHandleEnabled = true,
            longPressMuteEnabled = true,
            handleSwipeUpToMiniEnabled = true,
            hideZoomInRecents = true,
            floatKeepAlive = true,
            edgeDragFullScreen = true,
            autoCloseWindow = true,
            zoomLaunchNotice = true,
            zoomMaxWindowCount = 3,
            // 内容拖拽按应用生效：给一个名单，验证它不受小窗总闸影响。
            dragUnlockPackages = listOf("com.tencent.mm"),
        )
        assertTrue(allOn.zoomInteractionActive)
        assertTrue(allOn.longPressMuteEffective)
        assertTrue(allOn.handleSwipeUpToMiniEffective)

        // 关掉总闸：整组小窗改写一起退出，而不是只把界面变灰。
        val gated = allOn.copy(zoomInteractionEnabled = false)
        assertFalse(gated.zoomInteractionActive)
        assertFalse(gated.autoCloseWindowEffective)
        assertFalse(gated.zoomLaunchNoticeEffective)
        assertEquals("数量是数值，仍保留设置值", 3, gated.zoomMaxWindowCountEffective)
        assertTrue("横条沉浸只跟模块总开关走", gated.externalHandleEffective)
        assertTrue(gated.dragUnlockActive)
        assertFalse(gated.hideZoomInRecentsEffective)
        assertFalse(gated.edgeDragFullScreenActive)
        // 贴边浮标整组不受「启用交互」总闸管理，只跟模块总开关走。
        assertTrue(gated.floatKeepAliveEffective)
        assertTrue(gated.copy(floatHandleWhiteBar = true).floatHandleWhiteBarActive)
        assertTrue(gated.copy(autoDockPackages = listOf("com.tencent.mm")).autoDockActive)

        // 往返：开关独立存盘，互不覆盖。
        val preferences = store()
        roundTrip(gated, preferences)
        assertFalse(load(preferences).zoomInteractionEnabled)
    }

    @Test
    fun `内容拖拽在选中应用之前保持关闭`() {
        // 默认关闭：全局补配置会让部分机型在 bind 阶段崩溃，改成按应用生效。
        val blank = ModuleSettingsSnapshot(enabled = true, externalHandleEnabled = true)
        assertFalse(blank.dragUnlockActive)

        val filled = blank.copy(dragUnlockPackages = listOf("com.tencent.mm", "com.android.chrome"))
        assertTrue(filled.dragUnlockActive)

        // 清空名单即关闭，其它能力照旧。
        val cleared = filled.copy(dragUnlockPackages = emptyList())
        assertFalse(cleared.dragUnlockActive)
        assertTrue(cleared.zoomInteractionActive)
        assertTrue(cleared.externalHandleEffective)

        // 模块总开关关掉时一律不生效。
        assertFalse(filled.copy(enabled = false).dragUnlockActive)

        val preferences = store()
        roundTrip(filled, preferences)
        assertEquals(
            listOf("com.tencent.mm", "com.android.chrome"),
            load(preferences).dragUnlockPackages,
        )
    }

    @Test
    fun `小窗数量钳到产品区间且只跟模块总开关相关`() {
        // 上限 4.1 起放宽到 12（原 10）：断言跟着产品值走。
        for ((raw, coerced) in listOf(13 to 12, 12 to 12, 0 to 1)) {
            assertEquals("输入 $raw", coerced, ModulePreferences.coerceZoomMaxWindowCount(raw))
        }
        // 数量与「启用交互」无关，只跟模块总开关走。
        val settings = ModuleSettingsSnapshot(enabled = true, zoomMaxWindowCount = 7)
        assertEquals(7, settings.copy(zoomInteractionEnabled = false).zoomMaxWindowCountEffective)
        assertEquals(
            ModulePreferences.DEFAULT_ZOOM_MAX_WINDOW_COUNT,
            settings.copy(enabled = false).zoomMaxWindowCountEffective,
        )
    }

    @Test
    fun `手势相关只跟模块总开关和返回手势模式走`() {
        val allOn = ModuleSettingsSnapshot(
            enabled = true,
            // 默认已是「跟随系统」，要验证手势功能需要显式选一个动作方案。
            predictiveBackMode = PredictiveBackMode.ZoomUpMoreDown,
            predictiveBackTilt = true,
            predictiveBackDesktop = true,
        )
        assertTrue(allOn.predictiveBackSwipeActive)
        assertTrue(allOn.predictiveBackTiltEffective)
        assertTrue(allOn.predictiveBackDesktopEffective)

        // 返回手势选「跟随系统」：返回手势及下方所有功能（含桌面支持）一起停。
        val followSystem = allOn.copy(predictiveBackMode = PredictiveBackMode.Disabled)
        assertFalse(followSystem.predictiveBackSwipeActive)
        assertFalse(followSystem.predictiveBackTiltEffective)
        assertFalse(followSystem.predictiveBackDesktopEffective)

        // 模块总开关仍然是所有开关的上位。
        val moduleOff = allOn.copy(enabled = false)
        assertFalse(moduleOff.predictiveBackSwipeActive)
        assertFalse(moduleOff.predictiveBackTiltEffective)
        assertFalse(moduleOff.predictiveBackDesktopEffective)
    }

    @Test
    fun `返回手势关闭只停这一条链路`() {
        val allOn = ModuleSettingsSnapshot(
            enabled = true,
            predictiveBackMode = PredictiveBackMode.ZoomUpMoreDown,
            predictiveBackTilt = true,
            predictiveBackDesktop = true,
            edgeDragFullScreen = true,
        )
        assertTrue(allOn.predictiveBackSwipeActive)
        assertTrue(allOn.predictiveBackDesktopEffective)

        val followSystem = allOn.copy(predictiveBackMode = PredictiveBackMode.Disabled)
        // 返回手势选「跟随系统」只停这条链路，模块总开关仍开着。
        assertTrue(followSystem.enabled)
        assertFalse(followSystem.predictiveBackSwipeActive)
        assertFalse(followSystem.predictiveBackTiltEffective)
        assertFalse(followSystem.predictiveBackDesktopEffective)

        // 存储值 4 往返；1 / 2 这两个已删除的旧值仍回落默认。
        val preferences = store()
        roundTrip(followSystem, preferences)
        assertEquals(PredictiveBackMode.Disabled, load(preferences).predictiveBackMode)
        assertEquals(4, PredictiveBackMode.Disabled.storedValue)
    }

    @Test
    fun `更多面板的入口不依赖底角开关`() {
        // 底角关、返回手势开：面板仍可能被下拉打开；但它走 SystemUI 广播，
        // 不经过 system_server 的指针监视器，所以不必为它保留。
        val backOnly = ModuleSettingsSnapshot(
            enabled = true,
            radialInteractionEnabled = false,
            leftCornerEnabled = false,
            rightCornerEnabled = false,
            predictiveBackMode = PredictiveBackMode.ZoomUpMoreDown,
        )
        assertFalse(backOnly.cornerInteractionActive)
        assertTrue(backOnly.predictiveBackSwipeActive)
        assertTrue(backOnly.morePanelTriggerActive)
        assertFalse(backOnly.systemInputMonitorActive)
        assertTrue(backOnly.morePanelBridgeActive)

        // 开「桌面支持」：桌面返回手势走 system_server 输入监视器，需要保留它。
        val backDesktop = backOnly.copy(predictiveBackDesktop = true)
        assertTrue(backDesktop.predictiveBackDesktopEffective)
        assertTrue(backDesktop.systemInputMonitorActive)
        // 模块总开关关闭或返回手势选「跟随系统」，桌面支持一起停，监视器也不必保留。
        assertFalse(backDesktop.copy(enabled = false).predictiveBackDesktopEffective)
        assertFalse(backDesktop.copy(enabled = false).systemInputMonitorActive)
        val backDesktopFollowSystem = backDesktop.copy(predictiveBackMode = PredictiveBackMode.Disabled)
        assertFalse(backDesktopFollowSystem.predictiveBackDesktopEffective)
        assertFalse(backDesktopFollowSystem.systemInputMonitorActive)

        // 底角单独开着时也成立（回归）。
        val cornerOnly = ModuleSettingsSnapshot(enabled = true)
        assertTrue(cornerOnly.cornerInteractionActive)
        assertTrue(cornerOnly.morePanelTriggerActive)
        assertTrue(cornerOnly.systemInputMonitorActive)

        // 所有入口全关：不再需要监视器；原生桥只看模块总开关。
        val noTrigger = cornerOnly.copy(radialInteractionEnabled = false)
        assertFalse(noTrigger.morePanelTriggerActive)
        assertFalse(noTrigger.systemInputMonitorActive)
        assertTrue(noTrigger.morePanelBridgeActive)
        assertFalse(noTrigger.copy(enabled = false).morePanelBridgeActive)
        assertFalse(noTrigger.copy(enabled = false).systemInputMonitorActive)

        // 迷你窗长按静音单独也需要监视器（同一条指针流）。
        val muteOnly = ModuleSettingsSnapshot(
            enabled = true,
            radialInteractionEnabled = false,
            zoomInteractionEnabled = true,
            longPressMuteEnabled = true,
        )
        assertFalse(muteOnly.morePanelTriggerActive)
        assertTrue(muteOnly.systemInputMonitorActive)
    }

    @Test
    fun `四个单向返回方案都保持接管并可往返`() {
        // 新增存储值不能复用历史值 1 / 2，否则旧安装的配置会被解读成新动作。
        assertEquals(5, PredictiveBackMode.OnlyUpZoom.storedValue)
        assertEquals(6, PredictiveBackMode.OnlyUpMore.storedValue)
        assertEquals(7, PredictiveBackMode.OnlyDownZoom.storedValue)
        assertEquals(8, PredictiveBackMode.OnlyDownMore.storedValue)

        val base = ModuleSettingsSnapshot(enabled = true, predictiveBackTilt = true)
        val singles = listOf(
            PredictiveBackMode.OnlyUpZoom,
            PredictiveBackMode.OnlyUpMore,
            PredictiveBackMode.OnlyDownZoom,
            PredictiveBackMode.OnlyDownMore,
        )
        for (mode in singles) {
            val settings = base.copy(predictiveBackMode = mode)
            // 单向方案仍然接管侧滑（只是另一方向不动作），方向提示跟着生效。
            assertTrue(settings.predictiveBackSwipeActive)
            assertTrue(settings.predictiveBackTiltEffective)
            val preferences = store()
            assertEquals(mode, roundTrip(settings, preferences).predictiveBackMode)
        }

        // 「跟随系统」= 旧「关闭」：不接管，方向提示与桌面支持一并失效。
        val follow = base.copy(predictiveBackMode = PredictiveBackMode.Disabled)
        assertFalse(follow.predictiveBackSwipeActive)
        assertFalse(follow.predictiveBackTiltEffective)
        assertTrue(follow.enabled)
    }

    @Test
    fun `旧启用扩展总闸键不再参与读取且写盘时清除`() {
        val preferences = store(
            ModulePreferences.KEY_MODULE_ENABLED to true,
            ModulePreferences.LEGACY_KEY_PREDICTIVE_BACK_ENABLED to false,
            ModulePreferences.LEGACY_KEY_PREDICTIVE_BACK_ACTION to 0,
            ModulePreferences.KEY_PREDICTIVE_BACK_MODE to
                PredictiveBackMode.ZoomUpMoreDown.storedValue,
        )
        val loaded = load(preferences)
        // 旧总闸键不再拦路：模式选了接管方案就直接生效。
        assertEquals(PredictiveBackMode.ZoomUpMoreDown, loaded.predictiveBackMode)
        assertTrue(loaded.predictiveBackSwipeActive)
        roundTrip(loaded, preferences)
        assertFalse(preferences.contains(ModulePreferences.LEGACY_KEY_PREDICTIVE_BACK_ENABLED))
        assertFalse(preferences.contains(ModulePreferences.LEGACY_KEY_PREDICTIVE_BACK_ACTION))
        assertTrue(load(preferences).predictiveBackSwipeActive)
    }

    @Test
    fun `未迁移的旧气泡开关按旧口径与一次`() {
        // 4.2.3 关着「启用气泡」的用户：接管横幅缺省为开，未迁移时不得被带成自动开启。
        val off = load(
            store(
                ModulePreferences.KEY_MODULE_ENABLED to true,
                ModulePreferences.KEY_BUBBLE_ENABLED to false,
            ),
        )
        assertFalse(off.bubblePreviewSuppressBanner)
        assertFalse(off.bubbleActive)

        val on = load(
            store(
                ModulePreferences.KEY_MODULE_ENABLED to true,
                ModulePreferences.KEY_BUBBLE_ENABLED to true,
            ),
        )
        assertTrue(on.bubblePreviewSuppressBanner)
        assertTrue(on.bubbleActive)

        // 旧口径是「与」：接管横幅显式关闭时，旧开关开着也不生效。
        val bannerOff = load(
            store(
                ModulePreferences.KEY_BUBBLE_ENABLED to true,
                ModulePreferences.KEY_BUBBLE_PREVIEW_SUPPRESS_BANNER to false,
            ),
        )
        assertFalse(bannerOff.bubblePreviewSuppressBanner)
    }

    @Test
    fun `已迁移的旧数据只看接管横幅`() {
        val preferences = store(
            ModulePreferences.KEY_BUBBLE_SWITCH_MERGED to true,
            ModulePreferences.KEY_BUBBLE_ENABLED to false,
        )
        // 迁移标记在：旧开关退出判定，接管横幅缺省为开即开。
        assertTrue(load(preferences).bubblePreviewSuppressBanner)
        preferences.edit()
            .putBoolean(ModulePreferences.KEY_BUBBLE_PREVIEW_SUPPRESS_BANNER, false)
            .commit()
        assertFalse(load(preferences).bubblePreviewSuppressBanner)
    }

    @Test
    fun `首次写盘落下迁移标记且关闭状态不被带开`() {
        val preferences = store(
            ModulePreferences.KEY_MODULE_ENABLED to true,
            ModulePreferences.KEY_BUBBLE_ENABLED to false,
        )
        val loaded = load(preferences)
        assertFalse(loaded.bubblePreviewSuppressBanner)
        val restored = roundTrip(loaded, preferences)
        assertTrue("写盘即完成迁移", preferences.getBoolean(ModulePreferences.KEY_BUBBLE_SWITCH_MERGED, false))
        assertFalse("关闭状态原样保留", restored.bubblePreviewSuppressBanner)
        assertFalse(restored.bubbleActive)
        // 迁移后显式打开接管横幅即开，不受旧键残留的 false 牵连；旧键原样保留。
        val reopened = roundTrip(restored.copy(bubblePreviewSuppressBanner = true), preferences)
        assertTrue(reopened.bubblePreviewSuppressBanner)
        assertTrue(reopened.bubbleActive)
        assertFalse(preferences.getBoolean(ModulePreferences.KEY_BUBBLE_ENABLED, true))
    }

    @Test
    fun `白条透明度写盘时钳位并换算成不透明度`() {
        val preferences = store()
        // 越界值写盘时先钳到 100：百分比滑条不该把非法值落进配置。
        roundTrip(
            ModuleSettingsSnapshot(floatHandleWhiteBar = true, floatHandleWhiteBarAlpha = 130),
            preferences,
        )
        assertEquals(
            ModulePreferences.MAX_FLOAT_HANDLE_WHITE_BAR_ALPHA,
            preferences.getInt(ModulePreferences.KEY_FLOAT_HANDLE_WHITE_BAR_ALPHA, -1),
        )
        val restored = load(preferences)
        assertEquals(100, restored.floatHandleWhiteBarAlpha)
        // 100% 透明 = 不透明度 0，钩子直接把这个值写进浮标容器。
        assertEquals(0f, restored.floatHandleWhiteBarRestAlpha, 0.0001f)
        // 默认 50%：与引入设置前「空闲淡到 50%」的观感一致。
        assertEquals(0.5f, ModuleSettingsSnapshot().floatHandleWhiteBarRestAlpha, 0.0001f)
    }

    @Test
    fun `返回手势模式默认跟随系统且非法值回落`() {
        // 默认「跟随系统」：用户主动选动作之前不接管。
        assertEquals(PredictiveBackMode.Disabled, ModuleSettingsSnapshot().predictiveBackMode)
        val preferences = store()
        roundTrip(ModuleSettingsSnapshot(predictiveBackMode = PredictiveBackMode.ZoomDownMoreUp), preferences)
        assertEquals(PredictiveBackMode.ZoomDownMoreUp, load(preferences).predictiveBackMode)
        // 已删除的单向模式（旧值 1 / 2）回落默认，旧配置不会错乱。
        for (stale in listOf(1, 2)) {
            val legacy = store(ModulePreferences.KEY_PREDICTIVE_BACK_MODE to stale)
            assertEquals(PredictiveBackMode.ZoomUpMoreDown, load(legacy).predictiveBackMode)
        }
        // 未知存储值同样退回默认，不用崩溃换一次可读性。
        val unknown = store(ModulePreferences.KEY_PREDICTIVE_BACK_MODE to 99)
        assertEquals(PredictiveBackMode.ZoomUpMoreDown, load(unknown).predictiveBackMode)
    }

    @Test
    fun `更多面板数据来源默认模块数据且可切换往返`() {
        val defaults = ModuleSettingsSnapshot()
        assertEquals(PanelDataSource.ModuleData, defaults.panelDataSource)
        assertTrue(defaults.panelDataSource.usesModuleData)
        assertFalse(defaults.panelDataSource.usesSystemNativeData)

        // 缺失键（升级用户）默认模块数据。
        assertEquals(PanelDataSource.ModuleData, load(store()).panelDataSource)

        // 切到系统原生后写盘、读回保持一致。
        val preferences = store()
        val loaded = roundTrip(
            ModuleSettingsSnapshot(panelDataSource = PanelDataSource.SystemNative),
            preferences,
        )
        assertEquals(PanelDataSource.SystemNative, loaded.panelDataSource)
        assertTrue(loaded.panelDataSource.usesSystemNativeData)
        assertFalse(loaded.panelDataSource.usesModuleData)
        assertEquals(
            PanelDataSource.SystemNative.storedValue,
            preferences.getInt(ModulePreferences.KEY_PANEL_DATA_SOURCE, -1),
        )

        // 未知存储值回落默认模块数据，不崩溃。
        val unknown = store(ModulePreferences.KEY_PANEL_DATA_SOURCE to 99)
        assertEquals(PanelDataSource.ModuleData, load(unknown).panelDataSource)
    }

    @Test
    fun `面板过滤沿用旧键且升级后名单不丢`() {
        // 改名只改 UI 文案与设置页层级：旧键里的名单必须原样保留。
        val preferences = store(
            ModulePreferences.KEY_PANEL_HIDDEN_PACKAGES to "com.a.app\ncom.b.app",
        )
        val loaded = load(preferences)
        assertEquals(listOf("com.a.app", "com.b.app"), loaded.panelHiddenPackages)

        val saved = roundTrip(
            loaded.copy(panelDataSource = PanelDataSource.SystemNative),
            preferences,
        )
        assertEquals(listOf("com.a.app", "com.b.app"), saved.panelHiddenPackages)
        assertEquals(PanelDataSource.SystemNative, saved.panelDataSource)
        assertEquals(
            "com.a.app\ncom.b.app",
            preferences.getString(ModulePreferences.KEY_PANEL_HIDDEN_PACKAGES, null),
        )
    }

    /** 把一批键都写成同一个字符串值，用来验证退役键没有副作用。 */
    private fun seededWith(keys: List<String>, value: String): FakePreferences {
        val entries = Array<Pair<String, Any>>(keys.size) { index -> keys[index] to value }
        return FakePreferences(*entries)
    }

    private data class PauseCase(
        val pauseRotation: Boolean,
        val pauseGame: Boolean,
        val landscape: Boolean,
        val gameMode: Boolean,
        val paused: Boolean,
    )

    @Test
    fun `桌面手势默认关闭沿用旧键且不依赖底角与返回手势`() {
        assertFalse(ModuleSettingsSnapshot().desktopSwipePanel)
        assertFalse(ModuleSettingsSnapshot().desktopSwipePanelEffective)
        // 沿用旧键名：4.2 移除功能时未清理，旧用户的值可以直接复用。
        assertEquals("desktop_swipe_panel_v1", ModulePreferences.KEY_DESKTOP_SWIPE_PANEL)
        assertFalse(load(store()).desktopSwipePanel)
        assertTrue(
            load(store(ModulePreferences.KEY_DESKTOP_SWIPE_PANEL to true)).desktopSwipePanel,
        )

        // 往返写回同名旧键；底角关闭、返回手势跟随系统时桌面手势仍然独立生效。
        val preferences = store()
        val loaded = roundTrip(
            ModuleSettingsSnapshot(
                enabled = true,
                radialInteractionEnabled = false,
                predictiveBackMode = PredictiveBackMode.Disabled,
                desktopSwipePanel = true,
            ),
            preferences,
        )
        assertTrue(loaded.desktopSwipePanel)
        assertTrue(loaded.desktopSwipePanelEffective)
        assertEquals(
            true,
            preferences.getBoolean(ModulePreferences.KEY_DESKTOP_SWIPE_PANEL, false),
        )
        assertFalse(loaded.cornerInteractionActive)
        assertFalse(loaded.predictiveBackSwipeActive)
        // 只有桌面手势一个入口：面板目录刷新与输入监视器都要保留。
        assertTrue(loaded.morePanelTriggerActive)
        assertTrue(loaded.systemInputMonitorActive)
        // 模块总开关仍是上位：关闭后桌面手势与监视器一起停。
        assertFalse(loaded.copy(enabled = false).desktopSwipePanelEffective)
        assertFalse(loaded.copy(enabled = false).morePanelTriggerActive)
        assertFalse(loaded.copy(enabled = false).systemInputMonitorActive)
    }

    @Test
    fun `桌面支持默认关闭并可往返`() {
        assertFalse(ModuleSettingsSnapshot().predictiveBackDesktop)
        assertFalse(ModuleSettingsSnapshot().predictiveBackDesktopEffective)
        val settings = ModuleSettingsSnapshot(
            enabled = true,
            predictiveBackMode = PredictiveBackMode.ZoomUpMoreDown,
            predictiveBackDesktop = true,
        )
        val preferences = store()
        val loaded = roundTrip(settings, preferences)
        assertTrue(loaded.predictiveBackDesktop)
        assertTrue(loaded.predictiveBackDesktopEffective)
        // 旧配置未写这个键时按默认关闭读入，桌面行为保持不变。
        assertFalse(load(store()).predictiveBackDesktop)
    }
}

/**
 * 只用于单测的内存 SharedPreferences。
 *
 * 编辑先暂存，commit/apply 时一次性落到内存表，行为与真实实现一致（读取按调用顺序、写入后立即可见）。
 */
private class FakePreferences(vararg seeded: Pair<String, Any>) : SharedPreferences {
    private val cells: LinkedHashMap<String, Any> =
        LinkedHashMap<String, Any>().apply { seeded.forEach { (key, value) -> put(key, value) } }

    override fun getAll(): Map<String, *> = cells.toMap()

    override fun getString(key: String, defValue: String?): String? = cells[key] as String? ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? =
        cells[key] as Set<String>? ?: defValues

    override fun getInt(key: String, defValue: Int): Int = cells[key] as Int? ?: defValue

    override fun getLong(key: String, defValue: Long): Long = cells[key] as Long? ?: defValue

    override fun getFloat(key: String, defValue: Float): Float = cells[key] as Float? ?: defValue

    override fun getBoolean(key: String, defValue: Boolean): Boolean = cells[key] as Boolean? ?: defValue

    override fun contains(key: String): Boolean = cells.containsKey(key)

    override fun edit(): SharedPreferences.Editor = Batch()

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    private inner class Batch : SharedPreferences.Editor {
        private val pending = LinkedHashMap<String, Any>()
        private val dropped = LinkedHashSet<String>()
        private var wiped = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = stage(key, value)

        override fun putStringSet(key: String, values: Set<String>?): SharedPreferences.Editor =
            stage(key, values?.toSet())

        override fun putInt(key: String, value: Int): SharedPreferences.Editor = stage(key, value)

        override fun putLong(key: String, value: Long): SharedPreferences.Editor = stage(key, value)

        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = stage(key, value)

        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = stage(key, value)

        override fun remove(key: String): SharedPreferences.Editor = apply {
            pending.remove(key)
            dropped += key
        }

        override fun clear(): SharedPreferences.Editor = apply {
            wiped = true
            pending.clear()
            dropped.clear()
        }

        override fun commit(): Boolean = true.also { settle() }

        override fun apply() {
            settle()
        }

        private fun stage(key: String, value: Any?): SharedPreferences.Editor {
            if (value == null) {
                pending.remove(key)
                dropped += key
            } else {
                dropped -= key
                pending[key] = value
            }
            return this
        }

        private fun settle() {
            if (wiped) cells.clear()
            dropped.forEach { key -> cells.remove(key) }
            cells.putAll(pending)
        }
    }
}

// ==== 来源：config/PanelDataSourceTest.kt ====
class PanelDataSourceTest {

    @Test
    fun `默认数据来源是模块数据`() {
        assertEquals(PanelDataSource.ModuleData, ModulePreferences.DEFAULT_PANEL_DATA_SOURCE)
        assertEquals(PanelDataSource.ModuleData, PanelDataSource.fromStoredValue(1))
        assertEquals(PanelDataSource.ModuleData, PanelDataSource.entries.last())
    }

    @Test
    fun `存储值稳定且未知值回落模块数据`() {
        assertEquals(0, PanelDataSource.SystemNative.storedValue)
        assertEquals(1, PanelDataSource.ModuleData.storedValue)
        assertEquals(PanelDataSource.SystemNative, PanelDataSource.fromStoredValue(0))
        assertEquals(PanelDataSource.ModuleData, PanelDataSource.fromStoredValue(1))
        assertEquals(PanelDataSource.ModuleData, PanelDataSource.fromStoredValue(-1))
        assertEquals(PanelDataSource.ModuleData, PanelDataSource.fromStoredValue(42))
    }

    @Test
    fun `数据来源选择互斥`() {
        assertTrue(PanelDataSource.ModuleData.usesModuleData)
        assertFalse(PanelDataSource.ModuleData.usesSystemNativeData)
        assertTrue(PanelDataSource.SystemNative.usesSystemNativeData)
        assertFalse(PanelDataSource.SystemNative.usesModuleData)
    }
}

// ==== 来源：config/PinnedTargetCodecTest.kt ====
class PinnedTargetCodecTest {
    private val mixedTargets = listOf(
        PinnedTarget.Sidebar(PinnedTarget.Kind.CloneApp, "com.example#com.example.Main#999", 0),
        PinnedTarget.Sidebar(PinnedTarget.Kind.AppEntry, "com.example#com.example.Note", 0),
        PinnedTarget.Sidebar(PinnedTarget.Kind.Tool, "capture", 0),
        PinnedTarget.App("com.example", "com.example.Main"),
        PinnedTarget.Sidebar(PinnedTarget.Kind.Shortcut, "com.example_记事|a/b#999", 10),
    )

    @Test
    fun `混合目标往返后顺序与别名里的分隔符都不丢`() {
        val encoded = PinnedTargetCodec.encodeList(mixedTargets)
        assertEquals(mixedTargets, PinnedTargetCodec.decodeList(encoded))
    }

    @Test
    fun `旧格式迁移会规范化等价写法并只保留七项`() {
        val legacy = buildString {
            append("com.example/.Main\n")
            append("invalid\n")
            append("com.example/com.example.Main\n")
            append((1..8).joinToString("\n") { "com.app$it/.Main" })
        }
        val migrated = PinnedTargetCodec.decodeLegacy(legacy)
        // 重复目标去重后仍占一格，余下按原顺序补满 7 格。
        assertEquals(7, migrated.size)
        assertEquals(PinnedTarget.App("com.example", "com.example.Main"), migrated.first())
        assertEquals(PinnedTarget.App("com.app6", "com.app6.Main"), migrated.last())
    }

    @Test
    fun `身份区分类型与用户并去重`() {
        val targets = listOf(
            PinnedTarget.Sidebar(PinnedTarget.Kind.Tool, "same", 10),
            PinnedTarget.Sidebar(PinnedTarget.Kind.CloneApp, "same", 0),
            PinnedTarget.Sidebar(PinnedTarget.Kind.Shortcut, "same", 0),
            PinnedTarget.Sidebar(PinnedTarget.Kind.Tool, "same", 0),
        )
        assertEquals(targets, PinnedTargetCodec.normalize(targets + targets))
    }

    @Test
    fun `畸形未知与非规范写法一律拒绝`() {
        val malformed = listOf(
            "T|-1|YQ",
            "T|0|",
            "T|00|YQ",
            "T|0|YQ==",
            "T|0|Cg",
            "S|0|***",
            "X|0|YQ",
            "A|bad pkg/.A",
            "A|com.example/",
            "A|com.example/.A/extra",
        )
        malformed.forEach { raw -> assertNull(raw, PinnedTargetCodec.decode(raw)) }
        val longAlias = PinnedTarget.Sidebar(PinnedTarget.Kind.Tool, "a".repeat(1_025), 0)
        assertNull(PinnedTargetCodec.decode(PinnedTargetCodec.encode(longAlias)))
        assertEquals(emptyList<PinnedTarget>(), PinnedTargetCodec.decodeList("A|com.example/.A\n".repeat(2_000)))
    }

    @Test
    fun `空列表与脏列表不会凭空补一个应用`() {
        assertEquals(emptyList<PinnedTarget>(), PinnedTargetCodec.decodeList(""))
        assertEquals(emptyList<PinnedTarget>(), PinnedTargetCodec.decodeList("unknown"))
    }
}

// ==== 来源：config/RadialShimmerTest.kt ====
class RadialShimmerTest {
    @Test
    fun legacySevenSegmentKeepsNewFieldsAtDefaults() {
        val shimmer = RadialShimmer.decode("210,55,90,55,18,85,20")

        assertEquals(210, shimmer.speedDegPerSecond)
        assertEquals(20, shimmer.selectionScalePercent)
        assertEquals(RadialShimmer.DEFAULT_SELECTED_PUSH_PERCENT, shimmer.selectedPushPercent)
    }

    @Test
    fun legacyEightSegmentIgnoresRemovedRingSize() {
        val shimmer = RadialShimmer.decode("210,55,90,55,18,85,20,120")

        assertEquals(20, shimmer.selectionScalePercent)
        assertEquals(RadialShimmer.DEFAULT_SELECTED_PUSH_PERCENT, shimmer.selectedPushPercent)
    }

    @Test
    fun newFieldsRoundTripAndAreCoerced() {
        val shimmer = RadialShimmer(selectedPushPercent = 16)

        val restored = RadialShimmer.decode(shimmer.encode())

        assertEquals(16, restored.selectedPushPercent)
        // 越界值会被收敛到区间上限。
        assertEquals(
            RadialShimmer.SELECTED_PUSH_RANGE.last,
            RadialShimmer.decode("210,55,90,55,18,85,20,99,0").selectedPushPercent,
        )
    }
}
