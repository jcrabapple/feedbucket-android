package me.ash.reader.infrastructure.preference

import android.content.Context
import androidx.compose.runtime.compositionLocalOf
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import me.ash.reader.ui.ext.DataStoreKey
import me.ash.reader.ui.ext.DataStoreKey.Companion.flowArticleListScores
import me.ash.reader.ui.ext.dataStore
import me.ash.reader.ui.ext.put

/**
 * T11 (SPEC-TRIAGE-v1) — opt-in list-row display of Signal/Facts/Hype micro-bars
 * and custom check icons on `ArticleItem`. Default OFF to keep the article list
 * calm until explicitly opted in.
 */
val LocalFlowArticleListScores =
    compositionLocalOf<FlowArticleListScoresPreference> { FlowArticleListScoresPreference.default }

sealed class FlowArticleListScoresPreference(val value: Boolean) : Preference() {
    data object ON : FlowArticleListScoresPreference(true)
    data object OFF : FlowArticleListScoresPreference(false)

    override fun put(context: Context, scope: CoroutineScope) {
        scope.launch {
            context.dataStore.put(flowArticleListScores, value)
        }
    }

    fun toggle(context: Context, scope: CoroutineScope) = scope.launch {
        context.dataStore.put(flowArticleListScores, !value)
    }

    companion object {
        val default: FlowArticleListScoresPreference by lazy { OFF }
        val values: List<FlowArticleListScoresPreference> by lazy { listOf(ON, OFF) }

        fun fromPreferences(preferences: Preferences) =
            when (preferences[DataStoreKey.keys[flowArticleListScores]?.key as Preferences.Key<Boolean>]) {
                true -> ON
                false -> OFF
                else -> default
            }
    }
}
