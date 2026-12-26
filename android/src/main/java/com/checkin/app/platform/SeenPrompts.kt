package com.checkin.app.platform

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Read/write seam over the `onboarding` store (docs/app-data.md §8) so callers never touch
 * SharedPreferences directly (makes them pure-JVM testable). Earlier builds kept these flags in
 * `prompt_prefs`, which [SharedPrefsSeenPrompts.create] moves across once.
 *
 * Everything here records that the app has already raised a one-time prompt, so it doesn't raise it
 * twice. Every flag describes an interaction with *this device*, not anything about the user's
 * record — which is why none of them travels in a cloud backup or a device transfer (see
 * `data_extraction_rules.xml`).
 *
 * Nothing about the record belongs here for that same reason: the day tracking began is read from
 * the sessions table (`CheckInRepository.trackingStartFlow`), never stored, so a restore cannot
 * bring it back without the rows it indexes.
 *
 * **A new one-time prompt is a new key here, never a new prefs file.** Both backup rules exclude
 * `onboarding.xml` by name, so a key inherits that; a separate namespace needs the same exclusion
 * in two files, and missing either restores onto a device asserting a prompt was raised where it
 * never was. A key added later defaults false and so is shown to everyone once, by design.
 *
 * A restored `notifications_asked` would be the costliest mistake: a cloud restore carries no
 * permission grants, so it would suppress the launch ask and leave every notification silently
 * dead. A restored install therefore sees the welcome tour again; the naming step reads the
 * habits table and is skipped.
 *
 * **Never reuse `engagement_prefs`, `master_enabled` or `nudge_enabled_<NUDGE_NAME>`**: old
 * installs still hold stale opt-outs under them that nothing reads.
 */
interface SeenPrompts {
    /** Whether the camera prominent-disclosure screen has already been shown and accepted. */
    fun hasSeenCameraDisclosure(): Boolean

    /** Records that the camera prominent-disclosure screen has been shown and accepted. */
    fun markCameraDisclosureSeen()

    /** Whether the launch-time notification permission request has already been settled. */
    fun hasAskedNotifications(): Boolean

    /**
     * Records that it has, so the app asks once rather than on every cold start.
     *
     * Also written when the welcome tour is *skipped*, which settles the ask by deciding it should
     * not be raised at launch at all: nothing has explained the app, and the presence gate still
     * asks at the first check-in. The flag's job is to keep the launch dialog from reappearing, and
     * both endings answer that question.
     */
    fun markNotificationsAsked()

    /** Whether the first-run welcome tour has already been shown. */
    fun hasSeenWelcome(): Boolean

    /** Records that it has, so it runs once rather than on every launch. */
    fun markWelcomeSeen()

    fun hasSeenWidgetPage(): Boolean

    fun markWidgetPageSeen()

    /** The newest version code whose in-app update dialog has been shown; 0 when none has. */
    fun updateOfferedVersionCode(): Int

    /** Records that [versionCode]'s update dialog has been shown, so it is offered once. */
    fun markUpdateOffered(versionCode: Int)
}

class SharedPrefsSeenPrompts(private val prefs: SharedPreferences) : SeenPrompts {

    companion object {
        /** The `onboarding` store (docs/app-data.md §8): never backed up or transferred. */
        const val NAME = "onboarding"

        /** The file earlier builds kept these flags in; moved into [NAME] once, then deleted. */
        const val RETIRED_NAME = "prompt_prefs"

        private const val KEY_CAMERA_DISCLOSURE_SEEN = "camera_disclosure_seen"
        private const val KEY_NOTIFICATIONS_ASKED = "notifications_asked"
        private const val KEY_WELCOME_SEEN = "welcome_seen"
        private const val KEY_WIDGET_PAGE_SEEN = "widget_page_seen"
        private const val KEY_UPDATE_OFFERED_VERSION_CODE = "update_offered_version_code"

        fun create(context: Context): SharedPrefsSeenPrompts {
            val app = context.applicationContext
            val prefs = app.getSharedPreferences(NAME, Context.MODE_PRIVATE)
            val retired = app.getSharedPreferences(RETIRED_NAME, Context.MODE_PRIVATE)
            if (retired.all.isNotEmpty()) {
                // A flag already set in either file stays set; the copy commits before the old file goes.
                prefs.edit(commit = true) {
                    retired.all.forEach { (key, value) ->
                        when (value) {
                            is Boolean -> if (value) putBoolean(key, true)
                            is Int -> putInt(key, maxOf(value, prefs.getInt(key, 0)))
                        }
                    }
                }
                app.deleteSharedPreferences(RETIRED_NAME)
            }
            return SharedPrefsSeenPrompts(prefs)
        }
    }

    override fun hasSeenCameraDisclosure(): Boolean = prefs.getBoolean(KEY_CAMERA_DISCLOSURE_SEEN, false)

    override fun markCameraDisclosureSeen() {
        prefs.edit { putBoolean(KEY_CAMERA_DISCLOSURE_SEEN, true) }
    }

    /**
     * Persisted rather than derived from the grant state, because "refused" and "not yet asked" look
     * identical through [android.content.pm.PackageManager] — without this the app would re-request
     * on every cold start, and Android silently drops the dialog after two refusals, so the user
     * would see nothing while the app kept asking.
     */
    override fun hasAskedNotifications(): Boolean = prefs.getBoolean(KEY_NOTIFICATIONS_ASKED, false)

    override fun markNotificationsAsked() {
        prefs.edit { putBoolean(KEY_NOTIFICATIONS_ASKED, true) }
    }

    override fun hasSeenWelcome(): Boolean = prefs.getBoolean(KEY_WELCOME_SEEN, false)

    override fun markWelcomeSeen() {
        prefs.edit { putBoolean(KEY_WELCOME_SEEN, true) }
    }

    override fun hasSeenWidgetPage(): Boolean = prefs.getBoolean(KEY_WIDGET_PAGE_SEEN, false)

    override fun markWidgetPageSeen() {
        prefs.edit { putBoolean(KEY_WIDGET_PAGE_SEEN, true) }
    }

    override fun updateOfferedVersionCode(): Int = prefs.getInt(KEY_UPDATE_OFFERED_VERSION_CODE, 0)

    override fun markUpdateOffered(versionCode: Int) {
        prefs.edit { putInt(KEY_UPDATE_OFFERED_VERSION_CODE, versionCode) }
    }
}
