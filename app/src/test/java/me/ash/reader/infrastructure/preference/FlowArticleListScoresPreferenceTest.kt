package me.ash.reader.infrastructure.preference

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import me.ash.reader.ui.ext.DataStoreKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T11/T30 (SPEC-TRIAGE-v1) — pins the default OFF posture of list-row AI score
 * display (user decision #4) and verifies DataStore round-trip.
 */
class FlowArticleListScoresPreferenceTest {

    @Test
    fun defaultIsOff() {
        assertEquals(FlowArticleListScoresPreference.OFF, FlowArticleListScoresPreference.default)
        assertFalse(FlowArticleListScoresPreference.default.value)
        assertEquals(
            FlowArticleListScoresPreference.OFF,
            FlowArticleListScoresPreference.fromPreferences(emptyPreferences()),
        )
    }

    @Test
    fun fromPreferencesReadsTrueAndFalse() {
        val key = booleanPreferencesKey(DataStoreKey.flowArticleListScores)
        assertTrue(
            FlowArticleListScoresPreference.fromPreferences(mutablePreferencesOf(key to true)).value
        )
        assertFalse(
            FlowArticleListScoresPreference.fromPreferences(mutablePreferencesOf(key to false)).value
        )
    }
}
