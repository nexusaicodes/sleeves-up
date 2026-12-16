package com.checkin.app.di

import android.content.Context
import android.os.Build
import com.checkin.app.BuildConfig
import com.checkin.app.data.local.AppDatabase
import com.checkin.app.data.local.CheckInSession
import com.checkin.app.data.local.ClosedBy
import com.checkin.app.data.local.Habit
import com.checkin.app.data.repository.CheckInRepository
import com.checkin.app.data.repository.HabitRepository
import com.checkin.app.notify.AndroidHabitChannels
import com.checkin.app.notify.AndroidNotifier
import com.checkin.app.notify.AndroidStringResolver
import com.checkin.app.notify.HabitChannels
import com.checkin.app.notify.HabitSync
import com.checkin.app.notify.NotificationFactory
import com.checkin.app.notify.Notifier
import com.checkin.app.notify.holdsNotificationPermission
import com.checkin.app.notify.nudge.AndroidNudgeAlarms
import com.checkin.app.notify.nudge.GuardedNudges
import com.checkin.app.notify.nudge.NudgeAlarms
import com.checkin.app.notify.nudge.NudgeDispatcher
import com.checkin.app.notify.nudge.NudgeResponses
import com.checkin.app.notify.nudge.PostedNudges
import com.checkin.app.notify.nudge.ReminderSettings
import com.checkin.app.notify.nudge.SharedPrefsReminderSettings
import com.checkin.app.notify.nudge.ledger.NudgeSendDatabase
import com.checkin.app.notify.nudge.ledger.NudgeSendLog
import com.checkin.app.notify.nudge.ledger.RoomNudgeSendLog
import com.checkin.app.platform.AndroidCsvExporter
import com.checkin.app.platform.AppUpdates
import com.checkin.app.platform.CsvExporter
import com.checkin.app.platform.LanguageSettings
import com.checkin.app.platform.LocaleManagerLanguageSettings
import com.checkin.app.platform.PlayAppUpdates
import com.checkin.app.platform.SeenPrompts
import com.checkin.app.platform.SharedPrefsSeenPrompts
import com.checkin.app.service.AndroidServiceController
import com.checkin.app.service.CheckInService
import com.checkin.app.service.ServiceController
import com.checkin.app.session.AndroidSessionAlarms
import com.checkin.app.session.AndroidSessionZones
import com.checkin.app.session.SessionActions
import com.checkin.app.session.SessionAlarms
import com.checkin.app.session.SessionLifecycle
import com.checkin.app.session.SessionSync
import com.checkin.app.session.SessionWatchdog
import com.checkin.app.session.SessionZones
import com.checkin.app.sync.HttpSyncApi
import com.checkin.app.sync.KeystoreSecretBox
import com.checkin.app.sync.LocalRecord
import com.checkin.app.sync.PlayPurchases
import com.checkin.app.sync.PurchaseSettler
import com.checkin.app.sync.SyncApi
import com.checkin.app.sync.SyncDatabase
import com.checkin.app.sync.SyncPurchases
import com.checkin.app.sync.SyncRunner
import com.checkin.app.sync.SyncSessions
import com.checkin.app.sync.SyncStore
import com.checkin.app.time.SystemTimeSource
import com.checkin.app.time.TimeSource
import com.checkin.app.ui.checkin.raiseCheckOutCelebration
import com.checkin.app.util.MILLIS_PER_SECOND
import com.checkin.app.widget.AndroidHomeWidgets
import com.checkin.app.widget.HomeWidgets
import com.checkin.app.widget.WidgetFace
import com.checkin.app.widget.WidgetSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.ZoneId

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
    val reminderSettings: ReminderSettings
    val languageSettings: LanguageSettings?
    val serviceController: ServiceController
    val csvExporter: CsvExporter
    val appUpdates: AppUpdates
    val homeWidgets: HomeWidgets
    val widgetSync: WidgetSync
    val timeSource: TimeSource
    val applicationScope: CoroutineScope

    // Notification plumbing, shared by the foreground service and the nudge layer so that all three
    // notifications are described and built one way.
    val notifier: Notifier
    val notificationFactory: NotificationFactory
    val habitChannels: HabitChannels

    // Nudge layer. Isolated from everything above: its own database, and no writes to the sessions
    // table. The ledger holds only what the ladder derivation reads, rings and responses — see
    // NudgeSendLog for why nothing write-only may be added back to it.
    val nudgeSendLog: NudgeSendLog
    val nudgeDispatcher: NudgeDispatcher
    val postedNudges: PostedNudges
    val nudgeAlarms: NudgeAlarms

    // The fire-and-forget entry points to the dispatcher, guarded; see GuardedNudges.
    val nudges: GuardedNudges

    // A habit reminder's tap, which counts as a snooze; the guarded facade, so a tap never throws.
    val nudgeResponses: NudgeResponses

    /** Follows the habits table for channels, the reminder fallback and the nudge alarm; see [HabitSync]. */
    val habitSync: HabitSync

    /**
     * Re-names every habit's channel, re-posts a running timer and redraws the widgets in the app's
     * current language. A per-app language change recreates the activity but not the process, so
     * nothing else that writes those strings runs again: the habits collector only emits on a table
     * change, and the timer is posted on state changes alone. Never throws: it runs on the
     * application scope, which has no exception handler.
     */
    fun launchLanguageRefresh() {
        applicationScope.launch {
            runCatching { habitChannels.sync(habitRepository.allHabitsFlow().first()) }
            if (CheckInService.isRunning) runCatching { serviceController.refreshFromDb() }
            widgetSync.redraw()
        }
    }

    // Session mechanics that deliberately do not live inside CheckInService, because both have to
    // work in a process where no service is running: an alarm can be delivered into a process the
    // broadcast just created, and the watchdog exists precisely for when the service is gone. The
    // alarm seam itself is not exposed — everything goes through the runner, which owns the ordering.
    val sessionLifecycle: SessionLifecycle
    val sessionWatchdog: SessionWatchdog

    // The gated check-in and check-out, shared by the Check-In screen and the root gate.
    val sessionActions: SessionActions

    // Paid sync. Off unless this build names a server (BuildConfig.SYNC_BASE_URL); until the user
    // finishes setup, nothing here reaches the network.
    val syncAvailable: Boolean
    val syncApi: SyncApi
    val syncStore: SyncStore
    val syncRunner: SyncRunner
    val syncSessions: SyncSessions
    val syncPurchases: SyncPurchases

    /** Verifies and acknowledges a paid purchase nobody waited on, before Play refunds it. */
    val purchaseSettler: PurchaseSettler
}

class DefaultAppContainer(context: Context) : AppContainer {
    private val appContext = context.applicationContext

    override val timeSource: TimeSource = SystemTimeSource

    // Outlives any ViewModel/composition: used for fire-and-forget work that must not be cancelled by
    // a screen leaving composition, such as a check-out written from a notification action.
    override val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val prompts: SeenPrompts = SharedPrefsSeenPrompts.create(appContext)

    override val reminderSettings: ReminderSettings = SharedPrefsReminderSettings.create(appContext)

    // Null below API 33, which has no per-app locale for it to read or write.
    override val languageSettings: LanguageSettings? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) LocaleManagerLanguageSettings(appContext) else null

    override val checkInRepository: CheckInRepository by lazy {
        CheckInRepository(AppDatabase.getDatabase(appContext).checkInSessionDao(), timeSource)
    }

    override val habitRepository: HabitRepository by lazy {
        val db = AppDatabase.getDatabase(appContext)
        HabitRepository(db.habitDao(), db.appStateDao(), db.checkInSessionDao(), timeSource)
    }

    override val serviceController: ServiceController = AndroidServiceController(appContext)

    override val csvExporter: CsvExporter = AndroidCsvExporter(appContext)

    override val appUpdates: AppUpdates = PlayAppUpdates(appContext)

    override val homeWidgets: HomeWidgets = AndroidHomeWidgets(appContext)

    override val widgetSync: WidgetSync by lazy {
        WidgetSync(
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

    override val nudgeSendLog: NudgeSendLog by lazy {
        RoomNudgeSendLog(NudgeSendDatabase.getDatabase(appContext).nudgeSendDao())
    }

    override val nudgeDispatcher: NudgeDispatcher by lazy {
        NudgeDispatcher(
            strings = AndroidStringResolver(appContext),
            repository = checkInRepository,
            habits = habitRepository,
            notifier = notifier,
            sendLog = { nudgeSendLog },
            timeSource = timeSource,
            reminderSettings = reminderSettings,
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
            runOnce = { nudgeDispatcher.runOnce() },
            rearm = { nudgeDispatcher.rearm() },
            recordResponse = { uuid, response, day -> nudgeDispatcher.respond(uuid, response, day) },
            retireNow = { nudgeDispatcher.retire(it) },
            alarms = nudgeAlarms,
            reminderSettings = reminderSettings,
            timeSource = timeSource,
            scope = applicationScope,
            // Held only while a post would be refused for a permission never asked; below API 33, never.
            firstRunPending = { !prompts.hasAskedNotifications() && !appContext.holdsNotificationPermission() },
            // Another device's check-in, pulled before the pass decides; Off until setup finishes.
            catchUp = if (syncAvailable) {
                { withTimeoutOrNull(SYNC_BEFORE_PASS_MS) { syncRunner.sync() } }
            } else {
                {}
            },
        )
    }

    override val habitSync: HabitSync by lazy {
        HabitSync({ habitRepository.allHabitsFlow() }, habitChannels, reminderSettings, nudges, applicationScope)
    }

    // Held by the runner alone; the watchdog repairs alarms through the runner, not through this.
    private val sessionAlarms: SessionAlarms = AndroidSessionAlarms(appContext)

    override val sessionLifecycle: SessionLifecycle by lazy {
        SessionLifecycle(
            repository = checkInRepository,
            notifier = notifier,
            strings = AndroidStringResolver(appContext),
            alarms = sessionAlarms,
            zones = sessionZones,
            timeSource = timeSource,
        )
    }

    override val sessionActions: SessionActions by lazy {
        SessionActions(
            repository = checkInRepository,
            serviceController = serviceController,
            lifecycle = sessionLifecycle,
            postedNudges = postedNudges,
            rearmHabitReminders = nudges::launchRearm,
            scope = applicationScope,
            onCheckedOut = { closed ->
                raiseCheckOutCelebration(checkInRepository, habitRepository, closed, timeSource.nowMillis())
            },
            sync = if (syncAvailable) syncSessions else SessionSync.Off,
        )
    }

    private val sessionZones: SessionZones by lazy { AndroidSessionZones(appContext) }

    override val syncAvailable: Boolean = BuildConfig.SYNC_BASE_URL.isNotBlank()

    override val syncApi: SyncApi by lazy { HttpSyncApi(BuildConfig.SYNC_BASE_URL) }

    override val syncStore: SyncStore by lazy {
        SyncStore(SyncDatabase.getDatabase(appContext).syncDao(), KeystoreSecretBox())
    }

    override val syncRunner: SyncRunner by lazy {
        val db = AppDatabase.getDatabase(appContext)
        val local = LocalRecord(
            sessions = checkInRepository,
            habits = db.habitDao(),
            reminders = reminderSettings,
            zones = sessionZones,
            writes = object : LocalRecord.SessionWrites {
                override suspend fun adopt(session: CheckInSession, zone: ZoneId) =
                    sessionLifecycle.adoptSynced(session, zone)

                override suspend fun close(uuid: String, atMillis: Long, closedBy: ClosedBy) =
                    sessionLifecycle.closeSynced(uuid, atMillis, closedBy)
            },
            zone = timeSource::zone,
            nowMs = timeSource::nowMillis,
        )
        SyncRunner(syncApi, syncStore, local) { applied -> afterSyncApplied(applied, db) }
    }

    /** What a merge written here sets moving: the timer and alarms, then reminders. */
    private suspend fun afterSyncApplied(applied: LocalRecord.Applied, db: AppDatabase) {
        if (applied.closed) serviceController.stop()
        if (applied.opened) sessionWatchdog.reviveIfNeeded()
        if (applied.habitsChanged) {
            reminderSettings.resolveClashes(Habit.inSharedOrder(db.habitDao().activeHabits()).map { it.uuid })
        }
        if (applied.opened || applied.closed || applied.habitsChanged) nudges.launchRearm()
    }

    override val syncSessions: SyncSessions by lazy {
        SyncSessions(syncApi, syncStore, syncRunner, checkInRepository, timeSource, applicationScope)
    }

    override val syncPurchases: SyncPurchases by lazy { PlayPurchases(appContext) }

    override val purchaseSettler: PurchaseSettler by lazy {
        PurchaseSettler(syncApi, syncStore, syncPurchases, applicationScope)
    }

    override val sessionWatchdog: SessionWatchdog by lazy {
        SessionWatchdog(checkInRepository, serviceController, sessionLifecycle, timeSource)
    }
}
