/*
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.taskbar

import android.app.Application
import android.content.Context
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.android.launcher3.util.SettingsCache
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = Application::class)
class TaskbarGestureHintToggleTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Settings.System.putString(context.contentResolver, "navigation_bar_hint", null)
    }

    @After
    fun tearDown() {
        Settings.System.putString(context.contentResolver, "navigation_bar_hint", null)
    }

    @Test
    fun navigationBarHintUri_matchesSystemSettingAndDefaultsToShown() {
        assertThat(TaskbarManagerImpl.NAVIGATION_BAR_HINT_URI)
            .isEqualTo(Settings.System.getUriFor("navigation_bar_hint"))

        val cache = SettingsCache.INSTANCE.get(context)
        assertThat(cache.getValue(TaskbarManagerImpl.NAVIGATION_BAR_HINT_URI)).isTrue()

        Settings.System.putInt(context.contentResolver, "navigation_bar_hint", 0)
        cache.onChange(false, TaskbarManagerImpl.NAVIGATION_BAR_HINT_URI)
        assertThat(cache.getValue(TaskbarManagerImpl.NAVIGATION_BAR_HINT_URI)).isFalse()

        Settings.System.putInt(context.contentResolver, "navigation_bar_hint", 1)
        cache.onChange(false, TaskbarManagerImpl.NAVIGATION_BAR_HINT_URI)
        assertThat(cache.getValue(TaskbarManagerImpl.NAVIGATION_BAR_HINT_URI)).isTrue()
    }
}
