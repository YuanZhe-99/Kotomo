package com.yuanzhe.kotomo.ime

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanzhe.kotomo.backup.BackupFormat
import com.yuanzhe.kotomo.backup.BackupModule
import com.yuanzhe.kotomo.backup.Backups
import com.yuanzhe.kotomo.backup.Remote
import com.yuanzhe.kotomo.backup.Sync
import com.yuanzhe.kotomo.backup.SyncException
import com.yuanzhe.kotomo.backup.SyncFormat
import com.yuanzhe.kotomo.backup.SyncProblem
import com.yuanzhe.kotomo.backup.WebDavRemote
import com.yuanzhe.kotomo.settings.SettingsStore
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory

/**
 * Syncs settings through memory or a disposable HTTPS collection (T19). The first sync
 * sends them, another device's change comes in, a change on both sides stays a conflict until
 * the person chooses, and the lock is released afterwards.
 * Notes: run on an isolated debug profile. The settings and sync state are put back afterwards.
 */
@RunWith(AndroidJUnit4::class)
class SyncDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = SettingsStore.get(context)

    /** Files kept in memory, as a synced folder would keep them. */
    private class Memory : Remote {
        val files = HashMap<String, ByteArray>()
        override fun get(name: String) = files[name]
        override fun put(name: String, bytes: ByteArray) { files[name] = bytes }
        override fun delete(name: String) { files.remove(name) }
    }

    /** T19 covers the sync protocol without a network connection. */
    @Test fun sendsReceivesAndLeavesConflictsToThePerson() = exercise(Memory())

    /** T19 runs against a TLS WebDAV server on the host, with trust confined to this test process. */
    @Test fun loopbackWebDav() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Requires an isolated WebDAV fixture", args.containsKey("davPort"))
        val port = checkNotNull(args.getString("davPort")).toInt()
        require(port in 1..65535)
        val der = Base64.getDecoder().decode(checkNotNull(args.getString("davCert")))
        val certificate = CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream())
        val anchors = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null)
            setCertificateEntry("test", certificate)
        }
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(anchors) }
        val tls = SSLContext.getInstance("TLS").apply { init(null, trust.trustManagers, null) }
        val host = "127.0.0.1"
        val base = "https://$host:$port/"
        val password = checkNotNull(args.getString("davPass"))
        val previous = HttpsURLConnection.getDefaultSSLSocketFactory()
        try {
            HttpsURLConnection.setDefaultSSLSocketFactory(tls.socketFactory)
            /** Tests the real HTTP error mapping and host gate using only synthetic data. */
            fun refusal(confirmed: String, secret: String): SyncProblem? {
                val target = WebDavRemote(base, confirmed, "test", secret.toCharArray())
                return (runCatching { target.get(SyncFormat.LOCK) }.exceptionOrNull() as? SyncException)?.problem
            }
            assertEquals(SyncProblem.UNCONFIRMED_HOST, refusal("localhost", password))
            assertEquals(SyncProblem.AUTH, refusal(host, password + "-wrong"))
            val place = WebDavRemote(base, host, "test", password.toCharArray())
            val name = SyncFormat.fileOf(BackupModule.SETTINGS)
            check(place.get(name) == null && place.get(SyncFormat.LOCK) == null)
            try {
                exercise(place)
            } finally {
                place.delete(name)
                place.delete(SyncFormat.LOCK)
            }
        } finally {
            HttpsURLConnection.setDefaultSSLSocketFactory(previous)
        }
    }

    /** Uses the same device state and assertions for both transports. */
    private fun exercise(place: Remote) = runBlocking {
        val before = store.loaded.filterNotNull().first()
        val config = Sync.config(context)
        val state = File(context.filesDir, "sync/state.json")
        val prior = state.takeIf { it.exists() }?.readBytes()
        val name = SyncFormat.fileOf(BackupModule.SETTINGS)
        try {
            state.delete()
            Sync.saveConfig(context, config.copy(modules = setOf(BackupModule.SETTINGS), auto = false))
            // Make sure the settings file exists (a fresh install has none, and then nothing is sent).
            store.update { it.copy(incognito = true) }
            store.update { it.copy(incognito = false) }
            assertEquals(setOf(BackupModule.SETTINGS), Sync.run(context, at = place).uploaded)
            assertTrue(place.get(name) != null)
            assertTrue(place.get(SyncFormat.LOCK) == null)

            // Another device turned incognito on and synced.
            store.update { it.copy(incognito = true) }
            val theirs = BackupFormat.pack(Backups(context).collect(setOf(BackupModule.SETTINGS)), null)
            store.update { it.copy(incognito = false) }
            // As if this device had not changed since the last sync: only the copy changed.
            state.writeText(SyncFormat.writeState(Sync.state(context).let { s -> s.copy(modules = s.modules.mapValues { it.value.copy(localUtcMs = Long.MAX_VALUE) }) }, 0))
            place.put(name, theirs)
            assertEquals(setOf(BackupModule.SETTINGS), Sync.run(context, at = place).downloaded)
            Thread.sleep(300)
            assertTrue(store.current.incognito)

            // Both sides change: a conflict, and nothing changes until the person chooses.
            Thread.sleep(1_100)
            store.update { it.copy(incognito = false) }
            place.put(name, BackupFormat.pack(Backups(context).collect(setOf(BackupModule.SETTINGS)).let { c -> c.copy(manifest = c.manifest.copy(appVersion = "other")) }, null))
            val report = Sync.run(context, at = place)
            assertEquals(setOf(BackupModule.SETTINGS), report.conflicts)
            assertEquals(setOf(BackupModule.SETTINGS), Sync.state(context).conflicts)
            assertFalse(store.current.incognito)
            // The person keeps this device's version: it is sent, and the conflict is gone.
            val resolved = Sync.run(context, mapOf(BackupModule.SETTINGS to true), at = place)
            assertEquals(setOf(BackupModule.SETTINGS), resolved.uploaded)
            assertTrue(Sync.state(context).conflicts.isEmpty())
            assertTrue(place.get(SyncFormat.LOCK) == null)
        } finally {
            store.update { before }
            Sync.saveConfig(context, config)
            if (prior == null) state.delete() else state.writeBytes(prior)
        }
    }
}
