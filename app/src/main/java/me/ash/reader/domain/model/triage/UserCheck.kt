package me.ash.reader.domain.model.triage

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * T1/T20 (SPEC-TRIAGE-v1) — user-defined custom check (up to 10) piggybacked
 * onto the single Gate Jev call (T21).
 *
 * [fingerprint] hashes semantic fields (`kind`, `question`, `lowLabel`,
 * `highLabel`, `levels`, `optionsJson`); cosmetic edits keep existing answers,
 * while semantic edits invalidate stale answers.
 */
@Entity(tableName = "user_check")
data class UserCheck(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo
    val name: String,
    @ColumnInfo
    val iconKey: String,
    @ColumnInfo
    val kind: String,
    @ColumnInfo
    val question: String,
    @ColumnInfo
    val lowLabel: String? = null,
    @ColumnInfo
    val highLabel: String? = null,
    @ColumnInfo
    val levels: Int? = null,
    @ColumnInfo
    val optionsJson: String? = null,
    @ColumnInfo(defaultValue = "'high_good'")
    val colorScheme: String = COLOR_HIGH_GOOD,
    @ColumnInfo(defaultValue = "1")
    val enabled: Boolean = true,
    @ColumnInfo(defaultValue = "0")
    val position: Int = 0,
    @ColumnInfo
    val fingerprint: String,
    @ColumnInfo
    val createdAt: Long,
) {
    companion object {
        const val KIND_YESNO = "yesno"
        const val KIND_SCALE = "scale"
        const val KIND_CHOICE = "choice"

        const val COLOR_SIDES = "sides"
        const val COLOR_HIGH_GOOD = "high_good"
        const val COLOR_LOW_GOOD = "low_good"

        const val MAX_CHECKS = 10
        const val APPLIES_THRESHOLD = 0.5
    }
}
