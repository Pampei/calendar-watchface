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
            val day = withContext(Dispatchers.IO) { CalendarData.loadToday(appContext) }
            val icon = Icon.createWithBitmap(RingRenderer.render(day.events, day.dayStart))
            val count = day.events.size
            val description = PlainComplicationText.Builder(
                text = if (count == 0) "Событий сегодня нет" else "$count событий сегодня",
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
        val sample = listOf(
            TodayEvent("Пример", 9L * h, 10L * h + 30 * 60_000L, 0xFF42A5F5.toInt()),
            TodayEvent("Пример", 11L * h + 30 * 60_000L, 12L * h + 30 * 60_000L, 0xFF66BB6A.toInt()),
            TodayEvent("Пример", 15L * h, 17L * h, 0xFFEC407A.toInt()),
        )
        val icon = Icon.createWithBitmap(RingRenderer.render(sample, 0L))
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
