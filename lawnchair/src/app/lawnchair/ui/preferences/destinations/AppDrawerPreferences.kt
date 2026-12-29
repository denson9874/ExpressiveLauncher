/*
 * Copyright 2021, Lawnchair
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

package app.lawnchair.ui.preferences.destinations

import android.app.AppOpsManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Process
import android.provider.Settings
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lawnchair.allapps.DrawerSortOrder
import app.lawnchair.preferences.PreferenceAdapter
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.preferences.rememberTransformAdapter
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.theme.color.ColorMode
import app.lawnchair.ui.preferences.LocalIsExpandedScreen
import app.lawnchair.ui.preferences.components.AppDrawerHapticFeedbackPreference
import app.lawnchair.ui.preferences.components.NavigationActionPreference
import app.lawnchair.ui.preferences.components.PermissionDialog
import app.lawnchair.ui.preferences.components.colorpreference.ColorPreference
import app.lawnchair.ui.preferences.components.controls.ListPreference
import app.lawnchair.ui.preferences.components.controls.ListPreferenceEntry
import app.lawnchair.ui.preferences.components.controls.SliderPreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreferenceWithPreview
import app.lawnchair.ui.preferences.components.controls.WarningPreference
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceLayout
import app.lawnchair.ui.preferences.navigation.AppDrawerHiddenApps
import app.lawnchair.ui.preferences.navigation.Predictions
import app.lawnchair.ui.preferences.pro.ProGate
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.R

object AppDrawerRoutes {
    const val HIDDEN_APPS = "hiddenApps"
}

@Composable
fun AppDrawerPreferences(
    modifier: Modifier = Modifier,
) {
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()
    val context = LocalContext.current
    val resources = context.resources
    val isFoldable = InvariantDeviceProfile.deviceType == InvariantDeviceProfile.TYPE_MULTI_DISPLAY

    PreferenceLayout(
        label = stringResource(id = R.string.app_drawer_label),
        backArrowVisible = !LocalIsExpandedScreen.current,
        modifier = modifier,
    ) {
        ProGate(
            lockedTitle = stringResource(id = R.string.layout),
        ) {
            val drawerListAdapter = prefs.drawerList.getAdapter()
            Column {
                DrawerLayoutPreference(drawerListAdapter)
                ExpandAndShrink(visible = drawerListAdapter.state.value) {
                    AppDrawerFolderPreferenceItem()
                }
            }
        }
        val hiddenApps = prefs2.hiddenApps.getAdapter().state.value
        PreferenceGroup(heading = stringResource(id = R.string.general_label)) {
            ProGate(
                lockedTitle = stringResource(id = R.string.hidden_apps_label),
            ) {
                NavigationActionPreference(
                    label = stringResource(id = R.string.hidden_apps_label),
                    destination = AppDrawerHiddenApps,
                    subtitle = resources.getQuantityString(R.plurals.apps_count, hiddenApps.size, hiddenApps.size),
                )
            }
            DrawerSortOrderPreference(prefs2.drawerSortOrder.getAdapter())
            SearchBarPreference(SearchRoute.DRAWER_SEARCH, showLabel = false)
            SwitchPreference(
                adapter = prefs2.appDrawerSearchBarTransparentOnScroll.getAdapter(),
                label = stringResource(id = R.string.pref_all_apps_search_bar_transparent_on_scroll),
                description = stringResource(id = R.string.pref_all_apps_search_bar_transparent_on_scroll_description),
            )
            SwitchPreference(
                adapter = prefs2.showSuggestedAppsInDrawer.getAdapter(),
                label = stringResource(R.string.show_suggested_apps_in_drawer),
                description = stringResource(R.string.show_suggested_apps_in_drawer_description),
            )
            NavigationActionPreference(
                label = stringResource(R.string.suggestion_pref_screen_title),
                destination = Predictions,
            )
            SwitchPreference(
                adapter = prefs2.allAppsSheetForHandheld.getAdapter(),
                label = stringResource(id = R.string.pref_all_apps_sheet_title),
                description = stringResource(id = R.string.pref_all_apps_sheet_description),
            )
            SwitchPreference(
                adapter = prefs.drawerSmartCategories.getAdapter(),
                label = stringResource(id = R.string.drawer_smart_categories_title),
                description = stringResource(id = R.string.drawer_smart_categories_description),
            )
            AppDrawerHapticFeedbackPreference()
        }
        ProGate(
            lockedTitle = stringResource(R.string.style),
        ) {
            PreferenceGroup(heading = stringResource(R.string.style)) {
                ColorPreference(preference = prefs2.appDrawerBackgroundColor)
                AppDrawerTextColorPreference()
                SliderPreference(
                    label = stringResource(id = R.string.background_opacity),
                    adapter = prefs.drawerOpacity.getAdapter(),
                    step = 0.1f,
                    valueRange = 0F..1F,
                    showAsPercentage = true,
                )
                ColorPreference(preference = prefs2.workProfileTabBackgroundColor)
                SwitchPreference(
                    label = stringResource(id = R.string.work_profile_tab_container_background_label),
                    adapter = prefs2.workProfileTabContainerBackground.getAdapter(),
                )
                SwitchPreference(
                    label = stringResource(id = R.string.pref_all_apps_search_bar_background),
                    adapter = prefs2.appDrawerSearchBarBackground.getAdapter(),
                )
            }
        }
        ProGate(
            lockedTitle = stringResource(id = R.string.grid),
        ) {
            PreferenceGroup(heading = stringResource(id = R.string.grid)) {
                val drawerColumnsAdapter = prefs2.drawerColumns.getAdapter()
                val drawerColumnsUnfoldedAdapter = prefs2.drawerColumnsUnfolded.getAdapter()
                val drawerRowsAdapter = prefs2.drawerRows.getAdapter()
                val drawerRowsUnfoldedAdapter = prefs2.drawerRowsUnfolded.getAdapter()
                if (isFoldable) {
                    SliderPreference(
                        label = stringResource(id = R.string.state_folded, stringResource(id = R.string.app_drawer_columns)),
                        adapter = drawerColumnsAdapter,
                        step = 1,
                        valueRange = 3..10,
                    )
                    SliderPreference(
                        label = stringResource(id = R.string.state_unfolded, stringResource(id = R.string.app_drawer_columns)),
                        adapter = drawerColumnsUnfoldedAdapter,
                        step = 1,
                        valueRange = 3..10,
                    )
                    ExpandAndShrink(
                        visible = drawerColumnsAdapter.state.value > drawerColumnsUnfoldedAdapter.state.value,
                    ) {
                        WarningPreference(
                            text = stringResource(id = R.string.foldable_columns_error),
                        )
                    }
                    DrawerRowsSliderPreference(
                        label = stringResource(id = R.string.state_folded, stringResource(id = R.string.app_drawer_rows)),
                        adapter = drawerRowsAdapter,
                    )
                    DrawerRowsSliderPreference(
                        label = stringResource(id = R.string.state_unfolded, stringResource(id = R.string.app_drawer_rows)),
                        adapter = drawerRowsUnfoldedAdapter,
                    )
                } else {
                    SliderPreference(
                        label = stringResource(id = R.string.app_drawer_columns),
                        adapter = drawerColumnsAdapter,
                        step = 1,
                        valueRange = 3..10,
                    )
                    DrawerRowsSliderPreference(
                        label = stringResource(id = R.string.app_drawer_rows),
                        adapter = drawerRowsAdapter,
                    )
                }
                SliderPreference(
                    adapter = prefs2.drawerCellHeightFactor.getAdapter(),
                    label = stringResource(id = R.string.row_height_label),
                    valueRange = 0.3F..1.5F,
                    step = 0.1F,
                    showAsPercentage = true,
                )
                SliderPreference(
                    adapter = prefs2.drawerLeftRightMarginFactor.getAdapter(),
                    label = stringResource(id = R.string.app_drawer_indent_label),
                    valueRange = 0.0F..2.0F,
                    step = 0.05F,
                    showAsPercentage = true,
                )
                SliderPreference(
                    adapter = prefs2.drawerPaddingTopFactor.getAdapter(),
                    label = stringResource(id = R.string.top_padding_label),
                    valueRange = 1.0F..2.0F,
                    step = 0.05F,
                    showAsPercentage = true,
                )
            }
        }
        val showDrawerLabels = prefs2.showIconLabelsInDrawer.getAdapter()
        ProGate(
            lockedTitle = stringResource(id = R.string.icons),
        ) {
            PreferenceGroup(heading = stringResource(id = R.string.icons)) {
                SliderPreference(
                    label = stringResource(id = R.string.icon_sizes),
                    adapter = prefs2.drawerIconSizeFactor.getAdapter(),
                    step = 0.1f,
                    valueRange = 0.5F..1.5F,
                    showAsPercentage = true,
                )
                SwitchPreference(
                    adapter = showDrawerLabels,
                    label = stringResource(id = R.string.show_labels),
                )
                ExpandAndShrink(
                    visible = showDrawerLabels.state.value,
                ) {
                    SliderPreference(
                        label = stringResource(id = R.string.label_size),
                        adapter = prefs2.drawerIconLabelSizeFactor.getAdapter(),
                        step = 0.1F,
                        valueRange = 0.5F..1.5F,
                        showAsPercentage = true,
                    )
                }
                ExpandAndShrink(
                    visible = showDrawerLabels.state.value,
                ) {
                    SwitchPreference(
                        adapter = prefs2.twoLineAllApps.getAdapter(),
                        label = stringResource(R.string.twoline_label),
                    )
                }
            }
        }
        ProGate(
            lockedTitle = stringResource(id = R.string.advanced),
        ) {
            PreferenceGroup(heading = stringResource(id = R.string.advanced)) {
                SwitchPreference(
                    label = stringResource(id = R.string.pref_all_apps_show_scrollbar_title),
                    adapter = prefs2.showScrollbar.getAdapter(),
                )
            }
        }
    }
}

@Composable
private fun DrawerLayoutPreference(drawerListAdapter: PreferenceAdapter<Boolean>) {
    SwitchPreferenceWithPreview(
        label = stringResource(id = R.string.layout),
        checked = !drawerListAdapter.state.value,
        onCheckedChange = { drawerListAdapter.onChange(!it) },
        disabledLabel = stringResource(id = R.string.feed_default),
        disabledContent = {
            Box(
                modifier = Modifier
                    .height(24.dp)
                    .fillMaxWidth(0.8f)
                    .background(
                        MaterialTheme.colorScheme.surfaceContainerHighest,
                        RoundedCornerShape(16.dp),
                    ),
            )

            Column(modifier = Modifier, horizontalAlignment = Alignment.CenterHorizontally) {
                Row(
                    modifier = Modifier,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    repeat(4) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .background(
                                    MaterialTheme.colorScheme.surfaceContainerHighest,
                                    CircleShape,
                                ),
                        )
                    }
                }
            }
        },
        enabledLabel = stringResource(id = R.string.caddy_beta),
        enabledContent = {
            Box(
                modifier = Modifier
                    .height(24.dp)
                    .fillMaxWidth(0.8f)
                    .background(
                        MaterialTheme.colorScheme.surfaceContainerHighest,
                        RoundedCornerShape(16.dp),
                    ),
            )
            Row(modifier = Modifier, horizontalArrangement = Arrangement.SpaceBetween) {
                repeat(2) {
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier) {
                        repeat(2) {
                            Row(
                                modifier = Modifier,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                repeat(2) {
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .background(
                                                MaterialTheme.colorScheme.surfaceContainerHighest,
                                                CircleShape,
                                            ),
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                }
            }
        },
    )
}

@Composable
private fun DrawerSortOrderPreference(
    adapter: PreferenceAdapter<DrawerSortOrder>,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val entries = remember {
        DrawerSortOrder.entries.map { order ->
            ListPreferenceEntry(order) { stringResource(order.labelRes) }
        }
    }
    val appOps = remember { context.getSystemService(AppOpsManager::class.java) }
    fun hasUsageAccess() = appOps.checkOpNoThrow(
        AppOpsManager.OPSTR_GET_USAGE_STATS,
        Process.myUid(),
        context.packageName,
    ) == AppOpsManager.MODE_ALLOWED
    var showPermissionDialog by remember { mutableStateOf(false) }

    ListPreference(
        adapter = adapter,
        entries = entries,
        label = stringResource(R.string.drawer_sort_label),
        modifier = modifier,
    )
    // Most used needs usage access; without it the drawer stays alphabetical.
    LaunchedEffect(adapter.state.value) {
        if (adapter.state.value == DrawerSortOrder.MOST_USED && !hasUsageAccess()) showPermissionDialog = true
    }
    if (showPermissionDialog) {
        PermissionDialog(
            title = stringResource(id = R.string.missing_usage_access_label),
            text = stringResource(id = R.string.missing_usage_access_desc, stringResource(id = R.string.derived_app_name)),
            isPermanentlyDenied = true,
            onConfirm = {},
            onDismiss = { showPermissionDialog = false },
            onGoToSettings = {
                showPermissionDialog = false
                try {
                    context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                } catch (e: ActivityNotFoundException) {
                    Log.w("AppDrawerPreferences", "No activity found for ACTION_USAGE_ACCESS_SETTINGS", e)
                } catch (e: SecurityException) {
                    Log.w("AppDrawerPreferences", "SecurityException opening usage access settings", e)
                }
            },
        )
    }
}

@Composable
fun AppDrawerTextColorPreference(
    modifier: Modifier = Modifier,
) {
    ListPreference(
        adapter = preferenceManager2().drawerTextColor.getAdapter(),
        entries = ColorMode.entries(),
        label = stringResource(id = R.string.app_drawer_text_color),
        modifier = modifier,
    )
}

internal fun drawerRowsToSliderIndex(rows: Int): Int = if (rows <= 0) 0 else rows.coerceIn(4, 10) - 3

internal fun sliderIndexToDrawerRows(index: Int): Int = if (index <= 0) 0 else (index + 3).coerceIn(4, 10)

@Composable
private fun DrawerRowsSliderPreference(
    label: String,
    adapter: PreferenceAdapter<Int>,
) {
    val autoLabel = stringResource(id = R.string.app_drawer_rows_auto)
    val sliderAdapter = rememberTransformAdapter(
        adapter = adapter,
        transformGet = ::drawerRowsToSliderIndex,
        transformSet = ::sliderIndexToDrawerRows,
    )
    SliderPreference(
        label = label,
        adapter = sliderAdapter,
        valueRange = 0..7,
        step = 1,
        formatValue = { index ->
            val rows = sliderIndexToDrawerRows(index)
            if (rows == 0) autoLabel else rows.toString()
        },
    )
}
