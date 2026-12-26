package ru.sodovaya.volty.notification

import ru.sodovaya.volty.domain.model.BmsData
import ru.sodovaya.volty.domain.stats.BmsReadings
import ru.sodovaya.volty.domain.usecase.AlertMessage
import ru.sodovaya.volty.domain.usecase.AlertSeverity
import ru.sodovaya.volty.presentation.dashboard.BatteryEta
import ru.sodovaya.volty.presentation.dashboard.dashboardEta
import ru.sodovaya.volty.util.formatFixed
import ru.sodovaya.volty.util.formatSigned

data class LiveSummary(
    val vehicleName: String,
    val socPercent: Int?,
    val voltageV: Float?,
    val currentA: Float?,
    val connected: Boolean = true,
    val charging: Boolean = false,
    val etaMinutes: Int? = null,
    val alarmSilenced: Boolean = false
)

/** Use the dashboard's estimator and charging direction, with evidence for each reading. */
internal fun liveSummary(
    vehicleName: String,
    data: BmsData,
    avgPowerW: Float?,
    recentAvgPowerW: Float?,
    nominalV: Float,
    alarmSilenced: Boolean,
    isPartial: Boolean = false
): LiveSummary {
    val power = BmsReadings.power(data)?.takeIf { data.isConnected && it.isFinite() }
    val charging = !isPartial && power != null && power > 0.05f && when {
        recentAvgPowerW != null && recentAvgPowerW.isFinite() && recentAvgPowerW > 1f -> true
        recentAvgPowerW != null && recentAvgPowerW.isFinite() && recentAvgPowerW < -1f -> false
        else -> true
    }
    // A negative long-window average cannot support a charging estimate, even if charging just began.
    val eta = if (charging && avgPowerW != null && avgPowerW.isFinite() && avgPowerW > 0f && data.socKnown) {
        dashboardEta(data, true, avgPowerW, nominalV) as? BatteryEta.Available
    } else null
    return LiveSummary(
        vehicleName = vehicleName,
        socPercent = data.soc.takeIf { !isPartial && data.isConnected && data.socKnown && it.isFinite() && it in 0f..100f }?.toInt(),
        voltageV = data.voltage.takeIf { !isPartial && data.isConnected && it.isFinite() && it > 0f },
        currentA = BmsReadings.current(data)?.takeIf { !isPartial && data.isConnected && it.isFinite() }
            ?.let { if (it == 0f) 0f else -it },
        connected = data.isConnected,
        charging = charging,
        etaMinutes = eta?.minutes,
        alarmSilenced = alarmSilenced
    )
}

/** Common formatting stays testable. Android supplies localized action and status text. */
object LiveNotificationText {
    const val SILENCE = "Silence"
    const val SILENCED = "Silenced"
    const val DISCONNECT = "Disconnect"
    const val SILENCED_NOTE = "alarm silenced"

    fun silenceAction(silenced: Boolean, silence: String = SILENCE, silencedText: String = SILENCED): String =
        if (silenced) silencedText else silence

    fun content(
        summary: LiveSummary,
        etaText: String? = null,
        silencedNote: String = SILENCED_NOTE,
        disconnectedText: String = "Disconnected"
    ): String = if (!summary.connected) {
        listOfNotNull(disconnectedText, silencedNote.takeIf { summary.alarmSilenced }).joinToString(" · ")
    } else listOfNotNull(
        summary.socPercent?.let { "$it%" } ?: "—",
        summary.voltageV?.let { formatFixed(it, 1) + " V" } ?: "—",
        summary.currentA?.let { formatSigned(it, 1) + " A" } ?: "—",
        etaText,
        silencedNote.takeIf { summary.alarmSilenced }
    ).joinToString(" · ")
}

interface Notifier {
    fun showLive(summary: LiveSummary)
    fun cancelLive()
    fun showAlert(message: AlertMessage, severity: AlertSeverity, alertId: Int)
}
