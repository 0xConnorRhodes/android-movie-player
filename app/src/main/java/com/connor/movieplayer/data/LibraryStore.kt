package com.connor.movieplayer.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.edit

class LibraryStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("movie_library", Context.MODE_PRIVATE)
    private val resolver = context.applicationContext.contentResolver

    fun roots(): List<String> =
        prefs.getStringSet(KEY_ROOTS, emptySet())!!.sorted()

    fun add(uri: Uri) {
        // Persist both read and write so long-press delete works inside the tree.
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            resolver.takePersistableUriPermission(uri, flags)
        } catch (_: SecurityException) {
            try {
                resolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
            }
        }
        val set = roots().toMutableSet()
        set.add(uri.toString())
        prefs.edit { putStringSet(KEY_ROOTS, set) }
    }

    fun remove(uri: String) {
        val set = roots().toMutableSet()
        if (set.remove(uri)) prefs.edit { putStringSet(KEY_ROOTS, set) }
        listOf(
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        ).forEach { flag ->
            try {
                resolver.releasePersistableUriPermission(Uri.parse(uri), flag)
            } catch (_: SecurityException) {
            }
        }
    }

    companion object {
        private const val KEY_ROOTS = "roots"
    }
}
