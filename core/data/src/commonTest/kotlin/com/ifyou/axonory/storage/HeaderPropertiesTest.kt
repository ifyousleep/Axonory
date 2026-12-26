package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.Property
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class HeaderPropertiesTest {
    @Test fun changingStatusPreservesEveryOtherByte() {
        val random = Random(260126)
        repeat(256) { case ->
            val newline = if (random.nextBoolean()) "\r\n" else "\n"
            val bom = if (random.nextBoolean()) "\uFEFF" else ""
            val quote = listOf("", "'", "\"").random(random)
            val prefix = bom + listOf("---", "extra: 'open # $case'", "status: $quote").joinToString(newline)
            val suffix = listOf("$quote  # open", "tags: [garden, test]", "---", "open 🌲", "---", "").joinToString(newline)
            val original = prefix + "open" + suffix
            val changed = assertNotNull(parseHeader(original)?.patch(original, "status", "done"), "case $case")
            assertEquals(prefix + "done" + suffix, changed)
            assertEquals(original, parseHeader(changed)?.patch(changed, "status", "open"))
        }
    }

    @Test fun malformedHeadersEitherRefuseOrPreserveTheBody() {
        val random = Random(4711)
        val alphabet = " #:'[]{}-&*|>!%\\\"\t\n\r012abЯ"
        var accepted = 0
        repeat(1000) { case ->
            val noise = buildString { repeat(random.nextInt(128)) { append(alphabet.random(random)) } }
            val source = "---\nextra: $noise\nstatus: open\n---\nbody $case"
            val header = parseHeader(source) ?: return@repeat
            val changed = header.patch(source, "status", "done") ?: return@repeat
            accepted++
            val after = assertNotNull(parseHeader(changed))
            assertEquals(source.substring(header.body), changed.substring(after.body), "case $case")
            assertEquals(header.values + ("status" to Property.Scalar("done")), after.values)
        }
        assertTrue(accepted in 1..999, "The corpus must exercise both refusal and successful edits")
    }
}
