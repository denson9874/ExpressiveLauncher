package com.android.launcher3.graphics

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.ProxyPrefs
import com.android.launcher3.icons.mono.MonoIconThemeController
import com.android.launcher3.util.DaggerSingletonTracker
import com.android.launcher3.util.Executors.MAIN_EXECUTOR
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = Application::class)
class ThemeManagerForceMonochromeTest {

    private lateinit var context: Context
    private lateinit var prefs: LauncherPrefs
    private lateinit var tracker: DaggerSingletonTracker
    private lateinit var factory: ThemeManager.IconControllerFactory
    private lateinit var themeManager: ThemeManager

    private fun newTracker(): DaggerSingletonTracker {
        val ctor = DaggerSingletonTracker::class.java.getDeclaredConstructor()
        ctor.isAccessible = true
        return ctor.newInstance()
    }

    private fun readShouldForceThemeIcon(controller: MonoIconThemeController): Boolean {
        val field = MonoIconThemeController::class.java.getDeclaredField("shouldForceThemeIcon")
        field.isAccessible = true
        return field.getBoolean(controller)
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val sp = context.getSharedPreferences("theme-manager-force-mono-test", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        prefs = ProxyPrefs(context, sp)
        tracker = newTracker()
        factory = ThemeManager.IconControllerFactory(prefs)
        themeManager = ThemeManager(context, MAIN_EXECUTOR, prefs, factory, tracker)
    }

    @Test
    fun iconControllerFactory_respectsForceIconMonochromePref() {
        prefs.put(ThemeManager.THEMED_ICONS, false)
        prefs.put(ThemeManager.FORCE_ICON_MONOCHROME, true)
        assertThat(factory.createThemeController()).isNull()

        prefs.put(ThemeManager.THEMED_ICONS, true)
        prefs.put(ThemeManager.FORCE_ICON_MONOCHROME, false)
        val unforced = factory.createThemeController() as? MonoIconThemeController
        assertThat(unforced).isNotNull()
        assertThat(readShouldForceThemeIcon(unforced!!)).isFalse()

        prefs.put(ThemeManager.FORCE_ICON_MONOCHROME, true)
        val forced = factory.createThemeController() as? MonoIconThemeController
        assertThat(forced).isNotNull()
        assertThat(readShouldForceThemeIcon(forced!!)).isTrue()
        assertThat(forced).isNotSameInstanceAs(unforced)
    }

    @Test
    fun togglingForceIconMonochrome_notifiesThemeListenersAndUpdatesUniqueId() {
        prefs.put(ThemeManager.THEMED_ICONS, true)
        prefs.put(ThemeManager.FORCE_ICON_MONOCHROME, false)
        shadowOf(Looper.getMainLooper()).idle()

        val initialState = themeManager.iconState
        assertThat(initialState.themeCode).isEqualTo("with-theme")

        var changeCount = 0
        themeManager.addChangeListener { changeCount++ }

        prefs.put(ThemeManager.FORCE_ICON_MONOCHROME, true)
        shadowOf(Looper.getMainLooper()).idle()

        val forcedState = themeManager.iconState
        assertThat(changeCount).isAtLeast(1)
        assertThat(forcedState).isNotEqualTo(initialState)
        assertThat(forcedState.themeCode).isEqualTo("with-theme-forced")
        assertThat(forcedState.toUniqueId()).isNotEqualTo(initialState.toUniqueId())
        assertThat(readShouldForceThemeIcon(forcedState.themeController as MonoIconThemeController))
            .isTrue()

        prefs.put(ThemeManager.FORCE_ICON_MONOCHROME, false)
        shadowOf(Looper.getMainLooper()).idle()

        assertThat(themeManager.iconState.themeCode).isEqualTo("with-theme")
        assertThat(
            readShouldForceThemeIcon(
                themeManager.iconState.themeController as MonoIconThemeController,
            ),
        ).isFalse()
    }
}
