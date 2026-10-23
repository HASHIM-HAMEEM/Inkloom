package com.hashim.notepad.audio

import org.junit.Assert.assertFalse
import org.junit.Test

class AudioHousekeepingSyncTest {
    @Test fun incompleteManifestFailsClosedWithoutNetwork() {
        val result = AudioHousekeepingSync.registerManifest(
            uid = "owner",
            token = "token",
            recordingId = "recording",
            verifiedAssetIds = emptyList(),
            deleted = true,
            active = false,
            updatedAt = 1L,
        )
        assertFalse(result.registered)
    }

    @Test fun malformedOrDuplicateAssetIdsFailClosedWithoutNetwork() {
        val malformed = AudioHousekeepingSync.registerManifest(
            "owner", "token", "recording", listOf("not-a-uuid"), true, false, 1L,
        )
        val duplicate = AudioHousekeepingSync.registerManifest(
            "owner", "token", "recording",
            listOf("00000000-0000-0000-0000-000000000001", "00000000-0000-0000-0000-000000000001"),
            true, false, 1L,
        )
        assertFalse(malformed.registered)
        assertFalse(duplicate.registered)
    }
}
