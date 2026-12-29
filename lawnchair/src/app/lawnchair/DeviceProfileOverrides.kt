package app.lawnchair

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.UserManager
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.InvariantDeviceProfile.INDEX_DEFAULT
import com.android.launcher3.InvariantDeviceProfile.INDEX_LANDSCAPE
import com.android.launcher3.InvariantDeviceProfile.INDEX_TWO_PANEL_LANDSCAPE
import com.android.launcher3.InvariantDeviceProfile.INDEX_TWO_PANEL_PORTRAIT
import com.android.launcher3.dagger.ApplicationContext
import com.android.launcher3.dagger.LauncherAppComponent
import com.android.launcher3.dagger.LauncherAppSingleton
import com.android.launcher3.util.DaggerSingletonObject
import com.android.launcher3.util.DaggerSingletonTracker
import com.android.launcher3.util.SafeCloseable
import com.android.launcher3.util.SandboxContext
import com.patrykmichalik.opto.core.setBlocking
import javax.inject.Inject

@LauncherAppSingleton
class DeviceProfileOverrides @Inject constructor(
    @ApplicationContext private val context: Context,
    tracker: DaggerSingletonTracker,
) : SafeCloseable {
    init {
        tracker.addCloseable(this)
    }
    private val rootContext: Context = unwrapSandboxContext(context)
    private val prefs by lazy { PreferenceManager.getInstance(context) }
    private val preferenceManager2 by lazy { PreferenceManager2.getInstance(rootContext) }
    private val hasHinge = context.packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE)

    @Volatile
    private var previewShowHomeLabelsOverride: Boolean? = null

    private val predefinedGrids by lazy {
        InvariantDeviceProfile.parseAllGridOptions(context)
            .map { option ->
                val gridInfo = DBGridInfo(
                    numHotseatColumns = option.numHotseatIcons,
                    numRows = option.numRows,
                    numColumns = option.numColumns,
                )
                gridInfo to option.name
            }
    }

    fun getGridInfo() = DBGridInfo(prefs)

    fun getGridInfo(gridName: String) = predefinedGrids
        .first { it.second == gridName }
        .first

    fun getGridName(gridInfo: DBGridInfo): String {
        val match = predefinedGrids
            .firstOrNull { it.first.numRows >= gridInfo.numRows && it.first.numColumns >= gridInfo.numColumns }
            ?: predefinedGrids.last()
        return match.second
    }

    fun getCurrentGridName() = getGridName(getGridInfo())

    fun setCurrentGrid(gridName: String) {
        val gridInfo = getGridInfo(gridName)
        prefs.workspaceRows.set(gridInfo.numRows)
        prefs.workspaceColumns.set(gridInfo.numColumns)
        prefs.hotseatColumns.set(gridInfo.numHotseatColumns)
    }

    fun getOverrides(
        defaultGrid: InvariantDeviceProfile.GridOption,
        deviceType: Int,
        previewOverrides: PreviewOverrides? = null,
    ) = Options(
        prefs = prefs,
        prefs2 = preferenceManager2,
        defaultGrid = defaultGrid,
        deviceType = deviceType,
        previewOverrides = previewOverrides ?: PreviewOverrides(),
        hasHinge = hasHinge,
    )

    fun isWorkspaceIconLabelsEnabled(): Boolean = previewShowHomeLabelsOverride
        ?: preferenceManager2.showIconLabelsOnHomeScreen.firstCached(preferenceManager2)

    fun setPreviewShowHomeLabelsOverride(enabled: Boolean?) {
        previewShowHomeLabelsOverride = enabled
    }

    fun setWorkspaceIconLabelsEnabled(enabled: Boolean) {
        if (context is SandboxContext) {
            previewShowHomeLabelsOverride = enabled
            InvariantDeviceProfile.INSTANCE.get(context).onPreferencesChanged(context)
        } else {
            previewShowHomeLabelsOverride = null
            preferenceManager2.showIconLabelsOnHomeScreen.setBlocking(enabled)
            preferenceManager2.refreshCachedPreferences()
        }
    }

    fun getTextFactors() = TextFactors(
        prefs2 = preferenceManager2,
        showHomeLabelsOverride = previewShowHomeLabelsOverride,
    )
    override fun close() {
        // Parsed grid definitions are immutable and require no explicit release.
    }

    data class DBGridInfo(
        val numHotseatColumns: Int,
        val numRows: Int,
        val numColumns: Int,
    ) {
        val dbFile get() = "launcher_${numRows}_${numColumns}_$numHotseatColumns.db"

        constructor(prefs: PreferenceManager) : this(
            numHotseatColumns = prefs.hotseatColumns.get(),
            numRows = prefs.workspaceRows.get(),
            numColumns = prefs.workspaceColumns.get(),
        )
    }

    /** Override for any other value that's not a DBGridInfo, extends this value when needed */
    data class PreviewOverrides(
        val foldableDatabaseHotseatIcons: Int? = null,
    )

    data class Options(
        val numAllAppsColumns: Int,
        val numFolderRows: Int,
        val numFolderColumns: Int,

        val iconSizeFactor: Float,
        val allAppsIconSizeFactor: Float,
        val allAppsIconTextSizeFactor: Float,

        val enableTaskbarOnPhone: Boolean,

        val numHotseatRows: Int = 1,
        val numDockPages: Int = 1,

        // Foldable overrides (-1 means don't override)
        val foldableShownHotseatIcons: Int = -1,
        val foldableDatabaseHotseatIcons: Int = -1,
        val foldableDatabaseAllAppsColumns: Int = -1,

        // App drawer rows override (0 = Auto/XML default, 4..10 = explicit rows)
        val numAllAppsRows: Int = 0,
        val foldableUnfoldedAllAppsRows: Int = -1,
    ) {
        constructor(
            prefs: PreferenceManager,
            prefs2: PreferenceManager2,
            defaultGrid: InvariantDeviceProfile.GridOption,
            deviceType: Int,
            previewOverrides: PreviewOverrides,
            hasHinge: Boolean = false,
        ) : this(
            numAllAppsColumns = prefs2.drawerColumns.firstCached(gridOption = defaultGrid),
            numFolderRows = prefs.folderRows.get(defaultGrid),
            numFolderColumns = prefs2.folderColumns.firstCached(gridOption = defaultGrid),

            iconSizeFactor = prefs2.homeIconSizeFactor.firstCached(),
            allAppsIconSizeFactor = prefs2.drawerIconSizeFactor.firstCached(),
            allAppsIconTextSizeFactor =
            if (prefs2.showIconLabelsInDrawer.firstCached()) {
                prefs2.drawerIconLabelSizeFactor.firstCached()
            } else {
                0f
            },

            enableTaskbarOnPhone = prefs2.enableTaskbarOnPhone.firstCached(),

            numHotseatRows = prefs.hotseatRows.get().coerceIn(1, 2),
            numDockPages = prefs.dockPages.get().coerceIn(1, 5),

            foldableShownHotseatIcons = if (deviceType == InvariantDeviceProfile.TYPE_MULTI_DISPLAY) {
                val folded = prefs.hotseatColumns.get()
                val unfolded = previewOverrides.foldableDatabaseHotseatIcons ?: prefs.hotseatColumnsUnfolded.get()
                folded.coerceAtMost(unfolded)
            } else {
                -1
            },
            foldableDatabaseHotseatIcons = foldableDatabaseHotseatIcons(
                deviceType = deviceType,
                hasHinge = hasHinge,
                foldedColumns = prefs.hotseatColumns.get(),
                unfoldedColumns = previewOverrides.foldableDatabaseHotseatIcons ?: prefs.hotseatColumnsUnfolded.get(),
            ),
            foldableDatabaseAllAppsColumns = if (deviceType == InvariantDeviceProfile.TYPE_MULTI_DISPLAY) {
                val folded = prefs2.drawerColumns.firstCached(gridOption = defaultGrid, prefs2 = prefs2)
                val unfolded = prefs2.drawerColumnsUnfolded.firstCached(gridOption = defaultGrid, prefs2 = prefs2)
                folded.coerceAtLeast(unfolded)
            } else {
                -1
            },
            numAllAppsRows = normalizeDrawerRows(prefs2.drawerRows.firstCached(prefs2)),
            foldableUnfoldedAllAppsRows = if (deviceType == InvariantDeviceProfile.TYPE_MULTI_DISPLAY) {
                normalizeDrawerRows(prefs2.drawerRowsUnfolded.firstCached(prefs2))
            } else {
                -1
            },
        )

        fun applyUi(idp: InvariantDeviceProfile) {
            // apply grid size
            idp.numAllAppsColumns = numAllAppsColumns
            idp.numDatabaseAllAppsColumns = numAllAppsColumns
            val normalizedRows = normalizeDrawerRows(numAllAppsRows)
            idp.numAllAppsRows = normalizedRows
            idp.numUnfoldedAllAppsRows = if (foldableUnfoldedAllAppsRows >= 0) {
                normalizeDrawerRows(foldableUnfoldedAllAppsRows)
            } else {
                -1
            }
            if (normalizedRows > 0) {
                idp.numAllAppsRowsForCellHeightCalculation = normalizedRows
            } else if (idp.defaultNumAllAppsRowsForCellHeightCalculation > 0) {
                idp.numAllAppsRowsForCellHeightCalculation =
                    idp.defaultNumAllAppsRowsForCellHeightCalculation
            }
            idp.numFolderRows[INDEX_DEFAULT] = numFolderRows
            idp.numFolderRows[INDEX_LANDSCAPE] = numFolderRows
            idp.numFolderRows[INDEX_TWO_PANEL_PORTRAIT] = numFolderRows
            idp.numFolderRows[INDEX_TWO_PANEL_LANDSCAPE] = numFolderRows
            idp.numFolderColumns[INDEX_DEFAULT] = numFolderColumns
            idp.numFolderColumns[INDEX_LANDSCAPE] = numFolderColumns
            idp.numFolderColumns[INDEX_TWO_PANEL_PORTRAIT] = numFolderColumns
            idp.numFolderColumns[INDEX_TWO_PANEL_LANDSCAPE] = numFolderColumns

            // Foldable overrides for hotseat and allapps columns
            if (foldableShownHotseatIcons > 0) {
                idp.numShownHotseatIcons = foldableShownHotseatIcons
            }
            if (foldableDatabaseHotseatIcons > 0) {
                idp.numDatabaseHotseatIcons = foldableDatabaseHotseatIcons
            }
            if (foldableDatabaseAllAppsColumns > 0) {
                idp.numDatabaseAllAppsColumns = foldableDatabaseAllAppsColumns
            }

            // Ensure database can hold enough icons for multi-row / multi-page dock
            val requiredSlots = idp.numShownHotseatIcons * numHotseatRows * numDockPages
            if (idp.numDatabaseHotseatIcons < requiredSlots) {
                idp.numDatabaseHotseatIcons = requiredSlots
            }

            // apply icon and text size
            idp.iconSize[INDEX_DEFAULT] *= iconSizeFactor
            idp.iconSize[INDEX_LANDSCAPE] *= iconSizeFactor
            idp.iconSize[INDEX_TWO_PANEL_PORTRAIT] *= iconSizeFactor
            idp.iconSize[INDEX_TWO_PANEL_LANDSCAPE] *= iconSizeFactor

            idp.allAppsIconSize[INDEX_DEFAULT] *= allAppsIconSizeFactor
            idp.allAppsIconSize[INDEX_LANDSCAPE] *= allAppsIconSizeFactor
            idp.allAppsIconSize[INDEX_TWO_PANEL_PORTRAIT] *= allAppsIconSizeFactor
            idp.allAppsIconSize[INDEX_TWO_PANEL_LANDSCAPE] *= allAppsIconSizeFactor

            idp.allAppsIconTextSize[INDEX_DEFAULT] *= allAppsIconTextSizeFactor
            idp.allAppsIconTextSize[INDEX_LANDSCAPE] *= allAppsIconTextSizeFactor
            idp.allAppsIconTextSize[INDEX_TWO_PANEL_PORTRAIT] *= allAppsIconTextSizeFactor
            idp.allAppsIconTextSize[INDEX_TWO_PANEL_LANDSCAPE] *= allAppsIconTextSizeFactor
        }
    }

    data class TextFactors(
        val iconTextSizeFactor: Float,
        val allAppsIconTextSizeFactor: Float,
        val iconFolderTextSizeFactor: Float,
    ) {
        constructor(
            prefs2: PreferenceManager2,
            showHomeLabelsOverride: Boolean? = null,
        ) : this(
            enableIconText = showHomeLabelsOverride
                ?: prefs2.showIconLabelsOnHomeScreen.firstCached(prefs2),
            iconTextSizeFactor = prefs2.homeIconLabelSizeFactor.firstCached(prefs2),
            enableIconTextFolder = prefs2.showIconLabelsOnHomeScreenFolder.firstCached(prefs2),
            iconFolderTextSizeFactor = prefs2.homeIconLabelFolderSizeFactor.firstCached(prefs2),
            enableAllAppsIconText = prefs2.showIconLabelsInDrawer.firstCached(prefs2),
            allAppsIconTextSizeFactor = prefs2.drawerIconLabelSizeFactor.firstCached(prefs2),
        )

        constructor(
            enableIconText: Boolean,
            iconTextSizeFactor: Float,
            enableIconTextFolder: Boolean,
            iconFolderTextSizeFactor: Float,
            enableAllAppsIconText: Boolean,
            allAppsIconTextSizeFactor: Float,
        ) : this(
            iconTextSizeFactor = if (enableIconText) iconTextSizeFactor else 0f,
            allAppsIconTextSizeFactor = if (enableAllAppsIconText) allAppsIconTextSizeFactor else 0f,
            iconFolderTextSizeFactor = if (enableIconTextFolder) iconFolderTextSizeFactor else 0f,
        )
    }

    companion object {
        /**
         * How many dock slots the database keeps on a foldable, or -1 to keep the grid's own count.
         *
         * Unfolded, the device reports [InvariantDeviceProfile.TYPE_MULTI_DISPLAY] and the database
         * holds the unfolded dock. Folded, [app.lawnchair.util.LawnchairWindowManagerProxy] only
         * reports the cover screen, so the device type drops to [InvariantDeviceProfile.TYPE_PHONE]
         * and the database would shrink to the folded count. The loader then deletes every dock item
         * past that count ("position out of bounds"), so an app put in the fifth dock slot while
         * unfolded was gone after one fold. A hinged phone therefore keeps the unfolded count; the
         * folded dock still shows only its own columns.
         */
        @JvmStatic
        fun foldableDatabaseHotseatIcons(
            deviceType: Int,
            hasHinge: Boolean,
            foldedColumns: Int,
            unfoldedColumns: Int,
        ): Int = when (deviceType) {
            InvariantDeviceProfile.TYPE_MULTI_DISPLAY -> unfoldedColumns
            InvariantDeviceProfile.TYPE_PHONE -> if (hasHinge && unfoldedColumns > foldedColumns) unfoldedColumns else -1
            else -> -1
        }

        @JvmField
        val INSTANCE = DaggerSingletonObject(LauncherAppComponent::getDPO)

        internal fun normalizeDrawerRows(rows: Int): Int = if (rows <= 0) 0 else rows.coerceIn(4, 10)

        private fun unwrapSandboxContext(context: Context): Context {
            var current = context
            while (current is SandboxContext && current is ContextWrapper) {
                val base = current.baseContext ?: break
                if (base === current) break
                current = base
            }
            return current.applicationContext ?: current
        }

        @JvmStatic
        fun isUserUnlocked(context: Context): Boolean {
            val userManager = context.getSystemService(UserManager::class.java)
            return userManager == null || userManager.isUserUnlocked
        }

        @JvmStatic
        fun defaultGridInfo(defaultGrid: InvariantDeviceProfile.GridOption): DBGridInfo = DBGridInfo(
            numHotseatColumns = defaultGrid.numHotseatIcons,
            numRows = defaultGrid.numRows,
            numColumns = defaultGrid.numColumns,
        )

        @JvmStatic
        fun defaultOptions(defaultGrid: InvariantDeviceProfile.GridOption): Options = Options(
            numAllAppsColumns = defaultGrid.numAllAppsColumns,
            numFolderRows = defaultGrid.numFolderRows.firstOrNull() ?: 3,
            numFolderColumns = defaultGrid.numFolderColumns.firstOrNull() ?: 3,
            iconSizeFactor = 1f,
            allAppsIconSizeFactor = 1f,
            allAppsIconTextSizeFactor = 1f,
            enableTaskbarOnPhone = false,
        )

        @JvmStatic
        fun defaultTextFactors(): TextFactors = TextFactors(
            iconTextSizeFactor = 1f,
            allAppsIconTextSizeFactor = 1f,
            iconFolderTextSizeFactor = 1f,
        )
    }
}
