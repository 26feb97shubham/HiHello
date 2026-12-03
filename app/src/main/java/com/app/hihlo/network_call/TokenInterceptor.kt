package com.app.hihlo.network_call

import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import com.app.hihlo.BuildConfig
import com.app.hihlo.HiHloApplication
import com.app.hihlo.utils.SessionManager
import okhttp3.Interceptor
import okhttp3.Response
import org.json.JSONObject

class TokenInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val response = chain.proceed(request)
        val path = request.url.encodedPath

        // Swipe-to-delete on the notification screen handles its own errors (it restores the row),
        // so don't show the raw server message ("not available or already deleted") on top of it.
        val handlesOwnErrors = path.endsWith("notification-delete")

        if (!handlesOwnErrors && (response.code == 404||response.code == 402 || response.code==400|| response.code==403)) {
            // Error bodies are small JSON; cap the copy so a large body is never buffered (HH-033).
            val responseBody = response.peekBody(MAX_ERROR_BODY_BYTES)
            val rawJson = responseBody.string()

            val message = try {
                val jsonObject = JSONObject(rawJson)
                jsonObject.optString("message", "Something went wrong")
            } catch (e: org.json.JSONException) {
                "Something went wrong"
            }

            val appContext = HiHloApplication.appContext
            if (appContext != null) {
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(appContext, message, Toast.LENGTH_LONG).show()
                }
            }
        } else if (response.code == 401/*||response.code == 500*/) {
            // Exact endpoint names, not a substring match: "status" used to match five unrelated
            // endpoints, so an expired session on those screens never logged out (HH-012).
            val ignored = UNAUTHORIZED_IGNORED_ENDPOINTS.any { path.endsWith("/$it") }
            if (ignored) {
                if (BuildConfig.DEBUG) Log.d("TokenInterceptor", "Ignoring 401 from: $path")
                return response
            }
            HiHloApplication.appContext?.let { SessionManager.onUnauthorized(it) }
        }
        else if (response.code==502||response.code==429){
            val appContext = HiHloApplication.appContext
            if (appContext != null) {
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(appContext, "There is some technical glitch. Internet connection may be interrupted. Please try again later!", Toast.LENGTH_LONG).show()
                }
            }
        }


        if (response.code == 500 && BuildConfig.DEBUG) {
            Log.e("TokenInterceptor", "Server error 500 occurred")
        }

        return response
    }

    companion object {
        private const val MAX_ERROR_BODY_BYTES = 64L * 1024L

        /**
         * Background pings whose 401 must not sign the user out. Everything else that returns
         * 401 ends the session through [SessionManager].
         */
        private val UNAUTHORIZED_IGNORED_ENDPOINTS = setOf(
            "coin-details",
            "live-status",
            "update-call-status",
        )
    }
}
