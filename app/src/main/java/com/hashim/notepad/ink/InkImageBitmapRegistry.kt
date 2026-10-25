package com.hashim.notepad.ink

import java.lang.ref.WeakReference

/** Process-local view registry; it holds no page data and is safe to prune opportunistically. */
internal object InkImageBitmapRegistry {
    private val views = mutableListOf<WeakReference<InkSurfaceView>>()

    @Synchronized
    fun register(view: InkSurfaceView) {
        views.removeAll { it.get() == null || it.get() === view }
        views += WeakReference(view)
    }

    @Synchronized
    fun unregister(view: InkSurfaceView) {
        views.removeAll { it.get() == null || it.get() === view }
    }

    @Synchronized
    fun trimAll(level: Int) {
        val active = views.mapNotNull { it.get() }.also {
            views.removeAll { ref -> ref.get() == null }
        }
        active.forEach { it.trimImageBitmaps(level) }
    }
}
