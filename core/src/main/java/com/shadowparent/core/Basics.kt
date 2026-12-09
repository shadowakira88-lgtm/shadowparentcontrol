package com.shadowparent.core

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.os.SystemClock
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Time that cannot be cheated by changing the phone clock.
 * After a server round trip we remember (serverTime, elapsedRealtime) and extrapolate;
 * elapsedRealtime is not affected by the user changing date/time.
 */
object TrustedClock {
    @Volatile private var serverBase = 0L
    @Volatile private var elapsedBase = 0L
    @Volatile private var synced = false

    fun sync(serverMs: Long) {
        serverBase = serverMs
        elapsedBase = SystemClock.elapsedRealtime()
        synced = true
    }

    fun now(): Long =
        if (synced) serverBase + (SystemClock.elapsedRealtime() - elapsedBase) else System.currentTimeMillis()
}

/** Family PIN: PBKDF2 hash + random salt. */
object Pin {
    fun newSalt(): String {
        val b = ByteArray(16)
        SecureRandom().nextBytes(b)
        return hex(b)
    }

    fun hash(pin: String, salt: String): String {
        val spec = PBEKeySpec(pin.toCharArray(), salt.toByteArray(), 20000, 256)
        val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return hex(f.generateSecret(spec).encoded)
    }

    fun verify(pin: String, salt: String, hash: String): Boolean =
        salt.isNotEmpty() && hash.isNotEmpty() && hash(pin, salt) == hash

    private fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }
}

/** In-app language: Bahasa Melayu (default) or English. */
object LocaleHelper {
    private const val PREF = "shadow_prefs"
    private const val KEY = "lang"

    fun get(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, "ms") ?: "ms"

    fun set(ctx: Context, lang: String) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY, lang).apply()
    }

    fun wrap(base: Context): Context {
        val locale = Locale.forLanguageTag(get(base))
        Locale.setDefault(locale)
        val cfg = Configuration(base.resources.configuration)
        cfg.setLocale(locale)
        return base.createConfigurationContext(cfg)
    }
}

fun Context.findActivity(): Activity? {
    var c: Context = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

fun fmtHm(min: Int): String = "%02d:%02d".format(min / 60, min % 60)

fun fmtClock(ms: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

fun fmtDateTime(ms: Long): String = SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(ms))

fun fmtDuration(ctx: Context, ms: Long): String {
    val m = (ms / 60000L).coerceAtLeast(0L)
    val h = m / 60
    val mm = m % 60
    return if (h > 0) ctx.getString(R.string.fmt_hm, h, mm) else ctx.getString(R.string.fmt_m, mm)
}
