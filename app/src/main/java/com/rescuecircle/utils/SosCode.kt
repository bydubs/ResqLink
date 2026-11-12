package com.rescuecircle.utils

import java.text.Normalizer
import java.util.Locale
import kotlin.math.roundToLong
import kotlin.random.Random

/**
 * A short code that carries an SOS (first name, position, time) inside ordinary-looking text, e.g.
 * `Ref 7K2X-9QMD-04PA-...`. An admin phone that receives the text finds the code and saves the SOS by itself.
 *
 * The code is base 36 (0-9, A-Z): latitude, longitude and the minute (5 characters each, to about
 * 1 m), then the first name (up to [MAX_NAME] letters or digits), then a 2-character checksum.
 * A random filler character follows every third of those, so two codes for the same SOS differ, and
 * the characters are cut into groups of four. This is obfuscation, not security: the checksum only
 * catches a garbled or mistyped code, and nothing here proves the sender is who the code says.
 * What protects the dashboard is that only approved admins can save one, and `RelayGuard`.
 */
object SosCode {
    private const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val FIELD = 5
    private const val CHECK = 2
    private const val SCALE = 100_000.0
    /** Minutes are counted from 2026-01-01 00:00 UTC; five characters reach well past the year 2100. */
    private const val EPOCH_MS = 1_767_225_600_000L
    const val MAX_NAME = 10

    /** What a code carried. */
    data class Decoded(val name: String, val latitude: Double, val longitude: Double, val atMs: Long)

    /** The code for an SOS from [name] at [lat],[lon] at [atMs], ready to append to a text. */
    fun encode(name: String, lat: Double, lon: Double, atMs: Long, random: Random = Random.Default): String {
        val core = enc(((lat + 90) * SCALE).roundToLong().coerceIn(0, 18_000_000), FIELD) +
            enc(((lon + 180) * SCALE).roundToLong().coerceIn(0, 36_000_000), FIELD) +
            enc(((atMs - EPOCH_MS) / 60_000L).coerceAtLeast(0), FIELD) +
            cleanName(name)
        val stream = core + enc(checksum(core), CHECK)
        val mixed = StringBuilder()
        stream.forEachIndexed { i, c ->
            mixed.append(c)
            if ((i + 1) % 3 == 0) mixed.append(ALPHABET[random.nextInt(ALPHABET.length)])
        }
        return "Ref " + mixed.chunked(4).joinToString("-")
    }

    /** The code inside pasted [text], whole text or just the code, or null if there is none. */
    fun find(text: String): String? =
        (CODE.find(text) ?: BARE.find(text))?.groupValues?.get(1)?.uppercase()

    /** What the code in [text] says, or null with no code, a garbled one, or a position out of range. */
    fun decode(text: String): Decoded? {
        val code = find(text) ?: return null
        val stream = code.replace("-", "").filterIndexed { i, _ -> i % 4 != 3 }
        if (stream.length < 3 * FIELD + CHECK) return null
        val core = stream.dropLast(CHECK)
        if (enc(checksum(core), CHECK) != stream.takeLast(CHECK)) return null
        val lat = dec(core.substring(0, FIELD)) / SCALE - 90
        val lon = dec(core.substring(FIELD, 2 * FIELD)) / SCALE - 180
        val minutes = dec(core.substring(2 * FIELD, 3 * FIELD))
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return Decoded(
            name = core.drop(3 * FIELD).lowercase(Locale.ROOT).replaceFirstChar { it.uppercase() },
            latitude = lat, longitude = lon, atMs = EPOCH_MS + minutes * 60_000L
        )
    }

    /** A code typed without its "Ref": needs 5+ groups so a phone number or date in the text can't pass for one. */
    private val BARE = Regex("""(?i)(?<![A-Z0-9-])((?:[A-Z0-9]{4}-){4,}[A-Z0-9]{1,4})(?![A-Z0-9-])""")

    private val CODE = Regex("""(?i)\bref[:#]?\s*((?:[A-Z0-9]{4}-)+[A-Z0-9]{1,4})(?![A-Z0-9-])""")

    /** True when [a] and [b] start with the same first name as a code would carry it: an SOS text has only that, the queued copy the full name. */
    fun sameFirstName(a: String?, b: String?): Boolean = a != null && b != null && cleanName(a).let { it.isNotEmpty() && it == cleanName(b) }

    /** The first word of [name] in plain A-Z/0-9 (accents dropped), cut to [MAX_NAME]. */
    private fun cleanName(name: String): String =
        Normalizer.normalize(name.trim().split(Regex("\\s+")).firstOrNull().orEmpty(), Normalizer.Form.NFD)
            .uppercase(Locale.ROOT).filter { it in 'A'..'Z' || it in '0'..'9' }.take(MAX_NAME)

    private fun checksum(core: String): Long =
        core.foldIndexed(0L) { i, acc, c -> acc + (ALPHABET.indexOf(c) + 1) * (i + 1) } % (36L * 36)

    private fun enc(value: Long, width: Int): String {
        var v = value
        val out = CharArray(width)
        for (i in width - 1 downTo 0) { out[i] = ALPHABET[(v % 36).toInt()]; v /= 36 }
        return String(out)
    }

    private fun dec(s: String): Long = s.fold(0L) { acc, c -> acc * 36 + ALPHABET.indexOf(c) }
}
