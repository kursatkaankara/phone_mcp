package dev.phonemcp.core

import dev.phonemcp.core.server.ToolArguments
import dev.phonemcp.core.server.ToolException
import dev.phonemcp.core.util.PhoneNumbers
import dev.phonemcp.core.util.TextMatching
import dev.phonemcp.core.util.TimeExpressions
import kotlinx.serialization.json.jsonObject
import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UtilTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val now = Instant.parse("2026-12-11T12:00:00Z") // 15:00 in Istanbul

    @Test
    fun `time expressions`() {
        assertEquals(Instant.parse("2026-12-11T10:00:00Z"), TimeExpressions.parse("2h", now, zone))
        assertEquals(Instant.parse("2026-12-11T11:30:00Z"), TimeExpressions.parse("30 minutes ago", now, zone))
        assertEquals(Instant.parse("2026-12-04T12:00:00Z"), TimeExpressions.parse("1w", now, zone))
        assertEquals(Instant.parse("2026-12-10T21:00:00Z"), TimeExpressions.parse("today", now, zone))
        assertEquals(Instant.parse("2026-12-09T21:00:00Z"), TimeExpressions.parse("dün", now, zone))
        assertEquals(Instant.parse("2026-12-09T21:00:00Z"), TimeExpressions.parse("2026-12-10", now, zone))
        assertEquals(Instant.parse("2026-12-10T05:00:00Z"), TimeExpressions.parse("2026-12-10T08:00", now, zone))
        assertEquals(Instant.parse("2026-12-10T05:00:00Z"), TimeExpressions.parse("2026-12-10 08:00:00", now, zone))
        assertEquals(Instant.parse("2026-12-10T08:00:00Z"), TimeExpressions.parse("2026-12-10T08:00:00Z", now, zone))
        assertEquals(Instant.parse("2026-12-10T05:00:00Z"), TimeExpressions.parse("2026-12-10T08:00:00+03:00", now, zone))
        assertEquals(Instant.ofEpochMilli(1765454400123), TimeExpressions.parse("1765454400123", now, zone))
        assertEquals(Instant.ofEpochSecond(1765454400), TimeExpressions.parse("1765454400", now, zone))
        assertFailsWith<IllegalArgumentException> { TimeExpressions.parse("next tuesday", now, zone) }
        assertEquals("2026-12-11T15:00:00+03:00", TimeExpressions.format(now.toEpochMilli() + 400, zone))
    }

    @Test
    fun `text matching folds case and turkish accents`() {
        assertTrue(TextMatching.contains("Şifreniz: 123456", "sifre"))
        assertTrue(TextMatching.contains("KARGONUZ YOLDA", "kargonuz"))
        assertTrue(TextMatching.contains("İstanbul'a geldim", "istanbul"))
        assertTrue(TextMatching.contains("Işık", "isik"))
        assertTrue(TextMatching.contains("Görüşürüz", "gorusuruz"))
        assertFalse(TextMatching.contains("Merhaba", "selam"))
    }

    @Test
    fun `phone numbers match across formats`() {
        assertTrue(PhoneNumbers.matches("+905551112233", "05551112233"))
        assertTrue(PhoneNumbers.matches("+90 (555) 111 22 33", "5551112233"))
        assertTrue(PhoneNumbers.matches("3434", "3434"))
        assertFalse(PhoneNumbers.matches("3434", "4343"))
        assertFalse(PhoneNumbers.matches("+905551112233", "+905551112234"))
        assertTrue(PhoneNumbers.matches("AKBANK", "akbank"))
        assertFalse(PhoneNumbers.matches("AKBANK", "5551112233"))
        assertTrue(PhoneNumbers.looksLikePhoneNumber("+90 555 111-22-33"))
        assertFalse(PhoneNumbers.looksLikePhoneNumber("Ahmet"))
        assertTrue(PhoneNumbers.partialMatch("+905551112233", "0555 111"))
        assertTrue(PhoneNumbers.partialMatch("TURKCELL", "turk"))
    }

    @Test
    fun `tool arguments are lenient but validated`() {
        val args = ToolArguments(
            McpJson.parseToJsonElement("""{"n":"5","big":1000,"b":"true","s":"  hi ","blank":" ","t":"2h","bad":"x","obj":{}}""").jsonObject,
            now = { now },
            zone = { zone },
        )
        assertEquals(5, args.int("n", 1, 1, 10))
        assertEquals(10, args.int("big", 1, 1, 10))
        assertEquals(3, args.int("missing", 3, 1, 10))
        assertTrue(args.boolean("b", false))
        assertEquals("hi", args.string("s"))
        assertNull(args.stringOrNull("blank"))
        assertEquals(Instant.parse("2026-12-11T10:00:00Z"), args.timeOrNull("t"))
        assertFailsWith<ToolException> { args.int("bad", 1) }
        assertFailsWith<ToolException> { args.string("obj") }
        assertFailsWith<ToolException> { args.timeOrNull("bad") }
        assertFailsWith<ToolException> { args.string("missing") }
        assertEquals("any", args.choice("missing", listOf("any", "incoming"), "any"))
    }
}
