package com.connor.movieplayer.data

/** The sync server credentials the user entered once in Settings.
 *  [password] is the plaintext value in memory only; at rest it is
 *  stored Keystore-encrypted (see SettingsStore). */
data class SyncCredentials(
    val username: String,
    val password: String,
)
