package com.app.hihlo.preferences

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.util.Log
import com.app.hihlo.HiHloApplication

/**
 * Small persisted copy of the media-editor selection kept in [UserPreference] (HH-022).
 *
 * The values used to live only in static fields, so after process death the restored editor
 * showed nothing. Reads happen once, when [UserPreference] is first used; writes use apply().
 * If the Application context is not available yet, it behaves like the old in-memory fields.
 */
internal object MediaSelectionStore {
    private const val TAG = "MediaSelectionStore"
    private const val PREFS = "media_selection"
    private const val LIST_SEPARATOR = "\n"

    private val prefs: SharedPreferences?
        get() = HiHloApplication.appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getString(key: String, default: String): String = prefs?.getString(key, default) ?: default
    fun putString(key: String, value: String) { prefs?.edit()?.putString(key, value)?.apply() }

    fun getInt(key: String, default: Int): Int = prefs?.getInt(key, default) ?: default
    fun putInt(key: String, value: Int) { prefs?.edit()?.putInt(key, value)?.apply() }

    fun getLong(key: String, default: Long): Long = prefs?.getLong(key, default) ?: default
    fun putLong(key: String, value: Long) { prefs?.edit()?.putLong(key, value)?.apply() }

    fun getUri(key: String): Uri =
        prefs?.getString(key, null)?.takeIf { it.isNotEmpty() }?.let(Uri::parse) ?: Uri.EMPTY

    fun putUri(key: String, value: Uri) {
        keepAccess(value)
        prefs?.edit()?.putString(key, if (value == Uri.EMPTY) "" else value.toString())?.apply()
    }

    fun getUriList(key: String): MutableList<Uri> =
        prefs?.getString(key, null)
            ?.split(LIST_SEPARATOR)
            ?.filter { it.isNotEmpty() }
            ?.map(Uri::parse)
            ?.toMutableList()
            ?: mutableListOf()

    fun putUriList(key: String, value: List<Uri>) {
        value.forEach(::keepAccess)
        prefs?.edit()?.putString(key, value.joinToString(LIST_SEPARATOR))?.apply()
    }

    /**
     * Picker grants normally end with the process. Ask to keep read access where the provider
     * allows it (the system photo picker and document providers do); others refuse, and then
     * the restored URI may not open, which is the same as before this change.
     */
    private fun keepAccess(uri: Uri) {
        if (uri.scheme != "content") return
        val context = HiHloApplication.appContext ?: return
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            Log.d(TAG, "Provider does not allow persistable access for this URI")
        }
    }
}
