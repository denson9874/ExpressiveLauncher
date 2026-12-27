/*
 * Copyright 2026 Daryl Denson and Expressive Launcher contributors.
 * SPDX-License-Identifier: Apache-2.0
 * https://github.com/denson9874/ExpressiveLauncher
 */

package com.android.launcher3.widgetpicker

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import androidx.test.core.app.ApplicationProvider
import com.android.launcher3.FeatureFlagsImpl
import com.android.launcher3.compose.ComposeFacade
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = Application::class)
class FeatureFlagsWidgetPickerTest {

    @Test
    fun enableWidgetPickerRefactor_isEnabledWithComposeAvailable() {
        assertThat(FeatureFlagsImpl().enableWidgetPickerRefactor()).isTrue()
        assertThat(WidgetPickerActivity.isWidgetPickerRefactorEnabled()).isTrue()
        assertThat(ComposeFacade.isComposeAvailable()).isTrue()
    }

    @Test
    fun findCreateWidgetIntent_resolvesOnlyExportedEnabledActivity() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val shadowPm = shadowOf(context.packageManager)

        assertThat(WidgetPickerComposeWrapperImpl.findCreateWidgetIntent(context)).isNull()

        val hiddenComponent = ComponentName("com.example.hidden", "com.example.hidden.CreateActivity")
        shadowPm.addOrUpdateActivity(
            ActivityInfo().apply {
                packageName = hiddenComponent.packageName
                name = hiddenComponent.className
                exported = false
                enabled = true
            },
        )
        shadowPm.addIntentFilterForActivity(
            hiddenComponent,
            IntentFilter(WidgetPickerComposeWrapperImpl.ACTION_CREATE_WIDGET),
        )
        assertThat(WidgetPickerComposeWrapperImpl.findCreateWidgetIntent(context)).isNull()

        val disabledComponent = ComponentName("com.example.disabled", "com.example.disabled.CreateActivity")
        shadowPm.addOrUpdateActivity(
            ActivityInfo().apply {
                packageName = disabledComponent.packageName
                name = disabledComponent.className
                exported = true
                enabled = false
            },
        )
        shadowPm.addIntentFilterForActivity(
            disabledComponent,
            IntentFilter(WidgetPickerComposeWrapperImpl.ACTION_CREATE_WIDGET),
        )
        assertThat(WidgetPickerComposeWrapperImpl.findCreateWidgetIntent(context)).isNull()

        val validComponent = ComponentName("com.google.android.apps.widgets", "com.google.android.apps.widgets.CreateActivity")
        shadowPm.addOrUpdateActivity(
            ActivityInfo().apply {
                packageName = validComponent.packageName
                name = validComponent.className
                exported = true
                enabled = true
            },
        )
        shadowPm.addIntentFilterForActivity(
            validComponent,
            IntentFilter(WidgetPickerComposeWrapperImpl.ACTION_CREATE_WIDGET),
        )

        val resolved = WidgetPickerComposeWrapperImpl.findCreateWidgetIntent(context)
        assertThat(resolved).isNotNull()
        assertThat(resolved!!.action).isEqualTo(WidgetPickerComposeWrapperImpl.ACTION_CREATE_WIDGET)
        assertThat(resolved.component).isEqualTo(validComponent)
        assertThat(resolved.flags and Intent.FLAG_ACTIVITY_NEW_TASK).isEqualTo(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
