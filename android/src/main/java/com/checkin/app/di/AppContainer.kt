package com.checkin.app.di

import android.content.Context
import android.os.Build
import androidx.room.withTransaction
import com.checkin.app.BuildConfig
import com.checkin.app.R
import com.checkin.app.data.local.AppDatabase
import com.checkin.app.data.local.LegacyStores
import com.checkin.app.data.repository.CheckInRepository
import com.checkin.app.data.repository.HabitRepository
import com.checkin.app.data.repository.RecordWriter
import com.checkin.app.data.repository.Transactions
import com.checkin.app.launch.PresenceCheckSignal
import com.checkin.app.notify.AndroidHabitChannels
import com.checkin.app.notify.AndroidNotifier
import com.checkin.app.notify.AndroidStringResolver
import com.checkin.app.notify.HabitChannels
import com.checkin.app.notify.HabitFollower
import com.checkin.app.notify.NotificationFactory
import com.checkin.app.notify.Notifier
import com.checkin.app.notify.holdsNotificationPermission
import com.checkin.app.notify.nudge.AndroidNudgeAlarms
import com.checkin.app.notify.nudge.GuardedNudges
import com.checkin.app.notify.nudge.NudgeAlarms
import com.checkin.app.notify.nudge.NudgeDispatcher
import com.checkin.app.notify.nudge.NudgeLog
import com.checkin.app.notify.nudge.NudgeResponses
import com.checkin.app.notify.nudge.PostedNudges
import com.checkin.app.notify.nudge.RecordNudgeLog
import com.checkin.app.platform.AndroidCsvExporter
import com.checkin.app.platform.AppUpdates
import com.checkin.app.platform.CsvExporter
import com.checkin.app.platform.Diagnostics
import com.checkin.app.platform.KeyValues
import com.checkin.app.platform.LanguageSettings
import com.checkin.app.platform.LocaleManagerLanguageSettings
import com.checkin.app.platform.PlayAppUpdates
import com.checkin.app.platform.SeenPrompts
import com.checkin.app.platform.SettingsStore
import com.checkin.app.platform.SharedPrefsSeenPrompts
import com.checkin.app.platform.guarded
import com.checkin.app.record.Uuid7
import com.checkin.app.service.AndroidServiceController
import com.checkin.app.service.CheckInService
import com.checkin.app.service.ServiceController
import com.checkin.app.session.AndroidSessionAlarms
import com.checkin.app.session.CheckOutCelebrator
import com.checkin.app.session.CheckOutSignal
import com.checkin.app.session.SessionActions
import com.checkin.app.session.SessionAlarms
import com.checkin.app.session.SessionLifecycle
import com.checkin.app.session.SessionWatchdog
import com.checkin.app.sync.AppliedChanges
import com.checkin.app.sync.DeviceStore
import com.checkin.app.sync.GzipCompressor
import com.checkin.app.sync.HttpSyncTransport
import com.checkin.app.sync.KeystoreSecretBox
import com.checkin.app.sync.LeasedSessionSync
import com.checkin.app.sync.LocalRecord
import com.checkin.app.sync.PlayPurchases
import com.checkin.app.sync.PurchaseSettler
import com.checkin.app.sync.RefusalNotices
import com.checkin.app.sync.RoundOutcome
import com.checkin.app.sync.SyncAccount
import com.checkin.app.sync.SyncApi
import com.checkin.app.sync.SyncEffects
import com.checkin.app.sync.SyncPlatform
import com.checkin.app.sync.SyncPurchases
import com.checkin.app.sync.SyncRunner
import com.checkin.app.sync.SyncSessions
import com.checkin.app.time.SystemTimeSource
import com.checkin.app.time.TimeSource
import com.checkin.app.util.MILLIS_PER_SECOND
import com.checkin.app.widget.AndroidHomeWidgets
import com.checkin.app.widget.HomeWidgets
import com.checkin.app.widget.WidgetFace
import com.checkin.app.widget.WidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * How long a reminder pass waits on sync before it rings from what is here.
 *
 * An allow-while-idle alarm's broadcast gets ten seconds of exemption from Doze's network block
 * (`AlarmManagerService`'s allow-while-idle allowlist, read in the API 31-36 sources), which is
 * what lets the sync reach the server from idle; this cap keeps it inside that window.
 */
private const val SYNC_BEFORE_PASS_MS = 5 * MILLIS_PER_SECOND

/**
 * Minimal manual DI: the single place that builds the repositories, the side-effect seams
 * ([SeenPrompts], [LanguageSettings], [ServiceController], [CsvExporter], [HomeWidgets]), and the
 * app-wide coroutine scope.
 * ViewModels receive these via their factories, so they stay pure and unit-testable with fakes.
 */
interface AppContainer {
    val checkInRepository: CheckInRepository
    val habitRepository: HabitRepository
    val prompts: SeenPrompts
    val settingsStore: SettingsStore
    val deviceStore: DeviceStore
    val languageSettings: LanguageSettings?
    val serviceController: ServiceController
    val csvExporter: CsvExporter
    val appUpdates: AppUpdates
    val homeWidgets: HomeWidgets
    val widgetUpdater: WidgetUpdater
    val timeSource: TimeSource
    val applicationScope: CoroutineScope

    // Notification plumbing, shared by the foreground service and the nudge layer so that all three
    // notifications are described and built one way.
    val notifier: Notifier
    val notificationFactory: NotificationFactory
    val habitChannels: HabitChannels

    // Nudge layer: the reminders rung and answered are part of the record (NudgeLog), so they sync.
    val nudgeLog: NudgeLog
    val nudgeDispatcher: NudgeDispatcher
    val postedNudges: PostedNudges
    val nudgeAlarms: NudgeAlarms

    // The fire-and-forget entry points to the dispatcher, guarded; see GuardedNudges.
    val nudges: GuardedNudges

    // A habit reminder's tap, which counts as a snooze; the guarded facade, so a tap never throws.
    val nudgeResponses: NudgeResponses

    /** Follows the habits table for channels, the reminder fallback and the nudge alarm; see [HabitFollower]. */
    val habitFollower: HabitFollower

    /**
     * Re-names every habit's channel, re-posts a running timer and redraws the widgets in the app's
     * current language. A per-app language change recreates the activity but not the process, so
     * nothing else that writes those strings runs again: the habits collector only emits on a table
     * change, and the timer is posted on state changes alone. Never throws: it runs on the
     * application scope, which has no exception handler.
     */
    fun launchLanguageRefresh() {
        applicationScope.launch {
            guarded("AppContainer.renameChannels") { habitChannels.sync(habitRepository.allHabitsFlow().first()) }
            if (CheckInService.isRunning) {
                guarded("AppContainer.refreshTimer") { serviceController.refreshFromDb() }
            }
            widgetUpdater.redraw()
        }
    }

    // Session mechanics that deliberately do not live inside CheckInService, because both have to
    // work in a process where no service is running: an alarm can be delivered into a process the
    // broadcast just created, and the watchdog exists precisely for when the service is gone. The
    // alarm seam itself is not exposed — everything goes through the runner, which owns the ordering.
    val sessionLifecycle: SessionLifecycle
    val sessionWatchdog: SessionWatchdog

    /** What a tap from outside the app has asked the root to show; one for the process. */
    val presenceCheck: PresenceCheckSignal

    /** The check-out the root still has to celebrate; one for the process. */
    val checkOutSignal: CheckOutSignal

    // The gated check-in and check-out, shared by the Check-In screen and the root gate.
    val sessionActions: SessionActions

    // Paid sync, against the server this build names (BuildConfig.SYNC_BASE_URL). Until the user
    // finishes setup, nothing here reaches the network.
    val syncApi: SyncApi
    val syncRunner: SyncRunner
    val syncAccount: SyncAccount

    /** Whether sync is set up on this install, as it changes. */
    val syncIsOn: Flow<Boolean>
    val syncSessions: SyncSessions
    val syncPurchases: SyncPurchases

    /** Registers and acknowledges a paid purchase nobody waited on, before Play refunds it. */
    val purchaseSettler: PurchaseSettler
}

class DefaultAppContainer(context: Context) : AppContainer {
    private val appContext = context.applicationContext

    override val timeSource: TimeSource = SystemTimeSource

    // Outlives any ViewModel/composition: used for fire-and-forget work that must not be cancelled by
    // a screen leaving composition, such as a check-out written from a notification action.
    override val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val prompts: SeenPrompts = SharedPrefsSeenPrompts.create(appContext)

    override val settingsStore = SettingsStore(KeyValues.prefsFile(appContext, SettingsStore.FILE))

    override val deviceStore = DeviceStore(KeyValues.prefsFile(appContext, DeviceStore.FILE), KeystoreSecretBox())

    private val newId: () -> String = Uuid7.Minter(timeSource::nowMillis)::next

    /** The record database, opened once its environment is known; its legacy reads serve the migration only. */
    private val database: AppDatabase by lazy {
        AppDatabase.getDatabase(
            appContext,
            object : AppDatabase.Environment {
                override val deviceId: String get() = deviceStore.deviceId
                override val legacy = LegacyStores(appContext, settingsStore, timeSource)

                override fun opened() = legacy.retire()
            },
        )
    }

    private val transactions = object : Transactions {
        override suspend fun <T> run(block: suspend () -> T): T = database.withTransaction { block() }
    }

    private val recordWriter: RecordWriter by lazy {
        RecordWriter(
            transactions = transactions,
            outbox = database.outboxDao(),
            newId = newId,
            // A write that queued an outbox entry asks for a round, which follows any running one.
            listener = { syncRunner.requestRound() },
        )
    }

    // Null below API 33, which has no per-app locale for it to read or write.
    override val languageSettings: LanguageSettings? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) LocaleManagerLanguageSettings(appContext) else null

    override val checkInRepository: CheckInRepository by lazy {
        CheckInRepository(database.checkInSessionDao(), recordWriter, { deviceStore.deviceId }, newId, timeSource)
    }

    override val habitRepository: HabitRepository by lazy {
        HabitRepository(
            database.habitDao(),
            database.checkInSessionDao(),
            settingsStore,
            recordWriter,
            newId,
            timeSource,
        )
    }

    override val serviceController: ServiceController = AndroidServiceController(appContext)

    override val csvExporter: CsvExporter = AndroidCsvExporter(appContext)

    override val appUpdates: AppUpdates = PlayAppUpdates(appContext)

    override val homeWidgets: HomeWidgets = AndroidHomeWidgets(appContext)

    override val widgetUpdater: WidgetUpdater by lazy {
        WidgetUpdater(
            widgets = homeWidgets,
            faces = {
                WidgetFace.faces(
                    activeHabits = habitRepository.activeHabitsFlow(),
                    runningHabitId = checkInRepository.activeSessionFlow().map { it?.habitId },
                    animationsOn = homeWidgets.animationsOn(),
                )
            },
            scope = applicationScope,
        )
    }

    override val notificationFactory = NotificationFactory(appContext)

    override val notifier: Notifier = AndroidNotifier(appContext, notificationFactory)

    override val habitChannels: HabitChannels = AndroidHabitChannels(appContext)

    override val nudgeLog: NudgeLog by lazy {
        RecordNudgeLog(database.nudgeDao(), recordWriter, { deviceStore.deviceId }, newId)
    }

    override val nudgeDispatcher: NudgeDispatcher by lazy {
        NudgeDispatcher(
            strings = AndroidStringResolver(appContext),
            repository = checkInRepository,
            habits = habitRepository,
            notifier = notifier,
            log = { nudgeLog },
            timeSource = timeSource,
            earliestMinute = { habitFollower.earliest },
            alarms = nudgeAlarms,
            channels = habitChannels,
        )
    }

    // The dispatcher itself: retiring a nudge is cancelling ids it already owns, so a second
    // implementation would be free to disagree with it about which ids exist.
    override val postedNudges: PostedNudges get() = nudgeDispatcher

    // Stateless — the next instant is derivable from now — and eager, unlike the dispatcher that
    // decides the instant: it is the fallback arm when the dispatcher cannot be built.
    override val nudgeAlarms: NudgeAlarms = AndroidNudgeAlarms(appContext)

    override val nudgeResponses: NudgeResponses get() = nudges

    override val nudges: GuardedNudges by lazy {
        GuardedNudges(
            work = { nudgeDispatcher },
            alarms = nudgeAlarms,
            earliestMinute = { habitFollower.earliest },
            timeSource = timeSource,
            scope = applicationScope,
            // Held only while a post would be refused for a permission never asked; below API 33, never.
            firstRunPending = { !prompts.hasAskedNotifications() && !appContext.holdsNotificationPermission() },
            // Another device's check-in, pulled before the pass decides; a no-op until setup finishes.
            catchUp = { withTimeoutOrNull(SYNC_BEFORE_PASS_MS) { syncRunner.sync() } },
        )
    }

    override val habitFollower: HabitFollower by lazy {
        HabitFollower({ habitRepository.allHabitsFlow() }, habitChannels, nudges, applicationScope)
    }

    // Held by the runner alone; the watchdog repairs alarms through the runner, not through this.
    private val sessionAlarms: SessionAlarms = AndroidSessionAlarms(appContext)

    override val sessionLifecycle: SessionLifecycle by lazy {
        SessionLifecycle(
            repository = checkInRepository,
            notifier = notifier,
            strings = AndroidStringResolver(appContext),
            alarms = sessionAlarms,
            timeSource = timeSource,
        )
    }

    override val presenceCheck = PresenceCheckSignal()

    override val checkOutSignal = CheckOutSignal()

    override val sessionActions: SessionActions by lazy {
        SessionActions(
            repository = checkInRepository,
            serviceController = serviceController,
            lifecycle = sessionLifecycle,
            postedNudges = postedNudges,
            habitReminders = nudges,
            scope = applicationScope,
            checkOuts = CheckOutCelebrator(checkInRepository, habitRepository, checkOutSignal, timeSource),
            sync = syncSessions,
        )
    }

    override val sessionWatchdog: SessionWatchdog by lazy {
        SessionWatchdog(checkInRepository, serviceController, sessionLifecycle, timeSource)
    }

    override val syncApi: SyncApi by lazy {
        SyncApi(
            // The language Android resolved for the app's copy, never the first preference.
            HttpSyncTransport(BuildConfig.VERSION_CODE.toLong()) {
                appContext.getString(R.string.language_code)
            },
            BuildConfig.SYNC_BASE_URL,
            deviceStore,
            SyncPlatform.ANDROID,
            syncEffects::onFailure,
        )
    }

    private val localRecord: LocalRecord by lazy {
        LocalRecord(
            transactions,
            database.habitDao(),
            database.checkInSessionDao(),
            database.nudgeDao(),
            database.outboxDao(),
            { deviceStore.deviceId },
            timeSource::nowMillis,
            newId,
        )
    }

    override val syncIsOn: Flow<Boolean> by lazy { database.outboxDao().isOnFlow() }

    override val syncRunner: SyncRunner by lazy {
        SyncRunner(
            api = syncApi,
            store = deviceStore,
            local = localRecord,
            compressor = GzipCompressor,
            effects = syncEffects,
            scope = applicationScope,
            newId = newId,
            nowMs = timeSource::nowMillis,
        )
    }

    private val syncEffects: SyncEffects by lazy {
        object : SyncEffects {
            override suspend fun onApplied(changes: AppliedChanges) = afterSyncApplied(changes)

            /** The selection and the tray follow the habit to its new id. */
            override suspend fun onHabitMoved(oldId: String, newId: String) {
                if (settingsStore.selectedHabitId() == oldId) settingsStore.setSelectedHabitId(newId)
                postedNudges.retire(oldId)
            }

            override fun onRound(outcome: RoundOutcome) = Unit

            override fun onFailure(place: String, failure: Throwable) = Diagnostics.record(place, failure)
        }
    }

    /** What a merge written here sets moving: the timer and alarms, then reminders and the widget. */
    private suspend fun afterSyncApplied(applied: AppliedChanges) {
        if (!applied.any) return
        if (applied.closed) serviceController.stop()
        // Re-armed even when the revive is cancelled, as a round a caller stopped waiting on is.
        try {
            if (applied.opened || applied.closed) sessionWatchdog.reviveIfNeeded()
        } finally {
            nudges.launchRearm()
        }
        widgetUpdater.redraw()
    }

    override val syncAccount: SyncAccount by lazy {
        SyncAccount(
            api = syncApi,
            store = deviceStore,
            local = localRecord,
            runner = syncRunner,
            effects = syncEffects,
            scope = applicationScope,
            model = Build.MODEL.orEmpty().ifBlank { "Android" }.take(MAX_MODEL_LENGTH),
        )
    }

    override val syncSessions: SyncSessions by lazy {
        val leased = LeasedSessionSync(
            api = syncApi,
            store = deviceStore,
            local = localRecord,
            runner = syncRunner,
            refusals = RefusalNotices(notifier, AndroidStringResolver(appContext)),
            effects = syncEffects,
            scope = applicationScope,
            newId = newId,
            nowMs = timeSource::nowMillis,
            zoneId = { timeSource.zone().id },
            serverWaitMs = LeasedSessionSync.SERVER_WAIT_MS,
        )
        SyncSessions(leased, syncRunner, applicationScope, newId)
    }

    override val syncPurchases: SyncPurchases by lazy { PlayPurchases(appContext) }

    override val purchaseSettler: PurchaseSettler by lazy {
        PurchaseSettler(syncAccount, deviceStore, syncPurchases, applicationScope)
    }

    private companion object {
        /** api.md's bound on `device.model`. */
        const val MAX_MODEL_LENGTH = 100
    }
}
