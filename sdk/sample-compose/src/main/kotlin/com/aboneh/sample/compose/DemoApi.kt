package com.aboneh.sample.compose

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * In a real app the token comes from YOUR server, which holds the secret key and calls the
 * Aboneh Live callable API. The sample asks the demo endpoint of the test server instead,
 * with the demo access code, so it runs without a backend.
 */
object DemoApi {
    /** Returns the whole answer: token, url and the session fields the SDK reads. */
    suspend fun token(
        serverUrl: String,
        demoCode: String,
        tripId: String,
        role: String,
        maxMinutes: String? = null,
    ): JSONObject = withContext(Dispatchers.IO) {
        val body = JSONObject().put("trip_id", tripId).put("role", role).put("name", role)
        maxMinutes?.trim()?.takeIf { it.isNotEmpty() }?.let { body.put("max_minutes", it.toDouble()) }
        val json = post(serverUrl, "/demo/token", demoCode, body)
        if (!json.has("token")) error(json.optString("error", "token request failed"))
        json
    }

    /**
     * Ends a session (this is what your backend does).
     * With [viewerId]: only that parent's session. Without it: the driver session, for everyone.
     */
    suspend fun end(serverUrl: String, demoCode: String, tripId: String, viewerId: String? = null) =
        withContext(Dispatchers.IO) {
            val body = JSONObject().put("trip_id", tripId)
            viewerId?.let { body.put("viewer_id", it) }
            post(serverUrl, "/demo/end", demoCode, body)
        }

    private fun post(serverUrl: String, path: String, demoCode: String, body: JSONObject): JSONObject {
        val connection = URL(serverUrl.trimEnd('/') + path).openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("content-type", "application/json")
        connection.setRequestProperty("x-demo-code", demoCode.trim())
        connection.outputStream.use { it.write(body.toString().toByteArray()) }
        val text = (if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream)
            .bufferedReader().readText()
        return JSONObject(text)
    }
}
