package com.yuanzhe.kotomo.settings

import android.content.Intent
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.dictionary.DictionaryStore
import com.yuanzhe.kotomo.dictionary.Entry
import com.yuanzhe.kotomo.dictionary.InputWords
import com.yuanzhe.kotomo.dictionary.Lang
import com.yuanzhe.kotomo.dictionary.PackInfo
import com.yuanzhe.kotomo.dictionary.Source
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** G3 exercises the production dictionary screen without downloads or edits to the person's data. */
@RunWith(AndroidJUnit4::class)
class DictionaryCatalogUiTest {
    /** T14/T17 closes the entry form with a single tap while the reading field has the keyboard. */
    @Test fun entryDialogActionsStayAboveTheKeyboard() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val device = UiDevice.getInstance(instrumentation)
        val launch = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_PAGE, MainActivity.PAGE_DICTIONARIES)
        ActivityScenario.launch<MainActivity>(launch).use { scenario ->
            /** Locates the localized action even when the app language differs from the system's. */
            fun label(id: Int): String {
                lateinit var value: String
                scenario.onActivity { value = it.getString(id) }
                return value
            }
            for (id in listOf(R.string.dict_custom, R.string.dict_add, R.string.dict_reading)) {
                checkNotNull(device.wait(Until.findObject(By.text(label(id))), 8_000L)).click()
            }
            assertTrue(device.wait(Until.hasObject(By.clazz("android.widget.EditText").focused(true)), 5_000L))
            device.waitForIdle()
            assertTrue(instrumentation.uiAutomation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD })
            val cancel = By.text(label(R.string.dict_cancel))
            checkNotNull(device.findObject(cancel)).click()
            assertTrue(device.wait(Until.gone(cancel), 4_000L))
            assertTrue(device.hasObject(By.text(label(R.string.dict_words))))
        }
    }

    /** T17 replaces and removes a live Android index while older readers finish their lookups. */
    @Test fun updateAndRemoveWithAnActiveEnglishMapping() = runBlocking(Dispatchers.IO) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val work = Files.createTempDirectory(context.cacheDir.toPath(), "catalog-family-").toFile()
        try {
            val store = DictionaryStore(work.resolve("dict"), work.resolve("rime"))
            val pack = PackInfo("en-wanxiang", mapOf("en" to "Test"), Lang.EN, "domain", "", "", "1", true)
            /** Supplies a local fixture without changing the installed keyboard's dictionaries. */
            fun words(word: String) = sequenceOf(Entry(Lang.EN, word, null, 50, Source.DOWNLOAD))
            /** Reads only English suggestions from the requested generation. */
            fun InputWords.suggestions() = find("cat", "", true, false, false, false, false).map { it.text }
            assertTrue(store.install(pack, words("catalog")))
            val before = store.inputWords()
            assertEquals(listOf("catalog"), before.suggestions())
            assertTrue(store.install(pack.copy(version = "2"), words("category"), replacing = store.state.value.packs.single().meta))
            val updated = store.inputWords()
            assertEquals(listOf("category"), updated.suggestions())
            assertTrue(store.uninstallFamily("wanxiang"))
            assertTrue(store.state.value.packs.isEmpty())
            assertTrue(store.inputWords().suggestions().isEmpty())
            assertEquals(listOf("catalog"), before.suggestions())
            assertEquals(listOf("category"), updated.suggestions())
        } finally {
            work.deleteRecursively()
        }
    }

    /** G3 drills into a filtered family and checks independent language filters and return navigation. */
    @Test fun familySearchAndBackKeepTheFilter() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val device = UiDevice.getInstance(instrumentation)
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(MainActivity.EXTRA_PAGE, MainActivity.PAGE_DICTIONARIES)
        ActivityScenario.launch<MainActivity>(intent).use {
            /** Finds localized controls by their actual accessibility labels. */
            fun control(label: Int) = checkNotNull(device.wait(Until.findObject(By.text(context.getString(label))), 8000L))
            control(R.string.dict_online).click()
            // The decorative search label and the editable field are distinct accessibility nodes.
            val search = By.clazz("android.widget.EditText").pkg(context.packageName)
            val input = checkNotNull(device.wait(Until.findObject(search), 8000L))
            val term = context.getString(R.string.catalog_wanxiang)
            input.text = term
            assertTrue(device.wait(Until.hasObject(By.clazz("android.widget.EditText").text(term)), 8000L))
            control(R.string.mode_japanese).click()
            control(R.string.catalog_no_results)
            control(R.string.mode_english).click()
            checkNotNull(device.wait(Until.findObject(By.clazz("android.widget.TextView").text(term)), 8000L)).click()
            control(R.string.packs_details)
            checkNotNull(device.wait(Until.findObject(By.desc(context.getString(R.string.nav_back))), 8000L)).click()
            assertTrue(device.wait(Until.hasObject(By.clazz("android.widget.TextView").text(term)), 8000L))
            assertEquals(term, checkNotNull(device.wait(Until.findObject(search), 8000L)).text)
        }
    }
}
