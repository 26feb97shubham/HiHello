package com.app.hihlo.base

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.ViewModel
import com.app.hihlo.BuildConfig
import com.app.hihlo.utils.ErrorUtil
import com.app.hihlo.Global
import com.app.hihlo.R
import com.app.hihlo.connection.ApiServices

open class BaseViewModel : ViewModel() {

    // One shared Retrofit instance for every BaseViewModel instead of a new client per ViewModel (HH-017).
    val apiService: ApiServices get() = sharedApiService

    companion object {
        private val sharedApiService: ApiServices by lazy {
            ApiServices.create(BuildConfig.BASE_URL_API)
        }
    }

    fun onError(throwable: Throwable) {
        showLoading(false)
        ErrorUtil.handlerGeneralError(Global.currentActivity ?: com.app.hihlo.HiHloApplication.appContext, throwable)
    }

    fun showLoading(visible: Boolean) {
        Global.showProgress(visible)
    }

    fun showToast(message: String) {
        val activity = Global.currentActivity
        if (activity == null) {
            com.app.hihlo.HiHloApplication.appContext?.let {
                Toast.makeText(it, message, Toast.LENGTH_SHORT).show()
            }
            return
        }
        val parent = activity.findViewById<ViewGroup>(android.R.id.content)
        val layout: View =
            activity.layoutInflater.inflate(R.layout.long_toast, parent, false)

        val text = layout.findViewById<TextView>(R.id.tv_toast)
        text.text = message

        Toast(activity).apply {
            duration = Toast.LENGTH_SHORT
            view = layout
            show()
        }
    }
}