package com.aboneh.sample.compose

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.aboneh.live.AbonehDriverPreview
import com.aboneh.live.AbonehSessionInfo
import com.aboneh.live.AbonehViewerSurface
import com.aboneh.live.LiveState
import com.aboneh.live.frontCameraAsState
import com.aboneh.live.hasVideoAsState
import com.aboneh.live.remainingSecondsAsState
import com.aboneh.live.rememberAbonehDriverSession
import com.aboneh.live.rememberAbonehViewerSession
import com.aboneh.live.stateAsState
import com.aboneh.live.timerAsState
import com.aboneh.live.viewersAsState
import kotlinx.coroutines.launch

private enum class Side { Driver, Parent }

/**
 * The whole sample in one screen, Compose only: no XML, no fragments.
 * Driver side publishes the camera; parent side watches the same trip.
 */
@Composable
fun AbonehSampleApp() {
    var server by remember { mutableStateOf("https://live.example.com") }
    var code by remember { mutableStateOf("") }
    var trip by remember { mutableStateOf("demo-1") }
    var minutes by remember { mutableStateOf("0.5") }
    var viewerSession by remember { mutableStateOf<String?>(null) }
    var side by remember { mutableStateOf(Side.Parent) }
    var status by remember { mutableStateOf("ready") }

    val scope = rememberCoroutineScope()
    val driver = rememberAbonehDriverSession()
    val viewer = rememberAbonehViewerSession()

    val driverState by driver.stateAsState()
    val viewerState by viewer.stateAsState()
    val hasVideo by viewer.hasVideoAsState()
    val viewers by driver.viewersAsState()
    val front by driver.frontCameraAsState()
    val driverTimer by driver.timerAsState()
    val driverLeft by driver.remainingSecondsAsState()
    val viewerLeft by viewer.remainingSecondsAsState()
    val viewerTimer by viewer.timerAsState()

    fun mmss(seconds: Long): String = "%d:%02d".format(seconds / 60, seconds % 60)

    fun startDriver() {
        scope.launch {
            status = "connecting..."
            try {
                val answer = DemoApi.token(server, code, trip, "driver", minutes)
                driver.start(
                    serverUrl = answer.getString("url"),
                    token = answer.getString("token"),
                    frontCamera = true,
                    session = AbonehSessionInfo.fromJson(answer.toString()),
                )
                status = "broadcasting"
            } catch (e: Exception) {
                status = "error: ${e.message}"
            }
        }
    }

    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startDriver() else status = "Camera permission denied"
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Aboneh Live SDK — Compose sample", style = MaterialTheme.typography.titleMedium)

        OutlinedTextField(server, { server = it }, label = { Text("Server URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(code, { code = it }, label = { Text("Demo access code") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(trip, { trip = it }, label = { Text("Trip id (demo-...)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(minutes, { minutes = it }, label = { Text("Session minutes (0.5 = 30 seconds)") }, singleLine = true, modifier = Modifier.fillMaxWidth())

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { side = Side.Driver }, enabled = side != Side.Driver) { Text("Driver") }
            TextButton(onClick = { side = Side.Parent }, enabled = side != Side.Parent) { Text("Parent") }
            Text(
                when (side) {
                    Side.Driver -> "state: $driverState | driver session: ${driverTimer.state} (no deadline) | viewers: $viewers"
                    Side.Parent -> "state: $viewerState | my session: ${viewerTimer.state} ${mmss(viewerLeft)} left | video: $hasVideo"
                },
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 14.dp),
            )
        }

        Box(
            modifier = Modifier.fillMaxWidth().aspectRatio(0.75f).background(Color.Black),
        ) {
            when (side) {
                Side.Driver -> AbonehDriverPreview(driver, Modifier.fillMaxSize())
                Side.Parent -> AbonehViewerSurface(viewer, Modifier.fillMaxSize()) {
                    Text("Waiting for the driver to start...", color = Color.White, modifier = Modifier.padding(16.dp))
                }
            }
        }

        Text(status, style = MaterialTheme.typography.bodyMedium)

        when (side) {
            Side.Driver -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { cameraPermission.launch(Manifest.permission.CAMERA) }) { Text("Start (front camera)") }
                Button(onClick = { driver.switchCamera() }, enabled = driverState == LiveState.LIVE) { Text("Switch camera") }
                Button(onClick = { driver.stop(); status = "stopped" }) { Text("Stop") }
                Button(
                    onClick = {
                        scope.launch {
                            status = "ending the session..."
                            try {
                                driver.endSessionForEveryone { DemoApi.end(server, code, trip) }
                                status = "driver session closed (viewers disconnected)"
                            } catch (e: Exception) {
                                status = "error: ${e.message}"
                            }
                        }
                    },
                    enabled = driverState == LiveState.LIVE,
                ) { Text("Finish trip (close for everyone)") }
            }

            Side.Parent -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    scope.launch {
                        status = "joining..."
                        try {
                            val answer = DemoApi.token(server, code, trip, "viewer", minutes)
                            viewerSession = answer.optString("viewerId").ifBlank { null }
                            viewer.join(
                                serverUrl = answer.getString("url"),
                                viewerToken = answer.getString("token"),
                                session = AbonehSessionInfo.fromJson(answer.toString()),
                            )
                            status = "joined"
                        } catch (e: Exception) {
                            status = "error: ${e.message}"
                        }
                    }
                }) { Text("Watch") }
                Button(
                    onClick = {
                        scope.launch {
                            status = "ending my session..."
                            try {
                                viewer.endSession { DemoApi.end(server, code, trip, viewerSession) }
                                status = "session ended"
                            } catch (e: Exception) {
                                status = "error: ${e.message}"
                            }
                        }
                    },
                    enabled = viewerState == LiveState.LIVE,
                ) { Text("End my session") }
                Button(onClick = { viewer.leave(); status = "left" }) { Text("Leave") }
            }
        }
    }
}
