package ru.pampei.caldatasrc

import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.PhotoImageComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar

class CalendarRingDataSourceService : SuspendingComplicationDataSourceService() {

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        if (request.complicationType != ComplicationType.PHOTO_IMAGE &&
            request.complicationType != ComplicationType.SMALL_IMAGE
        ) {
            return NoDataComplicationData()
        }
        val appContext = applicationContext
        android.util.Log.d("CalData", "ring: update request")
        return try {
            val now = System.currentTimeMillis()
            val window = withContext(Dispatchers.IO) { CalendarData.loadWindow(appContext, now) }
            if (window.events.isEmpty()) {
                return NoDataComplicationData()
            }
            val icon = Icon.createWithBitmap(
                RingRenderer.render(window.events, window.windowStart, window.windowEnd),
            )
            val description = PlainComplicationText.Builder(
                text = "${window.events.size} событий в ближайшие 12ч",
            ).build()
            buildImageData(request.complicationType, icon, description)
        } catch (e: SecurityException) {
            NoDataComplicationData()
        } catch (e: Exception) {
            NoDataComplicationData()
        }
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? {
        if (type != ComplicationType.PHOTO_IMAGE && type != ComplicationType.SMALL_IMAGE) return null
        val h = 3_600_000L
        val base = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val sample = listOf(
            TodayEvent("Пример", base + 9L * h, base + 10L * h + 30 * 60_000L, 0xFF42A5F5.toInt()),
            TodayEvent("Пример", base + 11L * h + 30 * 60_000L, base + 12L * h + 30 * 60_000L, 0xFF66BB6A.toInt()),
            TodayEvent("Пример", base + 15L * h, base + 17L * h, 0xFFEC407A.toInt()),
        )
        val icon = Icon.createWithBitmap(RingRenderer.render(sample, base + 8L * h, base + 20L * h))
        val description = PlainComplicationText.Builder(text = "Кольцо календаря").build()
        return buildImageData(type, icon, description)
    }

    private fun buildImageData(
        type: ComplicationType,
        icon: Icon,
        description: PlainComplicationText,
    ): ComplicationData = when (type) {
        ComplicationType.PHOTO_IMAGE -> PhotoImageComplicationData.Builder(
            photoImage = icon,
            contentDescription = description,
        ).build()

        ComplicationType.SMALL_IMAGE -> SmallImageComplicationData.Builder(
            smallImage = SmallImageFactory.create(icon),
            contentDescription = description,
        ).build()

        else -> NoDataComplicationData()
    }
}
