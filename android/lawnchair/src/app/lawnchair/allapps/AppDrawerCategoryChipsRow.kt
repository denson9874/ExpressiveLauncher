/*
 * Copyright 2026 Daryl Denson and Expressive Launcher contributors.
 * SPDX-License-Identifier: Apache-2.0
 * https://github.com/denson9874/ExpressiveLauncher
 */

package app.lawnchair.allapps

import android.content.Context
import android.util.AttributeSet
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.HorizontalScrollView
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.util.categorizeAppsWithSystemAndGoogle
import com.android.launcher3.R
import com.android.launcher3.allapps.FloatingHeaderRow
import com.android.launcher3.allapps.FloatingHeaderView
import com.android.launcher3.model.data.AppInfo
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup

/**
 * Material 3 horizontal filter chip row for filtering the app drawer by localized native
 * Android app categories.
 */
class AppDrawerCategoryChipsRow @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : HorizontalScrollView(context, attrs, defStyleAttr),
    FloatingHeaderRow {

    private val materialContext = ContextThemeWrapper(
        context,
        com.google.android.material.R.style.Theme_Material3_DynamicColors_DayNight,
    )
    private val chipGroup = ChipGroup(materialContext).apply {
        isSingleLine = true
        isSingleSelection = true
        isSelectionRequired = true
        val horizontalPadding = (16 * resources.displayMetrics.density).toInt()
        val verticalPadding = (4 * resources.displayMetrics.density).toInt()
        setPadding(horizontalPadding, verticalPadding, horizontalPadding, verticalPadding)
        chipSpacingHorizontal = (8 * resources.displayMetrics.density).toInt()
    }

    private var parentHeader: FloatingHeaderView? = null
    private var onCategorySelected: ((Set<String>?) -> Unit)? = null
    private var selectedCategory: String? = null
    private var categoriesToKeys: Map<String, Set<String>> = emptyMap()
    private var hasContent = false
    private var scrolledOut = false

    init {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
        addView(
            chipGroup,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT),
        )
        visibility = GONE
    }

    fun setOnCategorySelectedListener(listener: ((Set<String>?) -> Unit)?) {
        onCategorySelected = listener
    }

    fun updateApps(apps: Array<AppInfo>?) {
        val prefs2 = PreferenceManager2.getInstance(context)
        val prefs = PreferenceManager.getInstance(context)
        val enabled = prefs2.showDrawerCategoryChips.firstCached(prefs2) && prefs.drawerList.get()
        if (!enabled || apps.isNullOrEmpty()) {
            clearAndHide()
            return
        }

        val categorized = categorizeAppsWithSystemAndGoogle(apps.toList(), context)
        if (categorized.size < 2) {
            clearAndHide()
            return
        }

        val mapped = LinkedHashMap<String, Set<String>>(categorized.size)
        categorized.forEach { (category, list) ->
            mapped[category] = list.mapTo(HashSet()) { it.toComponentKey().toString() }
        }
        categoriesToKeys = mapped
        if (selectedCategory != null && !categoriesToKeys.containsKey(selectedCategory)) {
            selectedCategory = null
            onCategorySelected?.invoke(null)
        }

        rebuildChips()
        hasContent = true
        visibility = if (scrolledOut) INVISIBLE else VISIBLE
        parentHeader?.onHeightUpdated()
    }

    fun resetSelection() {
        if (selectedCategory == null) return
        selectedCategory = null
        if (chipGroup.childCount > 0) {
            val allChip = chipGroup.getChildAt(0) as? Chip
            allChip?.isChecked = true
        }
        onCategorySelected?.invoke(null)
    }

    private fun clearAndHide() {
        val wasVisible = hasContent
        hasContent = false
        categoriesToKeys = emptyMap()
        if (selectedCategory != null) {
            selectedCategory = null
            onCategorySelected?.invoke(null)
        }
        chipGroup.removeAllViews()
        visibility = GONE
        if (wasVisible) {
            parentHeader?.onHeightUpdated()
        }
    }

    private fun rebuildChips() {
        chipGroup.setOnCheckedStateChangeListener(null)
        chipGroup.removeAllViews()

        val allLabel = context.getString(R.string.category_all)
        val allChip = createFilterChip(allLabel, categoryTag = null).apply {
            isChecked = selectedCategory == null
        }
        chipGroup.addView(allChip)

        categoriesToKeys.keys.forEach { category ->
            val chip = createFilterChip(category, categoryTag = category).apply {
                isChecked = selectedCategory == category
            }
            chipGroup.addView(chip)
        }

        chipGroup.setOnCheckedStateChangeListener { group, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: View.NO_ID
            val chip = if (checkedId != View.NO_ID) group.findViewById<Chip>(checkedId) else null
            val category = chip?.tag as? String
            selectedCategory = category
            onCategorySelected?.invoke(category?.let { categoriesToKeys[it] })
        }
    }

    private fun createFilterChip(label: String, categoryTag: String?): Chip {
        return Chip(
            materialContext,
            null,
            com.google.android.material.R.attr.chipStyle,
        ).apply {
            id = View.generateViewId()
            text = label
            tag = categoryTag
            isCheckable = true
            isClickable = true
            isCheckedIconVisible = false
            setEnsureMinTouchTargetSize(false)
        }
    }

    override fun setup(
        parent: FloatingHeaderView,
        allRows: Array<FloatingHeaderRow>,
        tabsHidden: Boolean,
    ) {
        parentHeader = parent
    }

    override fun getExpectedHeight(): Int {
        if (!hasVisibleContent()) return 0
        val measured = if (measuredHeight > 0) {
            measuredHeight
        } else {
            (48 * resources.displayMetrics.density).toInt()
        }
        return measured
    }

    override fun shouldDraw(): Boolean = hasVisibleContent() && !scrolledOut

    override fun hasVisibleContent(): Boolean = hasContent

    override fun setVerticalScroll(scroll: Int, isScrolledOut: Boolean) {
        scrolledOut = isScrolledOut
        if (!hasContent) {
            visibility = GONE
            return
        }
        visibility = if (isScrolledOut) INVISIBLE else VISIBLE
        if (!isScrolledOut) {
            translationY = scroll.toFloat()
        }
    }

    override fun getTypeClass(): Class<out FloatingHeaderRow> = AppDrawerCategoryChipsRow::class.java

    override fun getFocusedChild(): View? = if (hasContent) chipGroup else null
}
