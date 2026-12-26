package com.horigin.app.sources

import com.horigin.app.core.DebugLog
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

/**
 * Every download except the app update goes through here: plain GET over HTTPS without account, key, cookie or
 * device data. What the address contains (coordinates of the chosen place, id of the chosen team) is all that leaves.
 */
internal object Http {
    /** Body of [url], or null on any failure; [onFail] hears a short reason such as "403" or "UnknownHost". */
    suspend fun text(url: String, tag: String, onFail: (String) -> Unit = {}): String? = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                requestMethod = "GET"
            }
            if (connection.responseCode != 200) {
                DebugLog.log(tag) { "http ${connection.responseCode}" }
                onFail(connection.responseCode.toString())
                return@withContext null
            }
            connection.inputStream.bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            DebugLog.log(tag) { "request failed: ${e.javaClass.simpleName}" }
            onFail(e.javaClass.simpleName.removeSuffix("Exception"))
            null
        } finally {
            connection?.disconnect()
        }
    }

    suspend fun json(url: String, tag: String, onFail: (String) -> Unit = {}): JSONObject? {
        val body = text(url, tag, onFail) ?: return null
        return try {
            JSONObject(body)
        } catch (e: JSONException) {
            DebugLog.log(tag) { "no json" }
            onFail("JSON")
            null
        }
    }
}
