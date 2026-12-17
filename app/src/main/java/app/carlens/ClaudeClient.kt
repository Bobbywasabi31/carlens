package app.carlens

import android.util.Base64
import app.carlens.core.J
import app.carlens.core.JsonException
import app.carlens.core.MiniJson
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class ApiResult(
    val text: String?,
    val error: String?,
    val status: Int,
    /** True for a rejected key: retrying will not help. */
    val fatal: Boolean,
)

/** One image + prompt per call to the Messages API, over plain HttpURLConnection. */
class ClaudeClient(private val apiKey: String, private val model: String) {

    fun scan(jpeg: ByteArray, prompt: String): ApiResult {
        val body = buildBody(jpeg, prompt).toByteArray(Charsets.UTF_8)
        val first = post(body, useBearer)
        if (first.status == 401 && !useBearer) {
            // The docs list x-api-key as the legacy header and Authorization: Bearer as the current one.
            // Try the other once and remember whichever works.
            val second = post(body, true)
            if (second.status in 200..299) useBearer = true
            if (second.status != 401) return second
        }
        return first
    }

    private fun buildBody(jpeg: ByteArray, prompt: String): String {
        val b64 = Base64.encodeToString(jpeg, Base64.NO_WRAP)
        val image = linkedMapOf<String, Any?>(
            "type" to "image",
            "source" to linkedMapOf<String, Any?>(
                "type" to "base64",
                "media_type" to "image/jpeg",
                "data" to b64,
            ),
        )
        val text = linkedMapOf<String, Any?>("type" to "text", "text" to prompt)
        val message = linkedMapOf<String, Any?>("role" to "user", "content" to listOf(image, text))
        val root = linkedMapOf<String, Any?>(
            "model" to model,
            "max_tokens" to MAX_TOKENS,
            "messages" to listOf(message),
        )
        return MiniJson.stringify(root)
    }

    private fun post(body: ByteArray, bearer: Boolean): ApiResult {
        var conn: HttpURLConnection? = null
        try {
            val c = URL(ENDPOINT).openConnection() as HttpURLConnection
            conn = c
            c.requestMethod = "POST"
            c.connectTimeout = 10_000
            c.readTimeout = 60_000
            c.doOutput = true
            c.setRequestProperty("content-type", "application/json")
            c.setRequestProperty("anthropic-version", API_VERSION)
            if (bearer) {
                c.setRequestProperty("Authorization", "Bearer $apiKey")
            } else {
                c.setRequestProperty("x-api-key", apiKey)
            }
            c.setFixedLengthStreamingMode(body.size)
            c.outputStream.use { it.write(body) }

            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            return parse(code, text)
        } catch (e: IOException) {
            return ApiResult(null, "Network error: " + (e.message ?: e.javaClass.simpleName), 0, false)
        } finally {
            conn?.disconnect()
        }
    }

    private fun parse(code: Int, text: String): ApiResult {
        val root = try {
            J.obj(MiniJson.parse(text))
        } catch (e: JsonException) {
            null
        }
        if (code in 200..299) {
            val sb = StringBuilder()
            for (block in J.list(root?.get("content")) ?: emptyList()) {
                val o = J.obj(block) ?: continue
                if (o["type"] == "text") sb.append(J.str(o, "text"))
            }
            return if (sb.isNotEmpty()) ApiResult(sb.toString(), null, code, false)
            else ApiResult(null, "The reply had no text", code, false)
        }
        val errObj = J.obj(root?.get("error"))
        val msg = if (errObj != null) J.str(errObj, "message").take(200) else ""
        val label = "HTTP $code" + if (msg.isNotEmpty()) ": $msg" else ""
        return ApiResult(null, label, code, code == 401 || code == 403)
    }

    private companion object {
        const val ENDPOINT = "https://api.anthropic.com/v1/messages"
        const val API_VERSION = "2026-10-21"
        const val MAX_TOKENS = 900

        @Volatile
        var useBearer = false
    }
}
