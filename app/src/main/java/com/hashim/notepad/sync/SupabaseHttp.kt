package com.hashim.notepad.sync

import com.hashim.notepad.BuildConfig
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

class HttpResponse(val code: Int, val body: ByteArray) {
    val ok get() = code in 200..299
    val text get() = String(body, Charsets.UTF_8)
}

class HttpException(val code: Int, message: String) : IOException("HTTP $code: $message")

/** Minimal blocking HTTP client for Supabase REST/Auth/Storage; no third-party dependencies. */
object SupabaseHttp {
    val baseUrl: String get() = BuildConfig.SUPABASE_URL.trimEnd('/')
    val anonKey: String get() = BuildConfig.SUPABASE_ANON_KEY
    val configured get() = baseUrl.isNotEmpty() && anonKey.isNotEmpty()

    fun request(
        method: String,
        path: String,
        token: String? = null,
        body: ByteArray? = null,
        contentType: String = "application/json",
        headers: Map<String, String> = emptyMap(),
    ): HttpResponse {
        val conn = URL(if (path.startsWith("http")) path else baseUrl + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            conn.setRequestProperty("apikey", anonKey)
            conn.setRequestProperty("Authorization", "Bearer ${token ?: anonKey}")
            conn.setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", contentType)
                conn.outputStream.use { it.write(body) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            return HttpResponse(code, bytes)
        } finally {
            conn.disconnect()
        }
    }

    private fun open(method: String, path: String, token: String?, headers: Map<String, String>): HttpURLConnection =
        (URL(if (path.startsWith("http")) path else baseUrl + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 60_000
            setRequestProperty("apikey", anonKey)
            setRequestProperty("Authorization", "Bearer ${token ?: anonKey}")
            setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }

    /**
     * Uploads a body written by [writeBody] with a fixed Content-Length. Without fixed-length streaming,
     * HttpURLConnection buffers the whole body in memory first, which made large PDFs a memory spike.
     */
    fun upload(
        method: String,
        path: String,
        token: String?,
        contentLength: Long,
        contentType: String,
        headers: Map<String, String> = emptyMap(),
        writeBody: (OutputStream) -> Unit,
    ): HttpResponse {
        val conn = open(method, path, token, headers)
        try {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", contentType)
            conn.setFixedLengthStreamingMode(contentLength)
            conn.outputStream.buffered().use(writeBody)
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            return HttpResponse(code, stream?.use { it.readBytes() } ?: ByteArray(0))
        } finally {
            conn.disconnect()
        }
    }

    /** Streams a successful response body into [target]; error bodies are returned instead. */
    fun download(path: String, token: String?, target: File): HttpResponse {
        val conn = open("GET", path, token, emptyMap())
        try {
            val code = conn.responseCode
            if (code !in 200..299) return HttpResponse(code, conn.errorStream?.use { it.readBytes() } ?: ByteArray(0))
            target.parentFile?.mkdirs()
            conn.inputStream.use { input -> target.outputStream().buffered().use { input.copyTo(it, 64 * 1024) } }
            return HttpResponse(code, ByteArray(0))
        } finally {
            conn.disconnect()
        }
    }

    fun json(method: String, path: String, token: String?, json: String? = null, headers: Map<String, String> = emptyMap()): HttpResponse =
        request(method, path, token, json?.toByteArray(Charsets.UTF_8), "application/json", headers)

    fun HttpResponse.orThrow(): HttpResponse {
        if (!ok) throw HttpException(code, text.take(300))
        return this
    }
}
