package com.connor.movieplayer.ui

/** Manual navigation back-stack entry. */
sealed class Screen {
    /** Home pager: Recents (page 0) + Folders (page 1). */
    data object Home : Screen()

    /** Browse a folder. [childPath] is the list of sub-folder names below [rootName]. */
    data class Browse(
        val rootUri: String,
        val rootName: String,
        val childPath: List<String> = emptyList()
    ) : Screen() {
        val displayName: String
            get() = if (childPath.isEmpty()) rootName else childPath.last()
        val breadcrumb: List<String>
            get() = listOf(rootName) + childPath
    }

    data class Player(val uri: String, val title: String) : Screen()

    data object Settings : Screen()
}
