package com.example.data.integrations

import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response

/** A fully consumed/closed HTTP response safe to pass across coroutine cancellation. */
internal data class CancellableHttpResponse(
    val code: Int,
    val body: String?
) {
    val isSuccessful: Boolean get() = code in 200..299
}

/**
 * Awaits an OkHttp call without blocking a coroutine thread. Cancelling the coroutine cancels
 * the underlying call; the callback always consumes/closes any response before resuming.
 */
internal suspend fun Call.awaitCancellableResponse(): CancellableHttpResponse =
    awaitCancellableResponse(DEFAULT_MAX_RESPONSE_BYTES)

internal suspend fun Call.awaitCancellableResponse(maxBodyBytes: Long): CancellableHttpResponse =
    suspendCancellableCoroutine { continuation ->
        require(maxBodyBytes > 0L)
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWith(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use { received ->
                        CancellableHttpResponse(
                            code = received.code,
                            body = readBodyLimited(received, maxBodyBytes)
                        )
                    }
                }
                continuation.resumeWith(result)
            }
        })
    }

private fun readBodyLimited(response: Response, maxBodyBytes: Long): String? {
    val body = response.body ?: return null
    if (body.contentLength() > maxBodyBytes) {
        throw IOException("response_too_large")
    }
    val output = ByteArrayOutputStream()
    body.byteStream().use { input ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            if (total > maxBodyBytes) throw IOException("response_too_large")
            output.write(buffer, 0, count)
        }
    }
    return String(output.toByteArray(), Charsets.UTF_8)
}

private const val DEFAULT_MAX_RESPONSE_BYTES = 1_048_576L
