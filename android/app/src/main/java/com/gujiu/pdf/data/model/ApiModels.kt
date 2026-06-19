package com.gujiu.pdf.data.model

import com.google.gson.annotations.SerializedName

data class LoginRequest(
    val username: String,
    val password: String,
)

data class LoginResponse(
    @SerializedName("access_token") val accessToken: String,
    @SerializedName("token_type") val tokenType: String,
    val user: UserDto,
)

data class UserDto(
    val username: String,
    val role: String,
)

data class FileListResponse(
    val path: String,
    val items: List<RemoteFileItem>,
)

data class RemoteFileItem(
    val name: String,
    val path: String,
    val kind: String,
    val size: Long?,
    @SerializedName("modified_at") val modifiedAt: String?,
) {
    val isDirectory: Boolean get() = kind == "directory"
}

data class InkPoint(
    val x: Float,
    val y: Float,
)

data class InkStroke(
    val page: Int,
    val color: Int,
    val width: Float,
    val points: List<InkPoint>,
)

data class AnnotationDocument(
    val version: Int = 1,
    val strokes: List<InkStroke> = emptyList(),
)

data class UploadStartRequest(
    val path: String = "",
    val filename: String,
    val size: Long,
)

data class UploadSession(
    @SerializedName("upload_id") val uploadId: String,
    @SerializedName("chunk_size") val chunkSize: Int,
    @SerializedName("total_parts") val totalParts: Int,
)

data class UploadCompleteResponse(
    val path: String,
    val size: Long,
)
