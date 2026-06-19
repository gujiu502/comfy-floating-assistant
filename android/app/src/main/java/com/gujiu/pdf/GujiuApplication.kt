package com.gujiu.pdf

import android.app.Application
import com.gujiu.pdf.data.auth.CredentialStore
import com.gujiu.pdf.data.files.DownloadRepository
import com.gujiu.pdf.data.files.LocalLibrary
import com.gujiu.pdf.data.files.UploadRepository
import com.gujiu.pdf.data.network.ApiClientFactory

class GujiuApplication : Application() {
    val credentialStore by lazy { CredentialStore(this) }
    val apiClientFactory by lazy { ApiClientFactory(credentialStore) }
    val localLibrary by lazy { LocalLibrary(this) }
    val downloadRepository by lazy { DownloadRepository(apiClientFactory, localLibrary) }
    val uploadRepository by lazy { UploadRepository(this, apiClientFactory) }
}

val android.content.Context.gujiuApp: GujiuApplication
    get() = applicationContext as GujiuApplication
