package app.lawnchair.ui.preferences.about

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.annotation.StringRes
import app.lawnchair.ui.preferences.PreferenceActivity
import app.lawnchair.ui.preferences.navigation.About
import com.android.launcher3.BuildConfig
import com.android.launcher3.R
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import retrofit2.create

internal const val EXTRA_OPEN_EXPRESSIVE_UPDATE_PROMPT =
    "app.lawnchair.extra.OPEN_EXPRESSIVE_UPDATE_PROMPT"

enum class ExpressiveUpdateSnoozeOption(
    @StringRes val labelResId: Int,
    val durationMillis: Long,
) {
    ONE_HOUR(R.string.expressive_update_snooze_one_hour, TimeUnit.HOURS.toMillis(1)),
    ONE_DAY(R.string.expressive_update_snooze_one_day, TimeUnit.DAYS.toMillis(1)),
    THREE_DAYS(R.string.expressive_update_snooze_three_days, TimeUnit.DAYS.toMillis(3)),
    ONE_WEEK(R.string.expressive_update_snooze_one_week, TimeUnit.DAYS.toMillis(7)),
}

internal data class ExpressiveUpdateNotificationSnapshot(
    val lastNotifiedVersionCode: Long,
    val snoozedVersionCode: Long,
    val snoozeUntilMillis: Long,
)

internal fun shouldPostExpressiveUpdateNotification(
    currentVersionCode: Long,
    availableVersionCode: Long,
    snapshot: ExpressiveUpdateNotificationSnapshot,
    nowMillis: Long,
    allowSameVersion: Boolean = false,
): Boolean {
    if (availableVersionCode < currentVersionCode ||
        (availableVersionCode == currentVersionCode && !allowSameVersion)
    ) {
        return false
    }
    if (
        snapshot.snoozedVersionCode == availableVersionCode &&
        nowMillis < snapshot.snoozeUntilMillis
    ) {
        return false
    }
    if (
        snapshot.snoozedVersionCode == availableVersionCode &&
        nowMillis >= snapshot.snoozeUntilMillis
    ) {
        return true
    }
    return snapshot.lastNotifiedVersionCode != availableVersionCode
}

internal class ExpressiveUpdateNotificationStore(context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun snapshot(channel: ExpressiveUpdateChannel): ExpressiveUpdateNotificationSnapshot {
        val prefix = channel.wireName
        return ExpressiveUpdateNotificationSnapshot(
            lastNotifiedVersionCode = preferences.getLong("${prefix}_last_notified_version", 0L),
            snoozedVersionCode = preferences.getLong("${prefix}_snoozed_version", 0L),
            snoozeUntilMillis = preferences.getLong("${prefix}_snooze_until", 0L),
        )
    }

    fun recordNotified(channel: ExpressiveUpdateChannel, versionCode: Long) {
        val prefix = channel.wireName
        preferences.edit()
            .putLong("${prefix}_last_notified_version", versionCode)
            .remove("${prefix}_snoozed_version")
            .remove("${prefix}_snooze_until")
            .apply()
    }

    fun snooze(
        channel: ExpressiveUpdateChannel,
        versionCode: Long,
        option: ExpressiveUpdateSnoozeOption,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        val prefix = channel.wireName
        preferences.edit()
            .remove("${prefix}_last_notified_version")
            .putLong("${prefix}_snoozed_version", versionCode)
            .putLong("${prefix}_snooze_until", nowMillis + option.durationMillis)
            .apply()
    }

    fun lastImmediateCheckScheduledMillis(): Long = preferences.getLong(KEY_LAST_IMMEDIATE_CHECK_SCHEDULED_MILLIS, 0L)

    fun recordImmediateCheckScheduled(nowMillis: Long = System.currentTimeMillis()) {
        preferences.edit()
            .putLong(KEY_LAST_IMMEDIATE_CHECK_SCHEDULED_MILLIS, nowMillis)
            .apply()
    }

    fun clearImmediateCheckCooldown() {
        preferences.edit()
            .remove(KEY_LAST_IMMEDIATE_CHECK_SCHEDULED_MILLIS)
            .apply()
    }

    private companion object {
        const val PREFERENCES_NAME = "expressive_update_notifications"
        const val KEY_LAST_IMMEDIATE_CHECK_SCHEDULED_MILLIS = "last_immediate_check_scheduled_millis"
    }
}

internal fun shouldScheduleImmediateCheck(
    lastScheduledMillis: Long,
    nowMillis: Long,
    cooldownMillis: Long = ExpressiveUpdateScheduler.IMMEDIATE_CHECK_COOLDOWN_MILLIS,
): Boolean {
    if (lastScheduledMillis <= 0L) return true
    if (nowMillis < lastScheduledMillis) return true
    return (nowMillis - lastScheduledMillis) >= cooldownMillis
}

internal object ExpressiveUpdateNotifications {
    private const val CHANNEL_ID = "expressive_launcher_updates"
    private const val NOTIFICATION_ID = 0x455850

    fun canNotify(context: Context): Boolean {
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        val hasPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        return hasPermission &&
            manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL_ID)?.importance != android.app.NotificationManager.IMPORTANCE_NONE
    }

    fun post(
        context: Context,
        config: ExpressiveUpdateConfig,
        manifest: ExpressiveUpdateManifest,
    ): Boolean {
        if (!canNotify(context)) return false
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.expressive_update_notification_channel),
                android.app.NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.expressive_update_notification_channel_description)
            },
        )
        val promptIntent = PreferenceActivity.createIntent(context, About).apply {
            putExtra(EXTRA_OPEN_EXPRESSIVE_UPDATE_PROMPT, true)
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val promptPendingIntent = PendingIntent.getActivity(
            context,
            config.channel.ordinal,
            promptIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val channelName = context.getString(config.channel.displayNameResId)
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_new_releases)
            .setContentTitle(
                context.getString(
                    R.string.expressive_update_notification_title,
                    manifest.versionName,
                ),
            )
            .setContentText(
                context.getString(
                    R.string.expressive_update_notification_text,
                    channelName,
                ),
            )
            .setContentIntent(promptPendingIntent)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
        return true
    }

    fun cancel(context: Context) {
        context.getSystemService(android.app.NotificationManager::class.java)
            .cancel(NOTIFICATION_ID)
    }

    fun openSettings(context: Context) {
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        val intent = if (manager.getNotificationChannel(CHANNEL_ID) != null) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL_ID)
        } else {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        }
        context.startActivity(
            intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

internal val ExpressiveUpdateChannel.displayNameResId: Int
    get() = when (this) {
        ExpressiveUpdateChannel.QA -> R.string.expressive_update_channel_qa
        ExpressiveUpdateChannel.RELEASE -> R.string.expressive_update_channel_release
    }

internal object ExpressiveUpdateScheduler {
    internal const val PERIODIC_JOB_ID = 0x455851
    internal const val IMMEDIATE_JOB_ID = 0x455852
    internal const val SNOOZE_JOB_ID = 0x455853
    private val PERIOD_MILLIS = TimeUnit.HOURS.toMillis(6)
    private val FLEX_MILLIS = TimeUnit.HOURS.toMillis(1)
    internal val IMMEDIATE_CHECK_COOLDOWN_MILLIS = PERIOD_MILLIS

    fun ensureScheduled(
        context: Context,
        nowMillis: Long = System.currentTimeMillis(),
        forceImmediate: Boolean = false,
        config: ExpressiveUpdateConfig? = selectedExpressiveUpdateConfig(context),
        canNotify: Boolean = ExpressiveUpdateNotifications.canNotify(context),
        scheduleJob: ((JobScheduler, JobInfo) -> Int)? = null,
    ) {
        config ?: return
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (!canNotify) {
            scheduler.cancel(PERIODIC_JOB_ID)
            scheduler.cancel(IMMEDIATE_JOB_ID)
            scheduler.cancel(SNOOZE_JOB_ID)
            return
        }
        val enqueue: (JobInfo) -> Int = { jobInfo ->
            scheduleJob?.invoke(scheduler, jobInfo) ?: scheduler.schedule(jobInfo)
        }
        val component = ComponentName(context, ExpressiveUpdateJobService::class.java)
        if (scheduler.getPendingJob(PERIODIC_JOB_ID) == null) {
            enqueue(
                JobInfo.Builder(PERIODIC_JOB_ID, component)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .setPeriodic(PERIOD_MILLIS, FLEX_MILLIS)
                    .build(),
            )
        }
        val store = ExpressiveUpdateNotificationStore(context)
        val cooldownElapsed = forceImmediate || shouldScheduleImmediateCheck(
            lastScheduledMillis = store.lastImmediateCheckScheduledMillis(),
            nowMillis = nowMillis,
            cooldownMillis = IMMEDIATE_CHECK_COOLDOWN_MILLIS,
        )
        if (cooldownElapsed && scheduler.getPendingJob(IMMEDIATE_JOB_ID) == null) {
            val result = enqueue(
                JobInfo.Builder(IMMEDIATE_JOB_ID, component)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setMinimumLatency(0L)
                    .build(),
            )
            if (result == JobScheduler.RESULT_SUCCESS) {
                store.recordImmediateCheckScheduled(nowMillis)
            }
        }
    }

    fun scheduleAfterSnooze(context: Context, delayMillis: Long) {
        if (selectedExpressiveUpdateConfig(context) == null || !ExpressiveUpdateNotifications.canNotify(context)) return
        val scheduler = context.getSystemService(JobScheduler::class.java)
        scheduler.schedule(
            JobInfo.Builder(
                SNOOZE_JOB_ID,
                ComponentName(context, ExpressiveUpdateJobService::class.java),
            )
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setMinimumLatency(delayMillis)
                .setOverrideDeadline(delayMillis + FLEX_MILLIS)
                .build(),
        )
    }

    fun onChannelChanged(
        context: Context,
        nowMillis: Long = System.currentTimeMillis(),
        config: ExpressiveUpdateConfig? = selectedExpressiveUpdateConfig(context),
        canNotify: Boolean = ExpressiveUpdateNotifications.canNotify(context),
        scheduleJob: ((JobScheduler, JobInfo) -> Int)? = null,
    ) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        listOf(PERIODIC_JOB_ID, IMMEDIATE_JOB_ID, SNOOZE_JOB_ID).forEach(scheduler::cancel)
        ExpressiveUpdateNotificationStore(context).clearImmediateCheckCooldown()
        ensureScheduled(
            context = context,
            nowMillis = nowMillis,
            forceImmediate = true,
            config = config,
            canNotify = canNotify,
            scheduleJob = scheduleJob,
        )
    }
}

class ExpressiveUpdateJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val runningJobs = ConcurrentHashMap<Int, Job>()
    private val stoppedJobs = ConcurrentHashMap<Int, AtomicBoolean>()

    override fun onStartJob(params: JobParameters): Boolean {
        val selection = ExpressiveUpdateChannelPreferences(this)
        val config = selection.selectedConfig() ?: return false
        val selectionRevision = selection.selectionRevision()
        val installedChannel = installedExpressiveUpdateConfig()?.channel ?: return false
        if (!ExpressiveUpdateNotifications.canNotify(this)) return false
        val jobId = params.jobId
        val stopped = AtomicBoolean(false)
        stoppedJobs[jobId] = stopped
        runningJobs.remove(jobId)?.cancel()
        lateinit var job: Job
        job = scope.launch {
            var shouldRetry = false
            try {
                val store = ExpressiveUpdateNotificationStore(this@ExpressiveUpdateJobService)
                val decision = fetchExpressiveUpdateDecision(
                    api = gitHubApiRetrofit.create(),
                    config = config,
                    currentVersionCode = BuildConfig.VERSION_CODE.toLong(),
                    currentPackageName = BuildConfig.APPLICATION_ID,
                    installedChannel = installedChannel,
                )
                store.recordImmediateCheckScheduled(System.currentTimeMillis())
                when (decision) {
                    is ExpressiveUpdateDecision.Available -> {
                        val manifest = decision.manifest
                        if (
                            shouldPostExpressiveUpdateNotification(
                                currentVersionCode = BuildConfig.VERSION_CODE.toLong(),
                                availableVersionCode = manifest.versionCode,
                                snapshot = store.snapshot(config.channel),
                                nowMillis = System.currentTimeMillis(),
                                allowSameVersion = config.channel != installedChannel,
                            )
                        ) {
                            selection.withCurrentSelection(config, selectionRevision) {
                                if (ExpressiveUpdateNotifications.post(
                                        context = this@ExpressiveUpdateJobService,
                                        config = config,
                                        manifest = manifest,
                                    )
                                ) {
                                    store.recordNotified(config.channel, manifest.versionCode)
                                }
                            }
                        }
                    }

                    ExpressiveUpdateDecision.UpToDate -> Unit

                    is ExpressiveUpdateDecision.WaitingForChannel -> Unit

                    is ExpressiveUpdateDecision.Rejected -> Unit
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                shouldRetry = true
            } finally {
                runningJobs.remove(jobId, job)
                stoppedJobs.remove(jobId, stopped)
                if (!stopped.get()) {
                    jobFinished(params, shouldRetry)
                }
            }
        }
        runningJobs[jobId] = job
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val jobId = params.jobId
        stoppedJobs[jobId]?.set(true)
        runningJobs.remove(jobId)?.cancel()
        return true
    }

    override fun onNetworkChanged(params: JobParameters) = Unit

    override fun onDestroy() {
        stoppedJobs.values.forEach { it.set(true) }
        stoppedJobs.clear()
        runningJobs.values.forEach { it.cancel() }
        runningJobs.clear()
        scope.cancel()
        super.onDestroy()
    }
}
