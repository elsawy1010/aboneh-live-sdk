package com.aboneh.live

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Where the session stands on the server.
 *
 * This is not the same question as "is a parent watching". A session can be PENDING (the trip was
 * prepared but nobody joined yet), LIVE (the room exists, the countdown runs, maybe zero parents are
 * watching right now) or ENDED (closed for everyone, every token for it is dead).
 */
enum class SessionState {
    /** No session for this trip yet. */
    NONE,

    /** The server holds the session but the room is not live: nobody joined yet. The clock has not started. */
    PENDING,

    /** The room is live and the countdown is running. Parents may or may not be connected. */
    LIVE,

    /** Closed. The room is gone and no old token can open it again. */
    ENDED;

    internal companion object {
        fun parse(raw: String?): SessionState = when (raw?.trim()?.lowercase(Locale.US)) {
            "pending" -> PENDING
            "live" -> LIVE
            "ended" -> ENDED
            else -> NONE
        }
    }
}

/**
 * The session facts the Aboneh API sent back, handed to the SDK by your app.
 *
 * Your app never talks to the Aboneh API itself: your backend calls it with the secret key and gives
 * the app the token plus this info. The SDK only needs [state] and [expiresAtMillis] to drive the UI.
 */
data class AbonehSessionInfo(
    val state: SessionState,
    val sessionId: String? = null,
    /** The cap the session was created with, in minutes (0.5 = 30 seconds). */
    val maxMinutes: Double? = null,
    /** Server deadline in epoch millis. Null while the session is still PENDING. */
    val expiresAtMillis: Long? = null,
    /** Seconds left as the server counted them when it answered. */
    val remainingSeconds: Long = 0,
) {
    companion object {
        /**
         * Builds this from the JSON your backend received from Aboneh
         * (`createDriverToken`, `createWatchRequest` or `sessionInfo`).
         *
         * Accepts the callable envelope (`{"result": {...}}`) or the bare object, and both the camelCase
         * and snake_case spellings, so the raw response can be passed straight through.
         */
        fun fromJson(json: String): AbonehSessionInfo {
            val root = JSONObject(json)
            val o = root.optJSONObject("result") ?: root
            val expiresAtMillis = when {
                o.has("expiresAtMillis") && !o.isNull("expiresAtMillis") -> o.optLong("expiresAtMillis")
                o.has("expires_at_millis") && !o.isNull("expires_at_millis") -> o.optLong("expires_at_millis")
                else -> parseIso(o.optString("expiresAt").ifBlank { o.optString("expires_at") })
            }
            val maxMinutes = if (o.has("maxMinutes") && !o.isNull("maxMinutes")) o.optDouble("maxMinutes")
            else if (o.has("max_minutes") && !o.isNull("max_minutes")) o.optDouble("max_minutes")
            else null
            return AbonehSessionInfo(
                state = SessionState.parse(o.optString("state").ifBlank { o.optString("status") }),
                sessionId = o.optString("sessionId").ifBlank { o.optString("session_id") }.ifBlank { null },
                maxMinutes = maxMinutes?.takeIf { !it.isNaN() },
                expiresAtMillis = expiresAtMillis,
                remainingSeconds = o.optLong("remainingSeconds", o.optLong("remaining_seconds", 0)).coerceAtLeast(0),
            )
        }
    }
}

/** What the app draws: the state plus a countdown that ticks on the device. */
data class AbonehSessionTimer(
    val state: SessionState = SessionState.NONE,
    /** Server deadline in epoch millis, or null while the session has not started. */
    val expiresAtMillis: Long? = null,
    /** Seconds left. While PENDING this is the full cap, not a running countdown. */
    val remainingSeconds: Long = 0,
    /** True once the deadline has passed. The server closes the session at that moment. */
    val isExpired: Boolean = false,
) {
    /**
     * The session is live and its deadline has not passed: safe to join, keep watching, keep sending.
     * A session without a deadline (the driver's) is valid for as long as it is live.
     */
    val isSessionValid: Boolean get() = state == SessionState.LIVE && !isExpired

    /** True when the server gave this session no deadline (driver sessions). */
    val isOpenEnded: Boolean get() = state == SessionState.LIVE && expiresAtMillis == null

    /** The session is over, or it was never there. */
    val isSessionOver: Boolean get() = state == SessionState.ENDED || state == SessionState.NONE
}

/**
 * Counts down to the server deadline and reports the state.
 *
 * The server owns the deadline: it force-closes the room when the time is up, and this clock only
 * mirrors it so the UI can show the remaining time without polling. When the deadline passes, the
 * local room is dropped too, so the screen never looks live after the session is over.
 */
internal class SessionClock(
    private val scope: CoroutineScope,
    private val onExpired: () -> Unit,
) {
    private val _timer = MutableStateFlow(AbonehSessionTimer())
    val timer: StateFlow<AbonehSessionTimer> = _timer

    private var ticker: Job? = null
    private var state: SessionState = SessionState.NONE
    private var expiresAtMillis: Long? = null
    private var pendingSeconds: Long = 0
    private var fired = false

    /** Applies the latest server answer and starts (or keeps) ticking. */
    fun apply(info: AbonehSessionInfo) {
        state = info.state
        when (info.state) {
            SessionState.LIVE -> {
                // a driver session has no deadline: it lives as long as parents are watching
                expiresAtMillis = info.expiresAtMillis
                    ?: if (info.remainingSeconds > 0) System.currentTimeMillis() + info.remainingSeconds * 1000 else null
                pendingSeconds = 0
            }
            SessionState.PENDING -> {
                // the countdown starts when the room goes live, so a provisional deadline is not used
                expiresAtMillis = null
                pendingSeconds = info.remainingSeconds
                fired = false
            }
            SessionState.ENDED, SessionState.NONE -> {
                expiresAtMillis = null
                pendingSeconds = 0
            }
        }
        emit()
        start()
    }

    fun clear() {
        ticker?.cancel()
        ticker = null
        state = SessionState.NONE
        expiresAtMillis = null
        pendingSeconds = 0
        fired = false
        _timer.value = AbonehSessionTimer()
    }

    private fun start() {
        if (ticker?.isActive == true) return
        if (state == SessionState.ENDED || state == SessionState.NONE) return
        ticker = scope.launch {
            while (true) {
                emit()
                if (state == SessionState.ENDED) break
                delay(1000)
            }
        }
    }

    private fun emit() {
        val deadline = expiresAtMillis
        if (state == SessionState.LIVE && deadline != null) {
            val left = ((deadline - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
            val expired = left <= 0
            _timer.value = AbonehSessionTimer(state, deadline, left, expired)
            if (expired && !fired) {
                fired = true
                state = SessionState.ENDED
                onExpired()
            }
        } else {
            _timer.value = AbonehSessionTimer(state, null, if (state == SessionState.PENDING) pendingSeconds else 0, false)
        }
    }
}

private fun parseIso(raw: String): Long? {
    if (raw.isBlank()) return null
    return try {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        fmt.parse(raw)?.time
    } catch (e: Exception) {
        null
    }
}
