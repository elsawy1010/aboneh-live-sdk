package com.aboneh.live

/** Connection state of a session. */
enum class LiveState { IDLE, CONNECTING, LIVE, ENDED, ERROR }

/** Thrown when the SDK cannot start (missing permission, bad token, no network). */
class AbonehLiveException(message: String, cause: Throwable? = null) : Exception(message, cause)
