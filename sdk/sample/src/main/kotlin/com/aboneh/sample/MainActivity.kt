package com.aboneh.sample

import android.Manifest
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.aboneh.live.AbonehDriverSession
import com.aboneh.live.AbonehVideoView
import com.aboneh.live.AbonehViewerSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Sample app. It shows the two SDK calls. In a real app the token comes from YOUR server
 * (which holds the secret key). Here the sample asks the demo endpoint of the test server
 * with the demo access code, so you can try the SDK without a backend.
 */
class MainActivity : AppCompatActivity() {
    private lateinit var driver: AbonehDriverSession
    private lateinit var viewer: AbonehViewerSession
    private lateinit var video: AbonehVideoView
    private lateinit var status: TextView
    private lateinit var server: EditText
    private lateinit var code: EditText
    private lateinit var trip: EditText
    private var wantDriver = false

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startDriver() else status.text = "Camera permission denied"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        driver = AbonehDriverSession(this)
        viewer = AbonehViewerSession(this)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 48, 32, 32); setBackgroundColor(Color.parseColor("#F4F7FB")) }
        fun field(hint: String, value: String) = EditText(this).apply { setHint(hint); setText(value); setSingleLine() }.also { root.addView(it) }
        server = field("Server URL", "https://187.124.115.49:9966")
        code = field("Demo access code", "")
        trip = field("Trip id (demo-...)", "demo-1")
        fun button(label: String, onClick: () -> Unit) = Button(this).apply { text = label; setOnClickListener { onClick() } }.also { root.addView(it) }
        button("Driver: start broadcast (front camera)") { wantDriver = true; cameraPermission.launch(Manifest.permission.CAMERA) }
        button("Driver: switch camera") { driver.switchCamera() }
        button("Driver: stop") { driver.stop(); status.text = "stopped" }
        button("Parent: watch") { startViewer() }
        button("Parent: leave") { viewer.leave(); status.text = "left" }
        status = TextView(this).apply { text = "ready"; gravity = Gravity.CENTER; setPadding(0, 16, 0, 16) }.also { root.addView(it) }
        video = AbonehVideoView(this).apply { setBackgroundColor(Color.BLACK) }
        root.addView(video, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        driver.attachPreview(video)
        viewer.attach(video)
    }

    private suspend fun fetchToken(role: String): Pair<String, String> = withContext(Dispatchers.IO) {
        val c = URL(server.text.toString().trimEnd('/') + "/demo/token").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true
        c.setRequestProperty("content-type", "application/json")
        c.setRequestProperty("x-demo-code", code.text.toString().trim())
        c.outputStream.use { it.write(JSONObject().put("trip_id", trip.text.toString()).put("role", role).put("name", role).toString().toByteArray()) }
        val body = (if (c.responseCode in 200..299) c.inputStream else c.errorStream).bufferedReader().readText()
        val j = JSONObject(body)
        if (!j.has("token")) error(j.optString("error", "token request failed"))
        j.getString("url") to j.getString("token")
    }

    private fun startDriver() = lifecycleScope.launch {
        try {
            status.text = "connecting..."
            val (url, token) = fetchToken("driver")
            driver.start(url, token, frontCamera = true)
            status.text = "LIVE (front camera)"
        } catch (e: Exception) { status.text = "error: ${e.message}" }
    }

    private fun startViewer() = lifecycleScope.launch {
        try {
            status.text = "connecting..."
            val (url, token) = fetchToken("viewer")
            viewer.join(url, token)
            status.text = "joined, waiting for video"
        } catch (e: Exception) { status.text = "error: ${e.message}" }
    }

    override fun onDestroy() { driver.stop(); viewer.leave(); super.onDestroy() }
}
