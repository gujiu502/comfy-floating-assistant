package com.gujiu.imagegen.data.comfy

import com.google.gson.JsonObject
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

class ComfyApiServiceTest {
    private lateinit var server: MockWebServer
    private lateinit var service: ComfyApiService

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        service = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(ComfyApiService::class.java)
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun listUserDataV2_usesComfyRouteAndQuery() = runBlocking {
        server.enqueue(json("""[{"path":"workflows/a.json","size":1}]"""))

        val result = service.listUserDataV2("workflows/", recurse = true, fullInfo = true)
        val request = server.takeRequest()

        assertTrue(result.isJsonArray)
        assertEquals("/v2/userdata?dir=workflows%2F&recurse=true&full_info=true", request.encodedPathAndQuery())
    }

    @Test
    fun getUserData_canFetchComfyDesktopEncodedWorkflowPath() = runBlocking {
        server.enqueue(json("""{"6":{"class_type":"CLIPTextEncode","inputs":{"text":"hi"}}}"""))

        val response = service.getUserData("userdata/workflows%2Fdemo.json")
        val request = server.takeRequest()

        assertTrue(response.isSuccessful)
        assertEquals("/userdata/workflows%2Fdemo.json", request.url.encodedPath)
    }

    @Test
    fun queuePrompt_postsClientIdAndPrompt() = runBlocking {
        server.enqueue(json("""{"prompt_id":"abc","number":1}"""))
        val prompt = JsonObject().apply {
            add("6", JsonObject().apply { addProperty("class_type", "CLIPTextEncode") })
        }

        val response = service.queuePrompt(QueuePromptRequest(prompt = prompt, client_id = "client-1"))
        val request = server.takeRequest()

        assertTrue(response.isSuccessful)
        assertEquals("abc", response.body()?.prompt_id)
        assertEquals("/prompt", request.url.encodedPath)
        assertTrue(request.body?.utf8().orEmpty().contains("client-1"))
    }

    @Test
    fun viewDownloadsOutputWithExpectedQuery() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .setHeader("Content-Type", "image/png")
                .body("png-bytes")
                .build(),
        )

        val response = service.view("out.png", "sub", "output")
        val request = server.takeRequest()

        assertTrue(response.isSuccessful)
        assertEquals("/view?filename=out.png&subfolder=sub&type=output", request.encodedPathAndQuery())
    }

    private fun json(body: String): MockResponse =
        MockResponse.Builder()
            .setHeader("Content-Type", "application/json")
            .body(body)
            .build()

    private fun RecordedRequest.encodedPathAndQuery(): String =
        url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")
}
