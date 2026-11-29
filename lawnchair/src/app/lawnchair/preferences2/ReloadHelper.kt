/*
 * Copyright 2022, Lawnchair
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

package app.lawnchair.preferences2

import android.content.Context
import app.lawnchair.LawnchairLauncher
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherAppState
import com.android.launcher3.graphics.ThemeManager
import com.android.launcher3.util.Executors
import com.android.quickstep.TouchInteractionService
import com.android.quickstep.util.TISBindHelper

class ReloadHelper(
    private val context: Context,
    /**
     * Brings [PreferenceManager2]'s cached values up to date before a reload reads them; see
     * [PreferenceManager2.refreshCachedPreferences].
     */
    private val refreshPreferenceCache: () -> Unit = {
        PreferenceManager2.getInstance(context).refreshCachedPreferences()
    },
) {

    private val idp: InvariantDeviceProfile
        get() = InvariantDeviceProfile.INSTANCE.get(context)
    private var tis: TouchInteractionService.TISBinder? = null
    private var tisBinder: TISBindHelper? = null

    private fun getOrCreateTisBinder(): TISBindHelper {
        return tisBinder ?: TISBindHelper(context) { tis = it }.also { tisBinder = it }
    }

    fun close() {
        tisBinder?.onDestroy()
        tisBinder = null
        tis = null
    }

    fun reloadGrid() {
        refreshPreferenceCache()
        idp.onPreferencesChanged(context)
    }

    fun recreate() {
        refreshPreferenceCache()
        LawnchairLauncher.instance?.recreateIfNotScheduled()
    }

    fun restart() {
        reloadGrid()
        recreate()
    }

    /**
     * This doesn't work, please migrate this to being a [ThemeManager] reload,
     * as of right now the behaviour is defaulted to L3 that listens on prefs changes
     */
    fun reloadIcons() {
        Executors.MODEL_EXECUTOR.execute {
            LauncherAppState.INSTANCE.get(context).iconCache.clearMemoryCache()
            LauncherAppState.INSTANCE.get(context).model.reloadIfActive()
        }
    }

    fun reloadTaskbar() {
        getOrCreateTisBinder().runOnBindToTouchInteractionService {
            tis?.taskbarManager?.recreateTaskbars()
        }
    }
}
