package art.calebstew.launcher.search

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

private const val TAG = "WebSuggestClient"

/**
 * Fetches Google's query suggestions over HTTPS. Only the typed query and the UI language
 * are sent: no cookies are kept and nothing is cached. Cancelling the calling coroutine
 * (a newer query) disconnects the request.
 */
class WebSuggestClient {
    /** Suggestions for [query], or an empty list if it may not be sent or the request failed. */
    suspend fun suggestions(query: String, language: String): List<String> {
        if (!WebSearch.maySuggest(query)) return emptyList()
        return try {
            WebSearch.parseSuggestions(get(WebSearch.suggestUrl(query, language)), query)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "suggestions failed: ${e.javaClass.simpleName}")
            emptyList()
        }
    }

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        val conn = URL(url).openConnection() as HttpURLConnection
        // A blocking connect or read doesn't notice coroutine cancellation, and this job only
        // completes once it returns, so a completion handler would disconnect too late. A
        // watcher child, suspended on another IO thread, is cancelled at once and disconnects,
        // which makes the blocked call throw.
        val watcher = launch {
            try {
                awaitCancellation()
            } finally {
                conn.disconnect()
            }
        }
        try {
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.useCaches = false
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("Accept", "application/json")
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")
            conn.inputStream.use { input ->
                val bytes = input.readNBytesCompat(MAX_RESPONSE_BYTES)
                String(bytes, Charsets.UTF_8)
            }
        } finally {
            watcher.cancel()
            conn.disconnect()
        }
    }

    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (out.size() < max) {
            val n = read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private companion object {
        // Suggestions are only useful while the user is still typing.
        const val CONNECT_TIMEOUT_MS = 3_000
        const val READ_TIMEOUT_MS = 3_000

        // A real response is well under 2 KB.
        const val MAX_RESPONSE_BYTES = 64 * 1024
    }
}
