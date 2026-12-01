package com.kumar.jarvis

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

/** OkHttp POST source that exposes the server's chunked MP3 response to Media3 as a live stream. */
@OptIn(UnstableApi::class)
class StreamingTtsDataSourceFactory(
    private val context: Context,
    private val text: String
) : DataSource.Factory {
    override fun createDataSource(): DataSource = StreamingTtsDataSource(context, text)
}

@OptIn(UnstableApi::class)
private class StreamingTtsDataSource(
    private val context: Context,
    private val text: String
) : BaseDataSource(true) {
    companion object {
        private val client = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .writeTimeout(5, TimeUnit.SECONDS)
            .build()
        private val jsonType = "application/json; charset=utf-8".toMediaType()
    }

    private var call: Call? = null
    private var response: Response? = null
    private var input: InputStream? = null
    private var opened = false
    private var currentUri: Uri? = null

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val base = (Brain.prefs(context).getString("url", Brain.DEFAULT_SERVER_URL)
            ?: Brain.DEFAULT_SERVER_URL).trim().trimEnd('/')
        if (!base.startsWith("https://")) throw IOException("HTTPS server URL required")
        val token = Auth.accessToken(context)
        if (token.isBlank()) throw IOException("Not signed in")
        val body = JSONObject().put("text", text.take(900)).toString()
            .toRequestBody(jsonType)
        val request = Request.Builder()
            .url("$base/jarvis_tts_stream")
            .header("Authorization", "Bearer $token")
            .header("Accept", "audio/mpeg")
            .post(body)
            .build()
        val pendingCall = client.newCall(request)
        call = pendingCall
        val result = pendingCall.execute()
        if (!result.isSuccessful) {
            val code = result.code
            result.close()
            throw IOException("TTS stream HTTP $code")
        }
        val stream = result.body?.byteStream()
        if (stream == null) {
            result.close()
            throw IOException("Empty TTS stream")
        }
        if (call !== pendingCall) {
            result.close()
            throw IOException("TTS request cancelled")
        }
        response = result
        input = stream
        currentUri = dataSpec.uri
        opened = true
        transferStarted(dataSpec)
        return C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val count = input?.read(buffer, offset, length) ?: return C.RESULT_END_OF_INPUT
        if (count == -1) return C.RESULT_END_OF_INPUT
        bytesTransferred(count)
        return count
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        currentUri = null
        try { call?.cancel() } catch (_: Exception) { }
        call = null
        try { input?.close() } finally {
            input = null
            response?.close()
            response = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }
}
