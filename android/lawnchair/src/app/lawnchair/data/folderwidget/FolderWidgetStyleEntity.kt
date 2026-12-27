package app.lawnchair.data.folderwidget

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "FolderWidgetStyles")
data class FolderWidgetStyleEntity(
    @PrimaryKey val folderId: Int,
    val columns: Int?,
    val showLabels: Boolean,
    val showHeader: Boolean,
    val showNameBelow: Boolean,
    val backgroundColor: Int?,
    val backgroundOpacity: Float?,
    val cornerRadiusPx: Float?,
    val iconScale: Float?,
)
