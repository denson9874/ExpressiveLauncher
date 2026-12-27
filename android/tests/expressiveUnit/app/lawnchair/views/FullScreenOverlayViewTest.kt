/*
 * Copyright 2026 Daryl Denson and Expressive Launcher contributors.
 * SPDX-License-Identifier: Apache-2.0
 * https://github.com/denson9874/ExpressiveLauncher
 */

package app.lawnchair.views

import android.app.Application
import android.content.Context
import android.graphics.Color
import android.provider.Settings
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import app.lawnchair.theme.color.tokens.DayNightColorToken
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [37],
    application = Application::class,
    shadows = [FullScreenOverlayViewTest.ShadowDayNightColorToken::class],
)
class FullScreenOverlayViewTest {

    @Implements(DayNightColorToken::class)
    class ShadowDayNightColorToken {
        @Implementation
        fun resolveColor(context: Context): Int = Color.DKGRAY
    }

    private lateinit var context: Application

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Settings.Global.putFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        )
    }

    @Test
    fun init_avoidsSoftwareLayerAndReusesSingleOutlineProvider() {
        val overlay = FullScreenOverlayView(context)
        val initialProvider = overlay.outlineProvider

        assertThat(overlay.layerType).isNotEqualTo(View.LAYER_TYPE_SOFTWARE)
        assertThat(overlay.clipToOutline).isTrue()
        assertThat(initialProvider).isNotNull()

        val parent = FrameLayout(context)
        parent.addView(overlay)

        assertThat(overlay.outlineProvider).isSameInstanceAs(initialProvider)
    }

    @Test
    fun reducedMotion_animatorDurationScaleZeroCompletesImmediately() {
        Settings.Global.putFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            0f,
        )
        assertThat(FullScreenOverlayView.isReducedMotionEnabled(context)).isTrue()

        val parent = FrameLayout(context)
        val suckOverlay = FullScreenOverlayView(context)
        parent.addView(suckOverlay)

        var suckCompleted = false
        suckOverlay.suckAnimation(duration = 600L) { suckCompleted = true }
        assertThat(suckCompleted).isTrue()
        assertThat(suckOverlay.parent).isNull()

        val fadeOverlay = FullScreenOverlayView(context)
        parent.addView(fadeOverlay)

        var fadeInCompleted = false
        fadeOverlay.animateIn(duration = 400L) { fadeInCompleted = true }
        assertThat(fadeInCompleted).isTrue()
        assertThat(fadeOverlay.alpha).isEqualTo(1f)

        var fadeOutCompleted = false
        fadeOverlay.animateOut(duration = 1200L) { fadeOutCompleted = true }
        assertThat(fadeOutCompleted).isTrue()
        assertThat(fadeOverlay.visibility).isEqualTo(View.INVISIBLE)
        assertThat(fadeOverlay.parent).isNull()
    }
}
