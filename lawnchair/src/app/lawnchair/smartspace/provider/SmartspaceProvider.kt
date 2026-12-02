package app.lawnchair.smartspace.provider

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.lifecycle.Lifecycle
import app.lawnchair.ExpressiveCore
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceScores
import app.lawnchair.smartspace.model.SmartspaceTarget
import app.lawnchair.smartspace.model.areSmartspaceTargetsEquivalent
import app.lawnchair.ui.preferences.PreferenceActivity
import app.lawnchair.ui.preferences.navigation.Smartspace
import com.android.launcher3.BuildConfig
import com.android.launcher3.R
import com.android.launcher3.dagger.ApplicationContext
import com.android.launcher3.dagger.LauncherAppComponent
import com.android.launcher3.dagger.LauncherAppSingleton
import com.android.launcher3.util.DaggerSingletonObject
import com.android.launcher3.util.DaggerSingletonTracker
import com.android.launcher3.util.SafeCloseable
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch

@LauncherAppSingleton
class SmartspaceProvider(
    private val context: Context,
) : SafeCloseable {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        tracker: DaggerSingletonTracker,
    ) : this(context) {
        tracker.addCloseable(this)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val glanceMessages = GlanceMessagesProvider(context)

    // Also the list of toggles on the At a Glance settings page, so a source left out here is hidden there.
    private val widgetReader = SmartspaceWidgetReader(context)

    val dataSources = listOfNotNull(
        widgetReader,
        FallbackWeatherProvider(context, widgetReader.hasWeather),
        glanceMessages,
        BatteryStatusProvider(context),
        BluetoothBatteryProvider(context),
        TorchProvider(context),
        NowPlayingProvider(context).takeIf { ExpressiveCore.supportsNowPlaying() },
        OnboardingProvider(context),
    )

    private val state = dataSources
        .map { dataSource ->
            // Seed WhileSubscribed restarts with each source's last known state instead of an
            // empty State(), preventing transient glance-only -> weather card churn on Home return.
            val lastState = AtomicReference(SmartspaceDataSource.State())
            dataSource.targets
                .onEach { lastState.set(it) }
                .onStart { emit(lastState.get()) }
                .catch { error ->
                    Log.w("SmartspaceProvider", "Isolated error in ${dataSource.javaClass.simpleName}", error)
                    val empty = SmartspaceDataSource.State()
                    lastState.set(empty)
                    emit(empty)
                }
        }
        .reduce { acc, flow -> flow.combine(acc) { a, b -> a + b } }
        .shareIn(
            scope,
            SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000L),
            replay = 1,
        )
    val targets = state
        .map {
            val targets = if (it.requiresSetup.isNotEmpty()) {
                listOf(setupTarget) + it.targets
            } else {
                it.targets
            }
            applyExpressiveSmartspaceTargetPolicy(
                attachGlanceMessage(preferLiveWeather(targets)),
                BuildConfig.IS_EXPRESSIVE_PRODUCT,
            )
        }
        .distinctUntilChanged(::areSmartspaceTargetsEquivalent)
    val previewTargets = state
        .map {
            applyExpressiveSmartspaceTargetPolicy(
                attachGlanceMessage(preferLiveWeather(it.targets)),
                BuildConfig.IS_EXPRESSIVE_PRODUCT,
            )
        }
        .distinctUntilChanged(::areSmartspaceTargetsEquivalent)

    private val setupCoordinator = SmartspaceSetupCoordinator<SmartspaceDataSource>(
        isEnabled = { it.enabledPref.get().first() },
        requiresSetup = { it.requiresSetup() },
        onSetupDone = { it.onSetupDone() },
    )

    private val setupTarget = SmartspaceTarget(
        id = "smartspaceSetup",
        headerAction = SmartspaceAction(
            id = "smartspaceSetupAction",
            title = context.getString(R.string.smartspace_requires_setup),
            intent = PreferenceActivity.createIntent(context, Smartspace),
        ),
        score = 999f,
        featureType = SmartspaceTarget.FeatureType.FEATURE_TIPS,
    )

    init {
        if (!glanceMessages.isCakeyEnableOnceComplete()) {
            scope.launch { glanceMessages.enableOnceForCakey() }
        }
    }

    suspend fun startSetup(activity: Activity, lifecycle: Lifecycle) {
        setupCoordinator.collectRequests(
            requests = state.map { it.requiresSetup },
            lifecycle = lifecycle,
            startSetup = { it.startSetup(activity) },
        )
    }

    override fun close() {
        // The provider is application-scoped. Cancelling its sharing scope releases every
        // data-source subscription and registered receiver when the app graph is torn down.
        scope.cancel()
    }

    companion object {
        @JvmField val INSTANCE = DaggerSingletonObject(LauncherAppComponent::getSmartspaceProvider)
    }
}

/**
 * Keeps Expressive's local Smartspace fallback useful from the first frame. Pixel Launcher leads
 * with the date; onboarding and setup prompts must not displace that glanceable content. Weather
 * targets use the date card layout, so promoting them preserves live weather when it is available
 * and naturally falls back to the date-only target when it is not.
 */
internal fun applyExpressiveSmartspaceTargetPolicy(
    targets: List<SmartspaceTarget>,
    isExpressiveProduct: Boolean,
): List<SmartspaceTarget> {
    if (!isExpressiveProduct) return targets

    return targets
        .asSequence()
        .filterNot { it.featureType == SmartspaceTarget.FeatureType.FEATURE_ONBOARDING }
        .map {
            if (it.featureType == SmartspaceTarget.FeatureType.FEATURE_WEATHER) {
                it.copy(score = EXPRESSIVE_DATE_SCORE)
            } else {
                it
            }
        }
        .toList()
}

private const val EXPRESSIVE_DATE_SCORE = SmartspaceScores.SCORE_ONBOARDING + 1f

/**
 * Keeps one weather/date card. The Google app's live weather wins; the backup weather is shown only
 * when it is missing, and then replaces the date-only placeholder so the date is not shown twice.
 */
internal fun preferLiveWeather(targets: List<SmartspaceTarget>): List<SmartspaceTarget> {
    if (targets.none { it.id == FallbackWeatherProvider.TARGET_ID }) return targets
    val hasLiveWeather = targets.any { it.id == SmartspaceWidgetReader.WEATHER_TARGET_ID }
    val dropped = if (hasLiveWeather) {
        FallbackWeatherProvider.TARGET_ID
    } else {
        SmartspaceWidgetReader.DUMMY_TARGET_ID
    }
    return targets.filterNot { it.id == dropped }
}
