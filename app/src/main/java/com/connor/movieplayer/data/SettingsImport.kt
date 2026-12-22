package com.connor.movieplayer.data

import org.json.JSONObject

/**
 * Settings import: a settings bundle is a small JSON file with this
 * app's server-connection values, so first setup is one file open and
 * one approval tap instead of typing each value by hand. The file
 * lives in the synced settings folder and carries only the values the
 * settings page itself stores; nothing else about the app.
 *
 * Format (generic across apps, version 1):
 *
 *     {
 *       "appId": "com.connor.movieplayer",
 *       "formatVersion": 1,
 *       "fields": { "syncServerUrl": "https://…", … }
 *     }
 *
 * Field values are simple scalars (strings, booleans, numbers) and are
 * coerced to the strings the store writes. Fields this app does not
 * know are ignored by [apply] and reported as skipped by the caller,
 * so one bundle shape can carry a superset for several app versions.
 *
 * A bundle for another app is rejected outright: importing the wrong
 * app's file would silently write nonsense into the connection
 * sections.
 */
data class ImportBundle(
    val appId: String,
    val formatVersion: Int,
    val fields: Map<String, String>,
)

/** The file exists but is not a readable settings bundle. */
class InvalidBundleException(message: String) : Exception(message)

/** The bundle parses but belongs to a different app. */
class WrongAppException(val bundleAppId: String) : Exception(
    "This settings file is for $bundleAppId, not for this app."
)

object SettingsImport {

    const val FORMAT_VERSION = 1
    const val APP_ID = "com.connor.movieplayer"

    /** The settings-page fields this app consumes, grouped by the
     *  settings section each one belongs to. The import summary and
     *  the per-section connection tests are both driven from this. */
    val FIELD_SECTIONS: Map<String, String> = mapOf(
        "syncServerUrl" to "Playback sync",
        "syncUsername" to "Playback sync",
        "syncPassword" to "Playback sync",
        "catalogUrl" to "Downloads",
        "agentEndpointUrl" to "Ask agent",
        "agentToken" to "Ask agent",
        "brightnessHoldMs" to "Gestures",
    )

    /** Parses and validates bundle text. Throws [WrongAppException]
     *  for another app's bundle, [InvalidBundleException] for
     *  anything that is not a version-1 bundle at all. */
    fun parse(text: String): ImportBundle {
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw InvalidBundleException("Not a settings file: $e")
        }
        val appId = root.optString("appId", "")
        if (appId.isEmpty()) {
            throw InvalidBundleException("The settings file has no appId.")
        }
        if (appId != APP_ID) throw WrongAppException(appId)
        val version = root.optInt("formatVersion", -1)
        if (version != FORMAT_VERSION) {
            throw InvalidBundleException(
                "Unsupported settings format version: $version"
            )
        }
        val fieldsJson = root.optJSONObject("fields")
            ?: throw InvalidBundleException("The settings file has no fields object.")
        val fields = LinkedHashMap<String, String>()
        for (key in fieldsJson.keys()) {
            when (val value = fieldsJson.get(key)) {
                is String -> fields[key] = value
                is Boolean -> fields[key] = value.toString()
                is Int -> fields[key] = value.toString()
                is Long -> fields[key] = value.toString()
                is Double -> fields[key] = value.toString()
                else -> throw InvalidBundleException(
                    "Field \"$key\" is not a simple value."
                )
            }
        }
        return ImportBundle(appId, version, fields)
    }

    /** Writes every field the app knows into the same store methods
     *  the settings page uses (the password and token land
     *  Keystore-encrypted through the store), and returns the applied
     *  field names in bundle order. Unknown fields are skipped.
     *
     *  Secrets never pass through any visible state: the section UI
     *  shows field names only. */
    fun apply(bundle: ImportBundle, store: SettingsStore): List<String> {
        val applied = mutableListOf<String>()
        for ((name, value) in bundle.fields) {
            when (name) {
                "syncServerUrl" -> store.setApiBase(value.trim())
                "syncUsername" -> store.setSyncUsername(value.trim())
                "syncPassword" -> store.setSyncPassword(value)
                "catalogUrl" -> store.setCatalogUrl(value)
                "agentEndpointUrl" -> store.setAgentUrl(value)
                "agentToken" -> store.setAgentToken(value)
                "brightnessHoldMs" -> {
                    // A non-numeric value writes nothing and is not
                    // reported as applied; a numeric one lands
                    // clamped to the accepted range by the store.
                    val ms = value.trim().toLongOrNull() ?: continue
                    store.setBrightnessHoldMs(ms)
                }
                else -> continue
            }
            applied.add(name)
        }
        return applied
    }
    /**
     * Builds the bundle text for the store's current values: the
     * export half of the round trip [parse] and [apply] complete.
     * Every known field is written, the brightness hold duration as
     * a number, so a bundle exported from one device imports the
     * same values into another (or back into this one).
     */
    fun buildBundle(store: SettingsStore): String {
        val fields = JSONObject()
        fields.put("syncServerUrl", store.apiBase)
        fields.put("syncUsername", store.syncUsername)
        fields.put("syncPassword", store.syncPassword)
        fields.put("catalogUrl", store.catalogUrl)
        fields.put("agentEndpointUrl", store.agentUrl)
        fields.put("agentToken", store.agentToken)
        fields.put("brightnessHoldMs", store.brightnessHoldMs)
        val root = JSONObject()
        root.put("appId", APP_ID)
        root.put("formatVersion", FORMAT_VERSION)
        root.put("fields", fields)
        return root.toString()
    }
}

/** One post-import connection test outcome, shown verbatim: OK with
 *  the HTTP code, or the raw failure exactly as the probe produced
 *  it (the same text the section's own Test connection button shows). */
data class ImportSectionResult(
    val section: String,
    val ok: Boolean,
    val detail: String,
)
