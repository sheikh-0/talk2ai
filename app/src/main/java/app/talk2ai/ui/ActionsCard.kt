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
            "Ask to \"take me to…\" and the car's navigation app (Waze or Google Maps) starts; ask to \"play…\" " +
                "and it plays in YouTube Music; ask to \"switch to Russian\" to change language.",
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
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (ui.slackRepliesAllowed) "Music control allowed" else "Allow music control",
                style = MaterialTheme.typography.titleSmall,
            )
            Caption(
                "To start songs in YouTube Music, Talk2AI needs notification access, which is how Android lets " +
                    "an app control another app's music. Talk2AI doesn't read other apps' notifications. YouTube " +
                    "Music has to be playing or paused (for example from the last drive) to take a request.",
            )
            if (!ui.slackRepliesAllowed) OutlinedButton(onClick = actions.onAllowSlackReplies) { Text("Allow notification access") }
        }
    }
}
