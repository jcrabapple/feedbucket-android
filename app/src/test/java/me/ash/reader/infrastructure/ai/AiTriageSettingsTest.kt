package me.ash.reader.infrastructure.ai

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T5/T30 (SPEC-TRIAGE-v1) — JVM suite verifying opt-in defaults, value
 * clamping, interest normalization, and DataStore round-trip parsing.
 */
class AiTriageSettingsTest {

    @Test
    fun defaultsAreOptInAndZeroBackgroundSpend() {
        val settings = AiTriageSettings.fromPreferences(emptyPreferences())
        assertFalse(settings.triageEnabled)
        assertEquals(0L, settings.triageEnabledSince)
        assertEquals(2.0, settings.monthlyBudgetUsd, 1e-6)
        assertFalse(settings.enforceBudgetOnManualSummaries)
        assertTrue(settings.useJevWhenOpenRouter)
        assertTrue(settings.triageWifiOnly)
        assertFalse(settings.triageChargingOnly)
        assertTrue(settings.gateEnabled)
        assertEquals(0.35, settings.gateThreshold, 1e-6)
        assertEquals(24, settings.rankingHalfLifeHours)
        assertFalse(settings.dedupeEnabled)
        assertTrue(settings.storyMarkSiblingsRead)
    }

    @Test
    fun clampingAndInterestNormalizationEnforceSpecBounds() {
        assertEquals(0.0, AiTriageSettings.clampBudget(-5.0), 1e-6)
        assertEquals(100.0, AiTriageSettings.clampBudget(999.0), 1e-6)
        assertEquals(0.05, AiTriageSettings.clampThreshold(0.0), 1e-6)
        assertEquals(0.95, AiTriageSettings.clampThreshold(1.5), 1e-6)
        assertEquals(0.0, AiTriageSettings.clampFactor(-1.0), 1e-6)
        assertEquals(3.0, AiTriageSettings.clampFactor(9.0), 1e-6)
        assertEquals(1, AiTriageSettings.clampHalfLife(0))
        assertEquals(720, AiTriageSettings.clampHalfLife(1000))

        val normalized =
            AiTriageSettings.normalizeInterests("  Rust \n\nAndroid\nrust\n  Kotlin  ")
        assertEquals("Android\nKotlin\nRust", normalized)

        val fiftyFive = (1..55).joinToString("\n") { "Topic $it" }
        assertEquals(50, AiTriageSettings(gateInterests = fiftyFive).parsedInterests().size)
    }

    @Test
    fun fromPreferencesReadsStoredValuesAndClampsOutOfRange() {
        val prefs =
            mutablePreferencesOf(
                AiTriageSettingsStore.KEY_TRIAGE_ENABLED to true,
                AiTriageSettingsStore.KEY_TRIAGE_ENABLED_SINCE to 1_700_000_000_000L,
                AiTriageSettingsStore.KEY_MONTHLY_BUDGET_USD to 5.5,
                AiTriageSettingsStore.KEY_GATE_THRESHOLD to 0.50,
                AiTriageSettingsStore.KEY_RANK_HALF_LIFE to 48,
                AiTriageSettingsStore.KEY_RANK_HYPE to 2.5,
                AiTriageSettingsStore.KEY_DEDUPE_ENABLED to true,
            )
        val settings = AiTriageSettings.fromPreferences(prefs)
        assertTrue(settings.triageEnabled)
        assertEquals(1_700_000_000_000L, settings.triageEnabledSince)
        assertEquals(5.5, settings.monthlyBudgetUsd, 1e-6)
        assertEquals(0.50, settings.gateThreshold, 1e-6)
        assertEquals(48, settings.rankingHalfLifeHours)
        assertEquals(2.5, settings.rankingHypeFactor, 1e-6)
        assertTrue(settings.dedupeEnabled)
    }
}
