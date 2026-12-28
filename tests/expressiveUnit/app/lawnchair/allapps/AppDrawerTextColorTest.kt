/*
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

package app.lawnchair.allapps

import android.app.Application
import android.content.Context
import android.graphics.Color
import android.os.Looper
import android.view.ContextThemeWrapper
import android.widget.TextView
import androidx.core.graphics.luminance
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.ReloadHelper
import app.lawnchair.preferences2.firstCached
import app.lawnchair.theme.color.ColorMode
import app.lawnchair.util.overrideAllAppsTextColor
import app.lawnchair.util.resolveAllAppsTextColor
import com.android.launcher3.BubbleTextView
import com.android.launcher3.R
import com.google.common.truth.Truth.assertThat
import com.patrykmichalik.opto.core.firstBlocking
import com.patrykmichalik.opto.core.getFromPreferences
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
    shadows = [AppDrawerTextColorTest.ShadowReloadHelper::class],
)
@ConscryptMode(ConscryptMode.Mode.OFF)
class AppDrawerTextColorTest {

    @Implements(ReloadHelper::class)
    class ShadowReloadHelper {
        @Implementation
        fun recreate() {
            recreateCount++
        }

        @Implementation
        fun reloadGrid() {
            // Avoid DisplayController wm.shell.Flags stub mismatch under unit-test android-all.
        }

        companion object {
            var recreateCount = 0
        }
    }

    private class TestContrastBubbleTextView(context: Context) : BubbleTextView(context) {
        var contrastTileEnabled: Boolean = false
        var assignedTextColor: Int = 0

        override fun shouldDrawAppContrastTile(): Boolean = contrastTileEnabled

        override fun setTextColor(color: Int) {
            assignedTextColor = color
        }
    }

    private lateinit var context: Context
    private lateinit var themedContext: Context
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
        ShadowReloadHelper.recreateCount = 0
        context = ApplicationProvider.getApplicationContext()
        themedContext = ContextThemeWrapper(context, R.style.AppTheme)
        prefs2 = PreferenceManager2.getInstance(context)
        prefs2.drawerTextColor.setBlocking(ColorMode.AUTO)
        prefs2.refreshCachedPreferences()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun lightMode_alwaysReturnsLightColorRegardlessOfBackgroundLuminance() {
        val light = 0xFFFFFFFF.toInt()
        val dark = 0xDE000000.toInt()
        val alt = 0xFF123456.toInt()

        assertThat(
            resolveAllAppsTextColor(
                mode = ColorMode.LIGHT,
                baseLuminance = 0.9f,
                drawerOpacity = 1.0f,
                lightColor = light,
                darkColor = dark,
                alternateColor = alt,
            ),
        ).isEqualTo(light)

        assertThat(
            resolveAllAppsTextColor(
                mode = ColorMode.LIGHT,
                baseLuminance = 0.05f,
                drawerOpacity = 0.1f,
                lightColor = light,
                darkColor = dark,
                alternateColor = alt,
            ),
        ).isEqualTo(light)
    }

    @Test
    fun darkMode_alwaysReturnsDarkColorRegardlessOfBackgroundLuminance() {
        val light = 0xFFFFFFFF.toInt()
        val dark = 0xDE000000.toInt()
        val alt = 0xFF123456.toInt()

        assertThat(
            resolveAllAppsTextColor(
                mode = ColorMode.DARK,
                baseLuminance = 0.05f,
                drawerOpacity = 1.0f,
                lightColor = light,
                darkColor = dark,
                alternateColor = alt,
            ),
        ).isEqualTo(dark)

        assertThat(
            resolveAllAppsTextColor(
                mode = ColorMode.DARK,
                baseLuminance = 0.9f,
                drawerOpacity = 0.1f,
                lightColor = light,
                darkColor = dark,
                alternateColor = alt,
            ),
        ).isEqualTo(dark)
    }

    @Test
    fun autoMode_returnsAlternateColorOnHighLuminanceOrLowOpacityAndNullOtherwise() {
        val light = 0xFFFFFFFF.toInt()
        val dark = 0xDE000000.toInt()
        val alt = 0xFF654321.toInt()

        // High luminance (> 0.5f) triggers alternateColor
        assertThat(
            resolveAllAppsTextColor(
                mode = ColorMode.AUTO,
                baseLuminance = 0.51f,
                drawerOpacity = 0.8f,
                lightColor = light,
                darkColor = dark,
                alternateColor = alt,
            ),
        ).isEqualTo(alt)

        // Low opacity (<= 0.3f) triggers alternateColor
        assertThat(
            resolveAllAppsTextColor(
                mode = ColorMode.AUTO,
                baseLuminance = 0.1f,
                drawerOpacity = 0.3f,
                lightColor = light,
                darkColor = dark,
                alternateColor = alt,
            ),
        ).isEqualTo(alt)

        // Exact boundary (luminance == 0.5f and opacity == 0.31f) preserves theme default (null)
        assertThat(
            resolveAllAppsTextColor(
                mode = ColorMode.AUTO,
                baseLuminance = 0.5f,
                drawerOpacity = 0.31f,
                lightColor = light,
                darkColor = dark,
                alternateColor = alt,
            ),
        ).isNull()
    }

    @Test
    fun drawerTextColorPreference_defaultsToAutoPersistsAndSchedulesLiveRecreate() {
        assertThat(prefs2.drawerTextColor.firstBlocking()).isEqualTo(ColorMode.AUTO)
        val corruptedPrefs = preferencesOf(stringPreferencesKey("drawer_text_color") to "INVALID_VALUE")
        assertThat(prefs2.drawerTextColor.getFromPreferences(corruptedPrefs)).isEqualTo(ColorMode.AUTO)

        ShadowReloadHelper.recreateCount = 0
        prefs2.drawerTextColor.setBlocking(ColorMode.DARK)
        prefs2.refreshCachedPreferences()
        shadowOf(Looper.getMainLooper()).idle()

        assertThat(prefs2.drawerTextColor.firstBlocking()).isEqualTo(ColorMode.DARK)
        assertThat(prefs2.drawerTextColor.firstCached(prefs2)).isEqualTo(ColorMode.DARK)
        assertThat(ShadowReloadHelper.recreateCount).isAtLeast(1)
    }

    @Test
    fun overrideAllAppsTextColor_respectsContrastTileAndAppliesResolvedLightAndDarkThemeColors() {
        val expectedLight = themedContext.getColor(R.color.text_color_primary_dark)
        val expectedDark = themedContext.getColor(R.color.light_drawer_text_color)

        // Guard against resource naming inversion in colors.xml:
        // LIGHT mode must be high-luminance (Material neutral1_50 / white) and DARK mode must be
        // low-luminance (near-black).
        assertThat(expectedLight.luminance).isGreaterThan(0.8f)
        assertThat(expectedDark.luminance).isLessThan(0.1f)

        val plainTextView = TextView(themedContext)

        prefs2.drawerTextColor.setBlocking(ColorMode.LIGHT)
        prefs2.refreshCachedPreferences()
        shadowOf(Looper.getMainLooper()).idle()
        overrideAllAppsTextColor(plainTextView)
        assertThat(plainTextView.currentTextColor).isEqualTo(expectedLight)

        prefs2.drawerTextColor.setBlocking(ColorMode.DARK)
        prefs2.refreshCachedPreferences()
        shadowOf(Looper.getMainLooper()).idle()
        overrideAllAppsTextColor(plainTextView)
        assertThat(plainTextView.currentTextColor).isEqualTo(expectedDark)

        // Contrast-tile BubbleTextView labels must never be clobbered by drawerTextColor overrides.
        val contrastTileView = allocate(TestContrastBubbleTextView::class.java)
        val contextField = android.view.View::class.java.getDeclaredField("mContext")
        contextField.isAccessible = true
        contextField.set(contrastTileView, themedContext)
        contrastTileView.assignedTextColor = Color.MAGENTA
        contrastTileView.contrastTileEnabled = true

        prefs2.drawerTextColor.setBlocking(ColorMode.LIGHT)
        prefs2.refreshCachedPreferences()
        shadowOf(Looper.getMainLooper()).idle()
        overrideAllAppsTextColor(contrastTileView)
        assertThat(contrastTileView.assignedTextColor).isEqualTo(Color.MAGENTA)

        prefs2.drawerTextColor.setBlocking(ColorMode.DARK)
        prefs2.refreshCachedPreferences()
        shadowOf(Looper.getMainLooper()).idle()
        overrideAllAppsTextColor(contrastTileView)
        assertThat(contrastTileView.assignedTextColor).isEqualTo(Color.MAGENTA)

        // Disabling contrast tile on the same BubbleTextView allows drawerTextColor to apply.
        contrastTileView.contrastTileEnabled = false
        overrideAllAppsTextColor(contrastTileView)
        assertThat(contrastTileView.assignedTextColor).isEqualTo(expectedDark)
    }
}
