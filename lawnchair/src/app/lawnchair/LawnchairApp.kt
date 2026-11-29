/*
 * Copyright 2021, Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.lawnchair.backup.LawnchairBackup
import app.lawnchair.flowerpot.Flowerpot
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.ui.ModalBottomSheetContent
import app.lawnchair.ui.preferences.about.ExpressiveUpdateScheduler
import app.lawnchair.ui.preferences.destinations.openAppInfo
import app.lawnchair.util.restartLauncher
import app.lawnchair.util.unsafeLazy
import app.lawnchair.views.ComposeBottomSheet
import com.android.launcher3.BuildConfig
import com.android.launcher3.FeatureFlagsImpl
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherApplication
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.util.LockedUserState
import com.android.quickstep.RecentsActivity
import com.android.systemui.shared.system.QuickStepContract
import java.io.File

class LawnchairApp : LauncherApplication() {
    private val compatible = Build.VERSION.SDK_INT in BuildConfig.QUICKSTEP_MIN_SDK..BuildConfig.QUICKSTEP_MAX_SDK
    private val isRecentsComponent: Boolean by unsafeLazy { checkRecentsComponent() }
    private val recentsEnabled: Boolean get() = compatible && isRecentsComponent
    private val isAtleastT = Utilities.ATLEAST_T
    internal var accessibilityService: LawnchairAccessibilityService? = null
    val isVibrateOnIconAnimation: Boolean by unsafeLazy { getSystemUiBoolean("config_vibrateOnIconAnimation", false) }

    override fun onCreate() {
        super.onCreate()
        instance = this
        QuickStepContract.sRecentsDisabled = !recentsEnabled
        Flowerpot.Manager.getInstance(this)
        registerActivityLifecycleCallbacks(activityHandler)
        // SystemUI starts this process for TouchInteractionService, which is direct boot aware,
        // before the user unlocks. Preferences live in credential encrypted storage until then.
        LockedUserState.get(this).runOnUserUnlocked(::onUserUnlocked)
    }

    private fun onUserUnlocked() {
        val pref2 = PreferenceManager2.getInstance(this)
        FeatureFlagsImpl.sAllAppsSheetForHandheldSupplier = java.util.function.BooleanSupplier {
            pref2.allAppsSheetForHandheld.firstCached(pref2)
        }
        // Device profiles built before this point (the process starts for TouchInteractionService
        // before unlock) saw the flag as false. Rebuild them when the sheet is on, or All Apps
        // keeps the full-screen shift range and padding under a sheet layout.
        if (pref2.allAppsSheetForHandheld.firstCached(pref2)) {
            InvariantDeviceProfile.INSTANCE.get(this).onPreferencesChanged(this)
        }
        ExpressiveUpdateScheduler.ensureScheduled(this)
    }

    // "clock" in Settings.Secure icon_blacklist is also how the system's own Status bar setting
    // hides the clock. Remember whether this launcher added it, and only ever take back its
    // own: otherwise every launcher start (the preference's first value is "off") brought back
    // a clock the user had hidden in Settings.
    private val clockPrefs by unsafeLazy { getSharedPreferences(CLOCK_PREFS, MODE_PRIVATE) }

    fun hideClockInStatusBar() {
        if (!isRecentsEnabled) return
        try {
            val currentBlacklist = Settings.Secure.getString(contentResolver, "icon_blacklist") ?: ""
            if (currentBlacklist.split(",").contains("clock")) return
            val newBlacklist = currentBlacklist.split(",").filter { it.isNotEmpty() }.plus("clock").joinToString(",")
            Settings.Secure.putString(contentResolver, "icon_blacklist", newBlacklist)
            clockPrefs.edit().putBoolean(KEY_WE_HID_CLOCK, true).apply()
        } catch (e: Exception) {
            Log.w(TAG, "Unable to hide status bar clock", e)
        }
    }

    fun restoreClockInStatusBar() {
        if (!isRecentsEnabled) return
        try {
            if (!clockPrefs.getBoolean(KEY_WE_HID_CLOCK, false)) return
            val currentBlacklist = Settings.Secure.getString(contentResolver, "icon_blacklist") ?: ""
            val newBlacklist = currentBlacklist.split(",").filter { it != "clock" }.joinToString(",")
            Settings.Secure.putString(contentResolver, "icon_blacklist", newBlacklist)
            clockPrefs.edit().putBoolean(KEY_WE_HID_CLOCK, false).apply()
        } catch (e: Exception) {
            Log.w(TAG, "Unable to restore status bar clock", e)
        }
    }

    fun restart(recreateLauncher: Boolean = true) {
        if (recreateLauncher) {
            activityHandler.finishAll()
        } else {
            restartLauncher(this)
        }
    }

    fun renameRestoredDb(dbName: String) {
        LawnchairBackup.renameRestoredDbFile(this, dbName)
    }

    fun migrateDbName(dbName: String) {
        val dbFile = getDatabasePath(dbName)
        if (dbFile.exists()) return
        val prefs = PreferenceManager.INSTANCE.get(this)
        val dbJournalFile = getJournalFile(dbFile)
        val oldDbSlot = prefs.sp.getString("pref_currentDbSlot", "a")
        val oldDbName = if (oldDbSlot == "a") "launcher.db" else "launcher.db_b"
        val oldDbFile = getDatabasePath(oldDbName)
        val oldDbJournalFile = getJournalFile(oldDbFile)
        if (oldDbFile.exists()) {
            dbFile.parentFile?.mkdirs()
            LawnchairBackup.deleteSqliteSidecars(dbFile)
            oldDbFile.copyTo(dbFile, overwrite = true)
            if (oldDbJournalFile.exists()) {
                oldDbJournalFile.copyTo(dbJournalFile, overwrite = true)
            }
            for (suffix in arrayOf("-wal", "-shm")) {
                val oldSidecar = File(oldDbFile.parentFile, "${oldDbFile.name}$suffix")
                if (oldSidecar.exists()) {
                    oldSidecar.copyTo(File(dbFile.parentFile, "${dbFile.name}$suffix"), overwrite = true)
                    oldSidecar.delete()
                }
            }
            oldDbFile.delete()
            if (oldDbJournalFile.exists()) {
                oldDbJournalFile.delete()
            }
        }
    }

    fun cleanUpDatabases(activeDbName: String) {
        val dbFile = getDatabasePath(activeDbName)
        dbFile?.parentFile?.listFiles()?.forEach { file ->
            val name = file.name
            // Use the open helper's database name, not a freshly recalculated grid name. During
            // first launch those can briefly differ; deleting the helper's open file makes SQLite
            // reject its next write with SQLITE_READONLY_DBMOVED.
            if (shouldDeleteLauncherDatabaseFile(name, activeDbName)) {
                file.delete()
            }
        }
    }

    private fun getJournalFile(file: File): File = File(file.parentFile, "${file.name}-journal")

    private fun getSystemUiBoolean(resName: String, fallback: Boolean): Boolean {
        val systemUiPackage = "com.android.systemui"
        return try {
            val res = packageManager.getResourcesForApplication(systemUiPackage)

            @SuppressLint("DiscouragedApi")
            val resId = res.getIdentifier(resName, "bool", systemUiPackage)
            if (resId == 0) {
                fallback
            } else {
                res.getBoolean(resId)
            }
        } catch (e: PackageManager.NameNotFoundException) {
            Log.w(TAG, "SystemUI package unavailable for $resName", e)
            fallback
        } catch (e: android.content.res.Resources.NotFoundException) {
            Log.w(TAG, "SystemUI bool resource not found: $resName", e)
            fallback
        }
    }

    private val activityHandler = object : ActivityLifecycleCallbacks {
        private val activities = HashSet<Activity>()
        var foregroundActivity: Activity? = null
            private set

        val launcher: LawnchairLauncher?
            get() = activities.filterIsInstance<LawnchairLauncher>().firstOrNull()

        fun finishAll() {
            HashSet(activities).forEach { it.finish() }
        }

        override fun onActivityPaused(activity: Activity) {}

        override fun onActivityResumed(activity: Activity) {
            foregroundActivity = activity
        }

        override fun onActivityStarted(activity: Activity) {}

        override fun onActivityDestroyed(activity: Activity) {
            if (activity == foregroundActivity) foregroundActivity = null
            activities.remove(activity)
        }

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

        override fun onActivityStopped(activity: Activity) {}

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            activities.add(activity)
        }
    }

    private fun checkRecentsComponent(): Boolean {
        @SuppressLint("DiscouragedApi")
        val resId = resources.getIdentifier("config_recentsComponentName", "string", "android")
        if (resId == 0) {
            Log.d(TAG, "config_recentsComponentName not found, disabling recents")
            return false
        }

        val recentsComponent = ComponentName.unflattenFromString(resources.getString(resId))
        if (recentsComponent == null) {
            Log.d(TAG, "config_recentsComponentName is empty, disabling recents")
            return false
        }

        val isRecentsComponent = recentsComponent.packageName == packageName &&
            recentsComponent.className == RecentsActivity::class.java.name
        if (!isRecentsComponent) {
            Log.d(TAG, "config_recentsComponentName ($recentsComponent) is not Lawnchair, disabling recents")
            return false
        }

        val hasTaskPrivilege = checkSelfPermission("android.permission.MANAGE_ACTIVITY_TASKS") ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!hasTaskPrivilege) {
            Log.w(TAG, "MANAGE_ACTIVITY_TASKS is not granted; disabling recents")
            return false
        }

        return true
    }

    fun isAccessibilityServiceBound(): Boolean = accessibilityService != null

    fun performGlobalAction(action: Int): Boolean {
        return accessibilityService?.performGlobalAction(action) ?: run {
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .let(::startActivity)
            false
        }
    }

    companion object {
        private const val TAG = "LawnchairApp"

        @JvmStatic
        lateinit var instance: LawnchairApp
            private set

        @JvmStatic
        val isRecentsEnabled: Boolean get() = instance.recentsEnabled
        private const val CLOCK_PREFS = "expressive_status_bar_clock"
        private const val KEY_WE_HID_CLOCK = "launcher_hid_clock"

        @JvmStatic
        val isAtleastT: Boolean get() = instance.isAtleastT

        @JvmStatic
        val launcher: LawnchairLauncher? get() = instance.activityHandler.launcher

        @OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)
        fun Launcher.showQuickstepWarningIfNecessary() {
            val launcher = this
            if (!lawnchairApp.isRecentsComponent || isRecentsEnabled) return
            ComposeBottomSheet.show(this) {
                ModalBottomSheetContent(
                    title = { Text(text = stringResource(id = R.string.quickstep_incompatible)) },
                    text = {
                        val description = stringResource(
                            id = R.string.quickstep_unsupported_description,
                            stringResource(id = R.string.derived_app_name),
                            Build.VERSION.RELEASE,
                        )
                        Text(text = description)
                    },
                    buttons = {
                        OutlinedButton(
                            onClick = {
                                openAppInfo(launcher)
                                close(true)
                            },
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Text(text = stringResource(id = R.string.app_info_drop_target_label))
                        }
                        Spacer(modifier = Modifier.requiredWidth(8.dp))
                        Button(
                            onClick = { close(true) },
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Text(text = stringResource(id = android.R.string.ok))
                        }
                    },
                )
            }
        }

        fun getUriForFile(context: Context, file: File): Uri {
            return FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.fileprovider", file)
        }
    }
}

internal fun shouldDeleteLauncherDatabaseFile(fileName: String, activeDbName: String): Boolean = fileName.startsWith("launcher") &&
    fileName != activeDbName &&
    !fileName.startsWith("$activeDbName-")

val Context.lawnchairApp get() = applicationContext as LawnchairApp
