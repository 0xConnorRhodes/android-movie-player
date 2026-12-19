package com.connor.movieplayer.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Folders the user starred, per device. Keyed by the folder's relpath
 * under the library root ("My Course", "Courses/Lecture 01"), the same
 * path shape the catalog uses, so a star survives navigation, restart,
 * and catalog refreshes alike. Local-only on purpose: the star marks
 * where Connor currently is in a course on this device.
 */
class StarredFolders(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("movie_starred_folders", Context.MODE_PRIVATE)

    private val _stars = MutableStateFlow<Set<String>>(load())
    val stars: StateFlow<Set<String>> = _stars

    fun isStarred(folderRelpath: String): Boolean =
        _stars.value.contains(key(folderRelpath))

    /** Toggles [folderRelpath]; returns the new state (true = starred). */
    fun toggle(folderRelpath: String): Boolean {
        val k = key(folderRelpath)
        val next = _stars.value.toMutableSet()
        val starred = if (next.remove(k)) false else next.add(k)
        prefs.edit { putStringSet(STAR_KEY, next) }
        _stars.value = next
        return starred
    }

    private fun load(): Set<String> =
        prefs.getStringSet(STAR_KEY, emptySet()).orEmpty().toSet()

    private fun key(folderRelpath: String): String = folderRelpath.trim().trim('/')

    private companion object {
        const val STAR_KEY = "starred"
    }
}
