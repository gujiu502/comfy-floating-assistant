package com.gujiu.pdf.data.network

import com.gujiu.pdf.data.model.FileListResponse
import com.gujiu.pdf.data.model.LoginRequest
import com.gujiu.pdf.data.model.LoginResponse
import com.gujiu.pdf.data.model.UploadCompleteResponse
import com.gujiu.pdf.data.model.UploadSession
import com.gujiu.pdf.data.model.UploadStartRequest
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.DELETE
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.POST
import retrofit2.http.Query
import retrofit2.http.Streaming

interface ApiService {
    @POST("api/v1/auth/login")
    suspend fun login(@Body request: LoginRequest): LoginResponse

    @GET("api/v1/files")
    suspend fun listFiles(
        @Query("path") path: String,
        @Query("q") query: String? = null,
    ): FileListResponse

    @Streaming
    @GET("api/v1/files/download")
    suspend fun download(
        @Query("path") path: String,
        @Header("Range") range: String? = null,
    ): Response<ResponseBody>

    @POST("api/v1/uploads")
    suspend fun startUpload(@Body request: UploadStartRequest): UploadSession

    @PUT("api/v1/uploads/{uploadId}/parts/{partIndex}")
    suspend fun uploadPart(
        @Path("uploadId") uploadId: String,
        @Path("partIndex") partIndex: Int,
        @Header("X-Chunk-SHA256") sha256: String,
        @Body body: RequestBody,
    ): Response<ResponseBody>

    @POST("api/v1/uploads/{uploadId}/complete")
    suspend fun completeUpload(
        @Path("uploadId") uploadId: String,
    ): UploadCompleteResponse

    @DELETE("api/v1/uploads/{uploadId}")
    suspend fun abortUpload(@Path("uploadId") uploadId: String): Response<Unit>
}
