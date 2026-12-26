package net.perfectdreams.butterscotch.android

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.ServerSocket
import java.security.MessageDigest
import kotlin.concurrent.thread

class TurkishPatchTest {
    @get:Rule val temp = TemporaryFolder()
    private val content = "PK".toByteArray() + ByteArray(1_000_000) { (it * 31).toByte() }
    private val ranges = mutableListOf<Int>()
    /** The server hangs up after this many bytes of the body. */
    @Volatile private var limit = Int.MAX_VALUE
    @Volatile private var body = content

    private val server = ServerSocket(0).also { server ->
        thread(isDaemon = true) {
            while (!server.isClosed) runCatching {
                server.accept().use { socket ->
                    val request = socket.getInputStream().bufferedReader()
                    val from = generateSequence { request.readLine()?.takeIf { it.isNotEmpty() } }.toList()
                        .firstOrNull { it.startsWith("Range:") }?.substringAfter("bytes=")?.substringBefore('-')?.toInt() ?: 0
                    ranges += from
                    val status = if (from > 0) "206 Partial Content" else "200 OK"
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 $status\r\nContent-Length: ${body.size - from}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(body, from, minOf(limit, body.size - from))
                        flush()
                    }
                }
            }
        }
    }

    @After fun tearDown() = server.close()

    private fun release(md5: String = MessageDigest.getInstance("MD5").digest(content).joinToString("") { "%02x".format(it) }) =
        TurkishPatch.Release("1", "", 5, "http://127.0.0.1:${server.localPort}/yama.7z", md5)

    @Test fun continuesAnInterruptedDownload() {
        val dir = temp.newFolder()
        limit = 400_000
        assertThrows(IOException::class.java) { TurkishPatch.download(release(), dir) { _, _ -> } }
        limit = Int.MAX_VALUE
        var progress: Pair<Long, Long>? = null
        assertArrayEquals(content, TurkishPatch.download(release(), dir) { done, total -> progress = done to total }.readBytes())
        assertEquals(content.size.toLong() to content.size.toLong(), progress)
        assertEquals(listOf(0, 400_000), ranges)
    }

    @Test fun rejectsWrongFiles() {
        val dir = temp.newFolder()
        assertThrows(GameFilesException::class.java) { TurkishPatch.download(release(md5 = "00"), dir) { _, _ -> } }
        body = "<html>indir</html>".toByteArray()
        assertThrows(GameFilesException::class.java) { TurkishPatch.download(release(), dir) { _, _ -> } }
        assertEquals(0, dir.list()!!.size)
    }

    @Test fun findsTheNewestArchiveOnGameBanana() {
        fun file(id: Int, name: String, added: Int, archived: Boolean = false) =
            """{"_idRow": $id, "_sFile": "$name", "_nFilesize": 3, "_tsDateAdded": $added, "_sDownloadUrl": "https://gamebanana.com/dl/$id", "_sMd5Checksum": "ab$id", "_bIsArchived": $archived}"""
        val files = listOf(file(1, "yama_1.7z", 10), file(2, "yama_2.7Z", 20), file(3, "kurulum.exe", 30), file(4, "eski.zip", 40, archived = true))
        assertEquals(
            TurkishPatch.Release("1.1", "Ekip", 2, "https://gamebanana.com/dl/2", "ab2"),
            TurkishPatch.parseRelease("""{"_sVersion": "1.1", "_aSubmitter": {"_sName": "Ekip"}, "_aFiles": $files}"""),
        )
        assertNull(TurkishPatch.parseRelease("""{"_sVersion": null, "_aFiles": null}"""))
    }
}
