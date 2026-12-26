package net.perfectdreams.butterscotch.android

import org.tukaani.xz.XZIOException
import org.tukaani.xz.XZInputStream
import java.io.DataInput
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.Adler32

/**
 * Applies .xdelta files (VCDIFF, RFC 3284, with the additions of xdelta3: checksums and LZMA compressed sections), the
 * format of patches that don't want to contain the game's own data. No Android classes in here, so it runs in unit tests.
 */
object XdeltaPatch {
    /** The patch is broken, or was made for another version of the source file. */
    class MismatchException(message: String) : IOException(message)

    private const val SECONDARY_LZMA = 2
    private const val MAX_WINDOW = 64 * 1024 * 1024

    /** How often [apply] reports, in bytes. Windows can take seconds on slow phones, so not just once per window. */
    private const val REPORT_STEP = 256 * 1024

    /** Size of the file that [apply] will write, from the headers alone. */
    fun targetSize(patch: File): Long = try {
        RandomAccessFile(patch, "r").use { file ->
            readHeader(file)
            var total = 0L
            while (file.length() > file.filePointer) {
                val indicator = file.readUnsignedByte()
                if (indicator and 1 != 0) repeat(2) { readNumber { file.readUnsignedByte() } }
                val length = readNumber { file.readUnsignedByte() }
                val next = file.filePointer + length
                total += readNumber { file.readUnsignedByte() }
                if (length <= 0 || next > file.length()) throw MismatchException("Bad window length")
                file.seek(next)
            }
            total
        }
    } catch (e: EOFException) {
        throw MismatchException("Patch ends early")
    }

    private fun readHeader(input: DataInput) {
        val magic = ByteArray(4).also { input.readFully(it) }
        if (magic[0] != 0xD6.toByte() || magic[1] != 0xC3.toByte() || magic[2] != 0xC4.toByte() || magic[3] != 0.toByte())
            throw MismatchException("Not an xdelta file")
        val flags = input.readUnsignedByte()
        if (flags and 1 != 0 && input.readUnsignedByte() != SECONDARY_LZMA) throw MismatchException("Unsupported compression")
        if (flags and 2 != 0) throw MismatchException("Unsupported code table")
        if (flags and 4 != 0) {
            val size = readNumber { input.readUnsignedByte() }
            if (size !in 0..MAX_WINDOW) throw MismatchException("Unexpected size $size")
            input.readFully(ByteArray(size.toInt()))
        }
    }

    /** [onProgress] gets the number of bytes that were finished since its last call. */
    fun apply(source: File, patch: File, target: File, onProgress: (Int) -> Unit = {}) {
        try {
            source.inputStream().channel.use { channel ->
                // Mapped instead of read, the files are much bigger than the heap of an app
                val sourceBytes = channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size())
                DataInputStream(patch.inputStream().buffered(256 * 1024)).use { input ->
                    target.outputStream().use { output -> Decoder(sourceBytes, input, onProgress).run { output.write(it.array(), 0, it.limit()) } }
                }
            }
        } catch (e: EOFException) {
            throw MismatchException("Patch ends early")
        } catch (e: XZIOException) {
            throw MismatchException("Broken LZMA data")
        } catch (e: IndexOutOfBoundsException) {
            throw MismatchException("Patch points outside of the file")
        }
    }

    private class Decoder(private val source: ByteBuffer, private val input: DataInputStream, private val onProgress: (Int) -> Unit) {
        private val dataSection = Section()
        private val instructionSection = Section()
        private val addressSection = Section()

        fun run(onWindow: (ByteBuffer) -> Unit) {
            readHeader(input)
            while (true) {
                val indicator = input.read()
                if (indicator == -1) return
                onWindow(ByteBuffer.wrap(decodeWindow(indicator)))
            }
        }

        private fun number() = readNumber { input.readUnsignedByte() }

        private fun size(value: Long): Int {
            if (value !in 0..MAX_WINDOW) throw MismatchException("Unexpected size $value")
            return value.toInt()
        }

        private fun decodeWindow(indicator: Int): ByteArray {
            if (indicator and 2 != 0) throw MismatchException("Unsupported window")
            val hasSource = indicator and 1 != 0
            val sourceLength = if (hasSource) number() else 0L
            val sourceOffset = if (hasSource) number() else 0L
            if (sourceOffset < 0 || sourceLength < 0 || sourceOffset + sourceLength > source.limit())
                throw MismatchException("The source file is too small")
            number() // length of the rest
            val target = ByteArray(size(number()))
            val compressed = input.readUnsignedByte()
            val lengths = List(3) { size(number()) }
            val checksum = if (indicator and 4 != 0) input.readInt() else null
            val data = dataSection.read(lengths[0], compressed and 1 != 0)
            val instructions = instructionSection.read(lengths[1], compressed and 2 != 0)
            val addresses = addressSection.read(lengths[2], compressed and 4 != 0)

            var position = 0
            var reported = 0
            val near = LongArray(4)
            var nextNear = 0
            val same = LongArray(3 * 256)

            fun copy(size: Int, mode: Int) {
                val here = sourceLength + position
                val address = when (mode) {
                    0 -> addresses.number()
                    1 -> here - addresses.number()
                    in 2..5 -> near[mode - 2] + addresses.number()
                    else -> same[(mode - 6) * 256 + addresses.byte()]
                }
                if (address !in 0 until here) throw MismatchException("Bad address")
                near[nextNear] = address
                nextNear = (nextNear + 1) % 4
                same[(address % same.size).toInt()] = address

                val fromSource = (sourceLength - address).coerceIn(0L, size.toLong()).toInt()
                if (fromSource > 0) {
                    source.position((sourceOffset + address).toInt())
                    source.get(target, position, fromSource)
                }
                // May overlap what it writes (repeats a pattern), so byte by byte
                var from = (address + fromSource - sourceLength).toInt()
                for (i in position + fromSource until position + size) target[i] = target[from++]
            }

            while (instructions.hasMore) {
                val code = instructions.byte()
                for (half in 0..1) {
                    val type = CODES[code * 6 + half * 3]
                    if (type == NOOP) continue
                    val size = CODES[code * 6 + half * 3 + 1].let { if (it == 0) size(instructions.number()) else it }
                    if (size > target.size - position) throw MismatchException("Window is too small")
                    when (type) {
                        ADD -> data.bytes(target, position, size)
                        RUN -> target.fill(data.byte().toByte(), position, position + size)
                        COPY -> copy(size, CODES[code * 6 + half * 3 + 2])
                    }
                    position += size
                }
                if (position - reported >= REPORT_STEP) {
                    onProgress(position - reported)
                    reported = position
                }
            }
            onProgress(position - reported)
            if (position != target.size) throw MismatchException("Window is incomplete")
            if (checksum != null && Adler32().apply { update(target) }.value.toInt() != checksum) throw MismatchException("Wrong checksum")
            return target
        }

        /** The LZMA stream of a section goes on from window to window. */
        private inner class Section {
            private val feed = Feed()
            private var lzma: XZInputStream? = null

            fun read(length: Int, compressed: Boolean): Bytes {
                val raw = Bytes(ByteArray(length).also { input.readFully(it) })
                if (!compressed) return raw
                val result = ByteArray(size(raw.number()))
                feed.bytes = raw
                val stream = lzma ?: XZInputStream(feed).also { lzma = it }
                var done = 0
                while (result.size > done) {
                    val read = stream.read(result, done, result.size - done)
                    if (read == -1) throw EOFException()
                    done += read
                }
                return Bytes(result)
            }
        }
    }

    private class Bytes(private val array: ByteArray) {
        private var position = 0
        val hasMore get() = array.size > position
        fun byte(): Int = array[position++].toInt() and 0xFF
        fun number(): Long = readNumber { byte() }
        fun bytes(target: ByteArray, offset: Int, count: Int) {
            array.copyInto(target, offset, position, position + count)
            position += count
        }
        fun some(target: ByteArray, offset: Int, count: Int): Int {
            val available = minOf(count, array.size - position)
            bytes(target, offset, available)
            return available
        }
    }

    private class Feed : InputStream() {
        lateinit var bytes: Bytes
        override fun read(): Int = if (bytes.hasMore) bytes.byte() else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int = if (len == 0) 0 else bytes.some(b, off, len).let { if (it == 0) -1 else it }
    }

    private inline fun readNumber(nextByte: () -> Int): Long {
        var value = 0L
        repeat(9) {
            val byte = nextByte()
            value = (value shl 7) or (byte and 0x7F).toLong()
            if (byte and 0x80 == 0) return value
        }
        throw MismatchException("Bad number")
    }

    private const val NOOP = 0
    private const val ADD = 1
    private const val RUN = 2
    private const val COPY = 3

    /** Default code table (RFC 3284, 5.6): type, size and mode of the two instructions of each code. */
    private val CODES = IntArray(256 * 6).also { table ->
        var at = 0
        fun code(type1: Int, size1: Int, mode1: Int, type2: Int = NOOP, size2: Int = 0, mode2: Int = 0) {
            for (value in intArrayOf(type1, size1, mode1, type2, size2, mode2)) table[at++] = value
        }
        code(RUN, 0, 0)
        for (size in 0..17) code(ADD, size, 0)
        for (mode in 0..8) {
            code(COPY, 0, mode)
            for (size in 4..18) code(COPY, size, mode)
        }
        for (mode in 0..5) for (add in 1..4) for (copy in 4..6) code(ADD, add, 0, COPY, copy, mode)
        for (mode in 6..8) for (add in 1..4) code(ADD, add, 0, COPY, 4, mode)
        for (mode in 0..8) code(COPY, 4, mode, ADD, 1, 0)
        check(at == table.size)
    }
}
