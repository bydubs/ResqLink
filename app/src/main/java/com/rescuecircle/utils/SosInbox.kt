package com.rescuecircle.utils

import android.content.Context

/**
 * The SOS texts an admin phone has received and not saved yet. The bell lists them and a tap saves one
 * (see `SosCodeSaver`), so a text that arrives while the phone is offline is kept until the admin acts.
 */
object SosInbox {
    private const val KEY = "codes"
    private const val MAX = 20
    private const val KEEP_MS = 24 * 60 * 60 * 1000L   // an SOS from yesterday is no use to anyone

    private fun prefs(c: Context) = c.getSharedPreferences("sos_inbox", Context.MODE_PRIVATE)

    /** The same SOS texted to two phones, or twice, is one entry. */
    fun idOf(code: SosCode.Decoded) = "${code.name.uppercase()}-${code.atMs / 60_000L}"

    /** Newest first, without the ones older than a day. */
    fun all(context: Context, nowMs: Long = System.currentTimeMillis()): List<SosCode.Decoded> =
        prefs(context).getStringSet(KEY, emptySet()).orEmpty().mapNotNull { parse(it) }
            .filter { nowMs - it.atMs <= KEEP_MS }.sortedByDescending { it.atMs }

    fun add(context: Context, code: SosCode.Decoded) = write(context, (all(context) + code).distinctBy { idOf(it) }.take(MAX))

    fun remove(context: Context, code: SosCode.Decoded) = write(context, all(context).filter { idOf(it) != idOf(code) })

    private fun write(context: Context, codes: List<SosCode.Decoded>) =
        prefs(context).edit().putStringSet(KEY, codes.map { "${it.atMs}|${it.latitude}|${it.longitude}|${it.name}" }.toSet()).apply()

    // A code's name is letters and digits only, so it can sit last and carry no separator.
    private fun parse(s: String): SosCode.Decoded? {
        val p = s.split("|", limit = 4)
        if (p.size != 4) return null
        return SosCode.Decoded(p[3], p[1].toDoubleOrNull() ?: return null, p[2].toDoubleOrNull() ?: return null, p[0].toLongOrNull() ?: return null)
    }
}
