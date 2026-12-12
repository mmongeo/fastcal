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
        assert("SUMMARY:Standup" in ics[0])
    }
}
