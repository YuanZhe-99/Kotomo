package com.yuanzhe.kotomo.dictionary

import android.content.Context
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.util.zip.CRC32
import java.util.zip.ZipFile
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocketFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withLock

/** One HTTP response a [Transport] opened: the status, the declared length (-1 unknown), a redirect target, the body. */
class Response(val code: Int, val length: Long, val location: String?, val body: InputStream, private val done: () -> Unit = {}) : Closeable {
    override fun close() {
        runCatching { body.close() }
        done()
    }
}

/**
 * Opens one HTTPS request without following redirects: Kotomo's only contact with the network
 * (PLAN §14 "联网"). Tests use [HttpsTransport] against a local HTTPS server.
 */
fun interface Transport {
    /** Requests [url] (GET); throws [IOException] when it cannot be reached. */
    fun get(url: String): Response
}

/**
 * Kotomo's transport: HTTPS only, through the platform's TLS and certificate checks.
 * Inputs: sockets replaces the TLS socket factory (tests trust their own certificate with it).
 * Notes: never follows redirects itself ([Downloader] does, to HTTPS only); sends no cookies, no
 * identifiers and nothing typed, only the request line and a fixed User-Agent.
 */
class HttpsTransport(private val sockets: SSLSocketFactory? = null) : Transport {
    override fun get(url: String): Response {
        val c = URL(url).openConnection() as? HttpsURLConnection ?: throw DownloadException(DownloadProblem.INSECURE)
        sockets?.let { c.sslSocketFactory = it }
        c.instanceFollowRedirects = false
        c.useCaches = false
        c.connectTimeout = TIMEOUT_MS
        c.readTimeout = TIMEOUT_MS
        c.setRequestProperty("User-Agent", "Kotomo")
        c.setRequestProperty("Accept-Encoding", "identity")
        val code = c.responseCode
        val body = if (code in 200..299) c.inputStream else c.errorStream ?: java.io.ByteArrayInputStream(ByteArray(0))
        return Response(code, c.contentLengthLong, c.getHeaderField("Location"), body) { c.disconnect() }
    }

    private companion object {
        const val TIMEOUT_MS = 30_000
    }
}

/** Why a download did not install. */
enum class DownloadProblem { INSECURE, NETWORK, HTTP, SIZE, HASH, UNPACK, EMPTY, STORAGE }

/** Thrown by [Downloader] with the reason. */
class DownloadException(val problem: DownloadProblem, cause: Throwable? = null) : Exception(problem.name, cause)

/** Reports measured bytes on the network and the actual branch and ordinal during local indexing. */
data class Progress(val step: Step, val file: Int = 0, val files: Int = 0, val done: Long = 0, val total: Long = -1, val branch: String? = null) {
    enum class Step { DOWNLOAD, CONVERT, STORE }

    /** Uses a moving segment when the size is unknown. During indexing, only finished branches count. */
    val fraction: Float? get() = when {
        step == Step.DOWNLOAD -> if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
        files > 1 && file > 1 -> (file - 1).toFloat() / files
        else -> null
    }
}

/** What an install did: the pack, its words and the lines dropped by reason. */
data class Installed(val pack: PackInfo, val count: Int, val drops: Map<Drop, Int>)

/**
 * Downloads a dictionary straight from where it is published and converts it on the device
 * (PLAN §10.5, ADR-011): GitHub release assets checked against the SHA-256 GitHub publishes,
 * plain files protected by HTTPS only, then [DictionarySource.convert] and [DictionaryStore.install].
 *
 * Inputs: transport opens requests; api is GitHub's API root (a local server in tests); clock
 * gives UTC milliseconds.
 * Notes: blocking I/O inside suspend functions: call on the IO dispatcher. Cancellation is
 * checked between chunks and between steps; a cancelled or failed install leaves the installed
 * version untouched. Everything received is untrusted: redirects must stay on HTTPS, sizes are
 * capped while reading, digests are compared, archives are unpacked to a capped size.
 */
class Downloader(
    private val transport: Transport,
    private val api: String = "https://api.github.com",
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** One verified transfer, independent of any individual archive member. */
    private data class Transfer(val file: File, val revision: String, val date: String?)

    private val releases = HashMap<String, Asset>()
    private val checked = HashMap<String, Transfer>()
    private var checkDir: File? = null

    /** Resolves the same release for every member throughout one check and its ensuing update. */
    private fun resolve(input: Input.Release) = releases.getOrPut(input.transferKey) { asset(input.repo, input.asset) }

    /** Computes one token per branch. The caller owns [work] until all raw files have been reused. */
    internal suspend fun revision(source: DictionarySource, work: File): String {
        checkDir = work
        val parts = ArrayList<String>()
        for (input in source.inputs) {
            currentCoroutineContext().ensureActive()
            parts += when (input) {
                is Input.Release -> resolve(input).sha256
                is Input.Plain -> input.sha256 ?: checked.getOrPut(input.transferKey) {
                    work.mkdirs()
                    val tmp = File.createTempFile("check-", ".tmp", work)
                    fetch(input.url, tmp, null, null) { _, _ -> }
                    Transfer(tmp, sha256(tmp), input.revision)
                }.revision
            }
        }
        return parts.joinToString("/")
    }
    /** One release asset: its download address, size, SHA-256 (lowercase hex) and update date. */
    data class Asset(val url: String, val size: Long, val sha256: String, val date: String)

    /**
     * Opens [url], following at most [MAX_REDIRECTS] redirects, each to an HTTPS address.
     * Throws [DownloadException]: INSECURE for a non-HTTPS address, NETWORK when unreachable,
     * HTTP for any status but 200.
     */
    private fun open(url: String): Response {
        var at = url
        repeat(MAX_REDIRECTS + 1) {
            if (!at.startsWith("https://")) throw DownloadException(DownloadProblem.INSECURE)
            val r = try {
                transport.get(at)
            } catch (e: DownloadException) {
                throw e
            } catch (e: IOException) {
                throw DownloadException(DownloadProblem.NETWORK, e)
            }
            if (r.code in 300..399 && r.location != null) {
                r.close()
                at = try { URI.create(at).resolve(r.location).toString() }
                catch (e: IllegalArgumentException) { throw DownloadException(DownloadProblem.HTTP, e) }
                return@repeat
            }
            if (r.code != 200) {
                r.close()
                throw DownloadException(DownloadProblem.HTTP)
            }
            return r
        }
        throw DownloadException(DownloadProblem.HTTP)
    }

    /**
     * Finds the asset of [repo]'s latest release whose name matches [name].
     * Throws [DownloadException] HASH when GitHub lists no SHA-256 digest for it, HTTP when the
     * release or the asset is missing.
     */
    fun asset(repo: String, name: Regex, limit: Long = MAX_DOWNLOAD): Asset {
        val text = open("$api/repos/$repo/releases/latest").use { r -> read(r, MAX_API) { _, _ -> }.toString(Charsets.UTF_8) }
        @Suppress("UNCHECKED_CAST")
        val release = runCatching { Json.parse(text) as Map<String, Any?> }.getOrNull() ?: throw DownloadException(DownloadProblem.HTTP)
        @Suppress("UNCHECKED_CAST")
        val asset = release.list("assets")?.mapNotNull { it as? Map<String, Any?> }?.firstOrNull { name.matches(it.str("name").orEmpty()) }
            ?: throw DownloadException(DownloadProblem.HTTP)
        val digest = asset.str("digest")?.removePrefix("sha256:")?.takeIf { SHA256.matches(it) } ?: throw DownloadException(DownloadProblem.HASH)
        val url = asset.str("browser_download_url")?.takeIf { it.startsWith("https://") } ?: throw DownloadException(DownloadProblem.INSECURE)
        val size = asset.long("size")?.takeIf { it in 1..limit } ?: throw DownloadException(DownloadProblem.SIZE)
        return Asset(url, size, digest, asset.str("updated_at")?.take(10) ?: today())
    }

    /**
     * Downloads [url] into [dest].
     * Inputs: size and sha256, when the source publishes them, must match; progress receives the
     * bytes so far and the expected total (-1 unknown).
     * Throws [DownloadException]: SIZE above [MAX_DOWNLOAD], above the response's own length or not
     * the published size, HASH when the digest differs, NETWORK when the connection breaks (a read
     * fails, or the body ends before the response's own length), STORAGE when [dest] cannot be
     * written.
     * Notes: a connection cut short may surface as a failed read or as a clean end of stream,
     * depending on how the server or the network closes it; both are NETWORK.
     */
    suspend fun fetch(url: String, dest: File, size: Long?, sha256: String?, limit: Long = MAX_DOWNLOAD, progress: (Long, Long) -> Unit) {
        val digest = MessageDigest.getInstance("SHA-256")
        open(url).use { r ->
            val total = size ?: r.length
            if (total > limit) throw DownloadException(DownloadProblem.SIZE)
            val out = try {
                dest.parentFile?.mkdirs()
                dest.outputStream()
            } catch (e: IOException) {
                throw DownloadException(DownloadProblem.STORAGE, e)
            }
            out.use {
                val buffer = ByteArray(CHUNK)
                var got = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = try {
                        r.body.read(buffer)
                    } catch (e: IOException) {
                        throw DownloadException(DownloadProblem.NETWORK, e)
                    }
                    if (n < 0) break
                    got += n
                    if (got > limit || (size != null && got > size)) throw DownloadException(DownloadProblem.SIZE)
                    digest.update(buffer, 0, n)
                    try {
                        it.write(buffer, 0, n)
                    } catch (e: IOException) {
                        throw DownloadException(DownloadProblem.STORAGE, e)
                    }
                    progress(got, total)
                }
                if (r.length >= 0 && got < r.length) throw DownloadException(DownloadProblem.NETWORK)
                if ((size != null && got != size) || (r.length >= 0 && got != r.length)) throw DownloadException(DownloadProblem.SIZE)
            }
        }
        if (sha256 != null && hex(digest.digest()) != sha256) throw DownloadException(DownloadProblem.HASH)
    }

    /**
     * Downloads, converts and installs [source] into [store], working in [work] (emptied first,
     * deleted after).
     * Returns: what was installed. Throws [DownloadException] (EMPTY when no word survives the
     * checks) or [CancellationException]; the installed version stays as it was then.
     */
    suspend fun install(source: DictionarySource, store: DictionaryStore, work: File, replacing: PackInfo? = null, progress: (Progress) -> Unit): Installed =
        installGroup(listOf(source), store, work, listOfNotNull(replacing).associateBy { it.id }, progress = progress).single()

    /** Fetches each distinct archive once, then converts one branch at a time with bounded scratch space. */
    internal suspend fun installGroup(
        sources: List<DictionarySource>,
        store: DictionaryStore,
        work: File,
        replacing: Map<String, PackInfo> = emptyMap(),
        allowed: (Dictionaries) -> Boolean = { true },
        progress: (Progress) -> Unit,
    ): List<Installed> {
        val branches = sources.associateBy { it.id }
        val inputs = branches.values.flatMap { it.inputs }.distinctBy { it.transferKey }
        work.deleteRecursively()
        try {
            val transfers = mutableMapOf<String, Transfer>()
            inputs.forEachIndexed { i, input ->
                currentCoroutineContext().ensureActive()
                if (!allowed(store.state.value)) throw CancellationException()
                val key = input.transferKey
                val cached = checked[key]
                if (cached != null) {
                    transfers[key] = cached
                    return@forEachIndexed
                }
                val shared = checkDir?.takeIf { key in PackFamilies.sharedInputs }
                val raw = if (shared == null) File(work, "download-$i") else {
                    shared.mkdirs()
                    File.createTempFile("shared-", ".tmp", shared)
                }
                val report = { done: Long, total: Long -> progress(Progress(Progress.Step.DOWNLOAD, i + 1, inputs.size, done, total)) }
                val transfer = when (input) {
                    is Input.Release -> {
                        val asset = resolve(input)
                        fetch(asset.url, raw, asset.size, asset.sha256, progress = report)
                        Transfer(raw, asset.sha256, asset.date)
                    }
                    is Input.Plain -> {
                        fetch(input.url, raw, null, input.sha256, progress = report)
                        Transfer(raw, input.sha256 ?: sha256(raw), input.revision)
                    }
                }
                transfers[key] = transfer
                if (shared != null) checked[key] = transfer
            }
            val results = mutableListOf<Installed>()
            val scratch = File(work, "convert")
            val installed = store.installBatch(branches.keys, replacing, allowed) { id ->
                scratch.deleteRecursively()
                scratch.mkdirs()
                progress(Progress(Progress.Step.CONVERT, results.size + 1, branches.size, branch = id))
                val source = branches.getValue(id)
                val parts = source.inputs.map { transfers.getValue(it.transferKey) }
                val files = source.inputs.mapIndexed { i, input ->
                    val member = when (input) {
                        is Input.Release -> input.member
                        is Input.Plain -> input.member
                    }
                    val archive = parts[i].file
                    if (member == null) archive else unzip(archive, member, File(scratch, "file-$i"))
                }
                val conversion = try {
                    source.convert(files, scratch, currentCoroutineContext()[Job])
                } catch (e: IOException) {
                    throw DownloadException(DownloadProblem.UNPACK, e)
                }
                if (conversion.size == 0) throw DownloadException(DownloadProblem.EMPTY)
                currentCoroutineContext().ensureActive()
                progress(Progress(Progress.Step.STORE, results.size + 1, branches.size, branch = id))
                val pack = PackInfo(
                    id = id, titles = source.titles, lang = source.lang, category = source.category, license = source.license,
                    attribution = source.attribution, version = parts.firstNotNullOfOrNull { it.date } ?: today(), checked = source.checked,
                    extra = buildMap {
                        put("license_url", source.licenseUrl)
                        put("revision", parts.joinToString("/") { it.revision })
                        source.notice?.let { put("notice", it) }
                        if (source.compiled) put("compiled", true)
                        put("dropped", conversion.drops.entries.associate { (k, v) -> k.name.lowercase() to v.toLong() })
                    },
                )
                val aliases = File(scratch, JapaneseSources.ALIASES).takeIf { source.format == SourceFormat.NAMES && it.isFile }
                results += Installed(pack, conversion.size, conversion.drops.toMap())
                conversion.content(pack, aliases)
            }
            if (!installed) throw DownloadException(DownloadProblem.STORAGE)
            return results
        } finally {
            work.deleteRecursively()
        }
    }

    /**
     * Unpacks [member] of the zip archive [zip] into [dest].
     * Throws [DownloadException] UNPACK when it is missing, the archive is damaged, or it unpacks
     * to more than [MAX_UNPACKED] bytes.
     */
    internal suspend fun unzip(zip: File, member: String, dest: File): File {
        try {
            ZipFile(zip).use { z ->
                val e = z.getEntry(member) ?: throw DownloadException(DownloadProblem.UNPACK)
                if (e.isDirectory || e.size !in 0..MAX_UNPACKED) throw DownloadException(DownloadProblem.UNPACK)
                z.getInputStream(e).use { stream ->
                    dest.outputStream().use { out ->
                        val buffer = ByteArray(CHUNK)
                        val crc = CRC32()
                        var total = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = stream.read(buffer)
                            if (n < 0) break
                            total += n
                            if (total > MAX_UNPACKED) throw DownloadException(DownloadProblem.UNPACK)
                            crc.update(buffer, 0, n)
                            out.write(buffer, 0, n)
                        }
                        if (total != e.size || crc.value != e.crc) throw DownloadException(DownloadProblem.UNPACK)
                    }
                    return dest
                }
            }
        } catch (e: IOException) {
            throw DownloadException(DownloadProblem.UNPACK, e)
        }
    }

    /** Reads a whole response of at most [max] bytes. */
    private fun read(r: Response, max: Long, progress: (Long, Long) -> Unit): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(CHUNK)
        try {
            while (true) {
                val n = r.body.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > max) throw DownloadException(DownloadProblem.SIZE)
                progress(out.size().toLong(), r.length)
            }
        } catch (e: IOException) {
            throw DownloadException(DownloadProblem.NETWORK, e)
        }
        return out.toByteArray()
    }

    private fun today(): String = Instant.ofEpochMilli(clock()).atOffset(ZoneOffset.UTC).toLocalDate().toString()

    /** Checksums a downloaded file in bounded blocks, including raw sources without release metadata. */
    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(CHUNK)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return hex(digest.digest())
    }

    companion object {
        /** The largest file downloaded, and the largest file unpacked from an archive. */
        const val MAX_DOWNLOAD = 64L * 1024 * 1024
        const val MAX_UNPACKED = 256L * 1024 * 1024
        private const val MAX_API = 4L * 1024 * 1024
        private const val MAX_REDIRECTS = 5
        private const val CHUNK = 64 * 1024
        private val SHA256 = Regex("[0-9a-f]{64}")

        private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    }
}

/**
 * Runs the settings' dictionary downloads in the background, outside any screen, so they survive
 * the page being rebuilt (dark mode, rotation) and can be cancelled (PLAN §10.5).
 *
 * Notes: one install per source at a time; [tasks] holds each source's last state until the
 * settings clear it. Nothing here runs on the key path; the keyboard sees a finished install
 * through [DictionaryStore.state].
 */
object DictionaryDownloads {
    /** One source's download: running with its progress, finished, failed or cancelled. */
    sealed interface Task {
        data class Running(val progress: Progress) : Task
        data class Done(val installed: Installed) : Task
        data class Failed(val problem: DownloadProblem) : Task
        data object Cancelled : Task
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = HashMap<String, Job>()
    private val _tasks = MutableStateFlow<Map<String, Task>>(emptyMap())
    /** The downloads started in this process, by source id. */
    val tasks: StateFlow<Map<String, Task>> get() = _tasks

    /**
     * Starts installing [source] unless it is already running.
     * Side effects: connects to the source's hosts; writes into the app's cache and dictionary
     * files. The caller checks the person accepted the notice first ([DictionaryStore.acceptOnline]).
     */
    fun start(context: Context, source: DictionarySource, replacing: PackInfo? = null): Job? =
        enqueue(context, listOf(source), listOfNotNull(replacing).associateBy { it.id }, Downloader(HttpsTransport()))

    /** Installs a selection after consent, retaining switches and checking that updates are still current. */
    fun startGroup(context: Context, sources: List<DictionarySource>): Job? {
        val ids = sources.mapTo(mutableSetOf()) { it.id }
        val replacing = DictionaryStore.get(context).state.value.packs.map { it.meta }.filter { it.id in ids }.associateBy { it.id }
        return enqueue(context, sources, replacing, Downloader(HttpsTransport()))
    }

    /** Reserves all requested IDs for one cancellable job and publishes progress to every branch. */
    @Synchronized
    internal fun enqueue(
        context: Context,
        sources: List<DictionarySource>,
        replacing: Map<String, PackInfo>,
        client: Downloader,
        allowed: (Dictionaries) -> Boolean = { true },
    ): Job? {
        val ids = sources.mapTo(linkedSetOf()) { it.id }
        if (ids.isEmpty() || ids.any { jobs[it]?.isCompleted == false }) return null
        val app = context.applicationContext
        val store = DictionaryStore.get(app)
        /** Changes all members in a single emission so the family never displays mixed progress. */
        fun report(task: Task) = _tasks.update { it + ids.associateWith { task } }
        report(Task.Running(Progress(Progress.Step.DOWNLOAD)))
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                DictionaryUpdates.installLock.withLock {
                    val work = File(app.cacheDir, "dictionaries/transfer")
                    val results = client.installGroup(sources, store, work, replacing, allowed) { report(Task.Running(it)) }
                    _tasks.update { tasks -> tasks + results.associate { it.pack.id to Task.Done(it) } }
                    ids.forEach(DictionaryUpdates::clear)
                }
            } catch (_: CancellationException) {
                report(Task.Cancelled)
            } catch (e: DownloadException) {
                report(Task.Failed(e.problem))
            } catch (_: IOException) {
                report(Task.Failed(DownloadProblem.STORAGE))
            } catch (_: IllegalArgumentException) {
                report(Task.Failed(DownloadProblem.UNPACK))
            }
        }
        ids.forEach { jobs[it] = job }
        job.invokeOnCompletion { cause ->
            synchronized(this) {
                if (cause is CancellationException && jobs[ids.first()] === job && _tasks.value[ids.first()] is Task.Running) report(Task.Cancelled)
                ids.forEach { jobs.remove(it, job) }
            }
        }
        job.start()
        return job
    }

    /** Cancels [id]'s download; the installed version stays. */
    @Synchronized
    fun cancel(id: String) {
        jobs[id]?.cancel()
    }

    /** Forgets a finished task's state. */
    fun clear(id: String) = _tasks.update { if (it[id] is Task.Running) it else it - id }

}
