package com.yuanzhe.kotomo.ime

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import com.yuanzhe.kotomo.dictionary.DictionaryFormat
import com.yuanzhe.kotomo.engine.Rime
import java.io.File

/**
 * Lays out librime's files under filesDir/rime and records what was deployed.
 *
 * Notes: `shared/` holds the data extracted from the assets, in device-protected storage so the
 * keyboard can read it before the first unlock (Direct Boot, PLAN §8.1); [lockedUser] is the
 * throwaway user directory librime uses until then. `user/` the deployed `build/` the
 * keyboard reads plus the user dictionary, Kotomo's run-time tables and the fuzzy-pinyin rule
 * file ([fuzzy]), `staging/` a deploy in progress. `deployed` names the app version and the
 * fuzzy-pinyin rules ([Fuzzy.hash]) whose data `user/build` holds; `deploy.txt` the last deploy's time and memory;
 * `status.txt` what the deploy process is doing or why it failed (no typed text, only step
 * names and error messages).
 */
class RimeFiles(context: Context) {
    val root = File(context.filesDir, "rime")
    private val deviceRoot = File(context.createDeviceProtectedStorageContext().filesDir, "rime")
    val shared = File(deviceRoot, "shared")
    /** librime's user directory before the first unlock: device-protected, emptied each time, nothing learned. */
    val lockedUser = File(deviceRoot, "locked-user")
    val user = File(root, "user")
    val staging = File(root, "staging")
    private val deployed = File(root, "deployed")
    /** The fuzzy-pinyin rule file the settings ask for ([Fuzzy.yaml]); absent when no rule is on. */
    val fuzzy = File(user, Fuzzy.FILE)
    /** The compiled-pack source dictionary when large Chinese packs are enabled; absent otherwise. */
    val packs = File(user, DictionaryFormat.PACKS_BIN_DICT)
    /** In a staged deploy: the [Fuzzy.hash] of the rule file that deploy compiled. */
    private val stagedFuzzy = File(staging, "fuzzy.hash")
    /** In a staged deploy: the [packsHash] of the compiled-pack source that deploy compiled. */
    private val stagedPacks = File(staging, "packs.hash")
    private val report = File(root, "deploy.txt")
    private val statusFile = File(root, "status.txt")

    /** Where a deploy stands, as the status file records it. */
    sealed interface Status {
        data object Running : Status
        data object Done : Status
        /** The app shipped compiled data; it was unpacked, nothing compiled on the phone. */
        data object Prebuilt : Status
        /** The build works, but some deploy tasks failed ([tasks] names them). */
        data class Partial(val tasks: String) : Status
        data class Failed(val reason: String) : Status
    }

    /** Records the deploy's [status] (deploy process). */
    fun writeStatus(status: Status) {
        root.mkdirs()
        statusFile.writeText(
            when (status) {
                Status.Running -> "running"
                Status.Done -> "done"
                Status.Prebuilt -> "prebuilt"
                is Status.Partial -> "partial ${status.tasks}"
                is Status.Failed -> "failed ${status.reason}"
            },
        )
    }

    /** Reads the recorded deploy status, or null before the first deploy. */
    fun readStatus(): Status? = runCatching { statusFile.readText() }.getOrNull()?.let {
        when {
            it == "running" -> Status.Running
            it == "done" -> Status.Done
            it == "prebuilt" -> Status.Prebuilt
            it.startsWith("partial ") -> Status.Partial(it.removePrefix("partial "))
            it.startsWith("failed ") -> Status.Failed(it.removePrefix("failed "))
            else -> null
        }
    }

    private val sharedStamp = File(shared, ".stamp")
    /** Identifies a complete shared installation, including builds without precompiled tables. */
    private val sharedReady get() = sharedStamp.isFile && sharedStamp.readText() == stamp
    private val checkFile = File(root, "check.txt")

    /** Records what the keyboard found when it opened librime (keyboard process). */
    fun writeCheck(text: String) {
        root.mkdirs()
        checkFile.writeText(text)
    }

    /** Reads the keyboard's last librime check, or null. */
    fun readCheck(): String? = runCatching { checkFile.readText() }.getOrNull()

    /** Whether shared/ holds data compiled at build time (the app ships it when prebuilt). */
    val prebuilt get() = File(shared, "build/default.yaml").isFile

    /**
     * Unpacks the bundled data into shared/ on the keyboard's engine thread, its only writer.
     * Returns: the milliseconds spent, or 0 when nothing had to be unpacked.
     * Side effects: replaces shared/; when the data is prebuilt, removes a user/build compiled on
     * the phone earlier, which librime would otherwise read first.
     */
    fun unpack(context: Context): Long {
        if (sharedReady) return 0
        val start = android.os.SystemClock.uptimeMillis()
        shared.deleteRecursively()
        // Builds before Direct Boot kept the shared data in credential-protected storage.
        File(root, "shared").deleteRecursively()
        copyAssets(context, "rime", shared)
        if (prebuilt) {
            File(user, "build").deleteRecursively()
            deployed.delete()
        }
        sharedStamp.writeText(stamp)
        return android.os.SystemClock.uptimeMillis() - start
    }

    /** Copies the asset tree at [path] into [dest]. */
    private fun copyAssets(context: Context, path: String, dest: File) {
        val children = context.assets.list(path).orEmpty()
        if (children.isEmpty()) {
            dest.parentFile?.mkdirs()
            context.assets.open(path).use { input -> dest.outputStream().use { input.copyTo(it) } }
        } else {
            dest.mkdirs()
            for (child in children) copyAssets(context, "$path/$child", File(dest, child))
        }
    }

    /** Identifies the bundled data: the app's last update time, which changes with every install. */
    val stamp: String = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()

    /** Whether `user/build` exists, deployed from any version. */
    val hasBuild get() = File(user, "build").isDirectory

    /** Reads the [Fuzzy.hash] of the rule file in `user/` now. */
    private fun fuzzyHash() = Fuzzy.hash(runCatching { fuzzy.readText() }.getOrNull())

    /** Summarizes [packs] in `user/` now (`none` when absent). */
    private fun packsHash() = if (packs.isFile) "${packs.length()}-${packs.lastModified()}" else "none"

    /** Formats the deploy marker stored in `deployed`. */
    private fun stampLine(fuzzy: String = fuzzyHash(), packsHash: String = packsHash()) = "$stamp $fuzzy $packsHash"

    /** Whether `user/build` holds this version's data compiled with the rules and packs in `user/` now. */
    val current get() = hasBuild && deployed.isFile && deployed.readText() == stampLine()

    /**
     * Writes the fuzzy-pinyin rule file, or removes it for null (IO thread).
     * Returns: whether the file changed.
     * Side effects: writes through a temporary file and a rename, so the deploy process never
     * reads half a file.
     */
    fun writeFuzzy(text: String?): Boolean {
        val old = runCatching { fuzzy.readText() }.getOrNull()
        if (old == text) return false
        if (text == null) {
            fuzzy.delete()
        } else {
            user.mkdirs()
            val tmp = File(user, "${Fuzzy.FILE}.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(fuzzy)) {
                tmp.delete()
                return false
            }
        }
        return true
    }

    /**
     * Stages rules and compiled-pack sources only after the IME has published all shared tables.
     * The deploy process must never truncate a file that the keyboard may already be mapping.
     */
    internal fun prepareStaging() {
        check(sharedReady) { "Shared Rime data is incomplete" }
        staging.deleteRecursively()
        // librime only logs a failure if it cannot create the build directory itself.
        check(File(staging, "build").mkdirs()) { "Cannot create the Rime staging directory" }
        val text = runCatching { fuzzy.readText() }.getOrNull()
        val staged = File(staging, Fuzzy.FILE)
        if (text == null) staged.delete() else staged.writeText(text)
        stagedFuzzy.writeText(Fuzzy.hash(text))

        val stagedPack = File(staging, DictionaryFormat.PACKS_BIN_DICT)
        if (packs.isFile) packs.copyTo(stagedPack, overwrite = true) else stagedPack.delete()
        stagedPacks.writeText(packsHash())
    }

    /**
     * Removes `user/build` so librime opens on the prebuilt data in `shared/` again (engine thread,
     * with librime shut down): what the keyboard does when every fuzzy-pinyin rule is off.
     */
    fun dropBuild() {
        File(user, "build").deleteRecursively()
        deployed.delete()
    }

    /**
     * Moves a finished staged deploy into `user/` (engine thread, with librime shut down).
     * Returns: whether a staged build was moved in.
     * Notes: a build compiled for other rules than the rule file in `user/` now holds (the
     * switches changed while it deployed) is discarded instead: swapping it in would bring back
     * rules the person turned off.
     */
    fun promote(): Boolean {
        val built = File(staging, "build")
        if (!built.isDirectory) return false
        val compiled = runCatching { stagedFuzzy.readText() }.getOrDefault(Fuzzy.NONE)
        val compiledPacks = runCatching { stagedPacks.readText() }.getOrDefault("none")
        if (compiled != fuzzyHash() || compiledPacks != packsHash()) {
            staging.deleteRecursively()
            return false
        }
        val target = File(user, "build")
        target.deleteRecursively()
        user.mkdirs()
        if (!built.renameTo(target)) return false
        deployed.writeText(stampLine(compiled, compiledPacks))
        staging.deleteRecursively()
        return true
    }

    /** Writes the deploy report: milliseconds and the deploy process's peak memory in kilobytes. */
    fun writeReport(ms: Long, pssKb: Long, ok: Boolean) = report.writeText("$ms $pssKb $ok")

    /** Reads the deploy report as (milliseconds, peak memory in kilobytes), or null. */
    fun readReport(): Pair<Long, Long>? = runCatching {
        val (ms, pss) = report.readText().trim().split(" ")
        ms.toLong() to pss.toLong()
    }.getOrNull()
}

/**
 * Deploys librime's data in its own process (`:deploy`), so the keyboard keeps typing Chinese with
 * the previous data meanwhile and the deploy's memory peak stays out of the keyboard's process
 * (PLAN §4.2).
 *
 * Notes: the keyboard binds to it when the bundled data changed; the work starts on bind, runs on a
 * worker thread (this process's only librime caller) and ends with a broadcast [ACTION_DONE] to
 * this package. It reads the completed `shared/` assets, copies rules and pack sources into
 * `staging/` ([RimeFiles.prepareStaging]), deploys there and writes the report; the keyboard then
 * promotes the staged build, and deploys again if the rules changed meanwhile.
 */
class RimeDeployService : Service() {
    /** Reuses the process's active deployment if the keyboard unbound and rebound on another display. */
    override fun onBind(intent: Intent): IBinder {
        if (!running) {
            running = true
            Thread({
                val ok = runCatching { deploy() }.getOrDefault(false)
                Handler(Looper.getMainLooper()).post {
                    running = false
                    sendBroadcast(Intent(ACTION_DONE).setPackage(packageName).putExtra(EXTRA_OK, ok))
                }
            }, "kotomo-deploy").start()
        }
        return Binder()
    }

    /** Builds the staging directory and releases librime before publishing the result. */
    private fun deploy(): Boolean {
        val files = RimeFiles(this)
        files.writeStatus(RimeFiles.Status.Running)
        val start = SystemClock.uptimeMillis()
        // Each step names itself, so a failure on a device can be read off the diagnostics page.
        var step = "stage"
        var failedTasks = ""
        val failure: String? = try {
            files.prepareStaging()
            step = "load"
            // initialize may fail to open a session before anything is deployed; deploy anyway.
            try {
                Rime.initialize(files.shared.path, files.staging.path)
                step = "deploy"
                Rime.deploy()
                failedTasks = Rime.deployFailures()
            } finally {
                Rime.shutdown()
            }
            // The keyboard needs the compiled main schema; a failed side task (cleanup, user
            // dictionary upgrade) does not stop it from typing.
            if (File(files.staging, "build/$SCHEMA.schema.yaml").isFile) {
                null
            } else {
                // What librime produced and what it read from tell which deploy step broke.
                fun list(dir: File) = dir.listFiles().orEmpty().sortedBy { it.name }
                    .joinToString(", ") { if (it.isDirectory) "${it.name}/" else "${it.name} ${it.length()}" }
                    .ifEmpty { "empty" }
                "no compiled $SCHEMA (failed tasks: ${failedTasks.ifEmpty { "none" }}); " +
                    "build: ${list(File(files.staging, "build"))}; shared: ${list(files.shared)}"
            }
        } catch (e: Throwable) {
            "$step: ${e.javaClass.simpleName}: ${e.message.orEmpty()}"
        }
        files.writeReport(SystemClock.uptimeMillis() - start, peakRssKb(), failure == null)
        files.writeStatus(
            when {
                failure != null -> RimeFiles.Status.Failed(failure)
                failedTasks.isNotEmpty() -> RimeFiles.Status.Partial(failedTasks)
                else -> RimeFiles.Status.Done
            },
        )
        return failure == null
    }

    /** Reads this process's peak resident memory (VmHWM) in kilobytes, or 0. */
    private fun peakRssKb(): Long = runCatching {
        File("/proc/self/status").readLines().first { it.startsWith("VmHWM:") }.filter(Char::isDigit).toLong()
    }.getOrDefault(0L)

    companion object {
        /** Main thread of the separate deployment process, shared across service recreation. */
        private var running = false
        const val ACTION_DONE = "com.yuanzhe.kotomo.RIME_DEPLOYED"
        const val EXTRA_OK = "ok"
        /** The schema the keyboard opens (core/rime/data/default.custom.yaml). */
        const val SCHEMA = "luna_pinyin_simp"
    }
}
