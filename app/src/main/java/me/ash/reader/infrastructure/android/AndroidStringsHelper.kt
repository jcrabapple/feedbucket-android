package me.ash.reader.infrastructure.android

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import me.ash.reader.ui.ext.formatAsString
import java.util.*
import javax.inject.Inject

class AndroidStringsHelper @Inject constructor(
    @ApplicationContext
    private val context: Context,
) {

    fun getString(resId: Int, vararg formatArgs: Any) = context.getString(resId, *formatArgs)

    fun getQuantityString(resId: Int, quantity: Int, vararg formatArgs: Any) =
        context.resources.getQuantityString(resId, quantity, *formatArgs)

    fun formatAsString(
        date: Date?,
        onlyHourMinute: Boolean? = false,
        atHourMinute: Boolean? = false,
    ) = date?.formatAsString(context, onlyHourMinute, atHourMinute)

    /**
     * Compact timestamp for non-chronological streams (where date headers are
     * suppressed): time-only for today, "Yesterday" for yesterday, and medium
     * date (e.g. "Dec 3, 2026") for older items.
     */
    fun formatCompactDateOrTime(date: Date?): String? {
        if (date == null) return null
        val dayLabel = date.formatAsString(context, onlyHourMinute = false, atHourMinute = false)
        return when (dayLabel) {
            context.getString(me.ash.reader.R.string.today) ->
                date.formatAsString(context, onlyHourMinute = true, atHourMinute = false)
            context.getString(me.ash.reader.R.string.yesterday) -> dayLabel
            else -> java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, Locale.getDefault()).format(date)
        }
    }
}
