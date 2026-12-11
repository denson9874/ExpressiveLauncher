package app.lawnchair.util

import android.app.Application
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Verifies All Apps frosted header glass margins do not double-apply parent padding across
 * folded handheld sheets, unfolded foldable sheets, and full-screen drawers.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = Application::class)
class HeaderGlassBoundsTest {

    @Test
    fun sheetFolded_subtractsParentTopPaddingWithoutShiftingBelowSearchBar() {
        val margins = BackdropGlass.computeHeaderMargins(
            onSheet = true,
            containerWidth = 1080,
            paddingLeft = 0,
            paddingTop = 280,
            paddingRight = 0,
            sheetLeft = 0,
            sheetTop = 280,
            sheetRight = 1080,
            headerProtectionBottom = 490,
        )

        assertThat(margins.topMargin).isEqualTo(0)
        assertThat(margins.leftMargin).isEqualTo(0)
        assertThat(margins.rightMargin).isEqualTo(0)
        assertThat(margins.height).isEqualTo(210)
    }

    @Test
    fun sheetUnfolded_subtractsParentSideAndTopPaddingToSpanFullSheetWidth() {
        val margins = BackdropGlass.computeHeaderMargins(
            onSheet = true,
            containerWidth = 2100,
            paddingLeft = 180,
            paddingTop = 260,
            paddingRight = 180,
            sheetLeft = 180,
            sheetTop = 260,
            sheetRight = 1920,
            headerProtectionBottom = 470,
        )

        assertThat(margins.topMargin).isEqualTo(0)
        assertThat(margins.leftMargin).isEqualTo(0)
        assertThat(margins.rightMargin).isEqualTo(0)
        assertThat(margins.height).isEqualTo(210)
    }

    @Test
    fun nonSheet_offsetsNegativePaddingToCoverFullWidthFromTop() {
        val margins = BackdropGlass.computeHeaderMargins(
            onSheet = false,
            containerWidth = 1080,
            paddingLeft = 40,
            paddingTop = 24,
            paddingRight = 40,
            sheetLeft = 40,
            sheetTop = 24,
            sheetRight = 1040,
            headerProtectionBottom = 210,
        )

        assertThat(margins.topMargin).isEqualTo(-24)
        assertThat(margins.leftMargin).isEqualTo(-40)
        assertThat(margins.rightMargin).isEqualTo(-40)
        assertThat(margins.height).isEqualTo(210)
    }

    @Test
    fun heightClampsToZeroWhenHeaderBottomAboveSheetTop() {
        val margins = BackdropGlass.computeHeaderMargins(
            onSheet = true,
            containerWidth = 1080,
            paddingLeft = 0,
            paddingTop = 280,
            paddingRight = 0,
            sheetLeft = 0,
            sheetTop = 280,
            sheetRight = 1080,
            headerProtectionBottom = 200,
        )

        assertThat(margins.height).isEqualTo(0)
    }
}
