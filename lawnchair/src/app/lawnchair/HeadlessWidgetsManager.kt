package app.lawnchair

import android.annotation.SuppressLint
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.RemoteViews
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.dagger.ApplicationContext
import com.android.launcher3.dagger.LauncherAppComponent
import com.android.launcher3.dagger.LauncherAppSingleton
import com.android.launcher3.util.DaggerSingletonObject
import com.android.launcher3.util.DaggerSingletonTracker
import com.android.launcher3.util.SafeCloseable
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.plus

@LauncherAppSingleton
class HeadlessWidgetsManager(
    private val context: Context,
) : SafeCloseable {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        tracker: DaggerSingletonTracker,
    ) : this(context) {
        tracker.addCloseable(this)
    }

    private val scope = MainScope() + CoroutineName("HeadlessWidgetsManager")
    private val prefs = LauncherPrefs.getDevicePrefs(context)
    private val widgetManager = AppWidgetManager.getInstance(context)
    private val host = HeadlessAppWidgetHost(context)
    private val widgetsMap = mutableMapOf<String, Widget>()
    private val activeSubscribers = AtomicInteger(0)

    @VisibleForTesting
    internal fun isListeningForTesting(): Boolean = activeSubscribers.get() > 0

    private fun acquireListening() {
        if (activeSubscribers.getAndIncrement() == 0) {
            safeStartListening()
        }
    }

    private fun releaseListening() {
        val remaining = activeSubscribers.decrementAndGet()
        if (remaining <= 0) {
            activeSubscribers.compareAndSet(remaining, 0)
            safeStopListening()
        }
    }

    private fun safeStartListening() {
        try {
            host.startListening()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to start headless AppWidgetHost listening", e)
        }
    }

    private fun safeStopListening() {
        try {
            host.stopListening()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to stop headless AppWidgetHost listening", e)
        }
    }

    fun getWidget(info: AppWidgetProviderInfo, prefKey: String): Widget {
        val cached = widgetsMap[prefKey]
        if (cached != null && cached.info.provider == info.provider) return cached
        // The provider can change while the launcher runs (a Google app update, or its search
        // box widget briefly missing so another of its widgets is picked). Rebind under the new
        // provider; Widget.bind() deletes the old ID because it no longer matches.
        cached?.clearCachedView()
        return Widget(info, prefKey).also { widgetsMap[prefKey] = it }
    }

    fun subscribeUpdates(info: AppWidgetProviderInfo, prefKey: String): Flow<AppWidgetHostView> {
        val widget = getWidget(info, prefKey)
        if (!widget.isBound) {
            return emptyFlow()
        }
        return widget.updates
    }

    override fun close() {
        scope.cancel()
        widgetsMap.values.forEach { it.clearCachedView() }
        widgetsMap.clear()
        activeSubscribers.set(0)
        safeStopListening()
    }

    private class HeadlessAppWidgetHost(context: Context) : AppWidgetHost(context, 1028) {

        override fun onCreateView(
            context: Context,
            appWidgetId: Int,
            appWidget: AppWidgetProviderInfo?,
        ): AppWidgetHostView {
            return HeadlessAppWidgetHostView(context)
        }
    }

    @SuppressLint("ViewConstructor")
    private class HeadlessAppWidgetHostView(context: Context) : AppWidgetHostView(context) {

        var updateCallback: ((view: AppWidgetHostView) -> Unit)? = null

        override fun updateAppWidget(remoteViews: RemoteViews?) {
            try {
                super.updateAppWidget(remoteViews)
                updateCallback?.invoke(this)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to apply RemoteViews for headless widget $appWidgetId", e)
            }
        }
    }

    inner class Widget internal constructor(val info: AppWidgetProviderInfo, private val prefKey: String) {

        private var widgetId = prefs.getInt(prefKey, -1)
        private var cachedView: HeadlessAppWidgetHostView? = null
        private var cachedViewWidgetId: Int = -1
        val isBound: Boolean
            get() = widgetManager.getAppWidgetInfo(widgetId)?.provider == info.provider
        val updates = callbackFlow {
            var listeningAcquired = false
            try {
                // AppWidgetHost.stopListening() preserves mListeners; reusing the inflated host
                // view across background stop/start transitions avoids a blank-view flash on Home
                // return while still receiving any pending RemoteViews updates on startListening().
                val view = cachedView?.takeIf { cachedViewWidgetId == widgetId } ?: try {
                    (host.createView(context, widgetId, info) as? HeadlessAppWidgetHostView)?.also {
                        cachedView = it
                        cachedViewWidgetId = widgetId
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to create headless widget view for ${info.provider}", e)
                    null
                }
                if (view == null) {
                    close()
                    return@callbackFlow
                }
                var deliveredDuringStart = false
                view.updateCallback = {
                    deliveredDuringStart = true
                    trySend(it)
                }
                acquireListening()
                listeningAcquired = true
                if (!deliveredDuringStart) {
                    trySend(view)
                }
                awaitClose { view.updateCallback = null }
            } finally {
                if (listeningAcquired) {
                    releaseListening()
                }
            }
        }
            .onStart { if (!isBound) throw WidgetNotBoundException() }
            .shareIn(
                scope,
                SharingStarted.WhileSubscribed(),
                replay = 1,
            )

        init {
            bind()
        }

        internal fun clearCachedView() {
            cachedView?.updateCallback = null
            cachedView = null
            cachedViewWidgetId = -1
        }

        fun bind() {
            if (!isBound) {
                // Another manager may already have replaced this instance's cached ID. Reuse
                // its valid persisted binding before allocating an additional headless widget.
                val persistedId = prefs.getInt(prefKey, -1)
                if (
                    persistedId > -1 && persistedId != widgetId &&
                    widgetManager.getAppWidgetInfo(persistedId)?.provider == info.provider
                ) {
                    widgetId = persistedId
                    clearCachedView()
                    return
                }

                if (widgetId > -1) {
                    host.deleteAppWidgetId(widgetId)
                }

                widgetId = host.allocateAppWidgetId()
                clearCachedView()
                widgetManager.bindAppWidgetIdIfAllowed(
                    widgetId,
                    info.profile,
                    info.provider,
                    null,
                )
            }

            prefs.edit { putInt(prefKey, widgetId) }
        }

        fun getBindIntent(): Intent? {
            // A previously allocated ID can become invalid while this process remains alive.
            // Refresh each unbound attempt instead of reusing that ID until the next restart.
            // bind() preserves an existing binding and may now succeed without another dialog.
            bind()
            if (isBound) return null

            return Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
        }
    }

    private class WidgetNotBoundException : RuntimeException()

    companion object {
        private const val TAG = "HeadlessWidgetsManager"

        val INSTANCE = DaggerSingletonObject(LauncherAppComponent::getHeadlessWidgetsManager)
    }
}
