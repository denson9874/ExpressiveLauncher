/*
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

package app.lawnchair.allapps

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.lawnchair.DeviceProfileOverrides
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.ReloadHelper
import app.lawnchair.ui.preferences.destinations.drawerRowsToSliderIndex
import app.lawnchair.ui.preferences.destinations.sliderIndexToDrawerRows
import com.android.launcher3.DeviceProfile
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.allapps.ActivityAllAppsContainerView
import com.android.launcher3.deviceprofile.AllAppsProfile
import com.google.common.truth.Truth.assertThat
import com.patrykmichalik.opto.core.firstBlocking
import com.patrykmichalik.opto.core.setBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [37],
    application = Application::class,
    shadows = [AppDrawerRowsAndCutoutTest.ShadowReloadHelper::class],
)
@ConscryptMode(ConscryptMode.Mode.OFF)
class AppDrawerRowsAndCutoutTest {

    @Implements(ReloadHelper::class)
    class ShadowReloadHelper {
        @Implementation
        fun reloadGrid() {
            reloadGridCount++
        }

        @Implementation
        fun recreate() {
            // No-op for unit tests.
        }

        companion object {
            var reloadGridCount = 0
        }
    }

    private lateinit var context: Context
    private lateinit var prefs2: PreferenceManager2

    private fun <T> allocate(type: Class<T>): T {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val unsafe = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }
            .get(null)
        @Suppress("UNCHECKED_CAST")
        return unsafeClass.getMethod("allocateInstance", Class::class.java)
            .invoke(unsafe, type) as T
    }

    @Before
    fun setUp() {
        ShadowReloadHelper.reloadGridCount = 0
        context = ApplicationProvider.getApplicationContext()
        prefs2 = PreferenceManager2.getInstance(context)
        prefs2.drawerRows.setBlocking(0)
        prefs2.drawerRowsUnfolded.setBlocking(0)
        prefs2.refreshCachedPreferences()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun autoRows_zeroTargetPreservesBaseHeightAndAppliesMultiplier() {
        assertThat(
            AllAppsProfile.applyCellHeightOverrides(
                baseCellHeightPx = 280,
                cellContentHeightPx = 200,
                availableHeightPx = 2000,
                targetRows = 0,
                cellHeightMultiplier = 1.0f,
            ),
        ).isEqualTo(280)

        assertThat(
            AllAppsProfile.applyCellHeightOverrides(
                baseCellHeightPx = 250,
                cellContentHeightPx = 180,
                availableHeightPx = 2000,
                targetRows = 0,
                cellHeightMultiplier = 1.2f,
            ),
        ).isEqualTo(300)

        // Never collapses below cellContentHeightPx even at minimum 0.3f Row height multiplier.
        assertThat(
            AllAppsProfile.applyCellHeightOverrides(
                baseCellHeightPx = 250,
                cellContentHeightPx = 180,
                availableHeightPx = 2000,
                targetRows = 0,
                cellHeightMultiplier = 0.3f,
            ),
        ).isEqualTo(180)
    }

    @Test
    fun explicitRows_dividesAvailableHeightAndClampsAtCellContentHeight() {
        assertThat(
            AllAppsProfile.applyCellHeightOverrides(
                baseCellHeightPx = 280,
                cellContentHeightPx = 200,
                availableHeightPx = 1800,
                targetRows = 6,
                cellHeightMultiplier = 1.0f,
            ),
        ).isEqualTo(300)

        assertThat(
            AllAppsProfile.applyCellHeightOverrides(
                baseCellHeightPx = 280,
                cellContentHeightPx = 200,
                availableHeightPx = 2000,
                targetRows = 5,
                cellHeightMultiplier = 1.1f,
            ),
        ).isEqualTo(440)

        assertThat(
            AllAppsProfile.applyCellHeightOverrides(
                baseCellHeightPx = 280,
                cellContentHeightPx = 195,
                availableHeightPx = 1500,
                targetRows = 10,
                cellHeightMultiplier = 0.8f,
            ),
        ).isEqualTo(195)
    }

    @Test
    fun cutoutSafeTopPadding_hiddenSearchBarClampsToStatusBarInset() {
        val padding = ActivityAllAppsContainerView.computeHandheldSafeTopPadding(
            /* baseTopPaddingPx = */ 0,
            /* statusBarTopInsetPx = */ 136,
            /* isSheet = */ false,
            /* isSearchBarHidden = */ true,
            /* isFloatingSearchBar = */ false,
            /* floatingExtraPx = */ 42,
        )
        assertThat(padding).isEqualTo(136)

        // Floating search bar at bottom also clears status-bar/cutout inset + floatingExtraPx.
        val floatingPadding = ActivityAllAppsContainerView.computeHandheldSafeTopPadding(
            /* baseTopPaddingPx = */ 0,
            /* statusBarTopInsetPx = */ 136,
            /* isSheet = */ false,
            /* isSearchBarHidden = */ false,
            /* isFloatingSearchBar = */ true,
            /* floatingExtraPx = */ 42,
        )
        assertThat(floatingPadding).isEqualTo(178)

        // Standard top-pinned search bar already applies statusBarTopInsetPx via search container
        // topMargin, so container topPadding must not double-apply statusBarTopInsetPx.
        val pinnedSearchPadding = ActivityAllAppsContainerView.computeHandheldSafeTopPadding(
            /* baseTopPaddingPx = */ 0,
            /* statusBarTopInsetPx = */ 136,
            /* isSheet = */ false,
            /* isSearchBarHidden = */ false,
            /* isFloatingSearchBar = */ false,
            /* floatingExtraPx = */ 42,
        )
        assertThat(pinnedSearchPadding).isEqualTo(0)
    }

    @Test
    fun cutoutSafeTopPadding_preservesUserExtraTopPaddingAboveCutoutFloor() {
        val padding = ActivityAllAppsContainerView.computeHandheldSafeTopPadding(
            /* baseTopPaddingPx = */ 64,
            /* statusBarTopInsetPx = */ 136,
            /* isSheet = */ false,
            /* isSearchBarHidden = */ true,
            /* isFloatingSearchBar = */ false,
            /* floatingExtraPx = */ 42,
        )
        assertThat(padding).isEqualTo(200)
    }

    @Test
    fun cutoutSafeTopPadding_bottomSheetModePreservesSheetPaddingAndClampsCutoutFloor() {
        val padding = ActivityAllAppsContainerView.computeHandheldSafeTopPadding(
            /* baseTopPaddingPx = */ 180,
            /* statusBarTopInsetPx = */ 136,
            /* isSheet = */ true,
            /* isSearchBarHidden = */ true,
            /* isFloatingSearchBar = */ true,
            /* floatingExtraPx = */ 42,
        )
        assertThat(padding).isEqualTo(180)

        // When allAppsSheetForHandheld is enabled and DeviceProfile.updateInsets updates live
        // status-bar/cutout insets without recomputing allAppsPadding.top, sheet mode must still
        // clamp at statusBarTopInsetPx.
        val clampedSheetPadding = ActivityAllAppsContainerView.computeHandheldSafeTopPadding(
            /* baseTopPaddingPx = */ 0,
            /* statusBarTopInsetPx = */ 136,
            /* isSheet = */ true,
            /* isSearchBarHidden = */ true,
            /* isFloatingSearchBar = */ false,
            /* floatingExtraPx = */ 0,
        )
        assertThat(clampedSheetPadding).isEqualTo(136)
    }

    @Test
    fun allAppsRowsAvailableHeight_subtractsTopPaddingSheetHandleSearchHeaderAndBottomInset() {
        // 1080x2400 phone with allAppsSheetForHandheld=true, visible search bar, 100% top padding:
        // 2400 - 136 (top) - 0 (extra) - 95 (sheet handle) - 168 (search header) - 74 (bottom) = 1927
        val visibleSearchViewportPx = DeviceProfile.computeAllAppsRowsAvailableHeightPx(
            /* totalHeightPx = */ 2400,
            /* topInsetPx = */ 136,
            /* sheetTopPaddingPx = */ 136,
            /* iconSizePx = */ 140,
            /* drawerPaddingTopFactor = */ 1.0f,
            /* isSheet = */ true,
            /* sheetHandleAreaHeightPx = */ 95,
            /* hideSearchBar = */ false,
            /* searchHeaderTopMarginPx = */ 168,
            /* bottomInsetPx = */ 74,
        )
        assertThat(visibleSearchViewportPx).isEqualTo(1927)

        // Hidden search bar + 150% user top padding (round(140 * 0.5) = 70px):
        // 2400 - 136 - 70 - 95 - 0 - 74 = 2025
        val hiddenSearchExtraTopViewportPx = DeviceProfile.computeAllAppsRowsAvailableHeightPx(
            /* totalHeightPx = */ 2400,
            /* topInsetPx = */ 136,
            /* sheetTopPaddingPx = */ 0,
            /* iconSizePx = */ 140,
            /* drawerPaddingTopFactor = */ 1.5f,
            /* isSheet = */ true,
            /* sheetHandleAreaHeightPx = */ 95,
            /* hideSearchBar = */ true,
            /* searchHeaderTopMarginPx = */ 168,
            /* bottomInsetPx = */ 74,
        )
        assertThat(hiddenSearchExtraTopViewportPx).isEqualTo(2025)

        // Never returns negative even under degenerate multi-window bounds.
        assertThat(
            DeviceProfile.computeAllAppsRowsAvailableHeightPx(
                /* totalHeightPx = */ 200,
                /* topInsetPx = */ 136,
                /* sheetTopPaddingPx = */ 136,
                /* iconSizePx = */ 140,
                /* drawerPaddingTopFactor = */ 2.0f,
                /* isSheet = */ true,
                /* sheetHandleAreaHeightPx = */ 95,
                /* hideSearchBar = */ false,
                /* searchHeaderTopMarginPx = */ 168,
                /* bottomInsetPx = */ 74,
            ),
        ).isEqualTo(0)
    }

    @Test
    fun drawerRowsPreferencesSliderMappingAndIdpOverrides_roundTripCleanly() {
        assertThat(prefs2.drawerRows.firstBlocking()).isEqualTo(0)
        assertThat(prefs2.drawerRowsUnfolded.firstBlocking()).isEqualTo(0)

        ShadowReloadHelper.reloadGridCount = 0
        prefs2.drawerRows.setBlocking(7)
        prefs2.drawerRowsUnfolded.setBlocking(5)
        prefs2.refreshCachedPreferences()
        shadowOf(Looper.getMainLooper()).idle()

        assertThat(prefs2.drawerRows.firstBlocking()).isEqualTo(7)
        assertThat(prefs2.drawerRowsUnfolded.firstBlocking()).isEqualTo(5)
        assertThat(ShadowReloadHelper.reloadGridCount).isAtLeast(2)

        // Slider stops: 0 -> Auto (0), 1..7 -> 4..10 rows
        assertThat(drawerRowsToSliderIndex(0)).isEqualTo(0)
        assertThat(sliderIndexToDrawerRows(0)).isEqualTo(0)
        for (rows in 4..10) {
            val idx = drawerRowsToSliderIndex(rows)
            assertThat(idx).isEqualTo(rows - 3)
            assertThat(sliderIndexToDrawerRows(idx)).isEqualTo(rows)
        }

        // DeviceProfileOverrides.Options.applyUi preserves XML default when numAllAppsRows == 0
        // and overrides numAllAppsRowsForCellHeightCalculation when numAllAppsRows in 4..10.
        fun emptyIdp(defaultCalcRows: Int): InvariantDeviceProfile =
            allocate(InvariantDeviceProfile::class.java).apply {
                numFolderRows = IntArray(4)
                numFolderColumns = IntArray(4)
                iconSize = FloatArray(4) { 60f }
                allAppsIconSize = FloatArray(4) { 60f }
                allAppsIconTextSize = FloatArray(4) { 14f }
                numShownHotseatIcons = 4
                numDatabaseHotseatIcons = 4
                numAllAppsRowsForCellHeightCalculation = defaultCalcRows
                defaultNumAllAppsRowsForCellHeightCalculation = defaultCalcRows
            }

        val autoIdp = emptyIdp(defaultCalcRows = 5)
        DeviceProfileOverrides.Options(
            numAllAppsColumns = 4,
            numFolderRows = 3,
            numFolderColumns = 3,
            iconSizeFactor = 1f,
            allAppsIconSizeFactor = 1f,
            allAppsIconTextSizeFactor = 1f,
            enableTaskbarOnPhone = false,
            numAllAppsRows = 0,
            foldableUnfoldedAllAppsRows = -1,
        ).applyUi(autoIdp)
        assertThat(autoIdp.numAllAppsRowsForCellHeightCalculation).isEqualTo(5)
        assertThat(autoIdp.numAllAppsRows).isEqualTo(0)

        val explicitIdp = emptyIdp(defaultCalcRows = 5)
        DeviceProfileOverrides.Options(
            numAllAppsColumns = 4,
            numFolderRows = 3,
            numFolderColumns = 3,
            iconSizeFactor = 1f,
            allAppsIconSizeFactor = 1f,
            allAppsIconTextSizeFactor = 1f,
            enableTaskbarOnPhone = false,
            numAllAppsRows = 8,
            foldableUnfoldedAllAppsRows = 6,
        ).applyUi(explicitIdp)
        assertThat(explicitIdp.numAllAppsRowsForCellHeightCalculation).isEqualTo(8)
        assertThat(explicitIdp.numAllAppsRows).isEqualTo(8)
        assertThat(explicitIdp.numUnfoldedAllAppsRows).isEqualTo(6)

        // Transitioning explicit (8) -> Auto (0) on the same InvariantDeviceProfile instance
        // must restore defaultNumAllAppsRowsForCellHeightCalculation (5).
        DeviceProfileOverrides.Options(
            numAllAppsColumns = 4,
            numFolderRows = 3,
            numFolderColumns = 3,
            iconSizeFactor = 1f,
            allAppsIconSizeFactor = 1f,
            allAppsIconTextSizeFactor = 1f,
            enableTaskbarOnPhone = false,
            numAllAppsRows = 0,
            foldableUnfoldedAllAppsRows = 0,
        ).applyUi(explicitIdp)
        assertThat(explicitIdp.numAllAppsRowsForCellHeightCalculation).isEqualTo(5)
        assertThat(explicitIdp.numAllAppsRows).isEqualTo(0)
        assertThat(explicitIdp.numUnfoldedAllAppsRows).isEqualTo(0)
    }
}
