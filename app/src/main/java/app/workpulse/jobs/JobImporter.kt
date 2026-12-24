package app.workpulse.jobs

import app.workpulse.core.Ids
import app.workpulse.data.db.JobEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Editable fields for a job being imported. Unknown fields stay null: nothing is filled in by guesswork. */
data class JobDraft(
    val title: String = "",
    val company: String = "",
    val location: String? = null,
    val country: String? = null,
    val employmentType: String? = null,
    val experienceLevel: String? = null,
    val experienceText: String? = null,
    val summary: String? = null,
    val postedAt: String? = null,
    val deadline: String? = null,
    val applyUrl: String = "",
    val source: String = "Manual",
    val verified: Boolean = false,
    val note: String? = null,
)

data class FeedImport(val jobs: List<JobEntity>, val errors: List<String>, val generator: String)

class JobImporter(
    private val http: OkHttpClient = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Fetches the page once (as a browser visit would) and reads its schema.org JobPosting, if any. */
    suspend fun draftFromUrl(rawUrl: String): JobDraft = withContext(Dispatchers.IO) {
        val url = JobKeys.canonicalUrl(extractUrl(rawUrl) ?: rawUrl) ?: return@withContext JobDraft(applyUrl = rawUrl.trim(),
            note = "That doesn't look like a web link.")
        val source = sourceName(url)
        val html = try {
            http.newCall(Request.Builder().url(url).header("Accept", "text/html").build()).execute().use { r ->
                if (!r.isSuccessful) return@withContext JobDraft(applyUrl = url, source = source,
                    note = "The page answered HTTP ${r.code}; fill in the details yourself.")
                r.body?.string().orEmpty().take(2_000_000)
            }
        } catch (e: IOException) {
            return@withContext JobDraft(applyUrl = url, source = source, note = "Couldn't load the page (${e.message}). Fill in the details yourself.")
        }
        parsePage(html, url, source)
    }

    fun parsePage(html: String, url: String, source: String = sourceName(url)): JobDraft {
        postings(html).firstOrNull()?.let { return fromJsonLd(it, url, source) }
        val title = Regex("""<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']+)""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
            ?: Regex("""<title>([^<]+)</title>""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
        return JobDraft(
            title = title?.let(::unescape)?.trim().orEmpty(), applyUrl = url, source = source,
            note = "The page has no structured job data. Check the title and fill in the company yourself.",
        )
    }

    private fun postings(html: String): List<JsonObject> {
        val out = ArrayList<JsonObject>()
        val scripts = Regex("""<script[^>]+type=["']application/ld\+json["'][^>]*>(.*?)</script>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).findAll(html)
        for (m in scripts) {
            val el = runCatching { json.parseToJsonElement(m.groupValues[1].trim()) }.getOrNull() ?: continue
            collect(el, out)
        }
        return out
    }

    private fun collect(el: JsonElement, out: MutableList<JsonObject>) {
        when (el) {
            is JsonArray -> el.forEach { collect(it, out) }
            is JsonObject -> {
                val type = el["@type"]
                val isPosting = (type as? JsonPrimitive)?.contentOrNull == "JobPosting" ||
                    (type as? JsonArray)?.any { (it as? JsonPrimitive)?.contentOrNull == "JobPosting" } == true
                if (isPosting) out += el
                listOf("@graph", "itemListElement", "item").forEach { k -> el[k]?.let { collect(it, out) } }
            }
            else -> Unit
        }
    }

    private fun fromJsonLd(p: JsonObject, pageUrl: String, source: String): JobDraft {
        fun str(e: JsonElement?): String? = when (e) {
            is JsonPrimitive -> e.contentOrNull?.takeIf { it.isNotBlank() }
            is JsonArray -> e.firstOrNull()?.let(::str)
            is JsonObject -> str(e["name"])
            else -> null
        }
        val org = p["hiringOrganization"]
        val loc = (p["jobLocation"] as? JsonArray)?.firstOrNull() ?: p["jobLocation"]
        val addr = (loc as? JsonObject)?.get("address")
        val city = (addr as? JsonObject)?.let { str(it["addressLocality"]) }
        val countryText = (addr as? JsonObject)?.let { str(it["addressCountry"]) }
        val location = listOfNotNull(city, (addr as? JsonObject)?.let { str(it["addressRegion"]) }, countryText)
            .distinct().joinToString(", ").ifBlank { str(addr) }
        val exp = p["experienceRequirements"]
        return JobDraft(
            title = unescape(str(p["title"]).orEmpty()),
            company = unescape(str(org).orEmpty()),
            location = location,
            country = Countries.of(countryText, location),
            employmentType = employmentType(str(p["employmentType"])),
            experienceLevel = experienceFromTitle(str(p["title"]).orEmpty()),
            experienceText = (exp as? JsonObject)?.let { o -> str(o["monthsOfExperience"])?.let { "$it months" } ?: str(o["description"]) } ?: str(exp),
            summary = summarize(str(p["description"])),
            postedAt = str(p["datePosted"])?.take(10)?.takeIf { it.matches(Regex("""\d{4}-\d{2}-\d{2}""")) },
            deadline = str(p["validThrough"])?.take(10)?.takeIf { it.matches(Regex("""\d{4}-\d{2}-\d{2}""")) },
            applyUrl = JobKeys.canonicalUrl(str(p["url"]) ?: pageUrl) ?: pageUrl,
            source = source,
            verified = true,
            note = "Read from the posting page's structured data.",
        )
    }

    fun toEntity(d: JobDraft, ownerId: String?, origin: String = "manual"): JobEntity {
        val url = JobKeys.canonicalUrl(d.applyUrl) ?: d.applyUrl
        val city = d.location?.split(",")?.firstOrNull()?.trim()?.ifBlank { null }
        val base = JobKeys.dedupeKey(d.title, d.company, city)
        return JobEntity(
            id = Ids.random(), dedupeKey = if (ownerId != null) "user:$ownerId:$base" else "local:$base",
            origin = origin, ownerId = ownerId, title = d.title.trim(), company = d.company.trim(),
            location = d.location?.trim()?.ifBlank { null }, city = city, country = d.country,
            employmentType = d.employmentType, experienceLevel = d.experienceLevel, experienceText = d.experienceText,
            industry = null, summary = d.summary, postedAt = d.postedAt, deadline = d.deadline, applyUrl = url,
            source = d.source, sourceUrl = null, verification = if (d.verified) "verified" else "unverified",
            verificationNote = d.note ?: "Entered manually", nationalityRestriction = Restrictions.find(d.title, d.summary, d.experienceText),
            extraJson = null, status = "active", firstSeenAtMs = clock(), serverUpdatedAt = null, pendingUpload = ownerId != null,
        )
    }

    /** Reads a workpulse.jobfeed/1 file (for example from the daily Claude scheduled task). */
    fun parseFeed(text: String): FeedImport {
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: return FeedImport(emptyList(), listOf("Not a JSON file."), "?")
        if ((root["schema"] as? JsonPrimitive)?.contentOrNull != "workpulse.jobfeed/1") {
            return FeedImport(emptyList(), listOf("Not a WorkPulse job feed (schema workpulse.jobfeed/1)."), "?")
        }
        val generator = (root["generator"] as? JsonPrimitive)?.contentOrNull ?: "feed"
        val jobs = ArrayList<JobEntity>()
        val errors = ArrayList<String>()
        (root["jobs"] as? JsonArray).orEmpty().forEachIndexed { i, el ->
            val o = el as? JsonObject ?: run { errors += "jobs[$i]: not an object"; return@forEachIndexed }
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            val title = s("title"); val company = s("company"); val rawUrl = s("apply_url"); val source = s("source")
            val url = rawUrl?.let(JobKeys::canonicalUrl)
            if (title == null || company == null || url == null || source == null) {
                errors += "jobs[$i]: needs title, company, source and a web apply_url"; return@forEachIndexed
            }
            val location = s("location")
            val city = s("city") ?: location?.split(",")?.firstOrNull()?.trim()
            val extra = JsonObject(listOf("track", "cv_variant", "salary_text", "notes").mapNotNull { k -> o[k]?.let { k to it } }.toMap())
            jobs += JobEntity(
                id = Ids.stable("feed", JobKeys.dedupeKey(title, company, city)),
                dedupeKey = JobKeys.dedupeKey(title, company, city), origin = "feed", ownerId = null,
                title = title, company = company, location = location, city = city,
                country = s("country")?.uppercase()?.takeIf { it.matches(Regex("[A-Z]{2}")) },
                employmentType = s("employment_type")?.takeIf { it in EMPLOYMENT_TYPES },
                experienceLevel = s("experience_level")?.takeIf { it in EXPERIENCE_LEVELS },
                experienceText = s("experience_text"), industry = s("industry"), summary = s("summary"),
                postedAt = s("posted_at")?.takeIf { it.matches(Regex("""\d{4}-\d{2}-\d{2}""")) },
                deadline = s("deadline")?.takeIf { it.matches(Regex("""\d{4}-\d{2}-\d{2}""")) },
                applyUrl = url, source = source, sourceUrl = s("source_url"),
                verification = if (s("verification") == "verified") "verified" else "unverified",
                verificationNote = s("verification_note"),
                nationalityRestriction = s("nationality_restriction") ?: Restrictions.find(title, s("summary"), s("experience_text")),
                extraJson = if (extra.isEmpty()) null else extra.toString(), status = "active",
                firstSeenAtMs = clock(), serverUpdatedAt = null,
            )
        }
        return FeedImport(jobs, errors, generator)
    }

    companion object {
        val EMPLOYMENT_TYPES = setOf("full_time", "part_time", "contract", "internship", "temporary", "other")
        val EXPERIENCE_LEVELS = setOf("internship", "entry", "junior", "mid", "senior", "unknown")

        fun extractUrl(text: String): String? = Regex("""https?://\S+""").find(text)?.value?.trimEnd('.', ',', ')', '"')

        fun sourceName(url: String): String {
            val host = runCatching { java.net.URI(url).host.lowercase() }.getOrNull() ?: return "Manual"
            return when {
                "linkedin." in host -> "LinkedIn"
                "indeed." in host -> "Indeed"
                "bayt." in host -> "Bayt"
                "gulftalent." in host -> "GulfTalent"
                "naukrigulf." in host -> "Naukrigulf"
                "greenhouse.io" in host -> "Greenhouse"
                "lever.co" in host -> "Lever"
                "smartrecruiters." in host -> "SmartRecruiters"
                else -> host.removePrefix("www.")
            }
        }

        fun employmentType(text: String?): String? {
            val t = text?.lowercase() ?: return null
            return when {
                "intern" in t -> "internship"
                "part" in t -> "part_time"
                "contract" in t || "contractor" in t -> "contract"
                "temp" in t -> "temporary"
                "full" in t || "permanent" in t -> "full_time"
                else -> null
            }
        }

        fun experienceFromTitle(title: String): String? {
            val w = JobKeys.normalizeTitle(title).split(" ").toSet()
            return when {
                w.any { it in setOf("intern", "internship") } -> "internship"
                w.any { it in setOf("trainee", "apprentice", "graduate", "grad", "fresher", "entry") } -> "entry"
                w.any { it in setOf("junior", "jr", "associate") } -> "junior"
                w.any { it in setOf("senior", "sr", "lead", "principal", "head", "manager", "director", "chief") } -> "senior"
                else -> null
            }
        }

        fun summarize(html: String?, limit: Int = 600): String? {
            // Unescape first: many pages publish descriptions as escaped HTML ("&lt;p&gt;"), so tags only appear after it.
            val text = html?.let { unescape(unescape(it).replace(Regex("<[^>]+>"), " ")) }?.replace(Regex("""\s+"""), " ")?.replace(Regex("""\s+([.,;:!?])"""), "$1")?.trim()
            if (text.isNullOrEmpty()) return null
            return if (text.length <= limit) text else text.take(limit).substringBeforeLast(". ", text.take(limit)) + " …"
        }

        fun unescape(s: String): String = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#39;", "'").replace("&#x27;", "'").replace("&nbsp;", " ")
    }
}

object Countries {
    private val places = linkedMapOf(
        "QA" to listOf("qatar", "doha", "lusail", "al rayyan", "rayyan", "ras laffan", "mesaieed", "al wakrah", "wakrah", "al khor", "dukhan"),
        "SA" to listOf("saudi", "ksa", "riyadh", "jeddah", "dammam", "khobar", "dhahran", "jubail", "neom", "mecca", "makkah", "medina"),
        "BH" to listOf("bahrain", "manama", "muharraq"),
        "AE" to listOf("united arab emirates", "uae", "dubai", "abu dhabi", "sharjah"),
        "OM" to listOf("oman", "muscat"),
        "KW" to listOf("kuwait"),
        "DZ" to listOf("algeria", "algiers", "oran", "tlemcen"),
    )
    val known = listOf("QA", "SA", "BH", "AE", "OM", "KW", "DZ")

    fun of(vararg texts: String?): String? {
        for (t in texts) {
            val s = t?.lowercase()?.trim() ?: continue
            if (s.length == 2 && s.uppercase() in known) return s.uppercase()
            val padded = " " + s.replace(Regex("""[^\p{L}\p{N}]+"""), " ") + " "
            for ((code, names) in places) if (names.any { " $it " in padded }) return code
        }
        return null
    }

    fun name(code: String?): String = when (code) {
        "QA" -> "Qatar"; "SA" -> "Saudi Arabia"; "BH" -> "Bahrain"; "AE" -> "UAE"; "OM" -> "Oman"
        "KW" -> "Kuwait"; "DZ" -> "Algeria"; null -> "All countries"; else -> code
    }
}

object Restrictions {
    private val pattern = Regex(
        """\b(?:qatari|saudi|bahraini|emirati|omani|kuwaiti)s?\s+(?:nationals?|citizens?)\s*(?:only)?""" +
            """|\b(?:qatari|saudi|bahraini|emirati)\s+(?:&|and)\s+children of [a-z]+ mothers?""" +
            """|\bqatari[sz]ation\b|\bsaudi[sz]ation\b|\bbahraini[sz]ation\b|\bemirati[sz]ation\b|\bnationali[sz]ation\b""" +
            """|\bnationals?\s+only\b""",
        RegexOption.IGNORE_CASE,
    )

    /** Quotes the posting's own nationals-only wording if present. Never inferred otherwise. */
    fun find(vararg texts: String?): String? {
        for (t in texts) pattern.find(t ?: continue)?.let { return "Posting states: " + it.value.trim() }
        return null
    }
}
