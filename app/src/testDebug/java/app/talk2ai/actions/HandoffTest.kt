package app.talk2ai.actions

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import androidx.car.app.CarContext
import androidx.car.app.HostDispatcher
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import app.talk2ai.assistant.AssistantAction.Operation
import app.talk2ai.settings.SpeechLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, manifest = Config.NONE)
class HandoffTest {
    private val app = RuntimeEnvironment.getApplication()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val english = handoffText(SpeechLanguage.ENGLISH)

    @Suppress("DEPRECATION")
    private fun call(): Intent {
        val intent = ContactTarget(9, "Sample", "", true).callIntent()
        shadowOf(app.packageManager).addResolveInfoForIntent(intent, ResolveInfo().apply {
            isDefault = true
            activityInfo = ActivityInfo().apply { packageName = WHATSAPP; name = "TestCall" }
        })
        return intent
    }

    @Test fun backgroundCallAnnouncesOnlyAPostedNotification() = runTest {
        val actions = ContactActions(app, MessageInbox(app, this)) { false }
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertEquals(english.callPending, actions.handoff(call(), Operation.WHATSAPP))
        val notification = shadowOf(manager).allNotifications.single()
        assertEquals(60_000L, notification.timeoutAfter)
        assertEquals(WA_CALL, shadowOf(notification.contentIntent).savedIntent.type)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test fun lockedPhoneUsesLocalizedPromptAndDisabledAlertsGiveAnAlternative() = runTest {
        val actions = ContactActions(app, MessageInbox(app, this), { SpeechLanguage.RUSSIAN }) { true }
        val ru = handoffText(SpeechLanguage.RUSSIAN)
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(manager).setNotificationsEnabled(false)
        assertEquals(ru.alertsOff, actions.handoff(call(), Operation.WHATSAPP))
        assertEquals(0, shadowOf(manager).size())
        shadowOf(manager).setNotificationsEnabled(true)
        assertEquals(ru.callPending, actions.handoff(call(), Operation.WHATSAPP))
        assertEquals(1, shadowOf(manager).size())
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test fun foregroundCallDoesNotSuggestANotification() = runTest {
        val actions = ContactActions(app, MessageInbox(app, this)) { true }
        assertNull(actions.handoff(call(), Operation.WHATSAPP))
        assertEquals(WA_CALL, shadowOf(app).nextStartedActivity.type)
        assertEquals(0, shadowOf(manager).size())
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun onlyExplicitCarWazeWarnsBeforeDispatchAndDisconnectCancels() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val sequence = mutableListOf<String>()
            val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }
            var car: CarContext? = object : CarContext(owner.lifecycle, HostDispatcher()) {
                override fun startCarApp(intent: Intent) {
                    assertEquals(CarContext.ACTION_NAVIGATE, intent.action)
                    sequence += "sent"
                }
            }
            val navigator = Navigator(app, { false }) { car }
            assertNull(navigator.navigate("Test", true) { sequence += "warn" })
            assertNull(navigator.navigate("Test", false) { sequence += "warn" })
            assertEquals(listOf("warn", "sent", "sent"), sequence)
            val problem = navigator.navigate("Test", true) { car = null }
            assertTrue(problem!!.contains("disconnected"))
            assertEquals(3, sequence.size)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
