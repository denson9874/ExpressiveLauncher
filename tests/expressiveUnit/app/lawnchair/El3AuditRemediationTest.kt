/*
 * Copyright 2026, Expressive Launcher
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair

import android.app.Application
import android.content.Context
import android.content.pm.PackageInfo
import android.graphics.Color
import android.os.Looper
import android.view.ViewGroup
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import androidx.test.core.app.ApplicationProvider
import app.lawnchair.backup.LawnchairBackup
import app.lawnchair.data.category.AllAppsCategoryTabs
import app.lawnchair.theme.PureBlackTheme
import app.lawnchair.theme.UiColorMode
import app.lawnchair.theme.buildComposeColorScheme
import app.lawnchair.theme.color.MonetColorSchemeCompat
import app.lawnchair.theme.color.tokens.AllAppsTabColors
import app.lawnchair.theme.color.tokens.ColorTokens
import app.lawnchair.ui.preferences.about.signingDigests
import com.android.launcher3.R
import com.android.systemui.monet.Style
import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class El3AuditRemediationTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        val app = LawnchairApp()
        ReflectionHelpers.callInstanceMethod<Any>(
            app,
            "attachBaseContext",
            ReflectionHelpers.ClassParameter.from(Context::class.java, context),
        )
        ReflectionHelpers.setStaticField(LawnchairApp::class.java, "instance", app)
    }

    @After
    fun tearDown() {
        shadowOf(Looper.getMainLooper()).idle()
        ReflectionHelpers.setStaticField(LawnchairApp::class.java, "instance", null)
    }

    @Test(timeout = 30_000)
    fun colorTokensScrimAndShadow_resolveToPureBlack_notWhite() {
        val scheme = MonetColorSchemeCompat(0xFF1B6EF3.toInt(), Style.EXPRESSIVE)
        for (mode in listOf(UiColorMode.Light, UiColorMode.Dark)) {
            val scrim = ColorTokens.Scrim.resolveColor(context, scheme, mode)
            val shadow = ColorTokens.Shadow.resolveColor(context, scheme, mode)
            val pickerScrim = ColorTokens.WidgetsPickerScrim.resolveColor(context, scheme, mode)

            assertThat(scrim).isEqualTo(Color.BLACK)
            assertThat(shadow).isEqualTo(Color.BLACK)
            assertThat(Color.red(pickerScrim)).isEqualTo(0)
            assertThat(Color.green(pickerScrim)).isEqualTo(0)
            assertThat(Color.blue(pickerScrim)).isEqualTo(0)
            assertThat(Color.alpha(pickerScrim)).isAtLeast(75)
            assertThat(Color.alpha(pickerScrim)).isAtMost(90)
        }
    }

    @Test(timeout = 30_000)
    fun composeColorScheme_lightSurfaceContainerRamp_isStrictlyMonotonicDescendingLuminance() {
        val monet = MonetColorSchemeCompat(0xFF3367D6.toInt(), Style.EXPRESSIVE)
        val light = monet.buildComposeColorScheme(isDark = false)

        assertThat(light.surface).isEqualTo(light.background)
        assertThat(light.surface).isEqualTo(light.surfaceBright)

        fun lStar(c: ComposeColor): Double {
            val lab = DoubleArray(3)
            ColorUtils.colorToLAB(c.toArgb(), lab)
            return lab[0]
        }

        val lowest = lStar(light.surfaceContainerLowest)
        val surface = lStar(light.surface)
        val low = lStar(light.surfaceContainerLow)
        val container = lStar(light.surfaceContainer)
        val high = lStar(light.surfaceContainerHigh)
        val highest = lStar(light.surfaceContainerHighest)
        val dim = lStar(light.surfaceDim)

        assertThat(lowest).isWithin(1.5).of(100.0)
        assertThat(surface).isWithin(1.5).of(98.0)
        assertThat(low).isWithin(1.5).of(96.0)
        assertThat(container).isWithin(1.5).of(94.0)
        assertThat(high).isWithin(1.5).of(92.0)
        assertThat(highest).isWithin(1.5).of(90.0)
        assertThat(dim).isWithin(1.5).of(87.0)

        assertThat(lowest).isGreaterThan(surface)
        assertThat(surface).isGreaterThan(low)
        assertThat(low).isGreaterThan(container)
        assertThat(container).isGreaterThan(high)
        assertThat(high).isGreaterThan(highest)
        assertThat(highest).isGreaterThan(dim)
    }

    @Test(timeout = 30_000)
    fun pureBlackTheme_setsSurfaceVariantAndClearsSurfaceTint() {
        val monet = MonetColorSchemeCompat(0xFF006D3B.toInt(), Style.EXPRESSIVE)
        val dark = monet.buildComposeColorScheme(isDark = true)
        val pureBlack = PureBlackTheme.applyToComposeColorScheme(
            dark,
            darkTheme = true,
            pureBlackEnabled = true,
        )

        assertThat(pureBlack.surface).isEqualTo(ComposeColor(PureBlackTheme.SURFACE))
        assertThat(pureBlack.surfaceContainerHigh).isEqualTo(ComposeColor(0xFF1C1C1C))
        assertThat(pureBlack.surfaceVariant).isEqualTo(ComposeColor(PureBlackTheme.SURFACE_CONTAINER_HIGHEST))
        assertThat(pureBlack.surfaceTint).isEqualTo(ComposeColor.Transparent)
    }

    @Test(timeout = 30_000)
    fun headlessWidgetsManager_doesNotStartListeningOnInit() {
        val manager = HeadlessWidgetsManager(context)
        try {
            assertThat(manager.isListeningForTesting()).isFalse()
        } finally {
            manager.close()
        }
    }

    @Test(timeout = 30_000)
    fun backupCopyWithByteLimit_enforcesCeilingAndCopiesValidPayloads() {
        val payload = ByteArray(1024) { it.toByte() }
        val output = ByteArrayOutputStream()
        val counter = longArrayOf(0L)
        LawnchairBackup.copyWithByteLimit(
            input = ByteArrayInputStream(payload),
            output = output,
            totalBytes = counter,
            maxBytes = 2048L,
        )
        assertThat(counter[0]).isEqualTo(1024L)
        assertThat(output.toByteArray()).isEqualTo(payload)

        assertThrows(IOException::class.java) {
            LawnchairBackup.copyWithByteLimit(
                input = ByteArrayInputStream(ByteArray(1500)),
                output = ByteArrayOutputStream(),
                totalBytes = counter,
                maxBytes = 2048L,
            )
        }
    }

    @Test(timeout = 30_000)
    fun packageInfoSigningDigests_handlesNullSigningInfoSafely() {
        val info = PackageInfo()
        info.signingInfo = null
        assertThat(info.signingDigests()).isEmpty()
    }

    @Test(timeout = 30_000)
    fun allAppsTabColors_selectedTextMeetsWcagAA() {
        val scheme = MonetColorSchemeCompat(0xFF6750A4.toInt(), Style.EXPRESSIVE)
        for (mode in listOf(UiColorMode.Light, UiColorMode.Dark)) {
            val bg = ColorUtils.setAlphaComponent(
                AllAppsTabColors.selectedBackground(context, scheme, mode),
                255,
            )
            val fg = ColorUtils.setAlphaComponent(
                AllAppsTabColors.selectedText(context, scheme, mode),
                255,
            )
            val contrast = ColorUtils.calculateContrast(fg, bg)
            assertThat(contrast).isAtLeast(4.5)
        }
    }

    @Test(timeout = 30_000)
    fun allAppsCategoryTabs_expectedHeightIncludesVerticalMargins() {
        val tabs = AllAppsCategoryTabs(context)
        val minRowHeight = context.resources.getDimensionPixelSize(R.dimen.all_apps_header_pill_height)
        assertThat(tabs.getExpectedHeight()).isEqualTo(minRowHeight)

        val lp = ViewGroup.MarginLayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = 12
            bottomMargin = 16
        }
        tabs.layoutParams = lp
        assertThat(tabs.getExpectedHeight()).isEqualTo(minRowHeight + 28)
    }
}
