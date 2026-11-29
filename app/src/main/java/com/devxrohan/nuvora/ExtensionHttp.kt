package com.devxrohan.nuvora

import android.os.SystemClock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.io.IOException
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

internal class ExtensionHttp {
    private val client = OkHttpClient()

    fun fetch(message: JSONObject, deadline: Long): JSONObject {
        val url = message.text("url")?.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }
            ?: throw IOException("Invalid HTTP target")
        val left = deadline - SystemClock.elapsedRealtime()
        if (left <= 0) throw IOException("Extension request timed out")
        val request = Request.Builder().url(url)
        val headers = message.optJSONObject("headers")
        headers?.keys()?.forEach { key ->
            val value = headers.optString(key)
            if ('\r' !in value && '\n' !in value) request.header(key, value)
        }
        val method = message.optString("method", "GET").uppercase()
        require(method in listOf("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")) { "Unsupported HTTP method" }
        val body = if (method == "GET" || method == "HEAD") null
            else message.text("body").orEmpty().toRequestBody(headers?.text("Content-Type")?.toMediaTypeOrNull())
        val follow = message.optBoolean("follow", true)
        val call = client.newBuilder().followRedirects(follow).followSslRedirects(false)
            .callTimeout(left.coerceAtMost(12_000), TimeUnit.MILLISECONDS)
            .build().newCall(request.method(method, body).build())
        return call.execute().use { response ->
            val buffer = ByteArray(8192)
            val output = ByteArrayOutputStream()
            response.body.byteStream().use { input ->
                while (output.size() < 2 * 1024 * 1024) {
                    val count = input.read(buffer, 0, minOf(buffer.size, 2 * 1024 * 1024 - output.size()))
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
            }
            val responseHeaders = JSONObject()
            response.headers.names().forEach { key -> responseHeaders.put(key.lowercase(), response.header(key)) }
            val access = sourceAccessFromHeaders { response.header(it) }
            JSONObject().put("ok", response.isSuccessful).put("status", response.code)
                .put("verificationRequired", access == SourceAccess.Verification)
                .put("statusText", response.message).put("url", response.request.url.toString())
                .put("redirected", response.priorResponse != null).put("headers", responseHeaders)
                .put("body", output.toString(Charsets.UTF_8.name()))
        }
    }
}
