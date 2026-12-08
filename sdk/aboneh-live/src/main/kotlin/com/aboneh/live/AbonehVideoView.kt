package com.aboneh.live

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.ViewGroup
import android.widget.FrameLayout
import io.livekit.android.renderer.TextureViewRenderer
import io.livekit.android.room.Room

/**
 * A view that shows live video. Put it in your layout and pass it to a session's attach().
 *
 * 0.3.1: the view owns the renderer's EGL lifecycle. A WebRTC renderer takes exactly one
 * init() per init()/release() cycle, so pointing the same view at a second Room recycles the
 * renderer first. Skipping that is what threw IllegalStateException("Already initialized")
 * on the second start()/join().
 */
class AbonehVideoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    private val mainHandler = Handler(Looper.getMainLooper())

    internal val renderer = TextureViewRenderer(context)

    private var boundRoom: Room? = null

    init {
        addView(renderer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /** Points the renderer at [room]'s EGL context. Safe for every new Room. */
    internal fun bind(room: Room) = onMain {
        if (boundRoom === room) return@onMain
        if (boundRoom != null) recycleRenderer()
        room.initVideoRenderer(renderer)
        boundRoom = room
    }

    /** Drops the EGL context and the last frame on screen. The next bind() starts fresh. */
    internal fun releaseRenderer() = onMain {
        if (boundRoom == null) return@onMain
        recycleRenderer()
        boundRoom = null
    }

    /**
     * Releases the renderer and gives the TextureView a new SurfaceTexture. Without the
     * detach/attach the renderer comes back initialized but with no surface, so it stays black.
     */
    private fun recycleRenderer() {
        runCatching { renderer.release() }
        (renderer.parent as? ViewGroup)?.removeView(renderer)
        if (renderer.parent == null) {
            addView(renderer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
    }

    /** Mirror the picture (useful for the front camera preview). */
    fun setMirror(mirror: Boolean) = renderer.setMirror(mirror)

    private inline fun onMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post { block() }
    }
}
