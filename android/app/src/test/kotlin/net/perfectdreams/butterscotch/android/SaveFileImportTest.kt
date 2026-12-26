package net.perfectdreams.butterscotch.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SaveFileImportTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun `recognizes save files by name`() {
        assertEquals("filech5_0", SaveFileImport.saveNameOf("filech5_0"))
        assertEquals("filech5_0", SaveFileImport.saveNameOf("filech5_0 (1).txt"))
        assertEquals("filech2_3", SaveFileImport.saveNameOf("FILECH2_3.bin"))
        assertEquals("filech4_1_b", SaveFileImport.saveNameOf("filech4_1_b"))
        assertEquals("filech5_9", SaveFileImport.saveNameOf("filech5_9"))
        assertEquals("filech5_3_b", SaveFileImport.saveNameOf("filech5_3_b"))
        assertEquals("dr.ini", SaveFileImport.saveNameOf("dr (2).ini"))
        assertEquals("keyconfig_0.ini", SaveFileImport.saveNameOf("keyconfig_0.ini"))
        assertEquals("true_config.ini", SaveFileImport.saveNameOf("true_config.ini"))
        for (other in listOf("filech5_6", "desktop.ini", "steam_autocloud.vdf", "filech5", "filech5_0.zip", "../filech5_0", "", "xfilech5_0")) assertNull(other, SaveFileImport.saveNameOf(other))
    }

    @Test fun `replaces only that save and backs it up`() {
        val saveDir = File(temp.root, "saves/slot").apply { mkdirs() }
        File(saveDir, "dr.ini").writeText("ini")
        File(saveDir, "filech5_0").writeText("old")
        File(saveDir, "filech5_1").writeText("other")

        SaveFileImport.write("new".toByteArray(), saveDir, "filech5_0")
        assertEquals("new", File(saveDir, "filech5_0").readText())
        assertEquals("other", File(saveDir, "filech5_1").readText())
        assertEquals("ini", File(saveDir, "dr.ini").readText())
        val backup = SaveBackups.list(saveDir).single()
        assertEquals("old", File(backup.dir, "filech5_0").readText())

        SaveFileImport.write("first".toByteArray(), saveDir, "filech3_2")
        assertEquals("first", File(saveDir, "filech3_2").readText())
        assertEquals(1, SaveBackups.list(saveDir).size)
        SaveFileImport.write("ini2".toByteArray(), saveDir, "dr.ini")
        val iniBackup = SaveBackups.list(saveDir).first()
        assertEquals("dr.ini", iniBackup.saveFile)
        SaveBackups.restore(saveDir, iniBackup)
        assertEquals("ini", File(saveDir, "dr.ini").readText())
        assertThrows(IllegalArgumentException::class.java) { SaveFileImport.write(ByteArray(0), saveDir, "filech5_0") }
        assertEquals("new", File(saveDir, "filech5_0").readText())
    }
}
