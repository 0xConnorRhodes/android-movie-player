package com.connor.movieplayer.ui

/**
 * Pure helpers behind the Folders-tab rename flow (long-press → fold-out
 * menu → Rename), modeled on the Notes app's RenameDialog: the editable
 * field holds the name without its extension; the extension is a fixed
 * suffix for files. Split into a plain object with no android.* imports so
 * the splitting/validation rules get plain-JVM unit tests.
 */
/** Result of a rename op: [Ok] renamed the file on disk; [Blocked] changed
 *  nothing and carries the reason shown inline in the dialog. */
internal sealed interface RenameResult {
    object Ok : RenameResult
    data class Blocked(val message: String) : RenameResult
}

internal object RenameSupport {

    /** Editable base of [name]: everything before the final '.' for files
     *  with an extension, the whole name for folders and extensionless
     *  files. A leading dot is part of the name (".hidden" stays whole). */
    fun baseName(name: String, isFile: Boolean): String {
        if (!isFile) return name
        val dot = name.lastIndexOf('.')
        return if (dot > 0) name.substring(0, dot) else name
    }

    /** Fixed extension including the dot, empty for folders / no extension. */
    fun extensionOf(name: String, isFile: Boolean): String {
        if (!isFile) return ""
        val dot = name.lastIndexOf('.')
        return if (dot > 0) name.substring(dot) else ""
    }

    /** Live validation: why [base] is not submittable, or null when valid. */
    fun validationError(base: String): String? = when {
        base.isBlank() -> "Name cannot be empty"
        base.contains('/') -> "A name cannot contain '/'"
        else -> null
    }

    /** Editable base + fixed extension → full on-disk name. */
    fun buildName(base: String, extension: String): String = base.trim() + extension
}
