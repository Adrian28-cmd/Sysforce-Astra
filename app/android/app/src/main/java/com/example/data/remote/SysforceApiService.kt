package com.example.data.remote

import com.example.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Url
import java.util.concurrent.TimeUnit

object SysforceConfig {
    val BASE_URL: String
        get() = BuildConfig.SYSFORCE_BASE_URL.trimEnd('/') + "/"
}

interface SysforceApiService {
    @GET("healthz")
    suspend fun getHealthz(): Response<ResponseBody>

    @GET("v1/manifest")
    suspend fun getManifest(): Response<ResponseBody>

    @GET("v1/localities")
    suspend fun getLocalities(@Query("limit") limit: Int = 500): Response<ResponseBody>

    @GET("v1/localities/{localityId}/package")
    suspend fun getLocalityPackage(@Path("localityId") localityId: String): Response<ResponseBody>

    @GET("v1/localities/{localityId}/latest")
    suspend fun getLocalityLatest(@Path("localityId") localityId: String): Response<ResponseBody>

    @GET("v1/localities/{localityId}/alerts")
    suspend fun getLocalityAlerts(@Path("localityId") localityId: String): Response<ResponseBody>

    @GET("v1/maps/latest/manifest")
    suspend fun getLatestMapManifest(): Response<ResponseBody>

    @GET
    suspend fun getJsonByUrl(@Url url: String): Response<ResponseBody>

    @GET
    suspend fun downloadBinaryAsset(
        @Url url: String,
        @Header("If-None-Match") ifNoneMatch: String? = null
    ): Response<ResponseBody>

    companion object {
        fun create(baseUrl: String = SysforceConfig.BASE_URL): SysforceApiService {
            val client = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .callTimeout(20, TimeUnit.SECONDS)
                .build()

            return Retrofit.Builder()
                .baseUrl(baseUrl.trimEnd('/') + "/")
                .client(client)
                .build()
                .create(SysforceApiService::class.java)
        }
    }
}
