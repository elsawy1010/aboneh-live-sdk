package com.aboneh.live

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout
import io.livekit.android.renderer.TextureViewRenderer
import io.livekit.android.room.Room

/** A view that shows live video. Put it in your layout and pass it to a session's attach(). */
class AbonehVideoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    internal val renderer = TextureViewRenderer(context)
    private var boundRoom: Room? = null

    init {
        addView(renderer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    internal fun bind(room: Room) {
        if (boundRoom !== room) {
            room.initVideoRenderer(renderer)
            boundRoom = room
        }
    }

    /** Mirror the picture (useful for the front camera preview). */
    fun setMirror(mirror: Boolean) = renderer.setMirror(mirror)
}
