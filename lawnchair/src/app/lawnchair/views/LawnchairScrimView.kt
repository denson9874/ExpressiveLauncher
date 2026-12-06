package app.lawnchair.views

import android.content.Context
import android.graphics.Color
import android.util.AttributeSet
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.theme.PureBlackTheme
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.util.SystemUiController
import com.android.launcher3.util.Themes
import com.android.launcher3.views.ScrimView

class LawnchairScrimView(context: Context, attrs: AttributeSet?) : ScrimView(context, attrs) {

    private var drawerOpacity = 0f

    init {
        val pm = PreferenceManager.getInstance(context)
        pm.drawerOpacity.subscribeValues(this) {
            drawerOpacity = it
        }
    }

    override fun updateSysUiColors() {
        val threshold = STATUS_BAR_COLOR_FORCE_UPDATE_THRESHOLD
        val effectiveOpacity = if (PureBlackTheme.isEnabled(context) && Utilities.isDarkTheme(context)) {
            1f
        } else {
            drawerOpacity
        }
        val forceChange = visibility == VISIBLE &&
            alpha > threshold &&
            effectiveOpacity > 0f &&
            Color.alpha(mBackgroundColor) / (255f * effectiveOpacity) > threshold
        with(systemUiController) {
            if (forceChange) {
                updateUiState(SystemUiController.UI_STATE_SCRIM_VIEW, !isScrimDark)
            } else {
                updateUiState(SystemUiController.UI_STATE_SCRIM_VIEW, 0)
            }
        }
    }

    override fun isScrimDark(): Boolean {
        if (PureBlackTheme.isEnabled(context) && Utilities.isDarkTheme(context)) {
            return true
        }
        return if (drawerOpacity <= 0.3f) {
            !Themes.getAttrBoolean(context, R.attr.isWorkspaceDarkText)
        } else {
            super.isScrimDark()
        }
    }
}
