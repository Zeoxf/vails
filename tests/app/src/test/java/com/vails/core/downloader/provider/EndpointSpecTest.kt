package com.vails.core.downloader.provider

import org.junit.Assert.*
import org.junit.Test

class EndpointSpecTest {

    @Test fun parse_scopeAndPost() {
        val p = EndpointSpec.parse("tiktok|post|https://h.example.com/api?url={url}&hd=1")
        assertTrue(p.errors.isEmpty())
        val s = p.specs.single()
        assertEquals("tiktok", s.scope)
        assertTrue(s.post)
        assertEquals("https://h.example.com/api", s.build("https://vt.tiktok.com/ZS1/"))
        assertEquals("url=https%3A%2F%2Fvt.tiktok.com%2FZS1%2F&hd=1", String(s.body("https://vt.tiktok.com/ZS1/")!!))
    }

    @Test fun parse_disabledLine() {
        val s = EndpointSpec.parse("# https://h.example.com/?u={url}").specs.single()
        assertFalse(s.enabled)
        assertNull(s.scope)
    }

    @Test fun parse_errors() {
        assertTrue(EndpointSpec.parse("http://h.example.com/?u={url}").errors.single().contains("https"))
        assertTrue(EndpointSpec.parse("https://h.example.com/?u=1").errors.single().contains("{url}"))
        // baris nonaktif yang salah tidak dilaporkan sebagai galat
        assertTrue(EndpointSpec.parse("# http://bad").errors.isEmpty())
    }

    @Test fun defaultsParseCleanly() {
        val p = EndpointSpec.parse(EndpointSpec.DEFAULT_LINES)
        assertTrue(p.errors.toString(), p.errors.isEmpty())
        assertEquals(10, p.specs.size)
        assertTrue(p.specs.first().tikTokOnly)
    }

    @Test fun appliesTo() {
        val tt = EndpointSpec.parse("tiktok|https://h.example.com/?u={url}").specs.single()
        val any = EndpointSpec.parse("https://h.example.com/?u={url}").specs.single()
        assertTrue(tt.appliesTo("tiktok")); assertFalse(tt.appliesTo("instagram"))
        assertTrue(any.appliesTo("instagram"))
    }
}
