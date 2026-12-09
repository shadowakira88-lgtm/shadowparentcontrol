package com.shadowparent.installer

import android.net.Uri
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Network helpers shared by the screen and the background check. */
object Net {
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    // The GitHub API is not used: its anonymous limit is shared per IP and mobile networks hit HTTP 403.
    // The web redirect of /releases/latest gives the newest tag without that limit.
    private val noRedirect = http.newBuilder().followRedirects(false).build()

    fun latestTag(repo: String): String {
        val req = Request.Builder().url("https://github.com/$repo/releases/latest").build()
        noRedirect.newCall(req).execute().use { r ->
            val loc = r.header("Location")
                ?: throw IOException(if (r.code == 404) "Repo tidak dijumpai" else "HTTP ${r.code}")
            val marker = "/releases/tag/"
            val i = loc.indexOf(marker)
            if (i < 0) throw IOException("Belum ada release")
            return Uri.decode(loc.substring(i + marker.length).trimEnd('/'))
        }
    }
}

object Versions {
    private val num = Regex("\\d+")

    private fun lastNumber(s: String): Long? = num.findAll(s).lastOrNull()?.value?.toLongOrNull()

    /** All our apps use the GitHub run number as the last part of the version (tag v1.0.25), so that number is compared. */
    fun isNewer(tag: String, installed: String): Boolean {
        val r = lastNumber(tag)
        val l = lastNumber(installed)
        return if (r != null && l != null) r > l else show(tag) != installed
    }

    fun show(tag: String): String = tag.removePrefix("v")
}
