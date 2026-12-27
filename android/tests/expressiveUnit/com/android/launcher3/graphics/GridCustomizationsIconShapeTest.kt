package com.android.launcher3.graphics

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.lawnchair.icons.shape.IconShape
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.ReloadHelper
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.ProxyPrefs
import com.android.launcher3.shapes.ShapesProvider
import com.android.launcher3.util.DaggerSingletonTracker
import com.android.launcher3.util.SandboxContext
import com.google.common.truth.Truth.assertThat
import com.patrykmichalik.opto.core.firstBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [37],
    application = Application::class,
    shadows = [GridCustomizationsIconShapeTest.ShadowReloadHelper::class],
)
class GridCustomizationsIconShapeTest {

    @Implements(ReloadHelper::class)
    class ShadowReloadHelper {
        @Implementation
        fun reloadIcons() {
            // Avoids full LauncherAppState/IconCache initialization in isolated unit tests.
        }

        @Implementation
        fun reloadGrid() {
            // Avoids DisplayController wm.shell.Flags stub mismatch in isolated unit tests.
        }
    }

    private lateinit var context: Context
    private lateinit var launcherPrefs: LauncherPrefs
    private lateinit var prefs2: PreferenceManager2
    private lateinit var proxy: GridCustomizationsProxy

    private fun <T> allocate(type: Class<T>): T {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val unsafe = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }
            .get(null)
        @Suppress("UNCHECKED_CAST")
        return unsafeClass.getMethod("allocateInstance", Class::class.java)
            .invoke(unsafe, type) as T
    }

    private fun newTracker(): DaggerSingletonTracker {
        val ctor = DaggerSingletonTracker::class.java.getDeclaredConstructor()
        ctor.isAccessible = true
        return ctor.newInstance()
    }

    private fun querySelectedShapeKey(targetProxy: GridCustomizationsProxy): String? {
        val uri = Uri.parse("content://dev.launcher.expressive.l3.grid_control/shape_options")
        targetProxy.query(uri, null, null, null, null).use { cursor ->
            assertThat(cursor).isNotNull()
            val keyIdx = cursor!!.getColumnIndex(GridCustomizationsProxy.KEY_SHAPE_KEY)
            val defaultIdx = cursor.getColumnIndex("is_default")
            assertThat(keyIdx).isAtLeast(0)
            assertThat(defaultIdx).isAtLeast(0)
            while (cursor.moveToNext()) {
                if (cursor.getString(defaultIdx) == "true") {
                    return cursor.getString(keyIdx)
                }
            }
        }
        return null
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        launcherPrefs = LauncherPrefs.get(context)
        prefs2 = PreferenceManager2.getInstance(context)
        prefs2.setCurrentIconShape(IconShape.Circle)
        launcherPrefs.put(ThemeManager.PREF_ICON_SHAPE, ShapesProvider.CIRCLE_KEY)
        shadowOf(Looper.getMainLooper()).idle()

        proxy = GridCustomizationsProxy(
            context,
            allocate(ThemeManager::class.java),
            launcherPrefs,
            null,
            newTracker(),
        )
    }

    @Test
    fun aospShapeKeyMapping_roundTripsAllFiveShapes() {
        val pairs = listOf(
            IconShape.Circle to ShapesProvider.CIRCLE_KEY,
            IconShape.Square to ShapesProvider.SQUARE_KEY,
            IconShape.FourSidedCookie to ShapesProvider.FOUR_SIDED_COOKIE_KEY,
            IconShape.SevenSidedCookie to ShapesProvider.SEVEN_SIDED_COOKIE_KEY,
            IconShape.Arch to ShapesProvider.ARCH_KEY,
        )
        for ((shape, key) in pairs) {
            assertThat(IconShape.toAospShapeKey(shape)).isEqualTo(key)
            assertThat(IconShape.fromAospShapeKey(key, context)).isEqualTo(shape)
        }
        assertThat(IconShape.fromAospShapeKey("", context)).isNotNull()
    }

    @Test
    fun setShapeUpdate_syncsLauncherPrefsAndPreferenceManager2() {
        val values = ContentValues().apply {
            put(GridCustomizationsProxy.KEY_SHAPE_KEY, ShapesProvider.FOUR_SIDED_COOKIE_KEY)
        }

        val updated = proxy.handleUpdate(GridCustomizationsProxy.SET_SHAPE, values)
        shadowOf(Looper.getMainLooper()).idle()

        assertThat(updated).isEqualTo(1)
        assertThat(launcherPrefs.get(ThemeManager.PREF_ICON_SHAPE))
            .isEqualTo(ShapesProvider.FOUR_SIDED_COOKIE_KEY)
        assertThat(prefs2.iconShape.firstBlocking()).isEqualTo(IconShape.FourSidedCookie)
        assertThat(querySelectedShapeKey(proxy)).isEqualTo(ShapesProvider.FOUR_SIDED_COOKIE_KEY)
    }

    @Test
    fun preferenceManager2ShapeChange_reflectsInShapeOptionsQuery() {
        prefs2.setCurrentIconShape(IconShape.SevenSidedCookie)
        shadowOf(Looper.getMainLooper()).idle()

        assertThat(launcherPrefs.get(ThemeManager.PREF_ICON_SHAPE))
            .isEqualTo(ShapesProvider.SEVEN_SIDED_COOKIE_KEY)
        assertThat(querySelectedShapeKey(proxy)).isEqualTo(ShapesProvider.SEVEN_SIDED_COOKIE_KEY)
    }

    @Test
    fun sandboxPreviewShapeUpdate_staysIsolatedFromPersistedShapeOnDiscard() {
        prefs2.setCurrentIconShape(IconShape.Circle)
        launcherPrefs.put(ThemeManager.PREF_ICON_SHAPE, ShapesProvider.CIRCLE_KEY)

        val sandboxContext = object : SandboxContext(context) {
            override fun shouldCleanUpOnDestroy(): Boolean = false
        }
        val sandboxSharedPrefs = context.getSharedPreferences("preview-shape-test", Context.MODE_PRIVATE)
        sandboxSharedPrefs.edit().clear().commit()
        val sandboxPrefs = ProxyPrefs(sandboxContext, sandboxSharedPrefs)
        val previewProxy = GridCustomizationsProxy(
            sandboxContext,
            allocate(ThemeManager::class.java),
            sandboxPrefs,
            null,
            newTracker(),
        )

        val previewValues = ContentValues().apply {
            put(GridCustomizationsProxy.KEY_SHAPE_KEY, ShapesProvider.ARCH_KEY)
        }
        assertThat(previewProxy.handleUpdate(GridCustomizationsProxy.SET_SHAPE, previewValues))
            .isEqualTo(1)

        // Sandbox preview reflects Arch, while real persisted preferences stay Circle.
        assertThat(sandboxPrefs.get(ThemeManager.PREF_ICON_SHAPE)).isEqualTo(ShapesProvider.ARCH_KEY)
        assertThat(querySelectedShapeKey(previewProxy)).isEqualTo(ShapesProvider.ARCH_KEY)

        assertThat(prefs2.iconShape.firstBlocking()).isEqualTo(IconShape.Circle)
        assertThat(launcherPrefs.get(ThemeManager.PREF_ICON_SHAPE))
            .isEqualTo(ShapesProvider.CIRCLE_KEY)
        assertThat(querySelectedShapeKey(proxy)).isEqualTo(ShapesProvider.CIRCLE_KEY)
    }
}
