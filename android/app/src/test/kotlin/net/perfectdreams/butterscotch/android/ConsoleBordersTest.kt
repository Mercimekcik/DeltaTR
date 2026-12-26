package net.perfectdreams.butterscotch.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class ConsoleBordersTest {
    /** A picture the runtime wants but the app doesn't download would silently turn the borders off. */
    @Test
    fun imagesMatchTheTablesOfTheRuntime() {
        // Unit tests run in the module folder, the Butterscotch checkout is next to the repo (see README)
        val source = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "Butterscotch/src/console_border.c") }.firstOrNull { it.isFile }?.readText()
        // Built with -Pbutterscotch.dir from somewhere else
        assumeTrue(source != null)
        val wanted = mutableSetOf<String>()
        for (table in Regex("""CHAPTER_(\d)\[] = \{(.*?)\n};""", RegexOption.DOT_MATCHES_ALL).findAll(source!!)) {
            val (chapter, body) = table.destructured
            Regex("""FULL_BORDER\("(\w+)"\)""").findAll(body).forEach { wanted += "chapter$chapter/${it.groupValues[1]}.png" }
            Regex("""\{"(\w+)", (nullptr|"(\w+)")""").findAll(body).forEach {
                wanted += "chapter$chapter/${it.groupValues[3].ifEmpty { it.groupValues[1] }}.png"
            }
        }
        assertTrue(wanted.isNotEmpty())
        assertEquals(wanted, ConsoleBorders.IMAGES.toSet())
        assertEquals(50, ConsoleBorders.IMAGES.size)
    }
}
