package app.lawnchair.overview

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.MarginLayoutParams
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Space
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.dynamicanimation.animation.DynamicAnimation
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.theme.color.tokens.ColorTokens
import app.lawnchair.util.isOnePlusStock
import com.android.launcher3.LauncherAnimUtils.SCALE_PROPERTY
import com.android.launcher3.R
import com.android.launcher3.anim.SpringAnimationBuilder
import com.android.launcher3.util.MSDLPlayerWrapper
import com.android.launcher3.util.Themes
import com.android.quickstep.views.OverviewActionsView
import com.android.systemui.shared.system.BlurUtils
import com.android.wm.shell.shared.TypefaceUtils
import com.android.wm.shell.shared.TypefaceUtils.FontFamily
import com.google.android.msdl.data.model.MSDLToken
import kotlin.math.ceil

class LawnchairOverviewActionsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : OverviewActionsView<TaskOverlayFactoryImpl.OverlayUICallbacks>(context, attrs, defStyleAttr) {

    private val prefs = PreferenceManager.getInstance(context)
    private lateinit var container: LinearLayout
    private lateinit var screenshotAction: Button
    private lateinit var shareAction: Button
    private lateinit var lensAction: Button
    private lateinit var clearAllAction: Button
    private lateinit var lockedAction: Button
    private var splitAction: Button? = null
    private var splitSpace: View? = null
    private lateinit var labels: Map<Button, CharSequence>
    private var labelledMinWidth = 0
    private var labelledMinimumWidth = 0
    private var labelledDrawablePadding = 0
    private var iconOnly = false
    private val minimumGap = resources.getDimensionPixelSize(R.dimen.overview_actions_min_gap)
    private val iconOnlyMinWidth = resources.getDimensionPixelSize(R.dimen.overview_actions_height)

    override fun onFinishInflate() {
        super.onFinishInflate()

        container = ViewCompat.requireViewById(this, R.id.action_buttons)
        clearAllAction = ViewCompat.requireViewById(this, R.id.action_clear_all)
        shareAction = ViewCompat.requireViewById(this, R.id.action_share)
        lensAction = ViewCompat.requireViewById(this, R.id.action_lens)
        screenshotAction = ViewCompat.requireViewById(this, R.id.action_screenshot)
        lockedAction = ViewCompat.requireViewById(this, R.id.action_locked)
        splitAction = findViewById(R.id.action_split)
        splitSpace = findViewById(R.id.action_split_space)
        labels = listOfNotNull(screenshotAction, shareAction, splitAction, lensAction, lockedAction, clearAllAction)
            .associateWith { it.text }
        labelledMinWidth = screenshotAction.minWidth
        labelledMinimumWidth = screenshotAction.minimumWidth
        labelledDrawablePadding = screenshotAction.compoundDrawablePadding

        val pillButtons = listOfNotNull(
            screenshotAction,
            shareAction,
            lensAction,
            lockedAction,
            clearAllAction,
            splitAction,
            findViewById<Button>(R.id.action_save_app_pair),
        )
        pillButtons.forEach { button ->
            TypefaceUtils.setTypeface(button, FontFamily.GSF_LABEL_LARGE)
            applyThemedPillBackground(button)
            attachExpressivePillPressFeedback(button)
        }

        shareAction.setOnClickListener {
            MSDLPlayerWrapper.INSTANCE.get(context).playToken(MSDLToken.TAP_MEDIUM_EMPHASIS)
            mCallbacks?.onShare()
        }
        lensAction.setOnClickListener {
            MSDLPlayerWrapper.INSTANCE.get(context).playToken(MSDLToken.TAP_MEDIUM_EMPHASIS)
            mCallbacks?.onLens()
        }
        lockedAction.setOnClickListener {
            MSDLPlayerWrapper.INSTANCE.get(context).playToken(MSDLToken.TAP_MEDIUM_EMPHASIS)
            mCallbacks?.onLocked()
        }

        prefs.recentsActionClearAll.subscribeChanges(this, ::updateVisibilities)
        prefs.recentsActionLens.subscribeChanges(this, ::updateVisibilities)
        prefs.recentsActionScreenshot.subscribeChanges(this, ::updateVisibilities)
        prefs.recentsActionShare.subscribeChanges(this, ::updateVisibilities)
        prefs.recentsActionLocked.subscribeChanges(this, ::updateVisibilities)
        prefs.recentActionOrder.subscribeChanges(this, ::updateVisibilities)

        updateVisibilities()
    }

    private fun applyThemedPillBackground(button: Button) {
        val baseColor = ColorTokens.SurfaceContainerHigh.resolveColor(context)
        val fillColor = if (BlurUtils.supportsBlursOnWindows()) {
            ColorUtils.setAlphaComponent(baseColor, (0.84f * 255f).toInt())
        } else {
            baseColor
        }
        val radius = resources.getDimension(R.dimen.overview_actions_button_radius)
        val contentDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(fillColor)
        }
        val rippleColor = Themes.getAttrColor(context, android.R.attr.colorControlHighlight)
        button.background = RippleDrawable(ColorStateList.valueOf(rippleColor), contentDrawable, null)
    }

    private fun updateVisibilities() {
        val order = prefs.recentActionOrder.get().split(",").mapNotNull { it.trim().toIntOrNull() }

        val buttonMap = mutableMapOf<Int, View>()
        if (prefs.recentsActionScreenshot.get() && !isOnePlusStock) {
            buttonMap[0] = screenshotAction
        }
        if (prefs.recentsActionShare.get()) {
            buttonMap[1] = shareAction
        }
        if (prefs.recentsActionLens.get() && isLensAvailable()) {
            buttonMap[2] = lensAction
        }
        if (prefs.recentsActionLocked.get()) {
            buttonMap[3] = lockedAction
        }
        if (prefs.recentsActionClearAll.get()) {
            buttonMap[4] = clearAllAction
        }

        val buttonsInOrder = order.mapNotNull { buttonMap[it] }

        container.removeAllViews()
        container.addView(createSpace())
        buttonsInOrder.forEach { view ->
            view.isVisible = true
            container.addView(view)
            container.addView(createSpace())
        }
        // Preserve AOSP split button & its spacer so OverviewActionsView can toggle split visibility.
        splitSpace?.let { space ->
            (space.parent as? LinearLayout)?.removeView(space)
            container.addView(space)
        }
        splitAction?.let { split ->
            (split.parent as? LinearLayout)?.removeView(split)
            container.addView(split)
            container.addView(createSpace())
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Buttons in a LinearLayout don't shrink, so a row that doesn't fit (four or more actions,
        // a long translation or a large font) would push the last ones, often Clear all, off
        // screen. Show icons only then; each button keeps its label as description and tooltip.
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            val available = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight -
                container.paddingLeft - container.paddingRight
            setIconOnly(labelledRowWidth() > available)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun labelledRowWidth(): Int {
        val buttons = labels.entries
            .filter { (button, _) -> button.parent == container && button.isVisible }
        val width = buttons.sumOf { (button, label) ->
            val icon = button.compoundDrawablesRelative[0]?.intrinsicWidth ?: 0
            val text = ceil(button.paint.measureText(label, 0, label.length)).toInt()
            val padding = button.paddingStart + button.paddingEnd + labelledDrawablePadding
            val params = button.layoutParams as? MarginLayoutParams
            maxOf(padding + icon + text, labelledMinWidth, labelledMinimumWidth) +
                (params?.marginStart ?: 0) + (params?.marginEnd ?: 0)
        }
        // The Spaces around the buttons are the row's only gaps. Keep a small one at each, which
        // also covers glyphs that draw a little past their advance.
        return width + (buttons.size + 1) * minimumGap
    }

    private fun setIconOnly(iconOnly: Boolean) {
        if (this.iconOnly == iconOnly) return
        this.iconOnly = iconOnly
        labels.forEach { (button, label) ->
            button.text = if (iconOnly) null else label
            button.contentDescription = if (iconOnly) label else null
            button.tooltipText = if (iconOnly) label else null
            button.compoundDrawablePadding = if (iconOnly) 0 else labelledDrawablePadding
            button.minWidth = if (iconOnly) iconOnlyMinWidth else labelledMinWidth
            button.minimumWidth = if (iconOnly) iconOnlyMinWidth else labelledMinimumWidth
        }
    }

    override fun updateDisabledFlags(disabledFlags: Int, enable: Boolean) {
        super.updateDisabledFlags(disabledFlags, enable)
        // Clear all doesn't act on the centred task, so a missing or rotated preview mustn't
        // disable it the way it disables Screenshot, Share and Lens. Scrolling still does.
        if (::clearAllAction.isInitialized) {
            clearAllAction.isEnabled = (mDisabledFlags and DISABLED_SCROLLING) == 0
        }
    }

    private fun isLensAvailable(): Boolean {
        val lensIntent = context.packageManager.getLaunchIntentForPackage("com.google.ar.lens")
        return lensIntent != null
    }

    private fun createSpace(): View {
        return Space(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1).apply { weight = 1f }
        }
    }

    override fun setClearAllClickListener(clearAllClickListener: OnClickListener?) {
        if (clearAllClickListener == null) {
            clearAllAction.setOnClickListener(null)
        } else {
            clearAllAction.setOnClickListener { view ->
                MSDLPlayerWrapper.INSTANCE.get(context).playToken(MSDLToken.TAP_MEDIUM_EMPHASIS)
                clearAllClickListener.onClick(view)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachExpressivePillPressFeedback(button: Button) {
        var activeSpring: ValueAnimator? = null
        button.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    activeSpring?.cancel()
                    activeSpring = animateOverviewPillScale(view, PRESSED_PILL_SCALE)
                }

                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL,
                -> {
                    activeSpring?.cancel()
                    activeSpring = animateOverviewPillScale(view, 1f)
                }
            }
            false
        }
    }

    private fun animateOverviewPillScale(view: View, targetScale: Float): ValueAnimator? {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            view.scaleX = targetScale
            view.scaleY = targetScale
            return null
        }
        return SpringAnimationBuilder(context)
            .setStiffness(450f)
            .setDampingRatio(0.68f)
            .setStartValue(view.scaleX)
            .setEndValue(targetScale)
            .setMinimumVisibleChange(DynamicAnimation.MIN_VISIBLE_CHANGE_SCALE)
            .build(view, SCALE_PROPERTY)
            .also { it.start() }
    }

    companion object {
        internal const val PRESSED_PILL_SCALE = 0.94f
    }
}
