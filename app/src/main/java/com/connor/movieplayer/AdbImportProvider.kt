package com.connor.movieplayer

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.util.Log
import com.connor.movieplayer.data.AdbImport
import com.connor.movieplayer.data.SettingsImport
import com.connor.movieplayer.ui.RealImportTester
import kotlinx.coroutines.runBlocking

/**
 * The ADB settings-import surface that can verify its caller: a
 * content provider call carries the sender's Binder uid, so only the
 * adb shell (or root via su) may import — every other app is refused
 * in one line, no state read. With the grant armed
 * ([AdbImport.approved]) a valid blob applies and the sections are
 * probed, all without any UI. Both the return bundle (which
 * `adb shell content call` prints) and logcat tag AdbSettingsImport
 * carry the outcome:
 *
 *     adb shell content call --uri content://com.connor.movieplayer.adbimport \
 *         --method import --extra blob:s:'<json>'
 *
 * Result bundle: result=applied|rejected, reason=… (when rejected),
 * fields=… (sorted names), test.<section>=ok|fail.
 *
 * Without the grant the refusal names it (result=rejected
 * reason=needs_grant); the consent path is the activity (or the
 * in-app import section). No query/type/insert/update/delete support:
 * call() is the whole surface.
 */
class AdbImportProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val result = Bundle()
        val uid = Binder.getCallingUid()
        if (!AdbImport.isAdbCaller(uid)) {
            Log.w(AdbImport.TAG, "RESULT REJECTED reason=caller_not_adb uid=$uid")
            result.putString("result", "rejected")
            result.putString("reason", "caller_not_adb")
            return result
        }
        if (method != "import") {
            Log.w(AdbImport.TAG, "RESULT REJECTED reason=unknown_method")
            result.putString("result", "rejected")
            result.putString("reason", "unknown_method")
            return result
        }
        val blobText = extras?.getString("blob")
            ?: arg?.takeIf { it.isNotBlank() }

        return when (val gate = AdbImport.gate(true, blobText, AdbImport.approved(requireContext()))) {
            is AdbImport.Gate.Refused -> {
                Log.w(AdbImport.TAG, "RESULT REJECTED reason=${gate.reason}")
                result.putString("result", "rejected")
                result.putString("reason", gate.reason)
                result
            }
            is AdbImport.Gate.Confirm -> {
                // Unreachable from the provider (verified callers without
                // the grant get needs_grant); guarded anyway.
                Log.w(AdbImport.TAG, "RESULT REJECTED reason=needs_grant")
                result.putString("result", "rejected")
                result.putString("reason", "needs_grant")
                result
            }
            is AdbImport.Gate.Ready -> {
                // The provider binds during app start: a call can land
                // before onCreate finished wiring the stores. Wait for
                // it (a second call, or anything touching the app since,
                // has it done already).
                val app = requireContext().applicationContext as App
                if (!App.awaitInit()) {
                    Log.w(AdbImport.TAG, "RESULT REJECTED reason=app_init_timeout")
                    result.putString("result", "rejected")
                    result.putString("reason", "app_init_timeout")
                    return result
                }
                val store = app.settings
                // Binder thread: blocking here is fine (the shell command
                // waits for the probes to finish and prints the result).
                val applied = runBlocking {
                    val names = SettingsImport.apply(gate.bundle, store)
                    val tests = RealImportTester.run(store, names)
                    for (t in tests) {
                        Log.i(AdbImport.TAG, "TEST ${t.section} ${if (t.ok) "ok" else "fail"}")
                        result.putString("test.${t.section}", if (t.ok) "ok" else "fail")
                    }
                    names
                }
                Log.i(
                    AdbImport.TAG,
                    // sorted: JSON field order is not stable across devices
                    "RESULT APPLIED fields=" + applied.sorted().joinToString(",").ifEmpty { "-" },
                )
                result.putString("result", "applied")
                result.putString("fields", applied.sorted().joinToString(",").ifEmpty { "-" })
                result
            }
        }
    }

    // No storage surface: call() is the whole API.
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
