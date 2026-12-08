package com.aboneh.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import io.livekit.android.LiveKit
import io.livekit.android.RoomOptions
import io.livekit.android.events.RoomEvent
import io.livekit.android.events.collect
import io.livekit.android.room.Room
import io.livekit.android.room.track.CameraPosition
import io.livekit.android.room.track.LocalVideoTrack
import io.livekit.android.room.track.LocalVideoTrackOptions
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.VideoPreset43
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Driver side: publishes the phone camera (front camera by default). The microphone is never used.
 *
 * The host app gets [token] from its own server (which calls POST /v1/token on the Aboneh Live API
 * with the secret key). The SDK never sees the secret key.
 *
 * 0.3.1: start() can be called again on the same screen (after a lock screen, a background trip or
 * a fresh token). Each call releases the previous Room and its EGL context before it creates the
 * next one, so it never throws "Already initialized".
 */
class AbonehDriverSession(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val gate = Mutex()

    private var room: Room? = null
    private var eventsJob: Job? = null
    private var pendingPreview: AbonehVideoView? = null

    private val clock = SessionClock(scope) { onSessionExpired() }

    private val _state = MutableStateFlow(LiveState.IDLE)
    private val _viewers = MutableStateFlow(0)
    private val _frontCamera = MutableStateFlow(true)
    private val _lastError = MutableStateFlow<String?>(null)

    val state: StateFlow<LiveState> = _state
    /** How many viewers are in the room right now. */
    val viewers: StateFlow<Int> = _viewers
    val isFrontCamera: StateFlow<Boolean> = _frontCamera
    /** Why the last start() failed, or null when it worked. */
    val lastError: StateFlow<String?> = _lastError

    /**
     * Server deadline and countdown. [AbonehSessionTimer.isSessionValid] tells the app whether the
     * session is still running, [AbonehSessionTimer.remainingSeconds] feeds the on-screen timer.
     */
    val timer: StateFlow<AbonehSessionTimer> = clock.timer

    /**
     * Starts broadcasting. Needs the CAMERA runtime permission to be granted by the host app first.
     *
     * Pass [session] (built from the JSON your backend got back from Aboneh) to get the countdown.
     * Call it again with a fresh token to restart after a lock screen or a background trip.
     */
    suspend fun start(
        serverUrl: String,
        token: String,
        frontCamera: Boolean = true,
        session: AbonehSessionInfo? = null,
    ) {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            _lastError.value = "CAMERA permission is not granted"
            _state.value = LiveState.ERROR
            throw AbonehLiveException("CAMERA permission is not granted")
        }
        gate.withLock {
            withContext(Dispatchers.Main.immediate) {
                // One clean room per call: release the old room (and the EGL context the preview
                // renderer was initialized with) before the next one exists.
                teardownAndWait()
                _lastError.value = null
                _state.value = LiveState.CONNECTING
                _frontCamera.value = frontCamera
                session?.let { clock.apply(it) }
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
                    // main thread, and bind() recycles the previous renderer first
                    pendingPreview?.bind(r)
                    eventsJob = scope.launch { r.events.collect { e -> onRoomEvent(r, e) } }
                    r.connect(serverUrl, token)
                    r.localParticipant.setCameraEnabled(true)
                    r.localParticipant.setMicrophoneEnabled(false)
                    _viewers.value = r.remoteParticipants.size
                    (r.localParticipant.getTrackPublication(Track.Source.CAMERA)?.track as? LocalVideoTrack)
                        ?.let { track -> pendingPreview?.let { track.addRenderer(it.renderer) } }
                    _state.value = LiveState.LIVE
                } catch (e: CancellationException) {
                    teardownAndWait()
                    _state.value = LiveState.IDLE
                    throw e
                } catch (e: Throwable) {
                    teardownAndWait()
                    _lastError.value = e.message ?: e.javaClass.simpleName
                    _state.value = LiveState.ERROR
                    throw AbonehLiveException("Could not start the broadcast: ${e.message}", e)
                }
            }
        }
    }

    /** Same as [start] but returns false instead of throwing. The reason lands in [lastError]. */
    suspend fun tryStart(
        serverUrl: String,
        token: String,
        frontCamera: Boolean = true,
        session: AbonehSessionInfo? = null,
    ): Boolean = try {
        start(serverUrl, token, frontCamera, session)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        false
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

    /** Stops the broadcast and releases the room. Safe to call at any time, including twice. */
    fun stop() {
        val old = room
        room = null
        eventsJob?.cancel(); eventsJob = null
        _state.value = LiveState.IDLE
        _viewers.value = 0
        clock.clear()
        if (old == null) {
            pendingPreview?.releaseRenderer()
            return
        }
        scope.launch {
            releaseRoom(old)
            if (room == null) pendingPreview?.releaseRenderer()
        }
    }

    /**
     * The driver finished the trip before the time ran out.
     *
     * [notifyServer] must end the session on the Aboneh side (your backend calls Aboneh's `endSession`
     * **without** a viewer id, so the room is deleted and every parent is disconnected). The local
     * broadcast stops either way. Returns false when [notifyServer] failed: the local stream is
     * stopped but the parents may still be watching, so the app should retry the server call.
     */
    suspend fun endSessionForEveryone(notifyServer: suspend () -> Unit): Boolean {
        var toldServer = true
        try {
            notifyServer()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            toldServer = false
            _lastError.value = "your server did not confirm endSession: ${e.message}"
        } finally {
            withContext(Dispatchers.Main.immediate) {
                teardownAndWait()
                _viewers.value = 0
                _state.value = LiveState.ENDED
                clock.clear()
            }
        }
        return toldServer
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
        val old = room
        room = null
        eventsJob?.cancel(); eventsJob = null
        _state.value = LiveState.ENDED
        _viewers.value = 0
        if (old != null) {
            scope.launch {
                releaseRoom(old)
                if (room == null) pendingPreview?.releaseRenderer()
            }
        }
    }

    private fun onRoomEvent(r: Room, e: RoomEvent) {
        when (e) {
            is RoomEvent.ParticipantConnected, is RoomEvent.ParticipantDisconnected ->
                _viewers.value = r.remoteParticipants.size
            is RoomEvent.Disconnected -> {
                if (room === r) {
                    room = null
                    eventsJob?.cancel(); eventsJob = null
                    _viewers.value = 0
                    if (_state.value != LiveState.IDLE) _state.value = LiveState.ENDED
                    scope.launch {
                        releaseRoom(r)
                        if (room == null) pendingPreview?.releaseRenderer()
                    }
                }
            }
            else -> {}
        }
    }

    /** Releases the current room and the preview's EGL context. Runs on the main thread. */
    private suspend fun teardownAndWait() {
        val old = room
        room = null
        eventsJob?.cancel(); eventsJob = null
        pendingPreview?.releaseRenderer()
        if (old != null) releaseRoom(old)
    }

    private suspend fun releaseRoom(r: Room) {
        withContext(Dispatchers.Default) {
            runCatching { r.disconnect() }
            runCatching { r.release() }
        }
    }
}
