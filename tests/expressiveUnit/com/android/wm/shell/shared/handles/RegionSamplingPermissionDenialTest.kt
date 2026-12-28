/*
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.wm.shell.shared.handles

import android.app.Application
import android.content.Context
import android.graphics.Rect
import android.view.CompositionSamplingListener
import android.view.SurfaceControl
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.Executor
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class RegionSamplingPermissionDenialTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        RegionSamplingHelper.resetSamplingAvailabilityForTest()
    }

    @Test
    fun registerThrowsRuntimeException_caughtGracefullyAndSuppressesRetryLoop() {
        var registerAttempts = 0
        var unregisterAttempts = 0
        val throwingRegistrar = object : RegionSamplingHelper.SysuiCompositionSamplingListener() {
            override fun register(
                listener: CompositionSamplingListener,
                displayId: Int,
                stopLayer: SurfaceControl?,
                samplingArea: Rect,
            ) {
                registerAttempts++
                throw RuntimeException("Couldn't addRegionSamplingListener")
            }

            override fun unregister(listener: CompositionSamplingListener) {
                unregisterAttempts++
            }
        }

        val directExecutor = Executor { runnable -> runnable.run() }
        val view = View(context)
        val callback = object : RegionSamplingHelper.SamplingCallback {
            override fun onRegionDarknessChanged(isRegionDark: Boolean) = Unit
            override fun getSampledRegion(sampledView: View): Rect = Rect(0, 0, 200, 40)
        }

        val helper = object : RegionSamplingHelper(
            view,
            callback,
            directExecutor,
            directExecutor,
            throwingRegistrar,
        ) {
            override fun wrap(stopLayerControl: SurfaceControl?): SurfaceControl? = null
        }

        helper.setWindowVisible(true)
        // Must not throw out of background executor when SurfaceFlinger denies READ_FRAME_BUFFER
        // (e.g., cached PermissionCache denial during in-place /data/app Launcher upgrade).
        helper.start(Rect(0, 0, 200, 40))
        assertThat(registerAttempts).isEqualTo(1)

        // Subsequent bounds/visibility updates must not enter a 120Hz SurfaceFlinger retry loop.
        helper.updateSamplingRect()
        helper.setWindowVisible(false)
        helper.setWindowVisible(true)
        helper.start(Rect(0, 0, 240, 48))
        assertThat(registerAttempts).isEqualTo(1)

        helper.stopAndDestroy()
    }
}
