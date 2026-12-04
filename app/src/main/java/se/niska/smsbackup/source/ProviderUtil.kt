package se.niska.smsbackup.source

import android.content.ContentResolver
import android.net.Uri
import android.provider.BaseColumns

/** Highest `_id` of a provider table, or 0 when the table is empty. */
internal fun maxId(resolver: ContentResolver, uri: Uri): Long =
    resolver.query(uri, arrayOf(BaseColumns._ID), null, null, "${BaseColumns._ID} DESC")?.use { c ->
        if (c.moveToFirst()) c.getLong(0) else 0L
    } ?: 0L

/** Number of rows with `_id` greater than [afterId]. */
internal fun countAfter(resolver: ContentResolver, uri: Uri, afterId: Long): Int =
    resolver.query(uri, arrayOf(BaseColumns._ID), "${BaseColumns._ID} > ?", arrayOf(afterId.toString()), null)
        ?.use { it.count } ?: 0
