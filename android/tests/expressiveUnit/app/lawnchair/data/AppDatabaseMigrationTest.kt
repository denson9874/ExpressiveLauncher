/*
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

package app.lawnchair.data

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = Application::class)
class AppDatabaseMigrationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        resetDatabaseSingleton()
        context.deleteDatabase(DB_NAME)
    }

    @After
    fun tearDown() {
        resetDatabaseSingleton()
        context.deleteDatabase(DB_NAME)
    }

    private fun resetDatabaseSingleton() {
        val instanceField = AppDatabase.INSTANCE.javaClass.getDeclaredField("mValue")
        instanceField.isAccessible = true
        val existing = instanceField.get(AppDatabase.INSTANCE) as? AppDatabase
        existing?.close()
        instanceField.set(AppDatabase.INSTANCE, null)
    }

    @Test
    fun opensExistingVersion4DatabaseFrom531WithoutDowngradeCrash() {
        val dbFile = context.getDatabasePath(DB_NAME)
        dbFile.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `IconOverride` (`target` TEXT NOT NULL, " +
                    "`packPackageName` TEXT NOT NULL, `drawableName` TEXT NOT NULL, " +
                    "`label` TEXT NOT NULL, `type` TEXT NOT NULL, PRIMARY KEY(`target`))",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `Wallpapers` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`imagePath` TEXT NOT NULL, `rank` INTEGER NOT NULL, " +
                    "`timestamp` INTEGER NOT NULL, `checksum` TEXT)",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `Folders` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`title` TEXT NOT NULL, `hide` INTEGER NOT NULL, " +
                    "`rank` INTEGER NOT NULL, `timestamp` INTEGER NOT NULL)",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `FolderItems` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`folderId` INTEGER NOT NULL, `rank` INTEGER NOT NULL, " +
                    "`item_info` TEXT, `timestamp` INTEGER NOT NULL, " +
                    "FOREIGN KEY(`folderId`) REFERENCES `Folders`(`id`) ON UPDATE CASCADE ON DELETE CASCADE )",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_FolderItems_folderId` ON `FolderItems` (`folderId`)",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `FolderWidgetStyles` (`folderId` INTEGER NOT NULL, " +
                    "`columns` INTEGER, `showLabels` INTEGER NOT NULL, `showHeader` INTEGER NOT NULL, " +
                    "`showNameBelow` INTEGER NOT NULL, `backgroundColor` INTEGER, " +
                    "`backgroundOpacity` REAL, `cornerRadiusPx` REAL, `iconScale` REAL, " +
                    "PRIMARY KEY(`folderId`))",
            )
            db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            db.execSQL(
                "INSERT OR REPLACE INTO room_master_table (id,identity_hash) " +
                    "VALUES(42, '25b215a6f2b2dc81b4eef744f95a7991')",
            )
            db.execSQL(
                "INSERT INTO `FolderWidgetStyles` (`folderId`, `columns`, `showLabels`, `showHeader`, " +
                    "`showNameBelow`, `backgroundColor`, `backgroundOpacity`, `cornerRadiusPx`, `iconScale`) " +
                    "VALUES (7, 3, 1, 1, 0, NULL, 0.8, 24.0, 1.0)",
            )
            db.version = 4
        }

        // Upgrading from 5.3.1 (AppDatabase v4) must never throw Room onDowngrade(4 -> 3).
        val appDb = AppDatabase.INSTANCE.get(context)
        val sqlite = appDb.openHelper.writableDatabase
        assertThat(sqlite.version).isEqualTo(4)
        sqlite.query("SELECT folderId, columns FROM FolderWidgetStyles WHERE folderId = 7").use { c ->
            assertThat(c.moveToFirst()).isTrue()
            assertThat(c.getInt(0)).isEqualTo(7)
            assertThat(c.getInt(1)).isEqualTo(3)
        }
    }

    @Test
    fun migratesVersion3DatabaseToVersion4PreservingExistingData() {
        val dbFile = context.getDatabasePath(DB_NAME)
        dbFile.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `IconOverride` (`target` TEXT NOT NULL, " +
                    "`packPackageName` TEXT NOT NULL, `drawableName` TEXT NOT NULL, " +
                    "`label` TEXT NOT NULL, `type` TEXT NOT NULL, PRIMARY KEY(`target`))",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `Wallpapers` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`imagePath` TEXT NOT NULL, `rank` INTEGER NOT NULL, " +
                    "`timestamp` INTEGER NOT NULL, `checksum` TEXT)",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `Folders` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`title` TEXT NOT NULL, `hide` INTEGER NOT NULL, " +
                    "`rank` INTEGER NOT NULL, `timestamp` INTEGER NOT NULL)",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `FolderItems` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`folderId` INTEGER NOT NULL, `rank` INTEGER NOT NULL, " +
                    "`item_info` TEXT, `timestamp` INTEGER NOT NULL, " +
                    "FOREIGN KEY(`folderId`) REFERENCES `Folders`(`id`) ON UPDATE CASCADE ON DELETE CASCADE )",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_FolderItems_folderId` ON `FolderItems` (`folderId`)",
            )
            db.execSQL(
                "INSERT INTO `Folders` (`id`, `title`, `hide`, `rank`, `timestamp`) " +
                    "VALUES (1, 'Utilities', 0, 0, 1000)",
            )
            db.version = 3
        }

        val appDb = AppDatabase.INSTANCE.get(context)
        val sqlite = appDb.openHelper.writableDatabase
        assertThat(sqlite.version).isEqualTo(4)

        sqlite.query("SELECT title FROM Folders WHERE id = 1").use { c ->
            assertThat(c.moveToFirst()).isTrue()
            assertThat(c.getString(0)).isEqualTo("Utilities")
        }

        val columns = mutableSetOf<String>()
        sqlite.query("PRAGMA table_info(`FolderWidgetStyles`)").use { c ->
            val nameIdx = c.getColumnIndex("name")
            while (c.moveToNext()) {
                columns.add(c.getString(nameIdx))
            }
        }
        assertThat(columns).containsAtLeast(
            "folderId",
            "columns",
            "showLabels",
            "showHeader",
            "showNameBelow",
            "backgroundColor",
            "backgroundOpacity",
            "cornerRadiusPx",
            "iconScale",
        )
    }

    companion object {
        private const val DB_NAME = "preferences"
    }
}
