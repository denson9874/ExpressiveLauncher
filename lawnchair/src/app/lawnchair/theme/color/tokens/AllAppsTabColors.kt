package app.lawnchair.theme.color.tokens

import android.content.Context
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.theme.UiColorMode
import dev.kdrag0n.monet.theme.ColorScheme

/** Shared colors for Personal/Work tabs in the app drawer. */
object AllAppsTabColors {

    fun selectedBackground(
        context: Context,
        scheme: ColorScheme,
        uiColorMode: UiColorMode,
    ): Int {
        val prefs2 = PreferenceManager2.getInstance(context)
        val entry = prefs2.workProfileTabBackgroundColor.firstCached().colorPreferenceEntry
        val customColor = if (uiColorMode.isDarkTheme) {
            entry.darkColor.invoke(context)
        } else {
            entry.lightColor.invoke(context)
        }
        return if (customColor != 0) {
            customColor
        } else {
            ColorTokens.AllAppsTabBackgroundSelected.resolveColor(context, scheme, uiColorMode)
        }
    }

    /**
     * Text color for the selected tab, chosen for WCAG AA contrast against [selectedBackground].
     */
    fun selectedText(
        context: Context,
        scheme: ColorScheme,
        uiColorMode: UiColorMode,
    ): Int {
        val opaqueBg = ColorUtils.setAlphaComponent(selectedBackground(context, scheme, uiColorMode), 255)
        val darkText = ColorUtils.setAlphaComponent(
            ColorTokens.Neutral1_900.resolveColor(context, scheme, uiColorMode),
            255,
        )
        val lightText = ColorUtils.setAlphaComponent(
            ColorTokens.Neutral1_50.resolveColor(context, scheme, uiColorMode),
            255,
        )
        val darkContrast = ColorUtils.calculateContrast(darkText, opaqueBg)
        val lightContrast = ColorUtils.calculateContrast(lightText, opaqueBg)
        return when {
            darkContrast >= lightContrast && darkContrast >= 4.5 -> darkText
            lightContrast > darkContrast && lightContrast >= 4.5 -> lightText
            ColorUtils.calculateContrast(Color.BLACK, opaqueBg) >= ColorUtils.calculateContrast(Color.WHITE, opaqueBg) -> Color.BLACK
            else -> Color.WHITE
        }
    }
}
