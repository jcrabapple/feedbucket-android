package me.ash.reader.infrastructure.ai

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import me.ash.reader.ui.ext.dataStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/**
 * T5 (SPEC-TRIAGE-v1) — non-secret configuration for AI Triage, Gate, For You
 * ranking, Story Dedupe, and Budget. All defaults are opt-in / zero-AI-spend
 * until the user explicitly enables [triageEnabled].
 */
data class AiTriageSettings(
    val triageEnabled: Boolean = false,
    val triageEnabledSince: Long = 0L,
    val monthlyBudgetUsd: Double = DEFAULT_MONTHLY_BUDGET_USD,
    val enforceBudgetOnManualSummaries: Boolean = false,
    val useJevWhenOpenRouter: Boolean = true,
    val triageFallbackModel: String = "",
    val triageWifiOnly: Boolean = true,
    val triageChargingOnly: Boolean = false,
    val gateEnabled: Boolean = true,
    val gateThreshold: Double = DEFAULT_GATE_THRESHOLD,
    val gateInterests: String = "",
    val rankingSourceFactor: Double = 1.0,
    val rankingSignalFactor: Double = 1.0,
    val rankingFactsFactor: Double = 1.0,
    val rankingHypeFactor: Double = 1.0,
    val rankingStoryFactor: Double = 1.0,
    val rankingHalfLifeHours: Int = DEFAULT_HALF_LIFE_HOURS,
    val dedupeEnabled: Boolean = false,
    val storyMarkSiblingsRead: Boolean = true,
) {
    /** Parses non-blank interest lines (trimmed, deduped, capped at 50). */
    fun parsedInterests(): List<String> =
        gateInterests
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .take(MAX_INTERESTS)
            .toList()

    companion object {
        const val DEFAULT_MONTHLY_BUDGET_USD = 2.0
        const val MAX_MONTHLY_BUDGET_USD = 100.0
        const val DEFAULT_GATE_THRESHOLD = 0.35
        const val MIN_GATE_THRESHOLD = 0.05
        const val MAX_GATE_THRESHOLD = 0.95
        const val MAX_INTERESTS = 50
        const val DEFAULT_HALF_LIFE_HOURS = 24
        const val MIN_HALF_LIFE_HOURS = 1
        const val MAX_HALF_LIFE_HOURS = 720
        const val MIN_RANK_FACTOR = 0.0
        const val MAX_RANK_FACTOR = 3.0
        val HALF_LIFE_PRESETS = listOf(6, 12, 24, 48, 96, 168)

        fun clampBudget(value: Double): Double =
            if (!value.isFinite()) DEFAULT_MONTHLY_BUDGET_USD
            else (value.coerceIn(0.0, MAX_MONTHLY_BUDGET_USD) * 100.0).roundToInt() / 100.0

        fun clampThreshold(value: Double): Double =
            if (!value.isFinite()) DEFAULT_GATE_THRESHOLD
            else (value.coerceIn(MIN_GATE_THRESHOLD, MAX_GATE_THRESHOLD) * 100.0).roundToInt() / 100.0

        fun clampFactor(value: Double): Double =
            if (!value.isFinite()) 1.0
            else (value.coerceIn(MIN_RANK_FACTOR, MAX_RANK_FACTOR) * 100.0).roundToInt() / 100.0

        fun clampHalfLife(hours: Int): Int =
            hours.coerceIn(MIN_HALF_LIFE_HOURS, MAX_HALF_LIFE_HOURS)

        /** Canonicalize interests: trim, dedupe case-insensitively, sort alphabetically, cap at 50. */
        fun normalizeInterests(raw: String): String =
            raw.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinctBy { it.lowercase() }
                .sortedWith(String.CASE_INSENSITIVE_ORDER)
                .take(MAX_INTERESTS)
                .joinToString("\n")

        internal fun fromPreferences(prefs: Preferences): AiTriageSettings =
            AiTriageSettings(
                triageEnabled = prefs[AiTriageSettingsStore.KEY_TRIAGE_ENABLED] ?: false,
                triageEnabledSince = prefs[AiTriageSettingsStore.KEY_TRIAGE_ENABLED_SINCE] ?: 0L,
                monthlyBudgetUsd =
                    clampBudget(
                        prefs[AiTriageSettingsStore.KEY_MONTHLY_BUDGET_USD]
                            ?: DEFAULT_MONTHLY_BUDGET_USD
                    ),
                enforceBudgetOnManualSummaries =
                    prefs[AiTriageSettingsStore.KEY_ENFORCE_BUDGET_MANUAL_SUMMARIES] ?: false,
                useJevWhenOpenRouter = prefs[AiTriageSettingsStore.KEY_USE_JEV] ?: true,
                triageFallbackModel = prefs[AiTriageSettingsStore.KEY_FALLBACK_MODEL].orEmpty(),
                triageWifiOnly = prefs[AiTriageSettingsStore.KEY_WIFI_ONLY] ?: true,
                triageChargingOnly = prefs[AiTriageSettingsStore.KEY_CHARGING_ONLY] ?: false,
                gateEnabled = prefs[AiTriageSettingsStore.KEY_GATE_ENABLED] ?: true,
                gateThreshold =
                    clampThreshold(
                        prefs[AiTriageSettingsStore.KEY_GATE_THRESHOLD] ?: DEFAULT_GATE_THRESHOLD
                    ),
                gateInterests = prefs[AiTriageSettingsStore.KEY_GATE_INTERESTS].orEmpty(),
                rankingSourceFactor =
                    clampFactor(prefs[AiTriageSettingsStore.KEY_RANK_SOURCE] ?: 1.0),
                rankingSignalFactor =
                    clampFactor(prefs[AiTriageSettingsStore.KEY_RANK_SIGNAL] ?: 1.0),
                rankingFactsFactor =
                    clampFactor(prefs[AiTriageSettingsStore.KEY_RANK_FACTS] ?: 1.0),
                rankingHypeFactor =
                    clampFactor(prefs[AiTriageSettingsStore.KEY_RANK_HYPE] ?: 1.0),
                rankingStoryFactor =
                    clampFactor(prefs[AiTriageSettingsStore.KEY_RANK_STORY] ?: 1.0),
                rankingHalfLifeHours =
                    clampHalfLife(
                        prefs[AiTriageSettingsStore.KEY_RANK_HALF_LIFE] ?: DEFAULT_HALF_LIFE_HOURS
                    ),
                dedupeEnabled = prefs[AiTriageSettingsStore.KEY_DEDUPE_ENABLED] ?: false,
                storyMarkSiblingsRead =
                    prefs[AiTriageSettingsStore.KEY_STORY_MARK_SIBLINGS_READ] ?: true,
            )
    }
}

@Singleton
class AiTriageSettingsStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    val settingsFlow: Flow<AiTriageSettings> =
        context.dataStore.data.map { prefs -> AiTriageSettings.fromPreferences(prefs) }

    suspend fun snapshot(): AiTriageSettings = settingsFlow.first()

    suspend fun setTriageEnabled(enabled: Boolean, nowMs: Long = System.currentTimeMillis()) {
        context.dataStore.edit { prefs ->
            prefs[KEY_TRIAGE_ENABLED] = enabled
            if (enabled && (prefs[KEY_TRIAGE_ENABLED_SINCE] ?: 0L) == 0L) {
                prefs[KEY_TRIAGE_ENABLED_SINCE] = nowMs
            }
        }
    }

    suspend fun saveBudgetAndTransport(
        monthlyBudgetUsd: Double,
        enforceBudgetOnManualSummaries: Boolean,
        useJevWhenOpenRouter: Boolean,
        triageFallbackModel: String,
        triageWifiOnly: Boolean,
        triageChargingOnly: Boolean,
    ) {
        context.dataStore.edit { prefs ->
            prefs[KEY_MONTHLY_BUDGET_USD] = AiTriageSettings.clampBudget(monthlyBudgetUsd)
            prefs[KEY_ENFORCE_BUDGET_MANUAL_SUMMARIES] = enforceBudgetOnManualSummaries
            prefs[KEY_USE_JEV] = useJevWhenOpenRouter
            prefs[KEY_FALLBACK_MODEL] = triageFallbackModel.trim()
            prefs[KEY_WIFI_ONLY] = triageWifiOnly
            prefs[KEY_CHARGING_ONLY] = triageChargingOnly
        }
    }

    suspend fun saveGateSettings(
        gateEnabled: Boolean,
        gateThreshold: Double,
        gateInterests: String,
    ) {
        context.dataStore.edit { prefs ->
            prefs[KEY_GATE_ENABLED] = gateEnabled
            prefs[KEY_GATE_THRESHOLD] = AiTriageSettings.clampThreshold(gateThreshold)
            prefs[KEY_GATE_INTERESTS] = AiTriageSettings.normalizeInterests(gateInterests)
        }
    }

    suspend fun saveRankingSettings(
        sourceFactor: Double,
        signalFactor: Double,
        factsFactor: Double,
        hypeFactor: Double,
        storyFactor: Double,
        halfLifeHours: Int,
    ) {
        context.dataStore.edit { prefs ->
            prefs[KEY_RANK_SOURCE] = AiTriageSettings.clampFactor(sourceFactor)
            prefs[KEY_RANK_SIGNAL] = AiTriageSettings.clampFactor(signalFactor)
            prefs[KEY_RANK_FACTS] = AiTriageSettings.clampFactor(factsFactor)
            prefs[KEY_RANK_HYPE] = AiTriageSettings.clampFactor(hypeFactor)
            prefs[KEY_RANK_STORY] = AiTriageSettings.clampFactor(storyFactor)
            prefs[KEY_RANK_HALF_LIFE] = AiTriageSettings.clampHalfLife(halfLifeHours)
        }
    }

    suspend fun resetRankingDefaults() {
        saveRankingSettings(
            sourceFactor = 1.0,
            signalFactor = 1.0,
            factsFactor = 1.0,
            hypeFactor = 1.0,
            storyFactor = 1.0,
            halfLifeHours = AiTriageSettings.DEFAULT_HALF_LIFE_HOURS,
        )
    }

    suspend fun saveDedupeSettings(
        dedupeEnabled: Boolean,
        storyMarkSiblingsRead: Boolean,
    ) {
        context.dataStore.edit { prefs ->
            prefs[KEY_DEDUPE_ENABLED] = dedupeEnabled
            prefs[KEY_STORY_MARK_SIBLINGS_READ] = storyMarkSiblingsRead
        }
    }

    companion object {
        val KEY_TRIAGE_ENABLED = booleanPreferencesKey("aiTriageEnabled")
        val KEY_TRIAGE_ENABLED_SINCE = longPreferencesKey("aiTriageEnabledSince")
        val KEY_MONTHLY_BUDGET_USD = doublePreferencesKey("aiMonthlyBudgetUsd")
        val KEY_ENFORCE_BUDGET_MANUAL_SUMMARIES =
            booleanPreferencesKey("aiEnforceBudgetOnManualSummaries")
        val KEY_USE_JEV = booleanPreferencesKey("aiUseJevWhenOpenRouter")
        val KEY_FALLBACK_MODEL = stringPreferencesKey("aiTriageFallbackModel")
        val KEY_WIFI_ONLY = booleanPreferencesKey("aiTriageWifiOnly")
        val KEY_CHARGING_ONLY = booleanPreferencesKey("aiTriageChargingOnly")
        val KEY_GATE_ENABLED = booleanPreferencesKey("aiGateEnabled")
        val KEY_GATE_THRESHOLD = doublePreferencesKey("aiGateThreshold")
        val KEY_GATE_INTERESTS = stringPreferencesKey("aiGateInterests")
        val KEY_RANK_SOURCE = doublePreferencesKey("aiRankSourceFactor")
        val KEY_RANK_SIGNAL = doublePreferencesKey("aiRankSignalFactor")
        val KEY_RANK_FACTS = doublePreferencesKey("aiRankFactsFactor")
        val KEY_RANK_HYPE = doublePreferencesKey("aiRankHypeFactor")
        val KEY_RANK_STORY = doublePreferencesKey("aiRankStoryFactor")
        val KEY_RANK_HALF_LIFE = intPreferencesKey("aiRankHalfLifeHours")
        val KEY_DEDUPE_ENABLED = booleanPreferencesKey("aiDedupeEnabled")
        val KEY_STORY_MARK_SIBLINGS_READ = booleanPreferencesKey("aiStoryMarkSiblingsRead")
    }
}
