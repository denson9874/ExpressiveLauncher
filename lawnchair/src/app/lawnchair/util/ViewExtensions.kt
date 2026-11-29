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

package app.lawnchair.util

import android.view.View
import com.android.launcher3.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive

val View.viewAttachedScope: CoroutineScope
    get() {
        val existing = getTag(R.id.view_attached_scope) as? CoroutineScope
        if (existing != null && existing.isActive) {
            return existing
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        setTag(R.id.view_attached_scope, scope)
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit

            override fun onViewDetachedFromWindow(v: View) {
                v.removeOnAttachStateChangeListener(this)
                if (v.getTag(R.id.view_attached_scope) === scope) {
                    v.setTag(R.id.view_attached_scope, null)
                }
                scope.cancel()
            }
        })
        return scope
    }
