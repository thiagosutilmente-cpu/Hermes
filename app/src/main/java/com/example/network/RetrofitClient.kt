package com.example.network

import android.content.Context
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

/**
 * RetrofitClient
 *
 * Cliente Singleton do Retrofit configurado para a VPS na Hostinger (187.77.248.73:8000).
 * Suporta atualização dinâmica de URL caso o IP ou domínio seja alterado nas configurações.
 */
object RetrofitClient {

    private const val TAG = "RetrofitClient"
    const val DEFAULT_BASE_URL = "http://187.77.248.73:8000/"

    private var currentBaseUrl = DEFAULT_BASE_URL
    private var cachedService: HostingerVpsApiService? = null

    private val loggingInterceptor = HttpLoggingInterceptor { message ->
        Log.d("OkHttp_Jarvis", message)
    }.apply {
        level = HttpLoggingInterceptor.Level.BASIC
        redactHeader("Authorization")
        redactHeader("X-Admin-Token")
        redactHeader("X-Admin-Key")
        redactHeader("X-Checkout-Token")
    }

    private val authInterceptor = okhttp3.Interceptor { chain ->
        val req = chain.request()
        val path = req.url.encodedPath
        val needsAdminAuth = path.startsWith("/api/admin/") ||
            path.startsWith("/api/meta-ads/") ||
            path.startsWith("/api/meta-organic/") ||
            path.startsWith("/api/marketing/") ||
            path.startsWith("/api/singularidade/") ||
            path.startsWith("/api/v1/financial/split/audit")
        val chosenTok = if (needsAdminAuth) {
            com.example.AdminSecurityManager.currentToken()
        } else {
            com.example.SubscriptionManager.getAuthToken()
        }
        val finalReq = if (!chosenTok.isNullOrBlank() && req.header("Authorization").isNullOrBlank()) {
            req.newBuilder().header("Authorization", "Bearer $chosenTok").build()
        } else {
            req
        }
        chain.proceed(finalReq)
    }

    private val latencyInterceptor = LatencyInterceptor(thresholdMs = 500L)
    private val retryInterceptor = RetryConnectionInterceptor()

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .addInterceptor(authInterceptor)
            .addInterceptor(retryInterceptor)
            .addInterceptor(latencyInterceptor)
            .addInterceptor(loggingInterceptor)
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(6, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    /**
     * Retorna a instância do serviço Retrofit para chamadas de API
     */
    fun getApiService(baseUrl: String? = null): HostingerVpsApiService {
        val targetUrl = sanitizeBaseUrl(baseUrl ?: currentBaseUrl)

        if (cachedService != null && targetUrl == currentBaseUrl) {
            return cachedService!!
        }

        currentBaseUrl = targetUrl

        val retrofit = Retrofit.Builder()
            .baseUrl(currentBaseUrl)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()

        val service = retrofit.create(HostingerVpsApiService::class.java)
        cachedService = service
        Log.i(TAG, "Retrofit inicializado apontando para: $currentBaseUrl")
        return service
    }

    /**
     * Atualiza a URL base da VPS dinamicamente (ex: se o usuário trocar IP nas configurações)
     */
    fun updateBaseUrl(newUrl: String) {
        val sanitized = sanitizeBaseUrl(newUrl)
        if (sanitized != currentBaseUrl) {
            currentBaseUrl = sanitized
            cachedService = null
        }
    }

    private fun sanitizeBaseUrl(url: String): String {
        var clean = url.trim()
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) {
            clean = "http://$clean"
        }
        if (!clean.endsWith("/")) {
            clean = "$clean/"
        }
        return clean
    }
}
