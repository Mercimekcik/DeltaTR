package net.perfectdreams.butterscotch.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class GameFilesTest {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var dir: File
    private lateinit var files: GameFiles

    private val vanilla = mapOf(
        "data.win" to "FORM root",
        "mus/a.ogg" to "music",
        "chapter1_windows/data.win" to "FORM ch1",
        "chapter1_windows/lang/lang_en.json" to "english",
    )

    @Before fun setUp() {
        dir = temp.newFolder("game")
        files = GameFiles(dir)
    }

    private fun zip(content: Map<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            for ((name, text) in content) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
            }
        }
    }.toByteArray()

    private fun import(content: Map<String, String>) {
        files.beginImport()
        files.extractForImport(zip(content).inputStream())
        files.finishImport { }
    }

    private fun patch(version: String, content: Map<String, String>) {
        val file = temp.newFile().apply { writeBytes(zip(content)) }
        files.extractPatch(file)
        files.commitPatch(version, "")
    }

    private fun bundle() = files.bundle.walkTopDown().filter { it.isFile }
        .associate { it.relativeTo(files.bundle).invariantSeparatorsPath to it.readText() }

    @Test fun importsFromWrapperFolderAndSkipsJunk() {
        import(vanilla.mapKeys { "steam/DELTARUNE/" + it.key } + ("steam/DELTARUNE/DELTARUNE.exe" to "x") + ("steam/readme.txt" to "x"))
        assertEquals(vanilla, bundle())
        assertEquals(listOf("bundle"), dir.list()!!.toList())
    }

    @Test fun rejectsPathsOutsideTheFolder() {
        assertNull(GameFiles.cleanPath("../data.win"))
        assertNull(GameFiles.cleanPath("a\\..\\..\\data.win"))
        assertEquals("etc/x", GameFiles.cleanPath("/etc/x"))
    }

    @Test fun failedImportKeepsTheCurrentGame() {
        import(vanilla)
        assertThrows(GameFilesException::class.java) { import(mapOf("photo.jpg" to "x")) }
        // A chapter's folder instead of the main one has no data.win next to the chapters
        assertThrows(GameFilesException::class.java) { import(mapOf("chapter1_windows/data.win" to "FORM")) }
        assertThrows(GameFilesException::class.java) { import(mapOf("data.win" to "junk")) }
        assertEquals(vanilla, bundle())
    }

    @Test fun patchesUpdatesAndRemoves() {
        import(vanilla)
        patch("1", mapOf("Yama/Data.win" to "FORM tr", "Yama/chapter1_windows/data.win" to "FORM tr1", "Yama/chapter1_windows/lang/lang_tr.json" to "turkce"))
        assertEquals(
            vanilla + mapOf("data.win" to "FORM tr", "chapter1_windows/data.win" to "FORM tr1", "chapter1_windows/lang/lang_tr.json" to "turkce"),
            bundle(),
        )
        assertEquals("1", files.patch?.version)

        // The new version is put on the original game, nothing of the old one stays
        patch("2", mapOf("chapter1_windows/data.win" to "FORM tr2"))
        assertEquals(vanilla + ("chapter1_windows/data.win" to "FORM tr2"), bundle())
        assertEquals("2", files.patch?.version)

        files.removePatch()
        assertEquals(vanilla, bundle())
        assertNull(files.patch)
        assertEquals(listOf("bundle"), dir.list()!!.toList())
    }

    @Test fun recoversFromBeingKilledWhilePatching() {
        import(vanilla)
        patch("1", mapOf("data.win" to "FORM tr", "chapter1_windows/data.win" to "FORM tr1", "new.txt" to "x"))
        // As left behind when only some of the files had been moved
        val record = File(dir, "patch.json")
        record.writeText(record.readText().replace("\"complete\":true", "\"complete\":false"))
        File(dir, "original/data.win").renameTo(File(dir, "bundle/data.win"))
        File(dir, "bundle/new.txt").delete()
        assertTrue(files.needsRecovery)

        files.recover()
        assertFalse(files.needsRecovery)
        assertEquals(vanilla, bundle())
    }

    @Test fun importReplacesThePatchedGame() {
        import(vanilla)
        patch("1", mapOf("data.win" to "FORM tr"))
        import(vanilla)
        assertNull(files.patch)
        assertEquals(vanilla, bundle())
        assertEquals(listOf("bundle"), dir.list()!!.toList())
    }

    @Test fun brokenPatchLeavesTheGameAlone() {
        import(vanilla)
        assertThrows(GameFilesException::class.java) { patch("1", mapOf("oku.txt" to "x")) }
        files.recover()
        assertEquals(vanilla, bundle())
    }

    @Test fun appliesXdeltaPatchesToTheUnpatchedGame() {
        fun resource(name: String) = javaClass.getResource("/xdelta/$name")!!.readBytes()
        import(vanilla)
        val wad = File(files.bundle, "chapter1_windows/data.win").apply { writeBytes(resource("source.bin")) }
        val zipFile = temp.newFile().apply {
            ZipOutputStream(outputStream()).use { zip ->
                for (name in listOf("yama/chapter1_windows/chapter1DataWin.xdelta", "yama/chapter2_windows/chapter2DataWin.xdelta")) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(resource("lzma.xdelta"))
                }
            }
        }
        // The second time the file in the game is already patched
        for (version in listOf("1", "2")) {
            files.extractPatch(zipFile)
            files.commitPatch(version, "")
            assertTrue(resource("target.bin").contentEquals(wad.readBytes()))
        }
        assertFalse(files.bundle.walkTopDown().any { it.extension == "xdelta" || it.name == "chapter2_windows" })
        files.removePatch()
        assertTrue(resource("source.bin").contentEquals(wad.readBytes()))

        // Another version of the game is refused and stays as it is
        wad.writeBytes(resource("source.bin").also { it[30_000] = 0 })
        assertThrows(GameFilesException::class.java) { files.extractPatch(zipFile) }
        assertEquals(0, wad.readBytes()[30_000].toInt())
    }

    @Test fun installsSevenZipPatches() {
        import(vanilla)
        // Made with `7z a`: yama/chapter1_windows/{data.win,lang/lang_en.json}, yama/Yama Nasıl Kurulur.txt and oku.txt, compressed together
        files.extractPatch(File(javaClass.getResource("/yama.7z")!!.toURI()))
        files.commitPatch("1", "Ekip", 7)
        assertEquals(
            vanilla + mapOf(
                "chapter1_windows/data.win" to "FORM ch1 tr",
                "chapter1_windows/lang/lang_en.json" to "türkçe",
                "Yama Nasıl Kurulur.txt" to "nasıl",
            ), bundle()
        )
        assertEquals(7L, files.patch!!.fileId)
    }
}
