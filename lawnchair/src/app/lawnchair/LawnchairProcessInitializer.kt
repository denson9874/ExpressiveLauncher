package app.lawnchair

import android.content.Context
import androidx.annotation.Keep
import app.lawnchair.bugreport.LawnchairBugReporter
import app.lawnchair.theme.ThemeProvider
import app.lawnchair.theme.color.tokens.ColorTokens
import com.android.launcher3.Utilities
import com.android.launcher3.icons.mono.ThemedIconDrawable
import com.android.quickstep.QuickstepProcessInitializer

@Keep
class LawnchairProcessInitializer(context: Context) : QuickstepProcessInitializer(context) {

    override fun init(context: Context) {
        LawnchairBugReporter.INSTANCE.get(context)
        ThemedIconDrawable.COLORS_LOADER = {
            val useSystemAccent = Utilities.ATLEAST_S &&
                ThemeProvider.INSTANCE.get(it).isUsingSystemAccent
            if (Utilities.isDarkTheme(it)) {
                if (useSystemAccent) {
                    intArrayOf(
                        it.getColor(android.R.color.system_accent2_800),
                        it.getColor(android.R.color.system_accent1_200),
                    )
                } else {
                    intArrayOf(
                        ColorTokens.Accent2_800.resolveColor(it),
                        ColorTokens.Accent1_200.resolveColor(it),
                    )
                }
            } else {
                if (useSystemAccent) {
                    intArrayOf(
                        it.getColor(android.R.color.system_accent1_100),
                        it.getColor(android.R.color.system_accent1_700),
                    )
                } else {
                    intArrayOf(
                        ColorTokens.Accent1_100.resolveColor(it),
                        ColorTokens.Accent1_700.resolveColor(it),
                    )
                }
            }
        }
        super.init(context)
    }
}
