package com.yuanzhe.kotomo.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.Formatter.formatShortFileSize
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.dictionary.Dictionaries
import com.yuanzhe.kotomo.dictionary.DictionaryStore
import com.yuanzhe.kotomo.dictionary.DictionaryUpdates
import com.yuanzhe.kotomo.dictionary.UpdateOptions
import com.yuanzhe.kotomo.dictionary.Entry
import com.yuanzhe.kotomo.dictionary.Format
import com.yuanzhe.kotomo.dictionary.Formats
import com.yuanzhe.kotomo.dictionary.ImportException
import com.yuanzhe.kotomo.dictionary.ImportPreview
import com.yuanzhe.kotomo.dictionary.Lang
import com.yuanzhe.kotomo.dictionary.DictionaryDownloads
import com.yuanzhe.kotomo.dictionary.DictionarySource
import com.yuanzhe.kotomo.dictionary.DownloadProblem
import com.yuanzhe.kotomo.dictionary.InstalledPack
import com.yuanzhe.kotomo.dictionary.JpRefDownloads
import com.yuanzhe.kotomo.dictionary.JpRefMeta
import com.yuanzhe.kotomo.dictionary.JpRefProblem
import com.yuanzhe.kotomo.dictionary.JpRefSource
import com.yuanzhe.kotomo.dictionary.JpRefSources
import com.yuanzhe.kotomo.dictionary.JpRefStore
import com.yuanzhe.kotomo.dictionary.Progress
import com.yuanzhe.kotomo.dictionary.Sources
import com.yuanzhe.kotomo.dictionary.Problem
import com.yuanzhe.kotomo.dictionary.Protection
import com.yuanzhe.kotomo.dictionary.SealException
import com.yuanzhe.kotomo.dictionary.SealProblem
import com.yuanzhe.kotomo.dictionary.Readings
import com.yuanzhe.kotomo.dictionary.Source
import com.yuanzhe.kotomo.dictionary.Weights
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Holds what the dictionaries page is in the middle of: the search, the word being edited, the
 * import waiting for confirmation (with what to do with conflicts), the export format, the source
 * waiting for the download notice and the last message.
 *
 * Notes: one instance per visit of the page, kept in [visit] while the activity is only rebuilt
 * (dark mode, rotation, PLAN §10.5 gap found in Q3) and dropped when the page is left.
 */
private class DictionaryUi {
    var tab by androidx.compose.runtime.mutableIntStateOf(0)
    var filter by mutableStateOf<Lang?>(null)
    var sort by androidx.compose.runtime.mutableIntStateOf(0)
    var search by mutableStateOf("")
    var settings by mutableStateOf(false)
    var remove by mutableStateOf<String?>(null)
    var replaceEdition by mutableStateOf<String?>(null)
    var details by mutableStateOf<String?>(null)
    var query by mutableStateOf("")
    /** The word in the editor: null when closed; an entry with an empty text to add one. */
    var editing by mutableStateOf<Entry?>(null)
    /** Whether the editor was opened on an existing entry (which it replaces). */
    var editingExisting by mutableStateOf(false)
    var pending by mutableStateOf<PendingImport?>(null)
    /** Whether an import replaces the entries it conflicts with. */
    var replace by mutableStateOf(false)
    var exportFormat by mutableStateOf(Format.TSV)
    /** The source whose download waits for the notice to be accepted. */
    var notice by mutableStateOf<String?>(null)
    var message by mutableStateOf<String?>(null)
    /** The password dialog open, or null. */
    var password by mutableStateOf<PasswordMode?>(null)
    /** A picked file that is encrypted, waiting for its password. */
    var sealed by mutableStateOf<ByteArray?>(null)

    companion object {
        /** The current visit's state; survives the activity being rebuilt, not leaving the page. */
        var visit: DictionaryUi? = null
    }
}

/** What the password dialog is for: protecting the words, unlocking them, opening an encrypted file. */
private enum class PasswordMode { PROTECT, UNLOCK, OPEN }

/** A file read and checked, waiting for the person to confirm it. */
private data class PendingImport(
    val bytes: ByteArray,
    val format: Format,
    val lang: Lang,
    val generated: Boolean,
    val preview: ImportPreview?,
    val failure: Problem?,
)

/**
 * Draws the Dictionaries page (PLAN §10.5): the sources and their switches, the person's words
 * (search, add, edit, delete), import with a preview and confirmation, export, rollback, the
 * dictionaries that can be downloaded from their sources, and the LLM prompt.
 * Notes: the state lives in [DictionaryStore]; every change goes through it on the IO dispatcher.
 */
@Composable
internal fun DictionariesPage() {
    val context = LocalContext.current
    val store = remember { DictionaryStore.get(context) }
    val d by store.state.collectAsState()
    val ui = remember { DictionaryUi.visit ?: DictionaryUi().also { DictionaryUi.visit = it } }
    val activity = context as? android.app.Activity
    DisposableEffect(Unit) {
        onDispose { if (activity?.isChangingConfigurations != true) DictionaryUi.visit = null }
    }
    LaunchedEffect(d.updates, d.onlineAccepted, d.generation > 0) {
        if (d.generation > 0) DictionaryUpdates.schedule(context, d)
    }
    val jpStore = remember { JpRefStore.get(context) }
    val jp by jpStore.state.collectAsState()
    val scope = rememberCoroutineScope()
    val language = stringResource(R.string.dict_title_language)
    Choice(listOf(stringResource(R.string.packs_installed), stringResource(R.string.dict_online), stringResource(R.string.dict_custom)), ui.tab) {
        ui.tab = it; ui.filter = null; ui.search = ""; ui.message = null
    }
    if (d.readOnly) Section(null) { Inset { Note(stringResource(R.string.dict_read_only)) } }
    ui.message?.let { Section(null) { Inset { Text(it, style = MaterialTheme.typography.bodyMedium) } } }
    if (ui.tab == 2) {
        ProtectionSection(d, store, ui)
        if (d.locked) Section(null) { Inset { Note(stringResource(R.string.dict_protect_locked)) } }
        else {
            WordsSection(d, ui)
            ImportSection(d, store, ui)
            ExportSection(d, ui)
        }
        PromptSection()
    } else {
        if (ui.tab == 0) {
            UpdateCard(d, store, ui, jp.packs)
        }
        Section(null) {
            Inset {
                OutlinedTextField(ui.search, { ui.search = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium, label = { Text(stringResource(R.string.dict_search)) })
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.settings_group_gap))) {
                    for (lang in listOf(null) + Lang.entries) FilterChip(ui.filter == lang, { ui.filter = lang },
                        { Text(stringResource(lang?.label ?: R.string.packs_all)) })
                }
                if (ui.tab == 0 && d.packs.size > 1) Choice(listOf(stringResource(R.string.packs_sort_language),
                    stringResource(R.string.packs_sort_size), stringResource(R.string.packs_sort_enabled)), ui.sort) { ui.sort = it }
            }
        }
        DownloadsSection(d, store, ui)
        if (ui.filter == null || ui.filter == Lang.JA) JpRefDictionariesSection(d, ui)
        if (ui.tab == 0) SourcesSection(d, store)
    }
    ui.remove?.let { id ->
        val title = Sources.of(id)?.title(language) ?: jp.packs.firstOrNull { it.id == id }?.title.orEmpty()
        AlertDialog(onDismissRequest = { ui.remove = null }, title = { Text(stringResource(R.string.dict_pack_remove)) },
            text = { Text(stringResource(R.string.packs_remove_message, title)) },
            confirmButton = { TextButton(onClick = {
                scope.launch {
                    if (jp.packs.any { it.id == id }) jpStore.remove(id) else store.uninstall(id)
                    JpRefDownloads.clear(id)
                    DictionaryDownloads.clear(id)
                    DictionaryUpdates.clear(id)
                    ui.remove = null
                }
            }) { Text(stringResource(R.string.dict_pack_remove)) } },
            dismissButton = { TextButton(onClick = { ui.remove = null }) { Text(stringResource(R.string.dict_cancel)) } })
    }
    ui.replaceEdition?.let { id ->
        val source = JpRefSources.of(id) ?: return@let
        val prior = JpRefSources.of(JpRefSources.alternative(id).orEmpty()) ?: return@let
        AlertDialog(onDismissRequest = { ui.replaceEdition = null }, title = { Text(source.title(language)) },
            text = { Text(stringResource(R.string.packs_replace, prior.title(language))) },
            confirmButton = { TextButton(onClick = {
                ui.replaceEdition = null
                if (d.onlineAccepted >= NOTICE_VERSION) JpRefDownloads.startDownload(context, source, language, jp.packs.firstOrNull { it.id == prior.id }) else ui.notice = id
            }) { Text(stringResource(R.string.dict_download)) } },
            dismissButton = { TextButton(onClick = { ui.replaceEdition = null }) { Text(stringResource(R.string.dict_cancel)) } })
    }
    ui.details?.let { id ->
        val pack = Sources.of(id)
        val reference = JpRefSources.of(id)
        val enabled = id !in d.updates.excluded
        val hosts = (pack?.hosts ?: reference?.hosts).orEmpty().joinToString(", ")
        val license = pack?.license ?: reference?.license.orEmpty()
        val credit = pack?.attribution ?: reference?.attribution.orEmpty()
        val installed = d.packs.firstOrNull { it.meta.id == id }
        val layer = jp.packs.firstOrNull { it.id == id }
        val size = pack?.let { formatShortFileSize(context, it.downloadBytes) } ?: reference?.approxSize.orEmpty().removePrefix("~")
        AlertDialog(onDismissRequest = { ui.details = null }, title = { Text(pack?.title(language) ?: reference?.title(language).orEmpty()) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Note(stringResource(R.string.packs_transfer, size))
                (installed?.bytes ?: layer?.bytes)?.let { Note(stringResource(R.string.packs_space, formatShortFileSize(context, it))) }
                Text(stringResource(R.string.dict_source_from, hosts, license, credit))
                Note(stringResource(if (pack?.checked == false) R.string.dict_source_unchecked else R.string.packs_verified))
                pack?.notice?.let { Note(it) }
                SwitchRow(R.string.packs_auto, R.string.packs_per_pack, enabled) { on -> scope.launch {
                    store.changeOptions { it.copy(excluded = if (on) it.excluded - id else it.excluded + id) }
                } }
            } }, confirmButton = { TextButton(onClick = { ui.details = null }) { Text(stringResource(R.string.nav_back)) } })
    }
    ui.editing?.let { EntryDialog(it, ui.editingExisting, store, ui) }
    ui.notice?.let { id ->
        if (Sources.of(id) != null || JpRefSources.of(id) != null || id in listOf(CHECK, UPDATE, ENABLE)) {
            NoticeDialog(id, store, ui)
        }
    }
}

/** Shows the current update pass, explicit controls and scheduling conditions for installed packs. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UpdateCard(d: Dictionaries, store: DictionaryStore, ui: DictionaryUi, references: List<JpRefMeta>) {
    val context = LocalContext.current
    val status by DictionaryUpdates.state.collectAsState()
    val scope = rememberCoroutineScope()
    val policy = d.updates
    val count = d.packs.size + references.size
    val downloadable = d.packs.isNotEmpty() || references.any { it.sourceKind == "download" }
    val bytes = d.packs.sumOf { it.bytes } + references.sumOf { it.bytes }
    fun edit(block: (UpdateOptions) -> UpdateOptions) { scope.launch { store.changeOptions(edit = block) } }
    Section(stringResource(R.string.packs_summary, count)) {
        Inset {
            if (bytes > 0) Note(stringResource(R.string.packs_space, formatShortFileSize(context, bytes)))
            if (status.checking) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (policy.checked > 0) Note(stringResource(R.string.packs_checked, java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(policy.checked))))
            if (status.failed > 0) Note(stringResource(R.string.packs_failed, status.failed))
            if (status.available.isNotEmpty()) Label(stringResource(R.string.packs_available, status.available.size))
            else if (downloadable && status.checkedAll && status.failed == 0) Label(stringResource(R.string.packs_current))
            FlowRow {
                Button(enabled = !status.checking && downloadable, onClick = {
                    val update = status.available.isNotEmpty()
                    if (d.onlineAccepted < NOTICE_VERSION) ui.notice = if (update) UPDATE else CHECK
                    else DictionaryUpdates.check(context, update)
                }) { Text(stringResource(if (status.available.isEmpty()) R.string.packs_check else R.string.packs_update_all)) }
                TextButton(onClick = { ui.settings = !ui.settings }) { Text(stringResource(R.string.packs_settings)) }
            }
            if (d.onlineAccepted < NOTICE_VERSION && downloadable) TextButton(onClick = { ui.notice = ENABLE }) { Text(stringResource(R.string.dict_notice_title)) }
        }
        if (ui.settings) {
            SwitchRow(R.string.packs_auto, R.string.packs_auto_desc, policy.automatic) { on ->
                if (on && d.onlineAccepted < NOTICE_VERSION) ui.notice = ENABLE else edit { it.copy(automatic = on) }
            }
            Inset { Choice(listOf(stringResource(R.string.packs_daily), stringResource(R.string.packs_three_days), stringResource(R.string.packs_weekly)),
                listOf(1, 3, 7).indexOf(policy.days)) { index -> edit { it.copy(days = listOf(1, 3, 7)[index]) } } }
            SwitchRow(R.string.packs_unmetered, R.string.packs_unmetered_desc, policy.unmetered) { on -> edit { it.copy(unmetered = on) } }
            SwitchRow(R.string.packs_battery, R.string.packs_battery_desc, policy.battery) { on -> edit { it.copy(battery = on) } }
            SwitchRow(R.string.packs_storage, R.string.packs_storage_desc, policy.storage) { on -> edit { it.copy(storage = on) } }
            SwitchRow(R.string.packs_disabled, R.string.packs_disabled_desc, policy.includeDisabled) { on -> edit { it.copy(includeDisabled = on) } }
        }
    }
}

/** Draws the three sources: built-in (always on), the person's own words, the downloaded packs. */
@Composable
private fun SourcesSection(d: Dictionaries, store: DictionaryStore) {
    val scope = rememberCoroutineScope()
    Section(stringResource(R.string.dict_sources)) {
        Column(Modifier.padding(horizontal = dimensionResource(R.dimen.settings_card_pad), vertical = dimensionResource(R.dimen.settings_row_pad))) {
            Text(stringResource(R.string.dict_builtin), style = MaterialTheme.typography.bodyLarge)
            Note(stringResource(R.string.dict_builtin_desc))
        }
        SwitchRow(R.string.dict_custom, R.string.dict_custom_desc, d.customEnabled) { on -> scope.launch { store.setSources(custom = on) } }
        SwitchRow(R.string.dict_downloads, R.string.dict_downloads_desc, d.downloadsEnabled) { on -> scope.launch { store.setSources(downloads = on) } }
    }
}

/** Draws the person's words: the count, the search, the matching words and Add. */
@Composable
private fun WordsSection(d: Dictionaries, ui: DictionaryUi) {
    Section(stringResource(R.string.dict_words)) {
        Inset {
            Note(pluralStringResource(R.plurals.dict_count, d.entries.size, d.entries.size))
            OutlinedTextField(ui.query, { ui.query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.dict_search)) })
        }
        val q = ui.query.trim()
        val matches = d.entries.filter { q.isEmpty() || q in it.text || (it.reading?.replace(" ", "")?.contains(q.replace(" ", "")) == true) }
        if (d.entries.isEmpty()) Inset { Note(stringResource(R.string.dict_none)) }
        matches.take(SHOWN).forEach { e -> EntryRow(e) { ui.editing = e; ui.editingExisting = true } }
        if (matches.size > SHOWN) Inset { Note(pluralStringResource(R.plurals.dict_more, matches.size - SHOWN, matches.size - SHOWN)) }
        Inset {
            OutlinedButton(enabled = !d.readOnly, onClick = {
                ui.editing = Entry(Lang.ZH, "", null, Weights.DEFAULT, Source.MANUAL)
                ui.editingExisting = false
            }) { Text(stringResource(R.string.dict_add)) }
        }
    }
}

/** Draws a word, its reading, language and source. */
@Composable
private fun EntryRow(e: Entry, open: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().heightIn(min = dimensionResource(R.dimen.settings_touch)).clickable(onClick = open)
            .padding(horizontal = dimensionResource(R.dimen.settings_card_pad), vertical = dimensionResource(R.dimen.settings_row_pad) / 2),
    ) {
        Text(if (e.reading == null) e.text else "${e.text}  ${e.reading}", style = MaterialTheme.typography.bodyLarge)
        val details = listOf(stringResource(e.lang.label), stringResource(e.source.label))
        Note(details.joinToString(" · "))
    }
}

/**
 * Edits one word: language, word, reading and priority, checked as they are typed.
 * Side effects: Save stores it (replacing the one opened), Delete removes it.
 */
@Composable
private fun EntryDialog(start: Entry, existing: Boolean, store: DictionaryStore, ui: DictionaryUi) {
    val scope = rememberCoroutineScope()
    // Saved with the activity's state, so an edit in progress survives dark mode and rotation.
    var lang by rememberSaveable(start) { mutableStateOf(start.lang) }
    var text by rememberSaveable(start) { mutableStateOf(start.text) }
    var reading by rememberSaveable(start) { mutableStateOf(start.reading.orEmpty()) }
    var weight by rememberSaveable(start) { mutableFloatStateOf(start.weight.toFloat()) }
    var exists by rememberSaveable(start) { mutableStateOf(false) }
    val (checkedText, textProblem) = Readings.text(text)
    val (checkedReading, readingProblem) = if (checkedText == null) null to null else Readings.reading(lang, checkedText, reading)
    val problem = if (text.isBlank()) null else textProblem ?: readingProblem
    val close = { ui.editing = null }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(if (existing) R.string.dict_edit_title else R.string.dict_add)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.settings_card_gap))) {
                Choice(Lang.entries.map { stringResource(it.label) }, lang.ordinal) { lang = Lang.entries[it] }
                OutlinedTextField(text, { text = it; exists = false }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.dict_text)) })
                if (lang != Lang.EN) {
                    OutlinedTextField(
                        reading, { reading = it; exists = false }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(stringResource(R.string.dict_reading)) },
                        supportingText = { Text(stringResource(if (lang == Lang.ZH) R.string.dict_reading_hint_zh else R.string.dict_reading_hint_ja)) },
                    )
                }
                Label(stringResource(R.string.dict_weight, weight.roundToInt()))
                Slider(weight, { weight = it }, valueRange = 0f..Weights.MAX.toFloat(), steps = Weights.MAX / WEIGHT_STEP - 1)
                problem?.let { Text(stringResource(it.message), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (exists) Text(stringResource(R.string.dict_exists), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = checkedText != null && problem == null, onClick = {
                val entry = Entry(lang, checkedText!!, checkedReading, weight.roundToInt(), Source.MANUAL, if (existing) start.extra else emptyMap())
                scope.launch { if (store.put(entry, if (existing) start else null)) close() else exists = true }
            }) { Text(stringResource(R.string.dict_save)) }
        },
        dismissButton = {
            Row {
                if (existing) TextButton(onClick = { scope.launch { store.delete(start); close() } }) { Text(stringResource(R.string.dict_delete)) }
                TextButton(onClick = close) { Text(stringResource(R.string.dict_cancel)) }
            }
        },
    )
}

/**
 * Draws the import: pick a file, then its preview (counts, the first refused lines) with the
 * language for lines that name none, the LLM switch, what to do with words already there, and
 * Add or Cancel. Nothing is stored before Add.
 */
@Composable
private fun ImportSection(d: Dictionaries, store: DictionaryStore, ui: DictionaryUi) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val added = stringResource(R.string.dict_import_done)
    val unknown = stringResource(R.string.dict_unknown_format)
    val tooBig = stringResource(R.string.dict_too_big)
    // Reads the chosen file off the main thread and checks it; the preview waits for confirmation.
    fun check(p: PendingImport) = scope.launch {
        val checked = withContext(Dispatchers.Default) {
            try {
                p.copy(preview = Formats.preview(Formats.read(p.bytes, p.format, p.lang, p.generated), d.entries), failure = null)
            } catch (e: ImportException) {
                p.copy(preview = null, failure = e.problem)
            }
        }
        ui.pending = checked
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val (name, bytes) = withContext(Dispatchers.IO) { readDocument(context, uri) }
            val format = Format.of(name)
            when {
                bytes == null -> ui.message = tooBig
                Protection.isSealed(bytes) -> {
                    ui.message = null
                    ui.sealed = bytes
                    ui.password = PasswordMode.OPEN
                }
                format == null -> ui.message = unknown
                else -> {
                    ui.message = null
                    check(PendingImport(bytes, format, Lang.ZH, generated = format == Format.JSON, preview = null, failure = null))
                }
            }
        }
    }
    if (ui.password == PasswordMode.OPEN) {
        ui.sealed?.let { bytes ->
            PasswordDialog(PasswordMode.OPEN, close = { ui.password = null; ui.sealed = null }) { pw ->
                // Decrypts with the file's own salt and rounds; the inner format comes from its header.
                val opened = withContext(Dispatchers.Default) {
                    runCatching { Protection.header(bytes).kind to Protection.open(bytes, pw) }
                }
                val (kind, plain) = opened.getOrNull() ?: return@PasswordDialog (opened.exceptionOrNull() as? SealException)?.problem ?: SealProblem.DAMAGED
                val format = Format.entries.firstOrNull { it.extension == kind } ?: return@PasswordDialog SealProblem.DAMAGED
                ui.password = null
                ui.sealed = null
                check(PendingImport(plain, format, Lang.ZH, generated = format == Format.JSON, preview = null, failure = null))
                null
            }
        }
    }
    Section(stringResource(R.string.dict_import)) {
        Inset {
            Note(stringResource(R.string.dict_import_note))
            OutlinedButton(enabled = !d.readOnly, onClick = { pick.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.dict_import_file)) }
        }
        val p = ui.pending ?: return@Section
        Inset {
            if (p.format != Format.RIME) {
                Label(stringResource(R.string.dict_import_language))
                Choice(Lang.entries.map { stringResource(it.label) }, p.lang.ordinal) { check(p.copy(lang = Lang.entries[it])) }
            }
        }
        SwitchRow(R.string.dict_import_llm, R.string.dict_import_llm_desc, p.generated) { on -> check(p.copy(generated = on)) }
        Inset {
            p.failure?.let { Text(stringResource(R.string.dict_import_failed, stringResource(it.message)), color = MaterialTheme.colorScheme.error) }
            val preview = p.preview
            if (preview != null) {
                Text(pluralStringResource(R.plurals.dict_preview, preview.entries.size, preview.entries.size), style = MaterialTheme.typography.bodyLarge)
                if (preview.refused > 0) Note(pluralStringResource(R.plurals.dict_preview_refused, preview.refused, preview.refused))
                preview.firstErrors.forEach { Note(stringResource(R.string.dict_line_error, it.line, stringResource(it.problem.message))) }
                if (preview.duplicates > 0) Note(pluralStringResource(R.plurals.dict_preview_duplicates, preview.duplicates, preview.duplicates))
                if (preview.conflicts > 0) {
                    Note(pluralStringResource(R.plurals.dict_preview_conflicts, preview.conflicts, preview.conflicts))
                    Choice(listOf(stringResource(R.string.dict_conflict_keep), stringResource(R.string.dict_conflict_replace)), if (ui.replace) 1 else 0) { ui.replace = it == 1 }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.settings_group_gap))) {
                Button(enabled = preview != null && preview.entries.isNotEmpty(), onClick = {
                    scope.launch {
                        if (store.import(preview!!, ui.replace)) ui.message = added
                        ui.pending = null
                        ui.replace = false
                    }
                }) { Text(stringResource(R.string.dict_confirm)) }
                OutlinedButton(onClick = { ui.pending = null }) { Text(stringResource(R.string.dict_cancel)) }
            }
        }
    }
}

/**
 * Reads a picked document.
 * Returns: its display name and bytes, or null bytes when it is larger than [MAX_IMPORT] (the
 * file is another app's data: its size is checked while reading, not trusted).
 */
private fun readDocument(context: Context, uri: Uri): Pair<String?, ByteArray?> {
    val name = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
    val bytes = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > MAX_IMPORT) return@use null
            }
            out.toByteArray()
        }
    }.getOrNull()
    return name to bytes
}

/** Draws the export buttons (one per format) and the rollback of the last change. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExportSection(d: Dictionaries, ui: DictionaryUi) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { DictionaryStore.get(context) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = Formats.write(d.entries, ui.exportFormat)
        val format = ui.exportFormat
        scope.launch(Dispatchers.IO) {
            // While protected the export is sealed with the same password (ADR-012).
            val bytes = store.sealExport(text, format) ?: text.toByteArray()
            runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } }
        }
    }
    Section(stringResource(R.string.dict_export)) {
        Inset {
            Note(stringResource(R.string.dict_export_note))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.settings_group_gap))) {
                Format.entries.forEach { f ->
                    OutlinedButton(enabled = d.entries.isNotEmpty(), onClick = {
                        ui.exportFormat = f
                        save.launch("kotomo-dictionary.${f.extension}" + if (d.protected) ".kenc" else "")
                    }) { Text(f.extension.uppercase().removeSuffix(".YAML")) }
                }
            }
            OutlinedButton(enabled = d.canRollBack && !d.readOnly, onClick = { scope.launch { store.rollBack() } }) { Text(stringResource(R.string.dict_rollback)) }
            Note(stringResource(R.string.dict_rollback_desc))
        }
    }
}

/**
 * Draws the dictionaries that can be downloaded (PLAN §10.5, ADR-011): for each source its title,
 * license, authors and hosts, whether a published checksum protects it, and Download (or Update,
 * the previous version kept); while it runs, its progress and Cancel; once installed, its switch,
 * the previous version and Remove.
 * Notes: downloads run in [DictionaryDownloads], outside the page, so they survive the page being
 * rebuilt; the first one waits for the notice ([NoticeDialog]).
 */
@Composable
private fun DownloadsSection(d: Dictionaries, store: DictionaryStore, ui: DictionaryUi) {
    val context = LocalContext.current
    val tasks by DictionaryDownloads.tasks.collectAsState()
    val language = stringResource(R.string.dict_title_language)
    val byId = d.packs.associateBy { it.meta.id }
    val sources = Sources.ALL.filter { s ->
        (ui.filter == null || s.lang == ui.filter) && (ui.tab == 0) == d.packs.any { it.meta.id == s.id } &&
            (s.title(language) + " " + s.titles.values.joinToString(" ") + " " + s.attribution).contains(ui.search.trim(), ignoreCase = true)
    }.sortedBy { source ->
        val installed = byId[source.id]
        when {
            ui.tab == 1 -> source.lang.ordinal.toLong()
            ui.sort == 1 -> -(installed?.bytes ?: 0)
            ui.sort == 2 -> if (installed?.enabled == true) 0L else 1L
            else -> source.lang.ordinal.toLong()
        }
    }
    if (sources.isEmpty() && ui.tab == 0 && d.packs.isEmpty()) return
    Section(stringResource(if (ui.tab == 0) R.string.dict_downloads else R.string.dict_online)) {
        if (ui.tab == 1) Inset { Note(stringResource(R.string.dict_online_note)) }
        if (sources.isEmpty()) Inset { Note(stringResource(R.string.packs_none)) }
        sources.forEachIndexed { index, source ->
            if (index > 0) RowDivider()
            val installed = byId[source.id]
            SourceRow(source, installed, tasks[source.id], store, ui) {
                if (d.onlineAccepted >= NOTICE_VERSION) DictionaryDownloads.start(context, source, installed?.meta) else ui.notice = source.id
            }
        }
    }
}

/** Draws one downloadable source: what it is, its state, and its actions (wrapping on narrow screens). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceRow(source: DictionarySource, installed: InstalledPack?, task: DictionaryDownloads.Task?, store: DictionaryStore, ui: DictionaryUi, download: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val language = stringResource(R.string.dict_title_language)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = dimensionResource(R.dimen.settings_card_pad), vertical = dimensionResource(R.dimen.settings_row_pad)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(source.title(language), Modifier.clickable { ui.details = source.id }, style = MaterialTheme.typography.titleMedium)
            val size = if (installed != null) formatShortFileSize(context, installed.bytes)
                else stringResource(R.string.packs_transfer, formatShortFileSize(context, source.downloadBytes))
            Note(stringResource(source.lang.label) + " · " + size)
            installed?.let { Note(stringResource(R.string.dict_jp_ref_pack_meta, it.count, it.meta.version)) }
            when (task) {
                is DictionaryDownloads.Task.Running -> PackProgress(task.progress)
                is DictionaryDownloads.Task.Done -> if (installed == null) Note(pluralStringResource(R.plurals.dict_download_done, task.installed.count, task.installed.count))
                is DictionaryDownloads.Task.Failed -> Text(stringResource(R.string.dict_download_failed, stringResource(task.problem.message)), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                DictionaryDownloads.Task.Cancelled -> Note(stringResource(R.string.dict_download_cancelled))
                null -> {}
            }
            FlowRow {
                TextButton(onClick = { ui.details = source.id }) { Text(stringResource(R.string.packs_details)) }
                if (task is DictionaryDownloads.Task.Running) {
                    TextButton(onClick = { DictionaryDownloads.cancel(source.id) }) { Text(stringResource(R.string.dict_download_cancel)) }
                } else {
                    TextButton(onClick = { DictionaryDownloads.clear(source.id); download() }) {
                        Text(stringResource(if (installed == null) R.string.dict_download else R.string.dict_update))
                    }
                }
                if (installed != null && task !is DictionaryDownloads.Task.Running) {
                    if (installed.hasPrevious) TextButton(onClick = { scope.launch {
                        if (store.rollBackPack(source.id)) { DictionaryDownloads.clear(source.id); DictionaryUpdates.clear(source.id) }
                    } }) { Text(stringResource(R.string.dict_pack_rollback)) }
                    TextButton(onClick = { ui.remove = source.id }) { Text(stringResource(R.string.dict_pack_remove)) }
                }
            }
        }
        if (installed != null) Switch(installed.enabled, { on -> scope.launch { store.setPack(source.id, on) } })
    }
}

/** Shows the received bytes and the current conversion or installation step. */
@Composable
private fun PackProgress(p: Progress) {
    Note(progress(LocalContext.current, p))
    if (p.step == Progress.Step.DOWNLOAD && p.total > 0) {
        LinearProgressIndicator(progress = { p.done.toFloat() / p.total }, modifier = Modifier.fillMaxWidth())
    } else LinearProgressIndicator(Modifier.fillMaxWidth())
}

/** Says where a running download is. */
@Composable
private fun progress(context: Context, p: Progress): String = when (p.step) {
    Progress.Step.DOWNLOAD -> {
        val done = android.text.format.Formatter.formatShortFileSize(context, p.done)
        val amount = if (p.total > 0) "$done / ${android.text.format.Formatter.formatShortFileSize(context, p.total)}" else done
        stringResource(R.string.dict_progress_download, maxOf(p.file, 1), maxOf(p.files, 1), amount)
    }
    Progress.Step.CONVERT -> stringResource(R.string.dict_progress_convert)
    Progress.Step.STORE -> stringResource(R.string.dict_progress_store)
}

/**
 * Shows the notice before Kotomo's first download (PLAN §14 "联网"): the hosts every offered
 * source is fetched from, that only dictionary files are downloaded and nothing typed is sent.
 * Side effects: Allow records [NOTICE_VERSION] in the store and starts the waiting download; Not
 * now connects to nothing.
 */
@Composable
private fun NoticeDialog(sourceId: String, store: DictionaryStore, ui: DictionaryUi) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val language = stringResource(R.string.dict_title_language)
    val hosts = (Sources.ALL.flatMap { it.hosts } + JpRefSources.ALL.flatMap { it.hosts }).distinct().joinToString(", ")
    var auto by rememberSaveable(sourceId) { mutableStateOf(sourceId == ENABLE || store.state.value.updates.automatic) }
    AlertDialog(
        onDismissRequest = { ui.notice = null },
        title = { Text(stringResource(R.string.dict_notice_title)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.dict_notice_body, hosts))
            SwitchRow(R.string.packs_auto, R.string.packs_auto_desc, auto) { auto = it }
        } },
        confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    if (store.acceptOnline(NOTICE_VERSION, auto)) {
                        DictionaryUpdates.schedule(context, store.state.value)
                        if (sourceId == CHECK || sourceId == UPDATE) DictionaryUpdates.check(context, sourceId == UPDATE)
                        Sources.of(sourceId)?.let { DictionaryDownloads.start(context, it, store.state.value.packs.firstOrNull { p -> p.meta.id == sourceId }?.meta) }
                        JpRefSources.of(sourceId)?.let { source ->
                            val previous = JpRefStore.get(context).state.value.packs.firstOrNull { it.id == sourceId || it.id == JpRefSources.alternative(sourceId) }
                            JpRefDownloads.startDownload(context, source, language, previous)
                        }
                    }
                    ui.notice = null
                }
            }) { Text(stringResource(R.string.dict_notice_accept)) }
        },
        dismissButton = { TextButton(onClick = { ui.notice = null }) { Text(stringResource(R.string.dict_notice_decline)) } },
    )
}

/**
 * Draws Japanese reference dictionaries used when inspecting candidates via `Dict` (`JpRefStore`):
 * priority-ordered installed layers (enable/disable, reorder, remove), local Yomitan `.zip` /
 * JMdict / `.kdic` import, and verified open-source JMdict downloads sharing the download notice.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun JpRefDictionariesSection(d: Dictionaries, ui: DictionaryUi) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val language = stringResource(R.string.dict_title_language)
    val jpStore = remember { JpRefStore.get(context) }
    val jpState by jpStore.state.collectAsState()
    val tasks by JpRefDownloads.tasks.collectAsState()
    val importState by JpRefDownloads.importState.collectAsState()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            JpRefDownloads.clearImportState()
            JpRefDownloads.importLocal(context, uri, fallbackName = "dictionary")
        }
    }

    Section(stringResource(R.string.dict_jp_ref_title)) {
        Inset { Note(stringResource(R.string.dict_jp_ref_note)) }
        if (ui.tab == 0 && jpState.packs.isEmpty()) {
            Inset { Note(stringResource(R.string.dict_jp_ref_installed_none)) }
        } else if (ui.tab == 0) {
            jpState.packs.forEachIndexed { idx, pack ->
                val source = JpRefSources.of(pack.id)
                val title = source?.title(language) ?: pack.title
                if (!(title + " " + source?.titles?.values.orEmpty().joinToString(" ") + " " + pack.attribution).contains(ui.search.trim(), true)) return@forEachIndexed
                JpRefInstalledRow(
                    pack = pack.copy(title = title),
                    extra = {
                        if (source != null) {
                            TextButton(onClick = { ui.details = source.id }) { Text(stringResource(R.string.packs_details)) }
                            val upgrading = source.id == JpRefSources.COMMON && tasks[JpRefSources.FULL] is JpRefDownloads.DownloadTask.Running
                            val taskId = if (upgrading) JpRefSources.FULL else source.id
                            val task = tasks[taskId]
                            if (task is JpRefDownloads.DownloadTask.Running) {
                                PackProgress(task.progress)
                                TextButton(onClick = { JpRefDownloads.cancel(taskId) }) { Text(stringResource(R.string.dict_download_cancel)) }
                            } else {
                                if (source.id == JpRefSources.COMMON) TextButton(onClick = { ui.replaceEdition = JpRefSources.FULL }) {
                                    Text(stringResource(R.string.packs_upgrade))
                                }
                                TextButton(onClick = {
                                    if (d.onlineAccepted < NOTICE_VERSION) ui.notice = source.id
                                    else JpRefDownloads.startDownload(context, source, language, pack)
                                }) { Text(stringResource(R.string.dict_update)) }
                                if (task is JpRefDownloads.DownloadTask.Failed) Note(stringResource(R.string.dict_download_failed, stringResource(task.problem.message)))
                            }
                        }
                    },
                    canMoveUp = idx > 0,
                    canMoveDown = idx < jpState.packs.lastIndex,
                    onToggle = { on -> scope.launch { jpStore.setEnabled(pack.id, on) } },
                    onMove = { delta -> scope.launch { jpStore.move(pack.id, delta) } },
                    onRemove = { ui.remove = pack.id },
                )
            }
        }
        if (ui.tab == 0) Inset {
            Note(stringResource(R.string.dict_jp_ref_import_note))
            OutlinedButton(
                enabled = importState !is JpRefDownloads.ImportTask.Running && !jpState.readOnly,
                onClick = { pick.launch(arrayOf("*/*")) },
            ) { Text(stringResource(R.string.dict_jp_ref_import_btn)) }
            when (val imp = importState) {
                JpRefDownloads.ImportTask.Running -> Note(stringResource(R.string.dict_jp_ref_importing))
                is JpRefDownloads.ImportTask.Done -> Note(
                    stringResource(R.string.dict_jp_ref_import_done, imp.meta.title, imp.meta.entryCount),
                )
                is JpRefDownloads.ImportTask.Failed -> Text(
                    stringResource(R.string.dict_jp_ref_import_failed, stringResource(imp.problem.message)),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                null -> {}
            }
        }
        if (ui.tab == 1) JpRefSources.ALL.forEach { source ->
            val installed = jpState.packs.firstOrNull { it.id == source.id }
            if (installed != null || !source.titles.values.any { it.contains(ui.search.trim(), true) }) return@forEach
            val alternative = JpRefSources.alternative(source.id)
            val replaces = alternative != null && jpState.packs.any { it.id == alternative && it.sourceKind == "download" }
            JpRefSourceRow(
                source = source,
                task = tasks[source.id],
                language = language,
                details = { ui.details = source.id },
                replacing = replaces,
                download = {
                    if (replaces) ui.replaceEdition = source.id
                    else if (d.onlineAccepted >= NOTICE_VERSION) {
                        JpRefDownloads.startDownload(context, source, language)
                    } else {
                        ui.notice = source.id
                    }
                },
            )
        }
    }
}

/** Draws one installed Japanese reference dictionary pack with enable, priority reorder and remove actions. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun JpRefInstalledRow(
    pack: JpRefMeta,
    extra: @Composable () -> Unit,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onToggle: (Boolean) -> Unit,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = dimensionResource(R.dimen.settings_card_pad), vertical = dimensionResource(R.dimen.settings_row_pad)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(pack.title, style = MaterialTheme.typography.titleMedium)
            Note(stringResource(R.string.dict_jp_ref_pack_meta, pack.entryCount, pack.version.ifEmpty { "—" }))
            if (pack.bytes > 0) Note(formatShortFileSize(LocalContext.current, pack.bytes))
            val credit = listOf(pack.license, pack.attribution).filter { it.isNotEmpty() }.joinToString(" · ")
            if (pack.sourceKind != "download" && credit.isNotEmpty()) Note(credit)
            FlowRow {
                extra()
                if (canMoveUp) {
                    TextButton(onClick = { onMove(-1) }) { Text(stringResource(R.string.dict_jp_ref_move_up)) }
                }
                if (canMoveDown) {
                    TextButton(onClick = { onMove(+1) }) { Text(stringResource(R.string.dict_jp_ref_move_down)) }
                }
                TextButton(onClick = onRemove) { Text(stringResource(R.string.dict_pack_remove)) }
            }
        }
        Switch(pack.enabled, onToggle)
    }
}

/** Draws one downloadable open-source Japanese reference dictionary source with progress and Cancel. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun JpRefSourceRow(
    source: JpRefSource,
    task: JpRefDownloads.DownloadTask?,
    language: String,
    details: () -> Unit,
    replacing: Boolean,
    download: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = dimensionResource(R.dimen.settings_card_pad), vertical = dimensionResource(R.dimen.settings_row_pad)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(source.title(language), Modifier.clickable(onClick = details), style = MaterialTheme.typography.titleMedium)
            Note(source.approxSize + " · " + source.license)
            if (replacing) Note(stringResource(R.string.packs_switch_hint))
            if (source.id == JpRefSources.TOMOSHI) Note(stringResource(R.string.packs_tomoshi))
            when (task) {
                is JpRefDownloads.DownloadTask.Running -> PackProgress(task.progress)
                is JpRefDownloads.DownloadTask.Done -> Note(stringResource(R.string.dict_jp_ref_done, task.meta.entryCount))
                is JpRefDownloads.DownloadTask.Failed -> Text(
                    stringResource(R.string.dict_download_failed, stringResource(task.problem.message)),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                JpRefDownloads.DownloadTask.Cancelled -> Note(stringResource(R.string.dict_download_cancelled))
                null -> {}
            }
            FlowRow {
                TextButton(onClick = details) { Text(stringResource(R.string.packs_details)) }
                if (task is JpRefDownloads.DownloadTask.Running) {
                    TextButton(onClick = { JpRefDownloads.cancel(source.id) }) { Text(stringResource(R.string.dict_download_cancel)) }
                } else {
                    TextButton(onClick = { JpRefDownloads.clear(source.id); download() }) {
                        Text(stringResource(R.string.dict_download))
                    }
                }
            }
        }
    }
}

@get:StringRes
private val JpRefProblem.message: Int
    get() = when (this) {
        JpRefProblem.TOO_BIG -> R.string.dict_jp_ref_prob_too_big
        JpRefProblem.UNSAFE_ARCHIVE -> R.string.dict_jp_ref_prob_unsafe
        JpRefProblem.UNSUPPORTED -> R.string.dict_jp_ref_prob_unsupported
        JpRefProblem.INVALID_KDIC -> R.string.dict_jp_ref_prob_invalid_kdic
        JpRefProblem.EMPTY -> R.string.dict_jp_ref_prob_empty
        JpRefProblem.STORAGE -> R.string.dict_jp_ref_prob_storage
    }

/**
 * Draws password protection (ADR-012): off (with Protect), on and unlocked (Lock now, Turn
 * off), or locked (Unlock), and what protection does and does not cover.
 */
@Composable
private fun ProtectionSection(d: Dictionaries, store: DictionaryStore, ui: DictionaryUi) {
    val scope = rememberCoroutineScope()
    Section(stringResource(R.string.dict_protect)) {
        Inset {
            Note(stringResource(R.string.dict_protect_desc))
            when {
                !d.protected -> OutlinedButton(enabled = !d.readOnly, onClick = { ui.password = PasswordMode.PROTECT }) { Text(stringResource(R.string.dict_protect_on)) }
                d.locked -> OutlinedButton(onClick = { ui.password = PasswordMode.UNLOCK }) { Text(stringResource(R.string.dict_unlock)) }
                else -> {
                    Note(stringResource(R.string.dict_protect_active))
                    Row(horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.settings_group_gap))) {
                        OutlinedButton(onClick = { scope.launch { store.lock() } }) { Text(stringResource(R.string.dict_lock)) }
                        OutlinedButton(onClick = { scope.launch { store.unprotect() } }) { Text(stringResource(R.string.dict_protect_off)) }
                    }
                }
            }
        }
    }
    when (val mode = ui.password) {
        PasswordMode.PROTECT -> PasswordDialog(mode, close = { ui.password = null }) { pw -> if (store.protect(pw)) { ui.password = null; null } else SealProblem.DAMAGED }
        PasswordMode.UNLOCK -> PasswordDialog(mode, close = { ui.password = null }) { pw -> if (store.unlock(pw)) { ui.password = null; null } else SealProblem.WRONG_PASSWORD }
        else -> {}
    }
}

/**
 * Asks for a password: twice and with the warning that it cannot be recovered to protect the
 * words, once to unlock them or open an encrypted file.
 * Inputs: submit runs with the password and returns the problem to show, or null when done; the
 * password's characters are cleared afterwards.
 * Notes: the password lives only in this dialog's memory, never in the saved state.
 */
@Composable
private fun PasswordDialog(mode: PasswordMode, close: () -> Unit, submit: suspend (CharArray) -> SealProblem?) {
    val scope = rememberCoroutineScope()
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<SealProblem?>(null) }
    val protecting = mode == PasswordMode.PROTECT
    val hint = when {
        protecting && first.isNotEmpty() && first.length < MIN_PASSWORD -> R.string.dict_password_short
        protecting && second.isNotEmpty() && first != second -> R.string.dict_password_mismatch
        problem == SealProblem.WRONG_PASSWORD -> R.string.dict_password_wrong
        problem != null -> R.string.dict_file_damaged
        else -> null
    }
    val ready = !busy && if (protecting) first.length >= MIN_PASSWORD && first == second else first.isNotEmpty()
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = {
            Text(stringResource(when (mode) {
                PasswordMode.PROTECT -> R.string.dict_password_title_protect
                PasswordMode.UNLOCK -> R.string.dict_password_title_unlock
                PasswordMode.OPEN -> R.string.dict_password_title_open
            }))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.settings_card_gap))) {
                if (protecting) Text(stringResource(R.string.dict_password_warning), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                PasswordField(first, R.string.dict_password) { first = it; problem = null }
                if (protecting) PasswordField(second, R.string.dict_password_repeat) { second = it }
                hint?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (busy) Note(stringResource(R.string.dict_working))
            }
        },
        confirmButton = {
            TextButton(enabled = ready, onClick = {
                busy = true
                scope.launch {
                    val chars = first.toCharArray()
                    problem = try { submit(chars) } finally { chars.fill('\u0000') }
                    busy = false
                }
            }) { Text(stringResource(R.string.dict_password_ok)) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = close) { Text(stringResource(R.string.dict_cancel)) } },
    )
}

/** A single-line password field whose text is hidden and never suggested or learned. */
@Composable
private fun PasswordField(value: String, @StringRes label: Int, change: (String) -> Unit) {
    OutlinedTextField(
        value, change, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(label)) },
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, autoCorrectEnabled = false),
    )
}

/** Draws the LLM prompt (PLAN appendix B, packed from lexicon/ at build time): show, copy, and why its words rank low. */
@Composable
private fun PromptSection() {
    val context = LocalContext.current
    var shown by remember { mutableStateOf(false) }
    val prompt = remember { runCatching { context.assets.open(PROMPT_ASSET).bufferedReader().use { it.readText() } }.getOrNull() }
    val copied = stringResource(R.string.dict_llm_copied)
    var note by remember { mutableStateOf<String?>(null) }
    Section(stringResource(R.string.dict_llm)) {
        Inset {
            Note(stringResource(R.string.dict_llm_note))
            if (prompt != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.settings_group_gap))) {
                    OutlinedButton(onClick = { shown = !shown }) { Text(stringResource(if (shown) R.string.dict_llm_hide else R.string.dict_llm_show)) }
                    OutlinedButton(onClick = {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, prompt))
                        note = copied
                    }) { Text(stringResource(R.string.dict_llm_copy)) }
                }
                note?.let { Note(it) }
                if (shown) Text(prompt, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Names an entry's language in the settings. */
@get:StringRes
private val Lang.label get() = when (this) {
    Lang.ZH -> R.string.mode_chinese
    Lang.JA -> R.string.mode_japanese
    Lang.EN -> R.string.mode_english
}

/** Names where an entry came from. */
@get:StringRes
private val Source.label get() = when (this) {
    Source.MANUAL -> R.string.dict_source_manual
    Source.IMPORT -> R.string.dict_source_import
    Source.GENERATED -> R.string.dict_source_generated
    Source.DOWNLOAD -> R.string.dict_source_download
}

/** Says why a download was not installed. */
@get:StringRes
private val DownloadProblem.message get() = when (this) {
    DownloadProblem.INSECURE -> R.string.dict_dl_insecure
    DownloadProblem.NETWORK -> R.string.dict_dl_network
    DownloadProblem.HTTP -> R.string.dict_dl_http
    DownloadProblem.SIZE -> R.string.dict_dl_size
    DownloadProblem.HASH -> R.string.dict_dl_hash
    DownloadProblem.UNPACK -> R.string.dict_dl_unpack
    DownloadProblem.EMPTY -> R.string.dict_dl_empty
    DownloadProblem.STORAGE -> R.string.dict_dl_storage
}

/** Says why a line or a file was refused. */
@get:StringRes
private val Problem.message get() = when (this) {
    Problem.ENCODING -> R.string.dict_problem_encoding
    Problem.SYNTAX -> R.string.dict_problem_syntax
    Problem.NEWER_FORMAT -> R.string.dict_problem_newer
    Problem.COLUMNS -> R.string.dict_problem_columns
    Problem.LANGUAGE -> R.string.dict_problem_language
    Problem.EMPTY_TEXT -> R.string.dict_problem_empty_text
    Problem.TEXT_TOO_LONG -> R.string.dict_problem_text_long
    Problem.TEXT_CHARACTERS -> R.string.dict_problem_text_chars
    Problem.NO_READING -> R.string.dict_problem_no_reading
    Problem.READING -> R.string.dict_problem_reading
    Problem.READING_COUNT -> R.string.dict_problem_reading_count
    Problem.WEIGHT -> R.string.dict_problem_weight
}

/** The words listed at once; a search narrows longer lists. */
private const val SHOWN = 50
private const val WEIGHT_STEP = 10
/** The largest file the import reads. */
private const val MAX_IMPORT = 16 * 1024 * 1024
/**
 * The version of the download notice; raised when what it says changes (another host, another
 * kind of data), so the person is asked again.
 */
private const val NOTICE_VERSION = DictionaryUpdates.NOTICE
private const val CHECK = "check"
private const val UPDATE = "update"
private const val ENABLE = "enable"
/** The shortest password protection accepts. */
private const val MIN_PASSWORD = 6
/** The prompt's asset name (app/build.gradle.kts, task llmPrompt). */
private const val PROMPT_ASSET = "llm-dictionary-prompt.txt"
