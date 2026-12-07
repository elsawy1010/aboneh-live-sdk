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

    private val clock = SessionClock(scope) { onSessionExpired() }

    private val _state = MutableStateFlow(LiveState.IDLE)
    private val _viewers = MutableStateFlow(0)
    private val _frontCamera = MutableStateFlow(true)

    val state: StateFlow<LiveState> = _state
    /** How many viewers are in the room right now. */
    val viewers: StateFlow<Int> = _viewers
    val isFrontCamera: StateFlow<Boolean> = _frontCamera

    /**
     * Server deadline and countdown. [AbonehSessionTimer.isSessionValid] tells the app whether the
     * session is still running, [AbonehSessionTimer.remainingSeconds] feeds the on-screen timer.
     */
    val timer: StateFlow<AbonehSessionTimer> = clock.timer

    /**
     * Starts broadcasting. Needs the CAMERA runtime permission to be granted by the host app first.
     *
     * Pass [session] (built from the JSON your backend got back from Aboneh) to get the countdown.
     * Without it the SDK behaves exactly like 0.2.0.
     */
    suspend fun start(
        serverUrl: String,
        token: String,
        frontCamera: Boolean = true,
        session: AbonehSessionInfo? = null,
    ) {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            _state.value = LiveState.ERROR
            throw AbonehLiveException("CAMERA permission is not granted")
        }
        stop()
        _state.value = LiveState.CONNECTING
        _frontCamera.value = frontCamera
        session?.let { applySession(it) }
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
        clock.clear()
        _state.value = LiveState.IDLE
        _viewers.value = 0
    }

    /**
     * The driver finished the trip before the time ran out.
     *
     * [notifyServer] must end the session on the Aboneh side (your backend calls Aboneh's `endSession`
     * with the trip id). The room is then deleted for everyone, so no parent can keep watching and no
     * old token can reopen it. The local broadcast stops either way.
     */
    suspend fun endSessionForEveryone(notifyServer: suspend () -> Unit) {
        try {
            notifyServer()
        } finally {
            stopInternal()
            _viewers.value = 0
            _state.value = LiveState.ENDED
            clock.clear()
        }
    }

    /**
     * Hands the SDK a fresh server answer. Call it after your backend re-checks the session
     * (for example when the driver comes back to the screen), so the countdown matches the server.
     */
    fun applySession(info: AbonehSessionInfo) {
        clock.apply(info)
        if (info.state == SessionState.ENDED && _state.value != LiveState.IDLE) {
            onSessionExpired()
        }
    }

    private fun onSessionExpired() {
        stopInternal()
        _state.value = LiveState.ENDED
        _viewers.value = 0
    }

    private fun stopInternal() {
        eventsJob?.cancel(); eventsJob = null
        room?.disconnect(); room?.release(); room = null
    }
}
