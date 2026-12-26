package net.perfectdreams.butterscotch.android

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Import of a single Deltarune save file into the save folder, leaving the other files alone:
 * filechC_S for chapter C, with S being 0-2 for the slots, 3-5 for their completion saves and 9 for the autosave
 * (chapter 5 has completion saves ending in _b too), or one of the .ini files next to them.
 */
object SaveFileImport {
    /** Real ones are about 20 KB. */
    private const val MAX_BYTES = 1024 * 1024

    // Downloads and chat apps like to turn "filech5_0" into "filech5_0 (1)" or "filech5_0.txt"
    private val SAVE = Regex("""(filech[1-9]_[0-59](?:_b)?)(?:\s*\(\d+\))?(?:\.(?:txt|bin))?(?:\s*\(\d+\))?""", RegexOption.IGNORE_CASE)
    private val INI = Regex("""(dr|true_config|config_[0-2]|keyconfig_[0-2])(?:\s*\(\d+\))?\.ini(?:\.txt)?""", RegexOption.IGNORE_CASE)

    /** The save file that a file called [displayName] is, or null if it isn't one. */
    fun saveNameOf(displayName: String): String? = displayName.trim().let { name ->
        SAVE.matchEntire(name)?.let { it.groupValues[1].lowercase() }
            ?: INI.matchEntire(name)?.let { "${it.groupValues[1].lowercase()}.ini" }
    }

    fun displayName(context: Context, uri: Uri): String =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?: uri.lastPathSegment?.substringAfterLast('/').orEmpty()

    /** Writes [source] as [saveName] into [saveDir]. A save that is already there is backed up first. */
    suspend fun import(context: Context, source: Uri, saveDir: File, saveName: String) = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(source) ?: error("dosya açılamadı")
        write(input.use { it.readNBytesCompat(MAX_BYTES + 1) }, saveDir, saveName)
    }

    fun write(bytes: ByteArray, saveDir: File, saveName: String) {
        require(bytes.isNotEmpty()) { "dosya boş" }
        require(bytes.size <= MAX_BYTES) { "dosya bir kayıt için çok büyük" }
        if (File(saveDir, saveName).isFile) SaveBackups.create(saveDir, saveName)
        SaveBackups.writeAtomically(File(saveDir, saveName), bytes)
    }

    // InputStream.readNBytes needs Android 13
    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (out.size() < limit) {
            val read = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (read < 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}
