package app.lawnchair

import android.app.Application
import android.app.WallpaperColors
import android.graphics.Color as AndroidGraphicsColor
import androidx.test.core.app.ApplicationProvider
import app.lawnchair.theme.color.AndroidColor
import com.google.common.truth.Truth.assertThat
import dev.kdrag0n.colorkt.Color
import dev.kdrag0n.colorkt.conversion.ConversionGraph.convert
import dev.kdrag0n.colorkt.rgb.Srgb
import dev.kdrag0n.colorkt.ucs.lab.CieLab
import dev.kdrag0n.monet.theme.ColorScheme
import dev.kdrag0n.monet.theme.ColorSwatch
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = Application::class)
class AccentColorExtractorTest {

    @Test
    fun generateColorsOverride_nullInputsReturnNullWithoutThrowing() {
        val extractor = AccentColorExtractor(null as app.lawnchair.theme.ThemeProvider?)

        assertThat(extractor.generateColorsOverride(null as ColorScheme?)).isNull()
        assertThat(extractor.generateColorsOverride(null as WallpaperColors?)).isNull()
    }

    @Test
    fun generateColorsOverride_wallpaperColorsProducesSystemResourceOverrides() {
        val capturedSeeds = mutableListOf<Int>()
        val extractor = AccentColorExtractor(null) { seed ->
            capturedSeeds.add(seed)
            val seedSrgb = Srgb(seed and 0x00FFFFFF)
            object : ColorScheme() {
                override val accent1: ColorSwatch = mapOf(500 to seedSrgb)
                override val accent2: ColorSwatch = mapOf(500 to seedSrgb)
                override val accent3: ColorSwatch = mapOf(500 to seedSrgb)
                override val neutral1: ColorSwatch = mapOf(500 to seedSrgb)
                override val neutral2: ColorSwatch = mapOf(500 to seedSrgb)
            }
        }
        val expectedPrimary = AndroidGraphicsColor.rgb(0x1B, 0x6E, 0xF3)
        val wallpaperColors = WallpaperColors(
            AndroidGraphicsColor.valueOf(expectedPrimary),
            null,
            null,
        )

        val overrides = extractor.generateColorsOverride(wallpaperColors)

        assertThat(capturedSeeds).containsExactly(expectedPrimary)
        assertThat(overrides).isNotNull()
        assertThat(overrides!!.size()).isGreaterThan(0)
        assertThat(overrides.indexOfKey(android.R.color.system_accent1_500)).isAtLeast(0)
        assertThat(overrides.indexOfKey(android.R.color.system_accent2_500)).isAtLeast(0)
        assertThat(overrides.indexOfKey(android.R.color.system_neutral1_500)).isAtLeast(0)
        assertThat(AndroidGraphicsColor.alpha(overrides.get(android.R.color.system_accent1_500)))
            .isEqualTo(0xFF)
    }

    @Test
    fun generateColorsOverride_nonAndroidColorValuesConvertSafelyWithoutClassCastException() {
        val extractor = AccentColorExtractor(null as app.lawnchair.theme.ThemeProvider?)
        val srgbColor = Srgb(0x336699)
        val labColor: Color = srgbColor.convert<CieLab>()
        val androidColor = AndroidColor(0xFF112233.toInt())

        val scheme = object : ColorScheme() {
            override val accent1: ColorSwatch = mapOf(
                100 to srgbColor,
                500 to labColor,
            )
            override val accent2: ColorSwatch = mapOf(
                500 to androidColor,
            )
            override val accent3: ColorSwatch = emptyMap()
            override val neutral1: ColorSwatch = emptyMap()
            override val neutral2: ColorSwatch = emptyMap()
        }

        val overrides = extractor.generateColorsOverride(scheme)

        assertThat(overrides).isNotNull()
        assertThat(overrides!!.get(android.R.color.system_accent1_100))
            .isEqualTo(0xFF336699.toInt())
        val convertedLab = overrides.get(android.R.color.system_accent1_500)
        // Alpha must be opaque (0xFF) and channels close to #336699 after Lab round-trip.
        assertThat(AndroidGraphicsColor.alpha(convertedLab)).isEqualTo(0xFF)
        assertThat(AndroidGraphicsColor.red(convertedLab)).isIn(0x31..0x35)
        assertThat(AndroidGraphicsColor.green(convertedLab)).isIn(0x64..0x68)
        assertThat(AndroidGraphicsColor.blue(convertedLab)).isIn(0x97..0x9B)
        assertThat(overrides.get(android.R.color.system_accent2_500))
            .isEqualTo(0xFF112233.toInt())
    }

    @Test
    fun applyColorsOverride_nullInputsAreSafeNoOps() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val extractor = AccentColorExtractor(null as app.lawnchair.theme.ThemeProvider?)

        extractor.applyColorsOverride(context, null as WallpaperColors?)
        extractor.applyColorsOverride(context, null as android.util.SparseIntArray?)
    }
}
