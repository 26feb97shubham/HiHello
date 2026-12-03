package com.app.hihlo.network_call

import com.app.hihlo.BuildConfig
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

object RetrofitBuilder {
    private const val BASE_URL = "https://hihlo.com/api/v1/"

    /**
     * App-wide base client. Every other client is derived from it with [OkHttpClient.newBuilder]
     * so they share one connection pool and dispatcher (HH-017).
     */
    val baseClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .addInterceptor(provideHeaderInterceptor())  // Attach header interceptor
            .addInterceptor(provideLoggingInterceptor()) // Attach logging interceptor
            .build()
    }

    private val client: OkHttpClient by lazy {
        baseClient.newBuilder()
            .addInterceptor(TokenInterceptor())          // Attach token interceptor (new)
            .build()
    }

    private val retrofit: Retrofit by lazy {
        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }

    val apiService: ApiService by lazy {
        retrofit.create(ApiService::class.java)
    }

    private fun provideHeaderInterceptor(): Interceptor {
        return Interceptor { chain ->
            val request = chain.request().newBuilder()
            request.addHeader("Accept", "application/json")
            request.addHeader("Content-Type", "application/json")
            chain.proceed(request.build())
        }
    }

    private fun provideLoggingInterceptor(): HttpLoggingInterceptor {
        return HttpLoggingInterceptor().apply {
            // Never log request/response bodies or authorization headers in production.
            // BASIC metadata is enabled only for debug builds.
            level = if (BuildConfig.DEBUG) HttpLoggingInterceptor.Level.BASIC else HttpLoggingInterceptor.Level.NONE
            redactHeader("Authorization")
        }
    }

}