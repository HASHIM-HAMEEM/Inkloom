package com.hashim.notepad

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.MutableState
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class InboundIntentGateTest {
    private companion object {
        const val VIEW_EVENT_KEY = "com.hashim.notepad.extra.VIEW_EVENT_KEY"
        const val SHARE_EVENT_KEY = "com.hashim.notepad.extra.SHARE_EVENT_KEY"
    }

    @Before fun initializeWorkRuntime() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            ApplicationProvider.getApplicationContext(),
            Configuration.Builder().setExecutor { task -> task.run() }.build(),
        )
    }

    @Test
    fun acceptsNewViewAndShareKeysButRejectsLifecycleReplay() {
        assertTrue(shouldHandleInboundEvent("view-1", null))
        assertFalse(shouldHandleInboundEvent("view-1", "view-1"))
        assertTrue(shouldHandleInboundEvent("share-1", "view-1"))
        assertFalse(shouldHandleInboundEvent("share-1", "share-1"))
    }

    @Test
    fun viewDeliveryIdentityIsNotReplayedAfterLibraryConsumesPayload() {
        val uri = Uri.parse("content://local/test.pdf")
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/pdf")
            .putExtra(VIEW_EVENT_KEY, "view-2")

        val controller = Robolectric.buildActivity(MainActivity::class.java, intent)
            .create()
            .start()
            .resume()
        val first = controller.get()
        val delivered = requireNotNull(viewEvent(first))
        assertEquals("view-2", delivered.id)
        assertEquals(uri, delivered.uri)
        assertNull(first.intent.data)

        controller.recreate()
        val recreated = controller.get()
        // The real Library retains the pending request in its own saveable coordinator.
        // The Activity must not redeliver the already-consumed source event.
        assertNull(viewEvent(recreated))
        val handled = MainActivity::class.java.getDeclaredField("handledViewKey").apply { isAccessible = true }
        assertEquals("view-2", handled.get(recreated))
        assertNull(recreated.intent.data)
    }

    @Test
    fun newExplicitSendWithSameUriIsASeparateDeliveryAfterViewAndReplay() {
        val uri = Uri.parse("content://local/test.pdf")
        val controller = Robolectric.buildActivity(
            MainActivity::class.java,
                Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/pdf")
                .putExtra(VIEW_EVENT_KEY, "view-1"),
        ).create().start().resume()
        val activity = controller.get()

        val firstSend = sendIntent(uri, "share-1")
        controller.newIntent(firstSend)
        val firstShare = requireNotNull(shareEvent(activity))
        assertEquals("share-1", firstShare.id)
        assertEquals(listOf(uri), firstShare.share.uris)
        assertNull(activity.intent.data)

        controller.newIntent(sendIntent(uri, "share-1"))
        assertSame(firstShare, shareEvent(activity))

        controller.newIntent(sendIntent(uri, "share-2"))
        val secondShare = requireNotNull(shareEvent(activity))
        assertEquals("share-2", secondShare.id)
        assertEquals(listOf(uri), secondShare.share.uris)
        assertTrue(secondShare !== firstShare)
        assertNull(activity.intent.data)
    }

    private fun sendIntent(uri: Uri, eventId: String): Intent =
        Intent(Intent.ACTION_SEND)
            .setType("application/pdf")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(SHARE_EVENT_KEY, eventId)

    private fun viewEvent(activity: MainActivity): InboundViewEvent? =
        stateValue(activity, "launchUri")

    private fun shareEvent(activity: MainActivity): InboundShareEvent? =
        stateValue(activity, "launchShare")

    @Suppress("UNCHECKED_CAST")
    private fun <T> stateValue(activity: MainActivity, fieldName: String): T? {
        val field = MainActivity::class.java.getDeclaredField(fieldName).apply { isAccessible = true }
        return (field.get(activity) as MutableState<T?>).value
    }
}
