package com.shadowparent.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(val versionCode: Int, val versionName: String, val url: String, val notes: String)

/**
 * In-app updates from GitHub Releases. CI publishes a release tagged v1.0.<build number>
 * with assets parent.apk and kid.apk; the build number is the Android versionCode.
 *
 * Fast path: the version is read from the redirect of /releases/latest (one tiny request, no API rate limit),
 * and the APK is downloaded in the background as soon as a newer version is found, so "Install" is instant.
 */
object Updater {

    private fun tagCode(tag: String): Int? = tag.substringAfterLast('.').filter { it.isDigit() }.toIntOrNull()

    /** Returns the newer release for [asset], or null when already up to date. Throws when offline. */
    suspend fun check(repo: String, asset: String, currentCode: Int): UpdateInfo? = withContext(Dispatchers.IO) {
        val tag = latestTagByRedirect(repo) ?: latestTagByApi(repo) ?: throw IllegalStateException("no_release")
        val code = tagCode(tag) ?: throw IllegalStateException("bad_tag")
        if (code <= currentCode) return@withContext null
        UpdateInfo(code, tag.removePrefix("v"), "https://github.com/$repo/releases/download/$tag/$asset", "")
    }

    private fun latestTagByRedirect(repo: String): String? {
        val conn = URL("https://github.com/$repo/releases/latest").openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        conn.setRequestProperty("User-Agent", "ShadowParentControl")
        return try {
            val loc = conn.getHeaderField("Location")
            if (conn.responseCode in 300..399 && loc != null && loc.contains("/tag/")) loc.substringAfterLast("/tag/") else null
        } catch (e: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun latestTagByApi(repo: String): String? {
        val conn = URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "ShadowParentControl")
        return try {
            if (conn.responseCode != 200) null
            else JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optString("tag_name").ifBlank { null }
        } catch (e: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun dir(ctx: Context) = File(ctx.cacheDir, "updates").apply { mkdirs() }

    fun cachedFile(ctx: Context, info: UpdateInfo) = File(dir(ctx), "update-${info.versionCode}.apk")

    /** Downloads to a .part file and renames when complete, so a half downloaded file is never used. */
    suspend fun download(ctx: Context, info: UpdateInfo, onProgress: (bytes: Long, total: Long) -> Unit): File =
        withContext(Dispatchers.IO) {
            val d = dir(ctx)
            val out = cachedFile(ctx, info)
            d.listFiles()?.forEach { if (it.name != out.name) it.delete() }
            if (out.exists() && out.length() > 1_000_000L) return@withContext out
            val part = File(d, out.name + ".part")
            var lastErr: Exception? = null
            for (attempt in 1..3) {
                val conn = URL(info.url).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 20000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("Accept-Encoding", "identity") // APK is already compressed; keeps the length known
                conn.setRequestProperty("User-Agent", "ShadowParentControl")
                try {
                    if (conn.responseCode != 200) throw IllegalStateException("http_${conn.responseCode}")
                    val total = conn.contentLengthLong
                    conn.inputStream.use { input ->
                        part.outputStream().use { o ->
                            val buf = ByteArray(64 * 1024)
                            var read = 0L
                            var lastReport = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                o.write(buf, 0, n)
                                read += n
                                if (read - lastReport >= 128 * 1024) {
                                    lastReport = read
                                    onProgress(read, total)
                                }
                            }
                            onProgress(read, total)
                            if (total > 0 && read != total) throw IllegalStateException("short_download")
                        }
                    }
                    if (!part.renameTo(out)) throw IllegalStateException("rename")
                    return@withContext out
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastErr = e
                    part.delete()
                    delay(1500L)
                } finally {
                    conn.disconnect()
                }
            }
            throw lastErr ?: IllegalStateException("download")
        }

    /** Opens the system installer. If "install unknown apps" is off, opens that setting first. */
    fun install(ctx: Context, apk: File) {
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
            return
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
        val i = Intent(Intent.ACTION_VIEW)
        i.setDataAndType(uri, "application/vnd.android.package-archive")
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    }
}

sealed interface UpState {
    data object Idle : UpState
    data object Checking : UpState
    data object UpToDate : UpState
    data class Downloading(val info: UpdateInfo, val bytes: Long, val total: Long) : UpState
    data class Ready(val info: UpdateInfo, val file: File) : UpState
    data object Failed : UpState
}

/** Checks in the background (shortly after start, then every 6 hours) and pre-downloads the new APK. */
object UpdateManager {
    val state = MutableStateFlow<UpState>(UpState.Idle)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var loop: Job? = null

    fun start(ctx: Context, repo: String, asset: String, code: Int) {
        if (loop != null) return
        val app = ctx.applicationContext
        loop = scope.launch {
            delay(8_000L)
            while (isActive) {
                run(app, repo, asset, code)
                delay(6 * 3_600_000L)
            }
        }
    }

    /** One check + download. Safe to call from the "Check for update" button as well. */
    suspend fun run(ctx: Context, repo: String, asset: String, code: Int) {
        lock.withLock {
            val before = state.value
            if (before !is UpState.Ready) state.value = UpState.Checking
            try {
                val info = Updater.check(repo, asset, code)
                if (info == null) {
                    state.value = UpState.UpToDate
                    return
                }
                val f = Updater.cachedFile(ctx, info)
                if (f.exists() && f.length() > 1_000_000L) {
                    state.value = UpState.Ready(info, f)
                    return
                }
                state.value = UpState.Downloading(info, 0L, -1L)
                val file = Updater.download(ctx, info) { b, t -> state.value = UpState.Downloading(info, b, t) }
                state.value = UpState.Ready(info, file)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state.value = if (before is UpState.Ready) before else UpState.Failed
            }
        }
    }
}
