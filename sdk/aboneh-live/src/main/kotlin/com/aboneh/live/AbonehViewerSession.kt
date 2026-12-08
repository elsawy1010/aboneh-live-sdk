package com.aboneh.live

import android.content.Context
import io.livekit.android.LiveKit
import io.livekit.android.RoomOptions
import io.livekit.android.events.RoomEvent
import io.livekit.android.events.collect
import io.livekit.android.room.Room
import io.livekit.android.room.track.VideoTrack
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
 * Parent side: joins the trip room with a view-only token and shows the driver's video.
 *
 * The host app gets the token from its own server: that server calls POST /v1/watch-requests on the
 * Aboneh Live API (with the secret key) and passes `viewer_token` and `url` to the app.
 *
 * 0.3.1: join() can be called again on the same screen (lock screen, new token, re-entering the
 * screen). Each call releases the previous Room and its EGL context first, so it never throws
 * "Already initialized" and never leaves the screen stuck on a frozen frame.
 */
class AbonehViewerSession(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val gate = Mutex()

    private var room: Room? = null
    private var eventsJob: Job? = null
    private var view: AbonehVideoView? = null
    private var attached: VideoTrack? = null

    private val clock = SessionClock(scope) { onSessionExpired() }

    private val _state = MutableStateFlow(LiveState.IDLE)
    private val _hasVideo = MutableStateFlow(false)
    private val _viewers = MutableStateFlow(0)
    private val _lastError = MutableStateFlow<String?>(null)

    val state: StateFlow<LiveState> = _state
    /** True while the driver's video is on screen. False while waiting for the driver to start. */
    val hasVideo: StateFlow<Boolean> = _hasVideo
    /** Number of people in the room, including you. */
    val participants: StateFlow<Int> = _viewers
    /** Why the last join() failed, or null when it worked. */
    val lastError: StateFlow<String?> = _lastError

    /**
     * Server deadline and countdown. Read [AbonehSessionTimer.isSessionValid] to know whether the
     * session is still running, and [AbonehSessionTimer.remainingSeconds] for the countdown.
     */
    val timer: StateFlow<AbonehSessionTimer> = clock.timer

    /**
     * Joins the room. Safe to call before the driver starts: video appears when the driver goes live.
     *
     * Pass [session] (built from the JSON your backend got back from Aboneh) to get the countdown and
     * the "session over" signal. Call it again with a fresh token to rejoin after a lock screen.
     */
    suspend fun join(serverUrl: String, viewerToken: String, session: AbonehSessionInfo? = null) {
        gate.withLock {
            withContext(Dispatchers.Main.immediate) {
                teardownAndWait()
                _lastError.value = null
                _state.value = LiveState.CONNECTING
                session?.let { clock.apply(it) }
                try {
                    val r = LiveKit.create(appContext, RoomOptions(adaptiveStream = true, dynacast = true))
                    room = r
                    // main thread, and bind() recycles the previous renderer first
                    view?.bind(r)
                    eventsJob = scope.launch { r.events.collect { e -> onRoomEvent(r, e) } }
                    r.connect(serverUrl, viewerToken)
                    _viewers.value = r.remoteParticipants.size + 1
                    r.remoteParticipants.values.forEach { p ->
                        p.videoTrackPublications.forEach { (_, t) -> (t as? VideoTrack)?.let { show(it) } }
                    }
                    _state.value = LiveState.LIVE
                } catch (e: CancellationException) {
                    teardownAndWait()
                    _state.value = LiveState.IDLE
                    throw e
                } catch (e: Throwable) {
                    teardownAndWait()
                    _lastError.value = e.message ?: e.javaClass.simpleName
                    _state.value = LiveState.ERROR
                    throw AbonehLiveException("Could not join the stream: ${e.message}", e)
                }
            }
        }
    }

    /** Same as [join] but returns false instead of throwing. The reason lands in [lastError]. */
    suspend fun tryJoin(serverUrl: String, viewerToken: String, session: AbonehSessionInfo? = null): Boolean = try {
        join(serverUrl, viewerToken, session)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        false
    }

    /** Connects the on-screen view. Can be called before or after [join]. */
    fun attach(videoView: AbonehVideoView) {
        view = videoView
        val r = room ?: return
        videoView.bind(r)
        r.remoteParticipants.values.forEach { p ->
            p.videoTrackPublications.forEach { (_, t) -> (t as? VideoTrack)?.let { show(it) } }
        }
    }

    /** Stops drawing into the attached view. Compose screens call it when they leave composition. */
    fun detach() {
        hide()
        view = null
    }

    /** Leaves the room and releases it. Safe to call at any time, including twice. */
    fun leave() {
        val old = room
        room = null
        eventsJob?.cancel(); eventsJob = null
        hide()
        _state.value = LiveState.IDLE
        _viewers.value = 0
        clock.clear()
        if (old == null) {
            view?.releaseRenderer()
            return
        }
        scope.launch {
            releaseRoom(old)
            if (room == null) view?.releaseRenderer()
        }
    }

    /**
     * Hands the SDK a fresh server answer. Call it after your backend re-checks the session
     * (for example when the app comes back to the foreground), so the countdown matches the server.
     */
    fun applySession(info: AbonehSessionInfo) {
        clock.apply(info)
        if (info.state == SessionState.ENDED && _state.value != LiveState.IDLE) {
            onSessionExpired()
        }
    }

    /**
     * This parent is done: ends their own session, and nobody else's.
     *
     * [notifyServer] must tell the Aboneh side to close this viewer session (your backend calls
     * Aboneh's `endSession` with the trip id and this viewer id), so the driver stops counting them
     * and the room can be released. The local stream stops either way.
     */
    suspend fun endSession(notifyServer: suspend () -> Unit) {
        try {
            notifyServer()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _lastError.value = "your server did not confirm endSession: ${e.message}"
        } finally {
            withContext(Dispatchers.Main.immediate) {
                teardownAndWait()
                clock.clear()
                _viewers.value = 0
                _state.value = LiveState.ENDED
            }
        }
    }

    private fun onSessionExpired() {
        val old = room
        room = null
        eventsJob?.cancel(); eventsJob = null
        hide()
        _state.value = LiveState.ENDED
        _viewers.value = 0
        if (old != null) {
            scope.launch {
                releaseRoom(old)
                if (room == null) view?.releaseRenderer()
            }
        }
    }

    private fun onRoomEvent(r: Room, e: RoomEvent) {
        when (e) {
            is RoomEvent.TrackSubscribed -> (e.track as? VideoTrack)?.let { show(it) }
            is RoomEvent.TrackUnsubscribed -> if (e.track === attached) hide()
            is RoomEvent.ParticipantConnected, is RoomEvent.ParticipantDisconnected ->
                _viewers.value = r.remoteParticipants.size + 1
            is RoomEvent.Disconnected -> {
                if (room === r) {
                    room = null
                    eventsJob?.cancel(); eventsJob = null
                    hide()
                    _viewers.value = 0
                    if (_state.value != LiveState.IDLE) _state.value = LiveState.ENDED
                    scope.launch {
                        releaseRoom(r)
                        if (room == null) view?.releaseRenderer()
                    }
                }
            }
            else -> {}
        }
    }

    private fun show(track: VideoTrack) {
        val v = view ?: return
        attached?.removeRenderer(v.renderer)
        track.addRenderer(v.renderer)
        attached = track
        _hasVideo.value = true
    }

    private fun hide() {
        view?.let { attached?.removeRenderer(it.renderer) }
        attached = null
        _hasVideo.value = false
    }

    /** Releases the current room and the view's EGL context. Runs on the main thread. */
    private suspend fun teardownAndWait() {
        val old = room
        room = null
        eventsJob?.cancel(); eventsJob = null
        hide()
        view?.releaseRenderer()
        if (old != null) releaseRoom(old)
    }

    private suspend fun releaseRoom(r: Room) {
        withContext(Dispatchers.Default) {
            runCatching { r.disconnect() }
            runCatching { r.release() }
        }
    }
}
