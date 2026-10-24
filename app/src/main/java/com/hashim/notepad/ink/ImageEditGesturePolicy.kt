package com.hashim.notepad.ink

/** Hit targets understood by the explicit image-object editing mode. */
internal enum class ImageEditHit {
    RESIZE_HANDLE,
    IMAGE,
    EMPTY,
}

/** Action selected for the first contact in image-object editing mode. */
internal enum class ImageEditAction {
    RESIZE,
    MOVE,
    IGNORE,
}

/**
 * Keeps the object-edit routing decision independent from the ink implementation.
 * While object editing is active, even an empty contact is consumed (rather than
 * falling through to pen/finger navigation), so manipulation can never create ink.
 */
internal object ImageEditGesturePolicy {
    fun downAction(objectEditMode: Boolean, hit: ImageEditHit): ImageEditAction {
        if (!objectEditMode) return ImageEditAction.IGNORE
        return when (hit) {
            ImageEditHit.RESIZE_HANDLE -> ImageEditAction.RESIZE
            ImageEditHit.IMAGE -> ImageEditAction.MOVE
            ImageEditHit.EMPTY -> ImageEditAction.IGNORE
        }
    }

    fun consumesInk(objectEditMode: Boolean): Boolean = objectEditMode
}
