/*
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.graphics

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.lawnchair.DeviceProfileOverrides
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.ReloadHelper
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.util.DaggerSingletonTracker
import com.android.launcher3.util.SandboxContext
import com.google.common.truth.Truth.assertThat
import com.patrykmichalik.opto.core.firstBlocking
import com.patrykmichalik.opto.core.setBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [37],
    application = Application::class,
    shadows = [GridCustomizationsLabelHiddenTest.ShadowReloadHelper::class],
)
class GridCustomizationsLabelHiddenTest {

    @Implements(ReloadHelper::class)
    class ShadowReloadHelper {
        @Implementation
        fun reloadGrid() {
            // Avoids DisplayController wm.shell.Flags stub mismatch under unit-test android-all.
        }
    }

    private class TestPreviewSandboxContext(
        base: Context,
        private val sandboxDpo: DeviceProfileOverrides,
    ) : SandboxContext(base) {
        override fun shouldCleanUpOnDestroy(): Boolean = false
        val dpo: DeviceProfileOverrides
            get() = sandboxDpo
    }

    private lateinit var context: Context
    private lateinit var proxy: GridCustomizationsProxy
    private lateinit var prefs2: PreferenceManager2

    private fun <T> allocate(type: Class<T>): T {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val unsafe = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }
            .get(null)
        @Suppress("UNCHECKED_CAST")
        return unsafeClass.getMethod("allocateInstance", Class::class.java)
            .invoke(unsafe, type) as T
    }

    private fun newTracker(): DaggerSingletonTracker {
        val ctor = DaggerSingletonTracker::class.java.getDeclaredConstructor()
        ctor.isAccessible = true
        return ctor.newInstance()
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        prefs2 = PreferenceManager2.getInstance(context)
        prefs2.showIconLabelsOnHomeScreen.setBlocking(true)
        prefs2.refreshCachedPreferences()
        shadowOf(Looper.getMainLooper()).idle()
        proxy = GridCustomizationsProxy(
            context,
            allocate(ThemeManager::class.java),
            allocate(LauncherPrefs::class.java),
            null,
            newTracker(),
        )
    }

    @Test
    fun queryAndUpdateWorkspaceItemsLabelHidden_roundTripsPreferenceAndNotifiesBothUris() {
        val queryUri = Uri.parse(
            "content://dev.launcher.expressive.l3.grid_control/workspace_items_label_hidden"
        )
        val setUri = Uri.parse(
            "content://dev.launcher.expressive.l3.grid_control/set_workspace_items_label_hidden"
        )

        val notifiedUris = mutableListOf<Uri>()
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                if (uri != null) {
                    notifiedUris.add(uri)
                }
            }
        }
        context.contentResolver.registerContentObserver(queryUri, true, observer)
        context.contentResolver.registerContentObserver(setUri, true, observer)

        try {
            // Missing boolean_value must be rejected without mutating state.
            assertThat(proxy.update(setUri, ContentValues(), null, null)).isEqualTo(0)
            assertThat(prefs2.showIconLabelsOnHomeScreen.firstBlocking()).isTrue()

            // Update to hide workspace app names (boolean_value = true => labels hidden)
            val hideValues = ContentValues().apply {
                put(GridCustomizationsProxy.BOOLEAN_VALUE, true)
            }
            val hideResult = proxy.update(setUri, hideValues, null, null)
            shadowOf(Looper.getMainLooper()).idle()

            assertThat(hideResult).isEqualTo(1)
            assertThat(prefs2.showIconLabelsOnHomeScreen.firstBlocking()).isFalse()
            assertThat(notifiedUris).contains(setUri)
            assertThat(notifiedUris).contains(queryUri)

            proxy.query(queryUri, null, null, null, null).use { cursor ->
                assertThat(cursor).isNotNull()
                assertThat(cursor!!.moveToFirst()).isTrue()
                val colIndex = cursor.getColumnIndex(GridCustomizationsProxy.BOOLEAN_VALUE)
                assertThat(colIndex).isAtLeast(0)
                assertThat(cursor.getInt(colIndex)).isEqualTo(1)
            }

            // Update to show workspace app names (boolean_value = false => labels shown)
            notifiedUris.clear()
            val showValues = ContentValues().apply {
                put(GridCustomizationsProxy.BOOLEAN_VALUE, false)
            }
            val showResult = proxy.update(setUri, showValues, null, null)
            shadowOf(Looper.getMainLooper()).idle()

            assertThat(showResult).isEqualTo(1)
            assertThat(prefs2.showIconLabelsOnHomeScreen.firstBlocking()).isTrue()
            proxy.query(queryUri, null, null, null, null).use { cursor ->
                assertThat(cursor).isNotNull()
                assertThat(cursor!!.moveToFirst()).isTrue()
                val colIndex = cursor.getColumnIndex(GridCustomizationsProxy.BOOLEAN_VALUE)
                assertThat(cursor.getInt(colIndex)).isAtLeast(0)
                assertThat(cursor.getInt(colIndex)).isEqualTo(0)
            }
        } finally {
            context.contentResolver.unregisterContentObserver(observer)
        }
    }

    @Test
    fun sandboxPreviewUpdate_keepsPreviewOverrideIsolatedFromPersistedPreferenceOnDiscard() {
        val dummySandbox = object : SandboxContext(context) {
            override fun shouldCleanUpOnDestroy(): Boolean = false
        }
        val previewProxy = GridCustomizationsProxy(
            dummySandbox,
            allocate(ThemeManager::class.java),
            allocate(LauncherPrefs::class.java),
            null,
            newTracker(),
        )
        val hideValues = ContentValues().apply {
            put(GridCustomizationsProxy.BOOLEAN_VALUE, true)
        }
        val previewResult = previewProxy.handleUpdate(
            "/set_workspace_items_label_hidden",
            hideValues,
        )

        assertThat(previewResult).isEqualTo(1)
        // Persisted PreferenceManager2 value must remain untouched (true) when previewing!
        assertThat(prefs2.showIconLabelsOnHomeScreen.firstBlocking()).isTrue()

        val queryUri = Uri.parse(
            "content://dev.launcher.expressive.l3.grid_control/workspace_items_label_hidden"
        )
        previewProxy.query(queryUri, null, null, null, null).use { cursor ->
            assertThat(cursor).isNotNull()
            assertThat(cursor!!.moveToFirst()).isTrue()
            assertThat(cursor.getInt(cursor.getColumnIndex(GridCustomizationsProxy.BOOLEAN_VALUE)))
                .isEqualTo(1)
        }
    }
}
