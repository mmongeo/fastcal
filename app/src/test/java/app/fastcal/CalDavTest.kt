package app.fastcal

import app.fastcal.data.AuthException
import app.fastcal.data.CalDav
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.IOException
import java.time.LocalDate

class CalDavTest {
    private val days = LocalDate.parse("2026-12-01")..LocalDate.parse("2026-12-31")

    @Test fun rejectedPassword() = MockWebServer().use { s ->
        s.enqueue(MockResponse().setResponseCode(401))
        assertThrows(AuthException::class.java) { CalDav("a", "b", s.url("/dav/")).calendars() }
        Unit
    }

    @Test fun passwordIsNeverSentToAnotherHost() = MockWebServer().use { s ->
        s.enqueue(MockResponse().setResponseCode(207).setBody(
            """<multistatus xmlns="DAV:"><response><href>/dav/</href><propstat><prop><current-user-principal>
               <href>https://evil.example/p/</href></current-user-principal></prop></propstat></response></multistatus>"""))
        assertThrows(IOException::class.java) { CalDav("a", "b", s.url("/dav/")).calendars() }
        assertEquals(1, s.requestCount)
    }

    /** Cyrus, Fastmail's server, uses default-namespace prefixes, a home listing with non-calendars, and #RRGGBBAA colors. */
    @Test fun cyrusStyleResponses() = MockWebServer().use { s ->
        fun ok(xml: String) = s.enqueue(MockResponse().setResponseCode(207).setBody(
            """<?xml version="1.0" encoding="utf-8"?><D:multistatus xmlns:D="DAV:" xmlns:C="urn:ietf:params:xml:ns:caldav" xmlns:CS="http://calendarserver.org/ns/" xmlns:A="http://apple.com/ns/ical/">$xml</D:multistatus>"""))
        fun resp(href: String, prop: String) = "<D:response><D:href>$href</D:href><D:propstat><D:prop>$prop</D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>"
        ok(resp("/dav/calendars/", "<D:current-user-principal><D:href>/dav/principals/user/me@x.y/</D:href></D:current-user-principal>"))
        ok(resp("/dav/principals/user/me@x.y/", "<C:calendar-home-set><D:href>/dav/calendars/user/me@x.y/</D:href></C:calendar-home-set>"))
        ok(resp("/dav/calendars/user/me@x.y/", "<D:resourcetype><D:collection/></D:resourcetype>") +
            resp("/dav/calendars/user/me@x.y/Inbox/", "<D:resourcetype><D:collection/><C:schedule-inbox/></D:resourcetype>") +
            resp("/dav/calendars/user/me@x.y/tasks/", "<D:resourcetype><D:collection/><C:calendar/></D:resourcetype><C:supported-calendar-component-set><C:comp name=\"VTODO\"/></C:supported-calendar-component-set>") +
            resp("/dav/calendars/user/me@x.y/abc-1/", "<D:resourcetype><D:collection/><C:calendar/></D:resourcetype><D:displayname>Personal &amp; home</D:displayname><A:calendar-color>#3A429CFF</A:calendar-color><CS:getctag>1-2</CS:getctag><C:supported-calendar-component-set><C:comp name=\"VEVENT\"/></C:supported-calendar-component-set>"))
        val c = CalDav("me@x.y", "pw", s.url("/dav/calendars/")).calendars().single()
        assertEquals("Personal & home", c.name)
        assertEquals(0xFF3A429C.toInt(), c.color)
        assertEquals("1-2", c.ctag)
        assertEquals(s.url("/dav/calendars/user/me@x.y/abc-1/").toString(), c.url)
    }

    @Test fun repeatedSaveIsNotAnError() = MockWebServer().use { s ->
        s.enqueue(MockResponse().setResponseCode(412))
        CalDav("a", "b", s.url("/dav/")).create(s.url("/dav/cal/").toString(), "id-1", "x")
        val r = s.takeRequest()
        assertEquals("PUT /dav/cal/id-1.ics *", "${r.method} ${r.path} ${r.getHeader("If-None-Match")}")
    }

    @Test fun refusedSaveIsReported() = MockWebServer().use { s ->
        s.enqueue(MockResponse().setResponseCode(403))
        val e = assertThrows(IOException::class.java) {
            CalDav("a", "b", s.url("/dav/")).create(s.url("/dav/cal/").toString(), "id-1", "x")
        }
        assert("didn't allow" in e.message!!)
    }

    /** Runs against a real CalDAV server when RADICALE_URL is set. */
    @Test fun liveServer() {
        val url = System.getenv("RADICALE_URL")
        assumeTrue(url != null)
        val dav = CalDav("me", "pw", url!!.toHttpUrl())
        val cal = dav.calendars().single()
        assertEquals("Work", cal.name)
        assertEquals(0xFFD50000.toInt(), cal.color)
        val ics = dav.events(cal.url, days)
        assertEquals(1, ics.size) // the one outside the range is filtered by the server
        assert("SUMMARY:Standup" in ics[0].ics)

        assert(cal.writable)
        val start = java.time.LocalDateTime.parse("2027-01-12T10:00")
        val draft = app.fastcal.data.Draft("live-${System.nanoTime()}", cal.url, "Added; by, test", "", "a\nb", false, start, start.plusHours(1))
        val zone = java.time.ZoneId.of("America/New_York")
        repeat(2) { dav.create(cal.url, draft.uid, app.fastcal.data.IcsEditor(zone).create(draft)) } // the second is a retry
        val jan = LocalDate.parse("2027-01-12")..LocalDate.parse("2027-01-12")
        val found = dav.events(cal.url, jan).filter { draft.uid in it.ics }
        assertEquals(1, found.size)
        val event = app.fastcal.data.IcsExpander(jan, "me").expand(found[0].ics).single()
        assertEquals("Added; by, test", event.title)
        assertEquals("a\nb", event.description)
        val first = dav.get(found[0].href)
        assert(first.etag != null)
        dav.update(first, first.ics.replace("Added", "Changed"))
        assert("Changed" in dav.get(first.href).ics)
        // The copy read before that change is out of date and must not win.
        assertThrows(IOException::class.java) { dav.update(first, first.ics) }
        assertThrows(IOException::class.java) { dav.delete(first) }
        dav.delete(dav.get(first.href))
        assertThrows(IOException::class.java) { dav.get(first.href) }
        assertEquals("2027-01-12T15:00:00Z", java.time.Instant.ofEpochMilli(event.spans[0].start).toString())
    }
}
