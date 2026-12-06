package app.lawnchair.ui.popup

import android.annotation.SuppressLint
import android.app.AppGlobals
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.SuspendDialogInfo
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.UserHandle
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import app.lawnchair.LawnchairLauncher
import app.lawnchair.override.CustomizeAppDialog
import app.lawnchair.override.CustomizeShortcutDialog
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.ui.ModalBottomSheetContent
import app.lawnchair.ui.preferences.PreferenceActivity
import app.lawnchair.ui.preferences.navigation.AppDrawerAppListToFolder
import app.lawnchair.views.ComposeBottomSheet
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.BubbleTextView
import com.android.launcher3.LauncherSettings
import com.android.launcher3.LauncherSettings.Favorites.ITEM_TYPE_APPLICATION
import com.android.launcher3.LauncherSettings.Favorites.ITEM_TYPE_DEEP_SHORTCUT
import com.android.launcher3.LauncherSettings.Favorites.ITEM_TYPE_SHORTCUT
import com.android.launcher3.LauncherSettings.Favorites.ITEM_TYPE_TASK
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.graphics.ThemeManager
import com.android.launcher3.icons.LauncherIcons
import com.android.launcher3.logging.StatsLogManager
import com.android.launcher3.model.data.AppInfo as ModelAppInfo
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.model.data.WorkspaceItemInfo
import com.android.launcher3.popup.SystemShortcut
import com.android.launcher3.shortcuts.ShortcutKey
import com.android.launcher3.shortcuts.ShortcutRequest
import com.android.launcher3.util.ApplicationInfoWrapper
import com.android.launcher3.util.ComponentKey
import com.android.launcher3.util.PackageManagerHelper
import com.android.launcher3.views.ActivityContext
import com.android.launcher3.views.OptionsPopupView
import com.android.launcher3.views.Snackbar
import java.net.URISyntaxException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class LawnchairShortcut {

    companion object {

        fun showAppDrawerFolderPopup(
            launcher: LawnchairLauncher,
            folderIcon: FolderIcon,
        ): Boolean {
            val folderId = folderIcon.mInfo.id
            if (folderId == ItemInfo.NO_ID) return false

            val bounds = Rect()
            launcher.dragLayer.getDescendantRectRelativeToSelf(folderIcon, bounds)
            // Unlike regular app, folder does not have any code that would allow it to be showing
            // any popup we have to create our own.
            //
            // In the future we should perhaps move this entire code to a dedicated file like
            // LawnchairFolderShortcut.kt
            return OptionsPopupView.show<LawnchairLauncher>(
                launcher,
                RectF(bounds),
                listOf(
                    OptionsPopupView.OptionItem(
                        launcher,
                        R.string.edit_folder,
                        R.drawable.ic_edit,
                        StatsLogManager.LauncherEvent.IGNORE,
                    ) {
                        launcher.startActivity(
                            PreferenceActivity.createIntent(
                                launcher,
                                AppDrawerAppListToFolder(folderId),
                            ),
                        )
                        true
                    },
                ),
                true,
            ) != null
        }

        val CUSTOMIZE =
            SystemShortcut.Factory { activity: LawnchairLauncher, itemInfo, originalView ->
                val prefs2 = PreferenceManager2.getInstance(activity)
                if (prefs2.lockHomeScreen.firstCached(prefs2)) {
                    null
                } else if (itemInfo is ModelAppInfo || itemInfo.itemType == ITEM_TYPE_APPLICATION) {
                    getAppInfo(activity, itemInfo)?.let { Customize(activity, it, itemInfo, originalView) }
                } else if (itemInfo is WorkspaceItemInfo &&
                    (itemInfo.itemType == ITEM_TYPE_DEEP_SHORTCUT || itemInfo.itemType == ITEM_TYPE_SHORTCUT)
                ) {
                    CustomizeShortcut(activity, itemInfo, originalView)
                } else {
                    null
                }
            }

        private fun getAppInfo(launcher: LawnchairLauncher, itemInfo: ItemInfo): ModelAppInfo? {
            if (itemInfo is ModelAppInfo) return itemInfo
            if (itemInfo.itemType != ITEM_TYPE_APPLICATION) return null
            val key = ComponentKey(itemInfo.targetComponent, itemInfo.user)
            return launcher.appsView.appsStore.getApp(key)
        }

        val UNINSTALL =
            SystemShortcut.Factory { activity: ActivityContext, itemInfo: ItemInfo, view: View ->
                val prefs2 = PreferenceManager2.INSTANCE.get(activity.asContext())
                if (prefs2.lockHomeScreen.firstCached(prefs2)) {
                    return@Factory null
                }
                if (itemInfo.targetComponent == null) {
                    return@Factory null
                }
                if (ApplicationInfoWrapper(
                        activity.asContext(),
                        itemInfo.targetComponent!!.packageName,
                        itemInfo.user,
                    ).isSystem()
                ) {
                    return@Factory null
                }
                UnInstall(activity, itemInfo, view)
            }

        private val SUPPORTED_STORES = setOf(
            "com.android.vending",
            "com.aurora.store",
            "org.fdroid.fdroid",
            "org.gdroid.gdroid",
            "com.looker.droidify",
            "com.github.librecaptcha.apps.fdroidclient",
        )

        val OPEN_IN_STORE =
            SystemShortcut.Factory { activity: ActivityContext, itemInfo: ItemInfo, originalView: View ->
                if (itemInfo.itemType != ITEM_TYPE_APPLICATION) return@Factory null
                val packageName = itemInfo.targetComponent?.packageName ?: return@Factory null
                val context = activity.asContext()
                val installer = PackageManagerHelper.INSTANCE.get(context)
                    .getAppInstallerPackage(packageName) ?: return@Factory null
                if (installer !in SUPPORTED_STORES) return@Factory null
                OpenInStore(activity, itemInfo, originalView, packageName, installer)
            }

        /** One-tap "Hide" for apps long-pressed in the app drawer (community request TG-003). */
        val HIDE_APP =
            SystemShortcut.Factory { activity: LawnchairLauncher, itemInfo: ItemInfo, originalView: View ->
                val prefs2 = PreferenceManager2.getInstance(activity)
                if (!canHideFromDrawer(itemInfo, prefs2.lockHomeScreen.firstCached(prefs2))) {
                    return@Factory null
                }
                HideApp(activity, itemInfo, originalView)
            }

        private val DRAWER_CONTAINERS = setOf(
            LauncherSettings.Favorites.CONTAINER_ALL_APPS,
            LauncherSettings.Favorites.CONTAINER_ALL_APPS_PREDICTION,
        )

        /** Only real apps opened from the drawer can be hidden, and never while Home is locked. */
        @JvmStatic
        fun canHideFromDrawer(itemInfo: ItemInfo, homeLocked: Boolean): Boolean = !homeLocked &&
            itemInfo.itemType == ITEM_TYPE_APPLICATION &&
            itemInfo.targetComponent != null &&
            itemInfo.container in DRAWER_CONTAINERS

        val PAUSE_APPS = SystemShortcut.Factory { activity: LawnchairLauncher, itemInfo: ItemInfo, originalView: View ->
            val targetCmp = itemInfo.targetComponent
            val packageName = targetCmp?.packageName ?: return@Factory null

            if (ApplicationInfoWrapper(
                    activity.asContext(),
                    packageName,
                    itemInfo.user,
                ).isSuspended()
            ) {
                return@Factory null
            }

            PauseApps(activity, itemInfo, originalView)
        }

        private const val SANDBOX_PACKAGE = "com.android.axion.sandbox"
        private const val SANDBOX_MAIN_ACTIVITY = "com.android.axion.sandbox.MainActivity"

        @JvmStatic
        fun createSandboxAppLockIntent(targetPackage: String? = null): Intent {
            val intent = Intent(Intent.ACTION_MAIN)
                .setClassName(SANDBOX_PACKAGE, SANDBOX_MAIN_ACTIVITY)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            if (!targetPackage.isNullOrEmpty()) {
                intent.putExtra("package_name", targetPackage)
            }
            return intent
        }

        @JvmStatic
        fun isSandboxAppLockAvailable(context: Context): Boolean =
            context.packageManager.resolveActivity(createSandboxAppLockIntent(), 0) != null

        val APP_LOCK = SystemShortcut.Factory { activity: LawnchairLauncher, itemInfo: ItemInfo, originalView: View ->
            if (itemInfo.itemType != ITEM_TYPE_APPLICATION) return@Factory null
            val packageName = itemInfo.targetComponent?.packageName ?: return@Factory null
            if (!isSandboxAppLockAvailable(activity)) return@Factory null
            AppLock(activity, itemInfo, originalView, packageName)
        }
    }

    class AppLock(
        target: LawnchairLauncher,
        itemInfo: ItemInfo,
        originalView: View,
        private val packageName: String,
    ) : SystemShortcut<LawnchairLauncher>(
        R.drawable.ic_lock,
        R.string.action_app_lock,
        target,
        itemInfo,
        originalView,
    ) {
        override fun onClick(view: View) {
            AbstractFloatingView.closeAllOpenViews(mTarget)
            mTarget.startActivitySafely(view, createSandboxAppLockIntent(packageName), null)
        }
    }

    class HideApp(
        target: LawnchairLauncher,
        itemInfo: ItemInfo,
        originalView: View,
    ) : SystemShortcut<LawnchairLauncher>(
        R.drawable.ic_visibility_off,
        R.string.action_hide_app,
        target,
        itemInfo,
        originalView,
    ) {
        override fun onClick(view: View) {
            val launcher = mTarget
            val key = ComponentKey(mItemInfo.targetComponent, mItemInfo.user).toString()
            val label = mItemInfo.title ?: ""
            val hiddenApps = PreferenceManager2.getInstance(launcher).hiddenApps
            AbstractFloatingView.closeAllOpenViews(launcher)
            launcher.lifecycleScope.launch {
                hiddenApps.set(hiddenApps.get().first() + key)
                Snackbar.show(
                    launcher,
                    launcher.getString(R.string.app_hidden_from_drawer, label),
                    R.string.undo,
                    null,
                ) {
                    launcher.lifecycleScope.launch { hiddenApps.set(hiddenApps.get().first() - key) }
                }
            }
        }
    }

    class Customize(
        private val launcher: LawnchairLauncher,
        private val appInfo: ModelAppInfo,
        itemInfo: ItemInfo,
        originalView: View,
    ) : SystemShortcut<LawnchairLauncher>(R.drawable.ic_edit, R.string.action_customize, launcher, itemInfo, originalView) {

        override fun onClick(v: View) {
            val outObj = Array<Any?>(1) { null }
            var icon = Utilities.loadFullDrawableWithoutTheme(launcher, appInfo, 0, 0, outObj)
            if (mItemInfo.screenId != NO_ID && Utilities.ATLEAST_T) {
                val adaptiveIcon = icon as? AdaptiveIconDrawable
                    ?: LauncherIcons.obtain(launcher).use { it.wrapToAdaptiveIcon(icon) }
                if (adaptiveIcon != null) {
                    val themeController = ThemeManager.INSTANCE.get(launcher).themeController
                    themeController?.createThemedAdaptiveIcon(
                        launcher,
                        adaptiveIcon,
                        appInfo.bitmap,
                    )?.let {
                        icon = it
                    }
                }
            }
            val launcherActivityInfo = outObj[0] as LauncherActivityInfo?
            if (launcherActivityInfo != null) {
                val defaultTitle = launcherActivityInfo.label.toString()

                AbstractFloatingView.closeAllOpenViews(launcher)
                ComposeBottomSheet.show(
                    context = launcher,
                    contentPaddings = PaddingValues(bottom = 64.dp),
                ) {
                    CustomizeAppDialog(
                        icon = icon,
                        defaultTitle = defaultTitle,
                        componentKey = appInfo.toComponentKey(),
                    ) { close(true) }
                }
            } else {
                Toast.makeText(launcher, R.string.activity_not_found, Toast.LENGTH_SHORT).show()
                AbstractFloatingView.closeAllOpenViews(launcher)
            }
        }
    }

    class CustomizeShortcut(
        private val launcher: LawnchairLauncher,
        private val shortcutItem: WorkspaceItemInfo,
        originalView: View,
    ) : SystemShortcut<LawnchairLauncher>(
        R.drawable.ic_edit,
        R.string.action_customize,
        launcher,
        shortcutItem,
        originalView,
    ) {
        override fun onClick(v: View) {
            val icon: Drawable = (mOriginalView as? BubbleTextView)?.icon
                ?: (shortcutItem.bitmap?.icon?.let { BitmapDrawable(launcher.resources, it) })
                ?: launcher.packageManager.defaultActivityIcon

            val componentKey: ComponentKey
            val defaultTitle: String

            if (shortcutItem.itemType == ITEM_TYPE_DEEP_SHORTCUT) {
                val sk = ShortcutKey.fromItemInfo(shortcutItem)
                val sis = try {
                    sk?.buildRequest(launcher)?.query(ShortcutRequest.ALL)
                } catch (t: Throwable) {
                    null
                }
                val si = sis?.firstOrNull()
                defaultTitle = si?.let { it.shortLabel ?: it.longLabel }?.toString()
                    ?: shortcutItem.title?.toString()
                    ?: ""
                componentKey = sk ?: ComponentKey(
                    ComponentName(shortcutItem.targetPackage ?: launcher.packageName, "shortcut_${shortcutItem.id}"),
                    shortcutItem.user,
                )
            } else {
                defaultTitle = shortcutItem.title?.toString() ?: ""
                componentKey = ComponentKey(
                    ComponentName(shortcutItem.targetPackage ?: launcher.packageName, "shortcut_${shortcutItem.id}"),
                    shortcutItem.user,
                )
            }

            AbstractFloatingView.closeAllOpenViews(launcher)
            ComposeBottomSheet.show(
                context = launcher,
                contentPaddings = PaddingValues(bottom = 64.dp),
            ) {
                CustomizeShortcutDialog(
                    icon = icon,
                    defaultTitle = defaultTitle,
                    componentKey = componentKey,
                    shortcutItem = shortcutItem,
                ) { close(true) }
            }
        }
    }

    class PauseApps(
        target: LawnchairLauncher,
        itemInfo: ItemInfo,
        originalView: View,
    ) : SystemShortcut<LawnchairLauncher>(
        R.drawable.ic_hourglass_top,
        R.string.paused_apps_drop_target_label,
        target,
        itemInfo,
        originalView,
    ) {
        @OptIn(ExperimentalMaterial3ExpressiveApi::class)
        @SuppressLint("NewApi")
        override fun onClick(view: View) {
            val context = view.context
            val packageName = mItemInfo.targetComponent?.packageName.orEmpty()
            val appLabel = mItemInfo.title?.toString()?.takeIf { it.isNotBlank() }
                ?: runCatching {
                    val pm = context.packageManager
                    pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
                }.getOrDefault(packageName)
            AbstractFloatingView.closeAllOpenViews(mTarget)
            ComposeBottomSheet.show(mTarget) {
                ModalBottomSheetContent(
                    title = {
                        Text(text = stringResource(R.string.pause_apps_dialog_title, appLabel))
                    },
                    text = {
                        Text(text = stringResource(R.string.pause_apps_dialog_message, appLabel))
                    },
                    buttons = {
                        OutlinedButton(
                            onClick = { close(true) },
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Text(text = stringResource(android.R.string.cancel))
                        }
                        Spacer(modifier = Modifier.requiredWidth(8.dp))
                        Button(
                            onClick = {
                                try {
                                    AppGlobals.getPackageManager().setPackagesSuspendedAsUser(
                                        arrayOf(packageName),
                                        true, null, null,
                                        SuspendDialogInfo.Builder()
                                            .setIcon(R.drawable.ic_hourglass_top)
                                            .setTitle(R.string.paused_apps_dialog_title)
                                            .setMessage(R.string.paused_apps_dialog_message)
                                            .setNeutralButtonAction(SuspendDialogInfo.BUTTON_ACTION_UNSUSPEND)
                                            .build(),
                                        0,
                                        context.opPackageName,
                                        context.userId,
                                        mItemInfo.user.identifier,
                                    )
                                } catch (e: Throwable) {
                                    Log.e("LawnchairShortcut", "Failed to pause app", e)
                                }
                                close(true)
                            },
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Text(text = stringResource(R.string.pause))
                        }
                    },
                )
            }
        }
    }

    class UnInstall(private var target: ActivityContext?, private var itemInfo: ItemInfo?, originalView: View?) :
        SystemShortcut<ActivityContext>(
            R.drawable.ic_uninstall_no_shadow,
            R.string.uninstall_drop_target_label,
            target,
            itemInfo,
            originalView,
        ) {

        /**
         * @return the component name that should be uninstalled or null.
         */
        private fun getUninstallTarget(item: ItemInfo?, context: Context): ComponentName? {
            var intent: Intent? = null
            var user: UserHandle? = null
            if (item != null &&
                (item.itemType == ITEM_TYPE_APPLICATION || item.itemType == ITEM_TYPE_TASK)
            ) {
                intent = item.intent
                user = item.user
            }
            if (intent != null) {
                val info: LauncherActivityInfo? =
                    context.getSystemService(LauncherApps::class.java)
                        ?.resolveActivity(intent, user)
                if (info != null && (info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) == 0) {
                    return info.componentName
                }
            }
            return null
        }

        override fun onClick(view: View) {
            val cn = getUninstallTarget(itemInfo, view.context)
            if (cn == null) {
                // System applications cannot be installed. For now, show a toast explaining that.
                // We may give them the option of disabling apps this way.
                Toast.makeText(
                    view.context,
                    R.string.uninstall_system_app_text,
                    Toast.LENGTH_SHORT,
                ).show()
                return
            }
            try {
                val intent = Intent.parseUri(
                    view.context.getString(R.string.delete_package_intent),
                    0,
                )
                    .setData(
                        Uri.fromParts(
                            "package",
                            itemInfo?.targetComponent?.packageName,
                            itemInfo?.targetComponent?.className,
                        ),
                    )
                    .putExtra(Intent.EXTRA_USER, itemInfo?.user)
                target?.startActivitySafely(view, intent, itemInfo)
                AbstractFloatingView.closeAllOpenViews(target)
            } catch (e: URISyntaxException) {
                // Do nothing.
            }
        }
    }

    class OpenInStore(
        target: ActivityContext,
        itemInfo: ItemInfo,
        originalView: View,
        private val packageName: String,
        private val installerPackage: String,
    ) : SystemShortcut<ActivityContext>(
        R.drawable.ic_open_in_store,
        R.string.open_in_store_drop_target_label,
        target,
        itemInfo,
        originalView,
    ) {
        override fun onClick(v: View) {
            dismissTaskMenuView()
            val intent = buildIntent() ?: return
            mTarget.startActivitySafely(v, intent, mItemInfo)
        }

        private fun buildIntent(): Intent? {
            val uri = when (installerPackage) {
                "com.android.vending",
                "org.gdroid.gdroid",
                "com.aurora.store",
                -> "market://details?id=$packageName"

                "org.fdroid.fdroid" -> "https://f-droid.org/packages/$packageName/"

                "com.github.librecaptcha.apps.fdroidclient",
                "com.looker.droidify",
                -> "droidify://details?id=$packageName"

                else -> return null
            }
            return Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(installerPackage)
        }
    }
}
