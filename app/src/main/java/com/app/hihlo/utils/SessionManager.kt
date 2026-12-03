package com.app.hihlo.utils

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.app.hihlo.preferences.FCM_TOKEN
import com.app.hihlo.preferences.IS_LOGIN
import com.app.hihlo.preferences.Preferences
import com.app.hihlo.preferences.SAVED_ACCOUNTS_LIST
import com.app.hihlo.ui.signUpToHome.SignupFlowActivity
import com.app.hihlo.upload.PersistentMediaUploadManager
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single place that ends a session after the server answers 401 (HH-012).
 *
 * - Runs at most once at a time, however many requests fail together.
 * - Does nothing when no one is signed in (for example a wrong password on the sign-in screen).
 * - Works on the main thread, never on an OkHttp thread.
 */
object SessionManager {

    /** Value of [IS_LOGIN] while a user is signed in. */
    private const val LOGGED_IN = "2"

    private val handlingUnauthorized = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())

    fun isLoggedIn(context: Context): Boolean =
        Preferences.getStringPreference(context, IS_LOGIN) == LOGGED_IN

    fun onUnauthorized(context: Context) {
        val app = context.applicationContext
        if (!isLoggedIn(app)) return
        if (!handlingUnauthorized.compareAndSet(false, true)) return
        mainHandler.post {
            try {
                // Same behaviour as before: only sign out while the user can see it happen.
                if (isLoggedIn(app) && AgoraUtils.isAppOnForeground(app)) {
                    Toast.makeText(app, "Session expired. Please log in.", Toast.LENGTH_SHORT).show()
                    PersistentMediaUploadManager.cancelAll(app)
                    Preferences.removeAllPreferencesExcept(app, listOf(FCM_TOKEN, SAVED_ACCOUNTS_LIST))
                    Preferences.setStringPreference(app, IS_LOGIN, "0")
                    app.startActivity(
                        Intent(app, SignupFlowActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK
                        }
                    )
                }
            } finally {
                handlingUnauthorized.set(false)
            }
        }
    }
}
