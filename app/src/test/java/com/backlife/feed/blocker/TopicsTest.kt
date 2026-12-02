package com.backlife.feed.blocker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Runs the example titles in tools/topics_cases.json, the same file the extension's and the
 * watcher's copies of the lists are checked against, so the three cannot drift apart.
 */
class TopicsTest {
    /** The file is one object of string arrays; that is all this reads. */
    private fun cases(): Map<String, List<String>> {
        val file = listOf("../tools/topics_cases.json", "tools/topics_cases.json").map { File(it) }.first { it.exists() }
        val text = file.readText()
        val out = LinkedHashMap<String, MutableList<String>>()
        var key: String? = null
        var inArray = false
        var i = 0
        while (i < text.length) {
            when (text[i]) {
                '[' -> inArray = true
                ']' -> { inArray = false; key = null }
                '"' -> {
                    val sb = StringBuilder()
                    i++
                    while (text[i] != '"') {
                        if (text[i] == '\\') i++
                        sb.append(text[i])
                        i++
                    }
                    if (inArray) out.getOrPut(key!!) { ArrayList() }.add(sb.toString()) else key = sb.toString()
                }
            }
            i++
        }
        return out
    }

    @Test fun everyExampleIsJudgedAsListed() {
        val all = cases()
        assertEquals(setOf("manhwa", "chess", "gaming", "fine"), all.keys)
        var n = 0
        for ((want, titles) in all) {
            for (t in titles) {
                n++
                assertEquals(t, want, Topics.banned(t) ?: "fine")
            }
        }
        assertTrue("too few examples read: $n", n > 90)
    }
}
