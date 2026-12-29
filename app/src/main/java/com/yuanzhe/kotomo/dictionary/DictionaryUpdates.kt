package com.yuanzhe.kotomo.dictionary

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex

/** Per-device download policy in the versioned dictionary state. Consent remains separate from defaults. */
data class UpdateOptions(
    val automatic: Boolean = true,
    val unmetered: Boolean = true,
    val battery: Boolean = true,
    val storage: Boolean = true,
    val days: Int = 1,
    val includeDisabled: Boolean = false,
    val excluded: Set<String> = emptySet(),
    val checked: Long = 0,
    val skipped: Map<String, String> = emptyMap(),
) {
    /** Decides whether a scheduled check can touch this installed source. */
    fun permits(id: String, enabled: Boolean, consent: Int): Boolean = consent >= DictionaryUpdates.NOTICE && automatic &&
        id !in excluded && (enabled || includeDisabled)

    /** Preserves newer options when editing this version's switches. */
    internal fun json(extra: Map<String, Any?>) = extra + mapOf(
        "automatic" to automatic, "unmetered" to unmetered, "battery" to battery, "storage" to storage,
        "days" to days.toLong(), "include_disabled" to includeDisabled, "excluded" to excluded.sorted(), "checked_utc_ms" to checked, "skipped" to skipped,
    )

    companion object {
        /** Reads only recognized values from the settings object. */
        internal fun read(root: Map<String, Any?>): UpdateOptions {
            val o = root.obj("updates") ?: return UpdateOptions()
            return UpdateOptions(o["automatic"] != false, o["unmetered"] != false, o["battery"] != false, o["storage"] != false,
                o.long("days")?.takeIf { it == 1L || it == 3L || it == 7L }?.toInt() ?: 1, o["include_disabled"] == true,
                o.list("excluded").orEmpty().filterIsInstance<String>().toSet(), o.long("checked_utc_ms") ?: 0,
                o.obj("skipped").orEmpty().mapNotNull { (id, v) -> (v as? String)?.let { id to it } }.toMap())
        }
    }
}

/** Checks only installed public catalog entries and serializes large conversions with manual installs. */
object DictionaryUpdates {
    const val NOTICE = 2
    private const val JOB_ID = 0x6b6f7403
    internal val installLock = Mutex()
    private val checkLock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Exposes only public source identifiers and progress, never input or imported dictionary data. */
    data class Status(val checking: Boolean = false, val available: Set<String> = emptySet(), val failed: Int = 0, val checkedAll: Boolean = false)
    private val current = MutableStateFlow(Status())
    val state = current.asStateFlow()

    /** Drops a stale update badge after a manual install, rollback or removal. */
    internal fun clear(id: String) = current.update { it.copy(available = it.available - id, checkedAll = false) }

    /** Registers one periodic job after first disclosure. Unchanged preferences preserve the next run. */
    fun schedule(context: Context, d: Dictionaries) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        val previous = scheduler.getPendingJob(JOB_ID)
        val opt = d.updates
        if (!opt.automatic || d.onlineAccepted < NOTICE) {
            if (previous != null) scheduler.cancel(JOB_ID)
            return
        }
        val period = TimeUnit.DAYS.toMillis(opt.days.toLong())
        val network = if (opt.unmetered) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY
        @Suppress("DEPRECATION")
        if (previous != null && previous.intervalMillis == period && previous.networkType == network &&
            previous.isRequireBatteryNotLow == opt.battery && previous.isRequireStorageNotLow == opt.storage) return
        scheduler.schedule(JobInfo.Builder(JOB_ID, ComponentName(context, DictionaryUpdateJob::class.java))
            .setPeriodic(period).setRequiredNetworkType(network).setRequiresBatteryNotLow(opt.battery)
            .setRequiresStorageNotLow(opt.storage).setPersisted(true).build())
    }

    /** Runs an explicit check or update-all independently of rotation. */
    fun check(context: Context, install: Boolean) {
        val app = context.applicationContext
        scope.launch { run(app, install, scheduled = false) }
    }

    /** Revalidates consent, current installation and scheduled opt-outs before a transfer or swap. */
    internal fun eligible(d: Dictionaries, pack: InstalledPack, scheduled: Boolean, revision: String? = null): Boolean {
        val id = pack.meta.id
        if (d.onlineAccepted < NOTICE) return false
        val current = d.packs.firstOrNull { it.meta == pack.meta } ?: return false
        if (revision != null && revision == pack.meta.extra.str("revision")) return false
        if (!scheduled) return true
        return d.updates.permits(id, d.enabled(current), d.onlineAccepted) &&
            (revision == null || revision != d.updates.skipped[id])
    }

    /** Stops work with the scheduler and waits until the job has released any shared files. */
    private suspend fun awaitInstall(job: Job) {
        try { job.join() } finally {
            if (!job.isCompleted) withContext(NonCancellable) { job.cancelAndJoin() }
        }
    }

    /** Performs a cancellable pass, comparing full digests even when two releases share a date. */
    internal suspend fun run(app: Context, install: Boolean, scheduled: Boolean): Boolean {
        if (!checkLock.tryLock()) return true
        val available = linkedSetOf<String>()
        val checks = File(app.cacheDir, "checks")
        var failures = 0
        try {
            val store = DictionaryStore.get(app)
            val d = withTimeoutOrNull(30000) { store.state.first { it.generation > 0 } } ?: return false
            if (d.onlineAccepted < NOTICE || scheduled && !d.updates.automatic) return true
            val jp = JpRefStore.get(app)
            val refs = withTimeoutOrNull(30000) { jp.state.first { it.generation > 0 } } ?: return false
            current.value = Status(checking = true)
            val client = Downloader(HttpsTransport())
            val installed = d.packs.associateBy { it.meta.id }
            for (family in PackFamilies.groups.values) {
                val changed = mutableMapOf<String, String>()
                for (source in family) {
                    val pack = installed[source.id] ?: continue
                    currentCoroutineContext().ensureActive()
                    if (!eligible(store.state.value, pack, scheduled)) continue
                    try {
                        val revision = client.revision(source, checks)
                        if (eligible(store.state.value, pack, scheduled, revision)) changed[source.id] = revision
                    } catch (_: DownloadException) { failures++ } catch (_: IOException) { failures++ }
                }
                available += changed.keys
                if (!install || changed.isEmpty()) continue
                currentCoroutineContext().ensureActive()
                val sources = family.filter { it.id in changed }
                val replacing = changed.keys.associateWith { installed.getValue(it).meta }
                val job = DictionaryDownloads.enqueue(app, sources, replacing, client) { now ->
                    changed.all { (id, revision) -> eligible(now, installed.getValue(id), scheduled, revision) }
                } ?: continue
                awaitInstall(job)
                for (id in changed.keys) {
                    if (DictionaryDownloads.tasks.value[id] is DictionaryDownloads.Task.Done) available -= id else failures++
                }
            }
            for (id in refs.packs.filter { it.sourceKind == "download" }.map { it.id }.distinct()) {
                currentCoroutineContext().ensureActive()
                val now = store.state.value
                val layers = jp.state.value
                val ref = layers.packs.firstOrNull { it.id == id && it.sourceKind == "download" } ?: continue
                if (id == JpRefSources.COMMON && refs.packs.any { it.id == JpRefSources.FULL }) continue
                if (now.onlineAccepted < NOTICE || scheduled && !now.updates.permits(id, layers.enabled(ref), now.onlineAccepted)) continue
                val reference = JpRefSources.of(id) ?: continue
                try {
                    val token = reference.resolve(client).sha256
                    if (token == ref.extra.str("revision") || scheduled && token == now.updates.skipped[id]) continue
                    available += id
                    if (!install) continue
                    currentCoroutineContext().ensureActive()
                    val policy = store.state.value
                    val latest = jp.state.value
                    val stillInstalled = latest.packs.firstOrNull { it.id == id && it.sourceKind == "download" } ?: continue
                    if (policy.onlineAccepted < NOTICE || scheduled && !policy.updates.permits(id, latest.enabled(stillInstalled), policy.onlineAccepted)) continue
                    val job = JpRefDownloads.startDownload(app, reference, app.getString(com.yuanzhe.kotomo.R.string.dict_title_language), ref) ?: continue
                    awaitInstall(job)
                    if (JpRefDownloads.tasks.value[id] is JpRefDownloads.DownloadTask.Done) available -= id
                    else failures++
                } catch (_: DownloadException) { failures++ } catch (_: IOException) { failures++ }
            }
            store.changeOptions { it.copy(checked = System.currentTimeMillis()) }
            return failures == 0
        } finally {
            checks.deleteRecursively()
            current.value = Status(false, available.toSet(), failures, !scheduled && current.value.checking && currentCoroutineContext().isActive)
            checkLock.unlock()
        }
    }
}

/** Ties the lifetime of scheduled downloads to Android's job constraints. */
class DictionaryUpdateJob : JobService() {
    private var work: Job? = null

    /** Starts the pass outside the main thread and hands completion back to Android. */
    override fun onStartJob(params: JobParameters): Boolean {
        work = CoroutineScope(Dispatchers.IO).launch {
            val done = DictionaryUpdates.run(applicationContext, install = true, scheduled = true)
            withContext(Dispatchers.Main) { jobFinished(params, !done) }
        }
        return true
    }

    /** Cancels the current file and allows a retry when constraints are met again. */
    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }
}
