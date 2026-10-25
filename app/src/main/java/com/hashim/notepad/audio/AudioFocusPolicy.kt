package com.hashim.notepad.audio

import android.media.AudioManager

internal object AudioFocusPolicy {
    fun isGranted(result: Int): Boolean = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED

    fun shouldPause(change: Int): Boolean =
        change == AudioManager.AUDIOFOCUS_LOSS ||
            change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT ||
            change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK

    /** A focus gain is only observed; it never resumes a session automatically. */
    fun shouldAutoResume(change: Int): Boolean = false
}
