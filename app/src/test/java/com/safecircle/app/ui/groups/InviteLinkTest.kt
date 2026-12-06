package com.safecircle.app.ui.groups

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InviteLinkTest {

    @Test
    fun `link for a code round-trips back to the code`() {
        val url = InviteLink.urlFor("AB23CD")
        assertEquals("https://safecircle-fb7b7.web.app/join/AB23CD", url)
        assertEquals("AB23CD", InviteLink.codeFrom(url.removePrefix("https://${InviteLink.HOST}")))
    }

    @Test
    fun `lowercase code and trailing slash are accepted`() {
        assertEquals("AB23CD", InviteLink.codeFrom("/join/ab23cd/"))
    }

    @Test
    fun `invalid paths give no code`() {
        assertNull(InviteLink.codeFrom(null))
        assertNull(InviteLink.codeFrom("/join/"))
        assertNull(InviteLink.codeFrom("/join/AB23C"))      // too short
        assertNull(InviteLink.codeFrom("/join/AB23CDE"))    // too long
        assertNull(InviteLink.codeFrom("/join/AB0OCD"))     // 0 and O are never in codes
        assertNull(InviteLink.codeFrom("/join/AB23CD/x"))
        assertNull(InviteLink.codeFrom("/other/AB23CD"))
    }

    @Test
    fun `share text contains the link and the code`() {
        val text = InviteLink.shareText("Family", "AB23CD")
        assert(text.contains("https://safecircle-fb7b7.web.app/join/AB23CD"))
        assert(text.contains("\"Family\""))
    }
}
