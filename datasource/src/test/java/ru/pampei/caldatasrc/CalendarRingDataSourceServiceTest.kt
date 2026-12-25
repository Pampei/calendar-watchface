package ru.pampei.caldatasrc

import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.PhotoImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CalendarRingDataSourceServiceTest {

    private lateinit var wcsProvider: FakeCalendarProvider
    private lateinit var sysProvider: FakeCalendarProvider

    @Before
    fun setUp() {
        wcsProvider = registerProvider("com.google.android.wearable.provider.calendar")
        sysProvider = registerProvider("com.android.calendar")
    }

    private fun registerProvider(authority: String): FakeCalendarProvider {
        val info = ProviderInfo().apply { this.authority = authority }
        return Robolectric.buildContentProvider(FakeCalendarProvider::class.java)
            .create(info)
            .get()
    }

    private fun emptyWcsCursor(): MatrixCursor =
        MatrixCursor(arrayOf("title", "begin", "end", "eventColor", "allDay", "calendar_id"))

    private fun emptySysCursor(): MatrixCursor =
        MatrixCursor(arrayOf("title", "dtstart", "dtend", "eventColor", "allDay", "calendar_id"))

    @Test
    fun emptyWindowReturnsNoDataComplicationDataForSmallAndPhotoImage() = runBlocking {
        wcsProvider.queryHandler = { _, _, _, _, _ -> emptyWcsCursor() }
        sysProvider.queryHandler = { _, _, _, _, _ -> emptySysCursor() }

        val service = Robolectric.buildService(CalendarRingDataSourceService::class.java).create().get()

        val smallResult = service.onComplicationRequest(
            ComplicationRequest(1, ComplicationType.SMALL_IMAGE, true),
        )
        assertTrue(
            "Expected NoDataComplicationData for empty SMALL_IMAGE, got $smallResult",
            smallResult is NoDataComplicationData,
        )

        val photoResult = service.onComplicationRequest(
            ComplicationRequest(1, ComplicationType.PHOTO_IMAGE, true),
        )
        assertTrue(
            "Expected NoDataComplicationData for empty PHOTO_IMAGE, got $photoResult",
            photoResult is NoDataComplicationData,
        )
    }

    @Test
    fun nonEmptyWindowReturnsImageComplicationData() = runBlocking {
        val now = System.currentTimeMillis()
        wcsProvider.queryHandler = { _, _, _, _, _ ->
            emptyWcsCursor().apply {
                addRow(arrayOf("Standup", now + 30 * 60_000L, now + 60 * 60_000L, 0, 0, 1L))
            }
        }
        sysProvider.queryHandler = { _, _, _, _, _ -> emptySysCursor() }

        val service = Robolectric.buildService(CalendarRingDataSourceService::class.java).create().get()

        val smallResult = service.onComplicationRequest(
            ComplicationRequest(1, ComplicationType.SMALL_IMAGE, true),
        )
        assertTrue(
            "Expected SmallImageComplicationData, got $smallResult",
            smallResult is SmallImageComplicationData,
        )

        val photoResult = service.onComplicationRequest(
            ComplicationRequest(1, ComplicationType.PHOTO_IMAGE, true),
        )
        assertTrue(
            "Expected PhotoImageComplicationData, got $photoResult",
            photoResult is PhotoImageComplicationData,
        )
    }

    @Test
    fun unsupportedTypeReturnsNoDataComplicationData() = runBlocking {
        val service = Robolectric.buildService(CalendarRingDataSourceService::class.java).create().get()
        val result = service.onComplicationRequest(
            ComplicationRequest(1, ComplicationType.SHORT_TEXT, true),
        )
        assertTrue(result is NoDataComplicationData)
    }
}
