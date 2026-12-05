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
}
