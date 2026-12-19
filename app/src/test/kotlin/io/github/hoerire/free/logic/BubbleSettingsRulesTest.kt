package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.bubble.BubbleSettingsRules

class BubbleSettingsRulesTest {
    @Test
    fun callBubbleOnlyFollowsCallTakeover() {
        assertTrue(BubbleSettingsRules.keepsAfterSettingsChange(isCall = true, suggestionType = null, takeoverApplies = true, suggestionsActive = false, suggestionEnabled = { false }, bubbleAccepts = { false }))
        assertFalse(BubbleSettingsRules.keepsAfterSettingsChange(isCall = true, suggestionType = null, takeoverApplies = false, suggestionsActive = true, suggestionEnabled = { true }, bubbleAccepts = { true }))
    }

    @Test
    fun suggestionOnlyFollowsSuggestionSwitches() {
        val enabled = { type: String -> type == "flashlight" }
        // 即时建议不受「应用范围」名单约束。
        assertTrue(BubbleSettingsRules.keepsAfterSettingsChange(isCall = false, suggestionType = "flashlight", takeoverApplies = false, suggestionsActive = true, suggestionEnabled = enabled, bubbleAccepts = { false }))
        assertFalse(BubbleSettingsRules.keepsAfterSettingsChange(isCall = false, suggestionType = "music", takeoverApplies = false, suggestionsActive = true, suggestionEnabled = enabled, bubbleAccepts = { true }))
        assertFalse(BubbleSettingsRules.keepsAfterSettingsChange(isCall = false, suggestionType = "flashlight", takeoverApplies = false, suggestionsActive = false, suggestionEnabled = enabled, bubbleAccepts = { true }))
    }

    @Test
    fun plainNotificationFollowsApplicationScope() {
        assertTrue(BubbleSettingsRules.keepsAfterSettingsChange(isCall = false, suggestionType = null, takeoverApplies = false, suggestionsActive = false, suggestionEnabled = { false }, bubbleAccepts = { true }))
        assertFalse(BubbleSettingsRules.keepsAfterSettingsChange(isCall = false, suggestionType = null, takeoverApplies = false, suggestionsActive = false, suggestionEnabled = { false }, bubbleAccepts = { false }))
    }

    @Test
    fun onlyTheBranchOfTheItemTypeIsEvaluated() {
        val reads = mutableListOf<String>()
        BubbleSettingsRules.keepsAfterSettingsChange(isCall = true, suggestionType = "music", takeoverApplies = true, suggestionsActive = true, suggestionEnabled = { reads += "enabled"; true }, bubbleAccepts = { reads += "accepts"; true })
        BubbleSettingsRules.keepsAfterSettingsChange(isCall = false, suggestionType = "music", takeoverApplies = true, suggestionsActive = true, suggestionEnabled = { reads += "enabled"; true }, bubbleAccepts = { reads += "accepts"; true })
        BubbleSettingsRules.keepsAfterSettingsChange(isCall = false, suggestionType = null, takeoverApplies = true, suggestionsActive = true, suggestionEnabled = { reads += "enabled"; true }, bubbleAccepts = { reads += "accepts"; true })
        assertEquals(listOf("enabled", "accepts"), reads)
    }
}
