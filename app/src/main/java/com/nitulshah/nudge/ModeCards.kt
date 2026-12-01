package com.nitulshah.nudge

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// Cards shown on the Home tab for choosing and maintaining a tracking mode.

private val cardShape = RoundedCornerShape(18.dp)
private val buttonShape = RoundedCornerShape(14.dp)

@Composable
private fun ModeCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape    = cardShape,
        colors   = CardDefaults.cardColors(containerColor = Slate800)
    ) {
        Column(
            modifier            = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) { content() }
    }
}

@Composable
private fun CardTitle(text: String) = Text(
    text,
    style      = MaterialTheme.typography.titleMedium,
    fontWeight = FontWeight.ExtraBold,
    color      = MaterialTheme.colorScheme.onBackground
)

@Composable
private fun CardBody(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = Slate400
)

/** First run: pick how Nudge tracks. Nothing is tracked until a choice is made. */
@Composable
fun ModeChooserCard(onChoose: (TrackingMode) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "How should Nudge track your phone use?",
                style      = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
                color      = MaterialTheme.colorScheme.onBackground
            )
            CardBody("You can change this any time in Settings.")
        }

        ModeCard {
            CardTitle("Standard")
            CardBody(
                "Counts unlocks, session length and time in feed apps like Instagram and " +
                    "YouTube. It doesn't use an accessibility service, so banking and " +
                    "government apps work normally. Scrolls aren't counted."
            )
            Button(
                onClick  = { onChoose(TrackingMode.STANDARD) },
                modifier = Modifier.fillMaxWidth(),
                shape    = buttonShape
            ) { Text("Use Standard") }
        }

        ModeCard {
            CardTitle("Precision")
            CardBody(
                "Also counts every scroll, using Android's accessibility service. Some " +
                    "banking and government apps refuse to run beside an accessibility " +
                    "service, so Nudge can pause itself when you open the ones you choose, " +
                    "and offer to resume afterwards."
            )
            OutlinedButton(
                onClick  = { onChoose(TrackingMode.PRECISION) },
                modifier = Modifier.fillMaxWidth(),
                shape    = buttonShape
            ) { Text("Use Precision") }
        }
    }
}

/** Standard mode works without this; usage access only adds time in feed apps. */
@Composable
fun UsageAccessCard(context: Context) {
    ModeCard {
        CardTitle("See your time in feed apps")
        CardBody(
            "Allow usage access so Nudge can show how long you spend in apps like " +
                "Instagram and YouTube. Unlocks and sessions already work without it."
        )
        Button(
            onClick  = { context.startActivity(UsageAccess.settingsIntent(context)) },
            modifier = Modifier.fillMaxWidth(),
            shape    = buttonShape
        ) { Text("Allow usage access") }
    }
}

/** Precision mode, after Nudge stepped aside for a conflicting app. */
@Composable
fun PausedCard(context: Context, pausedFor: String?, usageGranted: Boolean) {
    ModeCard {
        CardTitle("Scroll tracking is paused")
        CardBody(
            (if (pausedFor != null) "Nudge stepped aside while $pausedFor was open. " else "") +
                "Turn it back on to keep counting scrolls."
        )
        Button(
            onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            },
            modifier = Modifier.fillMaxWidth(),
            shape    = buttonShape
        ) { Text("Turn back on") }

        if (!usageGranted) {
            CardBody(
                "Allow usage access and Nudge will also remind you when you open a feed app."
            )
            OutlinedButton(
                onClick  = { context.startActivity(UsageAccess.settingsIntent(context)) },
                modifier = Modifier.fillMaxWidth(),
                shape    = buttonShape
            ) { Text("Allow usage access") }
        }
    }
}

/** One-time note for people who set Nudge up before modes existed. */
@Composable
fun BankingNoticeCard(onTurnOn: () -> Unit, onDismiss: () -> Unit) {
    ModeCard {
        CardTitle("A banking app blocking Nudge?")
        CardBody(
            "Some banking and government apps refuse to run while an accessibility " +
                "service is on. Nudge can pause itself when you open the apps you choose, " +
                "then offer to resume."
        )
        Row(
            modifier              = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick  = onTurnOn,
                modifier = Modifier.weight(1f),
                shape    = buttonShape
            ) { Text("Turn on") }
            TextButton(
                onClick  = onDismiss,
                modifier = Modifier.weight(1f)
            ) { Text("Not now") }
        }
        Spacer(Modifier.height(0.dp))
    }
}
