package me.ash.reader.domain.model.triage

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * T1/T23 (SPEC-TRIAGE-v1) — clustered multi-source news story overlay.
 * Non-destructive (D13): underlying `article` rows remain untouched.
 */
@Entity(
    tableName = "story",
    indices = [Index("updatedAt")],
)
data class Story(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo
    val title: String,
    @ColumnInfo
    val createdAt: Long,
    @ColumnInfo
    val updatedAt: Long,
)
