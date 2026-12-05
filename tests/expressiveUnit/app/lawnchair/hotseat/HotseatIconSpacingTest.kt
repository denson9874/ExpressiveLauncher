package app.lawnchair.hotseat

import android.app.Application
import com.android.launcher3.DeviceProfile
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HotseatIconSpacingTest {

    @Test
    fun computeAdjustedHotseatSpan_factorOneReturnsExactDefaultSpan() {
        val result = DeviceProfile.computeAdjustedHotseatSpan(900, 1080, 120, 5, 1.0f)
        assertThat(result).isEqualTo(900)
    }

    @Test
    fun computeAdjustedHotseatSpan_factorZeroShrinksToTightIcons() {
        val result = DeviceProfile.computeAdjustedHotseatSpan(900, 1080, 120, 5, 0.0f)
        assertThat(result).isEqualTo(600)
    }

    @Test
    fun computeAdjustedHotseatSpan_factorHalfInterpolatesHalfway() {
        val result = DeviceProfile.computeAdjustedHotseatSpan(900, 1080, 120, 5, 0.5f)
        assertThat(result).isEqualTo(750)
    }

    @Test
    fun computeAdjustedHotseatSpan_factorAboveOneExpandsAndCapsAtTotalSpan() {
        val expanded = DeviceProfile.computeAdjustedHotseatSpan(900, 1080, 120, 5, 1.4f)
        assertThat(expanded).isEqualTo(1020)

        val capped = DeviceProfile.computeAdjustedHotseatSpan(900, 1080, 120, 5, 2.0f)
        assertThat(capped).isEqualTo(1080)
    }

    @Test
    fun computeAdjustedHotseatSpan_zeroDefaultGapExpandsProportionallyTowardTotalSpan() {
        val result = DeviceProfile.computeAdjustedHotseatSpan(600, 1000, 120, 5, 1.5f)
        assertThat(result).isEqualTo(800)
    }

    @Test
    fun computeAdjustedHotseatSpan_singleIconOrOutOfRangeFactorIsBounded() {
        assertThat(DeviceProfile.computeAdjustedHotseatSpan(900, 1080, 120, 1, 0.2f))
            .isEqualTo(900)
        assertThat(DeviceProfile.computeAdjustedHotseatSpan(900, 1080, 120, 5, -1.0f))
            .isEqualTo(600)
        assertThat(DeviceProfile.computeAdjustedHotseatSpan(900, 1080, 120, 5, 5.0f))
            .isEqualTo(1080)
    }

    @Test
    fun computeScaledBorderSpace_scalesAndClampsProperly() {
        assertThat(DeviceProfile.computeScaledBorderSpace(100, 1.0f, 160)).isEqualTo(100)
        assertThat(DeviceProfile.computeScaledBorderSpace(100, 0.0f, 160)).isEqualTo(0)
        assertThat(DeviceProfile.computeScaledBorderSpace(100, 0.5f, 160)).isEqualTo(50)
        assertThat(DeviceProfile.computeScaledBorderSpace(100, 1.5f, 160)).isEqualTo(150)
        assertThat(DeviceProfile.computeScaledBorderSpace(100, 2.0f, 160)).isEqualTo(160)
    }

    @Test
    fun computeHotseatRowMetrics_singleRowAndVerticalBarRemainUnchanged() {
        assertThat(DeviceProfile.computeHotseatRowMetrics(263, 150, 1, false, 0.0f))
            .isEqualTo(intArrayOf(263, 0))
        assertThat(DeviceProfile.computeHotseatRowMetrics(263, 150, 1, false, 2.0f))
            .isEqualTo(intArrayOf(263, 0))
        assertThat(DeviceProfile.computeHotseatRowMetrics(263, 150, 2, true, 0.0f))
            .isEqualTo(intArrayOf(263, 0))
        assertThat(DeviceProfile.computeHotseatRowMetrics(263, 150, 2, true, 2.0f))
            .isEqualTo(intArrayOf(263, 0))
    }

    @Test
    fun computeHotseatRowMetrics_scalesTwoRowGapLinearlyWithoutLabels() {
        val base = 263
        val min = 150
        assertThat(DeviceProfile.computeHotseatRowMetrics(base, min, 2, false, 0.0f))
            .isEqualTo(intArrayOf(150, 0))
        assertThat(DeviceProfile.computeHotseatRowMetrics(base, min, 2, false, 0.5f))
            .isEqualTo(intArrayOf(207, 0))
        assertThat(DeviceProfile.computeHotseatRowMetrics(base, min, 2, false, 1.0f))
            .isEqualTo(intArrayOf(263, 0))
        assertThat(DeviceProfile.computeHotseatRowMetrics(base, min, 2, false, 1.5f))
            .isEqualTo(intArrayOf(263, 57))
        assertThat(DeviceProfile.computeHotseatRowMetrics(base, min, 2, false, 2.0f))
            .isEqualTo(intArrayOf(263, 113))
    }

    @Test
    fun computeHotseatRowMetrics_preservesLabelHeightWithLabelsEnabled() {
        val base = 308
        val min = 207
        assertThat(DeviceProfile.computeHotseatRowMetrics(base, min, 2, false, 0.0f))
            .isEqualTo(intArrayOf(207, 0))
        assertThat(DeviceProfile.computeHotseatRowMetrics(base, min, 2, false, 1.0f))
            .isEqualTo(intArrayOf(308, 0))
        assertThat(DeviceProfile.computeHotseatRowMetrics(base, min, 2, false, 2.0f))
            .isEqualTo(intArrayOf(308, 101))
    }

    @Test
    fun computeHotseatRowMetrics_clampsOutOfRangeFactorsAndKeepsBottomAnchorInvariant() {
        assertThat(DeviceProfile.computeHotseatRowMetrics(263, 150, 2, false, -1.0f))
            .isEqualTo(intArrayOf(150, 0))
        assertThat(DeviceProfile.computeHotseatRowMetrics(263, 150, 2, false, 5.0f))
            .isEqualTo(intArrayOf(263, 113))

        val iconSize = 150
        val base = 263
        val qsbVisualHeight = 140
        val hotseatQsbSpace = 36
        val bottomSpace = 48

        data class DockVerticalAnchor(val anchorOffset: Int, val barBottomPadding: Int)

        fun computeDockVerticalAnchor(factor: Float): DockVerticalAnchor {
            val metrics = DeviceProfile.computeHotseatRowMetrics(base, iconSize, 2, false, factor)
            val cellHeight = metrics[0]
            val rowBorderSpace = metrics[1]
            assertThat(cellHeight).isAtMost(base)
            val space = Math.abs(cellHeight / 2) - 16
            val extraRowsHeight = cellHeight + rowBorderSpace
            val barSize = iconSize + hotseatQsbSpace + qsbVisualHeight + bottomSpace + space +
                extraRowsHeight
            val totalRowsHeight = cellHeight * 2 + rowBorderSpace
            val barBottomPadding = barSize - totalRowsHeight
            val anchorOffset = barBottomPadding + (cellHeight - iconSize) / 2
            return DockVerticalAnchor(anchorOffset, barBottomPadding)
        }

        val baseline = computeDockVerticalAnchor(1.0f)
        for (factor in listOf(0.0f, 0.5f, 1.0f, 1.5f, 2.0f)) {
            val actual = computeDockVerticalAnchor(factor)
            assertThat(actual.barBottomPadding).isAtLeast(baseline.barBottomPadding)
            assertThat(Math.abs(actual.anchorOffset - baseline.anchorOffset)).isAtMost(1)
        }
    }
}
