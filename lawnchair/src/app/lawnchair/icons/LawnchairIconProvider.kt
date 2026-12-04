package app.lawnchair.icons

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.Intent.ACTION_DATE_CHANGED
import android.content.Intent.ACTION_PACKAGE_ADDED
import android.content.Intent.ACTION_PACKAGE_CHANGED
import android.content.Intent.ACTION_PACKAGE_REMOVED
import android.content.Intent.ACTION_TIMEZONE_CHANGED
import android.content.Intent.ACTION_TIME_CHANGED
import android.content.Intent.ACTION_TIME_TICK
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.ComponentInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageItemInfo
import android.content.res.Resources
import android.database.ContentObserver
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import android.util.ArrayMap
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import app.lawnchair.data.iconoverride.IconOverrideRepository
import app.lawnchair.icons.iconpack.IconPack
import app.lawnchair.icons.iconpack.IconPackProvider
import app.lawnchair.icons.picker.IconEntry
import app.lawnchair.icons.picker.IconType
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.util.Constants.LAWNICONS_PACKAGE_NAME
import app.lawnchair.util.MultiSafeCloseable
import app.lawnchair.util.isPackageInstalled
import app.lawnchair.util.requireSystemService
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherAppState
import com.android.launcher3.R
import com.android.launcher3.dagger.ApplicationContext
import com.android.launcher3.dagger.LauncherAppSingleton
import com.android.launcher3.graphics.ThemeManager
import com.android.launcher3.icons.ClockDrawableWrapper
import com.android.launcher3.icons.LauncherIconProvider
import com.android.launcher3.icons.LauncherIcons
import com.android.launcher3.util.ComponentKey
import com.android.launcher3.util.Executors
import com.android.launcher3.util.SafeCloseable
import java.util.concurrent.CopyOnWriteArraySet
import javax.inject.Inject
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser

@LauncherAppSingleton
class LawnchairIconProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    val themeManager: ThemeManager,
) : LauncherIconProvider(
    context,
    themeManager,
) {
    private val prefs = PreferenceManager.getInstance(context)
    private val themedIconsEnabled get() = prefs.themedIcons.get()

    private val iconPackPref = prefs.iconPackPackage
    private val themedIconSourcePref = prefs.themedIconPackPackage

    private val iconPackProvider = IconPackProvider.INSTANCE.get(context)
    private val overrideRepo = IconOverrideRepository.INSTANCE.get(context)

    private val iconPack
        get() = iconPackProvider.getIconPack(iconPackPref.get())?.apply { loadBlocking() }
    private val themedSourcePackage
        get() = themedIconSourcePackage(iconPackPref.get(), themedIconSourcePref.get())

    private val themeMapCache = ThemedIconMapCache<ThemeData>()
    private val themeEngineObserverLock = Any()
    private var themeEngineObserver: ThemeEngineIconPackObserver? = null
    private var themeEngineObserverRefs = 0

    val themeMap: Map<String, ThemeData>
        get() = themeMapCache.get(themedIconsEnabled, themedSourcePackage, ::loadThemedIconMap)

    val systemIconState = themeManager.iconState

    private fun resolveIconEntry(componentName: ComponentName, user: UserHandle): IconEntry? {
        val componentKey = ComponentKey(componentName, user)
        // first look for user-overridden icon
        val overrideItem = overrideRepo.overridesMap[componentKey]
        if (overrideItem != null) {
            return overrideItem.toIconEntry()
        }

        val iconPack = iconPack ?: return null
        // then look for dynamic calendar
        val calendarEntry = iconPack.getCalendar(componentName)
        if (calendarEntry != null) {
            return calendarEntry
        }
        // finally, look for normal icon
        return iconPack.getIcon(componentName)
    }

    /**
     * Resolves the launch component for icon-pack lookup.
     *
     * Avoid [android.content.pm.PackageManager.getLaunchIntentForPackage], which only sees the
     * current user — work/private profile apps would otherwise fall back to the system icon.
     * Prefer the real component from [ComponentInfo], then [LauncherApps] for the app's user.
     */
    private fun resolveComponentName(
        info: PackageItemInfo,
        appInfo: ApplicationInfo,
        user: UserHandle,
    ): ComponentName? {
        if (info is ComponentInfo && !info.name.isNullOrEmpty()) {
            return ComponentName(info.packageName ?: appInfo.packageName, info.name)
        }
        return resolveLaunchComponent(appInfo.packageName, user)
    }

    private fun resolveLaunchComponent(packageName: String, user: UserHandle): ComponentName? {
        return try {
            val launcherApps: LauncherApps = context.requireSystemService()
            launcherApps.getActivityList(packageName, user).firstOrNull()?.componentName
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to resolve launch component for $packageName user=$user", t)
            null
        }
    }

    override fun getIcon(
        info: PackageItemInfo,
        appInfo: ApplicationInfo,
        iconDpi: Int,
    ): Drawable {
        val packageName = appInfo.packageName
        val user = UserHandle.getUserHandleForUid(appInfo.uid)
        val componentName = resolveComponentName(info, appInfo, user)

        val explicitOverride = componentName?.let {
            overrideRepo.overridesMap[ComponentKey(it, user)]?.toIconEntry()
        }
        val iconEntry = explicitOverride ?: componentName?.let { resolveIconEntry(it, user) }
        val iconPackEntry = if (iconEntry?.type == IconType.Calendar) {
            iconEntry.resolveDynamicCalendar(getDay())
        } else {
            iconEntry
        }
        // Lawnicons is a monochrome source even when selected in the ordinary icon-pack tab.
        // A shared native base lets Home-only keep the drawer in the app's original colors.
        // Individually chosen overrides remain intentional artwork on both surfaces.
        val iconPackIcon = iconPackEntry
            ?.takeIf {
                explicitOverride != null || unthemedIconPackPackage(it.packPackageName).isNotEmpty() ||
                    it.packPackageName.isEmpty()
            }
            ?.let { iconPackProvider.getDrawable(it, iconDpi, user) }
        val baseIcon = iconPackIcon ?: super.getIcon(info, appInfo, iconDpi)
        // A photo the user chose stays a photo; theming would swap in the app's monochrome icon.
        if (!themedIconsEnabled || baseIcon is ClockDrawableWrapper || explicitOverride?.type == IconType.Image) {
            return baseIcon
        }

        val themeData = getThemeDataForPackage(packageName)
        val overrideMonochrome = if (explicitOverride?.packPackageName == LAWNICONS_PACKAGE_NAME) {
            (iconPackIcon as? AdaptiveIconDrawable)?.let { it.monochromeCompat() ?: it.foreground } ?: iconPackIcon
        } else {
            null
        }
        val monochrome = overrideMonochrome ?: when (packageName) {
            mCalendar?.packageName -> {
                // Calendar theme maps can be arrays; the platform resolves today's entry.
                (loadCalendarDrawable(iconDpi, themeData) as? AdaptiveIconDrawable)?.monochromeCompat()
                    ?: themeData?.loadPaddedDrawable()
            }

            mClock?.packageName -> {
                ClockDrawableWrapper.forPackage(mContext, packageName, iconDpi)?.monochrome
                    ?: ThemeData(context.resources, R.drawable.themed_icon_static_clock).loadPaddedDrawable()
            }

            else -> themeData?.loadPaddedDrawable()
        } ?: (baseIcon as? AdaptiveIconDrawable)?.monochromeCompat()

        return if (monochrome == null) baseIcon else ThemedIconLayer(baseIcon, monochrome)
    }

    private fun AdaptiveIconDrawable.monochromeCompat(): Drawable? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) monochrome else null

    override fun getStateForApp(info: ApplicationInfo?): String {
        val base = super.getStateForApp(info)
        val overrideState = if (info != null) {
            val user = UserHandle.getUserHandleForUid(info.uid)
            overrideRepo.getPackageOverrideState(info.packageName, user)
        } else {
            ""
        }
        return "$base|lc:2:" +
            "ip=${iconPackPref.get()}," +
            "tip=${themedIconSourcePref.get()}," +
            "ti=${prefs.themedIcons.get()}," +
            "dti=${prefs.drawerThemedIcons.get()}," +
            "fm=${prefs.forceIconMonochrome.get()}," +
            "tb=${prefs.tintIconPackBackgrounds.get()}," +
            "ov=$overrideState"
    }

    override fun getThemeDataForPackage(packageName: String?): ThemeData? {
        return themeMap[packageName]
    }

    override fun getThemedIconMap(): MutableMap<String, ThemeData> = loadThemedIconMap(themedSourcePackage)

    private fun loadThemedIconMap(sourcePackage: String): MutableMap<String, ThemeData> {
        val themedIconMap = ArrayMap<String, ThemeData>()

        fun ArrayMap<String, ThemeData>.updateFromResources(
            resources: Resources,
            packageName: String,
        ) {
            try {
                @SuppressLint("DiscouragedApi")
                val xmlId = resources.getIdentifier("grayscale_icon_map", "xml", packageName)
                if (xmlId != 0) {
                    val parser = resources.getXml(xmlId)
                    val depth = parser.depth
                    var type: Int
                    while (
                        (
                            parser.next()
                                .also { type = it } != XmlPullParser.END_TAG || parser.depth > depth
                            ) &&
                        type != XmlPullParser.END_DOCUMENT
                    ) {
                        if (type != XmlPullParser.START_TAG) continue
                        if (TAG_ICON == parser.name) {
                            val pkg = parser.getAttributeValue(null, ATTR_PACKAGE)
                            val iconId = parser.getAttributeResourceValue(null, ATTR_DRAWABLE, 0)
                            if (iconId != 0 && pkg.isNotEmpty()) {
                                this[pkg] = ThemeData(resources, iconId)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Unable to parse icon map.", e)
            }
        }

        // first, get Lawnchair's internal grayscale icon map
        themedIconMap.updateFromResources(
            resources = context.resources,
            packageName = context.packageName,
        )

        if (context.packageManager.isPackageInstalled(packageName = sourcePackage)) {
            // get the grayscale icon map of the supported icon pack
            themedIconMap.updateFromResources(
                resources = context.packageManager.getResourcesForApplication(sourcePackage),
                packageName = sourcePackage,
            )
        }

        return themedIconMap
    }

    override fun registerIconChangeListener(
        callback: IconChangeListener,
        handler: Handler,
    ): SafeCloseable {
        return MultiSafeCloseable().apply {
            add(super.registerIconChangeListener(callback, handler))
            add(IconPackChangeReceiver(context, handler, callback))
            add(LawniconsChangeReceiver(context, handler))
            add(acquireThemeEngineIconPackObserver(handler))
        }
    }

    private fun acquireThemeEngineIconPackObserver(handler: Handler): SafeCloseable {
        synchronized(themeEngineObserverLock) {
            if (themeEngineObserver == null) {
                themeEngineObserver = ThemeEngineIconPackObserver(context, handler)
            }
            themeEngineObserverRefs++
        }
        var released = false
        return SafeCloseable {
            synchronized(themeEngineObserverLock) {
                if (released) return@SafeCloseable
                released = true
                themeEngineObserverRefs = (themeEngineObserverRefs - 1).coerceAtLeast(0)
                if (themeEngineObserverRefs == 0) {
                    themeEngineObserver?.close()
                    themeEngineObserver = null
                }
            }
        }
    }

    private inner class IconPackChangeReceiver(
        private val context: Context,
        private val handler: Handler,
        private val callback: IconChangeListener,
    ) : SafeCloseable {

        private var calendarAndClockChangeReceiver: CalendarAndClockChangeReceiver? = null
            set(value) {
                field?.close()
                field = value
            }
        private var iconState = themeManager.iconState
        private val iconPackPref = PreferenceManager.getInstance(context).iconPackPackage
        private val themedIconPackPref = PreferenceManager.getInstance(context).themedIconPackPackage
        private var lastIconPack = iconPackPref.get()
        private var lastThemedIconPack = themedIconPackPref.get()

        private val subscription = iconPackPref.subscribeChanges {
            val newState = themeManager.iconState
            val newPack = iconPackPref.get()
            if (iconState != newState || lastIconPack != newPack) {
                iconState = newState
                lastIconPack = newPack
                updateSystemState()
                recreateCalendarAndClockChangeReceiver()
            }
        }
        private val themedIconSubscription = themedIconPackPref.subscribeChanges {
            val newState = themeManager.iconState
            val newThemedPack = themedIconPackPref.get()
            if (iconState != newState || lastThemedIconPack != newThemedPack) {
                iconState = newState
                lastThemedIconPack = newThemedPack
                updateSystemState()
                recreateCalendarAndClockChangeReceiver()
            }
        }

        init {
            recreateCalendarAndClockChangeReceiver()
        }

        private fun recreateCalendarAndClockChangeReceiver() {
            val iconPack = IconPackProvider.INSTANCE.get(context).getIconPack(iconPackPref.get())
            calendarAndClockChangeReceiver = if (iconPack != null) {
                CalendarAndClockChangeReceiver(context, handler, iconPack, callback)
            } else {
                null
            }
        }

        override fun close() {
            calendarAndClockChangeReceiver = null
            subscription.close()
            themedIconSubscription.close()
        }
    }

    private class CalendarAndClockChangeReceiver(
        private val context: Context,
        private val handler: Handler,
        private val iconPack: IconPack,
        private val callback: IconChangeListener,
    ) : SafeCloseable {

        @Volatile
        private var closed = false
        private var hasClocks = false
        private var hasCalendars = false
        private var baseRegistered = false
        private var timeTickRegistered = false

        private val baseReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    ACTION_TIMEZONE_CHANGED, ACTION_TIME_CHANGED -> {
                        if (hasClocks) notifyClocks(context)
                        if (hasCalendars) notifyCalendars(context)
                    }

                    ACTION_DATE_CHANGED -> {
                        if (hasCalendars) notifyCalendars(context)
                    }
                }
            }
        }

        private val timeTickReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == ACTION_TIME_TICK && hasClocks) {
                    notifyClocks(context)
                }
            }
        }

        private val visibilityListener: (Boolean) -> Unit = { visible ->
            handler.post {
                if (!closed && hasClocks) {
                    updateTimeTickRegistration(visible)
                    if (visible) {
                        notifyClocks(context)
                    }
                }
            }
        }

        init {
            handler.post {
                if (closed) return@post
                iconPack.loadBlocking()
                if (closed) return@post
                hasClocks = iconPack.getClocks().isNotEmpty()
                hasCalendars = iconPack.getCalendars().isNotEmpty()
                if (!hasClocks && !hasCalendars) return@post

                val filter = IntentFilter().apply {
                    addAction(ACTION_TIMEZONE_CHANGED)
                    addAction(ACTION_TIME_CHANGED)
                    if (hasCalendars) {
                        addAction(ACTION_DATE_CHANGED)
                    }
                }
                ContextCompat.registerReceiver(
                    context,
                    baseReceiver,
                    filter,
                    null,
                    handler,
                    ContextCompat.RECEIVER_EXPORTED,
                )
                baseRegistered = true

                if (hasClocks) {
                    visibilityListeners.add(visibilityListener)
                    updateTimeTickRegistration(launcherVisible)
                }
            }
        }

        private fun updateTimeTickRegistration(shouldRegister: Boolean) {
            if (shouldRegister && !timeTickRegistered && !closed) {
                ContextCompat.registerReceiver(
                    context,
                    timeTickReceiver,
                    IntentFilter(ACTION_TIME_TICK),
                    null,
                    handler,
                    ContextCompat.RECEIVER_EXPORTED,
                )
                timeTickRegistered = true
            } else if (!shouldRegister && timeTickRegistered) {
                runCatching { context.unregisterReceiver(timeTickReceiver) }
                timeTickRegistered = false
            }
        }

        private fun notifyClocks(context: Context) {
            context.getSystemService<UserManager>()?.userProfiles?.forEach { user ->
                iconPack.getClocks().forEach { componentName ->
                    callback.onAppIconChanged(componentName.packageName, user)
                }
            }
        }

        private fun notifyCalendars(context: Context) {
            context.getSystemService<UserManager>()?.userProfiles?.forEach { user ->
                iconPack.getCalendars().forEach { componentName ->
                    callback.onAppIconChanged(componentName.packageName, user)
                }
            }
        }

        override fun close() {
            closed = true
            visibilityListeners.remove(visibilityListener)
            handler.post {
                if (timeTickRegistered) {
                    runCatching { context.unregisterReceiver(timeTickReceiver) }
                    timeTickRegistered = false
                }
                if (baseRegistered) {
                    runCatching { context.unregisterReceiver(baseReceiver) }
                    baseRegistered = false
                }
            }
        }
    }

    private inner class LawniconsChangeReceiver(
        private val context: Context,
        handler: Handler,
    ) : BroadcastReceiver(),
        SafeCloseable {

        init {
            val filter = IntentFilter(ACTION_PACKAGE_ADDED)
            filter.addAction(ACTION_PACKAGE_CHANGED)
            filter.addAction(ACTION_PACKAGE_REMOVED)
            filter.addDataScheme("package")
            // The selected source can change after this receiver is registered.
            // Filter the package in onReceive instead of pinning an old source in the filter.
            ContextCompat.registerReceiver(
                context,
                this,
                filter,
                null,
                handler,
                ContextCompat.RECEIVER_EXPORTED,
            )
        }

        override fun onReceive(context: Context, intent: Intent) {
            val changedPackage = intent.data?.schemeSpecificPart ?: return
            if (changedPackage == themedSourcePackage || changedPackage == LAWNICONS_PACKAGE_NAME) {
                themeMapCache.clear()
                updateSystemState()
            }
        }

        override fun close() {
            context.unregisterReceiver(this)
        }
    }

    /**
     * Bridges ExpressiveOS ThemeStore / ThemeEngine app icon pack selections stored in
     * `Settings.Secure.theme_engine_data` into ExpressiveLauncher's [PreferenceManager.iconPackPackage].
     */
    private inner class ThemeEngineIconPackObserver(
        private val context: Context,
        private val handler: Handler,
    ) : SafeCloseable {

        @Volatile
        private var closed = false
        private var observerRegistered = false
        private var receiverRegistered = false

        private val contentObserver = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                // Only apply when themes.icon_pack actually changed; unrelated category writes
                // (e.g. Wi-Fi or system overlay packs) share theme_engine_data.
                syncFromThemeEngine(forceApply = false)
            }
        }

        private val themeChangedReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val category = intent.getStringExtra(EXTRA_THEME_CATEGORY)
                if (category == CATEGORY_ICON_PACK) {
                    syncFromThemeEngine(forceApply = true)
                } else if (category.isNullOrEmpty()) {
                    syncFromThemeEngine(forceApply = false)
                }
            }
        }

        init {
            runCatching {
                val uri = Settings.Secure.getUriFor(SETTINGS_THEME_ENGINE_DATA)
                if (uri != null) {
                    context.contentResolver.registerContentObserver(uri, false, contentObserver)
                    observerRegistered = true
                }
            }.onFailure {
                Log.w(TAG, "Failed to register ThemeEngine settings observer", it)
            }

            runCatching {
                ContextCompat.registerReceiver(
                    context,
                    themeChangedReceiver,
                    IntentFilter(ACTION_THEME_ENGINE_CHANGED),
                    null,
                    handler,
                    ContextCompat.RECEIVER_EXPORTED,
                )
                receiverRegistered = true
            }.onFailure {
                Log.w(TAG, "Failed to register ThemeEngine broadcast receiver", it)
            }

            // Pick up any icon pack applied while launcher was not running, without
            // clobbering a local EL3 Settings choice if ThemeEngine has not changed.
            handler.post { syncFromThemeEngine(forceApply = false) }
        }

        private fun syncFromThemeEngine(forceApply: Boolean) {
            if (closed) return
            val rawJson = runCatching {
                Settings.Secure.getString(context.contentResolver, SETTINGS_THEME_ENGINE_DATA)
            }.getOrNull()
            val desiredPackage = parseThemeEngineIconPackPackage(rawJson) ?: return
            if (desiredPackage.isNotEmpty() && !context.packageManager.isPackageInstalled(desiredPackage)) {
                return
            }

            Executors.MAIN_EXECUTOR.execute {
                if (closed) return@execute
                val lastSynced = prefs.lastSyncedThemeEngineIconPack.get()
                if (!forceApply && lastSynced == THEME_ENGINE_UNSYNCED_SENTINEL &&
                    desiredPackage.isEmpty()
                ) {
                    // First run after upgrade: ThemeEngine has icon_pack disabled, so record
                    // baseline without wiping the user's existing EL3 icon pack choice.
                    prefs.lastSyncedThemeEngineIconPack.set("")
                    return@execute
                }
                if (!forceApply && lastSynced == desiredPackage) {
                    return@execute
                }
                prefs.lastSyncedThemeEngineIconPack.set(desiredPackage)
                if (desiredPackage.isNotEmpty() &&
                    desiredPackage != LAWNICONS_PACKAGE_NAME &&
                    prefs.themedIcons.get()
                ) {
                    prefs.themedIcons.set(false)
                }
                if (prefs.iconPackPackage.get() != desiredPackage) {
                    prefs.iconPackPackage.set(desiredPackage)
                } else if (forceApply) {
                    updateSystemState()
                    LauncherIcons.clearPool(context)
                    val idp = InvariantDeviceProfile.INSTANCE.get(context)
                    val appState = LauncherAppState.INSTANCE.get(context)
                    appState.iconCache.updateIconParams(idp.fillResIconDpi, idp.iconBitmapSize)
                    appState.model.reloadIfActive()
                }
            }
        }

        override fun close() {
            closed = true
            if (observerRegistered) {
                runCatching { context.contentResolver.unregisterContentObserver(contentObserver) }
                observerRegistered = false
            }
            if (receiverRegistered) {
                runCatching { context.unregisterReceiver(themeChangedReceiver) }
                receiverRegistered = false
            }
        }
    }

    companion object {
        const val TAG = "LawnchairIconProvider"
        private const val SETTINGS_THEME_ENGINE_DATA = "theme_engine_data"
        private const val ACTION_THEME_ENGINE_CHANGED = "android.intent.action.THEME_ENGINE_CHANGED"
        private const val EXTRA_THEME_CATEGORY = "theme_category"
        private const val CATEGORY_ICON_PACK = "icon_pack"
        private const val THEME_ENGINE_UNSYNCED_SENTINEL = "\u0000"

        /**
         * Parses `Settings.Secure.theme_engine_data` for the active `themes.icon_pack` entry.
         *
         * Returns:
         * - `null` if no `themes.icon_pack` entry exists or JSON is malformed (do not override EL3).
         * - `""` if `themes.icon_pack` is explicitly disabled / reset to System Default.
         * - The icon pack package name if `themes.icon_pack` is enabled with a non-blank package.
         */
        @VisibleForTesting
        internal fun parseThemeEngineIconPackPackage(rawJson: String?): String? {
            if (rawJson.isNullOrBlank()) return null
            return try {
                val root = JSONObject(rawJson)
                val themes = root.optJSONObject("themes") ?: return null
                if (!themes.has(CATEGORY_ICON_PACK)) return null
                val iconPack = themes.optJSONObject(CATEGORY_ICON_PACK) ?: return null
                val enabled = iconPack.optBoolean("enabled", false)
                if (!enabled) return ""
                val pkg = iconPack.optString("packageName", "").trim()
                if (pkg.isEmpty() || pkg == "null") "" else pkg
            } catch (_: Exception) {
                null
            }
        }

        @Volatile
        private var launcherVisible = false
        private val visibilityListeners = CopyOnWriteArraySet<(Boolean) -> Unit>()

        fun setLauncherVisible(visible: Boolean) {
            if (launcherVisible == visible) return
            launcherVisible = visible
            visibilityListeners.forEach { it(visible) }
        }
    }
}
