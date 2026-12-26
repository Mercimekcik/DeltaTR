package net.perfectdreams.butterscotch.android

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * The borders Deltarune's console versions draw around the picture. The PC version still has the code for them, which the
 * runtime switches on in memory (console_border.c), but not the pictures. Those aren't ours to ship with the app, so they
 * are downloaded from the NXRUNE project when the player turns the borders on. Main thread only.
 */
@SuppressLint("StaticFieldLeak") // Application context
object ConsoleBorders {
    private const val TAG = "ConsoleBorders"
    /** Pinned, so the pictures always are the ones console_border.c has the coordinates for. */
    private const val COMMIT = "8ae82e0c58a2c8e7f65c8c49d1f9f8d520354329"
    private const val BASE_URL = "https://raw.githubusercontent.com/IruzzArcana/NXRUNE/$COMMIT/Borders"
    /** Size of all [IMAGES] together. */
    private const val TOTAL_BYTES = 116_696_722L
    const val DOWNLOAD_MB = 117

    /** Size of the game's own picture in the middle of the border. */
    const val PICTURE_WIDTH = 1280
    const val PICTURE_HEIGHT = 960

    /** Paths below [BASE_URL] and the picture folder. Keep in sync with the tables in console_border.c. */
    val IMAGES: List<String> = mapOf(
        1 to "bg_border_line_1080 border_dark border_light",
        2 to "border_line_1080 border_lw_town border_dw_castletown border_dw_cyber border_dw_mansion border_dw_city",
        3 to "border_dw_tv_meta border_dw_tv_black border_dw_green_room border_dw_word border_dw_teevie border_dw_red_smiles " +
            "border_dw_blue_light border_dw_green_sloppy_z border_dw_blue_stars border_lw_town_night border_dw_tv_blue " +
            "border_line_1080 border_lw_town border_dw_castletown border_dw_blue border_dw_green_sloppy",
        4 to "border_dw_titan_base border_lw_town_night border_line_1080 border_lw_town border_dw_castletown " +
            "border_dw_church_a border_dw_church_b border_dw_church_c",
        5 to "border_lw_town_morning border_dw_castle_left border_dw_castle_cafe border_dw_garden border_dw_castle_right " +
            "border_lw_town_sunset border_dw_pink_alt border_line_1080 border_lw_town border_dw_castletown border_dw_castle_top " +
            "border_dw_pink border_dw_castle_right_gold border_lw_town_night border_dw_garden_cliff " +
            "border_dw_garden_cliff_bottom border_dw_garden_cliff_bottom_frame",
    ).flatMap { (chapter, names) -> names.split(" ").map { "chapter$chapter/$it.png" } }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    /** What [BorderDownloadDialog] shows. */
    enum class Step { ASK, DOWNLOADING, DONE, FAILED }

    /** Null while there is no dialog. */
    var step by mutableStateOf<Step?>(null)
        private set
    /** 0..1 */
    var progress by mutableFloatStateOf(0f)
        private set

    private fun dir(context: Context) = File(context.noBackupFilesDir, "borders-${COMMIT.take(8)}")

    private fun isComplete(dir: File) = IMAGES.all { File(dir, it).isFile }

    /** Folder for [ButterscotchNative.setConsoleBorders], null if the player has them off. */
    fun activeDir(context: Context): String? {
        val dir = dir(context)
        return dir.absolutePath.takeIf { Libraries.loadSettingsStore(context).settings.consoleBorders && isComplete(dir) }
    }

    /** Asks before a download if pictures are missing, the setting only changes when everything is there. */
    fun enable(context: Context) {
        if (step != null) return
        if (isComplete(dir(context))) Libraries.loadSettingsStore(context.applicationContext).update { copy(consoleBorders = true) }
        else step = Step.ASK
    }

    fun startDownload(context: Context) {
        if (step == Step.DOWNLOADING) return
        val app = context.applicationContext
        val dir = dir(app)
        progress = 0f
        step = Step.DOWNLOADING
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) { download(dir) { ensureActive() } }
                Libraries.loadSettingsStore(app).update { copy(consoleBorders = true) }
                step = Step.DONE
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Download failed", e)
                step = Step.FAILED
            }
        }
    }

    /** Closes the dialog and stops the download. The pictures that are already there are kept for the next try. */
    fun dismiss() {
        job?.cancel()
        step = null
    }

    /** Pictures that are already there stay, so turning it on again is instant and a stopped download continues. */
    fun disable(context: Context) {
        dismiss()
        Libraries.loadSettingsStore(context.applicationContext).update { copy(consoleBorders = false) }
    }

    /** Frees the space, together with the files of the game. */
    fun delete(context: Context) {
        disable(context)
        dir(context).deleteRecursively()
    }

    private fun download(dir: File, checkCancelled: () -> Unit) {
        var done = 0L
        val report = { bytes: Long ->
            checkCancelled()
            done += bytes
            progress = (done.toFloat() / TOTAL_BYTES).coerceAtMost(1f)
        }
        for (path in IMAGES) {
            val file = File(dir, path)
            if (file.isFile) report(file.length()) else downloadImage("$BASE_URL/$path", file, report)
        }
    }

    private fun downloadImage(url: String, file: File, report: (Long) -> Unit) {
        file.parentFile?.mkdirs()
        val part = File(file.path + ".part")
        val connection = TurkishPatch.open(url)
        try {
            // Without this Android asks for gzip and hides the size
            connection.setRequestProperty("Accept-Encoding", "identity")
            TurkishPatch.checkStatus(connection)
            val expected = connection.contentLengthLong
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        report(read.toLong())
                    }
                }
            }
            if (expected > 0 && part.length() != expected) throw IOException("Download ended early: $url")
            val isPng = part.inputStream().use { it.read() == 0x89 && it.read() == 'P'.code && it.read() == 'N'.code && it.read() == 'G'.code }
            if (!isPng) throw IOException("Not a PNG: $url")
            if (!part.renameTo(file)) throw IOException("Could not move $part to $file")
        } finally {
            connection.disconnect()
            part.delete()
        }
    }
}
