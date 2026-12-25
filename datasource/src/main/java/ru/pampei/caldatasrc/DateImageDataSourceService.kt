package ru.pampei.caldatasrc

import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DateImageDataSourceService : SuspendingComplicationDataSourceService() {

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        if (request.complicationType != ComplicationType.SMALL_IMAGE) {
            return NoDataComplicationData()
        }
        val appContext = applicationContext
        return try {
            val text = withContext(Dispatchers.IO) {
                SimpleDateFormat("EEE d.MM", Locale.getDefault()).format(Date())
            }
            android.util.Log.d("CalData", "date image: '$text'")
            ComplicationRefresh.scheduleNextMidnight(appContext)
            val icon = Icon.createWithBitmap(DateRenderer.render(appContext, text))
            SmallImageComplicationData.Builder(
                smallImage = SmallImageFactory.create(icon),
                contentDescription = PlainComplicationText.Builder(text = text).build(),
            ).build()
        } catch (e: Exception) {
            NoDataComplicationData()
        }
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? {
        if (type != ComplicationType.SMALL_IMAGE) return null
        val icon = Icon.createWithBitmap(DateRenderer.render(applicationContext, "чт 26.09"))
        return SmallImageComplicationData.Builder(
            smallImage = SmallImageFactory.create(icon),
            contentDescription = PlainComplicationText.Builder(text = "Дата").build(),
        ).build()
    }
}
