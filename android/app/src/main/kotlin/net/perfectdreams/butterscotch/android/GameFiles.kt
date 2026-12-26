package net.perfectdreams.butterscotch.android

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/** A problem worth showing to the player as is. */
class GameFilesException(message: String) : IOException(message)

/**
 * The imported game's files and the Turkish patch on top of them. No Android classes in here, so it runs in unit tests.
 *
 * ```
 * dir/
 *   bundle/      <- the game as the runtime reads it
 *   original/    <- the game's own versions of the files the patch replaced
 *   patch.json   <- which patch is installed ([PatchRecord])
 * ```
 *
 * Changes are prepared in temporary folders and then moved into place. [recover] cleans up after the app got killed
 * in the middle of one. Not thread-safe, [GameManager] runs one operation at a time.
 */
class GameFiles(private val dir: File) {
    @Serializable
    data class PatchRecord(
        val version: String,
        val credits: String = "",
        /** [TurkishPatch.Release.fileId] */
        val fileId: Long = 0,
        /** Files that didn't exist in the game, deleted again when the patch is removed. */
        val added: List<String> = emptyList(),
        /** False while files are being moved around. */
        val complete: Boolean = false,
    )

    val bundle = File(dir, "bundle")
    private val oldBundle = File(dir, "bundle.old")
    private val importDir = File(dir, "import.tmp")
    private val patchDir = File(dir, "patch.tmp")
    private val originals = File(dir, "original")
    private val recordFile = File(dir, "patch.json")

    val isInstalled: Boolean get() = File(bundle, WAD_FILENAME).isFile

    /** The installed patch, null if there is none. */
    val patch: PatchRecord? get() = readRecord()?.takeIf { it.complete }

    /** True if an operation was cut short and [recover] has to run before the game can start. */
    val needsRecovery: Boolean get() = readRecord()?.complete == false || (!bundle.exists() && oldBundle.exists())

    fun recover() {
        if (!bundle.exists() && oldBundle.exists()) move(oldBundle, bundle)
        val record = readRecord()
        if (record == null) originals.deleteRecursively() else if (!record.complete) removePatch()
        oldBundle.deleteRecursively()
        importDir.deleteRecursively()
        patchDir.deleteRecursively()
    }

    // ===[ Importing the game ]===

    /** Empty folder to copy the picked game into, followed by [finishImport]. */
    fun beginImport(): File {
        importDir.deleteRecursively()
        if (!importDir.mkdirs()) throw IOException("Could not create $importDir")
        return importDir
    }

    fun cancelImport() {
        importDir.deleteRecursively()
    }

    fun extractForImport(input: InputStream) {
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val path = cleanPath(entry.name)
                if (!entry.isDirectory && path != null) {
                    val target = File(importDir, path)
                    target.parentFile?.mkdirs()
                    target.outputStream().use { zip.copyTo(it, BUFFER_SIZE) }
                }
            }
        }
    }

    /** Finds the game in the import folder and puts it in place of the current one. [validate] gets the new data.win and throws to reject it. */
    fun finishImport(validate: (File) -> Unit) {
        val prefix = findRoot(relativeFiles(importDir))
            ?: throw GameFilesException("Seçtiğin yerde data.win bulunamadı. Deltarune'un kurulu olduğu klasörü ya da onun zip'ini seç.")
        val root = File(importDir, prefix)
        val wad = File(root, WAD_FILENAME)
        val magic = ByteArray(4)
        val read = if (wad.isFile) wad.inputStream().use { it.read(magic) } else 0
        if (read != 4 || !magic.contentEquals("FORM".toByteArray()))
            throw GameFilesException("Ana klasördeki data.win eksik ya da bozuk. Bölüm klasörünü değil, oyunun ana klasörünü seç.")
        validate(wad)

        oldBundle.deleteRecursively()
        if (bundle.exists()) move(bundle, oldBundle)
        recordFile.delete()
        move(root, bundle)
        oldBundle.deleteRecursively()
        originals.deleteRecursively()
        importDir.deleteRecursively()
    }

    fun deleteGame() {
        recordFile.delete()
        for (file in listOf(bundle, oldBundle, originals, importDir, patchDir)) file.deleteRecursively()
    }

    // ===[ Turkish patch ]===

    /** Where [extractPatch] is. */
    class PatchProgress(
        /** Part of the game that is worked on, "Bölüm 3". Null while the archive is unpacked. */
        val part: String?,
        val doneBytes: Long,
        val totalBytes: Long,
    )

    /** Unpacks the patch without touching the game, [commitPatch] then installs it. [onProgress] is called often. */
    fun extractPatch(archive: File, onProgress: (PatchProgress) -> Unit = {}) {
        patchDir.deleteRecursively()
        if (archive.inputStream().use { it.read() } == '7'.code) extractSevenZip(archive, onProgress) else extractZip(archive, onProgress)
        applyDeltas(onProgress)
    }

    /** Adds up the bytes of several files for [extractPatch]'s onProgress. */
    private class Counter(private val total: Long, private val onProgress: (PatchProgress) -> Unit) {
        var part: String? = null
        private var done = 0L
        fun add(bytes: Int) {
            done += bytes
            onProgress(PatchProgress(part, done, total))
        }
    }

    private fun extractZip(archive: File, onProgress: (PatchProgress) -> Unit) = ZipFile(archive).use { zip ->
        val entries = zip.entries().asSequence().filter { !it.isDirectory }.toList()
        val targets = patchTargets(entries.map { it.name })
        val counter = Counter(entries.filter { it.name in targets }.sumOf { it.size }, onProgress)
        for (entry in entries) targets[entry.name]?.let { target -> zip.getInputStream(entry).use { copyTo(it, target, counter) } }
    }

    private fun extractSevenZip(archive: File, onProgress: (PatchProgress) -> Unit) = try {
        archive.inputStream().channel.use { channel ->
            SevenZFile.builder().setSeekableByteChannel(channel).get().use { sevenZip ->
                val targets = patchTargets(sevenZip.entries.filter { !it.isDirectory }.map { it.name })
                val counter = Counter(sevenZip.entries.filter { !it.isDirectory && it.name in targets }.sumOf { it.size }, onProgress)
                while (true) {
                    val entry = sevenZip.nextEntry ?: break
                    if (!entry.isDirectory) targets[entry.name]?.let { copyTo(sevenZip.getInputStream(entry), it, counter) }
                }
            }
        }
    } catch (e: OutOfMemoryError) {
        // 7z needs about as much memory as the size of its content, see largeHeap in the manifest
        throw IOException("Yamayı açmaya bellek yetmedi", e)
    }

    /** Where the files of a patch archive go, without those outside of its main folder. */
    private fun patchTargets(names: List<String>): Map<String, File> {
        val paths = names.mapNotNull { name -> cleanPath(name)?.let { name to it } }
        val prefix = findRoot(paths.map { it.second })
            ?: throw GameFilesException("Yama dosyasının içinde data.win ya da xdelta yok, bu yama kurulamıyor.")
        return paths.filter { it.second.startsWith(prefix) }.associate { (name, path) -> name to File(patchDir, path.removePrefix(prefix)) }
    }

    private fun copyTo(input: InputStream, target: File, counter: Counter) {
        target.parentFile?.mkdirs()
        target.outputStream().use { output ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                output.write(buffer, 0, read)
                counter.add(read)
            }
        }
    }

    /** Turns each .xdelta of the patch into the patched data.win of its folder. They are made for the unpatched game. */
    private fun applyDeltas(onProgress: (PatchProgress) -> Unit) {
        class Delta(val file: File, val wadPath: String, val source: File)
        val deltas = relativeFiles(patchDir).filter { it.endsWith(DELTA_EXTENSION, ignoreCase = true) }.sorted().mapNotNull { path ->
            val wadPath = path.substringBeforeLast('/', "").let { if (it.isEmpty()) WAD_FILENAME else "$it/$WAD_FILENAME" }
            val file = File(patchDir, path)
            val source = findFile(originals, wadPath) ?: findFile(bundle, wadPath)
            // Chapters the player didn't import are left out
            if (source == null) file.delete()
            source?.let { Delta(file, wadPath, it) }
        }
        val counter = Counter(deltas.sumOf { XdeltaPatch.targetSize(it.file) }, onProgress)
        for (delta in deltas) {
            counter.part = CHAPTER_NUMBER.find(delta.wadPath)?.let { "Bölüm ${it.groupValues[1]}" } ?: "Bölüm seçme ekranı"
            try {
                XdeltaPatch.apply(delta.source, delta.file, File(patchDir, delta.wadPath), counter::add)
            } catch (e: XdeltaPatch.MismatchException) {
                throw GameFilesException("Yama bu Deltarune sürümüne uymuyor (${delta.wadPath}). Oyunun Steam'deki son, değiştirilmemiş halini ekleyip tekrar dene.")
            }
            delta.file.delete()
        }
    }

    private fun findFile(root: File, path: String): File? =
        File(root, path).takeIf { it.isFile } ?: relativeFiles(root).firstOrNull { it.equals(path, ignoreCase = true) }?.let { File(root, it) }

    /** Puts the files from [extractPatch] over the game, replacing an older patch if there is one. */
    fun commitPatch(version: String, credits: String, fileId: Long = 0) {
        removePatch()
        // Patches are made on Windows, where "Data.win" and "data.win" are the same file
        val existing = relativeFiles(bundle).associateBy { it.lowercase() }
        val files = relativeFiles(patchDir).associateWith { existing[it.lowercase()] ?: it }
        val record = PatchRecord(version, credits, fileId, added = files.values.filter { it.lowercase() !in existing })

        writeRecord(record)
        try {
            for ((source, path) in files) {
                val target = File(bundle, path)
                if (target.exists()) move(target, File(originals, path))
                move(File(patchDir, source), target)
            }
            writeRecord(record.copy(complete = true))
        } catch (e: IOException) {
            removePatch()
            throw e
        } finally {
            patchDir.deleteRecursively()
        }
    }

    /** Brings the game's own files back. Safe to repeat if it gets interrupted. */
    fun removePatch() {
        val record = readRecord() ?: return
        writeRecord(record.copy(complete = false))
        for (path in record.added) File(bundle, path).delete()
        for (path in relativeFiles(originals)) move(File(originals, path), File(bundle, path))
        originals.deleteRecursively()
        recordFile.delete()
    }

    private fun readRecord(): PatchRecord? =
        if (recordFile.isFile) runCatching { json.decodeFromString<PatchRecord>(recordFile.readText()) }.getOrNull() else null

    private fun writeRecord(record: PatchRecord) {
        val tmp = File(dir, recordFile.name + ".tmp")
        tmp.writeText(json.encodeToString(record))
        move(tmp, recordFile)
    }

    private fun relativeFiles(root: File): List<String> =
        root.walkTopDown().filter { it.isFile }.map { it.relativeTo(root).invariantSeparatorsPath }.toList()

    private fun move(from: File, to: File) {
        to.parentFile?.mkdirs()
        if (!from.renameTo(to)) throw IOException("Could not move $from to $to")
    }

    companion object {
        const val WAD_FILENAME = "data.win"
        private const val DELTA_EXTENSION = ".xdelta"
        private const val BUFFER_SIZE = 256 * 1024
        private val json = Json { ignoreUnknownKeys = true }
        private val CHAPTER_FOLDER = Regex("(?<=^|/)chapter\\d+_windows/", RegexOption.IGNORE_CASE)
        private val CHAPTER_NUMBER = Regex("^chapter(\\d+)_windows/", RegexOption.IGNORE_CASE)
        private val SKIPPED_EXTENSIONS = setOf("exe", "dll")

        /** [path] with forward slashes, or null if the file isn't needed or would end up outside of the target folder. */
        fun cleanPath(path: String): String? {
            val parts = path.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
            if (parts.isEmpty() || ".." in parts || parts.first() == "__MACOSX") return null
            if (parts.last().substringAfterLast('.', "").lowercase() in SKIPPED_EXTENSIONS) return null
            return parts.joinToString("/")
        }

        /**
         * The game's main folder among [paths], as a prefix ("" or "DELTARUNE/"): the one with the chapter folders, else
         * the outermost one with a data.win. Null if there is neither.
         */
        fun findRoot(paths: List<String>): String? =
            paths.mapNotNull { path -> CHAPTER_FOLDER.find(path)?.let { path.substring(0, it.range.first) } }.minByOrNull { it.length }
                ?: paths.filter { it.substringAfterLast('/').equals(WAD_FILENAME, ignoreCase = true) || it.endsWith(DELTA_EXTENSION, ignoreCase = true) }
                    .minByOrNull { path -> path.count { it == '/' } }
                    ?.let { it.substring(0, it.lastIndexOf('/') + 1) }
    }
}
