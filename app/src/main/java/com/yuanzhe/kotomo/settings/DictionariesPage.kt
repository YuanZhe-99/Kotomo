package com.yuanzhe.kotomo.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.Formatter.formatShortFileSize
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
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
import com.yuanzhe.kotomo.dictionary.DownloadProblem
import com.yuanzhe.kotomo.dictionary.JpRefDictionaries
import com.yuanzhe.kotomo.dictionary.JpRefDownloads
import com.yuanzhe.kotomo.dictionary.JpRefMeta
import com.yuanzhe.kotomo.dictionary.JpRefProblem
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
    var searching by mutableStateOf(false)
    var page by mutableStateOf(CatalogPage.ROOT)
    var remove by mutableStateOf<CatalogFamily?>(null)
    var replaceEdition by mutableStateOf<CatalogBranch?>(null)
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
    /** Retains the exact selection awaiting network consent across rotation. */
    var notice by mutableStateOf<NetworkRequest?>(null)
    var message by mutableStateOf<String?>(null)
    /** The password dialog open, or null. */
    var password by mutableStateOf<PasswordMode?>(null)
    /** A picked file that is encrypted, waiting for its password. */
    var sealed by mutableStateOf<ByteArray?>(null)

    /** Returns from a nested page or closes installed search without discarding a tab's state. */
    fun back() {
        when {
            page == CatalogPage.REFERENCES && details != null -> page = CatalogPage.DETAILS
            page != CatalogPage.ROOT -> {
                if (page == CatalogPage.IMPORT) { pending = null; replace = false; sealed = null }
                page = CatalogPage.ROOT
                details = null
                message = null
            }
            searching -> { searching = false; search = ""; filter = null }
        }
    }

    /** Switches shelves and clears the preceding shelf's temporary filters. */
    fun select(index: Int) {
        tab = index
        filter = null
        search = ""
        searching = false
        message = null
    }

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

/** Names subpages that own a back action and independently restored scroll state. */
private enum class CatalogPage(@StringRes val title: Int) {
    ROOT(R.string.page_dictionaries), DETAILS(R.string.packs_details), UPDATES(R.string.packs_settings),
    OPTIONS(R.string.catalog_options), IMPORT(R.string.dict_import), EXPORT(R.string.dict_export),
    MANAGE(R.string.catalog_manage), REFERENCES(R.string.catalog_priority), SOURCES(R.string.dict_sources),
}

/** Captures a public download selection or an explicit request to check, update or enable scheduling. */
private data class NetworkRequest(val branches: List<CatalogBranch> = emptyList(), val operation: String? = null,
    val replacing: JpRefMeta? = null)

/** Shares store operations between the summary, shelf rows and details without retaining an Activity in the visit state. */
private class CatalogActions(val context: Context, val ui: DictionaryUi, val scope: kotlinx.coroutines.CoroutineScope) {
    val store = DictionaryStore.get(context)
    val jpStore = JpRefStore.get(context)
    val language = context.getString(R.string.dict_title_language)

    /** Opens the full detail page, preserving the current search and scroll position underneath. */
    fun open(family: CatalogFamily) { ui.details = family.key; ui.page = CatalogPage.DETAILS }

    /** Reports failed local changes without exposing paths or dictionary contents. */
    fun change(block: suspend () -> Boolean) {
        scope.launch { ui.message = if (block()) null else context.getString(R.string.catalog_error) }
    }

    /** Keeps individual switches intact while the family is inactive. */
    fun toggle(family: CatalogFamily, on: Boolean) = change {
        when {
            family.key == JpRefSources.KAIKKI -> jpStore.setKaikkiEnabled(on)
            family.grouped -> store.setFamily(family.key, on)
            family.active?.layer != null -> jpStore.setEnabled(family.active.id, on)
            else -> store.setPack(requireNotNull(family.active).id, on)
        }
    }

    /** Requires explicit confirmation before replacing a downloaded JMdict edition. */
    fun download(branches: List<CatalogBranch>) {
        val branch = branches.singleOrNull()
        if (branch != null && alternative(branch) != null) ui.replaceEdition = branch
        else request(NetworkRequest(branches))
    }

    /** Returns only a publisher edition which the download would retire. */
    fun alternative(branch: CatalogBranch) = jpStore.state.value.packs.firstOrNull {
        it.id == JpRefSources.alternative(branch.id) && it.sourceKind == "download"
    }

    /** Defers all network activity until the current notice has been accepted. */
    fun request(request: NetworkRequest) {
        if (store.state.value.onlineAccepted < NOTICE_VERSION) { ui.notice = request; return }
        when (request.operation) {
            CHECK, UPDATE -> DictionaryUpdates.check(context, request.operation == UPDATE)
            ENABLE -> Unit
            else -> {
                val inputs = request.branches.mapNotNull { it.input }
                when {
                    inputs.size > 1 -> DictionaryDownloads.startGroup(context, inputs)
                    inputs.size == 1 -> DictionaryDownloads.start(context, inputs.single(), request.branches.single().pack?.meta)
                    else -> for (branch in request.branches) {
                        val source = branch.reference ?: continue
                        if (alternative(branch) != request.replacing) { ui.message = context.getString(R.string.catalog_error); continue }
                        JpRefDownloads.startDownload(context, source, language, request.replacing ?: branch.layer)
                    }
                }
            }
        }
    }

    /** Removes the confirmed selection and clears stale transfer and update badges. */
    fun remove(family: CatalogFamily) = change {
        ui.remove = null
        val ok = when {
            family.key == JpRefSources.KAIKKI -> jpStore.removeKaikki()
            family.grouped && family.installed.first().pack != null -> store.uninstallFamily(family.key)
            family.installed.first().pack != null -> store.uninstall(family.installed.first().id)
            else -> family.installed.all { jpStore.remove(it.id) }
        }
        if (ok) {
            family.installed.forEach { DictionaryDownloads.clear(it.id); JpRefDownloads.clear(it.id); DictionaryUpdates.clear(it.id) }
            if (ui.details == family.key) ui.back()
        }
        ok
    }
}

/** Presents the installed, downloadable and personal dictionaries with nested management pages. */
@Composable
internal fun DictionariesPage(onBack: (() -> Unit)?) {
    val context = LocalContext.current
    val ui = remember { DictionaryUi.visit ?: DictionaryUi().also { DictionaryUi.visit = it } }
    val scope = rememberCoroutineScope()
    val actions = remember(context, ui) { CatalogActions(context, ui, scope) }
    val store = actions.store
    val d by store.state.collectAsState()
    val jp by actions.jpStore.state.collectAsState()
    val families = remember(d.packs, d.disabledFamilies, jp) { catalogFamilies(d, jp) }
    val status by DictionaryUpdates.state.collectAsState()
    val inputs by DictionaryDownloads.tasks.collectAsState()
    val references by JpRefDownloads.tasks.collectAsState()
    val tasks = Transfers(inputs, references, status)
    DisposableEffect(Unit) {
        onDispose { if ((context as? android.app.Activity)?.isChangingConfigurations != true) DictionaryUi.visit = null }
    }
    LaunchedEffect(d.updates, d.onlineAccepted, d.generation > 0) {
        if (d.generation > 0) DictionaryUpdates.schedule(context, d)
    }
    val root = ui.page == CatalogPage.ROOT
    val nested = !root || ui.searching
    BackHandler(enabled = nested) { ui.back() }
    val positions = rememberSaveableStateHolder()
    Column(Modifier.widthIn(max = dimensionResource(R.dimen.home_bound)).fillMaxSize()) {
        CatalogHeader(ui.page.title, if (nested) ui::back else onBack, ui.tab.takeIf { root }, ui.searching,
            search = { if (ui.searching) ui.back() else ui.searching = true },
            options = { ui.page = CatalogPage.UPDATES }, select = ui::select)
        positions.SaveableStateProvider("${ui.tab}-${ui.page}-${ui.details}-${ui.searching}") {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(Shelf.gutter)) {
                if (d.readOnly || jp.readOnly) Note(stringResource(R.string.dict_read_only))
                ui.message?.let { Text(it, Modifier.padding(bottom = Shelf.gap), color = MaterialTheme.colorScheme.onSurface) }
                when (ui.page) {
                    CatalogPage.ROOT -> if (ui.tab == 2) PersonalShelf(d, actions) else PublicShelf(families, d, tasks, actions)
                    CatalogPage.DETAILS -> families.firstOrNull { it.key == ui.details }?.let { FamilyDetail(it, d, tasks, actions) }
                    CatalogPage.UPDATES -> UpdateSettings(d, families, tasks, actions)
                    CatalogPage.OPTIONS -> {
                        Section(null) { SwitchRow(R.string.dict_custom, R.string.dict_custom_desc, d.customEnabled) { on -> actions.change { store.setSources(custom = on) } } }
                        Spacer(Modifier.height(Shelf.gap))
                        ProtectionSection(d, store, ui)
                    }
                    CatalogPage.MANAGE -> {
                        Section(null) { Inset {
                            OutlinedButton(enabled = d.canRollBack && !d.readOnly && !d.locked, onClick = { actions.change { store.rollBack() } }) { Text(stringResource(R.string.dict_rollback)) }
                            Note(stringResource(R.string.dict_rollback_desc))
                        } }
                        Spacer(Modifier.height(Shelf.gap))
                        ProtectionSection(d, store, ui)
                        Spacer(Modifier.height(Shelf.gap))
                        PromptSection()
                    }
                    CatalogPage.IMPORT -> if (!d.locked) ImportSection(d, store, ui) else ProtectionSection(d, store, ui)
                    CatalogPage.EXPORT -> if (!d.locked) ExportSection(d, ui) else ProtectionSection(d, store, ui)
                    CatalogPage.REFERENCES -> ReferenceOrder(jp, actions)
                    CatalogPage.SOURCES -> Section(null) {
                        Inset { Label(stringResource(R.string.dict_builtin)); Note(stringResource(R.string.dict_builtin_desc)) }
                        SwitchRow(R.string.dict_custom, R.string.dict_custom_desc, d.customEnabled) { on -> actions.change { store.setSources(custom = on) } }
                        SwitchRow(R.string.dict_downloads, R.string.dict_downloads_desc, d.downloadsEnabled) { on -> actions.change { store.setSources(downloads = on) } }
                    }
                }
            }
        }
    }
    if (!d.locked) ui.editing?.let { EntryDialog(it, ui.editingExisting, store, ui) }
    CatalogDialogs(actions)
}

/** Keeps removal, replacement and network disclosure separate and cancellable. */
@Composable
private fun CatalogDialogs(actions: CatalogActions) {
    val ui = actions.ui
    ui.remove?.let { family ->
        AlertDialog(onDismissRequest = { ui.remove = null }, title = { Text(stringResource(R.string.dict_pack_remove)) },
            text = { Text(stringResource(R.string.packs_remove_message, family.title(actions.context, actions.language))) },
            confirmButton = { TextButton(onClick = { actions.remove(family) }) { Text(stringResource(R.string.dict_pack_remove)) } },
            dismissButton = { TextButton(onClick = { ui.remove = null }) { Text(stringResource(R.string.dict_cancel)) } })
    }
    ui.replaceEdition?.let { branch ->
        val prior = actions.alternative(branch)
        AlertDialog(onDismissRequest = { ui.replaceEdition = null }, title = { Text(branch.title(actions.language)) },
            text = { Text(stringResource(R.string.packs_replace, JpRefSources.of(prior?.id.orEmpty())?.title(actions.language).orEmpty())) },
            confirmButton = { TextButton(onClick = {
                ui.replaceEdition = null
                if (prior != null) actions.request(NetworkRequest(listOf(branch), replacing = prior))
            }) { Text(stringResource(R.string.dict_download)) } },
            dismissButton = { TextButton(onClick = { ui.replaceEdition = null }) { Text(stringResource(R.string.dict_cancel)) } })
    }
    ui.notice?.let { request ->
        val hosts = (Sources.ALL.flatMap { it.hosts } + JpRefSources.ALL.flatMap { it.hosts }).distinct().joinToString(", ")
        var auto by rememberSaveable { mutableStateOf(request.operation == ENABLE || actions.store.state.value.updates.automatic) }
        AlertDialog(onDismissRequest = { ui.notice = null }, title = { Text(stringResource(R.string.dict_notice_title)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.dict_notice_body, hosts))
                SwitchRow(R.string.packs_auto, R.string.packs_auto_desc, auto) { auto = it }
            } }, confirmButton = { TextButton(onClick = {
                ui.notice = null
                actions.change {
                    val accepted = actions.store.acceptOnline(NOTICE_VERSION, auto)
                    if (accepted) actions.request(request)
                    accepted
                }
            }) { Text(stringResource(R.string.dict_notice_accept)) } },
            dismissButton = { TextButton(onClick = { ui.notice = null }) { Text(stringResource(R.string.dict_notice_decline)) } })
    }
}

/** Combines per-file tasks without losing cancellation or failure information in grouped rows. */
private class Transfers(val inputs: Map<String, DictionaryDownloads.Task>,
    val references: Map<String, JpRefDownloads.DownloadTask>, val status: DictionaryUpdates.Status) {
    val running = inputs.filterValues { it is DictionaryDownloads.Task.Running }.keys +
        references.filterValues { it is JpRefDownloads.DownloadTask.Running }.keys

    /** Picks a progressing branch in preference to a queued reference download. */
    fun progress(branches: List<CatalogBranch>) = branches.mapNotNull {
        (inputs[it.id] as? DictionaryDownloads.Task.Running)?.progress ?:
            (references[it.id] as? JpRefDownloads.DownloadTask.Running)?.progress
    }.maxByOrNull { if (it.step == Progress.Step.DOWNLOAD) it.done else Long.MAX_VALUE }

    /** Cancels the selected branches, including queued Kaikki transfers. */
    fun cancel(ids: Collection<String> = running) {
        for (id in ids) if (id in running) {
            if (id in inputs) DictionaryDownloads.cancel(id) else JpRefDownloads.cancel(id)
        }
    }
}

/** Lists public sources once, with search terms matched against every member of a family. */
@Composable
private fun PublicShelf(families: List<CatalogFamily>, d: Dictionaries, tasks: Transfers, actions: CatalogActions) {
    val ui = actions.ui
    val context = actions.context
    val get = ui.tab == 1
    val installed = families.filter { it.installed.isNotEmpty() }
    val status = tasks.status
    val query = ui.search.trim()
    val visible = (if (get) families.filterNot { it.local } else installed).filter { family ->
        (ui.filter == null || ui.filter in family.languages) && (query.isEmpty() ||
            family.title(context, actions.language).contains(query, true) || family.branches.any { it.matches(query) } ||
            family.languages.any { context.getString(it.catalogLabel).contains(query, true) } ||
            context.getString(family.category).contains(query, true))
    }
    if (get || ui.searching) {
        ShelfSearch(ui.search, R.string.catalog_search, focus = ui.searching) { ui.search = it }
        ShelfFilter(ui.filter) { ui.filter = it }
    } else {
        val busy = tasks.running.isNotEmpty()
        val downloadable = installed.any { !it.local }
        val updates = catalogCount(status.available)
        val title = when {
            busy -> stringResource(R.string.catalog_busy, catalogCount(tasks.running))
            status.checking -> stringResource(R.string.catalog_checking)
            updates > 0 -> stringResource(R.string.packs_available, updates)
            installed.isEmpty() -> stringResource(R.string.catalog_empty)
            status.checkedAll && status.failed == 0 -> stringResource(R.string.packs_current)
            else -> stringResource(R.string.dict_downloads)
        }
        val action = when {
            busy -> R.string.catalog_cancel_all
            !downloadable -> R.string.dict_online
            updates > 0 -> R.string.packs_update_all
            else -> R.string.packs_check
        }
        val info = if (installed.isEmpty()) stringResource(R.string.catalog_builtin) else
            stringResource(R.string.catalog_summary, installed.size, formatShortFileSize(context, installed.sumOf { it.size }))
        CatalogBanner(title, info, when {
            busy -> R.drawable.art_x
            !downloadable -> R.drawable.art_download
            else -> R.drawable.art_refresh
        }, action, busy || !status.checking) {
            when {
                busy -> tasks.cancel()
                !downloadable -> ui.select(1)
                else -> actions.request(NetworkRequest(operation = if (updates > 0) UPDATE else CHECK))
            }
        }
        if (status.failed > 0) Note(stringResource(R.string.packs_failed, status.failed))
    }
    val groups = buildList<Pair<Int, List<CatalogFamily>>> {
        if (get) {
            val recommended = listOf(JM_DICT, "names", "wanxiang", "ice", JpRefSources.ACCENTS)
            val available = visible.filter { !it.complete || it.active?.id == JpRefSources.COMMON }
            val study = available.filter { it.study }
            if (query.isNotEmpty() || ui.filter != null) {
                add(R.string.catalog_results to visible.filterNot { it.study })
                add(R.string.catalog_study to visible.filter { it.study })
            } else {
                add(R.string.catalog_recommended to recommended.mapNotNull { key -> available.firstOrNull { it.key == key } })
                add(R.string.catalog_study to study)
                add(R.string.catalog_more to available.filterNot { it.study || it.key in recommended })
                add(R.string.packs_installed to visible.filter { it !in available })
            }
        } else when (ui.sort) {
            1 -> add(R.string.catalog_space to visible.sortedByDescending { it.size })
            2 -> {
                val (on, off) = visible.partition { family -> family.enabled && family.installed.any { branch ->
                    branch.pack?.let { d.enabled(it) } ?: branch.enabled
                } }
                add(R.string.catalog_on to on)
                add(R.string.catalog_off to off)
            }
            else -> {
                for (lang in Lang.entries) add(lang.catalogLabel to visible.filter { family ->
                    !family.study && (family.installed.firstOrNull()?.lang ?: family.languages.firstOrNull()) == lang
                })
                add(R.string.catalog_study to visible.filter { it.study })
            }
        }
    }.filter { it.second.isNotEmpty() }
    if (visible.isEmpty() && (get || ui.searching)) ShelfHeading(R.string.catalog_no_results)
    groups.forEachIndexed { index, (heading, rows) ->
        ShelfHeading(heading, rows.size) {
            if (!get && index == 0) {
                val labels = listOf(R.string.packs_sort_language, R.string.packs_sort_size, R.string.packs_sort_enabled)
                var expanded by remember { mutableStateOf(false) }
                Box {
                    ShelfAction(R.drawable.art_sort, labels[ui.sort]) { expanded = true }
                    DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                        labels.forEachIndexed { i, label -> DropdownMenuItem(text = { Text(stringResource(label)) },
                            onClick = { ui.sort = i; expanded = false }) }
                    }
                }
            }
        }
        ShelfCard {
            rows.forEachIndexed { i, family ->
                if (i > 0) HorizontalDivider(Modifier.padding(start = Shelf.coverInset), color = MaterialTheme.colorScheme.outlineVariant)
                FamilyRow(family, get, tasks, actions)
            }
        }
    }
    if (!get && !ui.searching) {
        ShelfHeading(R.string.catalog_other)
        ShelfCard {
            CatalogLink(R.drawable.art_library, R.string.dict_builtin) { ui.page = CatalogPage.SOURCES }
            CatalogLink(R.drawable.art_list, R.string.catalog_priority) { ui.page = CatalogPage.REFERENCES }
            CatalogLink(R.drawable.art_refresh, R.string.packs_settings) { ui.page = CatalogPage.UPDATES }
        }
    }
}

/** Names the role of a book in search and details. */
@get:StringRes
private val CatalogFamily.category get() = when {
    study -> R.string.catalog_study
    branches.first().input != null -> R.string.catalog_input
    else -> R.string.catalog_lookup
}

/** Provides a full-width path to another management screen. */
@Composable
private fun CatalogLink(icon: Int, @StringRes title: Int, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = open).heightIn(min = Shelf.touch).padding(Shelf.pad),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Shelf.gap)) {
        Icon(painterResource(icon), null, Modifier.size(Shelf.icon), tint = MaterialTheme.colorScheme.primary)
        Text(stringResource(title), Modifier.weight(1f), fontSize = Shelf.body, fontWeight = FontWeight.Medium)
        Icon(painterResource(R.drawable.art_next), null, Modifier.size(Shelf.smallIcon), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Shows transfer failures next to the affected item, also when a sibling succeeded. */
@Composable
private fun TransferFeedback(branches: List<CatalogBranch>, tasks: Transfers) {
    val progress = tasks.progress(branches)
    if (progress != null) {
        val current = branches.firstOrNull { it.id == progress.branch }
        PackProgress(progress, current?.subject(stringResource(R.string.dict_title_language)))
        return
    }
    val error = branches.firstNotNullOfOrNull {
        (tasks.inputs[it.id] as? DictionaryDownloads.Task.Failed)?.problem ?:
            (tasks.references[it.id] as? JpRefDownloads.DownloadTask.Failed)?.problem
    }
    if (error != null) Text(stringResource(error.message), color = MaterialTheme.colorScheme.error, fontSize = Shelf.caption)
    else if (branches.any { tasks.inputs[it.id] == DictionaryDownloads.Task.Cancelled || tasks.references[it.id] == JpRefDownloads.DownloadTask.Cancelled }) {
        Note(stringResource(R.string.catalog_cancelled))
    }
}

/** Summarizes a family with its actual storage or the remaining download estimate. */
@Composable
private fun FamilyRow(family: CatalogFamily, get: Boolean, tasks: Transfers, actions: CatalogActions) {
    val context = actions.context
    val title = if (!get && family.editions) stringResource(R.string.catalog_jmdict_name) else family.title(context, actions.language)
    val update = family.installed.filter { it.id in tasks.status.available }
    val running = tasks.progress(family.branches) != null
    val installed = family.installed.isNotEmpty()
    val action = when {
        running -> R.string.dict_download_cancel
        !get && update.isNotEmpty() -> R.string.dict_update
        family.editions && get && !installed -> R.string.catalog_choose
        family.editions && get && family.active?.id == JpRefSources.COMMON -> R.string.packs_upgrade
        family.grouped && !family.complete -> if (installed) R.string.catalog_complete else R.string.catalog_download_all
        get && installed -> R.string.packs_installed
        get -> R.string.dict_download
        else -> null
    }
    val summary = when {
        get && family.active?.id == JpRefSources.COMMON -> stringResource(R.string.catalog_full_desc) + " · " + transferSize(context, family.missing)
        !get && family.grouped -> stringResource(R.string.catalog_active_parts, family.enabledCount, family.installed.size) +
            " · " + formatShortFileSize(context, family.size)
        !get || family.complete -> stringResource(R.string.catalog_words, family.entries) + " · " + formatShortFileSize(context, family.size)
        family.editions -> family.branches.joinToString(" / ") { transferSize(context, listOf(it)) }
        else -> {
            val info = if (family.grouped) stringResource(R.string.catalog_parts, family.installed.size, family.branches.size)
                else stringResource(family.category)
            info + " · " + transferSize(context, family.missing)
        }
    }
    val side: @Composable () -> Unit = {
        if (action != null) ShelfButton(action) {
            when (action) {
                R.string.dict_download_cancel -> tasks.cancel(family.branches.map { it.id })
                R.string.dict_update -> actions.download(update)
                R.string.catalog_choose, R.string.packs_installed -> actions.open(family)
                else -> actions.download(family.missing)
            }
        }
        if (!get && !running) ShelfToggle(title, family.enabled) { actions.toggle(family, it) }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().clickable { actions.open(family) }.heightIn(min = Shelf.row)
        .padding(horizontal = Shelf.pad, vertical = Shelf.gap), contentAlignment = Alignment.CenterStart) {
        val stacked = LocalDensity.current.fontScale > 1.35f || maxWidth < Shelf.narrow - Shelf.pad
        Column {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Shelf.gap)) {
                Image(painterResource(family.cover), null, Modifier.width(Shelf.cover).height(Shelf.touch))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Shelf.tiny)) {
                    Text(title, fontSize = Shelf.body, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                    if (family.editions && installed) Text(stringResource(if (family.active?.id == JpRefSources.COMMON) R.string.catalog_common else R.string.catalog_full),
                        color = MaterialTheme.colorScheme.primary, fontSize = Shelf.caption)
                    if (!running) Text(summary, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = Shelf.caption)
                    if (family.key == JpRefSources.TOMOSHI && !installed) Note(stringResource(R.string.packs_tomoshi))
                    TransferFeedback(family.branches, tasks)
                }
                if (!stacked) Row(verticalAlignment = Alignment.CenterVertically) { side() }
            }
            if (stacked) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) { side() }
        }
    }
}

/** Presents compatible branches as independent choices and JMdict editions as radio buttons. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FamilyDetail(family: CatalogFamily, d: Dictionaries, tasks: Transfers, actions: CatalogActions) {
    val context = actions.context
    val title = family.title(context, actions.language)
    val busy = tasks.progress(family.branches) != null
    var edition by rememberSaveable(family.active?.id) { mutableStateOf(family.active?.id ?: JpRefSources.COMMON) }
    val selected = if (family.editions) family.branches.first { it.id == edition } else family.branches.first()
    val missing = if (family.editions) listOf(selected).filterNot { it.installed } else family.missing
    val primary = when {
        busy -> R.string.dict_download_cancel
        missing.isEmpty() -> null
        family.grouped -> if (family.active == null) R.string.catalog_download_all else R.string.catalog_complete
        family.editions && family.active != null -> R.string.catalog_switch
        else -> R.string.dict_download
    }
    Row(Modifier.fillMaxWidth().padding(vertical = Shelf.gap), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Shelf.pad)) {
        Image(painterResource(family.cover), null, Modifier.width(Shelf.cover * 1.5f).height(Shelf.touch * 1.5f))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = Shelf.heading, fontWeight = FontWeight.Bold)
            Note((family.languages.map { stringResource(it.catalogLabel) } + stringResource(family.category)).joinToString(" · "))
            if (family.active != null) Note(stringResource(R.string.packs_space, formatShortFileSize(context, family.size)))
        }
    }
    if (family.grouped) {
        val installed = stringResource(R.string.catalog_parts, family.installed.size, family.branches.size)
        val active = if (family.installed.isEmpty()) "" else " · " + stringResource(R.string.catalog_active_parts, family.enabledCount, family.installed.size)
        Note(installed + active)
    }
    if (family.key == JpRefSources.TOMOSHI) Note(stringResource(R.string.packs_tomoshi))
    if (family.editions) {
        ShelfHeading(R.string.catalog_choose)
        ShelfCard {
            Column(Modifier.selectableGroup()) {
                family.branches.forEachIndexed { index, branch ->
                    if (index > 0) RowDivider()
                    Row(Modifier.fillMaxWidth().selectable(edition == branch.id, enabled = !busy, role = Role.RadioButton) { edition = branch.id }
                        .padding(Shelf.pad), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Shelf.gap)) {
                        RadioButton(edition == branch.id, onClick = null, enabled = !busy)
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(if (branch.id == JpRefSources.COMMON) R.string.catalog_common else R.string.catalog_full), fontWeight = FontWeight.SemiBold)
                            Note(stringResource(if (branch.id == JpRefSources.COMMON) R.string.catalog_common_desc else R.string.catalog_full_desc))
                            if (branch.installed) Note(stringResource(R.string.packs_installed))
                        }
                        Note(transferSize(context, listOf(branch)))
                    }
                }
            }
        }
        if (!selected.installed && family.active != null) Note(stringResource(R.string.packs_switch_hint))
    }
    if (missing.isNotEmpty() && !busy) Text(stringResource(R.string.packs_transfer, transferSize(context, missing)),
        Modifier.padding(top = Shelf.gap), fontSize = Shelf.label, color = MaterialTheme.colorScheme.onSurfaceVariant)
    TransferFeedback(family.branches, tasks)
    FlowRow(Modifier.fillMaxWidth().padding(vertical = Shelf.gap), horizontalArrangement = Arrangement.spacedBy(Shelf.small)) {
        if (primary != null) Button(onClick = {
            if (busy) tasks.cancel(family.branches.map { it.id }) else actions.download(missing)
        }) { Text(stringResource(primary)) }
        if (!busy && family.active != null && !family.local && (!family.editions || selected.installed)) {
            val updates = family.installed.filter { it.id in tasks.status.available }.ifEmpty { family.installed }
            OutlinedButton(onClick = { actions.download(updates) }) { Text(stringResource(R.string.dict_update)) }
        }
    }
    if (family.active != null) {
        ShelfCard {
            SwitchRow(R.string.catalog_enable, if (family.grouped) R.string.catalog_master_desc else family.category, family.enabled) { actions.toggle(family, it) }
            if (family.active.pack != null && !d.downloadsEnabled) {
                SwitchRow(R.string.dict_downloads, R.string.dict_downloads_desc, d.downloadsEnabled) { on -> actions.change { actions.store.setSources(downloads = on) } }
            }
            if (!family.grouped && !family.local) AutoSwitch(family.active, d, actions)
        }
    }
    if (family.grouped) {
        for ((lang, members) in family.branches.groupBy { it.lang }) {
            ShelfHeading(if (family.languages.size > 1 && lang != null) lang.catalogLabel else R.string.catalog_branches, members.size)
            ShelfCard {
                members.forEachIndexed { index, branch ->
                    if (index != 0) RowDivider()
                    BranchRow(branch, d, tasks, actions)
                }
            }
        }
    }
    ShelfHeading(R.string.catalog_versions)
    ShelfCard {
        val credits = (if (family.editions) listOf(selected) else family.branches).groupBy {
            listOf(it.attribution, it.license, it.input?.hosts ?: it.reference?.hosts, it.input?.notice, it.input?.checked)
        }.values
        credits.forEachIndexed { index, sources ->
                val branch = sources.first()
                if (index > 0) RowDivider()
                Inset {
                    if (credits.size > 1) Label(sources.joinToString(" · ") { it.title(actions.language) })
                    val hosts = (branch.input?.hosts ?: branch.reference?.hosts).orEmpty().joinToString(", ")
                    val info = listOf(hosts, branch.license, branch.attribution).filter { it.isNotBlank() }
                    if (info.isNotEmpty()) Text(info.joinToString(" · "), fontSize = Shelf.label)
                    if (!branch.local) Note(stringResource(if (branch.input?.checked == false) R.string.dict_source_unchecked else R.string.packs_verified))
                    branch.input?.notice?.let { Note(it) }
                    if (!family.grouped && branch.installed) Note(branch.metadata())
                }
            }
    }
    if (family.active != null && !busy) {
        ShelfHeading(R.string.catalog_manage)
        ShelfCard {
            if (!family.grouped && family.active.pack?.hasPrevious == true) CatalogLink(R.drawable.art_reset, R.string.dict_pack_rollback) {
                actions.rollback(family.active.id)
            }
            if (family.active.layer != null) CatalogLink(R.drawable.art_list, R.string.catalog_priority) { actions.ui.page = CatalogPage.REFERENCES }
            CatalogLink(R.drawable.art_trash, if (family.grouped) R.string.catalog_remove_all else R.string.dict_pack_remove) { actions.ui.remove = family }
        }
    }
}

/** Restores the previous verified files and dismisses stale update state. */
private fun CatalogActions.rollback(id: String) = change {
    store.rollBackPack(id).also { if (it) { DictionaryDownloads.clear(id); DictionaryUpdates.clear(id) } }
}

/** Shows the publisher version and compiled entry count for one installed branch. */
@Composable
private fun CatalogBranch.metadata() = stringResource(R.string.dict_jp_ref_pack_meta, entries,
    pack?.meta?.version ?: layer?.version.orEmpty().ifEmpty { "—" })

/** Retains each source's update preference independently from its active state. */
@Composable
private fun AutoSwitch(branch: CatalogBranch, d: Dictionaries, actions: CatalogActions) {
    SwitchRow(R.string.packs_auto, R.string.packs_per_pack, branch.id !in d.updates.excluded) { on ->
        actions.change { actions.store.changeOptions { it.copy(excluded = if (on) it.excluded - branch.id else it.excluded + branch.id) } }
    }
}

/** Exposes individual installation, enablement and management without changing sibling branches. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BranchRow(branch: CatalogBranch, d: Dictionaries, tasks: Transfers, actions: CatalogActions) {
    val title = branch.subject(actions.language)
    val single = CatalogFamily(branch.id, listOf(branch), true)
    val busy = branch.id in tasks.running
    var expanded by rememberSaveable(branch.id) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable(enabled = branch.installed && !busy) { expanded = !expanded }
        .padding(horizontal = Shelf.pad, vertical = Shelf.gap),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Shelf.small)) {
        Image(painterResource(branch.cover), null, Modifier.width(Shelf.cover).height(Shelf.touch).padding(end = Shelf.small))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = Shelf.body, fontWeight = FontWeight.SemiBold)
            if (branch.installed) Note(stringResource(R.string.catalog_words, branch.entries) + " · " + formatShortFileSize(actions.context, branch.size))
            else Note(stringResource(R.string.packs_transfer, transferSize(actions.context, single.branches)))
        }
        when {
            // The shared action and progress bar live above the list, even for a single selected branch.
            busy -> Unit
            !branch.installed -> ShelfButton(R.string.dict_download) { actions.download(single.branches) }
            else -> {
                ShelfToggle(title, branch.enabled) { actions.toggle(single, it) }
                IconButton(onClick = { expanded = !expanded }) {
                    Icon(painterResource(if (expanded) R.drawable.art_up else R.drawable.art_dots), stringResource(R.string.catalog_manage))
                }
            }
        }
    }
    if (expanded && branch.installed && !busy) {
        Inset { Note(branch.metadata()) }
        AutoSwitch(branch, d, actions)
        FlowRow(Modifier.padding(horizontal = Shelf.small)) {
            TextButton(onClick = { actions.download(single.branches) }) { Text(stringResource(R.string.dict_update)) }
            if (branch.pack?.hasPrevious == true) TextButton(onClick = { actions.rollback(branch.id) }) { Text(stringResource(R.string.dict_pack_rollback)) }
            TextButton(onClick = { actions.ui.remove = single }) { Text(stringResource(R.string.dict_pack_remove)) }
        }
    }
}

/** Shows scheduling constraints, consent, manual checks and installed file usage together. */
@Composable
private fun UpdateSettings(d: Dictionaries, families: List<CatalogFamily>, tasks: Transfers, actions: CatalogActions) {
    val policy = d.updates
    val status = tasks.status
    val accepted = d.onlineAccepted >= NOTICE_VERSION
    /** Saves a policy change without rebuilding typing indexes. */
    fun edit(block: (UpdateOptions) -> UpdateOptions) = actions.change { actions.store.changeOptions(edit = block) }
    ShelfCard {
        SwitchRow(R.string.packs_auto, R.string.packs_auto_desc, accepted && policy.automatic) { on ->
            if (on && !accepted) actions.request(NetworkRequest(operation = ENABLE)) else edit { it.copy(automatic = on) }
        }
    }
    ShelfHeading(R.string.catalog_conditions)
    ShelfCard {
        Inset { Choice(listOf(stringResource(R.string.packs_daily), stringResource(R.string.packs_three_days), stringResource(R.string.packs_weekly)),
            listOf(1, 3, 7).indexOf(policy.days)) { index -> edit { it.copy(days = listOf(1, 3, 7)[index]) } } }
        SwitchRow(R.string.packs_unmetered, R.string.packs_unmetered_desc, policy.unmetered) { on -> edit { it.copy(unmetered = on) } }
        SwitchRow(R.string.packs_battery, R.string.packs_battery_desc, policy.battery) { on -> edit { it.copy(battery = on) } }
        SwitchRow(R.string.packs_storage, R.string.packs_storage_desc, policy.storage) { on -> edit { it.copy(storage = on) } }
        SwitchRow(R.string.packs_disabled, R.string.packs_disabled_desc, policy.includeDisabled) { on -> edit { it.copy(includeDisabled = on) } }
    }
    ShelfHeading(R.string.catalog_space)
    ShelfCard { Inset {
        Note(stringResource(R.string.packs_space, formatShortFileSize(actions.context, families.sumOf { it.size })))
        Note(stringResource(R.string.catalog_storage_note))
        if (policy.checked > 0) Note(stringResource(R.string.packs_checked,
            java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(policy.checked))))
        if (status.checking) KotomoProgress()
        if (status.failed > 0) Note(stringResource(R.string.packs_failed, status.failed))
        if (status.available.isNotEmpty()) Label(stringResource(R.string.packs_available, catalogCount(status.available)))
        else if (status.checkedAll && status.failed == 0) Label(stringResource(R.string.packs_current))
        Button(onClick = { actions.request(NetworkRequest(operation = CHECK)) },
            enabled = !status.checking && families.any { !it.local && it.active != null }) { Text(stringResource(R.string.packs_check)) }
    } }
}

/** Draws the private word shelf, with separate import, export and recovery paths. */
@Composable
private fun PersonalShelf(d: Dictionaries, actions: CatalogActions) {
    val ui = actions.ui
    if (d.locked) {
        ProtectionSection(d, actions.store, ui)
        Note(stringResource(R.string.dict_protect_locked))
        return
    }
    CatalogBanner(stringResource(R.string.catalog_personal, d.entries.size), stringResource(R.string.catalog_personal_desc),
        R.drawable.art_plus, R.string.dict_add, !d.readOnly) {
        ui.editing = Entry(Lang.ZH, "", null, Weights.DEFAULT, Source.MANUAL)
        ui.editingExisting = false
    }
    val shortcuts = listOf(R.drawable.art_download to CatalogPage.IMPORT, R.drawable.art_upload to CatalogPage.EXPORT,
        R.drawable.art_list to CatalogPage.MANAGE)
    if (LocalDensity.current.fontScale > 1.35f) {
        Column(Modifier.padding(top = Shelf.gap), verticalArrangement = Arrangement.spacedBy(Shelf.small)) {
            shortcuts.forEach { (icon, page) -> ShelfAction(icon, page.title, Modifier.fillMaxWidth(), true) { ui.page = page } }
        }
    } else Row(Modifier.fillMaxWidth().padding(top = Shelf.gap), horizontalArrangement = Arrangement.spacedBy(Shelf.gap)) {
        shortcuts.forEach { (icon, page) -> ShelfAction(icon, page.title, Modifier.weight(1f), true) { ui.page = page } }
    }
    ShelfHeading(R.string.dict_words) { ShelfAction(R.drawable.art_gear, R.string.catalog_options) { ui.page = CatalogPage.OPTIONS } }
    ShelfSearch(ui.query, R.string.catalog_word_search) { ui.query = it }
    Spacer(Modifier.height(Shelf.gap))
    val matches = remember(d.entries, ui.query) {
        val query = ui.query.trim().replace(" ", "")
        if (query.isEmpty()) d.entries else d.entries.filter { it.text.replace(" ", "").contains(query, true) ||
            it.reading?.replace(" ", "")?.contains(query, true) == true }
    }
    ShelfCard {
        if (matches.isEmpty()) Inset { Note(stringResource(if (d.entries.isEmpty()) R.string.dict_none else R.string.catalog_no_results)) }
        matches.take(SHOWN).forEachIndexed { index, entry ->
            if (index > 0) HorizontalDivider(Modifier.padding(start = Shelf.gutter), color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().clickable(enabled = !d.readOnly) { ui.editing = entry; ui.editingExisting = true }
                .padding(horizontal = Shelf.gutter, vertical = Shelf.pad), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(entry.text, fontSize = Shelf.body, fontWeight = FontWeight.Medium)
                    val source = if (entry.source == Source.MANUAL) null else stringResource(entry.source.label)
                    Note(listOfNotNull(stringResource(entry.lang.catalogLabel), entry.reading, source).joinToString(" · "))
                }
                if (!d.readOnly) Icon(painterResource(R.drawable.art_edit), stringResource(R.string.dict_edit_title),
                    Modifier.size(Shelf.smallIcon), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (matches.size > SHOWN) Inset { Note(pluralStringResource(R.plurals.dict_more, matches.size - SHOWN, matches.size - SHOWN)) }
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
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.settings_card_gap))) {
                Choice(Lang.entries.map { stringResource(it.catalogLabel) }, lang.ordinal) { lang = Lang.entries[it] }
                OutlinedTextField(text, { text = it; exists = false }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.dict_text)) })
                if (lang != Lang.EN) {
                    OutlinedTextField(
                        reading, { reading = it; exists = false }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(stringResource(R.string.dict_reading)) },
                        supportingText = { Text(stringResource(if (lang == Lang.ZH) R.string.dict_reading_hint_zh else R.string.dict_reading_hint_ja)) },
                    )
                }
                val title = stringResource(R.string.dict_weight, weight.roundToInt())
                Label(title)
                SettingsSlider(title, weight, { weight = it }, valueRange = 0f..Weights.MAX.toFloat(), steps = Weights.MAX / WEIGHT_STEP - 1)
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
                Choice(Lang.entries.map { stringResource(it.catalogLabel) }, p.lang.ordinal) { check(p.copy(lang = Lang.entries[it])) }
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

/** Exports in the requested format and refuses a plaintext fallback for a protected dictionary. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExportSection(d: Dictionaries, ui: DictionaryUi) {
    val context = LocalContext.current
    val exportError = stringResource(R.string.catalog_error)
    val scope = rememberCoroutineScope()
    val store = remember { DictionaryStore.get(context) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val format = ui.exportFormat
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                val text = Formats.write(d.entries, format)
                val bytes = store.sealExport(text, format) ?: if (d.protected) return@withContext false else text.toByteArray()
                runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } != null }.getOrDefault(false)
            }
            ui.message = if (saved) null else exportError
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
        }
    }
}

/** Shows the received bytes and the current conversion or installation step. */
@Composable
private fun PackProgress(p: Progress, branch: String?) {
    val stage = progress(LocalContext.current, p)
    val text = when {
        branch != null && p.files > 1 -> "$stage · $branch  ${p.file}/${p.files}"
        branch != null -> "$stage · $branch"
        else -> stage
    }
    Column(Modifier.fillMaxWidth().padding(top = Shelf.small)) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        KotomoProgress(fraction = p.fraction)
    }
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

/** Reorders all installed lookup layers independently of display sorting and imports local files. */
@Composable
private fun ReferenceOrder(jpState: JpRefDictionaries, actions: CatalogActions) {
    val context = LocalContext.current
    val importName = stringResource(R.string.dict_source_import)
    val jpStore = actions.jpStore
    val importState by JpRefDownloads.importState.collectAsState()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            JpRefDownloads.clearImportState()
            JpRefDownloads.importLocal(context, uri, fallbackName = importName)
        }
    }

    if (jpState.packs.isNotEmpty()) ShelfCard {
        jpState.packs.forEachIndexed { index, pack ->
            if (index > 0) RowDivider()
            Row(Modifier.fillMaxWidth().padding(Shelf.gap), verticalAlignment = Alignment.CenterVertically) {
                Text(JpRefSources.of(pack.id)?.title(actions.language) ?: pack.title, Modifier.weight(1f), fontSize = Shelf.body)
                IconButton(enabled = index > 0 && !jpState.readOnly, onClick = { actions.change { jpStore.move(pack.id, -1) } }) {
                    Icon(painterResource(R.drawable.art_up), stringResource(R.string.dict_jp_ref_move_up))
                }
                IconButton(enabled = index < jpState.packs.lastIndex && !jpState.readOnly, onClick = { actions.change { jpStore.move(pack.id, 1) } }) {
                    Icon(painterResource(R.drawable.art_down), stringResource(R.string.dict_jp_ref_move_down))
                }
            }
        }
    }
    Spacer(Modifier.height(Shelf.gap))
    Section(stringResource(R.string.dict_jp_ref_title)) {
        Inset { Note(stringResource(R.string.dict_jp_ref_note)) }
        Inset {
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
    }
}

/** Localizes validation failures for local reference files. */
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
@OptIn(ExperimentalLayoutApi::class)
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
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.settings_group_gap))) {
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
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.settings_card_gap))) {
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
