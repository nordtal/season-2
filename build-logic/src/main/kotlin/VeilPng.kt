package eu.nordtal.season.build

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.math.abs

private val veilFilters = intArrayOf(0, 1, 2, 4)

/** Writes an RGBA PNG with row filters for the slowly changing colors and opacity of a veil. */
internal fun writeVeilPng(
    image: BufferedImage,
    file: File,
) {
    val stride = image.width * 4
    var previous = ByteArray(stride)
    var row = ByteArray(stride)
    val pixels = IntArray(image.width)
    val candidates = Array(veilFilters.size) { ByteArray(stride) }
    val compressed = ByteArrayOutputStream()
    val deflater = Deflater(Deflater.BEST_COMPRESSION)
    try {
        DeflaterOutputStream(compressed, deflater).use { output ->
            for (y in 0 until image.height) {
                image.getRGB(0, y, image.width, 1, pixels, 0, image.width)
                for ((x, argb) in pixels.withIndex()) {
                    row[x * 4] = (argb ushr 16).toByte()
                    row[x * 4 + 1] = (argb ushr 8).toByte()
                    row[x * 4 + 2] = argb.toByte()
                    row[x * 4 + 3] = (argb ushr 24).toByte()
                }
                val filter = filterRow(row, previous, candidates)
                output.write(veilFilters[filter])
                output.write(candidates[filter])
                val swap = previous
                previous = row
                row = swap
            }
        }
    } finally {
        deflater.end()
    }
    DataOutputStream(file.outputStream().buffered()).use { png ->
        png.writeLong(0x89504E470D0A1A0AuL.toLong())
        val header = ByteArrayOutputStream()
        DataOutputStream(header).use {
            it.writeInt(image.width)
            it.writeInt(image.height)
            it.write(byteArrayOf(8, 6, 0, 0, 0))
        }
        png.chunk("IHDR", header.toByteArray())
        png.chunk("IDAT", compressed.toByteArray())
        png.chunk("IEND", byteArrayOf())
    }
}

private fun filterRow(
    row: ByteArray,
    previous: ByteArray,
    candidates: Array<ByteArray>,
): Int {
    val scores = IntArray(candidates.size)
    for (i in row.indices) {
        val value = row[i].toInt() and 255
        val above = previous[i].toInt() and 255
        val left = if (i < 4) 0 else row[i - 4].toInt() and 255
        val upperLeft = if (i < 4) 0 else previous[i - 4].toInt() and 255
        candidates[0][i] = row[i]
        candidates[1][i] = (value - left).toByte()
        candidates[2][i] = (value - above).toByte()
        candidates[3][i] = (value - paeth(left, above, upperLeft)).toByte()
        for (j in scores.indices) scores[j] += abs(candidates[j][i].toInt())
    }
    return scores.indices.minBy { scores[it] }
}

private fun paeth(
    left: Int,
    above: Int,
    upperLeft: Int,
): Int {
    val estimate = left + above - upperLeft
    val leftError = abs(estimate - left)
    val aboveError = abs(estimate - above)
    val upperLeftError = abs(estimate - upperLeft)
    return when {
        leftError <= aboveError && leftError <= upperLeftError -> left
        aboveError <= upperLeftError -> above
        else -> upperLeft
    }
}

private fun DataOutputStream.chunk(
    name: String,
    bytes: ByteArray,
) {
    val type = name.toByteArray(Charsets.US_ASCII)
    val crc = CRC32()
    crc.update(type)
    crc.update(bytes)
    writeInt(bytes.size)
    write(type)
    write(bytes)
    writeInt(crc.value.toInt())
}
