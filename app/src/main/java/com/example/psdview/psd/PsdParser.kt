package com.example.psdview.psd

import java.io.InputStream

class PsdParseException(msg: String, cause: Throwable? = null) : RuntimeException(msg, cause)

data class PsdLayer(
    val name: String,
    val top: Int,
    val left: Int,
    val bottom: Int,
    val right: Int,
    val opacity: Int,          // 0..255
    val visible: Boolean,
    val blendMode: String,     // 4-char code, "norm" is source-over
    val pixels: IntArray?,     // ARGB, length = width*height, row-major. null = no raster.
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val hasRaster: Boolean get() = pixels != null && width > 0 && height > 0
}

data class PsdDocument(
    val width: Int,
    val height: Int,
    val layers: List<PsdLayer>, // bottom-to-top draw order (file order)
    val compositePixels: IntArray?, // optional flattened composite from the image data section
)

object PsdParser {
    fun parse(input: InputStream): PsdDocument = parse(input.readBytes())

    fun parse(bytes: ByteArray): PsdDocument {
        val r = Reader(bytes)

        if (r.string(4) != "8BPS") throw PsdParseException("Not a PSD file")
        val version = r.u16()
        if (version != 1) throw PsdParseException("PSB (v$version) not supported; only PSD v1")
        r.skip(6)
        val channels = r.u16()
        val height = r.i32()
        val width = r.i32()
        val depth = r.u16()
        val colorMode = r.u16()
        if (depth != 8) throw PsdParseException("Only 8-bit PSDs supported (got $depth-bit)")
        if (colorMode != 3) throw PsdParseException("Only RGB color mode supported (got mode $colorMode)")

        // Color mode data
        r.skip(r.i32())
        // Image resources
        r.skip(r.i32())

        // Layer & mask info
        val lmLen = r.i32()
        val lmEnd = r.pos + lmLen
        val layers = if (lmLen > 0) parseLayerSection(r, lmEnd).also { r.pos = lmEnd } else emptyList()

        // Image data (composite preview)
        val composite = runCatching { parseComposite(r, width, height, channels) }.getOrNull()

        return PsdDocument(width, height, layers, composite)
    }

    // ---- Layer section ------------------------------------------------------

    private class LayerRec(
        val top: Int, val left: Int, val bottom: Int, val right: Int,
        val channelIds: IntArray,
        val channelLengths: IntArray,
        val blendMode: String,
        val opacity: Int,
        val flags: Int,
        var name: String,
        var sectionDivider: Int,
    )

    private fun parseLayerSection(r: Reader, lmEnd: Int): List<PsdLayer> {
        val layerInfoLen = r.i32()
        if (layerInfoLen <= 0) return emptyList()
        val layerInfoEnd = r.pos + layerInfoLen

        val rawCount = r.i16()
        val count = if (rawCount < 0) -rawCount else rawCount

        val recs = ArrayList<LayerRec>(count)
        repeat(count) {
            val top = r.i32(); val left = r.i32(); val bottom = r.i32(); val right = r.i32()
            val nc = r.u16()
            val ids = IntArray(nc)
            val lens = IntArray(nc)
            for (c in 0 until nc) {
                ids[c] = r.i16()
                lens[c] = r.i32()
            }
            val sig = r.string(4)
            if (sig != "8BIM") throw PsdParseException("Bad blend signature '$sig'")
            val blendKey = r.string(4)
            val opacity = r.u8()
            r.u8()                       // clipping
            val flags = r.u8()
            r.u8()                       // filler
            val extraLen = r.i32()
            val extraEnd = r.pos + extraLen

            r.skip(r.i32())              // layer mask data
            r.skip(r.i32())              // blending ranges

            val nameLen = r.u8()
            val nameBytes = r.bytes(nameLen)
            val pad = (4 - ((nameLen + 1) % 4)) % 4
            r.skip(pad)
            var name = String(nameBytes, Charsets.ISO_8859_1).trim()

            var sectionDivider = 0
            while (r.pos < extraEnd - 11) { // 12 bytes min header
                val blockSig = r.string(4)
                if (blockSig != "8BIM" && blockSig != "8B64") {
                    // Unknown — bail out of this layer's extra data
                    break
                }
                val key = r.string(4)
                val blockLen = r.i32()
                val blockEnd = r.pos + blockLen + (blockLen and 1) // padded to even
                when (key) {
                    "luni" -> {
                        val uniLen = r.i32()
                        val sb = StringBuilder(uniLen)
                        repeat(uniLen) { sb.append(r.u16().toChar()) }
                        val u = sb.toString().trimEnd('\u0000').trim()
                        if (u.isNotEmpty()) name = u
                    }
                    "lsct", "lsdk" -> {
                        if (blockLen >= 4) sectionDivider = r.i32()
                    }
                }
                r.pos = blockEnd
            }
            r.pos = extraEnd

            recs.add(LayerRec(top, left, bottom, right, ids, lens, blendKey, opacity, flags, name, sectionDivider))
        }

        // Channel image data — one block per layer, per channel, in layer order.
        val out = ArrayList<PsdLayer>(recs.size)
        for (rec in recs) {
            val w = rec.right - rec.left
            val h = rec.bottom - rec.top
            val channelData = HashMap<Int, ByteArray>(rec.channelIds.size)

            for (c in rec.channelIds.indices) {
                val id = rec.channelIds[c]
                val endPos = r.pos + rec.channelLengths[c]
                if (w <= 0 || h <= 0 || rec.channelLengths[c] < 2) {
                    r.pos = endPos
                    continue
                }
                val compression = r.u16()
                // User / vector masks (-2, -3) have their own bounds; skip for now
                if (id == -2 || id == -3) {
                    r.pos = endPos
                    continue
                }
                val decoded: ByteArray? = when (compression) {
                    0 -> r.bytes(w * h)
                    1 -> decodeRle(r, w, h, endPos)
                    else -> null // zip (2, 3) unsupported
                }
                if (decoded != null) channelData[id] = decoded
                r.pos = endPos
            }

            val pixels = if (w > 0 && h > 0 && channelData.isNotEmpty()) buildArgb(w, h, channelData) else null

            // Skip section-divider bounding markers (lsct == 3). Keep group headers (1, 2) too — drop both
            // to keep the layer list focused on actual rasters in this simple viewer.
            if (rec.sectionDivider != 0) continue

            val visible = (rec.flags and 0x02) == 0
            out.add(PsdLayer(
                name = rec.name.ifEmpty { "Layer" },
                top = rec.top, left = rec.left, bottom = rec.bottom, right = rec.right,
                opacity = rec.opacity, visible = visible, blendMode = rec.blendMode,
                pixels = pixels,
            ))
        }

        // In case we undershot inside channel-data parsing, re-sync to the section end.
        if (r.pos > layerInfoEnd) throw PsdParseException("Layer section overrun")
        return out
    }

    // ---- Compositing image data --------------------------------------------

    private fun parseComposite(r: Reader, w: Int, h: Int, channels: Int): IntArray? {
        if (r.pos >= r.data.size) return null
        val compression = r.u16()
        val n = w * h
        val chBufs = Array(channels) { ByteArray(n) }
        when (compression) {
            0 -> for (c in 0 until channels) chBufs[c] = r.bytes(n)
            1 -> {
                val rowBytes = IntArray(h * channels)
                for (i in rowBytes.indices) rowBytes[i] = r.u16()
                for (c in 0 until channels) {
                    val buf = chBufs[c]
                    for (row in 0 until h) {
                        val rowLen = rowBytes[c * h + row]
                        val rowEnd = r.pos + rowLen
                        unpackRle(r, buf, row * w, w, rowEnd)
                        r.pos = rowEnd
                    }
                }
            }
            else -> return null
        }
        val out = IntArray(n)
        for (i in 0 until n) {
            val rr = chBufs[0][i].toInt() and 0xFF
            val gg = chBufs[1][i].toInt() and 0xFF
            val bb = chBufs[2][i].toInt() and 0xFF
            val aa = if (channels >= 4) chBufs[3][i].toInt() and 0xFF else 255
            out[i] = (aa shl 24) or (rr shl 16) or (gg shl 8) or bb
        }
        return out
    }

    // ---- Helpers -----------------------------------------------------------

    private fun buildArgb(w: Int, h: Int, ch: Map<Int, ByteArray>): IntArray {
        val rC = ch[0]; val gC = ch[1]; val bC = ch[2]; val aC = ch[-1]
        val n = w * h
        val out = IntArray(n)
        for (i in 0 until n) {
            val rv = rC?.get(i)?.toInt()?.and(0xFF) ?: 0
            val gv = gC?.get(i)?.toInt()?.and(0xFF) ?: 0
            val bv = bC?.get(i)?.toInt()?.and(0xFF) ?: 0
            val av = aC?.get(i)?.toInt()?.and(0xFF) ?: 255
            out[i] = (av shl 24) or (rv shl 16) or (gv shl 8) or bv
        }
        return out
    }

    private fun decodeRle(r: Reader, w: Int, h: Int, endPos: Int): ByteArray {
        val rowBytes = IntArray(h)
        for (i in 0 until h) rowBytes[i] = r.u16()
        val out = ByteArray(w * h)
        for (row in 0 until h) {
            val rowEnd = r.pos + rowBytes[row]
            if (rowEnd > endPos) { r.pos = endPos; break }
            unpackRle(r, out, row * w, w, rowEnd)
            r.pos = rowEnd
        }
        return out
    }

    /** PackBits unpack into `out[start .. start+count)`. Stops at rowEnd or when count filled. */
    private fun unpackRle(r: Reader, out: ByteArray, start: Int, count: Int, rowEnd: Int) {
        var pos = start
        val end = start + count
        while (r.pos < rowEnd && pos < end) {
            val n = r.i8()
            when {
                n >= 0 -> {
                    val take = minOf(n + 1, end - pos, rowEnd - r.pos)
                    System.arraycopy(r.data, r.pos, out, pos, take)
                    r.pos += take; pos += take
                }
                n != -128 -> {
                    if (r.pos >= rowEnd) break
                    val v = r.u8().toByte()
                    val take = minOf(-n + 1, end - pos)
                    java.util.Arrays.fill(out, pos, pos + take, v)
                    pos += take
                }
            }
        }
    }

    internal class Reader(val data: ByteArray) {
        var pos = 0
        fun u8(): Int { val v = data[pos].toInt() and 0xFF; pos++; return v }
        fun i8(): Int { val v = data[pos].toInt(); pos++; return v }
        fun u16(): Int {
            val v = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
            pos += 2; return v
        }
        fun i16(): Int { val v = u16(); return if (v and 0x8000 != 0) v - 0x10000 else v }
        fun i32(): Int {
            val v = ((data[pos].toInt() and 0xFF) shl 24) or
                    ((data[pos + 1].toInt() and 0xFF) shl 16) or
                    ((data[pos + 2].toInt() and 0xFF) shl 8) or
                    (data[pos + 3].toInt() and 0xFF)
            pos += 4; return v
        }
        fun string(n: Int): String { val s = String(data, pos, n, Charsets.ISO_8859_1); pos += n; return s }
        fun bytes(n: Int): ByteArray { val a = data.copyOfRange(pos, pos + n); pos += n; return a }
        fun skip(n: Int) { pos += n }
    }
}
