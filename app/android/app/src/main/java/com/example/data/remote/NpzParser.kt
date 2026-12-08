package com.example.data.remote

import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipInputStream

data class NpyArray(
    val shape: IntArray,
    val data: FloatArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is NpyArray) return false
        return shape.contentEquals(other.shape) && data.contentEquals(other.data)
    }

    override fun hashCode(): Int = 31 * shape.contentHashCode() + data.contentHashCode()
}

object NpzParser {
    private val MAGIC = byteArrayOf(
        0x93.toByte(),
        'N'.code.toByte(),
        'U'.code.toByte(),
        'M'.code.toByte(),
        'P'.code.toByte(),
        'Y'.code.toByte()
    )

    /**
     * Parses a binary `.npz` archive (ZIP of `.npy` entries) into a map of key -> [NpyArray],
     * stripping the `.npy` suffix from entry names (e.g. `prediction.npy` -> `prediction`).
     *
     * Non-numeric metadata entries (such as `<U10` `valid_time.npy`, `|b1` `is_demo.npy`, `<U2` `vars.npy`)
     * are safely skipped so auxiliary string/boolean arrays inside an `.npz` never fail numeric grid decoding.
     */
    fun parseNpz(bytes: ByteArray, targetKeys: Set<String>? = null): Map<String, NpyArray> {
        if (bytes.size >= MAGIC.size && (0 until MAGIC.size).all { bytes[it] == MAGIC[it] }) {
            return parseNpyOrNull(bytes)?.let { mapOf("data" to it) } ?: emptyMap()
        }

        val result = linkedMapOf<String, NpyArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && entry.name.endsWith(".npy", ignoreCase = true)) {
                    val key = entry.name.substringAfterLast('/').removeSuffix(".npy")
                    if (targetKeys == null || targetKeys.any { it.equals(key, ignoreCase = true) }) {
                        val entryBytes = zis.readBytes()
                        parseNpyOrNull(entryBytes)?.let { arr ->
                            result[key] = arr
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return result
    }

    fun parseNpyOrNull(bytes: ByteArray): NpyArray? =
        runCatching { parseNpy(bytes) }.getOrNull()

    fun parseNpy(bytes: ByteArray): NpyArray {
        require(bytes.size >= 10) { "NPY buffer too small" }
        for (i in MAGIC.indices) {
            require(bytes[i] == MAGIC[i]) { "Invalid NPY magic header" }
        }
        val major = bytes[6].toInt() and 0xFF
        val headerLen: Int
        val dataStart: Int
        if (major == 1) {
            headerLen = (bytes[8].toInt() and 0xFF) or ((bytes[9].toInt() and 0xFF) shl 8)
            dataStart = 10 + headerLen
        } else {
            require(bytes.size >= 12) { "NPY v2+ header truncated" }
            headerLen = ByteBuffer.wrap(bytes, 8, 4).order(ByteOrder.LITTLE_ENDIAN).int
            dataStart = 12 + headerLen
        }
        require(dataStart <= bytes.size) { "NPY header length exceeds buffer size" }

        val headerStr = String(bytes, dataStart - headerLen, headerLen, Charsets.UTF_8)
        val descr = Regex("""'descr'\s*:\s*'([^']+)'""").find(headerStr)?.groupValues?.get(1) ?: "<f4"
        val shapeRaw = Regex("""'shape'\s*:\s*\(([^)]*)\)""").find(headerStr)?.groupValues?.get(1).orEmpty()
        val shape = shapeRaw.split(',')
            .mapNotNull { it.trim().takeIf { s -> s.isNotEmpty() }?.toIntOrNull() }
            .toIntArray()
            .let { if (it.isEmpty()) intArrayOf(1) else it }

        val totalElements = shape.fold(1) { acc, dim -> acc * dim }
        val byteOrder = if (descr.startsWith(">")) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN
        val payloadBuf = ByteBuffer.wrap(bytes, dataStart, bytes.size - dataStart).order(byteOrder)

        val floats = FloatArray(totalElements)
        when {
            descr.endsWith("f4") -> {
                val fb = payloadBuf.asFloatBuffer()
                val count = minOf(totalElements, fb.remaining())
                fb.get(floats, 0, count)
            }
            descr.endsWith("f8") -> {
                val db = payloadBuf.asDoubleBuffer()
                val count = minOf(totalElements, db.remaining())
                for (i in 0 until count) {
                    floats[i] = db.get(i).toFloat()
                }
            }
            descr.endsWith("f2") -> {
                val sb = payloadBuf.asShortBuffer()
                val count = minOf(totalElements, sb.remaining())
                for (i in 0 until count) {
                    floats[i] = halfToFloat(sb.get(i).toInt())
                }
            }
            descr.endsWith("i4") -> {
                val ib = payloadBuf.asIntBuffer()
                val count = minOf(totalElements, ib.remaining())
                for (i in 0 until count) {
                    floats[i] = ib.get(i).toFloat()
                }
            }
            descr.endsWith("i2") -> {
                val sb = payloadBuf.asShortBuffer()
                val count = minOf(totalElements, sb.remaining())
                for (i in 0 until count) {
                    floats[i] = sb.get(i).toFloat()
                }
            }
            descr.endsWith("i8") -> {
                val lb = payloadBuf.asLongBuffer()
                val count = minOf(totalElements, lb.remaining())
                for (i in 0 until count) {
                    floats[i] = lb.get(i).toFloat()
                }
            }
            descr.endsWith("u1") || descr.endsWith("i1") || descr.endsWith("b1") -> {
                val count = minOf(totalElements, payloadBuf.remaining())
                for (i in 0 until count) {
                    val rawByte = payloadBuf.get(dataStart + i)
                    floats[i] = if (descr.endsWith("u1") || descr.endsWith("b1")) {
                        (rawByte.toInt() and 0xFF).toFloat()
                    } else {
                        rawByte.toFloat()
                    }
                }
            }
            else -> error("Unsupported NPY dtype: $descr")
        }

        return NpyArray(shape = shape, data = floats)
    }

    private fun halfToFloat(hbits: Int): Float {
        var mant = hbits and 0x03FF
        var exp = hbits and 0x7C00
        if (exp == 0x7C00) {
            exp = 0x3FC00
        } else if (exp != 0) {
            exp += 0x1C000
            if (mant == 0 && exp > 0x1C400) {
                return java.lang.Float.intBitsToFloat(((hbits and 0x8000) shl 16) or (exp shl 13) or 0x3FF)
            }
        } else if (mant != 0) {
            exp = 0x1C400
            do {
                mant = mant shl 1
                exp -= 0x400
            } while ((mant and 0x400) == 0)
            mant = mant and 0x3FF
        }
        return java.lang.Float.intBitsToFloat(((hbits and 0x8000) shl 16) or ((exp or mant) shl 13))
    }
}
