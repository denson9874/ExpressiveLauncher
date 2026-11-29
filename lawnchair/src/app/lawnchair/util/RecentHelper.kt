package app.lawnchair.util

import android.app.ActivityManager
import android.app.ActivityTaskManager
import android.content.Context
import android.os.UserHandle
import android.util.Log
import app.lawnchair.LawnchairLauncher
import app.lawnchair.launcher
import com.android.launcher3.BuildConfig
import com.android.quickstep.views.RecentsView
import com.android.systemui.shared.recents.model.Task
import com.android.systemui.shared.system.ActivityManagerWrapper

object RecentHelper {
    private const val TAG = "RecentHelper"

    fun clearAllTaskStacks(context: Context) {
        try {
            val launcher = context.launcher
            val recentsView = launcher.getOverviewPanel<RecentsView<LawnchairLauncher, *>>()
            val maxTasks = maxOf(recentsView.getTaskViewCount(), 1)
            val currentUserId = UserHandle.myUserId()
            val rawTasks = ActivityTaskManager.getInstance()
                .getRecentTasks(maxTasks, ActivityManager.RECENT_IGNORE_UNAVAILABLE, currentUserId)
            for (recentTaskInfo in rawTasks) {
                val basePkg = recentTaskInfo.baseIntent.component?.packageName
                    ?.replace("unknown", "")
                val taskKey = Task.TaskKey(recentTaskInfo)
                val taskId = taskKey.id
                if (!basePkg.isNullOrEmpty()) {
                    val packageWithUser = "$basePkg#${taskKey.userId}"
                    val taskLockState = taskKey.baseIntent.component?.let {
                        TaskUtilLockState.getTaskLockState(
                            context,
                            it,
                            taskKey,
                        )
                    } == true
                    if (!isAppLocked(packageWithUser, context) &&
                        !basePkg.contains(BuildConfig.APPLICATION_ID) &&
                        !taskLockState
                    ) {
                        ActivityManagerWrapper.getInstance().removeTask(taskId)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "clearAllTaskStacks failed; falling back to removeAllRecentTasks", e)
            runCatching { ActivityManagerWrapper.getInstance().removeAllRecentTasks() }
                .onFailure { Log.w(TAG, "removeAllRecentTasks fallback failed", it) }
        }
    }

    fun isAppLocked(packageName: String, context: Context): Boolean {
        val pref = context.getSharedPreferences(
            LawnchairLockedStateController.TASK_LOCK_STATE,
            Context.MODE_PRIVATE,
        )

        val lockedApps = pref.getStringSet(
            LawnchairLockedStateController.TASK_LOCK_LIST_KEY_WITH_USERID,
            emptySet(),
        )

        return lockedApps?.any { it.contains(packageName) } ?: false
    }
}
