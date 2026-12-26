package net.perfectdreams.butterscotch.android

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * The Turkish patch, straight from its authors' page on GameBanana ([PAGE_URL]): a new file there reaches the players
 * without a new APK. All functions block.
 */
object TurkishPatch {
    private const val MOD_ID = 763271
    const val PAGE_URL = "https://gamebanana.com/mods/$MOD_ID"
    private const val API_URL = "https://gamebanana.com/apiv11/Mod/$MOD_ID/ProfilePage"

    /** The patch that can be downloaded right now. */
    data class Release(
        /** As the authors call it. They may replace the file without changing this, so only [fileId] tells patches apart. */
        val version: String,
        val credits: String,
        val fileId: Long,
        val url: String,
        val md5: String,
    )

    @Serializable
    private class Mod(
        @SerialName("_sVersion") val version: String? = null,
        @SerialName("_aFiles") val files: List<ModFile>? = null,
        @SerialName("_aSubmitter") val submitter: Submitter? = null,
    )

    @Serializable
    private class ModFile(
        @SerialName("_idRow") val id: Long,
        @SerialName("_sFile") val name: String,
        @SerialName("_tsDateAdded") val added: Long = 0,
        @SerialName("_sDownloadUrl") val url: String,
        @SerialName("_sMd5Checksum") val md5: String,
        @SerialName("_bIsArchived") val archived: Boolean = false,
    )

    @Serializable
    private class Submitter(@SerialName("_sName") val name: String = "")

    private val json = Json { ignoreUnknownKeys = true }
    private val ARCHIVE = Regex(".*\\.(7z|zip)", RegexOption.IGNORE_CASE)

    /** Null if there is nothing to download at the moment. */
    fun fetchRelease(): Release? {
        val connection = open(API_URL)
        try {
            checkStatus(connection)
            return parseRelease(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    internal fun parseRelease(text: String): Release? {
        val mod = json.decodeFromString<Mod>(text)
        // The page could also get an installer for PC one day
        val file = mod.files.orEmpty().filter { !it.archived && ARCHIVE.matches(it.name) && it.url.startsWith("https://") }
            .maxByOrNull { it.added } ?: return null
        return Release(mod.version?.ifBlank { null } ?: "1", mod.submitter?.name.orEmpty(), file.id, file.url, file.md5)
    }

    /**
     * Downloads the patch archive into [dir] and returns it. An interrupted download continues where it stopped.
     * [onProgress] gets the finished and all bytes, the latter is -1 while unknown.
     */
    fun download(release: Release, dir: File, onProgress: (Long, Long) -> Unit): File {
        dir.mkdirs()
        val done = File(dir, "${release.fileId}.archive")
        val part = File(dir, "${release.fileId}.part")
        dir.listFiles()?.filter { it != done && it != part }?.forEach { it.delete() }
        if (done.isFile) return done

        val connection = open(release.url)
        try {
            // Without this Android asks for gzip and hides the size
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (part.length() > 0) connection.setRequestProperty("Range", "bytes=${part.length()}-")
            val status = connection.responseCode
            // 416: the partial file doesn't fit what the server has anymore
            if (status == 416) part.delete()
            checkStatus(connection)
            val resumed = status == HttpURLConnection.HTTP_PARTIAL
            var written = if (resumed) part.length() else 0L
            val remaining = connection.contentLengthLong
            val total = if (remaining > 0) written + remaining else -1L
            connection.inputStream.use { input ->
                FileOutputStream(part, resumed).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        written += read
                        onProgress(written, total)
                    }
                }
            }
            if (total > 0 && written != total) throw IOException("Download ended early ($written of $total bytes)")
        } finally {
            connection.disconnect()
        }

        if (!md5(part).equals(release.md5, ignoreCase = true)) {
            part.delete()
            throw GameFilesException("İndirilen yama bozuk çıktı, tekrar dene.")
        }
        if (!part.renameTo(done)) throw IOException("Could not move $part to $done")
        return done
    }

    internal fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
    }

    internal fun checkStatus(connection: HttpURLConnection) {
        if (connection.responseCode !in 200..299) throw IOException("HTTP ${connection.responseCode}")
    }

    private fun md5(file: File): String {
        val digest = MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
