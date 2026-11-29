package app.lawnchair.smartspace

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.View.MeasureSpec.EXACTLY
import android.view.View.MeasureSpec.makeMeasureSpec
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.VisibleForTesting
import androidx.viewpager.widget.ViewPager
import app.lawnchair.smartspace.model.SmartspaceTarget
import app.lawnchair.smartspace.provider.SmartspaceProvider
import com.android.launcher3.R
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

class BcSmartspaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    var previewMode: Boolean = false,
) : FrameLayout(context, attrs) {

    private val provider = SmartspaceProvider.INSTANCE.get(context)

    private lateinit var viewPager: ViewPager
    private lateinit var indicator: PageIndicator
    private val adapter = CardPagerAdapter(context)
    private var scrollState = ViewPager.SCROLL_STATE_IDLE
    private var pendingTargets: List<SmartspaceTarget>? = null

    @VisibleForTesting
    internal var runningAnimation: Animator? = null
    private var animatingOldCard: View? = null
    private var animatingOverlayParent: ViewGroup? = null
    private var isViewVisible = false
    private var suppressNextAnimation = false
    private var collectionScope: CoroutineScope? = null
    private var targetsJob: Job? = null

    @VisibleForTesting
    internal fun getAnimatingOldCardForTesting(): View? = animatingOldCard

    @VisibleForTesting
    internal fun isCollectingTargetsForTesting(): Boolean = targetsJob?.isActive == true

    @VisibleForTesting
    internal fun getCardAtPositionForTesting(position: Int): BcSmartspaceCard? = adapter.getCardAtPosition(position)

    @VisibleForTesting
    internal fun onSmartspaceTargetsUpdateForTesting(targets: List<SmartspaceTarget>) {
        onSmartspaceTargetsUpdate(targets)
    }

    override fun onFinishInflate() {
        super.onFinishInflate()
        viewPager = findViewById<ViewPager>(R.id.smartspace_card_pager)!!
        viewPager.isSaveEnabled = false
        indicator = findViewById<PageIndicator>(R.id.smartspace_page_indicator)!!

        viewPager.addOnPageChangeListener(object : ViewPager.OnPageChangeListener {
            override fun onPageScrolled(
                position: Int,
                positionOffset: Float,
                positionOffsetPixels: Int,
            ) {
                indicator.setPageOffset(position, positionOffset)
            }

            override fun onPageSelected(position: Int) {
            }

            override fun onPageScrollStateChanged(state: Int) {
                scrollState = state
                if (state == 0) {
                    pendingTargets?.let {
                        pendingTargets = null
                        onSmartspaceTargetsUpdate(it)
                    }
                }
            }
        })

        viewPager.adapter = adapter
        if (isAttachedToWindow) {
            isViewVisible = windowVisibility == VISIBLE && isShown
            updateTargetsCollection()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isViewVisible = windowVisibility == VISIBLE && isShown
        updateTargetsCollection()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        isViewVisible = isVisible
        updateTargetsCollection()
    }

    private fun updateTargetsCollection() {
        if (!::viewPager.isInitialized) return
        if (isAttachedToWindow && isViewVisible) {
            if (targetsJob?.isActive == true) return
            if (viewPager.adapter !== adapter) {
                viewPager.adapter = adapter
            }
            if (adapter.count > 0) {
                suppressNextAnimation = true
            }
            val scope = collectionScope ?: CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also {
                collectionScope = it
            }
            val targets = if (previewMode) provider.previewTargets else provider.targets
            targetsJob = targets
                .onEach(::onSmartspaceTargetsUpdate)
                .launchIn(scope)
        } else {
            stopTargetsCollection()
        }
    }

    private fun stopTargetsCollection() {
        targetsJob?.cancel()
        targetsJob = null
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val smartspaceHeight =
            context.resources.getDimensionPixelSize(R.dimen.enhanced_smartspace_height)
        if (height <= 0 || height >= smartspaceHeight) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            scaleX = 1f
            scaleY = 1f
            return
        }

        val scale = height.toFloat() / smartspaceHeight.toFloat()
        val width = (MeasureSpec.getSize(widthMeasureSpec).toFloat() / scale).roundToInt()
        super.onMeasure(
            makeMeasureSpec(width, EXACTLY),
            makeMeasureSpec(smartspaceHeight, EXACTLY),
        )
        scaleX = scale
        scaleY = scale
        pivotX = 0f
        pivotY = smartspaceHeight.toFloat() / 2f
    }

    override fun setOnLongClickListener(l: OnLongClickListener?) {
        viewPager.setOnLongClickListener(l)
    }

    private fun onSmartspaceTargetsUpdate(targets: List<SmartspaceTarget>) {
        if (adapter.count > 1 && scrollState != ViewPager.SCROLL_STATE_IDLE) {
            pendingTargets = targets
            return
        }

        val sortedTargets = targets.sortedByDescending { it.score }.toMutableList()
        val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL
        if (isRtl) {
            sortedTargets.reverse()
        }
        if (adapter.hasSameContent(sortedTargets)) {
            suppressNextAnimation = false
            return
        }

        val currentItem = viewPager.currentItem
        val oldTargetId = adapter.getTargetAtPosition(currentItem)?.id
        val oldCard = adapter.getCardAtPosition(currentItem)
        adapter.setTargets(sortedTargets)
        val count = adapter.count
        var selectedIndex = 0
        if (count > 0) {
            val targetIndex = if (oldTargetId != null) {
                sortedTargets.indexOfFirst { it.id == oldTargetId }
            } else {
                -1
            }
            val newIndex = if (targetIndex != -1) targetIndex else currentItem.coerceIn(0 until count)
            selectedIndex = if (isRtl) {
                (count - 1 - newIndex).coerceIn(0 until count)
            } else {
                newIndex
            }
            viewPager.setCurrentItem(selectedIndex, false)
        }
        indicator.setNumPages(targets.size)
        val newTargetId = if (count > 0) sortedTargets.getOrNull(selectedIndex)?.id else null
        val shouldAnimate = !suppressNextAnimation &&
            oldTargetId != null &&
            newTargetId != oldTargetId
        suppressNextAnimation = false
        if (shouldAnimate) {
            oldCard?.let { animateSmartspaceUpdate(it) }
        }
    }

    override fun onDetachedFromWindow() {
        isViewVisible = false
        stopTargetsCollection()
        collectionScope?.cancel()
        collectionScope = null
        runningAnimation?.cancel()
        clearRunningAnimationOverlay()
        super.onDetachedFromWindow()
    }

    private fun clearRunningAnimationOverlay() {
        animatingOldCard?.let { card ->
            animatingOverlayParent?.overlay?.remove(card)
        }
        animatingOldCard = null
        animatingOverlayParent = null
        if (::viewPager.isInitialized) {
            viewPager.translationY = 0f
        }
        runningAnimation = null
    }

    @VisibleForTesting
    internal fun animateSmartspaceUpdate(oldCard: BcSmartspaceCard) {
        if (runningAnimation != null || oldCard.parent != null) return

        if (!ValueAnimator.areAnimatorsEnabled()) {
            if (::viewPager.isInitialized) {
                viewPager.translationY = 0f
            }
            return
        }

        val animParent = viewPager.parent as? ViewGroup ?: return
        oldCard.measure(makeMeasureSpec(viewPager.width, EXACTLY), makeMeasureSpec(viewPager.height, EXACTLY))
        oldCard.layout(viewPager.left, viewPager.top, viewPager.right, viewPager.bottom)
        val shift = resources.getDimension(R.dimen.enhanced_smartspace_dismiss_margin)
        val animator = AnimatorSet()
        animator.play(
            ObjectAnimator.ofFloat(
                oldCard,
                View.TRANSLATION_Y,
                0f,
                (-height).toFloat() - shift,
            ),
        )
        animator.play(ObjectAnimator.ofFloat(oldCard, View.ALPHA, 1f, 0f))
        animator.play(
            ObjectAnimator.ofFloat(
                viewPager,
                View.TRANSLATION_Y,
                height.toFloat() + shift,
                0f,
            ),
        )
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationStart(animation: Animator) {
                animatingOverlayParent = animParent
                animatingOldCard = oldCard
                animParent.overlay.add(oldCard)
            }

            override fun onAnimationCancel(animation: Animator) {
                clearRunningAnimationOverlay()
            }

            override fun onAnimationEnd(animation: Animator) {
                clearRunningAnimationOverlay()
            }
        })
        runningAnimation = animator
        animator.start()
    }
}
