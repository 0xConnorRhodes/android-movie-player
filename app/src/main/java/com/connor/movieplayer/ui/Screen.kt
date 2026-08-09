package com.connor.movieplayer.ui

/** Manual navigation back-stack entry. */
sealed class Screen {
    /** Home pager: Recents (page 0) + Folders (page 1). */
    data object Home : Screen()

    data class Player(val uri: String, val title: String) : Screen()

    data object Settings : Screen()
}

/**
 * Folder location for the Home Folders tab (not a nav destination — browsing
 * stays inside the pager so Recents ↔ Folders swipe still works).
 */
data class BrowseTarget(
    val rootUri: String,
    val rootName: String,
    val childPath: List<String> = emptyList()
) {
    val displayName: String
        get() = if (childPath.isEmpty()) rootName else childPath.last()
    val breadcrumb: List<String>
        get() = listOf(rootName) + childPath
}
