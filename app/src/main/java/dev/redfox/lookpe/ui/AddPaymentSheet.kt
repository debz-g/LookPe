package dev.redfox.lookpe.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.fragment.app.FragmentActivity
import dev.redfox.lookpe.Money
import dev.redfox.lookpe.data.Payment
import dev.redfox.lookpe.data.Repository
import dev.redfox.lookpe.data.refreshWidgets
import dev.redfox.lookpe.formatTime
import dev.redfox.lookpe.reveal.askForBiometric
import dev.redfox.obsidian.components.ActionPillButton
import dev.redfox.obsidian.components.ObSheet
import dev.redfox.obsidian.components.ObTextField
import dev.redfox.obsidian.components.PillButton
import dev.redfox.obsidian.theme.ObSpacing
import dev.redfox.obsidian.theme.ObsidianTheme
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val dayLabel = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH)
private val clockFormat = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

/** Two payments of the same amount this close together are probably the same one. */
private const val SIMILAR_WITHIN_MS = 10 * 60_000L

/**
 * Reads a time someone types: "8:07 PM", "8 pm", "8.07pm", or 24-hour "20:07". Without AM/PM only
 * 13:00-23:59 and 0:00-0:59 make sense, so "8:07" alone is refused rather than guessed.
 */
internal fun parseClock(text: String): LocalTime? {
    val m = Regex("""^\s*(\d{1,2})(?:[:.](\d{2}))?\s*([AaPp])?\.?[Mm]?\.?\s*$""").matchEntire(text) ?: return null
    val hour = m.groupValues[1].toInt()
    val minute = m.groupValues[2].ifEmpty { "0" }.toInt()
    val suffix = m.groupValues[3].lowercase()
    if (minute > 59) return null
    val h24 = when (suffix) {
        "" -> if (hour in 13..23 || hour == 0) hour else return null
        else -> if (hour !in 1..12) return null else (hour % 12) + if (suffix == "p") 12 else 0
    }
    return LocalTime.of(h24, minute)
}

/** The existing payment of the same amount closest to [at], if one is within ten minutes. */
internal fun similarPayment(existing: List<Payment>, paise: Long, at: Long): Payment? =
    existing.filter { it.amountPaise == paise && abs(it.receivedAt - at) <= SIMILAR_WITHIN_MS }
        .minByOrNull { abs(it.receivedAt - at) }

/**
 * Adds a payment LookPe never saw, for [day]. Saving asks for the same fingerprint / PIN as an edit.
 * A warning shows when a payment of the same amount is already there at about that time, because once
 * LookPe is running again it may still pick the real notification up.
 */
@Composable
fun AddPaymentSheet(day: LocalDate, sameDay: List<Payment>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = ObsidianTheme.colors
    val type = ObsidianTheme.typography
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now()

    var amount by remember { mutableStateOf("") }
    var payer by remember { mutableStateOf("") }
    var time by remember { mutableStateOf(if (day == today) clockFormat.format(LocalTime.now()) else "12:00 PM") }

    val paise = Money.parse(amount)
    val clock = parseClock(time)
    val at = clock?.let { day.atTime(it).atZone(zone).toInstant().toEpochMilli() }
    val future = at != null && at > System.currentTimeMillis()
    val similar = if (paise != null && at != null) similarPayment(sameDay, paise, at) else null
    val canSave = paise != null && at != null && !future

    ObSheet(onDismiss = onDismiss, title = "Add a missing payment") {
        Column(Modifier.padding(horizontal = ObSpacing.Gutter).padding(bottom = ObSpacing.XL)) {
            Text(
                "For a payment PhonePe received but LookPe never saw. Open LookPe first and give it a minute: " +
                    "it picks up notifications still on the phone by itself.",
                style = type.body,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(ObSpacing.L))
            ObTextField(
                value = amount,
                onValueChange = { amount = it },
                label = "Amount (₹)",
                isError = amount.isNotEmpty() && paise == null,
                supportingText = if (amount.isNotEmpty() && paise == null) "Enter an amount like 250 or 250.50" else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(ObSpacing.M))
            ObTextField(
                value = payer,
                onValueChange = { payer = it },
                label = "From",
                placeholder = "Name or last digits (optional)",
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(ObSpacing.M))
            ObTextField(
                value = time,
                onValueChange = { time = it },
                label = "Time on ${if (day == today) "today" else dayLabel.format(day)}",
                isError = clock == null || future,
                supportingText = when {
                    clock == null -> "Type it like 8:07 PM"
                    future -> "That time hasn't happened yet"
                    else -> null
                },
                modifier = Modifier.fillMaxWidth(),
            )
            if (similar != null) {
                Spacer(Modifier.height(ObSpacing.M))
                Text(
                    "${Money.format(similar.amountPaise)} at ${formatTime(similar.receivedAt)} is already recorded. " +
                        "Add this only if it is a different payment.",
                    style = type.body,
                    color = colors.warning,
                )
            }
            Spacer(Modifier.height(ObSpacing.L))
            Row(horizontalArrangement = Arrangement.spacedBy(ObSpacing.S), verticalAlignment = Alignment.CenterVertically) {
                ActionPillButton(
                    text = "Add",
                    onClick = {
                        val activity = context as? FragmentActivity
                        if (canSave && activity != null) {
                            activity.askForBiometric(
                                onSuccess = {
                                    scope.launch {
                                        Repository.get(context).addManual(paise!!, payer.trim().ifEmpty { null }, at!!)
                                        refreshWidgets(context)
                                        onDismiss()
                                    }
                                },
                                onFail = {},
                                title = "Add payment",
                                subtitle = "Confirm it's you to add this payment",
                            )
                        }
                    },
                    primary = true,
                    enabled = canSave,
                )
                PillButton(text = "Cancel", onClick = onDismiss)
            }
            Spacer(Modifier.height(ObSpacing.S))
            Text("Adding asks for your fingerprint or PIN.", style = type.body, color = colors.textTertiary)
        }
    }
}
