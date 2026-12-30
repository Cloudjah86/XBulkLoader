package com.xbulkloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkParserTest {
    @Test
    fun parsesProfileLinksFromXAndTwitter() {
        assertEquals("fansophiirain2", LinkParser.parseAccountLink("https://x.com/fansophiirain2"))
        assertEquals("SophieRaiinAI", LinkParser.parseAccountLink("https://www.x.com/SophieRaiinAI/"))
        assertEquals("bopvibing", LinkParser.parseAccountLink("https://mobile.twitter.com/bopvibing?s=20"))
        assertEquals("FanASofey5", LinkParser.parseAccountLink("x.com/FanASofey5"))
        assertEquals("hisaraiskisa", LinkParser.parseAccountLink("https://x.com/hisaraiskisa/media"))
        assertEquals("HazlitBrian", LinkParser.parseAccountLink("https://x.com/HazlitBrian/status/1234567890"))
    }

    @Test
    fun parsesHandlesAndAtHandles() {
        assertEquals("Woodypickle", LinkParser.parseAccountLink("Woodypickle"))
        assertEquals("Woodypickle", LinkParser.parseAccountLink("  @Woodypickle  "))
    }

    @Test
    fun rejectsNonAccountLinks() {
        assertNull(LinkParser.parseAccountLink(""))
        assertNull(LinkParser.parseAccountLink("https://example.com/Woodypickle"))
        assertNull(LinkParser.parseAccountLink("https://x.com/home"))
        assertNull(LinkParser.parseAccountLink("https://x.com/i/flow/login"))
        assertNull(LinkParser.parseAccountLink("https://x.com/explore"))
        assertNull(LinkParser.parseAccountLink("https://x.com/a_b_c_d_e_f_g_h_i_j"))
        assertNull(LinkParser.parseAccountLink("not a link"))
        assertNull(LinkParser.parseAccountLink("@toolongusername123"))
    }
}
