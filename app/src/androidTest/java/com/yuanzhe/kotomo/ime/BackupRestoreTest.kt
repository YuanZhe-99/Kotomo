package com.yuanzhe.kotomo.ime

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanzhe.kotomo.backup.BackupFormat
import com.yuanzhe.kotomo.backup.BackupModule
import com.yuanzhe.kotomo.backup.Backups
import com.yuanzhe.kotomo.settings.ColorRole
import com.yuanzhe.kotomo.settings.SettingsStore
import com.yuanzhe.kotomo.settings.Theme
import com.yuanzhe.kotomo.settings.ThemeLibrary
import com.yuanzhe.kotomo.settings.ThemeLibraryData
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Backs up, changes, restores and undoes on the device (T19, PLAN §11.6): the settings and theme
 * come back from a sealed backup, a part changed after the backup is flagged as newer, and Undo
 * brings the changed data back.
 * Notes: puts the settings and theme back afterwards; nothing typed is involved.
 */
@RunWith(AndroidJUnit4::class)
class BackupRestoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = SettingsStore.get(context)
    private val backups = Backups(context)

    /** T14-theme verifies both pictures survive orphan cleanup, backup, restore and undo. */
    @Test fun backupIncludesInactiveThemePictures() = runBlocking {
        val library = ThemeLibrary.get(context)
        val before = library.snapshot()
        val names = mutableListOf<String>()
        try {
            for (color in listOf(android.graphics.Color.RED, android.graphics.Color.BLUE)) {
                val bitmap = android.graphics.Bitmap.createBitmap(2, 2, android.graphics.Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(color)
                val png = java.io.ByteArrayOutputStream().use { out ->
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                    out.toByteArray()
                }
                names += library.addImage(png)
            }
            library.update { it.copy(automatic = false, light = Theme(image = names.first()), dark = Theme(image = names.last())) }
            library.dropUnused(store.currentTheme())
            val modules = setOf(BackupModule.THEMES)
            val content = backups.collect(modules)
            for (name in names) assertTrue(content.files.containsKey("themes/images/$name"))
            library.update { ThemeLibraryData(automatic = true) }
            names.forEach { File(library.images, it).delete() }
            assertEquals(modules, backups.restore(content, modules))
            val restored = library.snapshot()
            assertFalse(restored.automatic)
            assertEquals(names, listOf(restored.light?.image, restored.dark?.image))
            for (name in names) assertTrue(File(library.images, name).isFile)
            assertTrue(backups.undo())
            assertTrue(library.snapshot().automatic)
        } finally {
            library.update { before }
            names.forEach { File(library.images, it).delete() }
        }
    }

    @Test
    fun backupRestoresAndUndoes() = runBlocking {
        val settingsBefore = store.current
        val themeBefore = store.themeFlow.value ?: Theme()
        try {
            store.update { it.copy(incognito = false) }
            store.updateTheme { it.copy(colors = mapOf(ColorRole.KEY to 0xFF123456.toInt())) }
            val sealed = BackupFormat.pack(backups.collect(setOf(BackupModule.SETTINGS, BackupModule.THEMES)), "a long password".toCharArray())
            Thread.sleep(1_100)
            store.update { it.copy(incognito = true) }
            store.updateTheme { it.copy(colors = emptyMap()) }
            val content = BackupFormat.unpack(sealed, "a long password".toCharArray())
            // The data changed after the backup: the preview says this device is newer.
            assertTrue(backups.preview(content).all { it.deviceIsNewer })
            assertEquals(setOf(BackupModule.SETTINGS, BackupModule.THEMES), backups.restore(content, setOf(BackupModule.SETTINGS, BackupModule.THEMES)))
            Thread.sleep(500)
            assertFalse(store.current.incognito)
            assertEquals(0xFF123456.toInt(), store.themeFlow.value?.colors?.get(ColorRole.KEY))
            assertTrue(backups.undo())
            Thread.sleep(500)
            assertTrue(store.current.incognito)
            assertTrue(store.themeFlow.value?.colors.orEmpty().isEmpty())
            assertFalse(backups.canUndo())
        } finally {
            store.update { settingsBefore }
            store.updateTheme { themeBefore }
        }
    }
}
