package com.connor.movieplayer.data

/**
 * The user's theme choice. [SYSTEM] follows the device theme and is the
 * default, so an existing install behaves exactly as before. [LIGHT] and
 * [DARK] pin the app regardless of the system theme. The video player
 * stays dark in every mode.
 */
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK;

    /** Whether the app renders dark under this choice. */
    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }

    companion object {
        /** The stored value, or [SYSTEM] for a missing or unknown one. */
        fun fromStored(raw: String?): ThemeMode =
            entries.firstOrNull { it.name == raw } ?: SYSTEM
    }
}
