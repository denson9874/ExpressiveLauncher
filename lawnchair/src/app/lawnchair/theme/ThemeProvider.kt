package app.lawnchair.theme

import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.PatternMatcher
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.theme.color.AndroidColor
import app.lawnchair.theme.color.ColorOption
import app.lawnchair.theme.color.ColorStyle
import app.lawnchair.theme.color.MonetColorSchemeCompat
import app.lawnchair.theme.color.SystemColorScheme
import app.lawnchair.theme.color.TonalSpot
import app.lawnchair.ui.theme.getSystemAccent
import app.lawnchair.wallpaper.WallpaperManagerCompat
import com.android.launcher3.Utilities
import com.android.launcher3.dagger.ApplicationContext
import com.android.launcher3.dagger.LauncherAppComponent
import com.android.launcher3.dagger.LauncherAppSingleton
import com.android.launcher3.util.DaggerSingletonObject
import com.android.launcher3.util.DaggerSingletonTracker
import com.android.launcher3.util.SafeCloseable
import com.android.systemui.monet.Style
import com.patrykmichalik.opto.core.onEach
import dev.kdrag0n.colorkt.Color
import dev.kdrag0n.colorkt.conversion.ConversionGraph.convert
import dev.kdrag0n.colorkt.rgb.Srgb
import dev.kdrag0n.monet.theme.ColorScheme
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

@LauncherAppSingleton
class ThemeProvider(
    private val context: Context,
) : SafeCloseable {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        tracker: DaggerSingletonTracker,
    ) : this(context) {
        tracker.addCloseable(this)
    }
    private val preferenceManager2 = PreferenceManager2.getInstance(context)
    private val wallpaperManager = WallpaperManagerCompat.INSTANCE.get(context)

    // Theme listeners mutate UI-facing state. Keep them serialized on main and retain a Job so
    // the application singleton can release all collectors during component shutdown.
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var accentColor: ColorOption = preferenceManager2.accentColor.firstCached()
    private var colorStyle: ColorStyle = preferenceManager2.colorStyle.firstCached()

    private val colorSchemeMap = HashMap<Pair<Int, Style>, ColorScheme>()
    private var systemOverlayColorScheme: ColorScheme? = null
    private val listeners = mutableListOf<ColorSchemeChangeListener>()
    private val wallpaperColorsListener = object : WallpaperManagerCompat.OnColorsChangedListener {
        override fun onColorsChanged() {
            if (accentColor is ColorOption.WallpaperPrimary) {
                notifyColorSchemeChanged()
            }
        }
    }
    private val overlayChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            refreshSystemColorScheme()
        }
    }
    private var overlayReceiverRegistered = false
    private var pureBlackObserver: ContentObserver? = null
    private var themeCustomizationObserver: ContentObserver? = null
    private var componentCallbacksRegistered = false
    private val componentCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            if (!Utilities.ATLEAST_S) return
            val updated = SystemColorScheme(context)
            val previous = systemOverlayColorScheme
            if (previous == null || !hasSameSystemPalette(previous, updated)) {
                systemOverlayColorScheme = updated
                if (isUsingSystemAccent) {
                    notifyColorSchemeChanged()
                }
            }
        }

        override fun onLowMemory() = Unit
    }

    val isUsingSystemAccent: Boolean
        get() = Utilities.ATLEAST_S && (
            accentColor is ColorOption.SystemAccent ||
                accentColor is ColorOption.Default ||
                (accentColor is ColorOption.WallpaperPrimary && colorStyle == TonalSpot)
            )

    init {
        if (Utilities.ATLEAST_S) {
            systemOverlayColorScheme = SystemColorScheme(context)
            registerOverlayChangedListener()
            registerThemeCustomizationObserver()
            registerComponentCallbacks()
        }
        pureBlackObserver = PureBlackTheme.registerObserver(context) {
            if (Utilities.ATLEAST_S) {
                systemOverlayColorScheme = SystemColorScheme(context)
            }
            notifyColorSchemeChanged()
        }
        wallpaperManager.addOnChangeListener(wallpaperColorsListener)
        preferenceManager2.accentColor.onEach(launchIn = coroutineScope) {
            accentColor = it
            notifyColorSchemeChanged()
        }
        preferenceManager2.colorStyle.onEach(launchIn = coroutineScope) {
            colorStyle = it
            notifyColorSchemeChanged()
        }
    }

    private fun refreshSystemColorScheme() {
        if (!Utilities.ATLEAST_S) return
        systemOverlayColorScheme = SystemColorScheme(context)
        if (isUsingSystemAccent) {
            notifyColorSchemeChanged()
        }
    }

    private fun hasSameSystemPalette(first: ColorScheme, second: ColorScheme): Boolean {
        return first.accent1[600] == second.accent1[600] &&
            first.accent1[200] == second.accent1[200] &&
            first.accent2[800] == second.accent2[800] &&
            first.neutral1[50] == second.neutral1[50] &&
            first.neutral1[900] == second.neutral1[900]
    }

    private fun registerOverlayChangedListener() {
        val packageFilter = IntentFilter("android.intent.action.OVERLAY_CHANGED")
        packageFilter.addDataScheme("package")
        packageFilter.addDataSchemeSpecificPart("android", PatternMatcher.PATTERN_LITERAL)
        packageFilter.addDataSchemeSpecificPart("android:", PatternMatcher.PATTERN_PREFIX)
        ContextCompat.registerReceiver(
            context,
            overlayChangedReceiver,
            packageFilter,
            null,
            Handler(Looper.getMainLooper()),
            ContextCompat.RECEIVER_EXPORTED,
        )
        overlayReceiverRegistered = true
    }

    private fun registerThemeCustomizationObserver() {
        val resolver = context.contentResolver ?: return
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                refreshSystemColorScheme()
            }
        }
        runCatching {
            resolver.registerContentObserver(
                Settings.Secure.getUriFor("theme_customization_overlay_packages"),
                false,
                observer,
            )
            themeCustomizationObserver = observer
        }
    }

    private fun registerComponentCallbacks() {
        runCatching {
            context.registerComponentCallbacks(componentCallbacks)
            componentCallbacksRegistered = true
        }
    }

    val colorScheme get() = when (val accentColor = this.accentColor) {
        is ColorOption.SystemAccent -> systemColorScheme

        is ColorOption.Default -> {
            if (Utilities.ATLEAST_S) {
                systemColorScheme
            } else {
                getColorScheme(ColorOption.LawnchairBlue.color, colorStyle.style)
            }
        }

        is ColorOption.WallpaperPrimary -> {
            if (Utilities.ATLEAST_S && colorStyle == TonalSpot) {
                systemColorScheme
            } else {
                val wallpaperPrimary = wallpaperManager.wallpaperColors?.primaryColor
                getColorScheme(wallpaperPrimary ?: ColorOption.LawnchairBlue.color, colorStyle.style)
            }
        }

        is ColorOption.CustomColor -> getColorScheme(accentColor.color, colorStyle.style)
    }

    private val systemColorScheme get() = when {
        Utilities.ATLEAST_S -> {
            systemOverlayColorScheme ?: SystemColorScheme(context).also {
                systemOverlayColorScheme = it
            }
        }

        else -> getColorScheme(context.getSystemAccent(darkTheme = false), colorStyle.style)
    }

    private fun getColorScheme(
        colorInt: Int,
        colorStyle: Style,
    ): ColorScheme {
        val key = Pair(colorInt, colorStyle)
        var colorScheme = colorSchemeMap[key]
        if (colorScheme == null) {
            colorScheme = MonetColorSchemeCompat(colorInt, colorStyle)
            colorSchemeMap[key] = colorScheme
        }
        return colorScheme
    }

    fun addListener(listener: ColorSchemeChangeListener) {
        listeners.add(listener)
    }

    fun removeListener(listener: ColorSchemeChangeListener) {
        listeners.remove(listener)
    }

    private fun notifyColorSchemeChanged() {
        ArrayList(listeners)
            .forEach(ColorSchemeChangeListener::onColorSchemeChanged)
    }

    override fun close() {
        coroutineScope.cancel()
        wallpaperManager.removeOnChangeListener(wallpaperColorsListener)
        PureBlackTheme.unregisterObserver(context, pureBlackObserver)
        pureBlackObserver = null
        themeCustomizationObserver?.let { observer ->
            runCatching { context.contentResolver?.unregisterContentObserver(observer) }
        }
        themeCustomizationObserver = null
        if (componentCallbacksRegistered) {
            runCatching { context.unregisterComponentCallbacks(componentCallbacks) }
            componentCallbacksRegistered = false
        }
        if (overlayReceiverRegistered) {
            context.unregisterReceiver(overlayChangedReceiver)
            overlayReceiverRegistered = false
        }
        listeners.clear()
        systemOverlayColorScheme = null
        colorSchemeMap.clear()
    }

    companion object {
        @JvmField
        val INSTANCE = DaggerSingletonObject(LauncherAppComponent::getThemeProvider)
    }

    fun interface ColorSchemeChangeListener {
        fun onColorSchemeChanged()
    }
}

fun Color.toAndroidColor(): Int {
    return when (this) {
        is AndroidColor -> color
        is Srgb -> ColorUtils.setAlphaComponent(toRgb8(), 255)
        else -> convert<Srgb>().toAndroidColor()
    }
}
