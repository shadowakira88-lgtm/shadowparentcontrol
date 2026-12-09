package com.shadowparent.installer

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.io.IOException

data class AppState(
    val entry: AppEntry,
    val installed: String? = null,
    val latest: String? = null,
    val checking: Boolean = true,
    val error: String? = null,
    val busy: Boolean = false,
    val progress: Float = 0f,
    val note: String? = null,
) {
    val hasUpdate: Boolean
        get() = installed != null && latest != null && Versions.isNewer(latest, installed)
}

/** All state of the screen lives here so it survives rotation and install callbacks. */
object Store {
    const val DOWNLOADING = "Memuat turun..."
    const val INSTALLING = "Memasang..."

    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val apps = MutableStateFlow<List<AppState>>(emptyList())
    val loading = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)

    fun init(ctx: Context) {
        app = ctx.applicationContext
    }

    fun installedVersion(ctx: Context, pkg: String): String? = try {
        @Suppress("DEPRECATION")
        ctx.packageManager.getPackageInfo(pkg, 0).versionName ?: "?"
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    private fun patch(pkg: String, f: (AppState) -> AppState) {
        apps.update { list -> list.map { if (it.entry.pkg == pkg) f(it) else it } }
    }

    fun refresh() {
        if (loading.value) return
        loading.value = true
        scope.launch {
            try {
                val entries = Catalog.load(app)
                apps.value = entries.map { AppState(it, installedVersion(app, it.pkg)) }
                entries.map { e ->
                    async {
                        val r = runCatching { Net.latestTag(e.repo) }
                        patch(e.pkg) {
                            it.copy(latest = r.getOrNull(), error = r.exceptionOrNull()?.message, checking = false)
                        }
                    }
                }.awaitAll()
                // The family has now seen this list, so no "new app" notification for these.
                Notifier.markSeen(app, entries)
            } catch (e: Exception) {
                message.value = "Tak dapat muat senarai app: ${e.message}"
            } finally {
                loading.value = false
            }
        }
    }

    /** Called when the screen comes back (for example after the system install dialog). */
    fun onResume() {
        if (!::app.isInitialized) return
        apps.update { list ->
            list.map {
                it.copy(
                    installed = installedVersion(app, it.entry.pkg),
                    busy = if (it.note == INSTALLING) false else it.busy,
                    note = if (it.note == INSTALLING) null else it.note,
                )
            }
        }
    }

    /** Tap on the button of a row: Install, Update or Open. */
    fun action(pkg: String) {
        val st = apps.value.firstOrNull { it.entry.pkg == pkg } ?: return
        if (st.busy) return
        if (st.installed != null && !st.hasUpdate) {
            open(st)
            return
        }
        val tag = st.latest ?: run {
            message.value = "${st.entry.name}: ${st.error ?: "belum ada versi, tekan Semak"}"
            return
        }
        if (apps.value.any { it.busy }) {
            message.value = "Tunggu pemasangan semasa siap dulu"
            return
        }
        if (!app.packageManager.canRequestPackageInstalls()) {
            message.value = "Benarkan \"Pasang app tidak dikenali\" untuk Family Installer, kemudian tekan semula"
            try {
                app.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            } catch (e: Exception) {
                // no such settings screen
            }
            return
        }
        patch(pkg) { it.copy(busy = true, progress = 0f, note = DOWNLOADING) }
        scope.launch {
            try {
                val f = download(st.entry, tag) { p -> patch(pkg) { it.copy(progress = p) } }
                patch(pkg) { it.copy(note = INSTALLING) }
                Installer.install(app, f, pkg)
            } catch (e: Exception) {
                patch(pkg) { it.copy(busy = false, note = null) }
                message.value = "${st.entry.name}: ${e.message}"
            }
        }
    }

    private fun open(st: AppState) {
        if (st.entry.pkg == Catalog.SELF_PKG) return
        val i = app.packageManager.getLaunchIntentForPackage(st.entry.pkg)
        if (i == null) {
            message.value = "${st.entry.name} tiada skrin untuk dibuka"
        } else {
            app.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun download(e: AppEntry, tag: String, onProgress: (Float) -> Unit): File {
        val dir = File(app.cacheDir, "apk").apply { mkdirs() }
        val out = File(dir, e.pkg + ".apk")
        out.delete()
        val url = "https://github.com/${e.repo}/releases/download/${Uri.encode(tag)}/${e.asset}"
        val req = Request.Builder().url(url).header("Accept-Encoding", "identity").build()
        Net.http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Muat turun gagal (HTTP ${r.code}), adakah ${e.asset} ada dalam release?")
            val body = r.body ?: throw IOException("Respons kosong")
            val total = body.contentLength()
            var done = 0L
            var last = 0L
            body.byteStream().use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        val now = System.currentTimeMillis()
                        if (total > 0 && now - last > 150) {
                            last = now
                            onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
            }
            if (total > 0 && done != total) throw IOException("Muat turun terputus, cuba lagi")
        }
        return out
    }

    fun onInstalled(pkg: String) {
        patch(pkg) { it.copy(busy = false, note = null, installed = installedVersion(app, pkg)) }
        message.value = null
        File(app.cacheDir, "apk/$pkg.apk").delete()
    }

    fun onInstallFailed(pkg: String, reason: String?) {
        patch(pkg) { it.copy(busy = false, note = null) }
        val name = apps.value.firstOrNull { it.entry.pkg == pkg }?.entry?.name ?: pkg
        message.value = "$name: ${reason ?: "pemasangan dibatalkan"}"
    }
}
