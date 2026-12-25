package ru.pampei.caldatasrc

import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.Locale

class NextEventDataSourceService : SuspendingComplicationDataSourceService() {

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        if (request.complicationType != ComplicationType.SHORT_TEXT) {
            return NoDataComplicationData()
        }
        val appContext = applicationContext
        return try {
            val now = System.currentTimeMillis()
            val window = withContext(Dispatchers.IO) { CalendarData.loadWindow(appContext, now) }
            val next = CalendarData.findNextEvent(window.events, now) ?: return NoDataComplicationData()

            val time = DateFormat.getTimeInstance(DateFormat.SHORT, Locale.getDefault())
                .format(Date(next.start))
            val maxLen = 16
            val title = if (next.title.length > maxLen) {
                next.title.take(maxLen - 1) + "…"
            } else {
                next.title
            }
            val text = if (title.isEmpty()) time else "$time $title"
            val plain = PlainComplicationText.Builder(text = text).build()
            ShortTextComplicationData.Builder(
                text = plain,
                contentDescription = PlainComplicationText.Builder(
                    text = "Следующее событие: $text",
                ).build(),
            ).build()
        } catch (e: SecurityException) {
            NoDataComplicationData()
        } catch (e: Exception) {
            NoDataComplicationData()
        }
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? {
        if (type != ComplicationType.SHORT_TEXT) return null
        val plain = PlainComplicationText.Builder(text = "14:30 Встреча").build()
        return ShortTextComplicationData.Builder(
            text = plain,
            contentDescription = plain,
        ).build()
    }
}
