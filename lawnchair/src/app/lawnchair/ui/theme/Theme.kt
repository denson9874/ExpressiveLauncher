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

package app.lawnchair.ui.theme

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.util.TypedValue
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.expressiveLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import app.lawnchair.preferences.observeAsState
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.preferences2.asState
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.theme.PureBlackTheme
import app.lawnchair.theme.ThemeProvider
import app.lawnchair.theme.color.ColorOption
import app.lawnchair.theme.color.ColorStyle
import app.lawnchair.theme.color.TonalSpot
import app.lawnchair.theme.toComposeColorScheme
import app.lawnchair.ui.preferences.components.ThemeChoice
import app.lawnchair.wallpaper.WallpaperManagerCompat
import com.android.launcher3.Utilities

val LocalPureBlackEnabled = compositionLocalOf { false }

@Composable
private fun rememberPureBlackEnabled(): Boolean {
    if (LocalInspectionMode.current) return false
    val context = LocalContext.current
    var enabled by remember(context) { mutableStateOf(PureBlackTheme.isEnabled(context)) }
    DisposableEffect(context) {
        val observer = PureBlackTheme.registerObserver(context) {
            enabled = PureBlackTheme.isEnabled(context)
        }
        onDispose {
            PureBlackTheme.unregisterObserver(context, observer)
        }
    }
    return enabled
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LawnchairTheme(
    darkTheme: Boolean = isSelectedThemeDark,
    content: @Composable () -> Unit,
) {
    val pureBlackEnabled = rememberPureBlackEnabled()
    val colorScheme = getColorScheme(darkTheme = darkTheme)
    CompositionLocalProvider(LocalPureBlackEnabled provides pureBlackEnabled) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content,
            shapes = Shapes,
            motionScheme = MotionScheme.expressive(),
        )
    }
}

@Composable
fun ComponentActivity.EdgeToEdge() {
    val darkTheme = isSelectedThemeDark
    val surfaceColor = MaterialTheme.colorScheme.surface.toArgb()

    SideEffect {
        val tv = TypedValue()
        val isTranslucent = theme.resolveAttribute(android.R.attr.windowIsTranslucent, tv, true) && tv.data != 0
        if (!isTranslucent) {
            window.setBackgroundDrawable(ColorDrawable(surfaceColor))
        }
    }

    LaunchedEffect(darkTheme) {
        val barStyle = SystemBarStyle.auto(
            Color.TRANSPARENT,
            Color.TRANSPARENT,
            detectDarkMode = { darkTheme },
        )

        enableEdgeToEdge(
            statusBarStyle = barStyle,
            navigationBarStyle = barStyle,
        )
    }
}

internal fun shouldUseDynamicSystemColorScheme(
    sdkInt: Int,
    accentColor: ColorOption,
    colorStyle: ColorStyle? = null,
): Boolean = sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && (
    accentColor is ColorOption.SystemAccent ||
        accentColor is ColorOption.Default ||
        (accentColor is ColorOption.WallpaperPrimary && colorStyle == TonalSpot)
    )

@Composable
fun getColorScheme(darkTheme: Boolean): ColorScheme {
    if (LocalInspectionMode.current) return getPreviewColorScheme(darkTheme)

    val context = LocalContext.current
    val uiMode = LocalConfiguration.current.uiMode
    val preferenceManager2 = preferenceManager2()
    val accentColor by preferenceManager2.accentColor.asState()
    val colorStyle by preferenceManager2.colorStyle.asState()
    val themeProvider = remember(context) { ThemeProvider.INSTANCE.get(context) }
    var themeRevision by remember(themeProvider) { mutableIntStateOf(0) }
    var pureBlackEnabled by remember(context) { mutableStateOf(PureBlackTheme.isEnabled(context)) }

    DisposableEffect(themeProvider, context) {
        val listener = ThemeProvider.ColorSchemeChangeListener {
            pureBlackEnabled = PureBlackTheme.isEnabled(context)
            themeRevision++
        }
        themeProvider.addListener(listener)
        val pureBlackObserver = PureBlackTheme.registerObserver(context) {
            pureBlackEnabled = PureBlackTheme.isEnabled(context)
            themeRevision++
        }
        onDispose {
            themeProvider.removeListener(listener)
            PureBlackTheme.unregisterObserver(context, pureBlackObserver)
        }
    }

    val baseColorScheme = if (shouldUseDynamicSystemColorScheme(Build.VERSION.SDK_INT, accentColor, colorStyle)) {
        remember(context, darkTheme, themeRevision, uiMode) {
            if (darkTheme) {
                dynamicDarkColorScheme(context)
            } else {
                dynamicLightColorScheme(context)
            }
        }
    } else {
        val colorScheme = remember(themeProvider, accentColor, colorStyle.style, themeRevision) {
            themeProvider.colorScheme
        }
        colorScheme.toComposeColorScheme(isDark = darkTheme)
    }

    return remember(baseColorScheme, darkTheme, pureBlackEnabled) {
        PureBlackTheme.applyToComposeColorScheme(
            colorScheme = baseColorScheme,
            darkTheme = darkTheme,
            pureBlackEnabled = pureBlackEnabled,
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun getPreviewColorScheme(darkTheme: Boolean) = if (darkTheme) {
    darkColorScheme()
} else {
    expressiveLightColorScheme()
}

val isSelectedThemeDark: Boolean
    @Composable get() {
        if (LocalInspectionMode.current) return isAutoThemeDark

        val themeChoice by preferenceManager().launcherTheme.observeAsState()
        return when (themeChoice) {
            ThemeChoice.LIGHT -> false
            ThemeChoice.DARK -> true
            else -> isAutoThemeDark
        }
    }

val isAutoThemeDark: Boolean @Composable get() =
    if (LocalInspectionMode.current || Utilities.ATLEAST_P) {
        isSystemInDarkTheme()
    } else {
        wallpaperSupportsDarkTheme
    }

val wallpaperSupportsDarkTheme: Boolean
    @Composable get() {
        val wallpaperManager = WallpaperManagerCompat.INSTANCE.get(LocalContext.current)
        var supportsDarkTheme by remember { mutableStateOf(wallpaperManager.supportsDarkTheme) }

        DisposableEffect(wallpaperManager) {
            val listener = object : WallpaperManagerCompat.OnColorsChangedListener {
                override fun onColorsChanged() {
                    supportsDarkTheme = wallpaperManager.supportsDarkTheme
                }
            }
            wallpaperManager.addOnChangeListener(listener)
            onDispose { wallpaperManager.removeOnChangeListener(listener) }
        }
        return supportsDarkTheme
    }
