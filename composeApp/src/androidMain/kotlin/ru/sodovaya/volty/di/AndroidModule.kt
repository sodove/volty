package ru.sodovaya.volty.di

import android.content.Context
import android.os.Build
import android.os.SystemClock
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.websocket.WebSockets
import ru.sodovaya.volty.BuildConfig
import ru.sodovaya.volty.data.db.AndroidDatabaseOpener
import ru.sodovaya.volty.data.db.DatabaseOpenGate
import ru.sodovaya.volty.data.db.SqlDriverFactory
import ru.sodovaya.volty.data.prefs.DataStoreFactory
import ru.sodovaya.volty.data.ble.AndroidBleAdapterStateProvider
import ru.sodovaya.volty.data.ble.BleAdapterStateProvider
import ru.sodovaya.volty.data.location.AndroidRideLocationRepository
import ru.sodovaya.volty.data.navigation.AndroidHybridNavigationRepository
import ru.sodovaya.volty.data.navigation.OsmNavigationRepository
import ru.sodovaya.volty.data.navigation.offline.AndroidOfflineRoutingPackageManager
import ru.sodovaya.volty.data.navigation.offline.AndroidOfflineNavigationConfig
import ru.sodovaya.volty.data.navigation.offline.AndroidOfflineNetworkStatus
import ru.sodovaya.volty.data.navigation.offline.AndroidOfflineRegionPackageRepository
import ru.sodovaya.volty.data.navigation.offline.AndroidOfflineRegionPackageStore
import ru.sodovaya.volty.data.navigation.offline.AndroidOfflineValhallaRuntime
import ru.sodovaya.volty.data.navigation.offline.AndroidOfflineMapPackManager
import ru.sodovaya.volty.data.navigation.offline.AndroidOfflineMapPackStore
import ru.sodovaya.volty.domain.navigation.offline.OfflineMapPackManager
import ru.sodovaya.volty.domain.navigation.region.OfflineDownloadPreferences
import ru.sodovaya.volty.domain.navigation.region.OfflineFirstNavigationRepository
import ru.sodovaya.volty.domain.navigation.region.OfflineNetworkStatus
import ru.sodovaya.volty.domain.navigation.region.OfflineRegionManifestVerifier
import ru.sodovaya.volty.domain.navigation.region.OfflineRegionCatalogVerifier
import ru.sodovaya.volty.domain.navigation.region.OfflineRegionPackageRepository
import ru.sodovaya.volty.domain.navigation.region.OfflineRegionRuntime
import ru.sodovaya.volty.domain.navigation.region.OfflineRegionPreparationCoordinator
import ru.sodovaya.volty.domain.navigation.region.DefaultOfflineRegionPreparationCoordinator
import ru.sodovaya.volty.domain.navigation.region.OfflineStorageMeter
import ru.sodovaya.volty.data.navigation.offline.AndroidOfflineStorageMeter
import ru.sodovaya.volty.data.prefs.AppPrefs
import ru.sodovaya.volty.data.social.AndroidSocialCredentialStore
import ru.sodovaya.volty.data.social.AndroidLiveKitVoiceRoomEngine
import ru.sodovaya.volty.data.social.AndroidLocationProvider
import ru.sodovaya.volty.data.social.HttpSocialTransport
import ru.sodovaya.volty.data.social.SocialCredentialStore
import ru.sodovaya.volty.data.nearby.AndroidInvitationDraftStore
import ru.sodovaya.volty.data.radio.AndroidRadioKeyStore
import ru.sodovaya.volty.data.nearby.AndroidInvitationSecretGenerator
import ru.sodovaya.volty.di.nearby.NearbyCommunityAccountFactory
import ru.sodovaya.volty.di.nearby.VoiceRosterAccountFactory
import ru.sodovaya.volty.di.nearby.DirectCallRosterAccountFactory
import ru.sodovaya.volty.data.voice.VoiceConversationCallRosterFactory
import ru.sodovaya.volty.data.voice.VoiceAccountCoordinator
import ru.sodovaya.volty.data.voice.VoiceConversationStartup
import ru.sodovaya.volty.data.voice.AndroidVoiceAudioFactory
import ru.sodovaya.volty.data.voice.VoiceForegroundGate
import ru.sodovaya.volty.data.voice.AndroidVoiceForegroundController
import ru.sodovaya.volty.data.voice.IncomingCallActionRegistry
import ru.sodovaya.volty.data.voice.AndroidIncomingCallAccountFactory
import ru.sodovaya.volty.data.voice.IncomingCallAccountCoordinator
import ru.sodovaya.volty.presentation.root.nearby.NearbySharingSwitchGuard
import ru.sodovaya.volty.presentation.root.nearby.NearbyVoiceController
import ru.sodovaya.volty.presentation.root.nearby.NearbySharingController
import ru.sodovaya.volty.diagnostics.LogExporter
import ru.sodovaya.volty.notification.AlarmPreview
import ru.sodovaya.volty.notification.AndroidNotifier
import ru.sodovaya.volty.domain.model.isGuest
import ru.sodovaya.volty.domain.model.isDemo
import ru.sodovaya.volty.notification.AudibleAlarmHolder
import ru.sodovaya.volty.notification.HolderAlarmPreview
import ru.sodovaya.volty.notification.Notifier
import ru.sodovaya.volty.permissions.PermissionsChecker
import ru.sodovaya.volty.service.ServiceController
import ru.sodovaya.volty.domain.social.LocationProvider
import ru.sodovaya.volty.domain.social.SocialTransport
import ru.sodovaya.volty.domain.social.VoiceRoomEngine
import ru.sodovaya.volty.domain.location.RideLocationRepository
import ru.sodovaya.volty.domain.navigation.NavigationRepository
import org.koin.android.ext.koin.androidContext
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.koin.dsl.onClose
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.maplibre.android.offline.OfflineManager

val androidModule = module {
    single { AndroidDatabaseOpener(androidContext()) }
    // Its own thread, not Dispatchers.IO: queries parked on the shared pool before Ready must never starve the retry.
    single {
        DatabaseOpenGate(
            get<AndroidDatabaseOpener>(),
            java.util.concurrent.Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "volty-db-gate") }.asCoroutineDispatcher(),
            log = { message, failure -> if (failure != null) android.util.Log.e("VoltyDb", message, failure) else android.util.Log.i("VoltyDb", message) },
            recovery = get<AndroidDatabaseOpener>(),
        )
    }
    single { SqlDriverFactory(get(), get()) }
    // Compact-history Task 11: started by VoltyApplication once the gate is Ready; runs on IO, a ride per transaction.
    single {
        val scope = this
        ru.sodovaya.volty.data.history.HistoryStorageMaintenance(
            provider = get<ru.sodovaya.volty.data.db.VoltyDatabaseProvider>(),
            freeBytes = get<AndroidDatabaseOpener>()::freeBytes,
            isRecording = {
                ru.sodovaya.volty.diagnostics.historyRecordingInProgress(
                    scope.get<ru.sodovaya.volty.domain.history.HistoryRecordingRepository>().states.first())
            },
            dispatcher = Dispatchers.IO,
            // Once per schema version (Task 11 fix round 1): only a COMPLETED pass marks it.
            compactionDone = {
                scope.get<ru.sodovaya.volty.data.prefs.AppPrefs>().historyCompactionDoneFor() >=
                    ru.sodovaya.volty.data.db.VoltyDatabase.Schema.version.toInt()
            },
            markCompactionDone = {
                scope.get<ru.sodovaya.volty.data.prefs.AppPrefs>()
                    .markHistoryCompactionDone(ru.sodovaya.volty.data.db.VoltyDatabase.Schema.version.toInt())
            },
        ) { message, failure ->
            if (failure != null) android.util.Log.w("VoltyHistory", message, failure) else android.util.Log.i("VoltyHistory", message)
        }
    }
    // Inert until native connection startup awaits prepare(); one clock for BLE/GPS/detail.
    single {
        val store = get<ru.sodovaya.volty.data.history.SqlDelightHistoryStore>()
        ru.sodovaya.volty.data.history.HistoryRecordingClock(
            prepareGeneration = store::prepareRecordingClock,
            epochMillis = System::currentTimeMillis,
            elapsedRealtimeMillis = SystemClock::elapsedRealtime,
        )
    }
    single { DataStoreFactory(androidContext()) }
    single {
        val context = androidContext()
        ru.sodovaya.volty.data.history.HistoryDerivedFiles(
            ru.sodovaya.volty.data.history.HistoryPreviewFileCache(java.io.File(context.cacheDir, "history-preview-images-v1")),
            java.io.File(context.cacheDir, "history-exports-v1"), get())
    }
    single<ru.sodovaya.volty.domain.history.HistoryExportRepository> {
        val files = get<ru.sodovaya.volty.data.history.HistoryDerivedFiles>()
        ru.sodovaya.volty.data.history.FileHistoryExportRepository(files.exportDirectory,
            // The production Kable factory seals native ingress before every
            // connection; it never starts or falls back to the legacy recorder.
            ru.sodovaya.volty.data.history.SqlDelightHistoryExportSource(get(), Dispatchers.IO, isLegacyActive = { false }),
            gate = files.gate, reconcile = files::reconcileLocked)
    }
    single<ru.sodovaya.volty.presentation.history.HistoryPreviewImageLoader> {
        ru.sodovaya.volty.data.history.MapLibreHistoryPreviewLoader(androidContext(), get(), get())
    }
    single<ru.sodovaya.volty.domain.history.HistoryRideDeletionRepository> {
        val media = get<ru.sodovaya.volty.domain.history.HistoryMediaRepository>()
        val previews = get<ru.sodovaya.volty.presentation.history.HistoryPreviewImageLoader>()
        // Legacy storage is read-only after native recorder cutover.
        ru.sodovaya.volty.data.history.SqlDelightHistoryRideDeletion(get(), isLegacyActive = { false }, cleanup = {
            val result = media.cleanupRetired()
            result.copy(pendingCleanup = result.pendingCleanup + if (previews.reconcileDeletedRides()) 0 else 1)
        })
    }
    single { ru.sodovaya.volty.data.history.HistoryMediaJournal(get()) }
    single<ru.sodovaya.volty.domain.history.HistoryMediaRepository> {
        val context = androidContext()
        ru.sodovaya.volty.data.history.HistoryMediaImport(get(),
            ru.sodovaya.volty.data.history.HistoryMediaFiles(java.io.File(context.filesDir, "history-media-v1")),
            openSource = { uri -> context.contentResolver.openInputStream(android.net.Uri.parse(uri))
                ?: throw ru.sodovaya.volty.domain.history.HistoryMediaException(ru.sodovaya.volty.domain.history.HistoryMediaFailure.ACCESS_DENIED) },
            inspect = { file, hint -> ru.sodovaya.volty.data.history.inspectAndroidHistoryMedia(file, hint) },
            toReadableUri = { file -> androidx.core.content.FileProvider.getUriForFile(context,
                "${context.packageName}.fileprovider", file).toString() })
    }
    single<BleAdapterStateProvider> { AndroidBleAdapterStateProvider(androidContext()) }
    single<RideLocationRepository> { AndroidRideLocationRepository(androidContext()) }
    // Independent from Nearby's coordinator/authority. Registrations are inert until requested.
    single(named(HISTORY_LOCATION_DEMAND)) {
        ru.sodovaya.volty.data.location.LocationDemandCoordinator(get(),
            ru.sodovaya.volty.domain.location.LocationConsumer.HISTORY_RECORDING)
    }
    single {
        val context = androidContext()
        ru.sodovaya.volty.data.history.HistoryLocationForegroundAuthority(
            permission = { ru.sodovaya.volty.data.history.historyLocationPermission(context) },
            nextId = { java.util.UUID.randomUUID().toString() },
        )
    }
    single {
        ru.sodovaya.volty.data.history.AndroidHistoryLocationForegroundController(androidContext(), get(),
            get(named(HISTORY_LOCATION_DEMAND)))
    }
    // Inert assembly binding: no prepare(), writer, GPS or service launch at resolution.
    // Repository activation must await prepare before sealing its recorder choice.
    single {
        val store = get<ru.sodovaya.volty.data.history.SqlDelightHistoryStore>()
        val foreground = get<ru.sodovaya.volty.data.history.HistoryLocationForegroundAuthority>()
        val native = get<ru.sodovaya.volty.data.history.AndroidHistoryLocationForegroundController>()
        val demand = get<ru.sodovaya.volty.data.location.LocationDemandCoordinator>(named(HISTORY_LOCATION_DEMAND))
        val service = get<ServiceController>()
        ru.sodovaya.volty.data.history.HistoryRecordingRuntime(
            clock = get(), dispatcher = Dispatchers.IO,
            createWriter = { ru.sodovaya.volty.data.history.BufferedHistoryWriter(store, Dispatchers.IO, projectRecording = true) },
            locations = get<RideLocationRepository>().state, foreground = foreground,
            setServiceEnabled = service::setRecordingEnabled,
            createLocationSession = { scope, recording ->
                ru.sodovaya.volty.data.history.HistoryLocationCapture(scope, Dispatchers.Main,
                    recording, foreground, demand, native::launch)
            },
            newId = { java.util.UUID.randomUUID().toString() },
            retryOpportunities = native.resumeOpportunities.map { Unit },
            awaitDatabase = get<DatabaseOpenGate>()::awaitReady,
        )
    }
    single<SocialCredentialStore> { AndroidSocialCredentialStore(androidContext()) }
    single<ru.sodovaya.volty.domain.history.HistoryRecordingRepository> {
        ru.sodovaya.volty.data.history.RuntimeHistoryRecordingRepository(get())
    }
    single(named(NEARBY_HTTP_CLIENT)) {
        HttpClient(OkHttp) {
            install(HttpTimeout) {
                connectTimeoutMillis = 10_000L
                requestTimeoutMillis = 10_000L
                socketTimeoutMillis = 10_000L
            }
        }
    } onClose { it?.close() }
    single {
        val context = androidContext()
        NearbyCommunityAccountFactory(
            client = get(named(NEARBY_HTTP_CLIENT)),
            baseUrl = NEARBY_API_BASE_URL,
            storeForActor = { actor -> AndroidInvitationDraftStore(context, actor) },
            generator = AndroidInvitationSecretGenerator(),
            radioKeyStore = AndroidRadioKeyStore(context),
            communityCacheStorage = ru.sodovaya.volty.data.nearby.AndroidCommunityCacheStorage(context),
        )
    }
    single {
        VoiceRosterAccountFactory(
            client = get(named(NEARBY_HTTP_CLIENT)),
            baseUrl = NEARBY_API_BASE_URL,
            queuedDispatcher = Dispatchers.Main,
            monotonicMillis = SystemClock::elapsedRealtime,
            // Cold per-subscription source. Cancellation belongs to the roster owner.
            pulses = flow { while (true) { delay(1_000L); emit(Unit) } },
            identities = get(),
        )
    }
    single {
        val gate = get<VoiceForegroundGate>()
        VoiceAccountCoordinator(
            client = get(named(NEARBY_HTTP_CLIENT)),
            baseUrl = NEARBY_API_BASE_URL,
            queuedDispatcher = Dispatchers.Main,
            // Each runtime receives its own cadence; ticks must not be divided among owners.
            pulses = flow { while (true) { delay(1_000L); emit(Unit) } },
            monotonicMillis = SystemClock::elapsedRealtime,
            nativeEnvironment = { gate.allows(it) },
        )
    }
    single<VoiceConversationCallRosterFactory> {
        DirectCallRosterAccountFactory(
            client = get(named(NEARBY_HTTP_CLIENT)),
            baseUrl = NEARBY_API_BASE_URL,
            queuedDispatcher = Dispatchers.Main,
            monotonicMillis = SystemClock::elapsedRealtime,
            pulses = flow { while (true) { delay(1_000L); emit(Unit) } },
        )
    }
    single {
        val application = androidContext()
        VoiceForegroundGate(
            permission = { androidx.core.content.ContextCompat.checkSelfPermission(application,
                android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED },
            nextId = { java.util.UUID.randomUUID().toString() },
        )
    }
    // Use the same Android OkHttp stack as navigation for the social REST/WS
    // boundary. On the field emulator the platform-default Ktor engine failed
    // before an HTTP request reached the production reverse proxy, which the
    // transport reduced to a generic network error.
    single<SocialTransport> {
        HttpSocialTransport(
            HttpClient(OkHttp) {
                install(WebSockets)
                install(HttpTimeout) {
                    connectTimeoutMillis = 10_000L
                    requestTimeoutMillis = 15_000L
                    socketTimeoutMillis = 15_000L
                }
            },
        )
    }
    single<LocationProvider> { AndroidLocationProvider(get()) }
    single { ru.sodovaya.volty.domain.voice.VoiceIdentityDirectory() }
    single { AndroidVoiceAudioFactory(androidContext(), get<AppPrefs>().voiceListenSettings, get<AppPrefs>().micProcessingSettings, get()) }
    single { AndroidVoiceForegroundController(androidContext(), get()) }
    single<ru.sodovaya.volty.data.voice.VoiceConversationChannelAudienceFactory> {
        ru.sodovaya.volty.di.nearby.ChannelSharingAudienceAccountFactory(
            get(named(NEARBY_HTTP_CLIENT)), NEARBY_API_BASE_URL, Dispatchers.Main, SystemClock::elapsedRealtime,
        )
    }
    single {
        val coordinator=get<VoiceAccountCoordinator>()
        val audio=get<AndroidVoiceAudioFactory>()
        VoiceConversationStartup(Dispatchers.Main,get<AndroidVoiceForegroundController>(),
            get<VoiceConversationCallRosterFactory>(),get<ru.sodovaya.volty.data.voice.VoiceConversationChannelAudienceFactory>(),
            get<ru.sodovaya.volty.data.voice.VoiceConversationChannelRosterFactory>()) {account ->
            coordinator.acquireBound(account,audio.createPrepared()).voice
        }
    }
    single<ru.sodovaya.volty.data.voice.VoiceConversationChannelRosterFactory> {
        val factory=get<VoiceRosterAccountFactory>()
        ru.sodovaya.volty.data.voice.VoiceConversationChannelRosterFactory {account,tag -> factory.create(account,tag)}
    }
    single {
        val application=androidContext()
        ru.sodovaya.volty.data.voice.ChannelLocationForegroundAuthority(
            permission={ru.sodovaya.volty.data.voice.channelLocationPermission(application)},
            nextId={java.util.UUID.randomUUID().toString()})
    }
    single {ru.sodovaya.volty.data.voice.AndroidChannelLocationForegroundController(androidContext(),get())}
    single {ru.sodovaya.volty.data.voice.NearbyLocationDemandCoordinator(get())}
    single {
        val coordinator=get<VoiceAccountCoordinator>()
        val audio=get<AndroidVoiceAudioFactory>()
        val telemetry=lazy {get<ru.sodovaya.volty.domain.social.SocialTelemetrySource>()}
        ru.sodovaya.volty.data.voice.ChannelSharingStartup(get(named(NEARBY_HTTP_CLIENT)),NEARBY_API_BASE_URL,
            Dispatchers.Main,get(),get(),get<ru.sodovaya.volty.data.voice.AndroidChannelLocationForegroundController>(),
            SystemClock::elapsedRealtime,System::currentTimeMillis,
            {telemetry.value.latest.value ?: ru.sodovaya.volty.domain.social.EarnedTelemetry()},
            get<ru.sodovaya.volty.data.voice.ChannelSharingRevokeJournal>(),{java.util.UUID.randomUUID().toString()}) {account ->
            coordinator.acquireBound(account,audio.createPrepared())
        }
    }
    single { IncomingCallActionRegistry(Dispatchers.Main) {java.util.UUID.randomUUID().toString()} }
    // Process owners. Screens/Activity borrow these and dispose only their launch boundaries.
    single { NearbySharingSwitchGuard(get(),get(),Dispatchers.Main) }
    single {
        val prefs=get<AppPrefs>()
        NearbyVoiceController(get(),get(),Dispatchers.Main,{java.util.UUID.randomUUID().toString()},
            prefs::readVoiceAudioPreferences,get<NearbySharingSwitchGuard>(),
            // Lazy lookup: the radio's RadioServerVoice reads this controller back, so no eager cycle.
            // Starting server voice ends the radio AND quiets auto-join, or the next poll would join the
            // radio again and disconnect this very call (I1).
            onConversationStarting = {
                get<ru.sodovaya.volty.data.radio.RadioRuntime>().suppressAutoJoin()
                get<ru.sodovaya.volty.domain.radio.RadioController>().onServerVoiceStarted()
            })
    }
    // Offline Wi-Fi radio. The controller and everything that touches it live on one single-threaded
    // scope (main, immediate); the audio thread and sockets are confined inside RadioRuntime.
    single<ru.sodovaya.volty.domain.radio.RadioKeyStore> { AndroidRadioKeyStore(androidContext()) }
    single {
        val repository = get<ru.sodovaya.volty.data.social.DefaultSocialRepository>()
        ru.sodovaya.volty.data.radio.RecordingRadioLink(
            ru.sodovaya.volty.data.radio.AndroidRadioLink(
                androidContext(), get(),
                actor = { (repository.session.value as? ru.sodovaya.volty.domain.social.SocialSession.Authenticated)?.userId?.value },
            ),
        )
    }
    single<ru.sodovaya.volty.domain.radio.RadioLink> { get<ru.sodovaya.volty.data.radio.RecordingRadioLink>() }
    single<ru.sodovaya.volty.domain.radio.RadioServerVoice> {
        val voice = lazy { get<NearbyVoiceController>() }
        object : ru.sodovaya.volty.domain.radio.RadioServerVoice {
            override fun isActive(): Boolean = voice.value.state.value.operation != null
            override fun disconnect() {
                val operation = voice.value.state.value.operation ?: return
                voice.value.disconnect(operation)
            }
        }
    }
    single(named(RADIO_SCOPE)) { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    single {
        ru.sodovaya.volty.domain.radio.RadioController(
            get(), get(), get(), System::currentTimeMillis, get(named(RADIO_SCOPE)),
        )
    }
    single {
        val repository = get<ru.sodovaya.volty.data.social.DefaultSocialRepository>()
        ru.sodovaya.volty.data.radio.RadioRuntime(
            androidContext(), get(), get(), get(),
            identity = {
                (repository.session.value as? ru.sodovaya.volty.domain.social.SocialSession.Authenticated)
                    ?.let { ru.sodovaya.volty.data.radio.RadioIdentity(it.userId.value, it.displayName) }
            },
            scope = get(named(RADIO_SCOPE)),
            autoJoin = { get<AppPrefs>().radioAutoJoin.value },
            appVisible = { get<ru.sodovaya.volty.data.radio.AppVisibility>().isVisible },
            serverVoiceActive = { get<ru.sodovaya.volty.domain.radio.RadioServerVoice>().isActive() },
            audioPreferences = get<AppPrefs>().voiceAudioPreferences
                .stateIn(get<CoroutineScope>(named(RADIO_SCOPE)), kotlinx.coroutines.flow.SharingStarted.Eagerly,
                    ru.sodovaya.volty.domain.voice.VoiceAudioPreferences())
                .let { state -> { state.value } },
            micProcessing = get<AppPrefs>().micProcessingSettings.let { flow -> { flow.value } },
        )
    }
    single { ru.sodovaya.volty.data.radio.AppVisibility() }
    single { ru.sodovaya.volty.data.radio.RadioDiagnosticExporter(androidContext()) }
    single<ru.sodovaya.volty.domain.radio.RadioPanelHost> {
        val repository = get<ru.sodovaya.volty.data.social.DefaultSocialRepository>()
        ru.sodovaya.volty.data.radio.AndroidRadioPanelHost(
            androidContext(), get(), get(), get(), get(),
            actor = { (repository.session.value as? ru.sodovaya.volty.domain.social.SocialSession.Authenticated)?.userId?.value },
            scope = get(named(RADIO_SCOPE)),
        )
    }
    single { NearbySharingController(get(),get(),get(),get(),Dispatchers.Main,{java.util.UUID.randomUUID().toString()}) }
    single<ru.sodovaya.volty.presentation.root.nearby.NearbyOperationIds> {
        ru.sodovaya.volty.presentation.root.nearby.NearbyOperationIds {java.util.UUID.randomUUID().toString()}
    }
    single {
        AndroidIncomingCallAccountFactory(androidContext(), get(), Dispatchers.Main,
            flow {while (true) {delay(1_000L); emit(Unit)}}, SystemClock::elapsedRealtime,
            {java.util.UUID.randomUUID().toString()}, get(named(NEARBY_HTTP_CLIENT)), SOCIAL_FRIENDS_API_BASE_URL)
    }
    single { IncomingCallAccountCoordinator(Dispatchers.Main, get(), get<AndroidIncomingCallAccountFactory>()) }
    single { ru.sodovaya.volty.presentation.root.nearby.NearbyIncomingCallAcceptance(get(),get(),get(),Dispatchers.Main) }
    single { ru.sodovaya.volty.presentation.root.nearby.NearbyIncomingCallUi(get(),get(),get(),Dispatchers.Main,
        {java.util.UUID.randomUUID().toString()}) }
    single {
        val coordinator=get<VoiceAccountCoordinator>()
        val audio=get<AndroidVoiceAudioFactory>()
        ru.sodovaya.volty.data.voice.IncomingCallDiscovery(get(),Dispatchers.Main,get()) {account ->
            coordinator.acquireBound(account,audio.createPrepared()).voice
        }
    }
    single<VoiceRoomEngine> { AndroidLiveKitVoiceRoomEngine(androidContext(), get()) }
    single<ru.sodovaya.volty.data.nearby.PushInstallationStore> {ru.sodovaya.volty.data.nearby.AndroidPushInstallationStore(androidContext())}
    single<ru.sodovaya.volty.data.nearby.PushInstallationIdentityGenerator> {ru.sodovaya.volty.data.nearby.AndroidPushInstallationIdentityGenerator()}
    single {ru.sodovaya.volty.data.nearby.PushInstallationLedger(get(), get())}
    single<ru.sodovaya.volty.data.nearby.PushTokenSource> {ru.sodovaya.volty.data.nearby.AndroidFcmTokenSource(androidContext())}
    single {ru.sodovaya.volty.data.nearby.AndroidPushEvents()}
    single {
        val repository = get<ru.sodovaya.volty.data.social.DefaultSocialRepository>()
        val coordinator = get<VoiceAccountCoordinator>()
        val audio = get<AndroidVoiceAudioFactory>()
        ru.sodovaya.volty.data.voice.IncomingCallHintDispatch(Dispatchers.Main, {repository.authenticatedAccount.value}, get()) {account ->
            coordinator.acquireBound(account, audio.createPrepared()).voice
        }
    }
    single {
        val repository = get<ru.sodovaya.volty.data.social.DefaultSocialRepository>()
        val hints = get<ru.sodovaya.volty.data.voice.IncomingCallHintDispatch>()
        ru.sodovaya.volty.data.nearby.IncomingCallPushGate({repository.authenticatedAccount.value}, get(),
            ru.sodovaya.volty.data.nearby.AndroidCallPushDiagnostics::record) {account, call, beforePublish ->
            hints.submit(account, call, beforePublish)?.await() == true
        }
    }
    single {
        val repository = get<ru.sodovaya.volty.data.social.DefaultSocialRepository>()
        val hints = get<ru.sodovaya.volty.data.voice.IncomingCallHintDispatch>()
        val coordinator = get<VoiceAccountCoordinator>(); val audio = get<AndroidVoiceAudioFactory>()
        val client = get<HttpClient>(named(NEARBY_HTTP_CLIENT))
        val ledger = get<ru.sodovaya.volty.data.nearby.PushInstallationLedger>()
        ru.sodovaya.volty.data.nearby.PushRegistrationOwner(repository.authenticatedAccount, repository.applicationScope(),
            Dispatchers.Main, flow {while (true) {delay(30_000); emit(Unit)}},
            get<ru.sodovaya.volty.data.nearby.AndroidPushEvents>().tokens, get(), get(),
            {account -> ru.sodovaya.volty.data.nearby.AndroidObservedPushRegistration(
                ru.sodovaya.volty.data.nearby.AccountPushRegistration(account, client, NEARBY_API_BASE_URL))}) {account ->
            val binding = ledger.current()
            val runtime = coordinator.acquireBound(account, audio.createPrepared()).voice
            if (binding != null && binding.acknowledged && binding.intent.token != null &&
                binding.actorId == account.userId.value && repository.authenticatedAccount.value === account &&
                account.job.isActive && !runtime.retired.value) {
                val reply = runtime.incomingCalls(limit = 1)
                if (reply is ru.sodovaya.volty.data.nearby.IncomingCallReply.Ready)
                    reply.calls.firstOrNull()?.let {call ->
                        hints.submit(account, call.callId) {
                            val latest = ledger.current()
                            repository.authenticatedAccount.value === account && account.job.isActive && !runtime.retired.value &&
                                latest != null && latest.acknowledged && latest.actorId == binding.actorId &&
                                latest.intent.installationId == binding.intent.installationId &&
                                latest.intent.installationKey == binding.intent.installationKey &&
                                latest.intent.bindingId == binding.intent.bindingId &&
                                latest.intent.generation == binding.intent.generation &&
                                latest.intent.token == binding.intent.token
                        }?.await()
                    }
            }
        }
    }
    single {ru.sodovaya.volty.data.nearby.AndroidPushStartup(get(), get(), get(), get())}
    single { AndroidOfflineRoutingPackageManager(androidContext()) }
    single { AndroidOfflineNavigationConfig.from(androidContext()) }
    single(named(APP_VERSION_CODE)) { currentAppVersionCode(androidContext()) }
    single<OfflineRegionManifestVerifier> {
        get<AndroidOfflineNavigationConfig>().verifier()
    }
    single<OfflineRegionCatalogVerifier> {
        get<AndroidOfflineNavigationConfig>().catalogVerifier()
    }
    single {
        AndroidOfflineRegionPackageStore(
            context = androidContext(),
            currentAppVersionCode = get<Int>(named(APP_VERSION_CODE)),
            manifestVerifier = get(),
        )
    }
    single<OfflineRegionPackageRepository> {
        AndroidOfflineRegionPackageRepository(
            context = androidContext(),
            catalogUrl = get<AndroidOfflineNavigationConfig>().catalogUrl,
            currentAppVersionCode = get<Int>(named(APP_VERSION_CODE)),
            manifestVerifier = get(),
            catalogVerifier = get(),
            packageStore = get(),
            preferences = {
                OfflineDownloadPreferences(
                    skipMeteredConfirmation = get<AppPrefs>()
                        .offlineSkipMeteredConfirmation.value,
                )
            },
        )
    }
    single<OfflineRegionRuntime> {
        AndroidOfflineValhallaRuntime(
            packageStore = get(),
            context = androidContext(),
        )
    }
    single { AndroidOfflineNetworkStatus(androidContext()) }
    single<OfflineNetworkStatus> { get<AndroidOfflineNetworkStatus>() }
    single(named(OFFLINE_DOWNLOAD_SCOPE)) {
        CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
    // No setMaximumAmbientCacheSize: in MapLibre 13.0.2 offline packs count against the cap,
    // so any cap below the pack size makes the ambient cache ~0 without shrinking
    // mbgl-offline.db. The SDK default stays.
    single { OfflineManager.getInstance(androidContext()) }
    single { AndroidOfflineStorageMeter(androidContext(), legacyRoutingUnused = BuildConfig.VOLTY_OFFLINE_RUNTIME_ENABLED) }
    single<OfflineStorageMeter> { get<AndroidOfflineStorageMeter>() }
    single { AndroidOfflineMapPackStore() }
    single<OfflineMapPackManager> {
        AndroidOfflineMapPackManager(
            offlineManager = get(),
            store = get(),
            scope = get(named(OFFLINE_DOWNLOAD_SCOPE)),
            pixelRatio = androidContext().resources.displayMetrics.density,
        )
    }
    single<OfflineRegionPreparationCoordinator> {
        DefaultOfflineRegionPreparationCoordinator(
            mapPacks = get(),
            packages = get(),
            scope = get(named(OFFLINE_DOWNLOAD_SCOPE)),
            network = get(),
            preferences = {
                OfflineDownloadPreferences(
                    skipMeteredConfirmation = get<AppPrefs>().offlineSkipMeteredConfirmation.value,
                )
            },
        )
    }
    single(named(OFFLINE_FIRST_NAVIGATION)) {
        OfflineFirstNavigationRepository(
            online = get<OsmNavigationRepository>(),
            packages = get(),
            runtime = get(),
            network = get(),
            preferences = {
                OfflineDownloadPreferences(
                    skipMeteredConfirmation = get<AppPrefs>()
                        .offlineSkipMeteredConfirmation.value,
                )
            },
            downloadScope = get(named(OFFLINE_DOWNLOAD_SCOPE)),
        )
    }
    single<NavigationRepository> {
        if (BuildConfig.VOLTY_OFFLINE_RUNTIME_ENABLED) {
            get<OfflineFirstNavigationRepository>(named(OFFLINE_FIRST_NAVIGATION))
        } else {
            AndroidHybridNavigationRepository(
                online = get<OsmNavigationRepository>(),
                packageManager = get(),
                network = get(),
                context = androidContext(),
            )
        }
    }
    single { PermissionsChecker(androidContext()) }
    single<ru.sodovaya.volty.domain.usecase.AlertJournal> {
        val memory = get<ru.sodovaya.volty.data.prefs.VehicleMemoryStore>()
        val units = get<AppPrefs>().unitSystem
        val strings = ru.sodovaya.volty.notification.AndroidAlertStrings(androidContext())
        ru.sodovaya.volty.domain.usecase.AlertJournal { vehicle, message, at ->
            if (!vehicle.isGuest && !vehicle.isDemo) {
                val words = ru.sodovaya.volty.notification.AlertNotificationFormatter.format(message, units.value, strings)
                memory.record(ru.sodovaya.volty.data.prefs.StoredAlert(vehicle.id, at, words.title, words.text))
            }
        }
    }
    single<Notifier> { AndroidNotifier(androidContext(), get<AppPrefs>().unitSystem.let { flow -> { flow.value } }) }
    // A single: one speaker, so exactly one owner. Task 8's service drives it and
    // Task 9's settings screen previews through it; two instances would fight.
    //
    // The *holder* is what is shared, not the alarm itself: `AudibleAlarm.release()`
    // is terminal, and MonitoringService.onDestroy has to call it, so a
    // process-scoped alarm would be permanently dead from the rider's second ride
    // onwards. The holder keeps the one-instance-at-a-time guarantee and rebuilds
    // after a release — see AudibleAlarmHolder's KDoc.
    single { AudibleAlarmHolder(androidContext()) }
    // The settings screen's "проверить сигнал" line to the speaker. Bound to the
    // HOLDER, never to an AudibleAlarm: `release()` is terminal and the service
    // calls it every time the rider parks, so a captured instance would be
    // permanently, silently dead from the second ride on.
    single<AlarmPreview> { HolderAlarmPreview(get()) }
    single {
        val demand = get<ru.sodovaya.volty.data.location.LocationDemandCoordinator>(named(HISTORY_LOCATION_DEMAND))
        val foreground = get<ru.sodovaya.volty.data.history.HistoryLocationForegroundAuthority>()
        ServiceController(androidContext(), retainLocation = {
            foreground.state.value.ticket != null || demand.nativeDemandHeld.value
        })
    }
    single { LogExporter(androidContext()) }
    single<ru.sodovaya.volty.diagnostics.DatabaseSnapshotExporter> {
        ru.sodovaya.volty.diagnostics.AndroidDatabaseSnapshotExporter(androidContext(), get())
    }
    single { ru.sodovaya.volty.diagnostics.VoiceDiagnosticLauncher(androidContext()) }
    single { ru.sodovaya.volty.diagnostics.voice.AndroidVoiceDiagnosticRuntime(androidContext(), get(), get(), get<AppPrefs>().voiceListenSettings, get<AppPrefs>().micProcessingSettings) }
}

private const val HISTORY_LOCATION_DEMAND = "history-location-demand"
private const val OFFLINE_DOWNLOAD_SCOPE = "offline-region-downloads"
private const val RADIO_SCOPE = "offline-radio"
private const val OFFLINE_FIRST_NAVIGATION = "offline-first-navigation"
private const val APP_VERSION_CODE = "app-version-code"
private const val NEARBY_HTTP_CLIENT = "nearby-http-client"
// Accounts/friends are retained on v1; this does not read or migrate legacy groups.
private const val SOCIAL_FRIENDS_API_BASE_URL = "https://volty.sodove.ru/v1"
private const val NEARBY_API_BASE_URL = "https://volty.sodove.ru/v2/nearby"

private fun currentAppVersionCode(context: Context): Int {
    val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
    val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        packageInfo.longVersionCode
    } else {
        packageInfo.versionCode.toLong()
    }
    return versionCode.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
}
