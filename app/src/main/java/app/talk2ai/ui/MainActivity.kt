package app.talk2ai.ui

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.talk2ai.AppGraph
import app.talk2ai.assistant.slack.SlackReplyListener
import app.talk2ai.voice.PhoneMicInput
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    private val micAllowed = MutableStateFlow(false)
    private val slackRepliesAllowed = MutableStateFlow(false)
    private val locationAllowed = MutableStateFlow(false)
    private val askLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        locationAllowed.value = AppGraph.location.allowed()
    }
    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micAllowed.value = granted
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val engine = AppGraph.engine
        val settings = AppGraph.settings
        val usage = AppGraph.usage
        val actions = PhoneActions(
            onTalk = { AppGraph.talk(PhoneMicInput(this)) },
            onStop = engine::stop,
            onNewConversation = engine::newConversation,
            onAllowMic = { askMic.launch(Manifest.permission.RECORD_AUDIO) },
            onSelectProvider = settings::setProvider,
            onSaveApiKey = settings::setApiKey,
            onSelectModel = settings::setModel,
            onWebSearch = settings::setWebSearch,
            onSelectLimit = settings::setMonthlyLimit,
            onResetUsage = usage::reset,
            onSelectLanguage = settings::setLanguage,
            onFollowUp = settings::setFollowUp,
            onVoiceSettings = ::openVoiceSettings,
            onAllowSlackReplies = ::openNotificationAccess,
            onShareLocation = settings::setShareLocation,
            onSelectAnswerLanguage = settings::setAnswerLanguage,
            onEndWord = settings::setEndWord,
            onLiveVoice = settings::setLiveVoice,
            onSelectLiveModel = settings::setLiveModel,
            onSaveProfile = settings::setProfile,
            onAllowLocation = {
                askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            },
        )
        val colors = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            dynamicDarkColorScheme(this)
        } else {
            darkColorScheme(primary = Color(FALLBACK_PRIMARY))
        }
        setContent {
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
            val liveVoice by settings.liveVoice.collectAsStateWithLifecycle()
            val liveModel by settings.liveModel.collectAsStateWithLifecycle()
            val profile by settings.profile.collectAsStateWithLifecycle()
            val ui = PhoneUi(
                talk, mic, provider, hints, models, webSearch, limit, spent, usage.month(), language, followUp, slackReplies,
                shareLocation, location, answerLanguage, endWord, liveVoice = liveVoice, liveModel = liveModel, profile = profile,
            )
            MaterialTheme(colorScheme = colors) { MainScreen(ui, actions) }
        }
    }

    override fun onResume() {
        super.onResume()
        micAllowed.value = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        locationAllowed.value = AppGraph.location.allowed()
        slackRepliesAllowed.value = getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(slackListener())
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
        const val FALLBACK_PRIMARY = 0xFF7CD4FF
    }
}
