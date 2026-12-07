package com.aboneh.live

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Jetpack Compose surface for the Aboneh Live SDK.
 *
 * Everything here is a thin Compose wrapper over the same sessions as the View API:
 *
 * ```kotlin
 * val session = rememberAbonehViewerSession()
 * LaunchedEffect(Unit) { session.join(url, viewerToken) }      // url + token from YOUR server
 * AbonehViewerSurface(session, Modifier.fillMaxSize()) { Text("Waiting for the driver...") }
 * ```
 *
 * The video itself is drawn by a small View, so the SDK does not depend on a Compose version:
 * the host app supplies Compose (its own BOM), the SDK only compiles against it.
 */

/** Creates a parent session that lives as long as this composable and leaves the room on the way out. */
@Composable
fun rememberAbonehViewerSession(): AbonehViewerSession {
    val context = LocalContext.current
    val session = remember { AbonehViewerSession(context) }
    DisposableEffect(session) {
        onDispose { session.leave() }
    }
    return session
}

/** Creates a driver session that lives as long as this composable and stops the broadcast on the way out. */
@Composable
fun rememberAbonehDriverSession(): AbonehDriverSession {
    val context = LocalContext.current
    val session = remember { AbonehDriverSession(context) }
    DisposableEffect(session) {
        onDispose { session.stop() }
    }
    return session
}

/** The driver's live video as a plain Compose element. Safe before the driver starts: it stays black. */
@Composable
fun AbonehViewerVideo(
    session: AbonehViewerSession,
    modifier: Modifier = Modifier,
    mirror: Boolean = false,
) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            AbonehVideoView(context).apply {
                setMirror(mirror)
                session.attach(this)
            }
        },
    )
    DisposableEffect(session) {
        onDispose { session.detach() }
    }
}

/**
 * The driver's own camera, as a Compose element. Put it behind your start/stop buttons.
 * Mirror is on by default because the front camera looks odd otherwise.
 */
@Composable
fun AbonehDriverPreview(
    session: AbonehDriverSession,
    modifier: Modifier = Modifier,
    mirror: Boolean = true,
) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            AbonehVideoView(context).apply {
                setMirror(mirror)
                session.attachPreview(this)
            }
        },
    )
    DisposableEffect(session) {
        onDispose { session.detachPreview() }
    }
}

/**
 * Video plus a placeholder that shows while there is nothing to watch yet (driver not started).
 * `placeholder` is drawn on top of the black video area and disappears on the first frame.
 */
@Composable
fun AbonehViewerSurface(
    session: AbonehViewerSession,
    modifier: Modifier = Modifier,
    mirror: Boolean = false,
    placeholder: @Composable () -> Unit = {},
) {
    val hasVideo by session.hasVideoAsState()
    Box(modifier = modifier) {
        AbonehViewerVideo(session, Modifier.matchParentSize(), mirror)
        if (!hasVideo) Box(Modifier.matchParentSize()) { placeholder() }
    }
}

// ---- State as Compose state. Read them inside composition and the UI follows the session. ----

/** Connection state: IDLE, CONNECTING, LIVE, ENDED, ERROR. */
@Composable
fun AbonehViewerSession.stateAsState(): State<LiveState> = state.collectAsState()

/** True while the driver's video is on screen. */
@Composable
fun AbonehViewerSession.hasVideoAsState(): State<Boolean> = hasVideo.collectAsState()

/** People in the room, including you. */
@Composable
fun AbonehViewerSession.participantsAsState(): State<Int> = participants.collectAsState()

/** Connection state: IDLE, CONNECTING, LIVE, ENDED, ERROR. */
@Composable
fun AbonehDriverSession.stateAsState(): State<LiveState> = state.collectAsState()

/** How many parents are watching right now. */
@Composable
fun AbonehDriverSession.viewersAsState(): State<Int> = viewers.collectAsState()

/** Which camera is publishing: front (true) or back (false). */
@Composable
fun AbonehDriverSession.frontCameraAsState(): State<Boolean> = isFrontCamera.collectAsState()

// ---- Session timer (0.3.0). Same values on both sides: the driver and the parent see one deadline. ----

/** State, deadline, countdown and the expired flag in one object. */
@Composable
fun AbonehViewerSession.timerAsState(): State<AbonehSessionTimer> = timer.collectAsState()

/** True while the session is live and its deadline has not passed. */
@Composable
fun AbonehViewerSession.isSessionValidAsState(): State<Boolean> {
    val base = timer.collectAsState()
    return remember { derivedStateOf { base.value.isSessionValid } }
}

/** True once the server deadline passed: the room is being closed and the stream is over. */
@Composable
fun AbonehViewerSession.isExpiredAsState(): State<Boolean> {
    val base = timer.collectAsState()
    return remember { derivedStateOf { base.value.isExpired } }
}

/** Seconds left, already ticking. Draw it as mm:ss. */
@Composable
fun AbonehViewerSession.remainingSecondsAsState(): State<Long> {
    val base = timer.collectAsState()
    return remember { derivedStateOf { base.value.remainingSeconds } }
}

/** State, deadline, countdown and the expired flag in one object. */
@Composable
fun AbonehDriverSession.timerAsState(): State<AbonehSessionTimer> = timer.collectAsState()

/** True while the session is live and its deadline has not passed. */
@Composable
fun AbonehDriverSession.isSessionValidAsState(): State<Boolean> {
    val base = timer.collectAsState()
    return remember { derivedStateOf { base.value.isSessionValid } }
}

/** True once the server deadline passed: the room is being closed and the broadcast is over. */
@Composable
fun AbonehDriverSession.isExpiredAsState(): State<Boolean> {
    val base = timer.collectAsState()
    return remember { derivedStateOf { base.value.isExpired } }
}

/** Seconds left, already ticking. Draw it as mm:ss. */
@Composable
fun AbonehDriverSession.remainingSecondsAsState(): State<Long> {
    val base = timer.collectAsState()
    return remember { derivedStateOf { base.value.remainingSeconds } }
}
