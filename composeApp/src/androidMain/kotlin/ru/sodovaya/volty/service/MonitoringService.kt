package ru.sodovaya.volty.service

import android.app.Service
import android.app.Notification
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import ru.sodovaya.volty.data.prefs.AppPrefs
import ru.sodovaya.volty.domain.alert.AlarmDriver
import ru.sodovaya.volty.domain.model.cellCountOrNull
import ru.sodovaya.volty.domain.repository.BmsRepository
import ru.sodovaya.volty.domain.repository.VehicleRepository
import ru.sodovaya.volty.notification.AudibleAlarmHolder
import ru.sodovaya.volty.notification.LiveSummary
import ru.sodovaya.volty.notification.NotificationChannels
import ru.sodovaya.volty.notification.Notifier
import ru.sodovaya.volty.notification.liveSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration.Companion.minutes

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class MonitoringService : Service() {

    companion object {
        const val ACTION_DISCONNECT = "ru.sodovaya.volty.ACTION_DISCONNECT"

        /**
         * "Заглушить" on the live notification: stop the sounding alarm and
         * **keep riding** (F §14).
         *
         * Deliberately separate from [ACTION_DISCONNECT], which is the only
         * escape a rider had before it and which ends the BLE session. See
         * [ru.sodovaya.volty.domain.alert.AlarmSilencer] for what the silence
         * means over time and what it costs.
         */
        const val ACTION_SILENCE = "ru.sodovaya.volty.ACTION_SILENCE"
        private const val FOREGROUND_ID = 1001
    }

    private val bmsRepository: BmsRepository by inject()
    private val serviceController: ServiceController by inject()
    private val historyLocation: ru.sodovaya.volty.data.history.AndroidHistoryLocationForegroundController by inject()
    private var historyLocationForeground = false
    private val vehicleRepository: VehicleRepository by inject()
    private val notifier: Notifier by inject()
    private val appPrefs: AppPrefs by inject()
    private val alarms: AudibleAlarmHolder by inject()
    private val calibrationMute: ru.sodovaya.volty.domain.alert.CalibrationMute by inject()
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    /**
     * The live driver, kept so [silenceReceiver] can reach it.
     *
     * Not an `AudibleAlarm` and not resolved from Koin: the alarm binding is the
     * holder's, and an instance captured here would be dead from the first
     * service restart ([AudibleAlarmHolder]). Null until the driver is built, and
     * on the early-return path below it never is — a silence press then finds
     * nothing to silence, which is the truth.
     *
     * Written in `onCreate` and read in `onReceive`, both on the main thread.
     */
    private var alarmDriver: AlarmDriver? = null
    private var autoVolumeController: AutoVolumeController? = null

    private val disconnectReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            scope.launch {
                // Repository releases BLE demand. Recording owns its own release;
                // an independent stopSelf here could terminate its shared service.
                bmsRepository.disconnect()
            }
        }
    }

    /**
     * "Заглушить" (F §14): silence the alarm, **leave the session alone**.
     *
     * The only escape from a stuck alarm used to be `Disconnect`, which ends the
     * ride's telemetry. This one goes to [AlarmDriver.silence], which hands the
     * request to the driver's single collector rather than touching the speaker
     * from here.
     */
    private val silenceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            alarmDriver?.silence()
        }
    }

    override fun onCreate() {
        super.onCreate()
        NotificationChannels.ensureCreated(this)
        registerNotificationAction(disconnectReceiver, ACTION_DISCONNECT)
        registerNotificationAction(silenceReceiver, ACTION_SILENCE)

        val seed = seedNotification()
        // Explicit type keeps telemetry independent of optional location permission.
        // Declaring another optional type later must not activate it on every BLE start.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            startForeground(FOREGROUND_ID, seed, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        else startForeground(FOREGROUND_ID, seed)

        // START_STICKY can resurrect the service in a FRESH process (after the
        // system killed us). There the repo singleton has no session, no target
        // and nothing will reconnect on its own — without this check the user
        // is left with a frozen "Starting…" notification forever.
        // Retraction: BLE state alone was sufficient before recording had its own
        // service lifetime. A recording may still own GPS while BLE is absent.
        // A stale BLE demand alone must still not keep an orphan service alive.
        if (!serviceController.shouldKeepService(bmsRepository.connectionState.value)) {
            stopSelf()
            return
        }

        historyLocation.created(this,
            promote = { promoteHistoryLocation() },
            demote = { demoteHistoryLocation() },
            isLocationForeground = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                    foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION != 0
                else historyLocationForeground
            },
        )
        scope.launch(Dispatchers.Main) {
            historyLocation.retentionChanges.collectLatest {
                reconcileHistoryLocation()
                // No history request means no timer or location-permission polling.
                while (isActive && historyLocation.watchesPermissions) {
                    delay(1_000)
                    historyLocation.refreshPermissions(this@MonitoringService)
                    reconcileHistoryLocation()
                }
            }
        }

        // The audible alarm (F §5). It lives here and nowhere else because this
        // service is the only thing that keeps the BLE link alive with the screen
        // off and the phone in a pocket, which is the entire premise of the
        // feature — an alarm that sounds only while the dashboard is on screen
        // warns a rider of nothing.
        //
        // Note what it does NOT share with the live notification below: the
        // notification is sample(2.seconds)-throttled, and the alarm is not. A
        // duty spike is a fraction of a second of warning, and spending two of
        // them waiting for a throttle window would be spending most of it. The
        // driver reads `activeMotion` directly, on every sample.
        val driver = AlarmDriver(
            repository = bmsRepository,
            modalities = appPrefs.alarmModalities,
            alarm = alarms.openOutput(),
            calibrationMuted = { calibrationMute.isActive() }
        ).also { it.start(scope) }
        alarmDriver = driver

        autoVolumeController = AutoVolumeController(
            repository = bmsRepository,
            vehicleRepository = vehicleRepository,
            audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager,
            scope = scope
        ).also { it.start() }

        scope.launch {
            combine(bmsRepository.activeVehicle, bmsRepository.connectionState) { vehicle, connection ->
                vehicle.takeIf { connection is ru.sodovaya.volty.domain.model.ConnectionState.Connected }
            }.distinctUntilChanged().flatMapLatest { vehicle ->
                if (vehicle == null) flowOf(null)
                else {
                    // Follow the same long and short power windows as the dashboard.
                    val nominalV = vehicle.cellCountOrNull?.takeIf { it > 0 }
                        ?.let { it * vehicle.chemistry.nominalCellV }
                    // Averages scan the ring buffer. Pay for them only on a repaint while charging.
                    bmsRepository.activeVehicleData.sample(2.seconds).map { vehicleData ->
                        val data = vehicleData.aggregate
                        val charging = data.isConnected && data.hasPower && data.power > 0.05f && !vehicleData.isPartial
                        val average = if (charging) bmsRepository.movingAverage(vehicle.averagingWindowMin.minutes).first() else null
                        val recent = if (charging) bmsRepository.movingAverage(30.seconds).first() else null
                        val voltage = nominalV ?: data.voltage.takeIf { data.isConnected && it > 0f } ?: 0f
                        liveSummary(vehicle.name, data, average?.avgPowerW, recent?.avgPowerW,
                            voltage, false, isPartial = vehicleData.isPartial).copy(connected = true)
                    }
                }
            }
                // Combined AFTER the throttle, deliberately. A silence is a press,
                // not telemetry: folding it in before `sample` would hold the
                // rider's own action back for up to two seconds, and on the frozen
                // link this button exists for the next battery sample is the only
                // thing that would ever release it. After the throttle it repaints
                // the notification on the press, against the last ride figures.
                .combine(driver.isSilenced) { summary, silenced -> summary?.copy(alarmSilenced = silenced) }
                .collect { summary ->
                    notifier.showLive(summary ?: LiveSummary("", null, null, null, connected = false))
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ru.sodovaya.volty.data.history.AndroidHistoryLocationForegroundController.START) {
            historyLocation.start(this,
                intent.getStringExtra(ru.sodovaya.volty.data.history.AndroidHistoryLocationForegroundController.TICKET))
        }
        return START_STICKY
    }

    private fun reconcileHistoryLocation() {
        historyLocation.reconcile(this)
        // Preserve the legacy active-connection guard too. An initial empty history
        // snapshot must not stop a service whose BLE startup is already in progress.
        if (!serviceController.shouldKeepService(bmsRepository.connectionState.value))
            serviceController.reconcileLocationRetention()
    }

    private fun seedNotification(): Notification = NotificationCompat.Builder(this, NotificationChannels.LIVE)
        .setSmallIcon(android.R.drawable.ic_dialog_info)
        .setContentTitle("Volty")
        .setContentText(getString(ru.sodovaya.volty.R.string.live_starting))
        .setOngoing(true)
        .build()

    private fun currentForegroundNotification(): Notification =
        getSystemService(NotificationManager::class.java).activeNotifications
            .firstOrNull { it.id == FOREGROUND_ID && it.tag == null }?.notification ?: seedNotification()

    private fun promoteHistoryLocation() {
        val notification = currentForegroundNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            startForeground(FOREGROUND_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        else startForeground(FOREGROUND_ID, notification)
        historyLocationForeground = true
    }

    private fun demoteHistoryLocation() {
        val notification = currentForegroundNotification()
        // Explicitly remove the optional type only after original provider cleanup ACK.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            startForeground(FOREGROUND_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        else startForeground(FOREGROUND_ID, notification)
        historyLocationForeground = false
    }

    /**
     * **The alarm must not outlive the service, whatever state it was in.**
     *
     * Two paths reach here and they are deliberately different:
     *
     *  - **the link dropped mid-alarm.** This method does not run at all. The
     *    service stays up, `activeMotion` emits its disconnected placeholder (or
     *    `connectionState` goes Disconnected/Failed), and [AlarmDriver] silences
     *    within a sample while staying armed — the first fresh reading re-arms
     *    instantly, because attack is immediate and only release is damped. A
     *    reconnect after a pothole must not need a service restart to warn again;
     *  - **the rider hit "disconnect" (or the system stopped us).** The ride is
     *    over, so the alarm is torn down for good: the collector is cancelled
     *    first, so nothing can hand a fresh state to an alarm that is going away,
     *    and `release()` then joins the tone thread (bounded at 500 ms) so this
     *    method returns with the speaker provably quiet rather than probably
     *    quiet. Cancelling alone would not do it — it stops the collector, not the
     *    tone thread, and a level-3 burst loop would carry on in a dead service's
     *    process. A sample already in flight is harmless: `AudibleAlarm` latches
     *    `released` under its own lock and ignores everything afterwards.
     *
     * The holder, not the alarm, is the Koin single — see [AudibleAlarmHolder] for
     * why releasing a process-scoped instance here would silently kill the alarm
     * from the rider's second ride onwards.
     */
    override fun onDestroy() {
        historyLocationForeground = false
        historyLocation.destroyed(this)
        scope.cancel()
        autoVolumeController?.stop()
        autoVolumeController = null
        alarmDriver = null
        try { unregisterReceiver(disconnectReceiver) } catch (_: Exception) {}
        try { unregisterReceiver(silenceReceiver) } catch (_: Exception) {}
        alarms.release()
        notifier.cancelLive()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * One notification action's receiver, registered app-internal — **on every
     * API this app runs on**.
     *
     * A dynamically registered receiver is **exported by default** below API 33,
     * and `minSdk` is 26. The hand-rolled version this replaces passed
     * `RECEIVER_NOT_EXPORTED` only from API 33 and registered bare below it, so
     * on API 26–32 any installed app could
     * `sendBroadcast(Intent(ACTION_SILENCE).setPackage("ru.sodovaya.volty"))` and
     * mute a rider's safety alarm, or send [ACTION_DISCONNECT] and cut their
     * telemetry, holding no permission at all.
     *
     * `ContextCompat` closes it back to 26: from 33 it passes the platform flag,
     * and on 26–32 it registers the receiver behind androidx.core's
     * `${applicationId}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` — a
     * `signature`-level permission declared and held by this app alone, so a
     * broadcast from any other package is dropped by the system.
     *
     * **This protection is androidx.core version-dependent and fails silently.**
     * Only core **1.18.0 and above** applies that permission below API 33; 1.16.0
     * passes the flag straight to a platform that ignores it. This build resolves
     * 1.18.0 transitively, not by an explicit pin — so a future dependency change
     * that drags core below 1.18.0 reopens the hole on API 26–32 with no compile
     * error and no failing test. If you touch dependency versions, re-check this.
     */
    private fun registerNotificationAction(receiver: BroadcastReceiver, action: String) {
        ContextCompat.registerReceiver(
            this,
            receiver,
            IntentFilter(action),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }
}
