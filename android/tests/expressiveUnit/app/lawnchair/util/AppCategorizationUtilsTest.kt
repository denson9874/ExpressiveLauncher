/*
 * Copyright 2026 Daryl Denson and Expressive Launcher contributors.
 * SPDX-License-Identifier: Apache-2.0
 * https://github.com/denson9874/ExpressiveLauncher
 */

package app.lawnchair.util

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import com.android.launcher3.R
import com.android.launcher3.model.data.AppInfo
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = Application::class)
class AppCategorizationUtilsTest {

    private fun fakeApp(pkg: String, cls: String = "MainActivity"): AppInfo = AppInfo().apply {
        componentName = ComponentName(pkg, "$pkg.$cls")
        intent = Intent(Intent.ACTION_MAIN).setComponent(componentName)
        user = Process.myUserHandle()
    }

    @Test
    fun resolveNativeCategoryLabel_mapsAllAndroidCategoriesToLocalizedResources() {
        val context = ApplicationProvider.getApplicationContext<Application>()

        assertThat(resolveNativeCategoryLabel(ApplicationInfo.CATEGORY_GAME, context))
            .isEqualTo(context.getString(R.string.category_games))
        assertThat(resolveNativeCategoryLabel(ApplicationInfo.CATEGORY_AUDIO, context))
            .isEqualTo(context.getString(R.string.category_audio))
        assertThat(resolveNativeCategoryLabel(ApplicationInfo.CATEGORY_VIDEO, context))
            .isEqualTo(context.getString(R.string.category_video))
        assertThat(resolveNativeCategoryLabel(ApplicationInfo.CATEGORY_IMAGE, context))
            .isEqualTo(context.getString(R.string.category_photography))
        assertThat(resolveNativeCategoryLabel(ApplicationInfo.CATEGORY_SOCIAL, context))
            .isEqualTo(context.getString(R.string.category_social))
        assertThat(resolveNativeCategoryLabel(ApplicationInfo.CATEGORY_NEWS, context))
            .isEqualTo(context.getString(R.string.category_news))
        assertThat(resolveNativeCategoryLabel(ApplicationInfo.CATEGORY_MAPS, context))
            .isEqualTo(context.getString(R.string.category_maps))
        assertThat(resolveNativeCategoryLabel(ApplicationInfo.CATEGORY_PRODUCTIVITY, context))
            .isEqualTo(context.getString(R.string.category_productivity))
        assertThat(resolveNativeCategoryLabel(ApplicationInfo.CATEGORY_ACCESSIBILITY, context))
            .isEqualTo(context.getString(R.string.category_accessibility))
        assertThat(resolveNativeCategoryLabel(ApplicationInfo.CATEGORY_UNDEFINED, context))
            .isNull()
    }

    @Test
    fun categorizeApps_usesLocalizedLabelsNativeCategoriesAndCleanFallback() {
        val context = ApplicationProvider.getApplicationContext<Application>()

        val googleMaps = fakeApp("com.google.android.apps.maps")
        val settings = fakeApp("com.android.settings")
        val game = fakeApp("com.example.game")
        val social = fakeApp("com.example.social")
        val flowerpotApp = fakeApp("com.example.customtool")
        val unknownApp = fakeApp("com.example.unknown")

        val categories = mapOf(
            "com.example.game" to ApplicationInfo.CATEGORY_GAME,
            "com.example.social" to ApplicationInfo.CATEGORY_SOCIAL,
        )

        val result = categorizeAppsWithSystemAndGoogle(
            apps = listOf(googleMaps, settings, game, social, flowerpotApp, unknownApp),
            context = context,
            isSystemApp = { it.targetPackage == "com.android.settings" },
            nativeCategoryResolver = { pkg -> categories[pkg] ?: ApplicationInfo.CATEGORY_UNDEFINED },
            flowerpotFallback = { remaining ->
                mapOf(
                    "Tools" to remaining.filter { it.targetPackage == "com.example.customtool" },
                    "Other" to remaining.filter { it.targetPackage == "com.example.unknown" },
                )
            },
        )

        assertThat(result[context.getString(R.string.category_google_apps)]).containsExactly(googleMaps)
        assertThat(result[context.getString(R.string.category_system_apps)]).containsExactly(settings)
        assertThat(result[context.getString(R.string.category_games)]).containsExactly(game)
        assertThat(result[context.getString(R.string.category_social)]).containsExactly(social)
        assertThat(result["Tools"]).containsExactly(flowerpotApp)
        assertThat(result[context.getString(R.string.others_category_label)]).containsExactly(unknownApp)
        // Hardcoded legacy strings must not appear.
        assertThat(result).doesNotContainKey("System Apps")
        assertThat(result).doesNotContainKey("Google Apps")
        assertThat(result).doesNotContainKey("Other")
    }
}
