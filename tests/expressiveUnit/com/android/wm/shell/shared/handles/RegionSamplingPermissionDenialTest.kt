/*
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.wm.shell.shared.handles

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Rect
import android.view.CompositionSamplingListener
import android.view.SurfaceControl
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.android.systemui.shared.navigationbar.RegionSamplingHelper as SysUiRegionSamplingHelper
import com.google.common.truth.Truth.assertThat
import java.io.PrintWriter
import java.io.StringWriter
import java.util.concurrent.Executor
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.shadow.api.Shadow

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class RegionSamplingPermissionDenialTest {

    private lateinit var application: Application
    private lateinit var context: Context
    private val directExecutor = Executor { runnable -> runnable.run() }

    @Before
    fun setUp() {
        application = ApplicationProvider.getApplicationContext()
        context = application
        RegionSamplingHelper.resetSamplingAvailabilityForTest()
        SysUiRegionSamplingHelper.resetSamplingAvailabilityForTest()
    }

    @Test
    fun wmShell_inPlaceUpgradeRegisterAndDestroyDenial_caughtAndLatchesZeroAllocations() {
        Shadows.shadowOf(application).grantPermissions(PERMISSION_READ_FRAME_BUFFER)
        assertThat(context.checkSelfPermission(PERMISSION_READ_FRAME_BUFFER))
            .isEqualTo(PackageManager.PERMISSION_GRANTED)

        var registerAttempts = 0
        var unregisterAttempts = 0
        var destroyAttempts = 0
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
                throw RuntimeException("Couldn't removeRegionSamplingListener")
            }

            override fun destroy(listener: CompositionSamplingListener) {
                destroyAttempts++
                throw RuntimeException("Couldn't removeRegionSamplingListener")
            }
        }

        val view = View(context)
        val callback = object : RegionSamplingHelper.SamplingCallback {
            override fun onRegionDarknessChanged(isRegionDark: Boolean) = Unit
            override fun getSampledRegion(sampledView: View): Rect = Rect(0, 0, 200, 40)
        }

        val helper = createWmShellHelper(view, callback, throwingRegistrar)
        assertThat(helper.samplingListenerForTest).isNotNull()

        helper.setWindowVisible(true)
        helper.start(Rect(0, 0, 200, 40))
        assertThat(registerAttempts).isEqualTo(1)

        // Subsequent bounds/visibility updates must not enter a 120Hz SurfaceFlinger retry loop.
        helper.updateSamplingRect()
        helper.setWindowVisible(false)
        helper.setWindowVisible(true)
        helper.start(Rect(0, 0, 240, 48))
        assertThat(registerAttempts).isEqualTo(1)

        // Detaching / destroying must not invoke nativeUnregister via destroy() once latched.
        helper.onViewDetachedFromWindow(view)
        helper.stopAndDestroy()
        assertThat(unregisterAttempts).isEqualTo(0)
        assertThat(destroyAttempts).isEqualTo(0)
        assertThat(RegionSamplingHelper.canCreateSamplingListener(view)).isFalse()

        val dumpOutput = StringWriter().also { helper.dump(PrintWriter(it)) }.toString()
        assertThat(dumpOutput).contains("sSamplingUnavailable: true")

        // Any helper created afterwards in the same process must skip native listener allocation.
        val secondView = View(context)
        val secondHelper = createWmShellHelper(secondView, callback, throwingRegistrar)
        assertThat(secondHelper.samplingListenerForTest).isNull()
        secondHelper.setWindowVisible(true)
        secondHelper.start(Rect(0, 0, 200, 40))
        secondHelper.onViewDetachedFromWindow(secondView)
        secondHelper.stopAndDestroy()
        assertThat(registerAttempts).isEqualTo(1)
        assertThat(unregisterAttempts).isEqualTo(0)
        assertThat(destroyAttempts).isEqualTo(0)
    }

    @Test
    fun sysUi_inPlaceUpgradeRegisterAndDestroyDenial_caughtAndLatchesZeroAllocations() {
        Shadows.shadowOf(application).grantPermissions(PERMISSION_READ_FRAME_BUFFER)
        assertThat(context.checkSelfPermission(PERMISSION_READ_FRAME_BUFFER))
            .isEqualTo(PackageManager.PERMISSION_GRANTED)

        var registerAttempts = 0
        var unregisterAttempts = 0
        var destroyAttempts = 0
        val throwingRegistrar =
            object : SysUiRegionSamplingHelper.SysuiCompositionSamplingListener() {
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
                    throw RuntimeException("Couldn't removeRegionSamplingListener")
                }

                override fun destroy(listener: CompositionSamplingListener) {
                    destroyAttempts++
                    throw RuntimeException("Couldn't removeRegionSamplingListener")
                }
            }

        val view = View(context)
        val callback = object : SysUiRegionSamplingHelper.SamplingCallback {
            override fun onRegionDarknessChanged(isRegionDark: Boolean) = Unit
            override fun getSampledRegion(sampledView: View): Rect = Rect(0, 0, 200, 40)
        }

        val helper = createSysUiHelper(view, callback, throwingRegistrar)
        assertThat(helper.samplingListenerForTest).isNotNull()

        helper.setWindowVisible(true)
        helper.start(Rect(0, 0, 200, 40))
        assertThat(registerAttempts).isEqualTo(1)

        helper.updateSamplingRect()
        helper.setWindowVisible(false)
        helper.setWindowVisible(true)
        helper.start(Rect(0, 0, 240, 48))
        assertThat(registerAttempts).isEqualTo(1)

        helper.onViewDetachedFromWindow(view)
        helper.stopAndDestroy()
        assertThat(unregisterAttempts).isEqualTo(0)
        assertThat(destroyAttempts).isEqualTo(0)
        assertThat(SysUiRegionSamplingHelper.canCreateSamplingListener(view)).isFalse()

        val dumpOutput = StringWriter().also { helper.dump(PrintWriter(it)) }.toString()
        assertThat(dumpOutput).contains("sSamplingUnavailable: true")

        val secondView = View(context)
        val secondHelper = createSysUiHelper(secondView, callback, throwingRegistrar)
        assertThat(secondHelper.samplingListenerForTest).isNull()
        secondHelper.setWindowVisible(true)
        secondHelper.start(Rect(0, 0, 200, 40))
        secondHelper.onViewDetachedFromWindow(secondView)
        secondHelper.stopAndDestroy()
        assertThat(registerAttempts).isEqualTo(1)
        assertThat(unregisterAttempts).isEqualTo(0)
        assertThat(destroyAttempts).isEqualTo(0)
    }

    @Test
    fun wmShell_midSessionDestroyDenial_caughtGracefullyAndLatchesUnavailable() {
        Shadows.shadowOf(application).grantPermissions(PERMISSION_READ_FRAME_BUFFER)

        var registerAttempts = 0
        var unregisterAttempts = 0
        var destroyAttempts = 0
        val destroyThrowingRegistrar =
            object : RegionSamplingHelper.SysuiCompositionSamplingListener() {
                override fun register(
                    listener: CompositionSamplingListener,
                    displayId: Int,
                    stopLayer: SurfaceControl?,
                    samplingArea: Rect,
                ) {
                    registerAttempts++
                }

                override fun unregister(listener: CompositionSamplingListener) {
                    unregisterAttempts++
                }

                override fun destroy(listener: CompositionSamplingListener) {
                    destroyAttempts++
                    throw RuntimeException("Couldn't removeRegionSamplingListener")
                }
            }

        val view = View(context)
        val callback = object : RegionSamplingHelper.SamplingCallback {
            override fun onRegionDarknessChanged(isRegionDark: Boolean) = Unit
            override fun getSampledRegion(sampledView: View): Rect = Rect(0, 0, 200, 40)
        }

        val helper = createWmShellHelper(view, callback, destroyThrowingRegistrar)
        helper.setWindowVisible(true)
        helper.start(Rect(0, 0, 200, 40))
        assertThat(registerAttempts).isEqualTo(1)

        // CompositionSamplingListener.destroy() throws RuntimeException on window detach.
        helper.onViewDetachedFromWindow(view)
        assertThat(unregisterAttempts).isEqualTo(1)
        assertThat(destroyAttempts).isEqualTo(1)
        assertThat(RegionSamplingHelper.canCreateSamplingListener(view)).isFalse()

        val afterLatchHelper = createWmShellHelper(View(context), callback, destroyThrowingRegistrar)
        assertThat(afterLatchHelper.samplingListenerForTest).isNull()
    }

    @Test
    fun sysUi_midSessionDestroyDenial_caughtGracefullyAndLatchesUnavailable() {
        Shadows.shadowOf(application).grantPermissions(PERMISSION_READ_FRAME_BUFFER)

        var registerAttempts = 0
        var unregisterAttempts = 0
        var destroyAttempts = 0
        val destroyThrowingRegistrar =
            object : SysUiRegionSamplingHelper.SysuiCompositionSamplingListener() {
                override fun register(
                    listener: CompositionSamplingListener,
                    displayId: Int,
                    stopLayer: SurfaceControl?,
                    samplingArea: Rect,
                ) {
                    registerAttempts++
                }

                override fun unregister(listener: CompositionSamplingListener) {
                    unregisterAttempts++
                }

                override fun destroy(listener: CompositionSamplingListener) {
                    destroyAttempts++
                    throw RuntimeException("Couldn't removeRegionSamplingListener")
                }
            }

        val view = View(context)
        val callback = object : SysUiRegionSamplingHelper.SamplingCallback {
            override fun onRegionDarknessChanged(isRegionDark: Boolean) = Unit
            override fun getSampledRegion(sampledView: View): Rect = Rect(0, 0, 200, 40)
        }

        val helper = createSysUiHelper(view, callback, destroyThrowingRegistrar)
        helper.setWindowVisible(true)
        helper.start(Rect(0, 0, 200, 40))
        assertThat(registerAttempts).isEqualTo(1)

        helper.onViewDetachedFromWindow(view)
        assertThat(unregisterAttempts).isEqualTo(1)
        assertThat(destroyAttempts).isEqualTo(1)
        assertThat(SysUiRegionSamplingHelper.canCreateSamplingListener(view)).isFalse()

        val afterLatchHelper = createSysUiHelper(View(context), callback, destroyThrowingRegistrar)
        assertThat(afterLatchHelper.samplingListenerForTest).isNull()
    }

    @Test
    fun neverStartedHelper_destroyDenialOnDetach_caughtAndLatchesAcrossBothHelpers() {
        Shadows.shadowOf(application).grantPermissions(PERMISSION_READ_FRAME_BUFFER)

        var wmDestroyAttempts = 0
        val wmRegistrar = object : RegionSamplingHelper.SysuiCompositionSamplingListener() {
            override fun destroy(listener: CompositionSamplingListener) {
                wmDestroyAttempts++
                throw RuntimeException("Couldn't removeRegionSamplingListener")
            }
        }
        val wmCallback = object : RegionSamplingHelper.SamplingCallback {
            override fun onRegionDarknessChanged(isRegionDark: Boolean) = Unit
            override fun getSampledRegion(sampledView: View): Rect = Rect(0, 0, 200, 40)
        }
        val view = View(context)
        val wmHelper = createWmShellHelper(view, wmCallback, wmRegistrar)
        assertThat(wmHelper.samplingListenerForTest).isNotNull()
        wmHelper.onViewDetachedFromWindow(view)
        assertThat(wmDestroyAttempts).isEqualTo(1)
        assertThat(RegionSamplingHelper.canCreateSamplingListener(view)).isFalse()

        var sysUiDestroyAttempts = 0
        val sysUiRegistrar =
            object : SysUiRegionSamplingHelper.SysuiCompositionSamplingListener() {
                override fun destroy(listener: CompositionSamplingListener) {
                    sysUiDestroyAttempts++
                    throw RuntimeException("Couldn't removeRegionSamplingListener")
                }
            }
        val sysUiCallback = object : SysUiRegionSamplingHelper.SamplingCallback {
            override fun onRegionDarknessChanged(isRegionDark: Boolean) = Unit
            override fun getSampledRegion(sampledView: View): Rect = Rect(0, 0, 200, 40)
        }
        val sysUiHelper = createSysUiHelper(view, sysUiCallback, sysUiRegistrar)
        assertThat(sysUiHelper.samplingListenerForTest).isNotNull()
        sysUiHelper.onViewDetachedFromWindow(view)
        assertThat(sysUiDestroyAttempts).isEqualTo(1)
        assertThat(SysUiRegionSamplingHelper.canCreateSamplingListener(view)).isFalse()
    }

    @Test
    fun unprivilegedOemDevice_permissionDenied_skipsListenerAllocationAcrossBothHelpers() {
        Shadows.shadowOf(application).denyPermissions(PERMISSION_READ_FRAME_BUFFER)
        assertThat(context.checkSelfPermission(PERMISSION_READ_FRAME_BUFFER))
            .isEqualTo(PackageManager.PERMISSION_DENIED)

        val view = View(context)
        assertThat(RegionSamplingHelper.canCreateSamplingListener(view)).isFalse()
        assertThat(SysUiRegionSamplingHelper.canCreateSamplingListener(view)).isFalse()

        var wmCalls = 0
        val wmRegistrar = object : RegionSamplingHelper.SysuiCompositionSamplingListener() {
            override fun register(
                listener: CompositionSamplingListener,
                displayId: Int,
                stopLayer: SurfaceControl?,
                samplingArea: Rect,
            ) {
                wmCalls++
            }

            override fun unregister(listener: CompositionSamplingListener) {
                wmCalls++
            }

            override fun destroy(listener: CompositionSamplingListener) {
                wmCalls++
            }
        }
        val wmCallback = object : RegionSamplingHelper.SamplingCallback {
            override fun onRegionDarknessChanged(isRegionDark: Boolean) = Unit
            override fun getSampledRegion(sampledView: View): Rect = Rect(0, 0, 200, 40)
        }
        val wmHelper = createWmShellHelper(view, wmCallback, wmRegistrar)
        assertThat(wmHelper.samplingListenerForTest).isNull()
        wmHelper.setWindowVisible(true)
        wmHelper.start(Rect(0, 0, 200, 40))
        wmHelper.updateSamplingRect()
        wmHelper.onViewDetachedFromWindow(view)
        wmHelper.stopAndDestroy()
        assertThat(wmCalls).isEqualTo(0)

        var sysUiCalls = 0
        val sysUiRegistrar =
            object : SysUiRegionSamplingHelper.SysuiCompositionSamplingListener() {
                override fun register(
                    listener: CompositionSamplingListener,
                    displayId: Int,
                    stopLayer: SurfaceControl?,
                    samplingArea: Rect,
                ) {
                    sysUiCalls++
                }

                override fun unregister(listener: CompositionSamplingListener) {
                    sysUiCalls++
                }

                override fun destroy(listener: CompositionSamplingListener) {
                    sysUiCalls++
                }
            }
        val sysUiCallback = object : SysUiRegionSamplingHelper.SamplingCallback {
            override fun onRegionDarknessChanged(isRegionDark: Boolean) = Unit
            override fun getSampledRegion(sampledView: View): Rect = Rect(0, 0, 200, 40)
        }
        val sysUiHelper = createSysUiHelper(view, sysUiCallback, sysUiRegistrar)
        assertThat(sysUiHelper.samplingListenerForTest).isNull()
        sysUiHelper.setWindowVisible(true)
        sysUiHelper.start(Rect(0, 0, 200, 40))
        sysUiHelper.updateSamplingRect()
        sysUiHelper.onViewDetachedFromWindow(view)
        sysUiHelper.stopAndDestroy()
        assertThat(sysUiCalls).isEqualTo(0)
    }

    @Test
    fun mockViewWithNullContext_preservesUnitTestCompatibilityWhenAvailable() {
        val contextlessView = Shadow.newInstanceOf(View::class.java)
        assertThat(contextlessView.context).isNull()
        assertThat(RegionSamplingHelper.canCreateSamplingListener(null)).isFalse()
        assertThat(SysUiRegionSamplingHelper.canCreateSamplingListener(null)).isFalse()
        assertThat(RegionSamplingHelper.canCreateSamplingListener(contextlessView)).isTrue()
        assertThat(SysUiRegionSamplingHelper.canCreateSamplingListener(contextlessView)).isTrue()

        var wmRegister = 0
        var wmUnregister = 0
        var wmDestroy = 0
        val wmRegistrar = object : RegionSamplingHelper.SysuiCompositionSamplingListener() {
            override fun register(
                listener: CompositionSamplingListener,
                displayId: Int,
                stopLayer: SurfaceControl?,
                samplingArea: Rect,
            ) {
                wmRegister++
            }

            override fun unregister(listener: CompositionSamplingListener) {
                wmUnregister++
            }

            override fun destroy(listener: CompositionSamplingListener) {
                wmDestroy++
            }
        }
        val wmCallback = object : RegionSamplingHelper.SamplingCallback {
            override fun onRegionDarknessChanged(isRegionDark: Boolean) = Unit
            override fun getSampledRegion(sampledView: View): Rect = Rect(0, 0, 100, 100)
        }
        val wmHelper = createWmShellHelper(contextlessView, wmCallback, wmRegistrar)
        assertThat(wmHelper.samplingListenerForTest).isNotNull()
        wmHelper.setWindowVisible(true)
        wmHelper.start(Rect(0, 0, 100, 100))
        wmHelper.stopAndDestroy()
        assertThat(wmRegister).isEqualTo(1)
        assertThat(wmUnregister).isEqualTo(1)
        assertThat(wmDestroy).isEqualTo(1)

        var sysUiRegister = 0
        var sysUiUnregister = 0
        var sysUiDestroy = 0
        val sysUiRegistrar =
            object : SysUiRegionSamplingHelper.SysuiCompositionSamplingListener() {
                override fun register(
                    listener: CompositionSamplingListener,
                    displayId: Int,
                    stopLayer: SurfaceControl?,
                    samplingArea: Rect,
                ) {
                    sysUiRegister++
                }

                override fun unregister(listener: CompositionSamplingListener) {
                    sysUiUnregister++
                }

                override fun destroy(listener: CompositionSamplingListener) {
                    sysUiDestroy++
                }
            }
        val sysUiCallback = object : SysUiRegionSamplingHelper.SamplingCallback {
            override fun onRegionDarknessChanged(isRegionDark: Boolean) = Unit
            override fun getSampledRegion(sampledView: View): Rect = Rect(0, 0, 100, 100)
        }
        val sysUiHelper = createSysUiHelper(contextlessView, sysUiCallback, sysUiRegistrar)
        assertThat(sysUiHelper.samplingListenerForTest).isNotNull()
        sysUiHelper.setWindowVisible(true)
        sysUiHelper.start(Rect(0, 0, 100, 100))
        sysUiHelper.stopAndDestroy()
        assertThat(sysUiRegister).isEqualTo(1)
        assertThat(sysUiUnregister).isEqualTo(1)
        assertThat(sysUiDestroy).isEqualTo(1)
    }

    private fun createWmShellHelper(
        view: View,
        callback: RegionSamplingHelper.SamplingCallback,
        registrar: RegionSamplingHelper.SysuiCompositionSamplingListener,
    ): RegionSamplingHelper {
        return object : RegionSamplingHelper(
            view,
            callback,
            directExecutor,
            directExecutor,
            registrar,
        ) {
            override fun wrap(stopLayerControl: SurfaceControl?): SurfaceControl? = null
        }
    }

    private fun createSysUiHelper(
        view: View,
        callback: SysUiRegionSamplingHelper.SamplingCallback,
        registrar: SysUiRegionSamplingHelper.SysuiCompositionSamplingListener,
    ): SysUiRegionSamplingHelper {
        return object : SysUiRegionSamplingHelper(
            view,
            callback,
            directExecutor,
            directExecutor,
            registrar,
        ) {
            override fun wrap(stopLayerControl: SurfaceControl?): SurfaceControl? = null
        }
    }

    private companion object {
        private const val PERMISSION_READ_FRAME_BUFFER = "android.permission.READ_FRAME_BUFFER"
    }
}
