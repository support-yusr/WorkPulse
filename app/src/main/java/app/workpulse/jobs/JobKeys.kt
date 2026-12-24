package app.workpulse.jobs

import java.net.URI
import java.security.MessageDigest
import java.text.Normalizer

/**
 * Same normalisation and key as collector/workpulse_collector/models.py, so a job imported on the phone
 * and the same job arriving from the server are recognised as one. JobKeysTest pins both to shared vectors.
 */
object JobKeys {
    private val bracketed = Regex("""\(.*?\)|\[.*?\]""")
    private val refCode = Regex("""\b(ref|req|job id|id)[:#\s-]*[a-z0-9-]+\b""")
    private val nonAlnum = Regex("[^a-z0-9]+")
    private val spaces = Regex("""\s+""")
    private val combining = Regex("""\p{M}+""")
    private val companySuffix = Regex(
        """\b(w\.?l\.?l|l\.?l\.?c|ltd|limited|inc|incorporated|corp|corporation|co|company|""" +
            """q\.?p\.?s\.?c|q\.?s\.?c|q\.?j\.?s\.?c|plc|gmbh|s\.?a|bv|group|holding|holdings)\b\.?""",
    )

    private fun fold(s: String) = combining.replace(Normalizer.normalize(s, Normalizer.Form.NFKD), "").lowercase()
    private fun squash(s: String) = spaces.replace(nonAlnum.replace(s, " "), " ").trim()

    fun normalizeTitle(title: String): String {
        var t = fold(title)
        t = bracketed.replace(t, " ")
        t = refCode.replace(t, " ")
        return squash(t)
    }

    fun normalizeCompany(company: String): String {
        var c = fold(company).replace("&", " and ")
        c = companySuffix.replace(c, " ")
        return squash(c)
    }

    fun normalizeCity(location: String?): String =
        if (location.isNullOrBlank()) "" else squash(fold(location).split(",")[0])

    fun dedupeKey(title: String, company: String, city: String?): String {
        val raw = listOf(normalizeTitle(title), normalizeCompany(company), normalizeCity(city)).joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    private val tracking = setOf(
        "trk", "trkinfo", "refid", "trackingid", "position", "pagenum", "originalsubdomain", "src", "source",
        "ref", "referrer", "gh_src", "lever-source", "lever-origin", "from", "fbclid", "gclid", "mc_cid",
        "mc_eid", "_ga", "currentjobid", "eboid", "ebp", "eci",
    )

    /** Absolute https URL without tracking parameters, or null if [url] isn't a web link. */
    fun canonicalUrl(url: String): String? {
        val u = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        val scheme = u.scheme?.lowercase()
        if ((scheme != "http" && scheme != "https") || u.host.isNullOrBlank()) return null
        val query = u.rawQuery?.split("&")?.filter { part ->
            val k = part.substringBefore("=").lowercase()
            part.isNotBlank() && part.contains("=") && part.substringAfter("=").isNotEmpty() &&
                k !in tracking && !k.startsWith("utm_")
        }?.joinToString("&")?.ifBlank { null }
        val path = (u.rawPath ?: "").trimEnd('/').ifEmpty { "/" }
        return buildString {
            append("https://").append(u.host.lowercase())
            if (u.port != -1 && u.port != 443 && u.port != 80) append(":").append(u.port)
            append(path)
            if (query != null) append("?").append(query)
        }
    }
}
