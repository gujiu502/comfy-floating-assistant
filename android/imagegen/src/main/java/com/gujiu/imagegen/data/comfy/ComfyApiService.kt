package com.gujiu.imagegen.data.comfy

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming
import retrofit2.http.Url

interface ComfyApiService {
    @GET("system_stats")
    suspend fun systemStats(): JsonObject

    @GET("v2/userdata")
    suspend fun listUserDataV2(
        @Query("dir") dir: String,
        @Query("recurse") recurse: Boolean,
        @Query("full_info") fullInfo: Boolean,
    ): JsonElement

    @GET("userdata")
    suspend fun listUserDataV1(
        @Query("dir") dir: String,
        @Query("recurse") recurse: Boolean,
        @Query("full_info") fullInfo: Boolean,
    ): JsonElement

    @GET
    suspend fun getUserData(@Url relativeUrl: String): Response<ResponseBody>

    @GET("object_info")
    suspend fun objectInfo(): JsonObject

    @Multipart
    @POST("upload/image")
    suspend fun uploadImage(
        @Part image: MultipartBody.Part,
        @Part("overwrite") overwrite: RequestBody,
    ): UploadImageResponse

    @POST("prompt")
    suspend fun queuePrompt(@Body request: QueuePromptRequest): Response<QueuePromptResponse>

    @GET("history/{promptId}")
    suspend fun history(@Path("promptId") promptId: String): JsonObject

    @Streaming
    @GET("view")
    suspend fun view(
        @Query("filename") filename: String,
        @Query("subfolder") subfolder: String,
        @Query("type") type: String,
    ): Response<ResponseBody>
}
