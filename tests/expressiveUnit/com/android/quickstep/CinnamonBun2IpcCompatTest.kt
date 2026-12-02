package com.android.quickstep

import android.app.ActivityManager
import android.app.Application
import android.app.KeyguardManager
import android.app.TaskInfo
import android.content.ComponentName
import android.content.Intent
import android.graphics.Rect
import android.os.BadParcelableException
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.util.SparseArray
import android.view.Display.DEFAULT_DISPLAY
import android.view.Display.INVALID_DISPLAY
import android.window.IWindowContainerToken
import android.window.WindowContainerToken
import android.window.WindowContainerTransaction
import app.lawnchair.LawnchairApp
import app.lawnchair.compat.CinnamonBunCompat
import com.android.launcher3.statehandlers.DesktopVisibilityController
import com.android.launcher3.util.DaggerSingletonTracker
import com.android.launcher3.util.Executors
import com.android.quickstep.util.SplitSelectStateController
import com.android.systemui.shared.system.QuickStepContract
import com.android.wm.shell.desktopmode.IDesktopTaskListener
import com.android.wm.shell.recents.IRecentTasksListener
import com.android.wm.shell.shared.ExtraTaskInfo
import com.android.wm.shell.shared.GroupedTaskInfo
import com.android.wm.shell.shared.GroupedTaskInfo.TYPE_DESK
import com.android.wm.shell.shared.GroupedTaskInfo.TYPE_FULLSCREEN
import com.android.wm.shell.shared.GroupedTaskInfo.TYPE_MIXED
import com.android.wm.shell.shared.GroupedTaskInfo.TYPE_SPLIT
import com.android.wm.shell.shared.IHomeTransitionListener
import com.android.wm.shell.shared.TaskIdToExtraInfo
import com.android.wm.shell.shared.desktopmode.DesktopModeTransitionSource
import com.android.wm.shell.shared.split.SplitBounds
import com.android.wm.shell.shared.split.SplitScreenConstants.SNAP_TO_2_50_50
import com.android.wm.shell.splitscreen.ISplitSelectListener
import com.google.common.truth.Truth.assertThat
import kotlinx.parcelize.parcelableCreator
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = Application::class)
class CinnamonBun2IpcCompatTest {

    @After
    fun tearDown() {
        GroupedTaskInfo.setTaskExtrasWireFormatPredicateForTesting(null)
        CinnamonBunCompat.setAtLeastCinnamonBun2ForTesting(null)
    }

    @Test
    fun taskIdToExtraInfo_parcelizeWireFormatMatchesAospSparseArrayCodegen() {
        val sparseArray = SparseArray<ExtraTaskInfo>().apply {
            put(10, ExtraTaskInfo(1_000L, 12.5f))
            put(25, ExtraTaskInfo(9_999_999_999L, 0.0f))
            put(42, ExtraTaskInfo(Long.MAX_VALUE, 36.25f))
        }
        val original = TaskIdToExtraInfo(sparseArray)

        // Verify writeToParcel produces exact Kotlin @Parcelize IrSparseArrayParcelSerializer +
        // IrEfficientParcelableParcelSerializer wire bytes: non-null marker (from writeTypedObject),
        // size, then (key, lastFocusedTime, cornerRadius) per entry with NO per-element present int.
        val parcel = Parcel.obtain()
        try {
            parcel.writeTypedObject(original, 0)
            parcel.setDataPosition(0)

            assertThat(parcel.readInt()).isEqualTo(1)
            assertThat(parcel.readInt()).isEqualTo(3)

            assertThat(parcel.readInt()).isEqualTo(10)
            assertThat(parcel.readLong()).isEqualTo(1_000L)
            assertThat(parcel.readFloat()).isEqualTo(12.5f)

            assertThat(parcel.readInt()).isEqualTo(25)
            assertThat(parcel.readLong()).isEqualTo(9_999_999_999L)
            assertThat(parcel.readFloat()).isEqualTo(0.0f)

            assertThat(parcel.readInt()).isEqualTo(42)
            assertThat(parcel.readLong()).isEqualTo(Long.MAX_VALUE)
            assertThat(parcel.readFloat()).isEqualTo(36.25f)

            assertThat(parcel.dataAvail()).isEqualTo(0)
        } finally {
            parcel.recycle()
        }

        // Verify hand-crafted raw wire bytes deserialize back via TaskIdToExtraInfo.CREATOR.
        val rawParcel = Parcel.obtain()
        try {
            rawParcel.writeInt(1) // readTypedObject non-null marker
            rawParcel.writeInt(2) // SparseArray size
            rawParcel.writeInt(7)
            rawParcel.writeLong(123_456L)
            rawParcel.writeFloat(24.0f)
            rawParcel.writeInt(99)
            rawParcel.writeLong(789_012L)
            rawParcel.writeFloat(8.5f)
            rawParcel.setDataPosition(0)

            val parsed = rawParcel.readTypedObject(parcelableCreator<TaskIdToExtraInfo>())
            assertThat(rawParcel.dataAvail()).isEqualTo(0)
            assertThat(parsed).isNotNull()
            assertThat(parsed!!.getTaskIds()).containsExactly(7, 99)
            assertThat(parsed.info.get(7)).isEqualTo(ExtraTaskInfo(123_456L, 24.0f))
            assertThat(parsed.info.get(99)).isEqualTo(ExtraTaskInfo(789_012L, 8.5f))
            val expectedCopy = TaskIdToExtraInfo(
                SparseArray<ExtraTaskInfo>().apply {
                    put(7, ExtraTaskInfo(123_456L, 24.0f))
                    put(99, ExtraTaskInfo(789_012L, 8.5f))
                },
            )
            assertThat(parsed).isEqualTo(expectedCopy)
            assertThat(parsed.hashCode()).isEqualTo(expectedCopy.hashCode())
        } finally {
            rawParcel.recycle()
        }

        // Verify empty SparseArray and null TaskIdToExtraInfo markers.
        val edgeParcel = Parcel.obtain()
        try {
            edgeParcel.writeTypedObject(TaskIdToExtraInfo(SparseArray()), 0)
            edgeParcel.writeTypedObject<TaskIdToExtraInfo>(null, 0)
            edgeParcel.setDataPosition(0)

            val emptyParsed = edgeParcel.readTypedObject(parcelableCreator<TaskIdToExtraInfo>())
            val nullParsed = edgeParcel.readTypedObject(parcelableCreator<TaskIdToExtraInfo>())
            assertThat(edgeParcel.dataAvail()).isEqualTo(0)
            assertThat(emptyParsed).isNotNull()
            assertThat(emptyParsed!!.info.size()).isEqualTo(0)
            assertThat(nullParsed).isNull()
        } finally {
            edgeParcel.recycle()
        }
    }

    @Test
    fun groupedTaskInfo_cp2aWireFormat_roundTripsMultiElementArrayListAndMixedWithoutTaskExtras() {
        GroupedTaskInfo.setTaskExtrasWireFormatPredicateForTesting { false }
        assertThat(GroupedTaskInfo.hasTaskExtrasWireFormat()).isFalse()

        val items = buildFourDiverseGroups(withExtras = false)

        // 1. Round-trip via writeTypedArray / createTypedArray (4 elements including TYPE_MIXED).
        val arrayParcel = Parcel.obtain()
        try {
            arrayParcel.writeTypedArray(items, 0)
            arrayParcel.setDataPosition(0)

            val parsed = arrayParcel.createTypedArray(GroupedTaskInfo.CREATOR)
            assertThat(arrayParcel.dataAvail()).isEqualTo(0)
            assertThat(parsed).isNotNull()
            assertThat(parsed!!).hasLength(4)
            assertFourDiverseGroupsMatch(parsed, expectExtras = false)
        } finally {
            arrayParcel.recycle()
        }

        // 2. Round-trip via writeTypedList / createTypedArrayList.
        val listParcel = Parcel.obtain()
        try {
            listParcel.writeTypedList(items.toList())
            listParcel.setDataPosition(0)

            val parsed = listParcel.createTypedArrayList(GroupedTaskInfo.CREATOR)
            assertThat(listParcel.dataAvail()).isEqualTo(0)
            assertThat(parsed).isNotNull()
            assertThat(parsed!!).hasSize(4)
            assertFourDiverseGroupsMatch(parsed.toTypedArray(), expectExtras = false)
        } finally {
            listParcel.recycle()
        }

        // 3. Hand-crafted raw CP2A (37.0) wire parcel with NO trailing mTaskExtras across 3+ elements.
        val rawCp2aParcel = Parcel.obtain()
        try {
            rawCp2aParcel.writeInt(4) // array length
            rawCp2aParcel.writeInt(1) // element 0 non-null
            writeRawGroupedTask(
                parcel = rawCp2aParcel,
                deskId = -1,
                deskDisplayId = INVALID_DISPLAY,
                tasks = listOf(createTaskInfo(101)),
                groupedTasks = null,
                splitBounds = null,
                type = TYPE_FULLSCREEN,
                minimizedTaskIds = null,
                writeR2Extras = false,
                rawExtrasMode = RawExtrasMode.EMPTY,
            )
            rawCp2aParcel.writeInt(1) // element 1 non-null
            writeRawGroupedTask(
                parcel = rawCp2aParcel,
                deskId = -1,
                deskDisplayId = INVALID_DISPLAY,
                tasks = listOf(createTaskInfo(102), createTaskInfo(103)),
                groupedTasks = null,
                splitBounds = SplitBounds(Rect(0, 0, 500, 1000), Rect(500, 0, 1000, 1000), 102, 103, SNAP_TO_2_50_50),
                type = TYPE_SPLIT,
                minimizedTaskIds = null,
                writeR2Extras = false,
                rawExtrasMode = RawExtrasMode.EMPTY,
            )
            rawCp2aParcel.writeInt(1) // element 2 non-null
            writeRawGroupedTask(
                parcel = rawCp2aParcel,
                deskId = 7,
                deskDisplayId = DEFAULT_DISPLAY,
                tasks = listOf(createTaskInfo(104), createTaskInfo(105), createTaskInfo(106)),
                groupedTasks = null,
                splitBounds = null,
                type = TYPE_DESK,
                minimizedTaskIds = intArrayOf(105),
                writeR2Extras = false,
                rawExtrasMode = RawExtrasMode.EMPTY,
            )
            rawCp2aParcel.writeInt(1) // element 3 non-null (TYPE_MIXED)
            writeRawMixedGroup(
                parcel = rawCp2aParcel,
                writeR2Extras = false,
                outerExtrasMode = RawExtrasMode.EMPTY,
            )
            rawCp2aParcel.setDataPosition(0)

            val parsed = rawCp2aParcel.createTypedArray(GroupedTaskInfo.CREATOR)
            assertThat(rawCp2aParcel.dataAvail()).isEqualTo(0)
            assertThat(parsed).isNotNull()
            assertThat(parsed!!).hasLength(4)
            assertFourDiverseGroupsMatch(parsed, expectExtras = false)
        } finally {
            rawCp2aParcel.recycle()
        }
    }

    @Test
    fun groupedTaskInfo_cp4aWireFormat_roundTripsMultiElementArrayListMixedNonEmptyAndNullExtras() {
        GroupedTaskInfo.setTaskExtrasWireFormatPredicateForTesting { true }
        assertThat(GroupedTaskInfo.hasTaskExtrasWireFormat()).isTrue()

        val items = buildFourDiverseGroups(withExtras = true)

        // 1. Round-trip via writeTypedArray / createTypedArray.
        val arrayParcel = Parcel.obtain()
        try {
            arrayParcel.writeTypedArray(items, 0)
            arrayParcel.setDataPosition(0)

            val parsed = arrayParcel.createTypedArray(GroupedTaskInfo.CREATOR)
            assertThat(arrayParcel.dataAvail()).isEqualTo(0)
            assertThat(parsed).isNotNull()
            assertThat(parsed!!).hasLength(4)
            assertFourDiverseGroupsMatch(parsed, expectExtras = true)
        } finally {
            arrayParcel.recycle()
        }

        // 2. Round-trip via writeTypedList / createTypedArrayList.
        val listParcel = Parcel.obtain()
        try {
            listParcel.writeTypedList(items.toList())
            listParcel.setDataPosition(0)

            val parsed = listParcel.createTypedArrayList(GroupedTaskInfo.CREATOR)
            assertThat(listParcel.dataAvail()).isEqualTo(0)
            assertThat(parsed).isNotNull()
            assertThat(parsed!!).hasSize(4)
            assertFourDiverseGroupsMatch(parsed.toTypedArray(), expectExtras = true)
        } finally {
            listParcel.recycle()
        }

        // 3. Hand-crafted raw CP4A (37.2) wire parcel with non-empty SparseArray<ExtraTaskInfo>,
        // empty TaskIdToExtraInfo, explicit null mTaskExtras, and TYPE_MIXED with nested extras.
        val rawCp4aParcel = Parcel.obtain()
        try {
            rawCp4aParcel.writeInt(4) // array length
            rawCp4aParcel.writeInt(1) // element 0: fullscreen with non-empty extras
            writeRawGroupedTask(
                parcel = rawCp4aParcel,
                deskId = -1,
                deskDisplayId = INVALID_DISPLAY,
                tasks = listOf(createTaskInfo(101)),
                groupedTasks = null,
                splitBounds = null,
                type = TYPE_FULLSCREEN,
                minimizedTaskIds = null,
                writeR2Extras = true,
                rawExtrasMode = RawExtrasMode.ENTRIES(listOf(101 to ExtraTaskInfo(1_100L, 16.0f))),
            )
            rawCp4aParcel.writeInt(1) // element 1: split with explicit NULL mTaskExtras
            writeRawGroupedTask(
                parcel = rawCp4aParcel,
                deskId = -1,
                deskDisplayId = INVALID_DISPLAY,
                tasks = listOf(createTaskInfo(102), createTaskInfo(103)),
                groupedTasks = null,
                splitBounds = SplitBounds(Rect(0, 0, 500, 1000), Rect(500, 0, 1000, 1000), 102, 103, SNAP_TO_2_50_50),
                type = TYPE_SPLIT,
                minimizedTaskIds = null,
                writeR2Extras = true,
                rawExtrasMode = RawExtrasMode.NULL,
            )
            rawCp4aParcel.writeInt(1) // element 2: desk with empty TaskIdToExtraInfo
            writeRawGroupedTask(
                parcel = rawCp4aParcel,
                deskId = 7,
                deskDisplayId = DEFAULT_DISPLAY,
                tasks = listOf(createTaskInfo(104), createTaskInfo(105), createTaskInfo(106)),
                groupedTasks = null,
                splitBounds = null,
                type = TYPE_DESK,
                minimizedTaskIds = intArrayOf(105),
                writeR2Extras = true,
                rawExtrasMode = RawExtrasMode.EMPTY,
            )
            rawCp4aParcel.writeInt(1) // element 3: TYPE_MIXED with nested extras and NULL outer extras
            writeRawMixedGroup(
                parcel = rawCp4aParcel,
                writeR2Extras = true,
                outerExtrasMode = RawExtrasMode.NULL,
            )
            rawCp4aParcel.setDataPosition(0)

            val parsed = rawCp4aParcel.createTypedArray(GroupedTaskInfo.CREATOR)
            assertThat(rawCp4aParcel.dataAvail()).isEqualTo(0)
            assertThat(parsed).isNotNull()
            assertThat(parsed!!).hasLength(4)

            assertThat(parsed[0].getExtraInfoById(101)).isEqualTo(ExtraTaskInfo(1_100L, 16.0f))

            // Null mTaskExtras must not crash accessors, toString(), equals/hashCode, or re-parceling.
            assertThat(parsed[1].taskExtras).isNull()
            assertThat(parsed[1].getExtraInfoById(102)).isNull()
            assertThat(parsed[1].toString()).contains("Task Extras=null")
            assertThat(parsed[1].hashCode()).isEqualTo(parsed[1].hashCode())
            val reParcel = Parcel.obtain()
            try {
                parsed[1].writeToParcel(reParcel, 0)
                reParcel.setDataPosition(0)
                val roundTrippedNull = GroupedTaskInfo.CREATOR.createFromParcel(reParcel)
                assertThat(reParcel.dataAvail()).isEqualTo(0)
                assertThat(roundTrippedNull.taskExtras).isNull()
                assertThat(roundTrippedNull.isBaseType(TYPE_SPLIT)).isTrue()
                assertThat(roundTrippedNull.taskInfo1?.taskId).isEqualTo(102)
                assertThat(roundTrippedNull.taskInfo2?.taskId).isEqualTo(103)
                assertThat(roundTrippedNull.splitBounds).isEqualTo(parsed[1].splitBounds)
            } finally {
                reParcel.recycle()
            }

            assertThat(parsed[2].taskExtras).isNotNull()
            assertThat(parsed[2].taskExtras!!.info.size()).isEqualTo(0)
            assertThat(parsed[2].getExtraInfoById(104)).isNull()

            // TYPE_MIXED outer null extras still delegates to inner children with non-empty extras.
            assertThat(parsed[3].taskExtras).isNull()
            assertThat(parsed[3].getExtraInfoById(201)).isEqualTo(ExtraTaskInfo(2_100L, 20.0f))
            assertThat(parsed[3].getExtraInfoById(204)).isEqualTo(ExtraTaskInfo(2_400L, 24.0f))
            assertThat(parsed[3].getExtraInfoById(205)).isEqualTo(ExtraTaskInfo(2_500L, 25.0f))
            assertThat(parsed[3].getExtraInfoById(999)).isNull()
        } finally {
            rawCp4aParcel.recycle()
        }
    }

    @Test
    fun groupedTaskInfo_rejectsUnknownTaskIdInTaskExtras() {
        val extras = SparseArray<ExtraTaskInfo>().apply {
            put(999, ExtraTaskInfo(500L, 10f))
        }
        assertThrows(IllegalArgumentException::class.java) {
            GroupedTaskInfo.forFullscreenTasks(createTaskInfo(1), extras)
        }
    }

    @Test
    fun recentTasksListener_cp2aWireFormat_dispatchesTransactions1Through7AndRejects8() {
        GroupedTaskInfo.setTaskExtrasWireFormatPredicateForTesting { false }
        val stub = RecordingRecentTasksListenerStub { false }

        // INTERFACE_TRANSACTION
        val ifaceData = Parcel.obtain()
        val ifaceReply = Parcel.obtain()
        try {
            assertThat(
                stub.onTransact(IBinder.INTERFACE_TRANSACTION, ifaceData, ifaceReply, 0),
            ).isTrue()
            ifaceReply.setDataPosition(0)
            assertThat(ifaceReply.readString()).isEqualTo(IRecentTasksListener.DESCRIPTOR)
        } finally {
            ifaceData.recycle()
            ifaceReply.recycle()
        }

        // tx 1: onRecentTasksChanged() with NO args
        transactOneWay(stub, IBinder.FIRST_CALL_TRANSACTION + 0) {}
        assertThat(stub.recentTasksChangedCount).isEqualTo(1)

        // tx 2: onRunningTaskAppeared
        transactOneWay(stub, IBinder.FIRST_CALL_TRANSACTION + 1) {
            writeTypedObject(createRunningTaskInfo(11), 0)
        }
        assertThat(stub.appearedTaskIds).containsExactly(11)

        // tx 3: onRunningTaskVanished
        transactOneWay(stub, IBinder.FIRST_CALL_TRANSACTION + 2) {
            writeTypedObject(createRunningTaskInfo(12), 0)
        }
        assertThat(stub.vanishedTaskIds).containsExactly(12)

        // tx 4: onRunningTaskChanged
        transactOneWay(stub, IBinder.FIRST_CALL_TRANSACTION + 3) {
            writeTypedObject(createRunningTaskInfo(13), 0)
        }
        assertThat(stub.changedTaskIds).containsExactly(13)

        // tx 5: onTaskMovedToFront(GroupedTaskInfo)
        transactOneWay(stub, IBinder.FIRST_CALL_TRANSACTION + 4) {
            writeTypedObject(GroupedTaskInfo.forFullscreenTasks(createTaskInfo(14)), 0)
        }
        assertThat(stub.movedToFrontTaskIds).containsExactly(14)

        // tx 6: onTaskInfoChanged(RunningTaskInfo) on 37.0 (unshifted)
        transactOneWay(stub, IBinder.FIRST_CALL_TRANSACTION + 5) {
            writeTypedObject(createRunningTaskInfo(15), 0)
        }
        assertThat(stub.taskInfoChangedIds).containsExactly(15)
        assertThat(stub.minimizedTaskIds).isEmpty()

        // tx 7: onVisibleTasksChanged(GroupedTaskInfo[]) on 37.0 (unshifted)
        val cp2aGroups = buildFourDiverseGroups(withExtras = false)
        transactOneWay(stub, IBinder.FIRST_CALL_TRANSACTION + 6) {
            writeTypedArray(cp2aGroups, 0)
        }
        assertThat(stub.lastVisibleTasks).isNotNull()
        assertThat(stub.lastVisibleTasks!!).hasLength(4)
        assertFourDiverseGroupsMatch(stub.lastVisibleTasks!!, expectExtras = false)

        // tx 8: unknown on 37.0 -> false
        val unknownData = Parcel.obtain()
        try {
            unknownData.writeInterfaceToken(IRecentTasksListener.DESCRIPTOR)
            unknownData.setDataPosition(0)
            assertThat(
                stub.onTransact(
                    IBinder.FIRST_CALL_TRANSACTION + 7,
                    unknownData,
                    null,
                    IBinder.FLAG_ONEWAY,
                ),
            ).isFalse()
        } finally {
            unknownData.recycle()
        }
    }

    @Test
    fun recentTasksListener_cp4aWireFormat_dispatchesTransactions1Through8WithShiftedIds() {
        GroupedTaskInfo.setTaskExtrasWireFormatPredicateForTesting { true }
        val stub = RecordingRecentTasksListenerStub { true }

        // INTERFACE_TRANSACTION still works via super.onTransact
        val ifaceData = Parcel.obtain()
        val ifaceReply = Parcel.obtain()
        try {
            assertThat(
                stub.onTransact(IBinder.INTERFACE_TRANSACTION, ifaceData, ifaceReply, 0),
            ).isTrue()
            ifaceReply.setDataPosition(0)
            assertThat(ifaceReply.readString()).isEqualTo(IRecentTasksListener.DESCRIPTOR)
        } finally {
            ifaceData.recycle()
            ifaceReply.recycle()
        }

        // tx 1: onRecentTasksChanged(int updatedFlags)
        val updatedFlags = (1 shl 0) or (1 shl 2) // FLAG_TASK_ORDER | FLAG_ROUNDED_CORNERS
        transactOneWay(stub, RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_RECENT_TASKS_CHANGED) {
            writeInt(updatedFlags)
        }
        assertThat(stub.recentTasksChangedFlags).containsExactly(updatedFlags)
        assertThat(stub.recentTasksChangedCount).isEqualTo(1)

        // tx 2: onRunningTaskAppeared
        transactOneWay(stub, RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_RUNNING_TASK_APPEARED) {
            writeTypedObject(createRunningTaskInfo(21), 0)
        }
        assertThat(stub.appearedTaskIds).containsExactly(21)

        // tx 3: onRunningTaskVanished
        transactOneWay(stub, RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_RUNNING_TASK_VANISHED) {
            writeTypedObject(createRunningTaskInfo(22), 0)
        }
        assertThat(stub.vanishedTaskIds).containsExactly(22)

        // tx 4: onRunningTaskChanged
        transactOneWay(stub, RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_RUNNING_TASK_CHANGED) {
            writeTypedObject(createRunningTaskInfo(23), 0)
        }
        assertThat(stub.changedTaskIds).containsExactly(23)

        // tx 5: onTaskMovedToFront(GroupedTaskInfo with mTaskExtras)
        val frontExtras = SparseArray<ExtraTaskInfo>().apply {
            put(24, ExtraTaskInfo(4_200L, 18.0f))
        }
        transactOneWay(stub, RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_TASK_MOVED_TO_FRONT) {
            writeTypedObject(GroupedTaskInfo.forFullscreenTasks(createTaskInfo(24), frontExtras), 0)
        }
        assertThat(stub.movedToFrontTaskIds).containsExactly(24)
        assertThat(stub.lastMovedToFrontGroup?.getExtraInfoById(24))
            .isEqualTo(ExtraTaskInfo(4_200L, 18.0f))

        // tx 6: NEW onTaskMinimized(RunningTaskInfo) — must NOT route to onTaskInfoChanged
        transactOneWay(stub, RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_TASK_MINIMIZED_R2) {
            writeTypedObject(createRunningTaskInfo(25), 0)
        }
        // Also accept null RunningTaskInfo cleanly.
        transactOneWay(stub, RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_TASK_MINIMIZED_R2) {
            writeTypedObject<ActivityManager.RunningTaskInfo>(null, 0)
        }
        assertThat(stub.minimizedTaskIds).containsExactly(25, -1).inOrder()
        assertThat(stub.taskInfoChangedIds).isEmpty()

        // tx 7: SHIFTED onTaskInfoChanged(RunningTaskInfo) (was 6 -> 7)
        transactOneWay(stub, RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_TASK_INFO_CHANGED_R2) {
            writeTypedObject(createRunningTaskInfo(26), 0)
        }
        assertThat(stub.taskInfoChangedIds).containsExactly(26)
        assertThat(stub.lastVisibleTasks).isNull()

        // tx 8: SHIFTED onVisibleTasksChanged(GroupedTaskInfo[]) (was 7 -> 8) with 4 groups + extras
        val cp4aGroups = buildFourDiverseGroups(withExtras = true)
        transactOneWay(stub, RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_VISIBLE_TASKS_CHANGED_R2) {
            writeTypedArray(cp4aGroups, 0)
        }
        assertThat(stub.lastVisibleTasks).isNotNull()
        assertThat(stub.lastVisibleTasks!!).hasLength(4)
        assertFourDiverseGroupsMatch(stub.lastVisibleTasks!!, expectExtras = true)

        // tx 9: unknown -> false
        val unknownData = Parcel.obtain()
        try {
            unknownData.writeInterfaceToken(IRecentTasksListener.DESCRIPTOR)
            unknownData.setDataPosition(0)
            assertThat(
                stub.onTransact(
                    IBinder.FIRST_CALL_TRANSACTION + 8,
                    unknownData,
                    null,
                    IBinder.FLAG_ONEWAY,
                ),
            ).isFalse()
        } finally {
            unknownData.recycle()
        }
    }

    @Test
    fun recentTasksListener_cp4aWireFormat_enforcesInterfaceAndNoTrailingData() {
        GroupedTaskInfo.setTaskExtrasWireFormatPredicateForTesting { true }
        val stub = RecordingRecentTasksListenerStub { true }
        val r2Codes = listOf(
            RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_RECENT_TASKS_CHANGED,
            RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_TASK_MINIMIZED_R2,
            RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_TASK_INFO_CHANGED_R2,
            RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_VISIBLE_TASKS_CHANGED_R2,
        )

        for (code in r2Codes) {
            val badToken = Parcel.obtain()
            try {
                badToken.writeInterfaceToken("com.example.WrongInterface")
                badToken.setDataPosition(0)
                assertThrows(SecurityException::class.java) {
                    stub.onTransact(code, badToken, null, IBinder.FLAG_ONEWAY)
                }
            } finally {
                badToken.recycle()
            }
        }

        // Trailing unread data must throw BadParcelableException on each handled r2 transaction.
        assertThrows(BadParcelableException::class.java) {
            transactOneWay(stub, RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_RECENT_TASKS_CHANGED) {
                writeInt(1)
                writeInt(999) // unexpected trailing int
            }
        }
        assertThrows(BadParcelableException::class.java) {
            transactOneWay(stub, RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_TASK_MINIMIZED_R2) {
                writeTypedObject<ActivityManager.RunningTaskInfo>(null, 0)
                writeInt(999)
            }
        }
        assertThrows(BadParcelableException::class.java) {
            transactOneWay(stub, RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_TASK_INFO_CHANGED_R2) {
                writeTypedObject<ActivityManager.RunningTaskInfo>(null, 0)
                writeInt(999)
            }
        }
        assertThrows(BadParcelableException::class.java) {
            transactOneWay(stub, RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_VISIBLE_TASKS_CHANGED_R2) {
                writeTypedArray<GroupedTaskInfo>(emptyArray(), 0)
                writeInt(999)
            }
        }
    }

    @Test
    fun quickStepContract_r2FlagsAndBiometricPromptAssistantDisableMask() {
        assertThat(QuickStepContract.SYSUI_STATE_NAVIGATION_BAR_DISABLED).isEqualTo(1L shl 37)
        assertThat(QuickStepContract.SYSUI_STATE_DUAL_SHADE_ENABLED).isEqualTo(1L shl 38)
        assertThat(QuickStepContract.SYSUI_STATE_DIALOG_STASH_TASKBAR).isEqualTo(1L shl 39)
        assertThat(QuickStepContract.SYSUI_STATE_HOME_SCREEN_PEEKING).isEqualTo(1L shl 40)
        assertThat(QuickStepContract.SYSUI_STATE_QUICK_ACTIONS_SHOWING).isEqualTo(1L shl 41)
        assertThat(QuickStepContract.SYSUI_STATE_BIOMETRIC_PROMPT_SHOWING).isEqualTo(1L shl 42)

        val allNewFlags = QuickStepContract.SYSUI_STATE_NAVIGATION_BAR_DISABLED or
            QuickStepContract.SYSUI_STATE_DUAL_SHADE_ENABLED or
            QuickStepContract.SYSUI_STATE_DIALOG_STASH_TASKBAR or
            QuickStepContract.SYSUI_STATE_HOME_SCREEN_PEEKING or
            QuickStepContract.SYSUI_STATE_QUICK_ACTIONS_SHOWING or
            QuickStepContract.SYSUI_STATE_BIOMETRIC_PROMPT_SHOWING
        val formatted = QuickStepContract.getSystemUiStateString(allNewFlags)
        assertThat(formatted).contains("hasNavigationBar=false")
        assertThat(formatted).contains("dual_shade_enabled")
        assertThat(formatted).contains("dialog_stash_taskbar")
        assertThat(formatted).contains("home_screen_peeking")
        assertThat(formatted).contains("quick_actions_showing")
        assertThat(formatted).contains("biometric_prompt_showing")

        assertThat(
            QuickStepContract.isAssistantGestureDisabled(
                QuickStepContract.SYSUI_STATE_BIOMETRIC_PROMPT_SHOWING,
            ),
        ).isTrue()
        assertThat(
            QuickStepContract.isAssistantGestureDisabled(
                QuickStepContract.SYSUI_STATE_BIOMETRIC_PROMPT_SHOWING or
                    QuickStepContract.SYSUI_STATE_ALLOW_GESTURE_IGNORING_BAR_VISIBILITY,
            ),
        ).isTrue()
        assertThat(QuickStepContract.isAssistantGestureDisabled(0L)).isFalse()
        assertThat(
            QuickStepContract.isAssistantGestureDisabled(
                QuickStepContract.SYSUI_STATE_HOME_SCREEN_PEEKING,
            ),
        ).isFalse()
    }

    @Test
    fun cinnamonBunCompat_isAtLeastCinnamonBun2_respectsTestingOverrideAndStaysInSyncWithGroupedTaskInfo() {
        assertThat(CinnamonBunCompat.CINNAMON_BUN_2_SDK_INT_FULL).isEqualTo(3700002)

        // Setting only CinnamonBunCompat must also switch GroupedTaskInfo (single source of truth).
        CinnamonBunCompat.setAtLeastCinnamonBun2ForTesting { true }
        assertThat(CinnamonBunCompat.isAtLeastCinnamonBun2()).isTrue()
        assertThat(GroupedTaskInfo.hasTaskExtrasWireFormat()).isTrue()

        // Setting only GroupedTaskInfo must also switch CinnamonBunCompat.
        GroupedTaskInfo.setTaskExtrasWireFormatPredicateForTesting { false }
        assertThat(GroupedTaskInfo.hasTaskExtrasWireFormat()).isFalse()
        assertThat(CinnamonBunCompat.isAtLeastCinnamonBun2()).isFalse()

        CinnamonBunCompat.setAtLeastCinnamonBun2ForTesting(null)
        // Robolectric SDK 37 defaults below 3700002 (37.0 CP2A).
        assertThat(CinnamonBunCompat.isAtLeastCinnamonBun2()).isFalse()
        assertThat(GroupedTaskInfo.hasTaskExtrasWireFormat()).isFalse()
    }

    @Test
    fun defaultRuntimeCheck_evaluatesRealBuildVersionSdkIntFullBoundary() {
        val originalSdkIntFull: Int =
            ReflectionHelpers.getStaticField(Build.VERSION::class.java, "SDK_INT_FULL")
        try {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT_FULL", 3700000)
            assertThat(CinnamonBunCompat.isAtLeastCinnamonBun2()).isFalse()
            assertThat(GroupedTaskInfo.hasTaskExtrasWireFormat()).isFalse()

            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT_FULL", 3700001)
            assertThat(CinnamonBunCompat.isAtLeastCinnamonBun2()).isFalse()
            assertThat(GroupedTaskInfo.hasTaskExtrasWireFormat()).isFalse()

            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT_FULL", 3700002)
            assertThat(CinnamonBunCompat.isAtLeastCinnamonBun2()).isTrue()
            assertThat(GroupedTaskInfo.hasTaskExtrasWireFormat()).isTrue()

            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT_FULL", 3700003)
            assertThat(CinnamonBunCompat.isAtLeastCinnamonBun2()).isTrue()
            assertThat(GroupedTaskInfo.hasTaskExtrasWireFormat()).isTrue()
        } finally {
            ReflectionHelpers.setStaticField(
                Build.VERSION::class.java,
                "SDK_INT_FULL",
                originalSdkIntFull,
            )
        }
    }

    @Test
    @Config(sdk = [31, 35, 36])
    fun olderAndroidSdks_doNotEnableCinnamonBun2WireFormatOrCrashReadingSdkIntFull() {
        assertThat(CinnamonBunCompat.isAtLeastCinnamonBun2()).isFalse()
        assertThat(GroupedTaskInfo.hasTaskExtrasWireFormat()).isFalse()
    }

    @Test
    @Config(sdk = [31])
    fun recentTasksListener_api31_doesNotThrowNoSuchMethodErrorOnEnforceNoDataAvail() {
        val stub = RecordingRecentTasksListenerStub { true }
        transactOneWay(stub, RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_RECENT_TASKS_CHANGED) {
            writeInt(1)
        }
        assertThat(stub.recentTasksChangedFlags).containsExactly(1)
    }

    @Test
    fun recentTasksListener_defaultConstructorUsesCinnamonBunCompatPredicateAndSharedGroupedTaskWireFormat() {
        val stub = object : RecentTasksList.CompatRecentTasksListenerStub() {
            var minimizedCalls = 0
            var infoChangedCalls = 0
            var lastVisibleTasks: Array<GroupedTaskInfo>? = null

            override fun onRecentTasksChanged() = Unit
            override fun onRunningTaskAppeared(taskInfo: ActivityManager.RunningTaskInfo) = Unit
            override fun onRunningTaskVanished(taskInfo: ActivityManager.RunningTaskInfo) = Unit
            override fun onRunningTaskChanged(taskInfo: ActivityManager.RunningTaskInfo) = Unit
            override fun onTaskMovedToFront(taskToFront: GroupedTaskInfo) = Unit

            override fun onVisibleTasksChanged(visibleTasks: Array<GroupedTaskInfo>) {
                lastVisibleTasks = visibleTasks
            }

            override fun onTaskMinimized(taskInfo: ActivityManager.RunningTaskInfo?) {
                minimizedCalls++
                super.onTaskMinimized(taskInfo)
            }

            override fun onTaskInfoChanged(taskInfo: ActivityManager.RunningTaskInfo) {
                infoChangedCalls++
            }
        }

        // Under CP2A (37.0), tx 6 routes to onTaskInfoChanged.
        CinnamonBunCompat.setAtLeastCinnamonBun2ForTesting { false }
        transactOneWay(stub, IBinder.FIRST_CALL_TRANSACTION + 5) {
            writeTypedObject(createRunningTaskInfo(31), 0)
        }
        assertThat(stub.infoChangedCalls).isEqualTo(1)
        assertThat(stub.minimizedCalls).isEqualTo(0)

        // Setting ONLY CinnamonBunCompat enables CP4A across BOTH listener dispatch AND
        // GroupedTaskInfo parceling (no split-brain).
        CinnamonBunCompat.setAtLeastCinnamonBun2ForTesting { true }
        transactOneWay(stub, IBinder.FIRST_CALL_TRANSACTION + 5) {
            writeTypedObject(createRunningTaskInfo(32), 0)
        }
        assertThat(stub.minimizedCalls).isEqualTo(1)
        assertThat(stub.infoChangedCalls).isEqualTo(1)

        transactOneWay(stub, IBinder.FIRST_CALL_TRANSACTION + 6) {
            writeTypedObject(createRunningTaskInfo(33), 0)
        }
        assertThat(stub.infoChangedCalls).isEqualTo(2)

        val cp4aGroups = buildFourDiverseGroups(withExtras = true)
        transactOneWay(stub, IBinder.FIRST_CALL_TRANSACTION + 7) {
            writeTypedArray(cp4aGroups, 0)
        }
        assertThat(stub.lastVisibleTasks).isNotNull()
        assertThat(stub.lastVisibleTasks!!).hasLength(4)
        assertFourDiverseGroupsMatch(stub.lastVisibleTasks!!, expectExtras = true)
    }

    @Test
    fun recentTasksList_productionListenerHandlesCp4aTransactionsAndNullablePayloadsSafely() {
        CinnamonBunCompat.setAtLeastCinnamonBun2ForTesting { true }

        val fakeApp = LawnchairApp().apply {
            ReflectionHelpers.setField(this, "compatible", false)
        }
        val previousInstance: Any? =
            ReflectionHelpers.getStaticField(LawnchairApp::class.java, "instance")
        ReflectionHelpers.setStaticField(LawnchairApp::class.java, "instance", fakeApp)
        try {
            val context = RuntimeEnvironment.getApplication()
            val keyguardManager = context.getSystemService(KeyguardManager::class.java)
            val sysUiProxy = SystemUiProxy(context)
            val tracker = ReflectionHelpers.callConstructor(DaggerSingletonTracker::class.java)
            val desktopVisibilityController =
                DesktopVisibilityController(context, sysUiProxy, tracker)

            val movedToFrontIds = mutableListOf<Int>()
            val changedTaskIds = mutableListOf<Int>()
            var lastVisibleTasks: Array<GroupedTaskInfo>? = null
            val topTaskTracker = object : TopTaskTracker(
                context,
                tracker,
                sysUiProxy,
                desktopVisibilityController,
            ) {
                override fun handleTaskMovedToFront(taskInfo: TaskInfo) {
                    movedToFrontIds.add(taskInfo.taskId)
                }

                override fun onTaskChanged(taskInfo: ActivityManager.RunningTaskInfo) {
                    changedTaskIds.add(taskInfo.taskId)
                }

                override fun onVisibleTasksChanged(visibleTasks: Array<GroupedTaskInfo>) {
                    lastVisibleTasks = visibleTasks
                }
            }

            val recentTasksList = RecentTasksList(
                context,
                Executors.MAIN_EXECUTOR,
                keyguardManager,
                sysUiProxy,
                topTaskTracker,
                tracker,
            )
            var changedCallbacks = 0
            recentTasksList.registerRecentTasksChangedListener { changedCallbacks++ }

            val listener = recentTasksList.createRecentTasksListener(
                topTaskTracker,
                CinnamonBunCompat::isAtLeastCinnamonBun2,
            )

            // tx 1: onRecentTasksChanged(int updatedFlags)
            transactOneWay(listener, RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_RECENT_TASKS_CHANGED) {
                writeInt(1 shl 0)
            }
            // tx 5: onTaskMovedToFront with empty TYPE_DESK (taskInfo1 == null) must not NPE
            val emptyDesk = GroupedTaskInfo.forDeskTasks(5, DEFAULT_DISPLAY, emptyList(), emptySet())
            transactOneWay(listener, RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_TASK_MOVED_TO_FRONT) {
                writeTypedObject(emptyDesk, 0)
            }
            // tx 6: onTaskMinimized must NOT invoke topTaskTracker.onTaskChanged
            transactOneWay(listener, RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_TASK_MINIMIZED_R2) {
                writeTypedObject(createRunningTaskInfo(50), 0)
            }
            // tx 7: null RunningTaskInfo must not NPE; valid RunningTaskInfo must forward
            transactOneWay(listener, RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_TASK_INFO_CHANGED_R2) {
                writeTypedObject<ActivityManager.RunningTaskInfo>(null, 0)
            }
            transactOneWay(listener, RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_TASK_INFO_CHANGED_R2) {
                writeTypedObject(createRunningTaskInfo(51), 0)
            }
            // tx 8: null GroupedTaskInfo[] must not NPE; array with null element filters cleanly
            transactOneWay(listener, RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_VISIBLE_TASKS_CHANGED_R2) {
                writeTypedArray<GroupedTaskInfo>(null, 0)
            }
            val groupWithExtras = GroupedTaskInfo.forFullscreenTasks(
                createTaskInfo(52),
                SparseArray<ExtraTaskInfo>().apply { put(52, ExtraTaskInfo(5_200L, 18.0f)) },
            )
            transactOneWay(listener, RecentTasksList.CompatRecentTasksListenerStub.TRANSACTION_ON_VISIBLE_TASKS_CHANGED_R2) {
                writeTypedArray(arrayOf(null, groupWithExtras), 0)
            }

            shadowOf(Looper.getMainLooper()).idle()

            assertThat(changedCallbacks).isEqualTo(1)
            assertThat(movedToFrontIds).isEmpty()
            assertThat(changedTaskIds).containsExactly(51)
            val visibleTasks = lastVisibleTasks
            assertThat(visibleTasks).isNotNull()
            assertThat(visibleTasks!!).hasLength(1)
            assertThat(visibleTasks[0].getExtraInfoById(52))
                .isEqualTo(ExtraTaskInfo(5_200L, 18.0f))
        } finally {
            ReflectionHelpers.setStaticField(LawnchairApp::class.java, "instance", previousInstance)
        }
    }

    @Test
    fun homeVisibilityState_consumes3BooleansOnCp2aAnd4BooleansOnCp4a() {
        val state = HomeVisibilityState()
        val stub = state.createListenerStub()

        // CP2A (37.0): 3 booleans
        CinnamonBunCompat.setAtLeastCinnamonBun2ForTesting { false }
        val cp2aData = Parcel.obtain()
        try {
            cp2aData.writeInterfaceToken(IHomeTransitionListener.DESCRIPTOR)
            cp2aData.writeBoolean(false)
            cp2aData.writeBoolean(true)
            cp2aData.writeBoolean(false)
            cp2aData.setDataPosition(0)
            assertThat(
                stub.onTransact(
                    HomeVisibilityState.TRANSACTION_HOME_VISIBILITY,
                    cp2aData,
                    null,
                    IBinder.FLAG_ONEWAY,
                ),
            ).isTrue()
            assertThat(cp2aData.dataAvail()).isEqualTo(0)
        } finally {
            cp2aData.recycle()
        }

        // CP4A (37.2): 4 booleans including skipHomeRevealAnimation
        CinnamonBunCompat.setAtLeastCinnamonBun2ForTesting { true }
        val cp4aData = Parcel.obtain()
        try {
            cp4aData.writeInterfaceToken(IHomeTransitionListener.DESCRIPTOR)
            cp4aData.writeBoolean(true)
            cp4aData.writeBoolean(false)
            cp4aData.writeBoolean(false)
            cp4aData.writeBoolean(true) // skipHomeRevealAnimation
            cp4aData.setDataPosition(0)
            assertThat(
                stub.onTransact(
                    HomeVisibilityState.TRANSACTION_HOME_VISIBILITY,
                    cp4aData,
                    null,
                    IBinder.FLAG_ONEWAY,
                ),
            ).isTrue()
            assertThat(cp4aData.dataAvail()).isEqualTo(0)
        } finally {
            cp4aData.recycle()
        }
    }

    @Test
    fun desktopTaskListener_handlesCp4aOnDefaultDeskChangedTransaction() {
        assertThat(DesktopVisibilityController.TRANSACTION_ON_DEFAULT_DESK_CHANGED)
            .isEqualTo(IBinder.FIRST_CALL_TRANSACTION + 11)

        val context = RuntimeEnvironment.getApplication()
        val controller = DesktopVisibilityController(
            context,
            SystemUiProxy(context),
            ReflectionHelpers.callConstructor(DaggerSingletonTracker::class.java),
        )
        val stub = controller.createDesktopTaskListenerForTesting()

        // CP4A (37.2): tx 12 consumes (displayId, newDefaultDesk, oldDefaultDesk) cleanly.
        CinnamonBunCompat.setAtLeastCinnamonBun2ForTesting { true }
        val cp4aData = Parcel.obtain()
        try {
            cp4aData.writeInterfaceToken(IDesktopTaskListener.DESCRIPTOR)
            cp4aData.writeInt(DEFAULT_DISPLAY)
            cp4aData.writeInt(3)
            cp4aData.writeInt(-1)
            cp4aData.setDataPosition(0)
            assertThat(
                stub.onTransact(
                    DesktopVisibilityController.TRANSACTION_ON_DEFAULT_DESK_CHANGED,
                    cp4aData,
                    null,
                    IBinder.FLAG_ONEWAY,
                ),
            ).isTrue()
            assertThat(cp4aData.dataAvail()).isEqualTo(0)
        } finally {
            cp4aData.recycle()
        }

        // CP2A (37.0): tx 12 is unknown -> false.
        CinnamonBunCompat.setAtLeastCinnamonBun2ForTesting { false }
        val cp2aData = Parcel.obtain()
        try {
            cp2aData.writeInterfaceToken(IDesktopTaskListener.DESCRIPTOR)
            cp2aData.setDataPosition(0)
            assertThat(
                stub.onTransact(
                    DesktopVisibilityController.TRANSACTION_ON_DEFAULT_DESK_CHANGED,
                    cp2aData,
                    null,
                    IBinder.FLAG_ONEWAY,
                ),
            ).isFalse()
        } finally {
            cp2aData.recycle()
        }
    }

    @Test
    fun splitSelectListener_handlesOnewayAndroid17AndCp4aSkipHomeRevealAnimation() {
        val receivedTaskIds = mutableListOf<Int>()
        val stub = object : SplitSelectStateController.DesktopSplitSelectListenerImpl(null) {
            override fun onRequestSplitSelect(
                taskInfo: ActivityManager.RunningTaskInfo?,
                splitPosition: Int,
                taskBounds: Rect?,
                startRecents: Boolean,
                withRecentsWct: WindowContainerTransaction?,
            ): Boolean {
                receivedTaskIds.add(taskInfo?.taskId ?: -1)
                return true
            }
        }

        // CP2A (37.0): oneway (reply == null) with 5 args.
        CinnamonBunCompat.setAtLeastCinnamonBun2ForTesting { false }
        val cp2aData = Parcel.obtain()
        try {
            cp2aData.writeInterfaceToken(ISplitSelectListener.DESCRIPTOR)
            cp2aData.writeTypedObject(createRunningTaskInfo(71), 0)
            cp2aData.writeInt(0)
            cp2aData.writeTypedObject(Rect(0, 0, 500, 1000), 0)
            cp2aData.writeBoolean(true)
            cp2aData.writeTypedObject<WindowContainerTransaction>(null, 0)
            cp2aData.setDataPosition(0)
            assertThat(
                stub.onTransact(
                    SplitSelectStateController.DesktopSplitSelectListenerImpl
                        .TRANSACTION_ON_REQUEST_SPLIT_SELECT,
                    cp2aData,
                    null,
                    IBinder.FLAG_ONEWAY,
                ),
            ).isTrue()
            assertThat(cp2aData.dataAvail()).isEqualTo(0)
        } finally {
            cp2aData.recycle()
        }

        // CP4A (37.2): oneway (reply == null) with 6 args (appended skipHomeRevealAnimation).
        CinnamonBunCompat.setAtLeastCinnamonBun2ForTesting { true }
        val cp4aData = Parcel.obtain()
        try {
            cp4aData.writeInterfaceToken(ISplitSelectListener.DESCRIPTOR)
            cp4aData.writeTypedObject(createRunningTaskInfo(72), 0)
            cp4aData.writeInt(1)
            cp4aData.writeTypedObject(Rect(500, 0, 1000, 1000), 0)
            cp4aData.writeBoolean(false)
            cp4aData.writeTypedObject<WindowContainerTransaction>(null, 0)
            cp4aData.writeBoolean(true) // skipHomeRevealAnimation
            cp4aData.setDataPosition(0)
            assertThat(
                stub.onTransact(
                    SplitSelectStateController.DesktopSplitSelectListenerImpl
                        .TRANSACTION_ON_REQUEST_SPLIT_SELECT,
                    cp4aData,
                    null,
                    IBinder.FLAG_ONEWAY,
                ),
            ).isTrue()
            assertThat(cp4aData.dataAvail()).isEqualTo(0)
        } finally {
            cp4aData.recycle()
        }

        assertThat(receivedTaskIds).containsExactly(71, 72).inOrder()
    }

    @Test
    fun desktopModeTransitionSource_unknownCp4aEnumNameFallsBackToUnknown() {
        val parcel = Parcel.obtain()
        try {
            parcel.writeString("FULLSCREEN_EXEMPTION")
            parcel.writeString("TASK_DRAG")
            parcel.setDataPosition(0)

            assertThat(DesktopModeTransitionSource.CREATOR.createFromParcel(parcel))
                .isEqualTo(DesktopModeTransitionSource.UNKNOWN)
            assertThat(DesktopModeTransitionSource.CREATOR.createFromParcel(parcel))
                .isEqualTo(DesktopModeTransitionSource.TASK_DRAG)
        } finally {
            parcel.recycle()
        }
    }

    private fun transactOneWay(
        stub: RecentTasksList.CompatRecentTasksListenerStub,
        code: Int,
        writePayload: Parcel.() -> Unit,
    ) {
        val data = Parcel.obtain()
        try {
            data.writeInterfaceToken(IRecentTasksListener.DESCRIPTOR)
            data.writePayload()
            data.setDataPosition(0)
            val handled = stub.onTransact(code, data, null, IBinder.FLAG_ONEWAY)
            assertThat(handled).isTrue()
            assertThat(data.dataAvail()).isEqualTo(0)
        } finally {
            data.recycle()
        }
    }

    private class RecordingRecentTasksListenerStub(
        useCinnamonBun2: () -> Boolean,
    ) : RecentTasksList.CompatRecentTasksListenerStub(useCinnamonBun2) {
        var recentTasksChangedCount = 0
        val recentTasksChangedFlags = mutableListOf<Int>()
        val appearedTaskIds = mutableListOf<Int>()
        val vanishedTaskIds = mutableListOf<Int>()
        val changedTaskIds = mutableListOf<Int>()
        val movedToFrontTaskIds = mutableListOf<Int>()
        var lastMovedToFrontGroup: GroupedTaskInfo? = null
        val minimizedTaskIds = mutableListOf<Int>()
        val taskInfoChangedIds = mutableListOf<Int>()
        var lastVisibleTasks: Array<GroupedTaskInfo>? = null

        override fun onRecentTasksChanged() {
            recentTasksChangedCount++
        }

        override fun onRecentTasksChanged(updatedFlags: Int) {
            recentTasksChangedFlags.add(updatedFlags)
            super.onRecentTasksChanged(updatedFlags)
        }

        override fun onRunningTaskAppeared(taskInfo: ActivityManager.RunningTaskInfo) {
            appearedTaskIds.add(taskInfo.taskId)
        }

        override fun onRunningTaskVanished(taskInfo: ActivityManager.RunningTaskInfo) {
            vanishedTaskIds.add(taskInfo.taskId)
        }

        override fun onRunningTaskChanged(taskInfo: ActivityManager.RunningTaskInfo) {
            changedTaskIds.add(taskInfo.taskId)
        }

        override fun onTaskMovedToFront(taskToFront: GroupedTaskInfo) {
            lastMovedToFrontGroup = taskToFront
            movedToFrontTaskIds.add(taskToFront.baseGroupedTask.taskInfo1!!.taskId)
        }

        override fun onTaskMinimized(taskInfo: ActivityManager.RunningTaskInfo?) {
            minimizedTaskIds.add(taskInfo?.taskId ?: -1)
            super.onTaskMinimized(taskInfo)
        }

        override fun onTaskInfoChanged(taskInfo: ActivityManager.RunningTaskInfo) {
            taskInfoChangedIds.add(taskInfo.taskId)
        }

        override fun onVisibleTasksChanged(visibleTasks: Array<GroupedTaskInfo>) {
            lastVisibleTasks = visibleTasks
        }
    }

    private fun createTaskInfo(id: Int): TaskInfo = createRunningTaskInfo(id)

    private fun createRunningTaskInfo(id: Int): ActivityManager.RunningTaskInfo =
        ActivityManager.RunningTaskInfo().apply {
            taskId = id
            userId = 0
            token = WindowContainerToken(object : IWindowContainerToken.Stub() {})
            baseIntent = Intent(Intent.ACTION_MAIN).setComponent(
                ComponentName("com.example.app$id", ".MainActivity"),
            )
        }

    private fun buildFourDiverseGroups(withExtras: Boolean): Array<GroupedTaskInfo> {
        val fullscreen = GroupedTaskInfo.forFullscreenTasks(
            createTaskInfo(101),
            if (withExtras) {
                SparseArray<ExtraTaskInfo>().apply { put(101, ExtraTaskInfo(1_100L, 16.0f)) }
            } else {
                null
            },
        )
        val splitBounds = SplitBounds(
            Rect(0, 0, 500, 1000),
            Rect(500, 0, 1000, 1000),
            102,
            103,
            SNAP_TO_2_50_50,
        )
        val split = GroupedTaskInfo.forSplitTasks(
            createTaskInfo(102),
            createTaskInfo(103),
            splitBounds,
            if (withExtras) {
                SparseArray<ExtraTaskInfo>().apply {
                    put(102, ExtraTaskInfo(1_200L, 12.0f))
                    put(103, ExtraTaskInfo(1_300L, 14.0f))
                }
            } else {
                null
            },
        )
        val desk = GroupedTaskInfo.forDeskTasks(
            7,
            DEFAULT_DISPLAY,
            listOf(createTaskInfo(104), createTaskInfo(105), createTaskInfo(106)),
            setOf(105),
            if (withExtras) {
                SparseArray<ExtraTaskInfo>().apply {
                    put(104, ExtraTaskInfo(1_400L, 28.0f))
                    put(106, ExtraTaskInfo(1_600L, 32.0f))
                }
            } else {
                null
            },
        )
        val mixedDesk = GroupedTaskInfo.forDeskTasks(
            11,
            DEFAULT_DISPLAY,
            listOf(createTaskInfo(201), createTaskInfo(202)),
            setOf(202),
            if (withExtras) {
                SparseArray<ExtraTaskInfo>().apply { put(201, ExtraTaskInfo(2_100L, 20.0f)) }
            } else {
                null
            },
        )
        val mixedSplit = GroupedTaskInfo.forSplitTasks(
            createTaskInfo(203),
            createTaskInfo(204),
            SplitBounds(Rect(0, 0, 400, 800), Rect(400, 0, 800, 800), 203, 204, SNAP_TO_2_50_50),
            if (withExtras) {
                SparseArray<ExtraTaskInfo>().apply { put(204, ExtraTaskInfo(2_400L, 24.0f)) }
            } else {
                null
            },
        )
        val mixedFull = GroupedTaskInfo.forFullscreenTasks(
            createTaskInfo(205),
            if (withExtras) {
                SparseArray<ExtraTaskInfo>().apply { put(205, ExtraTaskInfo(2_500L, 25.0f)) }
            } else {
                null
            },
        )
        val mixed = GroupedTaskInfo.forMixed(listOf(mixedDesk, mixedSplit, mixedFull))
        return arrayOf(fullscreen, split, desk, mixed)
    }

    private fun assertFourDiverseGroupsMatch(
        groups: Array<GroupedTaskInfo>,
        expectExtras: Boolean,
    ) {
        assertThat(groups[0].isBaseType(TYPE_FULLSCREEN)).isTrue()
        assertThat(groups[0].taskInfo1?.taskId).isEqualTo(101)

        assertThat(groups[1].isBaseType(TYPE_SPLIT)).isTrue()
        assertThat(groups[1].taskInfo1?.taskId).isEqualTo(102)
        assertThat(groups[1].taskInfo2?.taskId).isEqualTo(103)
        assertThat(groups[1].splitBounds?.snapPosition).isEqualTo(SNAP_TO_2_50_50)

        assertThat(groups[2].isBaseType(TYPE_DESK)).isTrue()
        assertThat(groups[2].deskId).isEqualTo(7)
        assertThat(groups[2].taskInfoList.map { it.taskId }).containsExactly(104, 105, 106).inOrder()
        assertThat(groups[2].minimizedTaskIds).isEqualTo(intArrayOf(105))

        assertThat(groups[3].isBaseType(TYPE_DESK)).isTrue()
        assertThat(groups[3].baseGroupedTask.deskId).isEqualTo(11)
        assertThat(groups[3].baseGroupedTask.minimizedTaskIds).isEqualTo(intArrayOf(202))
        assertThat(groups[3].taskInfoList.map { it.taskId })
            .containsExactly(201, 202, 203, 204, 205)
            .inOrder()

        if (expectExtras) {
            assertThat(groups[0].getExtraInfoById(101)).isEqualTo(ExtraTaskInfo(1_100L, 16.0f))
            assertThat(groups[1].getExtraInfoById(102)).isEqualTo(ExtraTaskInfo(1_200L, 12.0f))
            assertThat(groups[1].getExtraInfoById(103)).isEqualTo(ExtraTaskInfo(1_300L, 14.0f))
            assertThat(groups[2].getExtraInfoById(104)).isEqualTo(ExtraTaskInfo(1_400L, 28.0f))
            assertThat(groups[2].getExtraInfoById(105)).isNull()
            assertThat(groups[2].getExtraInfoById(106)).isEqualTo(ExtraTaskInfo(1_600L, 32.0f))
            assertThat(groups[3].getExtraInfoById(201)).isEqualTo(ExtraTaskInfo(2_100L, 20.0f))
            assertThat(groups[3].getExtraInfoById(204)).isEqualTo(ExtraTaskInfo(2_400L, 24.0f))
            assertThat(groups[3].getExtraInfoById(205)).isEqualTo(ExtraTaskInfo(2_500L, 25.0f))
        } else {
            assertThat(groups[0].getExtraInfoById(101)).isNull()
            assertThat(groups[3].getExtraInfoById(201)).isNull()
        }
    }

    private sealed interface RawExtrasMode {
        data object NULL : RawExtrasMode
        data object EMPTY : RawExtrasMode
        data class ENTRIES(val pairs: List<Pair<Int, ExtraTaskInfo>>) : RawExtrasMode
    }

    private fun writeRawGroupedTask(
        parcel: Parcel,
        deskId: Int,
        deskDisplayId: Int,
        tasks: List<TaskInfo>?,
        groupedTasks: (() -> Unit)?,
        splitBounds: SplitBounds?,
        type: Int,
        minimizedTaskIds: IntArray?,
        writeR2Extras: Boolean,
        rawExtrasMode: RawExtrasMode,
    ) {
        parcel.writeInt(deskId)
        parcel.writeInt(deskDisplayId)
        val count = tasks?.size ?: 0
        parcel.writeInt(count)
        tasks?.forEach { it.writeTaskToParcel(parcel, 0) }
        if (groupedTasks == null) {
            parcel.writeInt(-1) // writeTypedList(null)
        } else {
            groupedTasks()
        }
        parcel.writeTypedObject(splitBounds, 0)
        parcel.writeInt(type)
        parcel.writeIntArray(minimizedTaskIds)
        if (writeR2Extras) {
            when (rawExtrasMode) {
                RawExtrasMode.NULL -> parcel.writeInt(0)
                RawExtrasMode.EMPTY -> {
                    parcel.writeInt(1) // readTypedObject non-null marker
                    parcel.writeInt(0) // SparseArray size = 0
                }
                is RawExtrasMode.ENTRIES -> {
                    parcel.writeInt(1) // readTypedObject non-null marker
                    parcel.writeInt(rawExtrasMode.pairs.size)
                    for ((key, value) in rawExtrasMode.pairs) {
                        parcel.writeInt(key)
                        parcel.writeLong(value.lastFocusedTime)
                        parcel.writeFloat(value.cornerRadius)
                    }
                }
            }
        }
    }

    private fun writeRawMixedGroup(
        parcel: Parcel,
        writeR2Extras: Boolean,
        outerExtrasMode: RawExtrasMode,
    ) {
        writeRawGroupedTask(
            parcel = parcel,
            deskId = -1,
            deskDisplayId = INVALID_DISPLAY,
            tasks = null,
            groupedTasks = {
                parcel.writeInt(3) // mGroupedTasks list length
                parcel.writeInt(1) // child 0 non-null (desk)
                writeRawGroupedTask(
                    parcel = parcel,
                    deskId = 11,
                    deskDisplayId = DEFAULT_DISPLAY,
                    tasks = listOf(createTaskInfo(201), createTaskInfo(202)),
                    groupedTasks = null,
                    splitBounds = null,
                    type = TYPE_DESK,
                    minimizedTaskIds = intArrayOf(202),
                    writeR2Extras = writeR2Extras,
                    rawExtrasMode = if (writeR2Extras) {
                        RawExtrasMode.ENTRIES(listOf(201 to ExtraTaskInfo(2_100L, 20.0f)))
                    } else {
                        RawExtrasMode.EMPTY
                    },
                )
                parcel.writeInt(1) // child 1 non-null (split)
                writeRawGroupedTask(
                    parcel = parcel,
                    deskId = -1,
                    deskDisplayId = INVALID_DISPLAY,
                    tasks = listOf(createTaskInfo(203), createTaskInfo(204)),
                    groupedTasks = null,
                    splitBounds = SplitBounds(Rect(0, 0, 400, 800), Rect(400, 0, 800, 800), 203, 204, SNAP_TO_2_50_50),
                    type = TYPE_SPLIT,
                    minimizedTaskIds = null,
                    writeR2Extras = writeR2Extras,
                    rawExtrasMode = if (writeR2Extras) {
                        RawExtrasMode.ENTRIES(listOf(204 to ExtraTaskInfo(2_400L, 24.0f)))
                    } else {
                        RawExtrasMode.EMPTY
                    },
                )
                parcel.writeInt(1) // child 2 non-null (fullscreen)
                writeRawGroupedTask(
                    parcel = parcel,
                    deskId = -1,
                    deskDisplayId = INVALID_DISPLAY,
                    tasks = listOf(createTaskInfo(205)),
                    groupedTasks = null,
                    splitBounds = null,
                    type = TYPE_FULLSCREEN,
                    minimizedTaskIds = null,
                    writeR2Extras = writeR2Extras,
                    rawExtrasMode = if (writeR2Extras) {
                        RawExtrasMode.ENTRIES(listOf(205 to ExtraTaskInfo(2_500L, 25.0f)))
                    } else {
                        RawExtrasMode.EMPTY
                    },
                )
            },
            splitBounds = null,
            type = TYPE_MIXED,
            minimizedTaskIds = null,
            writeR2Extras = writeR2Extras,
            rawExtrasMode = outerExtrasMode,
        )
    }
}
