package app.fastcal.data

import app.fastcal.BuildConfig
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

class AuthException : IOException("Fastmail rejected the email address or app password")

data class RemoteCal(val url: String, val name: String, val color: Int?, val ctag: String?, val writable: Boolean)

/** An entry on the server: an event with all its exceptions. */
data class Resource(val href: String, val ics: String, val etag: String? = null)

/** Minimal CalDAV client. */
class CalDav(email: String, password: String, private val base: HttpUrl = BuildConfig.CALDAV_URL.toHttpUrl()) {
    private val auth = Credentials.basic(email, password, Charsets.UTF_8)

    fun calendars(): List<RemoteCal> {
        val principal = propfindHref(base, "<d:current-user-principal/>", DAV, "current-user-principal")
        val home = propfindHref(principal, "<c:calendar-home-set/>", CALDAV, "calendar-home-set")
        val body = """<d:propfind xmlns:d="$DAV" xmlns:c="$CALDAV" xmlns:cs="$CS" xmlns:a="$APPLE"><d:prop>
            <d:resourcetype/><d:displayname/><a:calendar-color/><cs:getctag/><d:sync-token/>
            <c:supported-calendar-component-set/><d:current-user-privilege-set/></d:prop></d:propfind>"""
        return request("PROPFIND", home, "1", body).responses().mapNotNull { r ->
            if (r.first(DAV, "resourcetype")?.first(CALDAV, "calendar") == null) return@mapNotNull null
            val comps = r.first(CALDAV, "supported-calendar-component-set")?.all(CALDAV, "comp")
                ?.map { it.getAttribute("name").uppercase() }.orEmpty()
            if (comps.isNotEmpty() && "VEVENT" !in comps) return@mapNotNull null
            val url = resolve(home, r.href() ?: return@mapNotNull null)
            RemoteCal(
                url = url.toString(),
                name = r.text(DAV, "displayname") ?: url.pathSegments.last { it.isNotEmpty() },
                color = parseColor(r.text(APPLE, "calendar-color")),
                ctag = r.text(CS, "getctag") ?: r.text(DAV, "sync-token"),
                // Servers that don't say are given the benefit of the doubt; a refused save is reported then.
                writable = r.first(DAV, "current-user-privilege-set")?.let { set ->
                    WRITE_PRIVILEGES.any { set.first(DAV, it) != null } || set.all(DAV, "privilege").isEmpty()
                } ?: true,
            )
        }
    }

    /** Every event resource that touches [days]. */
    fun events(calendarUrl: String, days: ClosedRange<LocalDate>): List<Resource> {
        val calendar = calendarUrl.toHttpUrl()
        fun LocalDate.utc() = atStartOfDay().atOffset(ZoneOffset.UTC).format(UTC_STAMP)
        // One extra day on each side covers any time zone offset.
        val range = """start="${days.start.minusDays(1).utc()}" end="${days.endInclusive.plusDays(2).utc()}""""
        val body = """<c:calendar-query xmlns:d="$DAV" xmlns:c="$CALDAV"><d:prop><c:calendar-data/></d:prop>
            <c:filter><c:comp-filter name="VCALENDAR"><c:comp-filter name="VEVENT">
            <c:time-range $range/></c:comp-filter></c:comp-filter></c:filter></c:calendar-query>"""
        return request("REPORT", calendar, "1", body).responses().mapNotNull { r ->
            val ics = r.text(CALDAV, "calendar-data") ?: return@mapNotNull null
            Resource(resolve(calendar, r.href() ?: return@mapNotNull null).toString(), ics)
        }
    }

    /** Adds a new event. Safe to repeat: an event with the same [uid] is never overwritten or duplicated. */
    fun create(calendarUrl: String, uid: String, ics: String) {
        val url = resolve(base, calendarUrl).newBuilder().addPathSegment("").build().resolve("$uid.ics")!!
        write(Request.Builder().url(url).header("If-None-Match", "*").put(ics.toRequestBody(ICS))) {
            it == 412 // an earlier attempt already got through
        }
    }

    fun get(href: String): Resource {
        val req = Request.Builder().url(resolve(base, href)).header("Authorization", auth).build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == 401) throw AuthException()
            if (resp.code == 404 || resp.code == 410) throw IOException("This event no longer exists.")
            if (!resp.isSuccessful) throw IOException("Server error ${resp.code}")
            return Resource(href, resp.body!!.string(), resp.header("ETag"))
        }
    }

    /** Replaces [old] unless it has changed on the server since it was read. */
    fun update(old: Resource, ics: String) =
        write(Request.Builder().url(resolve(base, old.href)).ifUnchanged(old).put(ics.toRequestBody(ICS)))

    fun delete(old: Resource) =
        write(Request.Builder().url(resolve(base, old.href)).ifUnchanged(old).delete()) { it == 404 || it == 410 }

    private fun Request.Builder.ifUnchanged(old: Resource) = apply { old.etag?.let { header("If-Match", it) } }

    private fun write(request: Request.Builder, alreadyDone: (Int) -> Boolean = { false }) {
        http.newCall(request.header("Authorization", auth).build()).execute().use { resp ->
            when {
                resp.isSuccessful || alreadyDone(resp.code) -> Unit
                resp.code == 401 -> throw AuthException()
                resp.code == 403 -> throw IOException(
                    "Fastmail didn't allow this change. Check that your app password can change calendars, " +
                        "and that you organize the event if it has guests.")
                resp.code == 412 -> throw IOException("This event was just changed somewhere else. Close it and try again.")
                else -> throw IOException("Server error ${resp.code}")
            }
        }
    }

    private fun propfindHref(url: HttpUrl, prop: String, ns: String, name: String): HttpUrl {
        val body = """<d:propfind xmlns:d="$DAV" xmlns:c="$CALDAV"><d:prop>$prop</d:prop></d:propfind>"""
        val href = request("PROPFIND", url, "0", body).documentElement.first(ns, name)?.text(DAV, "href")
            ?: throw IOException("The server didn't report a $name")
        return resolve(url, href)
    }

    private fun resolve(from: HttpUrl, href: String): HttpUrl {
        val url = from.resolve(href) ?: throw IOException("Bad link from server: $href")
        // Never send the password anywhere but the configured server.
        if (url.host != base.host || url.scheme != base.scheme) throw IOException("Unexpected server: ${url.host}")
        return url
    }

    private fun request(method: String, url: HttpUrl, depth: String, xml: String): Document {
        val req = Request.Builder().url(url).header("Authorization", auth).header("Depth", depth)
            .method(method, ("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n$xml").toRequestBody(XML)).build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403) throw AuthException()
            if (!resp.isSuccessful) throw IOException("Server error ${resp.code}")
            val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            return try {
                factory.newDocumentBuilder().parse(resp.body!!.byteStream())
            } catch (e: org.xml.sax.SAXException) {
                throw IOException("Unreadable server response", e)
            }
        }
    }

    private fun Document.responses() = documentElement.all(DAV, "response")
    private fun Element.href() = (0 until childNodes.length).map { childNodes.item(it) }
        .firstOrNull { it.nodeType == Node.ELEMENT_NODE && it.localName == "href" }?.textContent?.trim()
    private fun Element.all(ns: String, name: String): List<Element> =
        getElementsByTagNameNS(ns, name).let { l -> List(l.length) { l.item(it) as Element } }
    private fun Element.first(ns: String, name: String) = getElementsByTagNameNS(ns, name).item(0) as Element?
    private fun Element.text(ns: String, name: String) = first(ns, name)?.textContent?.trim()?.ifEmpty { null }

    companion object {
        private const val DAV = "DAV:"
        private const val CALDAV = "urn:ietf:params:xml:ns:caldav"
        private const val CS = "http://calendarserver.org/ns/"
        private const val APPLE = "http://apple.com/ns/ical/"
        private val XML = "application/xml; charset=utf-8".toMediaType()
        private val ICS = "text/calendar; charset=utf-8".toMediaType()
        private val WRITE_PRIVILEGES = listOf("all", "write", "write-content", "bind")
        private val UTC_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
        private val http by lazy {
            OkHttpClient.Builder().followRedirects(false).callTimeout(90, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS).build()
        }

        /** Accepts #RGB, #RRGGBB and Apple's #RRGGBBAA; returns opaque ARGB. */
        fun parseColor(s: String?): Int? {
            var hex = s?.removePrefix("#") ?: return null
            if (hex.length == 3) hex = hex.map { "$it$it" }.joinToString("")
            if (hex.length != 6 && hex.length != 8) return null
            return hex.take(6).toIntOrNull(16)?.or(0xFF000000.toInt())
        }
    }
}
