package app.talk2ai.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import app.talk2ai.R

/** What the assistant can do besides talking (navigation, music, language), and what it needs for it. */
@Composable
fun ActionsCard(ui: PhoneUi, actions: PhoneActions) {
    SectionCard(title = "In the car", icon = R.drawable.ic_car) {
        Caption(
            "Open Talk2AI on Android Auto and ask for directions. If asked to confirm, wait for the tone " +
                "and say “yes” or “no”. Android Auto sends the destination to your map app. " +
                "You can also ask to play music in YouTube Music or switch languages.",
        )
        HorizontalDivider()
        SwitchRow(
            title = "Share location with the assistant",
            caption = "Your current address goes with each question, so it can find nearby places and addresses, " +
                "even when you say a Portuguese street name in Russian or English.",
            checked = ui.shareLocation,
            onChange = actions.onShareLocation,
        )
        if (ui.shareLocation && !ui.locationAllowed) {
            OutlinedButton(onClick = actions.onAllowLocation) { Text("Allow location") }
        }
        HorizontalDivider()
        Text("Calls and messages", style = MaterialTheme.typography.titleMedium)
        Caption("Say “Call Катя on WhatsApp”, “Call Alex” or “Text Alex saying I’m outside”. " +
            "Contacts are matched on this phone. Listen to the readback and confirm after the tone. " +
            "SMS drafts and background WhatsApp calls need a tap on the phone when parked.")
        if (!ui.contactsAllowed) {
            OutlinedButton(onClick = actions.onAllowContacts) { Text("Allow contacts and handoff alerts") }
        } else if (!ui.callsAllowed) {
            OutlinedButton(onClick = actions.onAllowCalls) { Text("Allow cellular calls") }
        } else Caption("Contact lookup and cellular calls allowed")
        SwitchRow(
            title = "Show WhatsApp and SMS messages",
            caption = "Show the latest notification text and emoji on your phone and car screen for up to two minutes. " +
                "Anyone nearby can see it. No photos. Say “Read my message” or “Reply in Hebrew, I’m on my way”.",
            checked = ui.messages,
            onChange = actions.onMessages,
        )
        if (ui.messages) {
            if (!ui.slackRepliesAllowed) OutlinedButton(onClick = actions.onAllowSlackReplies) { Text("Allow message access") }
            SwitchRow(
                title = "Read incoming messages aloud",
                caption = "Read new text when Talk2AI is visible, Android Auto is connected or Drive mode is on. " +
                    "Passengers can hear it. Replies use the notification’s Reply button after confirmation.",
                checked = ui.announce,
                onChange = actions.onAnnounce,
            )
        }
        HorizontalDivider()
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (ui.slackRepliesAllowed) "Music control allowed" else "Allow music control",
                style = MaterialTheme.typography.titleSmall,
            )
            Caption(
                "To start songs in YouTube Music, Talk2AI needs notification access, which is how Android lets " +
                    "an app control another app's music. YouTube " +
                    "Music has to be playing or paused (for example from the last drive) to take a request.",
            )
            if (!ui.slackRepliesAllowed) OutlinedButton(onClick = actions.onAllowSlackReplies) { Text("Allow notification access") }
        }
    }
}
