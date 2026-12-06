package app.lawnchair.allapps

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.provider.SearchRecentSuggestions
import android.text.Selection
import android.text.SpannableStringBuilder
import android.text.Spanned.SPAN_POINT_MARK
import android.text.method.TextKeyListener
import android.text.style.ForegroundColorSpan
import android.util.AttributeSet
import android.util.FloatProperty
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.isGone
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.widget.addTextChangedListener
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import app.lawnchair.launcher
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.asState
import app.lawnchair.preferences2.firstCached
import app.lawnchair.qsb.LawnQsbLayout.Companion.getLensIntent
import app.lawnchair.qsb.LawnQsbLayout.Companion.getSearchProvider
import app.lawnchair.qsb.LawnQsbLayout.Companion.getVoiceIntent
import app.lawnchair.qsb.LawnQsbUi
import app.lawnchair.qsb.OwnerDeferredComposeView
import app.lawnchair.qsb.QsbActions
import app.lawnchair.qsb.QsbIconId
import app.lawnchair.qsb.buildQsbStyle
import app.lawnchair.qsb.canCreateAttachedQsbComposition
import app.lawnchair.qsb.prepareQsbWindowOwners
import app.lawnchair.qsb.providers.Google
import app.lawnchair.qsb.providers.PixelSearch
import app.lawnchair.qsb.rememberAllAppsQsbState
import app.lawnchair.search.LawnchairRecentSuggestionProvider
import app.lawnchair.search.LawnchairSearchAdapterProvider
import app.lawnchair.search.algorithms.LawnchairSearchAlgorithm
import app.lawnchair.theme.color.tokens.ColorTokens
import app.lawnchair.ui.theme.LawnchairTheme
import app.lawnchair.util.ProvideLifecycleState
import com.android.launcher3.Insettable
import com.android.launcher3.InvariantDeviceProfile.OnIDPChangeListener
import com.android.launcher3.LauncherState
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.allapps.ActivityAllAppsContainerView
import com.android.launcher3.allapps.AllAppsStore
import com.android.launcher3.allapps.BaseAllAppsAdapter.AdapterItem
import com.android.launcher3.allapps.SearchUiManager
import com.android.launcher3.allapps.search.AllAppsSearchBarController
import com.android.launcher3.anim.SpringAnimationBuilder
import com.android.launcher3.search.SearchCallback
import com.android.launcher3.util.MSDLPlayerWrapper
import com.android.launcher3.util.Themes
import com.android.systemui.shared.system.BlurUtils
import com.google.android.msdl.data.model.MSDLToken
import java.util.Locale
import java.util.function.Consumer
import kotlin.math.max
import kotlinx.coroutines.launch

internal fun canRecreateAllAppsQsbComposition(
    searchBarHidden: Boolean,
    isAttached: Boolean,
    lifecycleState: Lifecycle.State?,
    hasSavedStateOwner: Boolean,
): Boolean = !searchBarHidden &&
    hasSavedStateOwner &&
    canCreateAttachedQsbComposition(isAttached, lifecycleState)

class AllAppsSearchInput(context: Context, attrs: AttributeSet?) :
    FrameLayout(context, attrs),
    Insettable,
    OnIDPChangeListener,
    SearchUiManager,
    SearchCallback<AdapterItem>,
    AllAppsStore.OnUpdateListener,
    ViewTreeObserver.OnGlobalLayoutListener {

    private lateinit var hint: TextView
    private lateinit var input: FallbackSearchInputView
    private lateinit var qsbShell: OwnerDeferredComposeView

    private val qsbMarginTopAdjusting = resources.getDimensionPixelSize(R.dimen.qsb_margin_top_adjusting)
    private val allAppsSearchVerticalOffset = resources.getDimensionPixelSize(R.dimen.all_apps_search_vertical_offset)

    private val launcher = context.launcher
    private val searchBarController = AllAppsSearchBarController()
    private val searchQueryBuilder = SpannableStringBuilder().apply {
        Selection.setSelection(this, 0)
    }

    private lateinit var apps: LawnchairAlphabeticalAppsList<*>
    private lateinit var appsView: ActivityAllAppsContainerView<*>
    private var searchAlgorithm: LawnchairSearchAlgorithm? = null

    private var isDirectFocus = false
    private var focusedResultTitle = ""
    private var canShowHint = false
    private var queryEmpty by mutableStateOf(true)
    private var inputFocused by mutableStateOf(false)

    private val blurHardwareSupported = BlurUtils.supportsBlursOnWindows()
    private var supportBlur by mutableStateOf(
        blurHardwareSupported && (
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                context.getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled != false
            ),
    )
    private val crossWindowBlurListener = Consumer<Boolean> { enabled ->
        supportBlur = blurHardwareSupported && enabled
    }
    private var bgVisible = true
    private var bgAlpha = 1f
    private val suggestionsRecent = SearchRecentSuggestions(launcher, LawnchairRecentSuggestionProvider.AUTHORITY, LawnchairRecentSuggestionProvider.MODE)
    private val prefs = PreferenceManager.getInstance(launcher)
    private val prefs2 = PreferenceManager2.getInstance(launcher)

    private var initialPaddingLeft: Int = 0
    private var initialPaddingRight: Int = 0
    private var hideSearchBar = false

    /**
     * Recreates the Compose search surface after All Apps reaches its final attached view tree.
     *
     * Launcher retains and reattaches All Apps while settings, profile, and model updates are in
     * flight. The provisional composition can be disposed against the old tree while the outer
     * search container keeps valid bounds, leaving a transparent bar until the process restarts.
     * Recreating it from the pre-draw retry binds it to the live LifecycleOwner and
     * WindowRecomposer. The explicit hide-search-bar preference remains authoritative.
     */
    private val recreateQsbCompositionOnPreDraw = ViewTreeObserver.OnPreDrawListener {
        if (!::qsbShell.isInitialized) return@OnPreDrawListener true

        val lifecycleState = qsbShell.findViewTreeLifecycleOwner()?.lifecycle?.currentState
        val canRecreate =
            canRecreateAllAppsQsbComposition(
                searchBarHidden = hideSearchBar,
                isAttached = qsbShell.isAttachedToWindow,
                lifecycleState = lifecycleState,
                hasSavedStateOwner = qsbShell.findViewTreeSavedStateRegistryOwner() != null,
            ) && prepareQsbWindowOwners(qsbShell)
        if (!canRecreate) {
            // Keep listening while Launcher replaces its provisional retained view tree. A
            // one-shot post can run before the final owners exist and reproduce the blank QSB.
            if (hideSearchBar || !qsbShell.isAttachedToWindow) {
                removeQsbCompositionPreDrawListener()
            }
            return@OnPreDrawListener true
        }

        removeQsbCompositionPreDrawListener()
        qsbShell.disposeComposition()
        qsbShell.createComposition()
        qsbShell.requestLayout()
        requestLayout()
        invalidate()
        true
    }

    // Window listeners go through this view's own observer: it is attached in both
    // onAttachedToWindow and onDetachedFromWindow. A child's observer is a detached stand-in at
    // both points, so a listener added through it joins the window's observer but can never be
    // removed through it again. An in-process relaunch keeps that window, and with it every
    // stranded listener and the destroyed Launcher it holds (L01).
    private fun scheduleQsbCompositionRecreation() {
        if (!::qsbShell.isInitialized || hideSearchBar) return
        removeQsbCompositionPreDrawListener()
        viewTreeObserver.addOnPreDrawListener(recreateQsbCompositionOnPreDraw)
        qsbShell.postInvalidateOnAnimation()
    }

    private fun removeQsbCompositionPreDrawListener() {
        val observer = viewTreeObserver
        if (observer.isAlive) {
            observer.removeOnPreDrawListener(recreateQsbCompositionOnPreDraw)
        }
    }

    override fun onFinishInflate() {
        super.onFinishInflate()

        setupPadding()

        hint = ViewCompat.requireViewById(this, R.id.hint)

        input = ViewCompat.requireViewById(this, R.id.input)
        input.hint = null
        // Expose hint text to accessibility services without rendering visible placeholder text
        // or overriding typed text via contentDescription.
        val searchHintText = context.getString(R.string.all_apps_search_bar_hint)
        ViewCompat.setAccessibilityDelegate(
            input,
            object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View,
                    info: AccessibilityNodeInfoCompat,
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.hintText = searchHintText
                }
            },
        )
        input.setHintTextColor(ColorTokens.TextColorSecondary.resolveColor(context))

        qsbShell = ViewCompat.requireViewById(this, R.id.qsb_shell)

        qsbShell.apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)

            // Composed from the pre-draw retry (or the first measure) once this window's live
            // owners are published, never merely because Launcher attached the tree in onCreate.
            setDeferredContent {
                val searchProviderPref by prefs2.hotseatQsbProvider.asState()
                val searchProvider = remember(searchProviderPref, context) {
                    getSearchProvider(context, searchProviderPref)
                }
                val themedQsb by prefs2.themedHotseatQsb.asState()
                val shouldShowIcons by prefs2.matchHotseatQsbStyle.asState()

                val supportsLens = searchProvider == Google || searchProvider == PixelSearch
                val voiceIntent = remember(searchProvider, context) {
                    getVoiceIntent(searchProvider, context)
                }
                val lensIntent = remember(supportsLens, context) {
                    if (supportsLens) getLensIntent(context) else null
                }

                val state = rememberAllAppsQsbState(
                    searchProvider = searchProvider,
                    themed = themedQsb,
                    shouldShowIcons = shouldShowIcons,
                    queryEmpty = queryEmpty,
                    showMic = voiceIntent != null,
                    showLens = lensIntent != null,
                    showPlaceholder = queryEmpty && !inputFocused,
                )

                val backgroundColor = if (supportBlur) {
                    ColorTokens.SearchboxHighlightBlur.resolveColor(context)
                } else {
                    ColorTokens.SearchboxHighlight.resolveColor(context)
                }

                // Keep the pill visible while focused or typing, as Pixel does.
                val backgroundAlpha = 100

                // Ignore other theme attributes to preserve existing behavior
                val style = buildQsbStyle(
                    context = context,
                    themed = themedQsb,
                    backgroundColor = backgroundColor,
                    backgroundAlpha = backgroundAlpha,
                    cornerRadius = 1f,
                    strokeColor = null,
                    strokeWidth = 0f,
                )

                val actions = QsbActions(
                    onQsbClick = {
                        if (input.text.isNullOrEmpty()) {
                            searchAlgorithm?.doZeroStateSearch(this@AllAppsSearchInput)
                        }
                        input.requestFocus()
                        input.showKeyboard()
                    },
                    onStartIconClick = if (shouldShowIcons) {
                        {
                            val launcher = context.launcher
                            launcher.lifecycleScope.launch {
                                searchProvider.launch(launcher)
                            }
                        }
                    } else {
                        null
                    },
                    onEndIconClick = { id ->
                        MSDLPlayerWrapper.INSTANCE.get(context).playToken(MSDLToken.TAP_LOW_EMPHASIS)
                        when (id) {
                            QsbIconId.MIC -> voiceIntent?.let { context.startActivity(it) }

                            QsbIconId.LENS -> lensIntent?.let { context.startActivity(it) }

                            QsbIconId.CLEAR -> {
                                input.reset()
                                searchAlgorithm?.doZeroStateSearch(this@AllAppsSearchInput)
                                updateHint()
                            }

                            else -> Unit
                        }
                    },
                )

                LawnchairTheme {
                    ProvideLifecycleState {
                        LawnQsbUi(
                            state = state,
                            style = style,
                            actions = actions,
                        )
                    }
                }
            }
        }

        val currentPaddingLeft = initialPaddingLeft
        val currentPaddingRight = initialPaddingRight

        // Activate zero search on tap
        @SuppressLint("ClickableViewAccessibility")
        input.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN && !input.hasFocus()) {
                setDirectFocus(true)
            }
            false
        }

        input.onFocusChangeListener = { _, hasFocus ->
            inputFocused = hasFocus
            if (hasFocus) {
                input.hint = null

                if (input.text.toString().isEmpty() && isDirectFocus) {
                    searchAlgorithm?.doZeroStateSearch(this)
                    setDirectFocus(false)
                }

                setBackgroundVisibility(false, 0f)
                animateHintVisibility(true)
                animatePadding(currentPaddingLeft / 2, currentPaddingRight / 2)
            } else {
                setBackgroundVisibility(true, 1f)
                animateHintVisibility(false)
                if (prefs.searchResulRecentSuggestion.get()) {
                    val query = editText.text.toString()
                    suggestionsRecent.saveRecentQuery(query, null)
                }

                if (input.text.isNullOrEmpty()) {
                    animatePadding(currentPaddingLeft, currentPaddingRight)
                }
                focusedResultTitle = ""
                input.hint = null
                hint.text = ""
            }

            if (::appsView.isInitialized) {
                appsView.mSearchRecyclerView.invalidate()
            }
        }

        input.addTextChangedListener(
            beforeTextChanged = { _, _, _, _ ->
                hint.isInvisible = true
            },
            afterTextChanged = {
                updateHint()
                if (input.text.isNullOrEmpty() && input.hasFocus() && !input.isResetting) {
                    searchAlgorithm?.doZeroStateSearch(this)
                }
                if (input.text.isNullOrEmpty() && input.isResetting) {
                    // Back with a query resets the box without resetSearch(); end the typing
                    // session here too so the next search does not start from these results.
                    searchAlgorithm?.cancel(true)
                }
                if (input.text.toString() == "/lawnchairdebug") {
                    val enableDebugMenu = prefs.enableDebugMenu
                    enableDebugMenu.set(!enableDebugMenu.get())
                    launcher.stateManager.goToState(LauncherState.NORMAL)
                }

                val isEmpty = it.isNullOrEmpty()
                if (isEmpty && !input.hasFocus()) {
                    animatePadding(currentPaddingLeft, currentPaddingRight)
                }
                queryEmpty = isEmpty
            },
        )

        hideSearchBar = prefs2.hideAppDrawerSearchBar.firstCached()
        if (hideSearchBar) {
            // GONE so top margin/height do not reserve empty space above the app list.
            isGone = true
            layoutParams.height = 0
        }
    }

    private fun setupPadding() {
        launcher.deviceProfile.let { dp ->
            val padding = dp.getAllAppsIconStartMargin(context)
            initialPaddingLeft = padding
            initialPaddingRight = padding
            setPadding(padding, paddingTop, padding, paddingBottom)
        }
    }

    private var paddingAnimator: ValueAnimator? = null

    private fun animateHintVisibility(visible: Boolean) {
        val targetAlpha = if (visible) 1f else 0f
        hint.animate().cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            hint.alpha = targetAlpha
            hint.isVisible = visible
            return
        }
        val duration = if (visible) 300L else 200L

        if (visible) {
            hint.alpha = 0f
            hint.isVisible = true
        }

        hint.animate()
            .alpha(targetAlpha)
            .setDuration(duration)
            .setInterpolator(FastOutSlowInInterpolator())
            .withEndAction {
                if (!visible) hint.isVisible = false
            }
            .start()
    }

    private fun animatePadding(newPaddingLeft: Int, newPaddingRight: Int) {
        paddingAnimator?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            paddingAnimator = null
            setPadding(newPaddingLeft, paddingTop, newPaddingRight, paddingBottom)
            return
        }
        val startPaddingLeft = paddingLeft
        val startPaddingRight = paddingRight
        if (startPaddingLeft == newPaddingLeft && startPaddingRight == newPaddingRight) {
            return
        }

        val progressProperty = object : FloatProperty<AllAppsSearchInput>("searchPaddingProgress") {
            override fun setValue(view: AllAppsSearchInput, progress: Float) {
                val leftPadding = startPaddingLeft + (newPaddingLeft - startPaddingLeft) * progress
                val rightPadding = startPaddingRight + (newPaddingRight - startPaddingRight) * progress
                view.setPadding(leftPadding.toInt(), view.paddingTop, rightPadding.toInt(), view.paddingBottom)
            }

            override fun get(view: AllAppsSearchInput): Float = 0f
        }

        paddingAnimator = SpringAnimationBuilder(context)
            .setStiffness(420f)
            .setDampingRatio(0.75f)
            .setStartValue(0f)
            .setEndValue(1f)
            .setMinimumVisibleChange(DynamicAnimation.MIN_VISIBLE_CHANGE_SCALE)
            .build(this, progressProperty)
            .also { it.start() }
    }

    override fun setFocusedResultTitle(title: CharSequence?, sub: CharSequence?, showArrow: Boolean) {
        focusedResultTitle = title?.toString().orEmpty()
        updateHint()
    }

    override fun refreshResults() {
        onAppsUpdated()
    }

    private fun updateHint() {
        val inputString = input.text.toString()
        val inputLowerCase = inputString.lowercase(Locale.getDefault())
        val focusedLowerCase = focusedResultTitle.lowercase(Locale.getDefault())
        if (canShowHint &&
            inputLowerCase.isNotEmpty() &&
            focusedLowerCase.isNotEmpty() &&
            focusedLowerCase.matches(Regex("^[\\x00-\\x7F]*$")) &&
            focusedLowerCase.startsWith(inputLowerCase)
        ) {
            val hintColor = Themes.getAttrColor(context, android.R.attr.textColorTertiary)
            val hintText = SpannableStringBuilder(inputString)
                .append(focusedLowerCase.substring(inputLowerCase.length))
            hintText.setSpan(ForegroundColorSpan(Color.TRANSPARENT), 0, inputLowerCase.length, SPAN_POINT_MARK)
            hintText.setSpan(ForegroundColorSpan(hintColor), inputLowerCase.length, hintText.length, SPAN_POINT_MARK)
            hint.text = hintText
            hint.isVisible = true
        }
    }

    override fun onGlobalLayout() {
        canShowHint = input.layout?.getEllipsisCount(0) == 0
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        launcher.deviceProfile.inv.addOnChangeListener(this)
        if (::appsView.isInitialized) {
            appsView.appsStore?.addUpdateListener(this)
        }
        viewTreeObserver.addOnGlobalLayoutListener(this)
        if (blurHardwareSupported && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val wm = context.getSystemService(WindowManager::class.java)
            if (wm != null) {
                supportBlur = wm.isCrossWindowBlurEnabled
                runCatching { wm.addCrossWindowBlurEnabledListener(crossWindowBlurListener) }
            }
        }

        // Pre-draw retries until both Compose-required owners belong to the final attached tree.
        scheduleQsbCompositionRecreation()
    }

    override fun onDetachedFromWindow() {
        removeQsbCompositionPreDrawListener()
        if (blurHardwareSupported && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val wm = context.getSystemService(WindowManager::class.java)
            if (wm != null) {
                runCatching { wm.removeCrossWindowBlurEnabledListener(crossWindowBlurListener) }
            }
        }
        super.onDetachedFromWindow()
        launcher.deviceProfile.inv.removeOnChangeListener(this)
        if (::appsView.isInitialized) {
            appsView.appsStore?.removeUpdateListener(this)
        }
        viewTreeObserver.removeOnGlobalLayoutListener(this)
        setDirectFocus(false)
    }

    override fun onAppsUpdated() {
        searchBarController.refreshSearchResult()
    }

    override fun initializeSearch(appsView: ActivityAllAppsContainerView<*>) {
        apps = appsView.searchResultList as LawnchairAlphabeticalAppsList<*>
        this.appsView = appsView
        val algorithm = LawnchairSearchAlgorithm.create(context)
        this.searchAlgorithm = algorithm
        searchBarController.initialize(
            algorithm,
            input,
            launcher,
            this,
        )
        input.initialize(appsView)
    }

    override fun resetSearch() {
        // Closing search ends the typing session, so the next query starts without old results.
        searchAlgorithm?.cancel(true)
        searchBarController.reset()
    }

    override fun setDirectFocus(directFocus: Boolean) {
        isDirectFocus = directFocus
    }

    override fun preDispatchKeyEvent(event: KeyEvent) {
        // Determine if the key event was actual text, if so, focus the search bar and then dispatch
        // the key normally so that it can process this key event
        if (!searchBarController.isSearchFieldFocused && event.action == KeyEvent.ACTION_DOWN) {
            val unicodeChar = event.unicodeChar
            val isKeyNotWhitespace = unicodeChar > 0 &&
                !Character.isWhitespace(unicodeChar) &&
                !Character.isSpaceChar(unicodeChar)
            if (isKeyNotWhitespace) {
                val gotKey = TextKeyListener.getInstance().onKeyDown(input, searchQueryBuilder, event.keyCode, event)
                if (gotKey && searchQueryBuilder.isNotEmpty()) {
                    searchBarController.focusSearchField()
                }
            }
        }
    }

    override fun onSearchResult(query: String, items: ArrayList<AdapterItem>?) {
        // Unlocking a profile refreshes app search while its successful callback exits search.
        // A queued provider result must not reopen the old query after that reset.
        if (query != Utilities.trim(input.text)) return
        if (items != null) {
            apps.setSearchResults(items)
            notifyResultChanged()
            appsView.setSearchResults(items)
            (appsView.mainAdapterProvider as? LawnchairSearchAdapterProvider)?.onSearchResultsShown(query)
        }
    }

    override fun clearSearchResult() {
        (appsView.mainAdapterProvider as? LawnchairSearchAdapterProvider)?.onSearchCleared()
        if (apps.setSearchResults(null)) {
            notifyResultChanged()
        }

        // Clear the search query
        searchQueryBuilder.clear()
        searchQueryBuilder.clearSpans()
        Selection.setSelection(searchQueryBuilder, 0)
        appsView.onClearSearchResult()
        appsView.floatingHeaderView?.setFloatingRowsCollapsed(false)
    }

    private fun notifyResultChanged() {
        appsView.mSearchRecyclerView.onSearchResultsChanged()
    }

    override fun setInsets(insets: Rect) {
        (layoutParams as MarginLayoutParams).apply {
            topMargin = when {
                hideSearchBar -> 0

                // Sheet mode already pads the container with status-bar insets; only clear the
                // drag handle. Re-applying insets.top here created the large empty band under it.
                launcher.deviceProfile.shouldShowAllAppsOnSheet() ->
                    resources.getDimensionPixelSize(R.dimen.bottom_sheet_handle_area_height)

                // Tucked up into the status bar for tighter spacing, but never over a camera cutout.
                else -> max(
                    max(-allAppsSearchVerticalOffset, insets.top - qsbMarginTopAdjusting),
                    launcher.window?.decorView?.rootWindowInsets?.displayCutout?.safeInsetTop ?: 0,
                )
            }
        }
        requestLayout()
    }

    override fun getEditText() = input

    override fun setBackgroundVisibility(visible: Boolean, maxAlpha: Float) {
        bgVisible = visible
        bgAlpha = maxAlpha
    }

    override fun getBackgroundVisibility(): Boolean {
        return bgVisible
    }

    override fun onIdpChanged(modelPropertiesChanged: Boolean) {
        setupPadding()
        invalidate()
        requestLayout()
    }
}
