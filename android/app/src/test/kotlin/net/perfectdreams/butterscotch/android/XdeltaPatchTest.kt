package net.perfectdreams.butterscotch.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The files in resources/xdelta were made with `xdelta3 -e -W 16384 -S lzma` (or `none`), so they have several windows. */
class XdeltaPatchTest {
    @get:Rule val temp = TemporaryFolder()

    private fun resource(name: String) = File(javaClass.getResource("/xdelta/$name")!!.toURI())

    @Test fun appliesLzmaAndPlainPatches() {
        for (name in listOf("lzma", "plain")) {
            val target = temp.newFile()
            var reported = 0L
            XdeltaPatch.apply(resource("source.bin"), resource("$name.xdelta"), target) { reported += it }
            assertTrue(name, resource("target.bin").readBytes().contentEquals(target.readBytes()))
            assertEquals(target.length(), reported)
            assertEquals(target.length(), XdeltaPatch.targetSize(resource("$name.xdelta")))
        }
    }
}
