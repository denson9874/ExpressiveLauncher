package com.android.quickstep

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.graphics.Color
import android.util.SparseBooleanArray
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import androidx.test.core.app.ApplicationProvider
import com.android.launcher3.R
import com.android.quickstep.recents.ui.mapper.TaskUiStateMapper
import com.android.quickstep.recents.ui.viewmodel.TaskData
import com.android.quickstep.task.thumbnail.TaskThumbnailUiState.BackgroundOnly
import com.android.quickstep.task.thumbnail.TaskThumbnailView
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RecentsLockedAppPadlockTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun mapper_setsIsLockedOnlyForLockedTasks() {
        val lockedData = TaskData.Data(
            taskId = 1,
            packageName = "com.example.locked",
            title = "Locked",
            titleDescription = "Locked",
            icon = null,
            thumbnailData = null,
            backgroundColor = Color.BLUE,
            isLocked = true,
            isLiveTile = false,
            remainingAppTimerDuration = null,
        )
        val unlockedMissingThumbnailData = lockedData.copy(
            taskId = 2,
            packageName = "com.example.unlocked",
            isLocked = false,
        )

        assertThat(TaskUiStateMapper.toTaskThumbnailUiState(lockedData))
            .isEqualTo(BackgroundOnly(Color.BLUE, isLocked = true))
        assertThat(TaskUiStateMapper.toTaskThumbnailUiState(unlockedMissingThumbnailData))
            .isEqualTo(BackgroundOnly(Color.BLUE, isLocked = false))
    }

    @Test
    fun taskThumbnailView_showsAndTintsPadlockForLockedTasksAndResetsOnRecycle() {
        val thumbnailView = LayoutInflater.from(context)
            .inflate(R.layout.task_thumbnail, null, false) as TaskThumbnailView
        val lockIcon = thumbnailView.findViewById<ImageView>(R.id.task_thumbnail_lock_icon)

        thumbnailView.setState(BackgroundOnly(Color.WHITE, isLocked = true), taskId = 10)
        assertThat(lockIcon.visibility).isEqualTo(View.VISIBLE)
        assertThat(lockIcon.imageTintList?.defaultColor)
            .isEqualTo(TaskThumbnailView.computeLockIconTint(Color.WHITE))

        thumbnailView.setState(BackgroundOnly(Color.BLACK, isLocked = true), taskId = 11)
        assertThat(lockIcon.visibility).isEqualTo(View.VISIBLE)
        assertThat(lockIcon.imageTintList?.defaultColor)
            .isEqualTo(TaskThumbnailView.computeLockIconTint(Color.BLACK))

        thumbnailView.setState(BackgroundOnly(Color.WHITE, isLocked = false), taskId = 12)
        assertThat(lockIcon.visibility).isEqualTo(View.INVISIBLE)
        assertThat(lockIcon.imageTintList).isNull()

        thumbnailView.setState(BackgroundOnly(Color.WHITE, isLocked = true), taskId = 13)
        assertThat(lockIcon.visibility).isEqualTo(View.VISIBLE)
        thumbnailView.onRecycle()
        assertThat(lockIcon.visibility).isEqualTo(View.INVISIBLE)
        assertThat(lockIcon.imageTintList).isNull()
    }

    @Test
    fun taskThumbnailView_inverseScalesLockIconSafelyWithoutZeroDivision() {
        val thumbnailView = LayoutInflater.from(context)
            .inflate(R.layout.task_thumbnail, null, false) as TaskThumbnailView
        val lockIcon = thumbnailView.findViewById<ImageView>(R.id.task_thumbnail_lock_icon)

        thumbnailView.parentScaleXUpdated(2.0f)
        thumbnailView.parentScaleYUpdated(2.0f)
        assertThat(lockIcon.scaleX).isEqualTo(0.5f)
        assertThat(lockIcon.scaleY).isEqualTo(0.5f)

        thumbnailView.parentScaleXUpdated(0.0f)
        thumbnailView.parentScaleYUpdated(0.0f)
        assertThat(lockIcon.scaleX).isEqualTo(0.5f)
        assertThat(lockIcon.scaleY).isEqualTo(0.5f)
    }

    @Test
    fun recentTasksList_handlesMissingAppLockFieldGracefullyAndHonorsLockedUsers() {
        assertThat(RecentTasksList.isTaskAppLockEnabled(null)).isFalse()

        val recentTaskInfo = ActivityManager.RecentTaskInfo()
        assertThat(RecentTasksList.isTaskAppLockEnabled(recentTaskInfo)).isFalse()

        val lockedUsers = SparseBooleanArray().apply {
            put(10, true)
            put(0, false)
        }
        assertThat(RecentTasksList.isTaskLocked(recentTaskInfo, 0, lockedUsers)).isFalse()
        assertThat(RecentTasksList.isTaskLocked(recentTaskInfo, 10, lockedUsers)).isTrue()
        assertThat(RecentTasksList.isTaskLocked(null, 10, lockedUsers)).isTrue()
        assertThat(RecentTasksList.isTaskLocked(recentTaskInfo, 0, null)).isFalse()
    }
}
