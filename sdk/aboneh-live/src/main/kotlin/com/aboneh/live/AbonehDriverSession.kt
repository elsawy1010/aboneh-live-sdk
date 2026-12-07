package com.aboneh.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import io.livekit.android.LiveKit
import io.livekit.android.events.RoomEvent
import io.livekit.android.events.collect
import io.livekit.android.room.Room
import io.livekit.android.room.track.CameraPosition
import io.livekit.android.room.track.LocalVideoTrack
import io.livekit.android.room.track.LocalVideoTrackOptions
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.VideoPreset43
import io.livekit.android.RoomOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Driver side: publishes the phone camera (front camera by default). The microphone is never used.
 *
 * The host app gets [token] from its own server (which calls POST /v1/token on the Aboneh Live API
 * with the secret key). The SDK never sees the secret key.
 */
class AbonehDriverSession(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var room: Room? = null
    private var eventsJob: Job? = null
    private var pendingPreview: AbonehVideoView? = null

    private val _state = MutableStateFlow(LiveState.IDLE)
    private val _viewers = MutableStateFlow(0)
    private val _frontCamera = MutableStateFlow(true)

    val state: StateFlow<LiveState> = _state
    /** How many viewers are in the room right now. */
    val viewers: StateFlow<Int> = _viewers
    val isFrontCamera: StateFlow<Boolean> = _frontCamera

    /** Starts broadcasting. Needs the CAMERA runtime permission to be granted by the host app first. */
    suspend fun start(serverUrl: String, token: String, frontCamera: Boolean = true) {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            _state.value = LiveState.ERROR
            throw AbonehLiveException("CAMERA permission is not granted")
        }
        stop()
        _state.value = LiveState.CONNECTING
        _frontCamera.value = frontCamera
        try {
            val options = RoomOptions(
                adaptiveStream = true,
                dynacast = true,
                videoTrackCaptureDefaults = LocalVideoTrackOptions(
                    position = if (frontCamera) CameraPosition.FRONT else CameraPosition.BACK,
                    captureParams = VideoPreset43.H540.capture,
                ),
            )
            val r = LiveKit.create(appContext, options)
            room = r
            pendingPreview?.bind(r)
            eventsJob = scope.launch {
                r.events.collect { e ->
                    when (e) {
                        is RoomEvent.ParticipantConnected, is RoomEvent.ParticipantDisconnected ->
                            _viewers.value = r.remoteParticipants.size
                        is RoomEvent.Disconnected -> if (_state.value != LiveState.IDLE) _state.value = LiveState.ENDED
                        else -> {}
                    }
                }
            }
            r.connect(serverUrl, token)
            r.localParticipant.setCameraEnabled(true)
            r.localParticipant.setMicrophoneEnabled(false)
            _viewers.value = r.remoteParticipants.size
            (r.localParticipant.getTrackPublication(Track.Source.CAMERA)?.track as? LocalVideoTrack)
                ?.let { pendingPreview?.let { v -> it.addRenderer(v.renderer) } }
            _state.value = LiveState.LIVE
        } catch (e: Throwable) {
            _state.value = LiveState.ERROR
            stopInternal()
            throw AbonehLiveException("Could not start the broadcast: ${e.message}", e)
        }
    }

    /** Shows the driver's own camera in [view]. Can be called before or after [start]. */
    fun attachPreview(view: AbonehVideoView) {
        pendingPreview = view
        val r = room ?: return
        view.bind(r)
        (r.localParticipant.getTrackPublication(Track.Source.CAMERA)?.track as? LocalVideoTrack)
            ?.addRenderer(view.renderer)
    }

    /** Stops drawing into the preview view. Compose screens call it when they leave composition. */
    fun detachPreview() {
        val v = pendingPreview ?: return
        (room?.localParticipant?.getTrackPublication(Track.Source.CAMERA)?.track as? LocalVideoTrack)
            ?.removeRenderer(v.renderer)
        pendingPreview = null
    }

    /** Switches between the front and back camera without stopping the broadcast. */
    fun switchCamera() {
        val track = room?.localParticipant?.getTrackPublication(Track.Source.CAMERA)?.track as? LocalVideoTrack ?: return
        track.switchCamera()
        _frontCamera.value = !_frontCamera.value
    }

    fun stop() {
        stopInternal()
        _state.value = LiveState.IDLE
        _viewers.value = 0
    }

    private fun stopInternal() {
        eventsJob?.cancel(); eventsJob = null
        room?.disconnect(); room?.release(); room = null
    }
}
