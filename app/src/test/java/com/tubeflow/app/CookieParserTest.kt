package com.tubeflow.app

import com.tubeflow.app.security.CookieParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CookieParserTest {

    @Test
    fun parsesNetscapeCookies() {
        val raw = """
            # Netscape HTTP Cookie File
            .youtube.com	TRUE	/	TRUE	1893456000	SID	abc123
            .google.com	TRUE	/	TRUE	1893456000	HSID	xyz789
        """.trimIndent()
        val out = CookieParser.toNetscapeFormat(raw)
        assertEquals(2, CookieParser.countCookies(out))
        assertTrue(out.contains(".youtube.com"))
    }

    @Test
    fun parsesJsonCookiesFromCookieEditor() {
        val json = """
            [
              {"domain": ".youtube.com", "name": "SAPISID", "value": "val1", "path": "/", "secure": true, "expirationDate": 1893456000}
            ]
        """.trimIndent()
        val out = CookieParser.toNetscapeFormat(json)
        assertEquals(1, CookieParser.countCookies(out))
        assertTrue(out.contains("SAPISID\tval1"))
    }

    @Test
    fun parsesRawCookieHeader() {
        val header = "Cookie: SID=abc; PREF=tz=Asia.Dhaka"
        val out = CookieParser.toNetscapeFormat(header)
        assertEquals(2, CookieParser.countCookies(out))
        assertTrue(out.contains("PREF\ttz=Asia.Dhaka"))
    }

    @Test
    fun rejectsInvalidDomains() {
        assertEquals("", CookieParser.sanitizeDomain("not a domain!"))
        assertEquals(".youtube.com", CookieParser.sanitizeDomain("https://.youtube.com/watch"))
    }
}
