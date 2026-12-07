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
    suspend fun token(serverUrl: String, demoCode: String, tripId: String, role: String): Pair<String, String> =
        withContext(Dispatchers.IO) {
            val connection = URL(serverUrl.trimEnd('/') + "/demo/token").openConnection() as HttpURLConnection
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("content-type", "application/json")
            connection.setRequestProperty("x-demo-code", demoCode.trim())
            val body = JSONObject().put("trip_id", tripId).put("role", role).put("name", role).toString()
            connection.outputStream.use { it.write(body.toByteArray()) }
            val text = (if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream)
                .bufferedReader().readText()
            val json = JSONObject(text)
            if (!json.has("token")) error(json.optString("error", "token request failed"))
            json.getString("url") to json.getString("token")
        }
}
