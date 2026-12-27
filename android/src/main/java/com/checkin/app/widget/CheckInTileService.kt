package com.checkin.app.widget

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.checkin.app.CheckInApplication
import com.checkin.app.R
import com.checkin.app.notify.LaunchExtras
import com.checkin.app.platform.Diagnostics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The Quick Settings tile: the home-screen widget's door in the shade, and the same rules — a
 * door to the gate, never a writer or a display of the record. It says what the widget says, minus
 * the cycling names (a tile is still), and its tap is the widget's tap, routed in `MainActivity` from
 * the rows at the tap, so a check-out through it is recorded as the widget's.
 *
 * The app never offers the tile: it is there for whoever finds it in the shade's editor.
 *
 * Not an active tile: the system binds it while the shade shows it, and it follows the tables for
 * exactly that long, so it costs nothing while the shade is closed.
 */
class CheckInTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listening: Job? = null

    override fun onStartListening() {
        val container = (application as CheckInApplication).container
        listening?.cancel()
        listening = scope.launch {
            WidgetFace.faces(
                activeHabits = container.habitRepository.activeHabitsFlow(),
                runningHabitId = container.checkInRepository.activeSessionFlow().map { it?.habitId },
                animationsOn = flowOf(false),
            )
                .distinctUntilChanged()
                // A failed read leaves the tile as last drawn; the tap still routes from the rows.
                .catch { Diagnostics.record("CheckInTileService.face", it) }
                .collect(::draw)
        }
    }

    override fun onStopListening() {
        listening?.cancel()
        listening = null
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        // Over the keyguard the gate would open behind it; the system asks for the unlock first.
        if (isLocked) unlockAndRun(::openDoor) else openDoor()
    }

    private fun draw(face: WidgetFace) {
        val tile = qsTile ?: return
        val running = face is WidgetFace.Running
        val label = WidgetViews.label(this, face)
        tile.label = label
        tile.subtitle = getString(R.string.app_name)
        tile.contentDescription = label
        tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon =
            Icon.createWithResource(this, if (running) R.drawable.ic_stat_check_out else R.drawable.ic_door_open)
        tile.updateTile()
    }

    private fun openDoor() {
        val intent = LaunchExtras.widgetTapIntent(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(
                    this,
                    TAP_REQUEST_CODE,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        } else {
            startActivityAndCollapseBelow34(intent)
        }
    }

    /**
     * The Intent overload, the only one below API 34. It throws from 34 on, which is the case lint
     * reports, and [openDoor] calls this only below 34.
     */
    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun startActivityAndCollapseBelow34(intent: Intent) {
        startActivityAndCollapse(intent)
    }

    companion object {
        /**
         * The tile's tap target, in the `PendingIntent` request-code namespace `NotificationIds`
         * tables. Frozen, as every code there is.
         */
        const val TAP_REQUEST_CODE = 40_001
    }
}
