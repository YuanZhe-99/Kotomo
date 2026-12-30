package com.yuanzhe.kotomo.ai

import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.fieldtest.FieldTestActivity
import com.yuanzhe.kotomo.ime.KeyboardMemory
import com.yuanzhe.kotomo.ime.Mode
import com.yuanzhe.kotomo.ime.Tool
import com.yuanzhe.kotomo.settings.KotomoTheme
import com.yuanzhe.kotomo.settings.MainActivity
import com.yuanzhe.kotomo.settings.SettingsStore
import com.google.mlkit.genai.common.GenAiException
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** T18 checks both foreground screens on synthetic input. Optional AICore probes never download a model. */
@RunWith(AndroidJUnit4::class)
class AiDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val args = InstrumentationRegistry.getArguments()
    private val wait = 8_000L
    private val source = "下周五的会想改到下午三点，你看方便吗，方便的话回我一下。"
    private val word = AiExplainRequest("木漏れ日", "こもれび", "名詞", "窓から差し込む木漏れ日がまぶしい。", AiLanguage.ZH_CN)

    /** T18 renders only public examples, through the same screens, callbacks and formatting as the activity. */
    @Test fun previewAndTransfer() {
        val writing = AiRequest(context.packageName, 1, source, 0, source.length, AiLanguage.ZH_CN)
        val first = checkNotNull(writingOutput(source, "想将下周五的会议调整至**下午三点**，请问您是否方便？\n\n如时间合适，**烦请回复确认**。谢谢！", writing.language))
        val second = checkNotNull(writingOutput(source, "下周五的会改到下午三点，您方便吗？请回复确认。", writing.language))
        val meaning = checkNotNull(explanationOutput("## 在这句话里\n指阳光**穿过枝叶间隙**洒下来的样子。这里说的是树叶间透下的阳光有些晃眼。\n\n## 用法与语感\n常用于描写林间或树下的光影，带有柔和、安静的感觉。\n\n## 例句\n> 木漏れ日の差す小道を歩いた。\n> 我们走在洒满斑驳阳光的小路上。"))
        assertTrue(first.safe && second.safe && meaning.safe)
        val copied = AtomicReference<String>()
        val replaced = AtomicReference<String>()
        val appearance = args.getString("appearance")?.toInt() ?: 0
        val capture = args.getString("capture") == "true"
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            for (explain in listOf(false, true)) {
                lateinit var title: String
                scenario.onActivity { activity ->
                    title = activity.getString(if (explain) R.string.ai_explain_title else R.string.ai_title)
                    WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
                        isAppearanceLightStatusBars = appearance != 2
                        isAppearanceLightNavigationBars = appearance != 2
                    }
                    activity.setContent {
                        KotomoTheme(true, appearance, {}) {
                            if (explain) {
                                AiExplainScreen(word, word.outputLanguage, AiState.Done(listOf(meaning)), {}, {}, {}, {}, copied::set, {})
                            } else {
                                AiScreen(writing, writing.language, AiAction.PROFESSIONAL, AiState.Done(listOf(first, second)),
                                    {}, {}, {}, {}, {}, copied::set, replaced::set, {})
                            }
                        }
                    }
                }
                device.waitForIdle()
                if (capture) {
                    // A completed answer scrolls into view. The title also scrolls in short windows.
                    // The scroll node is replaced when swapping the two Compose pages. Use the
                    // center of the current viewport to avoid holding that node across frames.
                    check(device.currentPackageName == context.packageName)
                    val x = device.displayWidth / 2
                    val top = device.displayHeight / 4
                    val bottom = device.displayHeight * 7 / 10
                    repeat(3) { device.swipe(x, top, x, bottom, 15) }
                    device.waitForIdle()
                    check(device.wait(Until.hasObject(By.text(title)), wait)) { "AI title missing after scrolling to the source" }
                    val page = if (explain) "explain" else "write"
                    captureExample(page)
                    if (args.getString("captureEnd") == "true") {
                        repeat(3) { device.swipe(x, bottom, x, top, 15) }
                        device.waitForIdle()
                        val action = if (explain) R.string.ai_explain_copy else R.string.ai_replace_original
                        scenario.onActivity { title = it.getString(action) }
                        check(device.wait(Until.hasObject(By.text(title)), wait)) { "Transfer button unreachable" }
                        captureExample("$page-end")
                    }
                    continue
                }
                check(device.wait(Until.hasObject(By.text(title)), wait)) { "AI title missing" }
                val replace = By.text(context.getString(R.string.ai_replace_original))
                if (explain) {
                    assertFalse(device.hasObject(replace))
                    checkNotNull(device.wait(Until.findObject(By.text(context.getString(R.string.ai_explain_copy))), wait)).click()
                    device.waitForIdle()
                    assertTrue(copied.get() == meaning.plain && "**" !in meaning.plain && "木漏れ日" in meaning.plain)
                } else {
                    checkNotNull(device.wait(Until.findObject(By.text(context.getString(R.string.ai_copy))), wait)).click()
                    device.waitForIdle()
                    assertTrue(copied.get() == first.plain && "**" !in first.plain && replaced.get() == null)
                    checkNotNull(device.wait(Until.findObject(By.desc(context.getString(R.string.ai_next))), wait)).click()
                    device.waitForIdle()
                    checkNotNull(device.findObject(replace)).click()
                    device.waitForIdle()
                    assertTrue(replaced.get() == second.plain)
                }
            }
        }
    }

    /** Saves the synthetic preview only during an explicit screenshot run on the test emulator. */
    private fun captureExample(page: String) {
        check(device.currentPackageName == context.packageName)
        val image = instrumentation.uiAutomation.takeScreenshot()
        try {
            File(context.cacheDir, "$page.png").outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { image.recycle() }
    }

    /** T18 verifies the Chinese toolbar entry, manual language selection and optional no-model recovery. */
    @Test fun openChineseSelectionAndCancel() {
        val store = SettingsStore.get(context)
        val before = runBlocking { store.loaded.filterNotNull().first() }
        val memory = KeyboardMemory.get(context)
        val original = memory.current
        val originalText = "（$source）"
        try {
            memory.update { it.withApp(context.packageName) { entry -> entry.copy(pinned = Mode.CHINESE) } }
            runBlocking {
                store.update {
                    it.copy(ai = it.ai.copy(enabled = true), incognito = false,
                        toolOrder = listOf(Tool.AI) + (Tool.configurable - Tool.AI), hiddenTools = Tool.configurable.toSet() - Tool.AI,
                        clipboard = it.clipboard.copy(history = false, quickPaste = false))
                }
                withTimeout(wait) { store.flow.first { it.ai.enabled && it.toolOrder.first() == Tool.AI } }
            }
            val intent = Intent(context, FieldTestActivity::class.java)
                .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
                .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
            ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                scenario.onActivity { activity ->
                    val field = activity.findViewById<EditText>(FieldTestActivity.FIELD_ID)
                    field.requestFocus()
                    WindowCompat.getInsetsController(activity.window, field).show(WindowInsetsCompat.Type.ime())
                }
                check(device.wait(Until.hasObject(By.desc("q")), 15_000L)) { "The test keyboard did not open" }
                scenario.onActivity { activity ->
                    activity.findViewById<EditText>(FieldTestActivity.FIELD_ID).apply {
                        setText(originalText)
                        setSelection(1, originalText.length - 1)
                    }
                }
                device.waitForIdle()
                val q = checkNotNull(device.findObject(By.desc("q"))).visibleBounds
                val res = context.resources
                val y = q.top - res.getDimensionPixelSize(R.dimen.kb_pad_top) - res.getDimensionPixelSize(R.dimen.bar_height) / 2
                val pad = res.getDimensionPixelSize(R.dimen.toolbar_pad) + res.getDimensionPixelSize(R.dimen.toolbar_button) / 2
                device.click(device.displayWidth - pad, y)
                check(device.wait(Until.hasObject(By.text(source)), wait)) { "Expected a selected passage only" }
                if (args.getString("expectNoNano") == "true") {
                    checkNotNull(device.findObject(By.text(context.getString(R.string.ai_action_proofread)))).click()
                    val unavailable = By.text(context.getString(R.string.ai_fail_unavailable))
                    check(device.wait(Until.hasObject(unavailable), wait)) { "Missing unavailable-device guidance" }
                    assertFalse(device.hasObject(By.text(context.getString(R.string.ai_download))))
                    assertFalse(device.hasObject(By.text(context.getString(R.string.ai_replace_original))))
                }
                checkNotNull(device.findObject(By.desc(context.getString(R.string.ai_language)))).click()
                checkNotNull(device.wait(Until.findObject(By.text(context.getString(R.string.ai_explain_lang_ja))), wait)).click()
                device.waitForIdle()
                assertFalse(device.hasObject(By.text(context.getString(R.string.ai_replace_original))))
                device.pressBack()
                check(device.wait(Until.hasObject(By.desc("q")), wait))
                scenario.onActivity { assertTrue(it.findViewById<EditText>(FieldTestActivity.FIELD_ID).text.toString() == originalText) }
                instrumentation.runOnMainSync { check(AiHandoff.request == null && AiHandoff.result == null) }
            }
        } finally {
            memory.update { original }
            runBlocking { store.update { before } }
        }
    }

    /** S7 probes real foreground inference on explicitly selected devices, reporting only counts and outcomes. */
    @Test fun liveModel() {
        assumeTrue("Requires explicit on-device model testing", args.getString("liveNano") == "true")
        val store = SettingsStore.get(context)
        val before = runBlocking { store.loaded.filterNotNull().first() }
        /** Sends only the stage name, status and aggregate counts to the test harness. */
        fun report(stage: String, status: String) = instrumentation.sendStatus(0, Bundle().apply {
            putString("kotomo.nano.$stage", status)
        })
        try {
            runBlocking { store.update { it.copy(ai = it.ai.copy(enabled = true)) } }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                val deadline = SystemClock.uptimeMillis() + 15_000L
                var focused = false
                do {
                    scenario.onActivity { focused = it.hasWindowFocus() }
                    if (!focused) SystemClock.sleep(100)
                } while (!focused && SystemClock.uptimeMillis() < deadline)
                check(focused) { "The foreground model test needs a focused, unlocked activity" }
                runBlocking {
                    val failures = mutableListOf<String>()
                    /** Keeps independent probes running if a device lacks a single model or quota. */
                    suspend fun probe(name: String, run: suspend () -> Boolean) {
                        try {
                            val ok = withTimeout(90_000) { run() }
                            report(name, if (ok) "PASS" else "INVALID")
                            if (!ok) failures += name
                        } catch (e: Exception) {
                            val code = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<GenAiException>().firstOrNull()?.errorCode
                            val stage = (e as? AiException)?.failure?.name ?: e.javaClass.simpleName
                            report(name, "$stage sdk=$code cause=${e.cause?.javaClass?.simpleName}")
                            failures += name
                        }
                    }
                    GenAiPrompt().use { client ->
                        val status = client.status()
                        report("prompt", status.name)
                        if (status == AiStatus.AVAILABLE) {
                            val foreground = { device.currentPackageName == context.packageName }
                            val samples = listOf(
                                AiLanguage.ZH_CN to "明天下午3点不能参加 API 会议，麻烦告诉小林。",
                                AiLanguage.ZH_TW to "明天下午3點不能參加 API 會議，麻煩告訴小林。",
                            )
                            for ((language, text) in samples) probe(language.name) {
                                client.write(AiAction.PROFESSIONAL, text, language, foreground).any {
                                    "3" in it.plain && "API" in it.plain && "小林" in it.plain && "不" in it.plain
                                }
                            }
                            probe("proofread") {
                                val text = "我以經收到你寄來的包裹，非常感謝你的幫忙。。"
                                client.write(AiAction.PROOFREAD, text, AiLanguage.ZH_TW, foreground).any {
                                    "包裹" in it.plain && "。。" !in it.plain
                                }
                            }
                            probe("rephrase") {
                                val text = "我想请教一下，怎么才能让这个问题不再出现？\n目前的做法是重新打开应用，但每次都这样有点麻烦。"
                                client.write(AiAction.REPHRASE, text, AiLanguage.ZH_CN, foreground).any {
                                    it.plain.lines().size == 2 && "不" in it.plain
                                }
                            }
                            probe("friendly") {
                                val text = "上週借你的那本《小王子》我看完了，明天帶去還你，謝謝！"
                                client.write(AiAction.FRIENDLY, text, AiLanguage.ZH_TW, foreground).any { "《小王子》" in it.plain }
                            }
                            probe("longer") {
                                val text = "我准备把旧手机送给家人，所以想先备份照片。"
                                client.write(AiAction.ELABORATE, text, AiLanguage.ZH_CN, foreground).any {
                                    it.plain.length > text.length && "照片" in it.plain
                                }
                            }
                            probe("shorter") {
                                val text = "這份調查問卷的填寫時間大概需要花費五分鐘左右的時間。"
                                client.write(AiAction.SHORTEN, text, AiLanguage.ZH_TW, foreground).any {
                                    it.plain.length < text.length && "五分" in it.plain
                                }
                            }
                            probe("explain") {
                                val result = explanationOutput(client.explain(word, foreground))
                                result != null && result.safe && result.plain.any { it in 'あ'..'ん' } &&
                                    result.plain.any { it in '一'..'龥' } && "**" !in result.plain
                            }
                        } else failures += "prompt"
                    }
                    for ((language, op, text) in listOf(
                        Triple(AiLanguage.ENGLISH, AiAction.PROOFREAD, "I has went to the store yesterday."),
                        Triple(AiLanguage.JAPANESE, AiAction.PROFESSIONAL, "明日の会議に来てくれる？"),
                    )) probe(language.name) {
                        GenAi(context, language).use { client ->
                            val status = client.status(op)
                            report("${language.name}.status", status.name)
                            status == AiStatus.AVAILABLE && writingSuggestions(text, client.run(op, text), language).isNotEmpty()
                        }
                    }
                    check(failures.isEmpty()) { "Unavailable or invalid model outputs for $failures" }
                }
            }
        } finally { runBlocking { store.update { before } } }
    }
}
