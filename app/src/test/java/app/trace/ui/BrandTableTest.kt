package app.trace.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrandTableTest {
    private fun b(pkg: String) = BrandTable.entries.getValue(pkg)

    @Test fun youtubeIsClassicRedAndPinned() { assertEquals(0xFF0000, b("com.google.android.youtube").rgb); assertTrue(b("com.google.android.youtube").pinned) }
    @Test fun googleOneColourEach() {
        assertEquals(0xFBBC04, b("com.google.android.apps.docs.editors.slides").rgb)
        assertEquals(0xEA4335, b("com.google.android.gm").rgb)
        assertEquals(0x4285F4, b("com.android.chrome").rgb)
    }
    @Test fun slackAubergine() = assertEquals(0x4A154B, b("com.Slack").rgb)
    @Test fun userList() {
        for (p in listOf("com.whatsapp", "com.reddit.frontpage", "com.anthropic.claude", "com.openai.chatgpt", "com.discord",
            "tv.twitch.android.app", "com.linkedin.android", "com.facebook.katana", "com.microsoft.office.outlook")) assertTrue(p, p in BrandTable.entries)
        assertEquals(0xD97757, b("com.anthropic.claude").rgb)
        assertEquals(0xFF4500, b("com.reddit.frontpage").rgb)
    }
    @Test fun monochromeBrandsContrast() {
        assertTrue(b("com.openai.chatgpt").mono); assertTrue(b("com.twitter.android").mono); assertTrue(b("notion.id").mono)
        assertTrue(Palette.isMono(0x000000)); assertTrue(Palette.isMono(0xF2F2F2))
        assertFalse(Palette.isMono(0xD97757)); assertFalse(Palette.isMono(0xFF4500))
    }
}
