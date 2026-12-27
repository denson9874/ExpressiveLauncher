package com.android.launcher3.uioverrides.states

import android.app.Application
import com.android.launcher3.LauncherState
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = Application::class)
class OverviewStateClearAllVisibilityTest {

    @Test
    fun foldedPhonePortrait_withClearAllActionEnabled_usesOverviewActionsOnly() {
        val elements = OverviewState.computeVisibleElements(
            /* recentsActionClearAll = */ true,
            /* actionsHiddenInMenu = */ false,
            /* actionsHiddenByRotation = */ false,
            /* isPhone = */ true,
            /* isLandscape = */ false,
            /* showTabletFloatingSearch = */ false,
            /* isSplitSelectionActive = */ false,
        )
        assertThat(elements and LauncherState.OVERVIEW_ACTIONS).isNotEqualTo(0)
        assertThat(elements and LauncherState.CLEAR_ALL_BUTTON).isEqualTo(0)
    }

    @Test
    fun unfoldedTabletGridOverview_withClearAllActionEnabled_fallsBackToClearAllButton() {
        val elements = OverviewState.computeVisibleElements(
            /* recentsActionClearAll = */ true,
            /* actionsHiddenInMenu = */ true,
            /* actionsHiddenByRotation = */ false,
            /* isPhone = */ false,
            /* isLandscape = */ false,
            /* showTabletFloatingSearch = */ false,
            /* isSplitSelectionActive = */ false,
        )
        assertThat(elements and LauncherState.CLEAR_ALL_BUTTON).isNotEqualTo(0)
        assertThat(elements and LauncherState.ADD_DESK_BUTTON).isNotEqualTo(0)
    }

    @Test
    fun unfoldedTabletGridOverview_splitSelectionActive_hidesClearAllAndAddDesk() {
        val elements = OverviewState.computeVisibleElements(
            /* recentsActionClearAll = */ true,
            /* actionsHiddenInMenu = */ true,
            /* actionsHiddenByRotation = */ false,
            /* isPhone = */ false,
            /* isLandscape = */ false,
            /* showTabletFloatingSearch = */ false,
            /* isSplitSelectionActive = */ true,
        )
        assertThat(elements and LauncherState.CLEAR_ALL_BUTTON).isEqualTo(0)
        assertThat(elements and LauncherState.ADD_DESK_BUTTON).isEqualTo(0)
    }

    @Test
    fun phoneFakeLandscape_withActionsHiddenByRotation_fallsBackToClearAllButton() {
        val elements = OverviewState.computeVisibleElements(
            /* recentsActionClearAll = */ true,
            /* actionsHiddenInMenu = */ false,
            /* actionsHiddenByRotation = */ true,
            /* isPhone = */ true,
            /* isLandscape = */ false,
            /* showTabletFloatingSearch = */ false,
            /* isSplitSelectionActive = */ false,
        )
        assertThat(elements and LauncherState.CLEAR_ALL_BUTTON).isNotEqualTo(0)
    }

    @Test
    fun clearAllActionDisabled_includesClearAllButtonOnPhonePortrait() {
        val elements = OverviewState.computeVisibleElements(
            /* recentsActionClearAll = */ false,
            /* actionsHiddenInMenu = */ false,
            /* actionsHiddenByRotation = */ false,
            /* isPhone = */ true,
            /* isLandscape = */ false,
            /* showTabletFloatingSearch = */ false,
            /* isSplitSelectionActive = */ false,
        )
        assertThat(elements and LauncherState.CLEAR_ALL_BUTTON).isNotEqualTo(0)
        assertThat(elements and LauncherState.FLOATING_SEARCH_BAR).isNotEqualTo(0)
    }
}
