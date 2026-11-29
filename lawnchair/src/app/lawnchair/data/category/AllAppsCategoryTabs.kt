package app.lawnchair.data.category

import android.content.Context
import android.graphics.drawable.InsetDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import androidx.appcompat.content.res.AppCompatResources
import app.lawnchair.theme.color.tokens.ColorStateListTokens
import app.lawnchair.theme.drawable.DrawableTokens
import com.android.launcher3.R
import com.android.launcher3.allapps.FloatingHeaderRow
import com.android.launcher3.allapps.FloatingHeaderView
import kotlin.math.roundToInt

/**
 * Scrollable chip bar for filtering All Apps by smart categories.
 * Implements [FloatingHeaderRow] to smoothly integrate into [FloatingHeaderView].
 */
class AllAppsCategoryTabs @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : HorizontalScrollView(context, attrs, defStyleAttr),
    FloatingHeaderRow {

    private val container = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
    }

    fun interface OnCategorySelectedListener {
        fun onCategorySelected(category: AppCategory)
    }

    private val buttons = mutableMapOf<AppCategory, Button>()
    var onCategorySelectedListener: OnCategorySelectedListener? = null
    var selectedCategory: AppCategory = AppCategory.ALL
        private set

    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        clipToPadding = false
        val density = context.resources.displayMetrics.density
        val minTouchPx = (density * 48f).roundToInt()
        minimumHeight = minTouchPx
        addView(container)

        val marginPx = (density * 4f).roundToInt()
        val paddingHorizontal = (density * 16f).roundToInt()
        val paddingVertical = (density * 8f).roundToInt()
        val verticalInset = (density * 4f).roundToInt()
        val tabTextColors = runCatching {
            ColorStateListTokens.AllAppsTabText.resolve(context)
        }.getOrElse {
            AppCompatResources.getColorStateList(context, R.color.all_apps_tab_text)
        }

        AppCategory.values().forEach { category ->
            val button = Button(context).apply {
                text = context.getString(category.labelRes)
                setTextAppearance(R.style.AllAppsPersonalWorkTabStyle)
                val pillDrawable = runCatching {
                    DrawableTokens.AllAppsTabsBackground.resolve(context)
                }.getOrElse {
                    AppCompatResources.getDrawable(context, R.drawable.all_apps_tabs_background)
                }
                background = InsetDrawable(pillDrawable, 0, verticalInset, 0, verticalInset)
                if (tabTextColors != null) {
                    setTextColor(tabTextColors)
                }
                setPadding(paddingHorizontal, paddingVertical, paddingHorizontal, paddingVertical)
                minHeight = minTouchPx
                minimumHeight = minTouchPx
                gravity = Gravity.CENTER
                isSelected = category == AppCategory.ALL
                isAllCaps = false
                textSize = 13f

                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    setMargins(marginPx, 0, marginPx, 0)
                }
                layoutParams = lp

                setOnClickListener {
                    selectCategory(category)
                }
            }
            buttons[category] = button
            container.addView(button)
        }
    }

    fun selectCategory(category: AppCategory) {
        if (selectedCategory == category) return
        selectedCategory = category
        buttons.forEach { (cat, btn) ->
            btn.isSelected = (cat == category)
        }
        onCategorySelectedListener?.onCategorySelected(category)
    }

    override fun setup(parent: FloatingHeaderView?, allRows: Array<out FloatingHeaderRow>?, tabsHidden: Boolean) {
        // No special multi-row dependency required
    }

    // FloatingHeaderView adds up every row's expected height to place the app list, visible or
    // not, so a hidden row must report none: with Smart Categories off, the list started one
    // tab row lower, below an empty band. Include vertical margins so the top app row never
    // overlaps the category chips.
    override fun getExpectedHeight(): Int {
        if (visibility == View.GONE) return 0
        val minRowHeight = context.resources.getDimensionPixelSize(R.dimen.all_apps_header_pill_height)
        val verticalMargins = (layoutParams as? MarginLayoutParams)?.let { it.topMargin + it.bottomMargin } ?: 0
        return maxOf(minRowHeight, measuredHeight) + verticalMargins
    }

    override fun shouldDraw(): Boolean = visibility != View.GONE

    override fun hasVisibleContent(): Boolean = visibility != View.GONE

    override fun setVerticalScroll(scroll: Int, isScrolledOut: Boolean) {
        if (visibility == View.GONE) return
        visibility = if (isScrolledOut) View.INVISIBLE else View.VISIBLE
        if (!isScrolledOut) {
            translationY = scroll.toFloat()
        }
    }

    override fun getTypeClass(): Class<out FloatingHeaderRow> = AllAppsCategoryTabs::class.java

    override fun getFocusedChild(): View? = findFocus()
}
