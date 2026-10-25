package com.hashim.notepad.ui

import android.widget.Magnifier
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/**
 * Robolectric has no window Surface for the platform TextField magnifier. Only its rendering calls
 * are shimmed in the long-press host test: the production field, native selection gestures, handles,
 * context menu and clipboard code still run. This is not native magnifier rendering validation.
 */
@Implements(Magnifier::class)
class HostTextMagnifierShadow {
    @Implementation fun show(sourceCenterX: Float, sourceCenterY: Float) = Unit
    @Implementation fun show(sourceCenterX: Float, sourceCenterY: Float, magnifierCenterX: Float, magnifierCenterY: Float) = Unit
    @Implementation fun update() = Unit
    @Implementation fun dismiss() = Unit
}
