package com.app.hihlo

import android.app.Activity
import android.app.Application
import android.content.Context
import androidx.lifecycle.LifecycleObserver
import androidx.lifecycle.ProcessLifecycleOwner
import com.app.hihlo.constant.IntentConstant
import com.app.hihlo.firebase.AppLifecycleTracker
import com.app.hihlo.utils.CustomRefreshHeader
import com.app.hihlo.utils.ProgressDialog
import com.scwang.smart.refresh.layout.SmartRefreshLayout

class HiHloApplication : Application(), LifecycleObserver {

    companion object {
        var appContext: Context? = null
        var isStackMode = false

        // Set global SmartRefreshLayout default header once for the whole app
        init {
            SmartRefreshLayout.setDefaultRefreshHeaderCreator { context, _ ->
                CustomRefreshHeader(context)
            }
        }
    }

    /**
     * Off the main thread: drop server-only secrets from stored sessions (HH-002) and delete
     * upload staging folders that no live job uses (HH-023). Failures are logged, not fatal,
     * because the app works without this cleanup.
     */
    private fun runStartupMaintenance() {
        val app = this
        Thread({
            runCatching { com.app.hihlo.utils.AccountSessionManager.scrubStoredSecrets(app) }
                .onFailure { android.util.Log.w("HiHloApplication", "Session scrub failed", it) }
            runCatching { com.app.hihlo.upload.PersistentMediaUploadManager.sweepOrphanJobs(app) }
                .onFailure { android.util.Log.w("HiHloApplication", "Upload folder sweep failed", it) }
        }, "hihlo-startup-maintenance").start()
    }

    override fun onCreate() {
        super.onCreate()
        appContext = this
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
        AppLifecycleTracker.init(this)
        runStartupMaintenance()

        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: android.os.Bundle?) {
                applyBlackSystemBars(activity)
            }

            override fun onActivityStarted(activity: Activity) {
                applyBlackSystemBars(activity)
            }

            override fun onActivityResumed(activity: Activity) {
                applyBlackSystemBars(activity)
            }

            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: android.os.Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}

            private fun applyBlackSystemBars(activity: Activity) {
                try {
                    activity.window.statusBarColor = android.graphics.Color.BLACK
                    activity.window.navigationBarColor = android.graphics.Color.BLACK
                    androidx.core.view.WindowInsetsControllerCompat(activity.window, activity.window.decorView).apply {
                        isAppearanceLightStatusBars = false
                        isAppearanceLightNavigationBars = false
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        })
    }
}


/**
 * Holds only a weak reference to the current [BaseNewActivity] screen, so a finished Activity can
 * be garbage-collected (HH-014). Callers must handle "no current Activity".
 */
object Global {
    private var activityRef: java.lang.ref.WeakReference<Activity>? = null
    var selectedLanguage: String? = IntentConstant.ENGLISH
    private var progressDialog: ProgressDialog? = null

    /** The current screen, or null if it was destroyed or none has been set. */
    val currentActivity: Activity?
        get() = activityRef?.get()?.takeUnless { it.isFinishing || it.isDestroyed }

    fun setActivity(activity: Activity) {
        if (activityRef?.get() !== activity) {
            // A dialog shown on the previous Activity must not outlive it.
            progressDialog?.dismiss()
            progressDialog = null
        }
        activityRef = java.lang.ref.WeakReference(activity)
    }

    fun setLanguage(language: String) {
        selectedLanguage = language
    }

    /** Resolves a string without needing an Activity. */
    fun string(resId: Int): String =
        (currentActivity ?: HiHloApplication.appContext)?.getString(resId).orEmpty()

    fun showProgress(visible: Boolean) {
        progressDialog?.dismiss()
        progressDialog = null
        if (visible) {
            val activity = currentActivity ?: return
            progressDialog = ProgressDialog(activity).also {
                it.setCancelable(false)
                it.show()
            }
        }
    }
}
