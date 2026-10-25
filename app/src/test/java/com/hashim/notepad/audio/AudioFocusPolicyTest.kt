package com.hashim.notepad.audio

import android.media.AudioManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioFocusPolicyTest {
    @Test
    fun deniedAndDelayedFocusAreNotAccepted() {
        assertFalse(AudioFocusPolicy.isGranted(AudioManager.AUDIOFOCUS_REQUEST_FAILED))
        assertFalse(AudioFocusPolicy.isGranted(AudioManager.AUDIOFOCUS_REQUEST_DELAYED))
        assertTrue(AudioFocusPolicy.isGranted(AudioManager.AUDIOFOCUS_REQUEST_GRANTED))
    }

    @Test
    fun interruptionPausesButFocusGainNeverAutoResumes() {
        assertTrue(AudioFocusPolicy.shouldPause(AudioManager.AUDIOFOCUS_LOSS))
        assertTrue(AudioFocusPolicy.shouldPause(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT))
        assertFalse(AudioFocusPolicy.shouldPause(AudioManager.AUDIOFOCUS_GAIN))
        assertFalse(AudioFocusPolicy.shouldAutoResume(AudioManager.AUDIOFOCUS_GAIN))
    }
}
