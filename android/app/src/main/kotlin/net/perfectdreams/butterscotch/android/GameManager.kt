package net.perfectdreams.butterscotch.android

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.perfectdreams.butterscotch.android.library.GameEntry
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID

/**
 * The one game this app runs, Deltarune: importing the player's own copy and keeping the Turkish patch on it up to date.
 * Lives as long as the process, so work goes on across rotation. Main thread only; the file work ([GameFiles]) and
 * downloads ([TurkishPatch]) are sent to IO.
 */
@SuppressLint("StaticFieldLeak") // Application context
object GameManager {
    private const val TAG = "GameManager"

    /** The id Deltarune had when it was bundled in the APK, so saves from those versions carry over. */
    val GAME_ID: UUID = UUID.nameUUIDFromBytes("mercimekcik:embedded:game".toByteArray())

    /** Limit for asking the site for a new patch when the player comes back to the app. */
    private const val CHECK_INTERVAL_MS = 30 * 60 * 1000L

    enum class Task(val label: String) {
        IMPORTING("Oyun dosyaları kopyalanıyor"),
        DELETING("Oyun dosyaları siliniyor"),
        DOWNLOADING("Türkçe yama indiriliyor"),
        WAITING("Yama hazır, oyundan çıkınca kurulacak"),
        PATCHING("Türkçe yama kuruluyor"),
        UNPATCHING("Türkçe yama kaldırılıyor"),
    }

    enum class PatchCheck { IDLE, CHECKING, DONE, NO_INTERNET, FAILED }

    private lateinit var context: Context
    private lateinit var files: GameFiles
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** False until the state on disk has been read. */
    var ready by mutableStateOf(false)
        private set
    var installed by mutableStateOf(false)
        private set
    var patch by mutableStateOf<GameFiles.PatchRecord?>(null)
        private set
    var task by mutableStateOf<Task?>(null)
        private set
    /** 0..1, null if unknown. */
    var progress by mutableStateOf<Float?>(null)
        private set
    /** What exactly happens at the moment, for the longer tasks. */
    var detail by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    /** The patch on GameBanana, null if not known (yet). */
    var release by mutableStateOf<TurkishPatch.Release?>(null)
        private set
    var patchCheck by mutableStateOf(PatchCheck.IDLE)
        private set
    private var lastCheck = 0L
    /** [TurkishPatch.Release.fileId] that failed to install, not tried again on its own until the game or the patch changes. */
    private var failedFile: Long? = null

    /** Number of live [GameActivity]s: the game's files must not change under a running game. */
    var runningGames by mutableIntStateOf(0)

    /** The game can be played while the patch downloads, but not while its files are being changed. */
    val canStart: Boolean get() = ready && installed && (task == null || task == Task.DOWNLOADING)

    /** The patch is about to change the game's files or is doing so. */
    val patching: Boolean get() = task == Task.WAITING || task == Task.PATCHING

    val patchAvailable: Boolean get() = release?.let { it.fileId != patch?.fileId } == true

    fun files(context: Context) = GameFiles(File(context.noBackupFilesDir, "games/$GAME_ID"))

    /** Once per process, further calls only look for a new patch now and then. */
    fun init(context: Context) {
        if (::context.isInitialized) {
            if (ready && SystemClock.elapsedRealtime() - lastCheck > CHECK_INTERVAL_MS) checkPatch()
            return
        }
        this.context = context.applicationContext
        files = files(this.context)
        scope.launch {
            // Only after a kill in the middle of something, a running game can't be affected
            attempt { withContext(Dispatchers.IO) { files.recover() } }
            refresh()
            ready = true
            checkPatch()
        }
    }

    fun clearError() {
        error = null
    }

    // ===[ Game ]===

    fun importFolder(tree: Uri) = import { target ->
        val sources = listTree(tree)
        val total = sources.sumOf { it.size }
        checkSpace(total)
        var copied = 0L
        for (source in sources) {
            val file = File(target, source.path)
            file.parentFile?.mkdirs()
            val input = context.contentResolver.openInputStream(source.uri) ?: error("Could not open ${source.path}")
            CountingInputStream(input) { copied += it; report(copied, total) }.use { from ->
                file.outputStream().use { from.copyTo(it, 256 * 1024) }
            }
        }
    }

    fun importZip(uri: Uri) = import {
        val size = context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null } ?: 0L
        checkSpace(size)
        var read = 0L
        val input = context.contentResolver.openInputStream(uri) ?: error("Could not open $uri")
        files.extractForImport(CountingInputStream(input.buffered(256 * 1024)) { read += it; report(read, size) })
    }

    private fun import(copy: (File) -> Unit) = run(Task.IMPORTING) {
        val (title, wadVersion) = withContext(Dispatchers.IO) {
            try {
                copy(files.beginImport())
                var info: Pair<String, Int>? = null
                files.finishImport { wad ->
                    val parsed = ParsedDataWin.parseLight(wad.path)?.use { (it.displayName ?: it.name).orEmpty() to it.wadVersion }
                    if (parsed == null || !parsed.first.contains("deltarune", ignoreCase = true))
                        throw GameFilesException("Bu oyun Deltarune değil. DeltaTR yalnızca Deltarune'u çalıştırır.")
                    info = parsed
                }
                info!!
            } catch (e: Throwable) {
                files.cancelImport()
                throw e
            }
        }
        val library = Libraries.loadGameLibrary(context)
        val gameType = GameEntry.GameType.GameMakerStudio(wadVersion = wadVersion, filename = GameFiles.WAD_FILENAME)
        if (library.findById(GAME_ID) == null) library.commit(GAME_ID, title, gameType)
        else library.update(GAME_ID) { it.copy(title = title, gameType = gameType) }
    }

    /** Saves are kept, they live in the [net.perfectdreams.butterscotch.android.library.GameLibrary] folder. */
    fun deleteGame() = run(Task.DELETING) {
        ConsoleBorders.delete(context)
        withContext(Dispatchers.IO) { files.deleteGame() }
    }

    // ===[ Turkish patch ]===

    /** Looks for a patch and, if the player wants that, installs it right away (downloads only on unmetered networks). */
    fun checkPatch() {
        if (patchCheck == PatchCheck.CHECKING) return
        patchCheck = PatchCheck.CHECKING
        lastCheck = SystemClock.elapsedRealtime()
        scope.launch {
            patchCheck = try {
                release = withContext(Dispatchers.IO) { TurkishPatch.fetchRelease() }
                PatchCheck.DONE
            } catch (e: Exception) {
                Log.w(TAG, "Patch check failed", e)
                if (isOffline(e)) PatchCheck.NO_INTERNET else PatchCheck.FAILED
            }
            installPatchIfWanted()
        }
    }

    private fun installPatchIfWanted() {
        val wanted = Libraries.loadSettingsStore(context).settings.autoInstallPatch
        val unmetered = !context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
        if (installed && patchAvailable && release?.fileId != failedFile && task == null && wanted && unmetered) startPatch()
    }

    /** The player asked for the patch, so it's also kept up to date from now on. */
    fun installPatch() {
        Libraries.loadSettingsStore(context).update { copy(autoInstallPatch = true) }
        startPatch()
    }

    private fun startPatch() {
        val release = release ?: return
        run(Task.DOWNLOADING) {
            val downloads = File(context.noBackupFilesDir, "patch-download")
            val archive = withContext(Dispatchers.IO) { TurkishPatch.download(release, downloads) { done, total ->
                report(done, total)
                detail = if (total > 0) "${megabytes(done)} / ${megabytes(total)} MB" else "${megabytes(done)} MB"
            } }
            task = Task.WAITING
            progress = null
            detail = null
            snapshotFlow { runningGames }.first { it == 0 }
            task = Task.PATCHING
            withContext(Dispatchers.IO) {
                try {
                    files.extractPatch(archive, ::reportPatch)
                    progress = 1f
                    detail = "Son adım: dosyalar yerine konuyor"
                    files.commitPatch(release.version, release.credits, release.fileId)
                    downloads.deleteRecursively()
                } catch (e: Exception) {
                    // The download is kept for the next try: its checksum was right, so the game or the free space is the problem
                    failedFile = release.fileId
                    throw e
                }
            }
        }
    }

    /** Back to the game's own files, and automatic installs stay off until the player asks for the patch again. */
    fun removePatch() {
        Libraries.loadSettingsStore(context).update { copy(autoInstallPatch = false) }
        run(Task.UNPATCHING) { withContext(Dispatchers.IO) { files.removePatch() } }
    }

    // ===[ Helpers ]===

    private fun run(newTask: Task, block: suspend () -> Unit) {
        if (!ready || task != null) return
        task = newTask
        progress = null
        detail = null
        error = null
        scope.launch {
            val ok = attempt(block)
            refresh()
            task = null
            progress = null
            detail = null
            // A fresh import gets its patch without another tap
            if (ok && newTask == Task.IMPORTING) {
                failedFile = null
                if (release == null) checkPatch() else installPatchIfWanted()
            }
        }
    }

    private suspend fun attempt(block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (e: Exception) {
        Log.e(TAG, "Failed", e)
        error = when {
            e is GameFilesException -> e.message
            generateSequence<Throwable>(e) { it.cause }.any { it is ErrnoException && it.errno == OsConstants.ENOSPC } -> NO_SPACE
            isOffline(e) -> "İnternet bağlantısı kurulamadı ya da kesildi. Tekrar denediğinde kaldığı yerden devam eder."
            else -> "Bir şeyler ters gitti: ${e.message ?: e}"
        }
        false
    }

    private suspend fun refresh() {
        val (isInstalled, record) = withContext(Dispatchers.IO) { files.isInstalled to files.patch }
        installed = isInstalled && Libraries.loadGameLibrary(context).findById(GAME_ID) != null
        patch = record
    }

    private fun report(done: Long, total: Long) {
        progress = if (total > 0) (done.toFloat() / total).coerceAtMost(1f) else null
    }

    private fun reportPatch(state: GameFiles.PatchProgress) {
        val part = if (state.totalBytes > 0) (state.doneBytes.toFloat() / state.totalBytes).coerceAtMost(1f) else 0f
        val sizes = "${megabytes(state.doneBytes)} / ${megabytes(state.totalBytes)} MB"
        if (state.part == null) {
            progress = part * UNPACKING_SHARE
            detail = "Adım 1/2: Yama paketi açılıyor · $sizes"
        } else {
            progress = UNPACKING_SHARE + part * (1 - UNPACKING_SHARE)
            detail = "Adım 2/2: ${state.part} Türkçeleştiriliyor · $sizes"
        }
    }

    private fun megabytes(bytes: Long) = bytes / 1_000_000

    private fun checkSpace(needed: Long) {
        if (needed > context.noBackupFilesDir.usableSpace) throw GameFilesException(NO_SPACE)
    }

    private fun isOffline(e: Exception) =
        e is UnknownHostException || e is ConnectException || e is SocketTimeoutException || e is NoRouteToHostException

    /** Rough part of the time that installing the patch spends on unpacking the archive. */
    private const val UNPACKING_SHARE = 0.7f

    private const val NO_SPACE = "Cihazda yeterli boş alan yok. Deltarune için yaklaşık 1,5 GB gerekiyor."

    private class TreeFile(val uri: Uri, val path: String, val size: Long)

    /** Every needed file under the picked folder. DocumentFile would do a query per file and property, this does one per folder. */
    private fun listTree(tree: Uri): List<TreeFile> {
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val result = mutableListOf<TreeFile>()
        val folders = ArrayDeque(listOf(DocumentsContract.getTreeDocumentId(tree) to ""))
        while (folders.isNotEmpty()) {
            val (folderId, folderPath) = folders.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId)
            context.contentResolver.query(children, columns, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    val path = folderPath + cursor.getString(1)
                    if (cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) folders += id to "$path/"
                    else GameFiles.cleanPath(path)?.let { result += TreeFile(DocumentsContract.buildDocumentUriUsingTree(tree, id), it, cursor.getLong(3)) }
                }
            }
        }
        // Don't copy a whole Download folder just to say no afterwards
        val root = GameFiles.findRoot(result.map { it.path })
            ?: throw GameFilesException("Bu klasörde data.win yok. Deltarune'un kurulu olduğu klasörü seç.")
        return result.filter { it.path.startsWith(root) }
    }

    private class CountingInputStream(input: InputStream, private val onRead: (Int) -> Unit) : FilterInputStream(input) {
        override fun read(): Int = super.read().also { if (it != -1) onRead(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) onRead(it) }
    }
}
