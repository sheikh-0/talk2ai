package app.talk2ai.ui

import app.talk2ai.diagnostics.Event as Trace
import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import app.talk2ai.wake.DriveService
import app.talk2ai.wake.DriveMonitor
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.talk2ai.AppGraph
import app.talk2ai.assistant.slack.SlackReplyListener
import app.talk2ai.voice.PhoneMicInput
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    private val contactsAllowed = MutableStateFlow(false)
    private val callsAllowed = MutableStateFlow(false)
    private val contacts = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refreshContactPermissions()
    }
    private fun refreshContactPermissions() {
        contactsAllowed.value = checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        callsAllowed.value = checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
    }

    private val micAllowed = MutableStateFlow(false)
    private val slackRepliesAllowed = MutableStateFlow(false)
    private val locationAllowed = MutableStateFlow(false)
    private val askLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        locationAllowed.value = AppGraph.location.allowed()
    }
    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micAllowed.value = granted
        Trace.PERMISSIONS("mic" to granted)
    }

    private val monitor = DriveMonitor(this)
    private val autoStatus = MutableStateFlow<String?>(null)
    private val autoPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        locationAllowed.value = AppGraph.location.allowed()
        if (monitor.precise()) AppGraph.settings.setAutoDrive(true)
        else autoStatus.value = "GPS auto-start needs precise location. Enable it in Android settings."
    }

    private fun observeAutoDrive() {
        val settings = AppGraph.settings
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                combine(settings.autoDrive, DriveService.active, micAllowed, AppGraph.engine.state) { auto, drive, mic, talk ->
                    auto && mic && !drive && !talk.active
                }.distinctUntilChanged().collectLatest { watch ->
                    if (!watch) {
                        if (settings.autoDrive.value) autoStatus.value = null
                        return@collectLatest
                    }
                    val pause = settings.autoDriveDelay()
                    if (pause > 0) {
                        Trace.GPS_PAUSED("remainingMs" to pause)
                        autoStatus.value = "Auto-start paused. You can turn on Drive mode manually."
                        delay(pause)
                    }
                    autoStatus.value = null
                    monitor.watch({ autoStatus.value = it }) {
                        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && settings.autoDrive.value &&
                            !DriveService.active.value && !AppGraph.engine.state.value.active && settings.autoDriveDelay() == 0L) {
                            startDrive()
                        }
                    }
                }
            }
        }
    }

    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { startDrive() }

    private fun startDrive() {
        Trace.DRIVE_REQUEST()
        try {
            ContextCompat.startForegroundService(this, Intent(this, DriveService::class.java))
        } catch (e: IllegalStateException) {
            Trace.DRIVE_ERROR("error" to e)
            DriveService.error.value = "Start drive mode while the phone app is visible."
        } catch (e: SecurityException) {
            Trace.DRIVE_ERROR("error" to e)
            DriveService.error.value = "Allow microphone access before starting Drive mode."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val engine = AppGraph.engine
        val settings = AppGraph.settings
        val usage = AppGraph.usage
        observeAutoDrive()
        val actions = PhoneActions(
            onTalk = { AppGraph.talk(PhoneMicInput(this)) },
            onStop = engine::stop,
            onNewConversation = engine::newConversation,
            onConfirm = engine::answerConfirmation,
            onAllowContacts = { contacts.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.POST_NOTIFICATIONS)) },
            onAllowCalls = { contacts.launch(arrayOf(Manifest.permission.CALL_PHONE)) },
            onMessages = { enabled ->
                settings.setMessages(enabled)
                if (!enabled) {
                    if (engine.state.value.local != null) engine.stop()
                    AppGraph.inbox.clear()
                    settings.setAnnounce(false)
                }
            },
            onAnnounce = settings::setAnnounce,
            onDismissMessage = {
                if (engine.state.value.local == AppGraph.inbox.preview.value?.display && engine.state.value.local != null) engine.stop()
                AppGraph.inbox.clear()
            },
            onAllowMic = { askMic.launch(Manifest.permission.RECORD_AUDIO) },
            onSelectProvider = AppGraph::chooseProvider,
            onSaveApiKey = { provider, key ->
                engine.newConversation()
                settings.setApiKey(provider, key)
            },
            onSelectModel = settings::setModel,
            onWebSearch = settings::setWebSearch,
            onSelectLimit = settings::setMonthlyLimit,
            onResetUsage = usage::reset,
            onSelectLanguage = {
                settings.setLanguage(it)
                AppGraph.speechPacks.request(it)
            },
            onPrepareSpeech = AppGraph.speechPacks::request,
            onFollowUp = settings::setFollowUp,
            onVoiceSettings = ::openVoiceSettings,
            onAllowSlackReplies = ::openNotificationAccess,
            onShareLocation = settings::setShareLocation,
            onSelectAnswerLanguage = settings::setAnswerLanguage,
            onEndWord = settings::setEndWord,
            onCheckGemini = AppGraph::testGemini,
            onGeminiLive = settings::setGeminiLive,
            onGeminiVoice = settings::setGeminiVoice,
            onGeminiInterrupt = settings::setGeminiInterrupt,
            onLiveVoice = settings::setLiveVoice,
            onSelectLiveModel = settings::setLiveModel,
            onNamedWake = settings::setNamedWake,
            onAutoDrive = { enabled ->
                autoStatus.value = null
                if (!enabled) settings.setAutoDrive(false)
                else {
                    // Granting location solely for speed checks must not start sharing addresses.
                    if (!AppGraph.location.allowed()) settings.setShareLocation(false)
                    autoPermissions.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS))
                }
            },
            onDrive = { enabled ->
                Trace.SETTING("drive" to enabled)
                if (!enabled) stopService(Intent(this, DriveService::class.java))
                else if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED) startDrive()
                else notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            },
            onSecondLanguage = {
                settings.setSecondLanguage(it)
                it?.let(AppGraph.speechPacks::request)
            },
            onForget = { engine.newConversation(); settings.saveFact(it, null) },
            onSaveProfile = { engine.newConversation(); settings.setProfile(it) },
            onAllowLocation = {
                askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            },
        )
        val colors = darkColorScheme(
            primary = Color(0xFF8ADFD0), background = Color(0xFF0A1016),
            surface = Color(0xFF101820), surfaceContainerLow = Color(0xFF141E27),
            surfaceContainer = Color(0xFF18252E), onSurfaceVariant = Color(0xFFB7C7D3),
            primaryContainer = Color(0xFF143D3B), onPrimaryContainer = Color(0xFFB6FFF0),
        )
        setContent {
            val allowedContacts by contactsAllowed.collectAsStateWithLifecycle()
            val allowedCalls by callsAllowed.collectAsStateWithLifecycle()
            val messages by settings.messages.collectAsStateWithLifecycle()
            val announce by settings.announce.collectAsStateWithLifecycle()
            val incoming by AppGraph.inbox.preview.collectAsStateWithLifecycle()
            val talk by engine.state.collectAsStateWithLifecycle()
            val mic by micAllowed.collectAsStateWithLifecycle()
            val provider by settings.provider.collectAsStateWithLifecycle()
            val hints by settings.keyHints.collectAsStateWithLifecycle()
            val models by settings.models.collectAsStateWithLifecycle()
            val webSearch by settings.webSearch.collectAsStateWithLifecycle()
            val limit by settings.monthlyLimitUsd.collectAsStateWithLifecycle()
            val spent by usage.usage.collectAsStateWithLifecycle()
            val language by settings.language.collectAsStateWithLifecycle()
            val followUp by settings.followUp.collectAsStateWithLifecycle()
            val slackReplies by slackRepliesAllowed.collectAsStateWithLifecycle()
            val shareLocation by settings.shareLocation.collectAsStateWithLifecycle()
            val location by locationAllowed.collectAsStateWithLifecycle()
            val answerLanguage by settings.answerLanguage.collectAsStateWithLifecycle()
            val endWord by settings.endWord.collectAsStateWithLifecycle()
            val geminiLive by settings.geminiLive.collectAsStateWithLifecycle()
            val geminiVoice by settings.geminiVoice.collectAsStateWithLifecycle()
            val geminiInterrupt by settings.geminiInterrupt.collectAsStateWithLifecycle()
            val liveVoice by settings.liveVoice.collectAsStateWithLifecycle()
            val liveModel by settings.liveModel.collectAsStateWithLifecycle()
            val profile by settings.profile.collectAsStateWithLifecycle()
            val namedWake by settings.namedWake.collectAsStateWithLifecycle()
            val conversationProvider by AppGraph.conversationProvider.collectAsStateWithLifecycle()
            val autoDrive by settings.autoDrive.collectAsStateWithLifecycle()
            val autoDriveStatus by autoStatus.collectAsStateWithLifecycle()
            val drive by DriveService.active.collectAsStateWithLifecycle()
            val error by DriveService.error.collectAsStateWithLifecycle()
            val facts by settings.facts.collectAsStateWithLifecycle()
            val second by settings.secondLanguage.collectAsStateWithLifecycle()
            val packs by AppGraph.speechPacks.status.collectAsStateWithLifecycle()
            val ui = PhoneUi(
                talk, mic, provider, hints, models, webSearch, limit, spent, usage.month(), language, followUp, slackReplies,
                shareLocation, location, answerLanguage, endWord, liveVoice = liveVoice, liveModel = liveModel, profile = profile,
                geminiLive = geminiLive, geminiVoice = geminiVoice, geminiInterrupt = geminiInterrupt,
                namedWake = namedWake, conversationProvider = conversationProvider,
                autoDrive = autoDrive, autoDriveStatus = autoDriveStatus,
                facts = facts, drive = drive, driveError = error, secondLanguage = second,
                contactsAllowed = allowedContacts, callsAllowed = allowedCalls,
                messages = messages, announce = announce, incoming = incoming?.display,
                packs = listOfNotNull(language, second).distinct().mapNotNull { packs[it] },
            )
            MaterialTheme(colorScheme = colors) { MainScreen(ui, actions) }
        }
    }

    override fun onStart() {
        super.onStart()
        AppGraph.phoneVisible = true
        Trace.PHONE_VISIBLE()
    }

    override fun onStop() {
        AppGraph.phoneVisible = false
        Trace.PHONE_HIDDEN()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        refreshContactPermissions()
        micAllowed.value = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        locationAllowed.value = AppGraph.location.allowed()
        slackRepliesAllowed.value = getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(slackListener())
        Trace.PERMISSIONS("mic" to micAllowed.value, "location" to locationAllowed.value,
            "notifications" to slackRepliesAllowed.value)
    }

    private fun slackListener() = ComponentName(this, SlackReplyListener::class.java)

    private fun openNotificationAccess() {
        val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, slackListener().flattenToString())
        try {
            startActivity(detail)
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "No notification access screen for one app", e)
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
    }

    private fun openVoiceSettings() {
        try {
            startActivity(Intent(ACTION_TTS_SETTINGS))
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "No text-to-speech settings screen", e)
        }
    }

    private companion object {
        const val TAG = "MainActivity"
        const val ACTION_TTS_SETTINGS = "com.android.settings.TTS_SETTINGS"
    }
}
