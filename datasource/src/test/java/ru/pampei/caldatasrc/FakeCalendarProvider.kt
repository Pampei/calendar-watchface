package ru.pampei.caldatasrc

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri

/**
 * Minimal in-memory ContentProvider for unit tests covering both WCS
 * (`com.google.android.wearable.provider.calendar`) and system
 * (`com.android.calendar`) calendar queries.
 */
class FakeCalendarProvider : ContentProvider() {

    var queryHandler: (
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ) -> Cursor? = { _, _, _, _, _ -> MatrixCursor(emptyArray()) }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = queryHandler(uri, projection, selection, selectionArgs, sortOrder)

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}
