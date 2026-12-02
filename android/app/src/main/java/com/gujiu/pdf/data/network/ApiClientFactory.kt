package com.gujiu.pdf.data.network

import com.gujiu.pdf.BuildConfig
import com.gujiu.pdf.data.auth.CredentialStore
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

class ApiClientFactory(private val credentialStore: CredentialStore) {
    @Volatile private var cachedBaseUrl: String? = null
    @Volatile private var cachedService: ApiService? = null

    private val loginClient = OkHttpClient.Builder()
        .retryOnConnectionFailure(true)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val client = loginClient.newBuilder()
        .addInterceptor { chain ->
            val token = credentialStore.token
            val builder = chain.request().newBuilder()
            if (BuildConfig.APP_CLIENT_TOKEN.isNotBlank()) {
                builder.header("X-App-Token", BuildConfig.APP_CLIENT_TOKEN)
            }
            if (BuildConfig.APP_UPLOAD_TOKEN.isNotBlank()) {
                builder.header("X-App-Upload-Token", BuildConfig.APP_UPLOAD_TOKEN)
            }
            if (!token.isNullOrBlank()) {
                builder
                    .header("Authorization", "Bearer $token")
            }
            chain.proceed(builder.build())
        }
        .build()

    @Synchronized
    fun service(): ApiService {
        val baseUrl = credentialStore.serverUrl
        val existing = cachedService
        if (existing != null && cachedBaseUrl == baseUrl) return existing

        return createService(baseUrl, client).also {
            cachedBaseUrl = baseUrl
            cachedService = it
        }
    }

    fun loginService(baseUrl: String): ApiService = createService(baseUrl, loginClient)

    private fun createService(baseUrl: String, client: OkHttpClient): ApiService =
        Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(ApiService::class.java)

    @Synchronized
    fun invalidate() {
        cachedBaseUrl = null
        cachedService = null
    }
}
