package com.aboneh.live

import android.content.Context
import io.livekit.android.LiveKit
import io.livekit.android.events.RoomEvent
import io.livekit.android.events.collect
import io.livekit.android.room.Room
import io.livekit.android.RoomOptions
import io.livekit.android.room.track.VideoTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Parent side: joins the trip room with a view-only token and shows the driver's video.
 *
 * The host app gets the token from its own server: that server calls POST /v1/watch-requests on the
 * Aboneh Live API (with the secret key) and passes `viewer_token` and `url` to the app.
 */
class AbonehViewerSession(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var room: Room? = null
    private var eventsJob: Job? = null
    private var view: AbonehVideoView? = null
    private var attached: VideoTrack? = null

    private val _state = MutableStateFlow(LiveState.IDLE)
    private val _hasVideo = MutableStateFlow(false)
    private val _viewers = MutableStateFlow(0)

    val state: StateFlow<LiveState> = _state
    /** True while the driver's video is on screen. False while waiting for the driver to start. */
    val hasVideo: StateFlow<Boolean> = _hasVideo
    /** Number of people in the room, including you. */
    val participants: StateFlow<Int> = _viewers

    /** Joins the room. Safe to call before the driver starts: video appears when the driver goes live. */
    suspend fun join(serverUrl: String, viewerToken: String) {
        leave()
        _state.value = LiveState.CONNECTING
        try {
            val r = LiveKit.create(appContext, RoomOptions(adaptiveStream = true, dynacast = true))
            room = r
            view?.bind(r)
            eventsJob = scope.launch {
                r.events.collect { e ->
                    when (e) {
                        is RoomEvent.TrackSubscribed -> (e.track as? VideoTrack)?.let { show(it) }
                        is RoomEvent.TrackUnsubscribed -> if (e.track === attached) hide()
                        is RoomEvent.ParticipantConnected, is RoomEvent.ParticipantDisconnected ->
                            _viewers.value = r.remoteParticipants.size + 1
                        is RoomEvent.Disconnected -> if (_state.value != LiveState.IDLE) { hide(); _state.value = LiveState.ENDED }
                        else -> {}
                    }
                }
            }
            r.connect(serverUrl, viewerToken)
            _viewers.value = r.remoteParticipants.size + 1
            r.remoteParticipants.values.forEach { p ->
                p.videoTrackPublications.forEach { (_, t) -> (t as? VideoTrack)?.let { show(it) } }
            }
            _state.value = LiveState.LIVE
        } catch (e: Throwable) {
            _state.value = LiveState.ERROR
            teardown()
            throw AbonehLiveException("Could not join the stream: ${e.message}", e)
        }
    }

    /** Connects the on-screen view. Can be called before or after [join]. */
    fun attach(videoView: AbonehVideoView) {
        view = videoView
        room?.let { r ->
            videoView.bind(r)
            r.remoteParticipants.values.forEach { p ->
                p.videoTrackPublications.forEach { (_, t) -> (t as? VideoTrack)?.let { show(it) } }
            }
        }
    }

    /** Stops drawing into the attached view. Compose screens call it when they leave composition. */
    fun detach() {
        hide()
        view = null
    }

    fun leave() {
        teardown()
        _state.value = LiveState.IDLE
        _viewers.value = 0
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

    private fun teardown() {
        eventsJob?.cancel(); eventsJob = null
        hide()
        room?.disconnect(); room?.release(); room = null
    }
}
